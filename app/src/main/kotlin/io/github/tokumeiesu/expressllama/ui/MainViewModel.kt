package io.github.tokumeiesu.expressllama.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.tokumeiesu.expressllama.BuildConfig
import io.github.tokumeiesu.expressllama.core.hf.HfModelSummary
import io.github.tokumeiesu.expressllama.core.hf.HfSearchFilter
import io.github.tokumeiesu.expressllama.core.hf.HuggingFaceClient
import io.github.tokumeiesu.expressllama.core.hf.ModelDownloadPlan
import io.github.tokumeiesu.expressllama.core.hf.QuantBundle
import io.github.tokumeiesu.expressllama.core.hf.ResolvedSidecar
import io.github.tokumeiesu.expressllama.core.hf.SidecarIndex
import io.github.tokumeiesu.expressllama.core.model.AccelerationFailureRecord
import io.github.tokumeiesu.expressllama.core.model.AutoAcceleratorSelector
import io.github.tokumeiesu.expressllama.core.model.BackendType
import io.github.tokumeiesu.expressllama.core.model.EngineVariant
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import io.github.tokumeiesu.expressllama.core.model.ModelAsset
import io.github.tokumeiesu.expressllama.core.model.ModelLaunchOverrides
import io.github.tokumeiesu.expressllama.core.model.ResolvedLaunchConfig
import io.github.tokumeiesu.expressllama.core.model.SpeculativeMode
import io.github.tokumeiesu.expressllama.core.runtime.ChatPayloadMessage
import io.github.tokumeiesu.expressllama.core.runtime.EnginePluginLocator
import io.github.tokumeiesu.expressllama.core.runtime.HardwareDetector
import io.github.tokumeiesu.expressllama.core.runtime.InstalledEngine
import io.github.tokumeiesu.expressllama.core.runtime.LlamaServerProcessManager
import io.github.tokumeiesu.expressllama.core.runtime.OpenAiSseClient
import io.github.tokumeiesu.expressllama.core.runtime.RuntimeTelemetry
import io.github.tokumeiesu.expressllama.core.runtime.ServerState
import io.github.tokumeiesu.expressllama.core.runtime.SharedModelScanner
import io.github.tokumeiesu.expressllama.core.updater.AvailableUpdate
import io.github.tokumeiesu.expressllama.core.updater.GitHubSelfUpdater
import io.github.tokumeiesu.expressllama.data.AppSettings
import io.github.tokumeiesu.expressllama.data.AppSettingsStore
import io.github.tokumeiesu.expressllama.data.DownloadTaskState
import io.github.tokumeiesu.expressllama.data.EngineForegroundService
import io.github.tokumeiesu.expressllama.data.ModelDownloadManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import javax.inject.Inject

data class UiChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val reasoning: String = "",
    val imageDataUrl: String? = null,
    val tokensPerSecond: Double? = null,
    val draftAcceptancePercent: Double? = null,
    val isStreaming: Boolean = false,
)

data class ExploreSheetState(
    val repoId: String,
    val isLoading: Boolean = true,
    val error: String? = null,
    val bundles: List<QuantBundle> = emptyList(),
    val selectedBundle: QuantBundle? = null,
    val downloadPlan: ModelDownloadPlan? = null,
    val selectedSidecarPaths: Set<String> = emptySet(),
    val isResolvingSidecars: Boolean = false,
)

@HiltViewModel
class MainViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settingsStore: AppSettingsStore,
    private val downloadManager: ModelDownloadManager,
) : ViewModel() {

    private val json = Json { ignoreUnknownKeys = true }
    private val hardwareDetector = HardwareDetector(context)
    private val pluginLocator = EnginePluginLocator(context)
    private val processManager = LlamaServerProcessManager()
    private val sseClient = OpenAiSseClient()
    private val scanner = SharedModelScanner()
    private val updater = GitHubSelfUpdater(context)

    private val sidecarIndex: SidecarIndex by lazy {
        runCatching {
            val raw = context.assets.open("sidecar-index.json").bufferedReader().use { it.readText() }
            json.decodeFromString<SidecarIndex>(raw)
        }.getOrDefault(SidecarIndex())
    }

    private var currentHfToken: String = ""
    private val hfClient by lazy {
        HuggingFaceClient(tokenProvider = { currentHfToken }, sidecarIndex = sidecarIndex)
    }

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val serverState: StateFlow<ServerState> = processManager.state
    val telemetry: StateFlow<RuntimeTelemetry> = processManager.telemetry
    val downloads: StateFlow<List<DownloadTaskState>> = downloadManager.tasks

    private val _hardware = MutableStateFlow(hardwareDetector.detectBaseProfile())
    val hardware: StateFlow<HardwareProfile> = _hardware.asStateFlow()

    private val _installedEngines = MutableStateFlow<List<InstalledEngine>>(emptyList())
    val installedEngines: StateFlow<List<InstalledEngine>> = _installedEngines.asStateFlow()

    private val _models = MutableStateFlow<List<ModelAsset>>(emptyList())
    val models: StateFlow<List<ModelAsset>> = _models.asStateFlow()

    private val _messages = MutableStateFlow<List<UiChatMessage>>(emptyList())
    val messages: StateFlow<List<UiChatMessage>> = _messages.asStateFlow()

    private val _pendingAttachmentDataUrl = MutableStateFlow<String?>(null)
    val pendingAttachmentDataUrl: StateFlow<String?> = _pendingAttachmentDataUrl.asStateFlow()

    private val _availableUpdates = MutableStateFlow<List<AvailableUpdate>>(emptyList())
    val availableUpdates: StateFlow<List<AvailableUpdate>> = _availableUpdates.asStateFlow()

    private val _updateProgress = MutableStateFlow<Float?>(null)
    val updateProgress: StateFlow<Float?> = _updateProgress.asStateFlow()

    private val _pendingPermissionUpdate = MutableStateFlow<AvailableUpdate?>(null)
    val pendingPermissionUpdate: StateFlow<AvailableUpdate?> = _pendingPermissionUpdate.asStateFlow()

    private var downloadedApkPendingInstall: File? = null

    private val _hfQuery = MutableStateFlow("")
    val hfQuery: StateFlow<String> = _hfQuery.asStateFlow()

    private val _hfFilter = MutableStateFlow(HfSearchFilter.ALL)
    val hfFilter: StateFlow<HfSearchFilter> = _hfFilter.asStateFlow()

    private val _hfResults = MutableStateFlow<List<HfModelSummary>>(emptyList())
    val hfResults: StateFlow<List<HfModelSummary>> = _hfResults.asStateFlow()

    private val _isSearchingHf = MutableStateFlow(false)
    val isSearchingHf: StateFlow<Boolean> = _isSearchingHf.asStateFlow()

    private val _exploreSheet = MutableStateFlow<ExploreSheetState?>(null)
    val exploreSheet: StateFlow<ExploreSheetState?> = _exploreSheet.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private var chatJob: Job? = null
    private var cachedRepoFiles: Pair<List<io.github.tokumeiesu.expressllama.core.hf.HfFileEntry>, List<String>>? = null

    private val localPort = 18080
    private val localApiKey = UUID.randomUUID().toString()

    init {
        viewModelScope.launch {
            settings.collect { s -> currentHfToken = s.hfToken }
        }
        refreshEnvironmentAndProbe()
        viewModelScope.launch {
            val s = settingsStore.settingsFlow.first()
            scanModels(s)
            if (s.autoCheckUpdates) checkForUpdates(silent = true)
        }
    }

    fun refreshEnvironmentAndProbe() {
        viewModelScope.launch {
            val engines = pluginLocator.findAll()
            _installedEngines.value = engines
            val base = hardwareDetector.detectBaseProfile()
            val preferred = engines.firstOrNull { it.variant == base.preferredEngineVariant } ?: engines.firstOrNull()
            // Silently probe --list-devices once to know whether Hexagon HTP / OpenCL / Vulkan are live.
            _hardware.value = if (preferred != null) {
                processManager.silentProbe(preferred, base)
            } else {
                base
            }
        }
    }

    fun scanModels(currentSettings: AppSettings = settings.value) {
        viewModelScope.launch {
            val dirs = listOf(currentSettings.modelsDir) + currentSettings.extraScanDirs
            runCatching { File(currentSettings.modelsDir).mkdirs() }
            _models.value = scanner.scanDirectories(dirs)
        }
    }

    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }

    fun createAllFilesAccessIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun previewConfigFor(model: ModelAsset): ResolvedLaunchConfig? {
        val engine = pickEngineForDevice() ?: return null
        val s = settings.value
        val ov = effectiveOverrides(model.id, s)
        return AutoAcceleratorSelector.resolve(
            hardware = _hardware.value,
            model = model,
            overrides = ov,
            engineNativeLibDir = engine.nativeLibDir,
            installedVariant = engine.variant,
            failures = s.failureHistory.toSet(),
            port = localPort,
            apiKey = localApiKey,
        )
    }

    private fun pickEngineForDevice(): InstalledEngine? =
        pluginLocator.pickPreferred(_hardware.value.preferredEngineVariant)

    private fun effectiveOverrides(modelId: String, s: AppSettings): ModelLaunchOverrides {
        val perModel = s.modelOverrides[modelId] ?: ModelLaunchOverrides()
        return perModel.copy(
            backend = if (perModel.backend != BackendType.AUTO) perModel.backend else s.defaultBackend,
            speculative = if (perModel.speculative != SpeculativeMode.AUTO) perModel.speculative else s.defaultSpeculative,
        )
    }

    fun loadModel(model: ModelAsset) {
        viewModelScope.launch {
            val engine = pickEngineForDevice()
            if (engine == null) {
                _statusMessage.value = "エンジンプラグインが未インストールです。設定画面から最新エンジンを取得してください。"
                return@launch
            }
            settingsStore.update { it.copy(activeModelId = model.id) }
            val s = settings.value
            val overrides = effectiveOverrides(model.id, s)
            val failedSet = s.failureHistory.toMutableSet()

            // Silent auto-fallback retry loop: try newest auto-selected config first;
            // if init fails, record failure and automatically fall back without showing terminal errors.
            repeat(3) {
                val cfg = AutoAcceleratorSelector.resolve(
                    hardware = _hardware.value,
                    model = model,
                    overrides = overrides,
                    engineNativeLibDir = engine.nativeLibDir,
                    installedVariant = engine.variant,
                    failures = failedSet,
                    port = localPort,
                    apiKey = localApiKey,
                )
                EngineForegroundService.start(context, "${model.displayName} (${cfg.badgeLabel})")
                val ok = processManager.start(engine, cfg, localPort)
                if (ok) {
                    _statusMessage.value = "${model.displayName} を準備しました (${cfg.badgeLabel})"
                    return@launch
                }
                failedSet += AccelerationFailureRecord(
                    modelId = model.id,
                    backend = cfg.backend,
                    speculative = cfg.speculative,
                    reason = "auto_fallback",
                )
                settingsStore.update { it.copy(failureHistory = failedSet.toList()) }
                if (overrides.backend != BackendType.AUTO && overrides.speculative != SpeculativeMode.AUTO) {
                    EngineForegroundService.stop(context)
                    return@launch
                }
            }
            EngineForegroundService.stop(context)
        }
    }

    fun stopServer() {
        chatJob?.cancel()
        processManager.stop()
        EngineForegroundService.stop(context)
    }

    fun attachImage(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@launch
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                _pendingAttachmentDataUrl.value = "data:$mime;base64,$b64"
            }.onFailure {
                _statusMessage.value = "画像の読み込みに失敗しました"
            }
        }
    }

    fun clearAttachment() {
        _pendingAttachmentDataUrl.value = null
    }

    fun sendMessage(userText: String) {
        val trimmed = userText.trim()
        if (trimmed.isEmpty() && _pendingAttachmentDataUrl.value == null) return
        val running = serverState.value as? ServerState.Running
        if (running == null) {
            _statusMessage.value = "先にモデルを選択してください"
            return
        }

        val attached = _pendingAttachmentDataUrl.value
        _pendingAttachmentDataUrl.value = null

        val userMsg = UiChatMessage(isUser = true, text = trimmed, imageDataUrl = attached)
        val assistantMsg = UiChatMessage(isUser = false, text = "", isStreaming = true)
        _messages.update { it + userMsg + assistantMsg }

        val history = buildList {
            add(ChatPayloadMessage(role = "system", content = settings.value.systemPrompt))
            for (m in _messages.value.dropLast(1)) {
                add(ChatPayloadMessage(if (m.isUser) "user" else "assistant", m.text, m.imageDataUrl))
            }
        }

        chatJob?.cancel()
        chatJob = viewModelScope.launch {
            sseClient.streamChat(running.port, localApiKey, history)
                .catch { e ->
                    _messages.update { list ->
                        list.map {
                            if (it.id == assistantMsg.id) {
                                it.copy(text = it.text.ifBlank { "応答エラー: ${e.message}" }, isStreaming = false)
                            } else it
                        }
                    }
                }
                .collect { delta ->
                    _messages.update { list ->
                        list.map {
                            if (it.id != assistantMsg.id) return@map it
                            when (delta) {
                                is io.github.tokumeiesu.expressllama.core.runtime.StreamDelta.Content ->
                                    it.copy(text = it.text + delta.text)
                                is io.github.tokumeiesu.expressllama.core.runtime.StreamDelta.Reasoning ->
                                    it.copy(reasoning = it.reasoning + delta.text)
                                is io.github.tokumeiesu.expressllama.core.runtime.StreamDelta.Speed ->
                                    it.copy(
                                        tokensPerSecond = delta.tokensPerSecond ?: it.tokensPerSecond,
                                        draftAcceptancePercent = delta.draftAcceptance ?: it.draftAcceptancePercent,
                                    )
                                io.github.tokumeiesu.expressllama.core.runtime.StreamDelta.Done ->
                                    it.copy(isStreaming = false)
                            }
                        }
                    }
                }
        }
    }

    fun stopGeneration() {
        chatJob?.cancel()
        _messages.update { list -> list.map { if (it.isStreaming) it.copy(isStreaming = false) else it } }
    }

    fun newChat() {
        stopGeneration()
        _messages.value = emptyList()
    }

    // ---- Hugging Face search & auto-sidecar resolution ----

    fun updateHfQuery(q: String) {
        _hfQuery.value = q
    }

    fun updateHfFilter(f: HfSearchFilter) {
        _hfFilter.value = f
        searchHuggingFace()
    }

    fun searchHuggingFace() {
        viewModelScope.launch {
            _isSearchingHf.value = true
            runCatching {
                hfClient.searchGgufModels(_hfQuery.value, _hfFilter.value)
            }.onSuccess { list ->
                _hfResults.value = list
            }.onFailure { e ->
                _statusMessage.value = "Hugging Face 検索に失敗しました: ${e.message}"
            }
            _isSearchingHf.value = false
        }
    }

    fun openExploreRepo(repoId: String) {
        viewModelScope.launch {
            _exploreSheet.value = ExploreSheetState(repoId = repoId, isLoading = true)
            runCatching {
                val details = hfClient.fetchRepoDetails(repoId)
                cachedRepoFiles = details
                val bundles = hfClient.groupQuantBundles(details.first)
                val recommended = pickRecommendedBundle(bundles)
                _exploreSheet.value = ExploreSheetState(
                    repoId = repoId,
                    isLoading = false,
                    bundles = bundles,
                    selectedBundle = recommended,
                )
                if (recommended != null) resolveSidecarsFor(repoId, recommended)
            }.onFailure { e ->
                _exploreSheet.value = ExploreSheetState(repoId = repoId, isLoading = false, error = e.message)
            }
        }
    }

    fun selectExploreBundle(bundle: QuantBundle) {
        val current = _exploreSheet.value ?: return
        _exploreSheet.value = current.copy(selectedBundle = bundle, downloadPlan = null, selectedSidecarPaths = emptySet())
        resolveSidecarsFor(current.repoId, bundle)
    }

    private fun resolveSidecarsFor(repoId: String, bundle: QuantBundle) {
        val cached = cachedRepoFiles ?: return
        viewModelScope.launch {
            _exploreSheet.update { it?.copy(isResolvingSidecars = true) }
            runCatching {
                hfClient.resolveDownloadPlan(repoId, bundle, cached.first, cached.second, enableRangeProbe = true)
            }.onSuccess { plan ->
                val defaultPaths = plan.sidecars.filter { it.selectedByDefault }.map { it.file.downloadUrl }.toSet()
                _exploreSheet.update {
                    it?.copy(
                        isResolvingSidecars = false,
                        downloadPlan = plan,
                        selectedSidecarPaths = defaultPaths,
                    )
                }
            }.onFailure {
                _exploreSheet.update { it?.copy(isResolvingSidecars = false) }
            }
        }
    }

    fun toggleExploreSidecar(sc: ResolvedSidecar) {
        _exploreSheet.update { st ->
            if (st == null) return@update null
            val next = st.selectedSidecarPaths.toMutableSet()
            if (sc.file.downloadUrl in next) next.remove(sc.file.downloadUrl) else next.add(sc.file.downloadUrl)
            st.copy(selectedSidecarPaths = next)
        }
    }

    fun startSelectedDownload() {
        val st = _exploreSheet.value ?: return
        val plan = st.downloadPlan ?: return
        val selected = plan.sidecars.filter { it.file.downloadUrl in st.selectedSidecarPaths }
        downloadManager.enqueuePlan(
            plan = plan,
            selectedSidecars = selected,
            modelsRootDir = settings.value.modelsDir,
            hfToken = settings.value.hfToken,
            onBatchCompleted = { scanModels() },
        )
        _exploreSheet.value = null
        _statusMessage.value = "本体と対応サイドカー (${selected.size}件) をダウンロード開始しました"
    }

    fun dismissExploreSheet() {
        _exploreSheet.value = null
    }

    private fun pickRecommendedBundle(bundles: List<QuantBundle>): QuantBundle? {
        val budget = _hardware.value.usableLlmRamBytes
        val fitting = bundles.filter { it.totalSizeBytes <= budget * 0.7 }
        return fitting.firstOrNull { it.quantLabel.contains("UD-Q4_K_XL", ignoreCase = true) }
            ?: fitting.firstOrNull { it.quantLabel.contains("Q4_0", ignoreCase = true) }
            ?: fitting.firstOrNull { it.quantLabel.contains("Q4_K_M", ignoreCase = true) }
            ?: fitting.lastOrNull()
            ?: bundles.firstOrNull()
    }

    // ---- GitHub Releases self-update & unknown-sources permission flow ----

    fun checkForUpdates(silent: Boolean = false) {
        viewModelScope.launch {
            val repo = settings.value.githubRepo.trim().ifBlank { BuildConfig.DEFAULT_GITHUB_REPO }
            val preferredVariant = _hardware.value.preferredEngineVariant
            val installedBuild = pluginLocator.find(preferredVariant)?.llamaBuild ?: 0
            val urls = listOf(
                "https://github.com/$repo/releases/latest/download/manifest.json",
                "https://github.com/$repo/releases/download/engine-${preferredVariant.id}-latest/manifest.json",
            )
            val updates = updater.fetchUpdates(
                manifestUrls = urls,
                currentAppVersionCode = BuildConfig.VERSION_CODE,
                preferredVariant = preferredVariant,
                installedEngineBuild = installedBuild,
            )
            _availableUpdates.value = updates
            if (!silent) {
                _statusMessage.value = if (updates.isEmpty()) "すべて最新バージョンです" else "${updates.size}件の更新があります"
            }
        }
    }

    fun startUpdate(update: AvailableUpdate) {
        viewModelScope.launch {
            runCatching {
                _updateProgress.value = 0f
                val apk = updater.downloadAndVerifyApk(update) { dl, total ->
                    _updateProgress.value = if (total > 0L) dl.toFloat() / total.toFloat() else null
                }
                _updateProgress.value = null
                if (!updater.canRequestPackageInstalls()) {
                    downloadedApkPendingInstall = apk
                    _pendingPermissionUpdate.value = update
                    return@launch
                }
                updater.installApk(apk)
            }.onFailure { e ->
                _updateProgress.value = null
                _statusMessage.value = "更新に失敗しました: ${e.message}"
            }
        }
    }

    fun openUnknownSourcesPermission() {
        context.startActivity(updater.createUnknownSourcesSettingsIntent())
    }

    fun dismissPermissionDialog() {
        _pendingPermissionUpdate.value = null
    }

    fun onActivityResumed() {
        refreshEnvironmentAndProbe()
        val apk = downloadedApkPendingInstall
        if (apk != null && apk.exists() && updater.canRequestPackageInstalls()) {
            downloadedApkPendingInstall = null
            _pendingPermissionUpdate.value = null
            runCatching { updater.installApk(apk) }
                .onFailure { _statusMessage.value = "インストール開始に失敗しました: ${it.message}" }
        }
    }

    fun rollbackEnginePlugin(variant: EngineVariant) {
        context.startActivity(updater.createUninstallEngineIntent(variant))
    }

    // ---- Settings & optional manual overrides ----

    fun saveModelOverride(modelId: String, overrides: ModelLaunchOverrides) {
        viewModelScope.launch {
            settingsStore.update { s ->
                s.copy(
                    modelOverrides = s.modelOverrides + (modelId to overrides),
                    failureHistory = s.failureHistory.filterNot { it.modelId == modelId },
                )
            }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            settingsStore.update(transform)
            scanModels()
        }
    }

    fun dismissStatusMessage() {
        _statusMessage.value = null
    }

    fun dismissUpdateBanner() {
        _availableUpdates.value = emptyList()
    }
}
