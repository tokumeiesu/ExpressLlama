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
import io.github.tokumeiesu.expressllama.core.hf.HfFileEntry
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
import io.github.tokumeiesu.expressllama.core.model.EngineCapabilities
import io.github.tokumeiesu.expressllama.core.model.FeatureDefinition
import io.github.tokumeiesu.expressllama.core.model.EngineVariant
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import io.github.tokumeiesu.expressllama.core.model.ModelAsset
import io.github.tokumeiesu.expressllama.core.model.ModelLaunchOverrides
import io.github.tokumeiesu.expressllama.core.model.ReasoningParser
import io.github.tokumeiesu.expressllama.core.model.ResolvedLaunchConfig
import io.github.tokumeiesu.expressllama.core.model.SpeculativeMode
import io.github.tokumeiesu.expressllama.core.runtime.ChatPayloadMessage
import io.github.tokumeiesu.expressllama.core.runtime.EnginePluginLocator
import io.github.tokumeiesu.expressllama.core.runtime.FailureKind
import io.github.tokumeiesu.expressllama.core.runtime.HardwareDetector
import io.github.tokumeiesu.expressllama.core.runtime.InstalledEngine
import io.github.tokumeiesu.expressllama.core.runtime.LlamaServerProcessManager
import io.github.tokumeiesu.expressllama.core.runtime.OpenAiSseClient
import io.github.tokumeiesu.expressllama.core.runtime.RuntimeTelemetry
import io.github.tokumeiesu.expressllama.core.runtime.ServerState
import io.github.tokumeiesu.expressllama.core.runtime.SharedModelScanner
import io.github.tokumeiesu.expressllama.core.runtime.StreamDelta
import io.github.tokumeiesu.expressllama.core.updater.AvailableUpdate
import io.github.tokumeiesu.expressllama.core.updater.GitHubSelfUpdater
import io.github.tokumeiesu.expressllama.data.AppSettings
import io.github.tokumeiesu.expressllama.data.AppSettingsStore
import io.github.tokumeiesu.expressllama.data.DownloadTaskState
import io.github.tokumeiesu.expressllama.data.EngineForegroundService
import io.github.tokumeiesu.expressllama.data.ModelDownloadManager
import io.github.tokumeiesu.expressllama.data.UpdateCheckWorker
import io.github.tokumeiesu.expressllama.data.db.ChatDao
import io.github.tokumeiesu.expressllama.data.db.ChatMessageEntity
import io.github.tokumeiesu.expressllama.data.db.ConversationEntity
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.UUID
import javax.inject.Inject
import android.provider.OpenableColumns

data class PendingFileAttachment(
    val id: String = UUID.randomUUID().toString(),
    val fileName: String,
    val content: String,
    val sizeBytes: Long,
)

data class UiChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val reasoning: String = "",
    val imageDataUrl: String? = null,
    val tokensPerSecond: Double? = null,
    val draftAcceptancePercent: Double? = null,
    val isStreaming: Boolean = false,
    val isThinkingInProgress: Boolean = false,
)

data class ExploreSheetState(
    val repoId: String,
    val isLoading: Boolean = true,
    val error: String? = null,
    val bundles: List<QuantBundle> = emptyList(),
    val selectedBundle: QuantBundle? = null,
    val downloadPlan: ModelDownloadPlan? = null,
    val companionOnlyItems: List<ResolvedSidecar> = emptyList(),
    val selectedSidecarPaths: Set<String> = emptySet(),
    val isResolvingSidecars: Boolean = false,
)

@HiltViewModel
class MainViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settingsStore: AppSettingsStore,
    private val downloadManager: ModelDownloadManager,
    private val chatDao: ChatDao,
) : ViewModel() {

    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient = OkHttpClient()
    private val hardwareDetector = HardwareDetector(context)
    private val pluginLocator = EnginePluginLocator(context)
    private val processManager = LlamaServerProcessManager()
    private val sseClient = OpenAiSseClient()
    private val scanner = SharedModelScanner()
    private val updater = GitHubSelfUpdater(context)

    private var activeSidecarIndex: SidecarIndex = SidecarIndex()
    private var currentHfToken: String = ""

    private fun createHfClient(): HuggingFaceClient =
        HuggingFaceClient(
            httpClient = httpClient,
            tokenProvider = { currentHfToken },
            sidecarIndex = activeSidecarIndex,
        )

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val conversations: StateFlow<List<ConversationEntity>> = chatDao.observeConversations()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val serverState: StateFlow<ServerState> = processManager.state
    val serverProps = processManager.serverProps
    val telemetry: StateFlow<RuntimeTelemetry> = processManager.telemetry
    val engineCapabilities: StateFlow<EngineCapabilities> = processManager.capabilities
    val downloads: StateFlow<List<DownloadTaskState>> = downloadManager.tasks

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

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

    private val _pendingFileAttachments = MutableStateFlow<List<PendingFileAttachment>>(emptyList())
    val pendingFileAttachments: StateFlow<List<PendingFileAttachment>> = _pendingFileAttachments.asStateFlow()

    private val _availableUpdates = MutableStateFlow<List<AvailableUpdate>>(emptyList())
    val availableUpdates: StateFlow<List<AvailableUpdate>> = _availableUpdates.asStateFlow()

    private val _updateProgress = MutableStateFlow<Float?>(null)
    val updateProgress: StateFlow<Float?> = _updateProgress.asStateFlow()

    private val _pendingPermissionUpdate = MutableStateFlow<AvailableUpdate?>(null)
    val pendingPermissionUpdate: StateFlow<AvailableUpdate?> = _pendingPermissionUpdate.asStateFlow()

    private var downloadedApkPendingInstall: File? = null

    private val _hfQuery = MutableStateFlow("")
    val hfQuery: StateFlow<String> = _hfQuery.asStateFlow()

    private val _selectedFeatureFilterId = MutableStateFlow<String?>(null)
    val selectedFeatureFilterId: StateFlow<String?> = _selectedFeatureFilterId.asStateFlow()

    private val _activeFeatures = MutableStateFlow<List<FeatureDefinition>>(emptyList())
    val activeFeatures: StateFlow<List<FeatureDefinition>> = _activeFeatures.asStateFlow()

    private val _hfResults = MutableStateFlow<List<HfModelSummary>>(emptyList())
    val hfResults: StateFlow<List<HfModelSummary>> = _hfResults.asStateFlow()

    private val _isSearchingHf = MutableStateFlow(false)
    val isSearchingHf: StateFlow<Boolean> = _isSearchingHf.asStateFlow()

    private val _exploreSheet = MutableStateFlow<ExploreSheetState?>(null)
    val exploreSheet: StateFlow<ExploreSheetState?> = _exploreSheet.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private var chatJob: Job? = null
    private var cachedRepoFiles: Pair<List<HfFileEntry>, List<String>>? = null

    private val localPort = 18080
    private val ephemeralApiKey = UUID.randomUUID().toString()

    init {
        activeSidecarIndex = loadBundledSidecarIndex()
        refreshActiveFeatures()
        viewModelScope.launch {
            settings.collect { s ->
                currentHfToken = s.hfToken
                if (s.cachedSidecarIndexJson.isNotBlank()) {
                    runCatching { json.decodeFromString<SidecarIndex>(s.cachedSidecarIndexJson) }
                        .onSuccess {
                            activeSidecarIndex = it
                            refreshActiveFeatures()
                        }
                }
            }
        }
        viewModelScope.launch {
            engineCapabilities.collect { refreshActiveFeatures() }
        }
        refreshEnvironmentAndProbe()
        viewModelScope.launch {
            val s = settingsStore.settingsFlow.first()
            UpdateCheckWorker.schedule(context, s.autoCheckUpdates)
            scanModels(s)
            restoreLatestConversation()
            if (s.autoCheckUpdates) checkForUpdates(silent = true)
        }
    }

    private fun refreshActiveFeatures() {
        _activeFeatures.value = EngineCapabilities.mergeFeatureDefinitions(
            engineFeatures = engineCapabilities.value.discoveredFeatures,
            indexFeatures = activeSidecarIndex.featureDefinitions,
        )
    }

    private fun loadBundledSidecarIndex(): SidecarIndex = runCatching {
        val raw = context.assets.open("sidecar-index.json").bufferedReader().use { it.readText() }
        json.decodeFromString<SidecarIndex>(raw)
    }.getOrDefault(SidecarIndex())

    private suspend fun restoreLatestConversation() {
        val list = chatDao.observeConversations().first()
        val latest = list.firstOrNull() ?: return
        selectConversation(latest.id)
    }

    fun selectConversation(conversationId: String) {
        viewModelScope.launch {
            stopGeneration()
            _activeConversationId.value = conversationId
            val entities = chatDao.getMessages(conversationId)
            _messages.value = entities.map { e ->
                UiChatMessage(
                    id = e.id,
                    isUser = e.isUser,
                    text = e.text,
                    reasoning = e.reasoning,
                    imageDataUrl = e.imageDataUrl,
                    tokensPerSecond = e.tokensPerSecond,
                    draftAcceptancePercent = e.draftAcceptancePercent,
                )
            }
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            chatDao.deleteConversation(conversationId)
            if (_activeConversationId.value == conversationId) {
                _activeConversationId.value = null
                _messages.value = emptyList()
            }
        }
    }

    fun refreshEnvironmentAndProbe() {
        viewModelScope.launch {
            val engines = pluginLocator.findAll()
            _installedEngines.value = engines
            val maxBuild = engines.maxOfOrNull { it.llamaBuild } ?: 0
            val currentSettings = settingsStore.settingsFlow.first()
            val engineUpgraded = maxBuild > currentSettings.lastSeenEngineBuild && maxBuild > 0
            val appUpgraded = BuildConfig.VERSION_CODE > currentSettings.lastSeenAppVersionCode
            if (engineUpgraded || appUpgraded) {
                settingsStore.update {
                    it.copy(
                        lastSeenEngineBuild = if (engineUpgraded) maxBuild else it.lastSeenEngineBuild,
                        lastSeenAppVersionCode = BuildConfig.VERSION_CODE,
                        failureHistory = emptyList(),
                    )
                }
            }
            val base = hardwareDetector.detectBaseProfile()
            val preferred = engines.firstOrNull { it.variant == base.preferredEngineVariant } ?: engines.firstOrNull()
            if (preferred != null) {
                preferred.capabilitiesJson?.let { raw ->
                    runCatching {
                        json.decodeFromString<io.github.tokumeiesu.expressllama.core.updater.EngineCapabilitiesManifest>(raw)
                    }.onSuccess { cap ->
                        processManager.mergeCapabilitiesFromManifest(
                            EngineCapabilities.fromManifest(
                                specTypes = cap.speculativeTypes,
                                flags = cap.supportedFlags.toSet(),
                                engineBuild = preferred.llamaBuild,
                            ),
                        )
                    }
                }
            }
            _hardware.value = if (preferred != null) {
                processManager.silentProbe(preferred, base, shimDir = linkerShimDir())
            } else {
                base
            }
        }
    }

    fun scanModels(currentSettings: AppSettings = settings.value) {
        viewModelScope.launch {
            val dirs = listOf(currentSettings.modelsDir) + currentSettings.extraScanDirs
            runCatching { File(currentSettings.modelsDir).mkdirs() }
            _models.value = scanner.scanDirectories(dirs, activeSidecarIndex.companionRules)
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

    fun localServerEndpoint(): String {
        val s = settings.value
        val host = if (s.exposeLanApi) findLanIpAddress() ?: "0.0.0.0" else "127.0.0.1"
        return "http://$host:$localPort/v1"
    }

    private fun currentApiKey(s: AppSettings): String =
        if (s.exposeLanApi && s.lanApiKey.isNotBlank()) s.lanApiKey else ephemeralApiKey

    private fun currentHost(s: AppSettings): String =
        if (s.exposeLanApi) "0.0.0.0" else "127.0.0.1"

    private fun findLanIpAddress(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
            ?.hostAddress
    }.getOrNull()

    private fun openClCacheDir(): String =
        File(context.cacheDir, "opencl-cache").apply { mkdirs() }.absolutePath

    private fun linkerShimDir(): File =
        File(context.noBackupFilesDir, "linker-shim").apply { mkdirs() }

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
            host = currentHost(s),
            apiKey = currentApiKey(s),
            engineCapabilities = engineCapabilities.value,
            openClCacheDir = openClCacheDir(),
        )
    }

    private fun pickEngineForDevice(): InstalledEngine? =
        pluginLocator.pickPreferred(_hardware.value.preferredEngineVariant)

    fun maxTokensLimitFor(model: ModelAsset?): Int =
        model?.maxContextLength?.takeIf { it > 0 } ?: 16384

    private fun effectiveOverrides(modelId: String, s: AppSettings): ModelLaunchOverrides {
        val perModel = s.modelOverrides[modelId] ?: ModelLaunchOverrides()
        val specId = if (perModel.speculativeTypeId != "auto") perModel.speculativeTypeId else s.defaultSpeculativeTypeId
        return perModel.copy(
            backend = if (perModel.backend != BackendType.AUTO) perModel.backend else s.defaultBackend,
            speculative = if (perModel.speculative != SpeculativeMode.AUTO) perModel.speculative else s.defaultSpeculative,
            speculativeTypeId = specId,
        )
    }

    fun loadModel(model: ModelAsset) {
        viewModelScope.launch {
            val engine = pickEngineForDevice()
            if (engine == null) {
                _statusMessage.value = "エンジンプラグインが未インストールです。設定画面から最新エンジンを取得してください。"
                return@launch
            }
            if (model.hasMissingShards) {
                _statusMessage.value = "分割 GGUF が不足しています (${model.shardPaths.size}/${model.expectedShardCount})。全シャードを同じフォルダへ配置してください。"
                return@launch
            }
            settingsStore.update { it.copy(activeModelId = model.id) }
            val s = settings.value
            val baseOverrides = effectiveOverrides(model.id, s)
            var currentOverrides = baseOverrides
            val failedSet = s.failureHistory.toMutableSet()
            var forceNoHost = false
            var forceAdrenoLargeBuffer = false
            var forceDisableCompanions = false
            var triedDisableOptional = false
            var triedSafeMemory = false

            for (attempt in 0 until 4) {
                val cfg = AutoAcceleratorSelector.resolve(
                    hardware = _hardware.value,
                    model = model,
                    overrides = currentOverrides,
                    engineNativeLibDir = engine.nativeLibDir,
                    installedVariant = engine.variant,
                    failures = failedSet,
                    port = localPort,
                    host = currentHost(s),
                    apiKey = currentApiKey(s),
                    engineCapabilities = engineCapabilities.value,
                    openClCacheDir = openClCacheDir(),
                    forceNoHost = forceNoHost,
                    forceAdrenoLargeBuffer = forceAdrenoLargeBuffer,
                    forceDisableCompanions = forceDisableCompanions,
                )
                EngineForegroundService.start(context, "${model.displayName} (${cfg.badgeLabel})")
                val ok = processManager.start(engine, cfg, localPort, apiKey = currentApiKey(s))
                if (ok) {
                    _statusMessage.value = "${model.displayName} を準備しました (${cfg.badgeLabel})"
                    return@launch
                }

                val failState = serverState.value as? ServerState.Failed
                val kind = failState?.failureKind ?: FailureKind.UNKNOWN

                // If a dynamic library was missing at execve time, re-probe once to refresh extraLibDirs without poisoning failureHistory.
                if (kind == FailureKind.LINKER_ERROR) {
                    if (attempt == 0) {
                        val base = hardwareDetector.detectBaseProfile()
                        _hardware.value = processManager.silentProbe(engine, base, shimDir = linkerShimDir())
                        if (_hardware.value.extraLibDirs.isNotEmpty() || _hardware.value.hexagonExtraLibDirs.isNotEmpty()) {
                            continue
                        }
                    }
                    EngineForegroundService.stop(context)
                    return@launch
                }

                // Never downgrade backend or poison failureHistory for file/shard/flag errors.
                if (kind == FailureKind.MISSING_FILE_OR_SHARD || kind == FailureKind.INVALID_FLAG) {
                    EngineForegroundService.stop(context)
                    return@launch
                }

                // 1) Try disabling optional companions / speculative decoding while staying on the same GPU/NPU.
                if ((kind == FailureKind.COMPANION_OR_SPEC || kind == FailureKind.UNKNOWN) && !triedDisableOptional) {
                    val hasOptional = cfg.appliedCompanions.isNotEmpty() || cfg.speculative != SpeculativeMode.NONE
                    if (hasOptional) {
                        triedDisableOptional = true
                        forceDisableCompanions = true
                        currentOverrides = currentOverrides.copy(
                            speculative = SpeculativeMode.NONE,
                            speculativeTypeId = "none",
                        )
                        continue
                    }
                }

                // 2) Try safer memory settings on the same accelerator before falling back to CPU/other backend.
                if (kind == FailureKind.MEMORY_OR_MMAP && !triedSafeMemory && cfg.backend != BackendType.CPU) {
                    triedSafeMemory = true
                    if (cfg.backend == BackendType.OPENCL_ADRENO) forceAdrenoLargeBuffer = true
                    if (cfg.backend == BackendType.HEXAGON_HTP) forceNoHost = true
                    if (cfg.loadMode == io.github.tokumeiesu.expressllama.core.model.LoadMode.MMAP && !model.hasPerLayerEmbeddingsOrEngram) {
                        currentOverrides = currentOverrides.copy(loadMode = io.github.tokumeiesu.expressllama.core.model.LoadMode.NONE)
                    }
                    continue
                }

                // 3) Respect explicit manual backend override instead of silently dropping to CPU.
                if (baseOverrides.backend != BackendType.AUTO) {
                    EngineForegroundService.stop(context)
                    return@launch
                }

                // 4) Record failure only for genuine backend/unresolved runtime failures.
                if (kind == FailureKind.BACKEND_ERROR || kind == FailureKind.UNKNOWN) {
                    failedSet += AccelerationFailureRecord(
                        modelId = model.id,
                        backend = cfg.backend,
                        speculative = cfg.speculative,
                        reason = failState?.conciseError?.take(80) ?: kind.name.lowercase(),
                    )
                    settingsStore.update { it.copy(failureHistory = failedSet.toList()) }
                } else {
                    EngineForegroundService.stop(context)
                    return@launch
                }
                if (cfg.backend == BackendType.CPU) {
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

    fun removeFileAttachment(id: String) {
        _pendingFileAttachments.update { list -> list.filterNot { it.id == id } }
    }

    fun attachDocument(uri: Uri) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = queryDisplayName(uri) ?: "attached_file"
                    if (fileName.endsWith(".gguf", ignoreCase = true)) {
                        val targetDir = settings.value.activeModelId
                            ?.let { id -> _models.value.firstOrNull { it.id == id }?.primaryFilePath }
                            ?.let { File(it).parentFile }
                            ?: File(settings.value.modelsDir)
                        targetDir.mkdirs()
                        val dest = File(targetDir, fileName)
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            dest.outputStream().use { output -> input.copyTo(output) }
                        } ?: error("ファイルを読み込めませんでした")
                        scanModels()
                        _statusMessage.value = "GGUF を追加しました: ${dest.name}"
                        return@runCatching
                    }

                    val mime = context.contentResolver.getType(uri).orEmpty()
                    if (mime.startsWith("image/")) {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: error("画像を読み込めませんでした")
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        _pendingAttachmentDataUrl.value = "data:$mime;base64,$b64"
                        return@runCatching
                    }

                    val maxBytes = 256 * 1024
                    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                        val buf = ByteArray(maxBytes + 1)
                        var total = 0
                        while (total < buf.size) {
                            val n = input.read(buf, total, buf.size - total)
                            if (n <= 0) break
                            total += n
                        }
                        buf.copyOf(total)
                    } ?: error("ファイルを読み込めませんでした")

                    val truncated = bytes.size > maxBytes
                    val textBytes = if (truncated) bytes.copyOf(maxBytes) else bytes
                    if (textBytes.take(512).count { it == 0.toByte() } > 2) {
                        _statusMessage.value = "バイナリ形式（$fileName）は直接読み込めません。画像・テキスト・GGUF に対応しています。"
                        return@runCatching
                    }
                    val content = String(textBytes, Charsets.UTF_8) +
                        if (truncated) "\n...(256 KB を超えたため以降を省略)" else ""
                    _pendingFileAttachments.update { list ->
                        list + PendingFileAttachment(
                            fileName = fileName,
                            content = content,
                            sizeBytes = textBytes.size.toLong(),
                        )
                    }
                }.onFailure { e ->
                    _statusMessage.value = "ファイル添付に失敗しました: ${e.message}"
                }
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')
    }.getOrNull()

    fun sendMessage(userText: String) {
        val trimmed = userText.trim()
        val files = _pendingFileAttachments.value
        if (trimmed.isEmpty() && _pendingAttachmentDataUrl.value == null && files.isEmpty()) return
        val running = serverState.value as? ServerState.Running
        if (running == null) {
            _statusMessage.value = "先にモデルを選択してください"
            return
        }

        val attached = _pendingAttachmentDataUrl.value
        _pendingAttachmentDataUrl.value = null
        _pendingFileAttachments.value = emptyList()

        val combinedText = buildString {
            if (files.isNotEmpty()) {
                for (f in files) {
                    appendLine("[添付ファイル: ${f.fileName}]")
                    appendLine("```")
                    appendLine(f.content)
                    appendLine("```")
                    appendLine()
                }
            }
            if (trimmed.isNotEmpty()) {
                append(trimmed)
            } else if (files.isNotEmpty()) {
                append("添付したファイルの内容を確認してください。")
            }
        }

        val activeModel = _models.value.firstOrNull { it.id == settings.value.activeModelId }
        val now = System.currentTimeMillis()
        val convId = _activeConversationId.value ?: UUID.randomUUID().toString().also {
            _activeConversationId.value = it
        }
        val isNewConversation = _messages.value.isEmpty()

        val userMsg = UiChatMessage(isUser = true, text = combinedText, imageDataUrl = attached)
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
            if (isNewConversation) {
                val title = trimmed.ifBlank { files.firstOrNull()?.fileName ?: "画像チャット" }.take(32)
                chatDao.upsertConversation(
                    ConversationEntity(
                        id = convId,
                        title = title,
                        modelId = activeModel?.id,
                        modelName = activeModel?.displayName,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            } else {
                chatDao.touchConversation(convId, now, activeModel?.id, activeModel?.displayName)
            }
            chatDao.upsertMessage(
                ChatMessageEntity(
                    id = userMsg.id,
                    conversationId = convId,
                    isUser = true,
                    text = userMsg.text,
                    reasoning = "",
                    imageDataUrl = userMsg.imageDataUrl,
                    tokensPerSecond = null,
                    draftAcceptancePercent = null,
                    createdAt = now,
                ),
            )

            var rawContent = ""
            var externalReasoning = ""
            var tps: Double? = null
            var accept: Double? = null

            val curSettings = settings.value
            val perModel = activeModel?.id?.let { curSettings.modelOverrides[it] }
            val props = serverProps.value
            val modelCap = maxTokensLimitFor(activeModel)
            val effectiveTemp = (perModel?.temperature ?: curSettings.temperature).toDouble()
            val effectiveMaxTokens = (perModel?.maxTokens?.takeIf { it > 0 } ?: curSettings.maxTokens)
                .coerceIn(64, modelCap)
            val effectiveEffort = perModel?.reasoningEffort?.takeIf { effort ->
                val allowed = props?.selectableEffortLevels.orEmpty()
                allowed.isEmpty() || effort.equals("auto", ignoreCase = true) || effort in allowed
            }

            sseClient.streamChat(
                port = running.port,
                apiKey = currentApiKey(curSettings),
                messages = history,
                temperature = effectiveTemp,
                maxTokens = effectiveMaxTokens,
                reasoningEffort = effectiveEffort,
                hasEffortLevels = props?.reasoningEffortLevels?.isNotEmpty() == true,
            )
                .catch { e ->
                    val errText = rawContent.ifBlank { "応答エラー: ${e.message}" }
                    _messages.update { list ->
                        list.map {
                            if (it.id == assistantMsg.id) {
                                it.copy(text = errText, isStreaming = false, isThinkingInProgress = false)
                            } else it
                        }
                    }
                    chatDao.upsertMessage(
                        ChatMessageEntity(
                            id = assistantMsg.id,
                            conversationId = convId,
                            isUser = false,
                            text = errText,
                            reasoning = externalReasoning,
                            imageDataUrl = null,
                            tokensPerSecond = tps,
                            draftAcceptancePercent = accept,
                            createdAt = now + 1,
                        ),
                    )
                }
                .collect { delta ->
                    when (delta) {
                        is StreamDelta.Content -> rawContent += delta.text
                        is StreamDelta.Reasoning -> externalReasoning += delta.text
                        is StreamDelta.Speed -> {
                            tps = delta.tokensPerSecond ?: tps
                            accept = delta.draftAcceptance ?: accept
                        }
                        StreamDelta.Done -> Unit
                    }
                    val parsed = ReasoningParser.split(rawContent, externalReasoning)
                    val done = delta is StreamDelta.Done
                    _messages.update { list ->
                        list.map {
                            if (it.id != assistantMsg.id) return@map it
                            it.copy(
                                text = parsed.visibleText,
                                reasoning = parsed.reasoningText,
                                tokensPerSecond = tps,
                                draftAcceptancePercent = accept,
                                isStreaming = !done,
                                isThinkingInProgress = !done && parsed.isThinkingInProgress,
                            )
                        }
                    }
                    if (done) {
                        chatDao.upsertMessage(
                            ChatMessageEntity(
                                id = assistantMsg.id,
                                conversationId = convId,
                                isUser = false,
                                text = parsed.visibleText,
                                reasoning = parsed.reasoningText,
                                imageDataUrl = null,
                                tokensPerSecond = tps,
                                draftAcceptancePercent = accept,
                                createdAt = System.currentTimeMillis(),
                            ),
                        )
                        chatDao.touchConversation(convId, System.currentTimeMillis(), activeModel?.id, activeModel?.displayName)
                    }
                }
        }
    }

    fun stopGeneration() {
        chatJob?.cancel()
        _messages.update { list ->
            list.map { if (it.isStreaming) it.copy(isStreaming = false, isThinkingInProgress = false) else it }
        }
    }

    fun newChat() {
        stopGeneration()
        _activeConversationId.value = null
        _messages.value = emptyList()
    }

    // ---- Hugging Face search & auto-sidecar resolution ----

    fun updateHfQuery(q: String) {
        _hfQuery.value = q
    }

    fun selectHfFeatureFilter(featureId: String?) {
        _selectedFeatureFilterId.value = featureId
        searchHuggingFace()
    }

    fun searchHuggingFace() {
        viewModelScope.launch {
            _isSearchingHf.value = true
            val token = _selectedFeatureFilterId.value?.let { fid ->
                _activeFeatures.value.firstOrNull { it.id == fid }?.searchQueryToken
            }
            runCatching {
                createHfClient().searchGgufModels(query = _hfQuery.value, searchToken = token)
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
                val client = createHfClient()
                val details = client.fetchRepoDetails(repoId)
                cachedRepoFiles = details
                val bundles = client.groupQuantBundles(details.first)
                val recommended = pickRecommendedBundle(bundles)
                val companionOnly = if (bundles.isEmpty()) {
                    client.extractRepoCompanions(repoId, details.first)
                } else {
                    emptyList()
                }
                val defaultCompanionUrls = companionOnly.filter { it.selectedByDefault }.map { it.file.downloadUrl }.toSet()
                _exploreSheet.value = ExploreSheetState(
                    repoId = repoId,
                    isLoading = false,
                    bundles = bundles,
                    selectedBundle = recommended,
                    companionOnlyItems = companionOnly,
                    selectedSidecarPaths = defaultCompanionUrls,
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
                createHfClient().resolveDownloadPlan(repoId, bundle, cached.first, cached.second, enableRangeProbe = true)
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
        val s = settings.value
        val plan = st.downloadPlan
        if (plan != null) {
            val selected = plan.sidecars.filter { it.file.downloadUrl in st.selectedSidecarPaths }
            val err = downloadManager.enqueuePlan(
                plan = plan,
                selectedSidecars = selected,
                modelsRootDir = s.modelsDir,
                hfToken = s.hfToken,
                wifiOnly = s.wifiOnlyDownloads,
                onBatchCompleted = { scanModels() },
            )
            if (err != null) {
                _statusMessage.value = err
            } else {
                _exploreSheet.value = null
                _statusMessage.value = "本体と対応ファイル (${selected.size}件) をダウンロード開始しました"
            }
        } else if (st.companionOnlyItems.isNotEmpty()) {
            val selected = st.companionOnlyItems.filter { it.file.downloadUrl in st.selectedSidecarPaths }
            val err = downloadManager.enqueueCompanionsOnly(
                repoId = st.repoId,
                selectedSidecars = selected,
                modelsRootDir = s.modelsDir,
                hfToken = s.hfToken,
                wifiOnly = s.wifiOnlyDownloads,
                onBatchCompleted = { scanModels() },
            )
            if (err != null) {
                _statusMessage.value = err
            } else {
                _exploreSheet.value = null
                _statusMessage.value = "アダプタ / 同梱ファイル (${selected.size}件) をダウンロード開始しました"
            }
        }
    }

    fun pauseDownload(taskId: String) = downloadManager.pauseTask(taskId)
    fun resumeOrRetryDownload(taskId: String) = downloadManager.resumeOrRetryTask(taskId)
    fun removeDownload(taskId: String) = downloadManager.removeTask(taskId)
    fun clearFinishedDownloads() = downloadManager.clearFinished()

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

    // ---- GitHub Releases self-update & sidecar index refresh ----

    fun refreshSidecarIndexFromGitHub() {
        viewModelScope.launch {
            val repo = settings.value.githubRepo.trim().ifBlank { BuildConfig.DEFAULT_GITHUB_REPO }
            val url = "https://raw.githubusercontent.com/$repo/main/sidecar-index.json"
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                        if (!resp.isSuccessful) error("HTTP ${resp.code}")
                        val body = resp.body?.string().orEmpty()
                        val parsed = json.decodeFromString<SidecarIndex>(body)
                        body to parsed
                    }
                }
            }
            result.onSuccess { (raw, parsed) ->
                activeSidecarIndex = parsed
                refreshActiveFeatures()
                settingsStore.update { it.copy(cachedSidecarIndexJson = raw) }
                scanModels()
                _statusMessage.value = "機能定義・索引を更新しました (定義 ${parsed.featureDefinitions.size}件 / ルール ${parsed.companionRules.size}件 / 索引 ${parsed.entries.size}件)"
            }.onFailure { e ->
                _statusMessage.value = "サイドカー索引の更新に失敗しました: ${e.message}"
            }
        }
    }

    fun checkForUpdates(silent: Boolean = false) {
        viewModelScope.launch {
            val repo = settings.value.githubRepo.trim().ifBlank { BuildConfig.DEFAULT_GITHUB_REPO }
            val preferredVariant = _hardware.value.preferredEngineVariant
            val installedBuild = pluginLocator.find(preferredVariant)?.llamaBuild ?: 0
            val urls = listOf(
                "https://github.com/$repo/releases/download/app-latest/manifest.json",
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

    fun setModelReasoningEffort(modelId: String, effort: String?) {
        val current = settings.value.modelOverrides[modelId] ?: ModelLaunchOverrides()
        saveModelOverride(modelId, current.copy(reasoningEffort = effort?.takeIf { it.isNotBlank() && it != "auto" }))
    }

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
            val prevAuto = settings.value.autoCheckUpdates
            settingsStore.update(transform)
            val next = settingsStore.settingsFlow.first()
            if (prevAuto != next.autoCheckUpdates) {
                UpdateCheckWorker.schedule(context, next.autoCheckUpdates)
            }
            scanModels(next)
        }
    }

    fun addExtraScanDir(path: String) {
        val clean = path.trim()
        if (clean.isEmpty()) return
        updateSettings { s ->
            if (clean in s.extraScanDirs) s else s.copy(extraScanDirs = s.extraScanDirs + clean)
        }
    }

    fun removeExtraScanDir(path: String) {
        updateSettings { s -> s.copy(extraScanDirs = s.extraScanDirs.filterNot { it == path }) }
    }

    fun clearFailureHistory() {
        updateSettings { it.copy(failureHistory = emptyList()) }
        _statusMessage.value = "自動フォールバック履歴をリセットしました"
    }

    fun buildDiagnosticReport(): String {
        val hw = _hardware.value
        val engs = _installedEngines.value
        val s = settings.value
        val state = serverState.value
        return buildString {
            appendLine("=== ExpressLlama Diagnostic Report ===")
            appendLine("App: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("SoC: ${hw.socManufacturer} ${hw.socModel} (hw=${hw.hardwareName})")
            appendLine("GPU: ${hw.gpuVendor} / ${hw.gpuName}")
            appendLine("RAM: total=${formatBytes(hw.totalRamBytes)} avail=${formatBytes(hw.availableRamBytes)} cores=${hw.cpuCores}")
            appendLine("Probe: HTP=${hw.hexagonProbeOk}(${hw.htpArch ?: "-"}) OpenCL=${hw.openClProbeOk} Vulkan=${hw.vulkanProbeOk} coopmatDisabled=${hw.vulkanCoopmatDisabled}")
            appendLine("Linker: summary=${hw.linkerProbeSummary.ifBlank { "-" }} extraLibDirs=${hw.extraLibDirs.joinToString(",")} hexExtraLibDirs=${hw.hexagonExtraLibDirs.joinToString(",")} extraEnv=${hw.extraEnv.keys.joinToString(",")} hexCleanEnv=${hw.hexagonRequiresCleanEnv}")
            val probeOut = processManager.lastProbeOutput.value
            if (probeOut.isNotBlank()) {
                appendLine("--- --list-devices probe output ---")
                appendLine(probeOut.take(3000))
            }
            appendLine("Installed Engines:")
            if (engs.isEmpty()) {
                appendLine("  (none)")
            } else {
                engs.forEach { e ->
                    appendLine("  - ${e.variant.id}: ${e.llamaTag} (build=${e.llamaBuild}, backends=${e.backends.joinToString(",")}, htp=${e.availableHtpArches.joinToString(",")})")
                }
            }
            val caps = engineCapabilities.value
            appendLine("Engine Capabilities: probed=${caps.isProbed} (flags=${caps.supportedFlags.size}) specTypes=${caps.speculativeTypes.joinToString(",")} fit=${caps.supportsFit} moeCacheFit=${caps.supportsMoeCacheFit} lazy=${caps.supportsLazyMode} lora=${caps.supportsLora} loraScaled=${caps.supportsLoraScaled} cvec=${caps.supportsControlVector} mmproj=${caps.supportsMmproj} spec=${caps.supportsSpecType} vocoder=${caps.supportsVocoder}")
            serverProps.value?.let { p ->
                appendLine("Server Props: effortLevels=${p.reasoningEffortLevels.joinToString(",")} enableThinking=${p.supportsEnableThinking} tools=${p.supportsTools} vision=${p.supportsVision} slotCtx=${p.slotContextSize}")
            }
            appendLine("Shared Models Dir: ${s.modelsDir} (allFilesAccess=${hasAllFilesAccess()})")
            appendLine("Models Found: ${_models.value.size}")
            _models.value.firstOrNull { it.id == s.activeModelId }?.let { am ->
                appendLine("Active Model: ${am.displayName} (arch=${am.architecture ?: "?"}, shards=${am.shardPaths.size}/${am.expectedShardCount}, total=${formatBytes(am.totalSizeBytes)}, lazyUfs=${formatBytes(am.lazyDiskBytes)}, moe=${am.isMoe}/${am.expertCount}, ple=${am.hasPerLayerEmbeddingsOrEngram}, mtp=${am.hasEmbeddedMtp})")
            }
            appendLine("Server State: ${state::class.simpleName}")
            if (state is ServerState.Running) {
                appendLine("Active Config: badge=${state.config.badgeLabel}, device=${state.config.deviceArg}, fitAuto=${state.config.fitAuto}, spec=${state.config.speculative}, load=${state.config.loadMode}, lazy=${state.config.lazyMode}, companions=${state.config.appliedCompanions.joinToString(",")}")
            } else if (state is ServerState.Failed) {
                appendLine("Failure Kind: ${state.failureKind}")
                state.conciseError?.let { appendLine("Concise Error: $it") }
                state.config?.let { c ->
                    val redactedArgs = c.cliArgs.toMutableList().apply {
                        val keyIdx = indexOf("--api-key")
                        if (keyIdx >= 0 && keyIdx + 1 < size) this[keyIdx + 1] = "[REDACTED]"
                    }
                    appendLine("Failed Config: backend=${c.backend}, device=${c.deviceArg}, fitAuto=${c.fitAuto}, load=${c.loadMode}, lazy=${c.lazyMode}, envKeys=${c.env.keys.joinToString(",")}, ldPath=${c.env["LD_LIBRARY_PATH"] ?: "-"}")
                    appendLine("Failed Args: ${redactedArgs.joinToString(" ")}")
                }
            }
            appendLine("Failure History (${s.failureHistory.size}):")
            s.failureHistory.takeLast(10).forEach { f ->
                appendLine("  - ${f.modelId}: ${f.backend} / ${f.speculative} (${f.reason})")
            }
            val logs = processManager.recentLogs().takeLast(40)
            if (logs.isNotEmpty()) {
                appendLine("--- Recent llama-server logs ---")
                logs.forEach { appendLine(it) }
            }
        }
    }

    fun notify(message: String) {
        _statusMessage.value = message
    }

    fun dismissStatusMessage() {
        _statusMessage.value = null
    }

    fun dismissUpdateBanner() {
        _availableUpdates.value = emptyList()
    }
}
