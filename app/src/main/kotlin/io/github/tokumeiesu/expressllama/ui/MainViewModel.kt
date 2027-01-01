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
import io.github.tokumeiesu.expressllama.core.hf.DiffusionDownloadPlan
import io.github.tokumeiesu.expressllama.core.hf.DiffusionModelBundle
import io.github.tokumeiesu.expressllama.core.hf.HfFileEntry
import io.github.tokumeiesu.expressllama.core.hf.HfModelSummary
import io.github.tokumeiesu.expressllama.core.hf.HfSearchFilter
import io.github.tokumeiesu.expressllama.core.hf.HfSortOption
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
import io.github.tokumeiesu.expressllama.data.EnginePreference
import io.github.tokumeiesu.expressllama.data.LinuxInputMode
import io.github.tokumeiesu.expressllama.data.ModelDownloadManager
import io.github.tokumeiesu.expressllama.data.SystemMetrics
import io.github.tokumeiesu.expressllama.data.SystemResourceMonitor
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
import io.github.tokumeiesu.expressllama.core.agent.AgentGoal
import io.github.tokumeiesu.expressllama.core.agent.AgentMemoryEntry
import io.github.tokumeiesu.expressllama.core.agent.AgentPendingApproval
import io.github.tokumeiesu.expressllama.core.agent.AgentPermissionMode
import io.github.tokumeiesu.expressllama.core.agent.AgentPlanStep
import io.github.tokumeiesu.expressllama.core.agent.AgentScheduledTask
import io.github.tokumeiesu.expressllama.core.agent.AgentSkill
import io.github.tokumeiesu.expressllama.core.agent.AgentToolCall
import io.github.tokumeiesu.expressllama.core.agent.AgentToolCallRecord
import io.github.tokumeiesu.expressllama.core.agent.AgentToolRegistry
import io.github.tokumeiesu.expressllama.core.agent.AgentUserQuestion
import io.github.tokumeiesu.expressllama.core.agent.McpServerConfig
import io.github.tokumeiesu.expressllama.core.agent.SkillLoader
import io.github.tokumeiesu.expressllama.core.agent.ToolCallParser
import io.github.tokumeiesu.expressllama.core.agent.ToolCallStatus
import io.github.tokumeiesu.expressllama.core.model.ContextManager
import io.github.tokumeiesu.expressllama.core.model.SpeedBenchmarkRecord
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import io.github.tokumeiesu.expressllama.core.runtime.ContextOverflowException
import io.github.tokumeiesu.expressllama.core.runtime.DiffusionCapabilities
import io.github.tokumeiesu.expressllama.core.runtime.DiffusionRunner
import io.github.tokumeiesu.expressllama.core.runtime.FailureClassifier
import io.github.tokumeiesu.expressllama.core.runtime.InstalledSdEngine
import io.github.tokumeiesu.expressllama.core.runtime.InstalledWhisperEngine
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeBridge
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeStatus
import io.github.tokumeiesu.expressllama.core.runtime.SdCompanionInventory
import io.github.tokumeiesu.expressllama.core.runtime.SdEngineLocator
import io.github.tokumeiesu.expressllama.core.runtime.SdGenerationParams
import io.github.tokumeiesu.expressllama.core.runtime.SdGenerationResult
import io.github.tokumeiesu.expressllama.core.runtime.SdModelBundle
import io.github.tokumeiesu.expressllama.core.runtime.SdModelScanner
import io.github.tokumeiesu.expressllama.core.runtime.WhisperDefaults
import io.github.tokumeiesu.expressllama.core.runtime.WhisperEngineLocator
import io.github.tokumeiesu.expressllama.core.runtime.WhisperModelInfo
import io.github.tokumeiesu.expressllama.core.runtime.WhisperModelScanner
import io.github.tokumeiesu.expressllama.core.runtime.WhisperRunner
import io.github.tokumeiesu.expressllama.data.WhisperVoiceRecorder
import android.provider.DocumentsContract
import io.github.tokumeiesu.expressllama.linux.BwrapSpawner
import io.github.tokumeiesu.expressllama.linux.DroidDeckDesktopInstaller
import io.github.tokumeiesu.expressllama.linux.DroidDeckDeviceControls
import io.github.tokumeiesu.expressllama.linux.DroidDeckDriverManager
import io.github.tokumeiesu.expressllama.linux.DroidDeckPulseAudioHost
import io.github.tokumeiesu.expressllama.linux.DroidDeckRootSpawner
import io.github.tokumeiesu.expressllama.linux.DroidDeckSessionClipboard
import io.github.tokumeiesu.expressllama.linux.LinuxInstallProgress
import io.github.tokumeiesu.expressllama.mobiinfer.MobiInferEngineInfo
import io.github.tokumeiesu.expressllama.mobiinfer.MobiInferProcessClient
import io.github.tokumeiesu.expressllama.data.AgentScheduleWorker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.encodeToString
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
    val generatedImagePath: String? = null,
    val toolCalls: List<AgentToolCallRecord> = emptyList(),
    val tokensPerSecond: Double? = null,
    val draftAcceptancePercent: Double? = null,
    val isStreaming: Boolean = false,
    val isThinkingInProgress: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class UnattachedCompanionFile(
    val filePath: String,
    val fileName: String,
    val sizeBytes: Long,
    val category: String,
    val folderName: String,
)

enum class ExploreMode { LLM, DIFFUSION, DOWNLOADED }

data class ExploreSheetState(
    val repoId: String,
    val isDiffusion: Boolean = false,
    val isLoading: Boolean = true,
    val error: String? = null,
    val bundles: List<QuantBundle> = emptyList(),
    val selectedBundle: QuantBundle? = null,
    val downloadPlan: ModelDownloadPlan? = null,
    val companionOnlyItems: List<ResolvedSidecar> = emptyList(),
    val diffusionBundles: List<DiffusionModelBundle> = emptyList(),
    val selectedDiffusionBundle: DiffusionModelBundle? = null,
    val diffusionPlan: DiffusionDownloadPlan? = null,
    val selectedSidecarPaths: Set<String> = emptySet(),
    val allExtraFiles: List<HfFileEntry> = emptyList(),
    val selectedExtraFileUrls: Set<String> = emptySet(),
    val individualOnlyMode: Boolean = false,
    val isResolvingSidecars: Boolean = false,
    val readmeMarkdown: String? = null,
    val isLoadingReadme: Boolean = false,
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
    private val linuxBridge = LinuxRuntimeBridge(context)
    private val diffusionRunner = DiffusionRunner()
    private val whisperRunner = WhisperRunner()
    private val whisperRecorder = WhisperVoiceRecorder(context)
    private val mobiInferClient = MobiInferProcessClient(context)
    private val _mobiInferInfo = MutableStateFlow(mobiInferClient.inspect())
    val mobiInferInfo: StateFlow<MobiInferEngineInfo> = _mobiInferInfo.asStateFlow()
    @Volatile private var activeEngineIsMobiInfer: Boolean = false
    private val _activeEngineModeLabel = MutableStateFlow("未ロード")
    val activeEngineModeLabel: StateFlow<String> = _activeEngineModeLabel.asStateFlow()
    private val _activeBackendDetail = MutableStateFlow("")
    val activeBackendDetail: StateFlow<String> = _activeBackendDetail.asStateFlow()
    private val skillsDir = File(context.filesDir, "skills").apply { mkdirs() }
    private val slotSaveDir = File(context.noBackupFilesDir, "llama-slots").apply { mkdirs() }
    private val toolExecutor = AgentToolExecutor(context, linuxBridge, { activeWorkspaceDir() })
    private val resourceMonitor = SystemResourceMonitor(context)

    fun activeGeneratedDir(): File = File(activeWorkspaceDir(), "generated").apply { mkdirs() }

    fun activeWorkspaceDir(): File {
        val configured = settings.value.activeProjectDir?.takeIf { it.isNotBlank() }
        if (configured != null) {
            val dir = File(configured)
            val ok = runCatching { dir.mkdirs(); dir.isDirectory && dir.canWrite() }.getOrDefault(false)
            if (ok) return dir
        }
        val fallbackDocs = File(StoragePaths.DEFAULT_PROJECTS_DIR)
        if (runCatching { fallbackDocs.mkdirs(); fallbackDocs.isDirectory && fallbackDocs.canWrite() }.getOrDefault(false)) {
            return fallbackDocs
        }
        return (context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
            ?: File(context.filesDir, "agent-workspace")).apply { mkdirs() }
    }

    fun selectProjectDir(path: String?) {
        viewModelScope.launch {
            if (path == null) {
                settingsStore.update { it.copy(activeProjectDir = null) }
                _statusMessage.value = "プロジェクトフォルダを解除しました"
                return@launch
            }
            val clean = path.trim()
            val dir = File(clean)
            val ok = withContext(Dispatchers.IO) { runCatching { dir.mkdirs(); dir.isDirectory }.getOrDefault(false) }
            if (!ok) {
                _statusMessage.value = "フォルダを開けませんでした: $clean"
                return@launch
            }
            settingsStore.update { s ->
                s.copy(
                    activeProjectDir = clean,
                    recentProjectDirs = (listOf(clean) + s.recentProjectDirs).distinct().take(12),
                )
            }
            _statusMessage.value = "プロジェクトフォルダを変更しました: ${dir.name}"
        }
    }

    fun createAndSelectProjectSubdir(name: String) {
        val sanitized = name.trim().replace(Regex("""[\\/:*?"<>|]+"""), "_")
        if (sanitized.isBlank()) return
        val base = File(StoragePaths.DEFAULT_PROJECTS_DIR)
        val target = File(base, sanitized)
        selectProjectDir(target.absolutePath)
    }

    fun addProjectDirFromTreeUri(treeUri: Uri) {
        viewModelScope.launch {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            val extRoot = Environment.getExternalStorageDirectory()?.absolutePath ?: "/storage/emulated/0"
            val resolved = StoragePaths.resolveTreeUriToPosixPath(docId, extRoot)
            if (resolved == null) {
                _statusMessage.value = "このフォルダのパスを取得できませんでした。Documents 配下などの共有フォルダを選択してください。"
                return@launch
            }
            selectProjectDir(resolved)
        }
    }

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
    val lastServerLogLine: StateFlow<String> = processManager.lastLogLine
    val engineCapabilities: StateFlow<EngineCapabilities> = processManager.capabilities
    val downloads: StateFlow<List<DownloadTaskState>> = downloadManager.tasks
    val systemMetrics: StateFlow<SystemMetrics> = resourceMonitor.observe(1500L)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SystemMetrics())

    private val _generatingConversationIds = MutableStateFlow<Set<String>>(emptySet())
    val generatingConversationIds: StateFlow<Set<String>> = _generatingConversationIds.asStateFlow()

    private val _liveTokensPerSecond = MutableStateFlow<Double?>(null)
    val liveTokensPerSecond: StateFlow<Double?> = _liveTokensPerSecond.asStateFlow()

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

    // Persisted across tab switches / recompositions so live & completed reasoning never disappears.
    private val _expandedReasoningIds = MutableStateFlow<Set<String>>(emptySet())
    val expandedReasoningIds: StateFlow<Set<String>> = _expandedReasoningIds.asStateFlow()

    private val _collapsedReasoningIds = MutableStateFlow<Set<String>>(emptySet())
    val collapsedReasoningIds: StateFlow<Set<String>> = _collapsedReasoningIds.asStateFlow()

    private val _usedContextTokens = MutableStateFlow(0)
    val usedContextTokens: StateFlow<Int> = _usedContextTokens.asStateFlow()

    private val _effectiveContextLimit = MutableStateFlow(8192)
    val effectiveContextLimit: StateFlow<Int> = _effectiveContextLimit.asStateFlow()

    private val _isCompacting = MutableStateFlow(false)
    val isCompacting: StateFlow<Boolean> = _isCompacting.asStateFlow()

    private val _currentPlan = MutableStateFlow<List<AgentPlanStep>>(emptyList())
    val currentPlan: StateFlow<List<AgentPlanStep>> = _currentPlan.asStateFlow()

    private val _skills = MutableStateFlow<List<AgentSkill>>(emptyList())
    val skills: StateFlow<List<AgentSkill>> = _skills.asStateFlow()

    private val _pendingApproval = MutableStateFlow<AgentPendingApproval?>(null)
    val pendingApproval: StateFlow<AgentPendingApproval?> = _pendingApproval.asStateFlow()

    private val _pendingQuestion = MutableStateFlow<AgentUserQuestion?>(null)
    val pendingQuestion: StateFlow<AgentUserQuestion?> = _pendingQuestion.asStateFlow()

    private val _linuxStatus = MutableStateFlow(LinuxRuntimeStatus(false, false, false, statusDetail = "確認中…"))
    val linuxStatus: StateFlow<LinuxRuntimeStatus> = _linuxStatus.asStateFlow()

    private val _sdEngine = MutableStateFlow<InstalledSdEngine?>(null)
    val sdEngine: StateFlow<InstalledSdEngine?> = _sdEngine.asStateFlow()

    private val _diffusionCapabilities = MutableStateFlow(DiffusionCapabilities.DEFAULT)
    val diffusionCapabilities: StateFlow<DiffusionCapabilities> = _diffusionCapabilities.asStateFlow()

    private val _linuxInstallProgress = MutableStateFlow(LinuxInstallProgress("未導入"))
    val linuxInstallProgress: StateFlow<LinuxInstallProgress> = _linuxInstallProgress.asStateFlow()

    private val _sdModels = MutableStateFlow<List<SdModelBundle>>(emptyList())
    val sdModels: StateFlow<List<SdModelBundle>> = _sdModels.asStateFlow()

    private val _unattachedCompanions = MutableStateFlow<List<UnattachedCompanionFile>>(emptyList())
    val unattachedCompanions: StateFlow<List<UnattachedCompanionFile>> = _unattachedCompanions.asStateFlow()

    private val _sdCompanionInventory = MutableStateFlow(SdCompanionInventory())
    val sdCompanionInventory: StateFlow<SdCompanionInventory> = _sdCompanionInventory.asStateFlow()

    private val _selectedSdModelPath = MutableStateFlow<String?>(null)
    val selectedSdModelPath: StateFlow<String?> = _selectedSdModelPath.asStateFlow()

    private val _whisperEngine = MutableStateFlow<InstalledWhisperEngine?>(null)
    val whisperEngine: StateFlow<InstalledWhisperEngine?> = _whisperEngine.asStateFlow()

    private val _whisperModels = MutableStateFlow<List<WhisperModelInfo>>(emptyList())
    val whisperModels: StateFlow<List<WhisperModelInfo>> = _whisperModels.asStateFlow()

    private val _isRecordingVoice = MutableStateFlow(false)
    val isRecordingVoice: StateFlow<Boolean> = _isRecordingVoice.asStateFlow()

    private val _isTranscribingVoice = MutableStateFlow(false)
    val isTranscribingVoice: StateFlow<Boolean> = _isTranscribingVoice.asStateFlow()

    private val _voiceStatusText = MutableStateFlow<String?>(null)
    val voiceStatusText: StateFlow<String?> = _voiceStatusText.asStateFlow()

    private val _exploreMode = MutableStateFlow(ExploreMode.LLM)
    val exploreMode: StateFlow<ExploreMode> = _exploreMode.asStateFlow()

    private val _agentSwapBanner = MutableStateFlow<String?>(null)
    val agentSwapBanner: StateFlow<String?> = _agentSwapBanner.asStateFlow()

    private val subagentHistory = mutableListOf<SubagentRunSummary>()
    private var approvalDeferred: CompletableDeferred<Boolean>? = null
    private var questionDeferred: CompletableDeferred<String>? = null
    private var lastLoadedModel: ModelAsset? = null
    private var lastLoadedEngine: InstalledEngine? = null
    private var lastLoadedConfig: ResolvedLaunchConfig? = null

    private val _availableUpdates = MutableStateFlow<List<AvailableUpdate>>(emptyList())
    val availableUpdates: StateFlow<List<AvailableUpdate>> = _availableUpdates.asStateFlow()

    private val _updateProgress = MutableStateFlow<Float?>(null)
    val updateProgress: StateFlow<Float?> = _updateProgress.asStateFlow()

    private val _pendingPermissionUpdate = MutableStateFlow<AvailableUpdate?>(null)
    val pendingPermissionUpdate: StateFlow<AvailableUpdate?> = _pendingPermissionUpdate.asStateFlow()

    private var downloadedApkPendingInstall: File? = null

    private val _hfQuery = MutableStateFlow("")
    val hfQuery: StateFlow<String> = _hfQuery.asStateFlow()

    private val _hfAuthorQuery = MutableStateFlow("")
    val hfAuthorQuery: StateFlow<String> = _hfAuthorQuery.asStateFlow()

    private val _hfSortOption = MutableStateFlow(HfSortOption.TRENDING)
    val hfSortOption: StateFlow<HfSortOption> = _hfSortOption.asStateFlow()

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

    private val activeGenerations = mutableMapOf<String, Job>()
    private val conversationMessages = mutableMapOf<String, List<UiChatMessage>>()
    private var cachedRepoFiles: Pair<List<HfFileEntry>, List<String>>? = null
    private var cachedDiffusionFiles: List<HfFileEntry> = emptyList()

    private val defaultLocalPort = 18080
    private var activeServerPort = defaultLocalPort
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
        EngineForegroundService.onAppTaskRemoved = {
            unloadActiveModel(silent = true)
        }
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
            // Never cancel in-flight generations when switching conversations or tabs!
            _activeConversationId.value = conversationId
            val cached = conversationMessages[conversationId]
            if (cached != null) {
                _messages.value = cached
                recomputeContextEstimate()
                return@launch
            }
            val entities = chatDao.getMessages(conversationId)
            val loaded = entities.map { e ->
                val calls = if (e.toolCallsJson.isNotBlank()) {
                    runCatching { json.decodeFromString<List<AgentToolCallRecord>>(e.toolCallsJson) }.getOrDefault(emptyList())
                } else emptyList()
                UiChatMessage(
                    id = e.id,
                    isUser = e.isUser,
                    text = e.text,
                    reasoning = e.reasoning,
                    imageDataUrl = e.imageDataUrl,
                    generatedImagePath = e.generatedImagePath,
                    toolCalls = calls,
                    tokensPerSecond = e.tokensPerSecond,
                    draftAcceptancePercent = e.draftAcceptancePercent,
                    createdAtMs = e.createdAt,
                )
            }
            conversationMessages[conversationId] = loaded
            if (_activeConversationId.value == conversationId) {
                _messages.value = loaded
                recomputeContextEstimate()
            }
        }
    }

    private fun updateConversationMessages(
        convId: String,
        transform: (List<UiChatMessage>) -> List<UiChatMessage>,
    ) {
        val current = conversationMessages[convId]
            ?: if (_activeConversationId.value == convId) _messages.value else emptyList()
        val updated = transform(current)
        conversationMessages[convId] = updated
        if (_activeConversationId.value == convId) {
            _messages.value = updated
        }
    }

    fun toggleReasoning(messageId: String, currentlyExpanded: Boolean) {
        if (currentlyExpanded) {
            _expandedReasoningIds.update { it - messageId }
            _collapsedReasoningIds.update { it + messageId }
        } else {
            _expandedReasoningIds.update { it + messageId }
            _collapsedReasoningIds.update { it - messageId }
        }
    }

    private fun recomputeContextEstimate() {
        val curSettings = settings.value
        val activeTools = AgentToolRegistry.enabledTools(
            disabledIds = curSettings.disabledToolIds,
            webEnabled = curSettings.webSearchEnabled,
            permissionMode = curSettings.agentPermissionMode,
        )
        val totalText = buildString {
            append(curSettings.systemPrompt)
            _messages.value.forEach { m ->
                append(m.text)
                m.toolCalls.forEach { tc -> append(tc.outputPreview.orEmpty()) }
            }
        }
        val toolTokens = if (curSettings.smartToolSelection) 0 else sseClient.estimateToolsTokenCount(activeTools)
        _usedContextTokens.value = ContextManager.estimateTokens(totalText) + toolTokens
        val propsCtx = serverProps.value?.slotContextSize ?: 0
        val activeModel = _models.value.firstOrNull { it.id == curSettings.activeModelId }
        val configured = curSettings.contextSettings.selectedContextSize
        _effectiveContextLimit.value = when {
            propsCtx > 0 -> propsCtx
            configured > 0 -> configured
            activeModel != null -> previewConfigFor(activeModel)?.contextSize ?: 8192
            else -> 8192
        }
    }

    private fun refreshAgentEnvironment() {
        viewModelScope.launch(Dispatchers.IO) {
            _linuxStatus.value = linuxBridge.queryStatus()
            val sd = SdEngineLocator.find(context)
            _sdEngine.value = sd
            if (sd != null) {
                _diffusionCapabilities.value = diffusionRunner.probeCapabilities(sd, _hardware.value)
            }
            val dirs = listOf(
                StoragePaths.DEFAULT_SD_MODELS_DIR,
                settings.value.modelsDir,
                "${settings.value.modelsDir}/sd",
            ) + settings.value.extraScanDirs
            val scanned = SdModelScanner.scan(dirs.distinct())
            _sdModels.value = scanned
            _sdCompanionInventory.value = SdModelScanner.listCompanionAssets(dirs.distinct())
            if (_selectedSdModelPath.value == null || scanned.none { it.primaryPath == _selectedSdModelPath.value }) {
                _selectedSdModelPath.value = scanned.firstOrNull()?.primaryPath
            }
            refreshUnattachedCompanions()
            _whisperEngine.value = WhisperEngineLocator.find(context)
            _whisperModels.value = WhisperModelScanner.scan(
                listOf(StoragePaths.DEFAULT_WHISPER_MODELS_DIR, "${settings.value.modelsDir}/whisper").distinct(),
            )
            _skills.value = SkillLoader.loadAll(skillsDir, settings.value.disabledSkillNames)
            ensureLinuxReadyIfEnabled()
        }
    }

    fun selectSdModel(path: String?) {
        _selectedSdModelPath.value = path
    }

    fun saveSdModelOverrides(modelPath: String, overrides: io.github.tokumeiesu.expressllama.core.runtime.SdModelOverrides) {
        updateSettings { cur ->
            val nextMap = cur.sdModelOverrides.toMutableMap()
            if (overrides == io.github.tokumeiesu.expressllama.core.runtime.SdModelOverrides()) {
                nextMap.remove(modelPath)
            } else {
                nextMap[modelPath] = overrides
            }
            cur.copy(sdModelOverrides = nextMap)
        }
        _statusMessage.value = "Diffusion モデル設定を保存しました"
    }

    fun refreshSdModels() {
        refreshAgentEnvironment()
    }

    fun installEmbeddedLinuxDesktop(includeDesktopPack: Boolean = true) {
        if (_linuxInstallProgress.value.isRunning) return
        viewModelScope.launch(Dispatchers.IO) {
            val result = DroidDeckDesktopInstaller.installRuntimeAndDesktop(
                context = context,
                installDesktopPack = includeDesktopPack,
                onProgress = { _linuxInstallProgress.value = it },
            )
            result.onSuccess { msg ->
                _statusMessage.value = msg
            }.onFailure { e ->
                _statusMessage.value = "Linux 導入エラー: ${e.message}"
            }
            _linuxStatus.value = linuxBridge.queryStatus()
        }
    }

    fun linuxGuestRuntimeDir(): File = linuxBridge.guestRuntimeDir()

    fun sharedLinuxDir(): File = linuxBridge.sharedLinuxDir()

    fun startLinuxDesktopProcess(
        displayDriverId: String = "system",
        width: Int = 1280,
        height: Int = 720,
        linuxVulkanIcdPath: String? = null,
        onLog: (String) -> Unit,
    ): Process? {
        runCatching { BwrapSpawner.start(context, linuxBridge) }
        runCatching { DroidDeckRootSpawner.start(context, linuxBridge) }
        runCatching { DroidDeckDeviceControls.start(context, linuxBridge.rootfsDir()) }
        runCatching { DroidDeckPulseAudioHost.start(context, linuxBridge.rootfsDir(), linuxBridge.sharedLinuxDir()) }
        runCatching { DroidDeckPulseAudioHost.awaitSocket(context, 2500L) }
        runCatching { DroidDeckSessionClipboard.start(context) }
        return linuxBridge.startDesktopProcess(
            displayDriverId = displayDriverId,
            width = width,
            height = height,
            linuxVulkanIcdPath = linuxVulkanIcdPath,
            onLog = onLog,
        )
    }

    fun refreshDroidDeckDrivers() {
        viewModelScope.launch {
            _statusMessage.value = "DroidDeck 最新 GPU ドライバを確認中…"
            val pair = DroidDeckDriverManager.ensureLatestInstalled(
                context = context,
                gpuName = _hardware.value.gpuName,
                forceRefresh = true,
                onStatus = { _statusMessage.value = it },
            )
            _statusMessage.value = if (pair != null) {
                "GPU ドライバ準備完了: ${pair.source} ${pair.versionTag}" +
                    if (pair.linuxIcdPath != null) " (Linux Vulkan 対応)" else " (表示ドライバのみ)"
            } else {
                "GPU ドライバの更新を取得できませんでした（既存/同梱ドライバを使用）"
            }
        }
    }

    fun setLinuxInputMode(mode: LinuxInputMode) = updateSettings { it.copy(linuxInputMode = mode) }

    fun ensureLinuxReadyIfEnabled() {
        val s = settings.value
        val linuxToolEnabled = "run_linux_command" !in s.disabledToolIds || "install_linux_package" !in s.disabledToolIds
        val linuxSkillEnabled = _skills.value.any { it.enabled && it.name.contains("linux", ignoreCase = true) }
        if (!linuxToolEnabled && !linuxSkillEnabled) return
        val status = linuxBridge.queryStatus()
        if (!status.prootReady || !status.waylandReady) return
        if ((!status.rootfsInstalled || !status.desktopInstalled) && !_linuxInstallProgress.value.isRunning) {
            if (!s.wifiOnlyDownloads || downloadManager.isOnUnmeteredWifi()) {
                installEmbeddedLinuxDesktop(includeDesktopPack = true)
            }
        }
    }

    fun setLinuxEnabled(enabled: Boolean, reason: String? = null) {
        viewModelScope.launch {
            settingsStore.update { it.copy(linuxEnabled = enabled) }
            if (!enabled) {
                val killed = withContext(Dispatchers.IO) {
                    runCatching { DroidDeckSessionClipboard.stop() }
                    runCatching { DroidDeckPulseAudioHost.stop() }
                    runCatching { DroidDeckDeviceControls.stop() }
                    runCatching { DroidDeckRootSpawner.stop() }
                    runCatching { BwrapSpawner.stop() }
                    var count = 0
                    io.github.tokumeiesu.expressllama.ui.screens.DroidDeckDesktopHost.stopGuestAndReleaseRam {
                        count = linuxBridge.killAllGuestProcesses()
                    }
                    System.gc()
                    count
                }
                _statusMessage.value = if (killed > 0) {
                    "Linux をオフにしてプロセス ($killed) を終了・メモリ解放しました"
                } else {
                    "Linux をオフにしてメモリを解放しました"
                }
            } else if (!reason.isNullOrBlank()) {
                _statusMessage.value = "$reason のため Linux を自動で ON にしました"
            }
        }
    }

    fun unloadActiveModel(silent: Boolean = false) {
        val modelName = lastLoadedModel?.displayName
            ?: _models.value.firstOrNull { it.id == settings.value.activeModelId }?.displayName
        stopServer()
        lastLoadedModel = null
        lastLoadedEngine = null
        lastLoadedConfig = null
        if (!silent) {
            _statusMessage.value = if (modelName != null) {
                "モデルをアンロードしました: $modelName"
            } else {
                "モデルをアンロードしました"
            }
        }
    }

    suspend fun runEmbeddedLinuxCommand(command: String, timeoutSeconds: Int = 90) =
        linuxBridge.runLinuxCommand(command = command, cwd = "/root/Shared", timeoutSeconds = timeoutSeconds)

    fun setMaxOutputTokens(value: Int) {
        val activeModel = _models.value.firstOrNull { it.id == settings.value.activeModelId }
        if (activeModel != null) {
            val ov = settings.value.modelOverrides[activeModel.id] ?: ModelLaunchOverrides()
            saveModelOverride(activeModel.id, ov.copy(maxTokens = value.coerceAtLeast(64)))
        } else {
            updateSettings { it.copy(maxTokens = value.coerceAtLeast(64)) }
        }
    }

    fun currentMaxOutputTokens(): Int {
        val s = settings.value
        val activeModel = _models.value.firstOrNull { it.id == s.activeModelId }
        val perModel = activeModel?.id?.let { s.modelOverrides[it]?.maxTokens } ?: 0
        return (if (perModel > 0) perModel else s.maxTokens).coerceAtLeast(64)
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            activeGenerations.remove(conversationId)?.cancel()
            _generatingConversationIds.update { it - conversationId }
            conversationMessages.remove(conversationId)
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
            refreshAgentEnvironment()
            recomputeContextEstimate()
        }
    }

    fun scanModels(currentSettings: AppSettings = settings.value) {
        viewModelScope.launch {
            val dirs = listOf(currentSettings.modelsDir) + currentSettings.extraScanDirs
            runCatching { File(currentSettings.modelsDir).mkdirs() }
            val extraFiles = currentSettings.modelOverrides.mapValues { it.value.extraSidecarPaths }
                .filterValues { it.isNotEmpty() }
            val extraDirs = currentSettings.modelOverrides.mapValues { it.value.extraSidecarDirs }
                .filterValues { it.isNotEmpty() }
            val scanned = withContext(Dispatchers.IO) {
                scanner.scanDirectories(
                    dirs = dirs,
                    extraCompanionRules = activeSidecarIndex.companionRules,
                    perModelExtraFiles = extraFiles,
                    perModelExtraDirs = extraDirs,
                )
            }
            _models.value = scanned
            val curActive = settings.value.activeModelId
            if (curActive != null && scanned.none { it.id == curActive }) {
                val nextActive = StoragePaths.nextActiveModelIdAfterDelete(
                    currentActiveId = curActive,
                    deletedId = curActive,
                    remainingModelIds = scanned.map { it.id },
                )
                settingsStore.update { it.copy(activeModelId = nextActive) }
            }
            refreshUnattachedCompanions()
            recomputeContextEstimate()
        }
    }

    private fun refreshUnattachedCompanions() {
        viewModelScope.launch(Dispatchers.IO) {
            val s = settings.value
            val attached = buildSet {
                _models.value.forEach { m ->
                    add(canonicalPathOrRaw(m.primaryFilePath))
                    m.shardPaths.forEach { add(canonicalPathOrRaw(it)) }
                    m.sidecars.forEach { add(canonicalPathOrRaw(it.filePath)) }
                }
                _sdModels.value.forEach { sd ->
                    add(canonicalPathOrRaw(sd.primaryPath))
                    sd.vaePath?.let { add(canonicalPathOrRaw(it)) }
                    sd.taesdPath?.let { add(canonicalPathOrRaw(it)) }
                    sd.llmPath?.let { add(canonicalPathOrRaw(it)) }
                    sd.clipLPath?.let { add(canonicalPathOrRaw(it)) }
                    sd.t5xxlPath?.let { add(canonicalPathOrRaw(it)) }
                }
            }
            val scanDirs = (listOf(s.modelsDir, StoragePaths.DEFAULT_SD_MODELS_DIR) + s.extraScanDirs).distinct()
            val found = linkedMapOf<String, UnattachedCompanionFile>()
            for (dirPath in scanDirs) {
                val root = File(dirPath)
                if (!root.isDirectory || !root.canRead()) continue
                root.walkTopDown().maxDepth(4).forEach { f ->
                    if (!f.isFile) return@forEach
                    val lower = f.name.lowercase()
                    val isModelExt = lower.endsWith(".gguf") || lower.endsWith(".safetensors") ||
                        lower.endsWith(".ckpt") || lower.endsWith(".sft") ||
                        (lower.endsWith(".bin") && (lower.contains("taesd") || lower.contains("taef1")))
                    if (!isModelExt) return@forEach
                    val canon = canonicalPathOrRaw(f.absolutePath)
                    if (canon in attached) return@forEach
                    val cat = when {
                        lower.contains("taesd") || lower.contains("taef1") -> "TAESD"
                        lower.contains("vae") || lower == "ae.safetensors" || lower == "ae.sft" -> "VAE"
                        lower.contains("mmproj") -> "mmproj"
                        lower.contains("lora") -> "LoRA"
                        lower.contains("cvec") || lower.contains("control-vector") -> "ControlVec"
                        lower.contains("draft") || lower.contains("dflash") || lower.contains("dspark") || lower.contains("mtp") -> "Draft/MTP"
                        lower.contains("clip_l") || lower.contains("t5xxl") || lower.contains("umt5") || lower.contains("text_encoder") -> "TextEncoder"
                        else -> "Companion"
                    }
                    found.putIfAbsent(
                        canon,
                        UnattachedCompanionFile(
                            filePath = f.absolutePath,
                            fileName = f.name,
                            sizeBytes = f.length(),
                            category = cat,
                            folderName = f.parentFile?.name.orEmpty(),
                        ),
                    )
                }
            }
            _unattachedCompanions.value = found.values.sortedBy { it.fileName.lowercase() }
        }
    }

    private fun canonicalPathOrRaw(path: String): String =
        runCatching { File(path).canonicalPath }.getOrDefault(path)

    fun addExtraScanDirFromTreeUri(treeUri: Uri) {
        viewModelScope.launch {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            val extRoot = Environment.getExternalStorageDirectory()?.absolutePath ?: "/storage/emulated/0"
            val resolved = StoragePaths.resolveTreeUriToPosixPath(docId, extRoot)
            if (resolved == null) {
                _statusMessage.value = "このフォルダのパスを取得できませんでした。"
                return@launch
            }
            addExtraScanDir(resolved)
            _statusMessage.value = "スキャンフォルダを追加しました: $resolved"
        }
    }

    fun setModelsDirFromTreeUri(treeUri: Uri) {
        viewModelScope.launch {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            val extRoot = Environment.getExternalStorageDirectory()?.absolutePath ?: "/storage/emulated/0"
            val resolved = StoragePaths.resolveTreeUriToPosixPath(docId, extRoot)
            if (resolved == null) {
                _statusMessage.value = "このフォルダのパスを取得できませんでした。Download 配下など通常の共有フォルダを選択してください。"
                return@launch
            }
            val dir = File(resolved)
            val ok = withContext(Dispatchers.IO) { runCatching { dir.mkdirs(); dir.isDirectory }.getOrDefault(false) }
            if (!ok) {
                _statusMessage.value = "フォルダを作成・参照できませんでした: $resolved（すべてのファイルへのアクセスを確認してください）"
                return@launch
            }
            settingsStore.update { it.copy(modelsDir = resolved) }
            scanModels(settingsStore.settingsFlow.first())
            _statusMessage.value = "モデル保存先を変更しました: $resolved"
        }
    }

    fun toggleWhisperVoiceInput(onTranscribed: (String) -> Unit) {
        val engine = _whisperEngine.value
        if (engine == null) {
            _statusMessage.value = "内蔵 whisper.cpp が未組込です（CI リリース版で利用可能）"
            return
        }
        if (_isTranscribingVoice.value) return
        if (_isRecordingVoice.value) {
            _isRecordingVoice.value = false
            _isTranscribingVoice.value = true
            _voiceStatusText.value = "whisper.cpp 文字起こし中…"
            viewModelScope.launch {
                val wavResult = withContext(Dispatchers.IO) { whisperRecorder.stop() }
                val wav = wavResult.getOrNull()
                if (wav == null) {
                    _isTranscribingVoice.value = false
                    _voiceStatusText.value = null
                    _statusMessage.value = "録音エラー: ${wavResult.exceptionOrNull()?.message ?: "音声が空です"}"
                    return@launch
                }
                val modelPath = _whisperModels.value.firstOrNull()?.filePath
                if (modelPath == null) {
                    wav.delete()
                    _isTranscribingVoice.value = false
                    _voiceStatusText.value = null
                    _statusMessage.value = "Whisper モデルが未取得です"
                    return@launch
                }
                val threads = if (_hardware.value.isSnapdragon8Elite) 4 else (_hardware.value.cpuCores / 2).coerceIn(2, 4)
                val res = whisperRunner.transcribe(engine, modelPath, wav, language = "ja", threads = threads)
                wav.delete()
                _isTranscribingVoice.value = false
                _voiceStatusText.value = null
                if (res.ok && res.text.isNotBlank()) {
                    onTranscribed(res.text)
                } else if (!res.ok) {
                    _statusMessage.value = "音声認識エラー: ${res.error.orEmpty()}"
                } else {
                    _statusMessage.value = "音声を検出できませんでした"
                }
            }
            return
        }
        viewModelScope.launch {
            var modelPath = _whisperModels.value.firstOrNull()?.filePath
            if (modelPath == null) {
                val whisperDir = File(StoragePaths.DEFAULT_WHISPER_MODELS_DIR).apply { mkdirs() }
                val target = File(whisperDir, WhisperDefaults.DEFAULT_MODEL_FILE_NAME)
                _voiceStatusText.value = "whisper.cpp モデル (${WhisperDefaults.DEFAULT_MODEL_FILE_NAME}) を取得中…"
                _statusMessage.value = "初回音声入力のため Whisper モデル (~148 MB) を Download/ExpressLlama/whisper へ取得します"
                val dl = downloadManager.downloadRawFile(
                    url = WhisperDefaults.DEFAULT_MODEL_URL,
                    dest = target,
                    title = "whisper.cpp",
                    label = "音声認識モデル (${WhisperDefaults.DEFAULT_MODEL_FILE_NAME})",
                    expectedSizeBytes = WhisperDefaults.DEFAULT_MODEL_SIZE_BYTES,
                )
                if (dl.isFailure) {
                    _voiceStatusText.value = null
                    _statusMessage.value = "Whisper モデル取得に失敗しました: ${dl.exceptionOrNull()?.message}"
                    return@launch
                }
                _whisperModels.value = WhisperModelScanner.scan(
                    listOf(StoragePaths.DEFAULT_WHISPER_MODELS_DIR, "${settings.value.modelsDir}/whisper").distinct(),
                )
                modelPath = target.absolutePath
            }
            val startRes = withContext(Dispatchers.IO) { whisperRecorder.start() }
            startRes.onSuccess {
                _isRecordingVoice.value = true
                _voiceStatusText.value = "録音中…（もう一度タップで whisper.cpp 変換）"
            }.onFailure { e ->
                _voiceStatusText.value = null
                _statusMessage.value = "マイク起動エラー: ${e.message}"
            }
        }
    }

    override fun onCleared() {
        whisperRecorder.cancel()
        super.onCleared()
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
        return "http://$host:$activeServerPort/v1"
    }

    private fun currentApiKey(s: AppSettings): String = when {
        s.exposeLanApi && s.lanApiKey.isNotBlank() -> s.lanApiKey
        s.localApiKey.isNotBlank() -> s.localApiKey
        else -> ephemeralApiKey
    }

    private fun pickLocalPort(s: AppSettings): Int {
        if (s.exposeLanApi) return defaultLocalPort
        return runCatching {
            java.net.ServerSocket(defaultLocalPort, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        }.getOrElse {
            runCatching {
                java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
            }.getOrDefault(defaultLocalPort)
        }
    }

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

    private fun openClSdCacheDir(): String =
        File(context.cacheDir, "opencl-sd-cache").apply { mkdirs() }.absolutePath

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
            port = activeServerPort,
            host = currentHost(s),
            apiKey = currentApiKey(s),
            engineCapabilities = engineCapabilities.value,
            openClCacheDir = openClCacheDir(),
            slotSaveDir = slotSaveDir.absolutePath,
            sleepIdleSeconds = s.sleepIdleSeconds.takeIf { it > 0 },
            speedHistory = s.speedHistory,
        )
    }

    private fun pickEngineForDevice(): InstalledEngine? =
        pluginLocator.pickPreferred(_hardware.value.preferredEngineVariant)

    fun maxTokensLimitFor(model: ModelAsset?): Int =
        model?.maxContextLength?.takeIf { it > 0 } ?: 16384

    private fun effectiveOverrides(modelId: String, s: AppSettings): ModelLaunchOverrides {
        val perModel = s.modelOverrides[modelId] ?: ModelLaunchOverrides()
        val specId = if (perModel.speculativeTypeId != "auto") perModel.speculativeTypeId else s.defaultSpeculativeTypeId
        val ctxOverride = if (perModel.contextSize > 0) perModel.contextSize else s.contextSettings.selectedContextSize
        return perModel.copy(
            backend = if (perModel.backend != BackendType.AUTO) perModel.backend else s.defaultBackend,
            speculative = if (perModel.speculative != SpeculativeMode.AUTO) perModel.speculative else s.defaultSpeculative,
            speculativeTypeId = specId,
            contextSize = ctxOverride,
        )
    }

    /**
     * Frees stale app-level caches (interrupted Linux installer parts, old downloaded APKs,
     * leftover temp files) while keeping the compiled OpenCL kernel cache intact, then hints GC
     * so more contiguous RAM is available before loading large models.
     */
    private suspend fun cleanupCachesBeforeModelLoad(): Long = withContext(Dispatchers.IO) {
        var freedBytes = 0L
        val protectedNames = setOf("opencl-cache", "opencl-sd-cache", "llama-slots", "guest-runtime", "linker-shim")
        fun sweepDir(dir: File, removeEmptySubdirs: Boolean, deleteFile: (File) -> Boolean) {
            if (!dir.isDirectory) return
            dir.listFiles()?.forEach { f ->
                if (f.isFile && deleteFile(f)) {
                    val sz = f.length()
                    if (runCatching { f.delete() }.getOrDefault(false)) freedBytes += sz
                } else if (f.isDirectory && f.name !in protectedNames) {
                    sweepDir(f, removeEmptySubdirs, deleteFile)
                    if (removeEmptySubdirs && f.listFiles().isNullOrEmpty()) runCatching { f.delete() }
                }
            }
        }
        runCatching {
            val now = System.currentTimeMillis()
            sweepDir(File(context.cacheDir, "linux-installer"), removeEmptySubdirs = true) {
                it.name.endsWith(".part") || now - it.lastModified() > 3600_000L
            }
            sweepDir(File(context.cacheDir, "update-cache"), removeEmptySubdirs = true) {
                it.name.endsWith(".apk") || it.name.endsWith(".part")
            }
            sweepDir(context.cacheDir, removeEmptySubdirs = false) { f ->
                f.parentFile == context.cacheDir && (f.name.endsWith(".tmp") || f.name.endsWith(".part") || f.name.endsWith(".apk"))
            }
            // Only remove stale temp files inside guest-runtime/proot; NEVER delete llama-slots or linker-shim!
            val prootTmp = File(context.noBackupFilesDir, "guest-runtime/proot")
            if (prootTmp.isDirectory) {
                sweepDir(prootTmp, removeEmptySubdirs = false) { f -> now - f.lastModified() > 3600_000L }
            }
            System.gc()
        }
        slotSaveDir.mkdirs()
        freedBytes
    }

    fun loadModel(model: ModelAsset) {
        viewModelScope.launch {
            loadModelInternal(model, forceIncludeMmproj = false)
        }
    }

    private suspend fun tryLoadWithEmbeddedMobiInfer(
        model: ModelAsset,
        s: AppSettings,
        serverPort: Int,
        apiKey: String,
        forceIncludeMmproj: Boolean,
    ): Boolean {
        val info = _mobiInferInfo.value
        if (!info.nativeLibPresent) return false
        val baseBudgetMb = (maxOf(4096L * 1024L * 1024L, _hardware.value.usableLlmRamBytes) / (1024L * 1024L)).toInt()
        val ov = effectiveOverrides(model.id, s)
        val baseCtx = if (ov.contextSize > 0) ov.contextSize else 4096
        val mmprojPath = if (forceIncludeMmproj || ov.enabledSidecarPaths == null) {
            model.sidecars.firstOrNull { it.kind == io.github.tokumeiesu.expressllama.core.model.SidecarKind.MMPROJ }?.filePath
        } else null
        // Tenacious progressive memory budget retry so RAM-overflowing models survive without crashing.
        val stages = listOf(
            Triple(baseBudgetMb, baseCtx, mmprojPath),
            Triple((baseBudgetMb * 0.80).toInt().coerceAtLeast(3584), minOf(baseCtx, 4096), mmprojPath),
            Triple((baseBudgetMb * 0.60).toInt().coerceAtLeast(3072), minOf(baseCtx, 2048), if (forceIncludeMmproj) mmprojPath else null),
            Triple((baseBudgetMb * 0.45).toInt().coerceAtLeast(2560), 2048, if (forceIncludeMmproj) mmprojPath else null),
        ).distinct()
        var lastErr = "unknown"
        for ((idx, stage) in stages.withIndex()) {
            val (budgetMb, ctxSize, stageMmproj) = stage
            if (idx > 0) {
                mobiInferClient.unloadAndStop()
                kotlinx.coroutines.delay(450L)
                cleanupCachesBeforeModelLoad()
                System.gc()
                _statusMessage.value = "メモリ調整して MobiInfer を再試行中 (${idx + 1}/${stages.size}: ${budgetMb}MB)…"
            }
            EngineForegroundService.start(context, "${model.displayName} (MobiInfer ${info.versionTag})")
            val res = mobiInferClient.loadAndStartApi(
                modelPath = model.primaryFilePath,
                mmprojPath = stageMmproj,
                memoryBudgetMb = budgetMb,
                contextSize = ctxSize,
                temperature = ov.temperature ?: s.temperature,
                port = serverPort,
                apiKey = apiKey,
                allowHtp = _hardware.value.isSnapdragon,
                // Clear stale interrupted marker when the user explicitly chose MobiInfer on attempt 0.
                clearStaleProbe = idx == 0 && s.enginePreference == EnginePreference.MOBIINFER_EMBEDDED,
            )
            if (res.ok) {
                val desc = res.backendDescription.ifBlank { res.backend.ifBlank { "MobiInfer" } }
                val badge = "MobiInfer · $desc"
                val cfg = ResolvedLaunchConfig(
                    backend = if (res.backend.contains("htp", true) || res.backend.contains("hex", true) || res.backend.contains("npu", true)) BackendType.HEXAGON_HTP
                    else if (res.backend.contains("vulkan", true) || res.backend.contains("gpu", true)) BackendType.VULKAN
                    else BackendType.CPU,
                    deviceArg = res.backend.ifBlank { "mobiinfer" },
                    nGpuLayers = -1,
                    speculative = SpeculativeMode.NONE,
                    draftModelPath = null,
                    mmprojPath = stageMmproj,
                    draftMaxTokens = 0,
                    draftPMin = null,
                    loadMode = io.github.tokumeiesu.expressllama.core.model.LoadMode.MMAP,
                    lazyMode = io.github.tokumeiesu.expressllama.core.model.LazyMode.AUTO,
                    flashAttention = "auto",
                    contextSize = ctxSize,
                    threads = _hardware.value.cpuCores.coerceAtLeast(4),
                    kvCacheTypeK = null,
                    kvCacheTypeV = null,
                    env = emptyMap(),
                    cliArgs = emptyList(),
                    badgeLabel = badge,
                    reasonSummary = buildString {
                        append(desc)
                        if (res.probeSummary.isNotBlank()) append(" (${res.probeSummary})")
                    },
                )
                val props = processManager.fetchServerProps(res.port, apiKey)
                processManager.attachExternalRunning(
                    config = cfg,
                    port = res.port,
                    apiKey = apiKey,
                    detectedHtpArch = _hardware.value.htpArch,
                    props = props,
                )
                activeEngineIsMobiInfer = true
                _activeEngineModeLabel.value = "MobiInfer (内蔵 ${info.versionTag})"
                _activeBackendDetail.value = cfg.reasonSummary
                activeServerPort = res.port
                lastLoadedModel = model
                lastLoadedEngine = null
                lastLoadedConfig = cfg
                recomputeContextEstimate()
                _statusMessage.value = "${model.displayName} を準備しました ($badge)"
                return true
            }
            lastErr = res.error ?: "unknown"
            mobiInferClient.unloadAndStop()
        }
        _statusMessage.value = "MobiInfer 起動失敗: $lastErr"
        return false
    }

    private fun isUnsupportedMobiInferQuant(model: ModelAsset): Boolean {
        val hay = buildString {
            append(model.quantLabel).append(' ')
            append(model.displayName).append(' ')
            append(model.architecture.orEmpty()).append(' ')
            append(model.primaryFilePath)
        }.lowercase()
        return listOf("ternary", "bonsai", "pq2", "tq1", "tq2", "qwen4exp").any { it in hay }
    }

    private suspend fun loadModelInternal(model: ModelAsset, forceIncludeMmproj: Boolean): Boolean {
        if (model.hasMissingShards) {
            _statusMessage.value = "分割 GGUF が不足しています (${model.shardPaths.size}/${model.expectedShardCount})。全シャードを同じフォルダへ配置してください。"
            return false
        }
        // Always unload any currently running/starting model before loading another one to prevent OOM.
        if (serverState.value !is ServerState.Stopped || activeEngineIsMobiInfer) {
            unloadActiveModel(silent = true)
            kotlinx.coroutines.delay(350L)
        }
        val freed = cleanupCachesBeforeModelLoad()
        if (freed >= 1024L * 1024L) {
            _statusMessage.value = "読込前に不要キャッシュ ${formatBytes(freed)} を自動解放しました"
        }
        settingsStore.update { it.copy(activeModelId = model.id) }
        val s = settingsStore.settingsFlow.first()
        val serverPort = pickLocalPort(s)
        activeServerPort = serverPort
        val apiKey = currentApiKey(s)
        val engine = pickEngineForDevice()
        val mobiUnsupported = isUnsupportedMobiInferQuant(model)

        // Honour explicit MobiInfer preference, or AUTO when no llama.cpp engine is installed.
        if (s.enginePreference == EnginePreference.MOBIINFER_EMBEDDED ||
            (s.enginePreference == EnginePreference.AUTO && engine == null && _mobiInferInfo.value.nativeLibPresent && !mobiUnsupported)
        ) {
            if (mobiUnsupported) {
                _statusMessage.value = "${model.displayName} は新しい量子化/形式のため MobiInfer 内蔵 (${_mobiInferInfo.value.versionTag}) では文字化けする場合があります。llama.cpp エンジンを推奨します。"
            }
            if (tryLoadWithEmbeddedMobiInfer(model, s, serverPort, apiKey, forceIncludeMmproj)) {
                return true
            }
            if (s.enginePreference == EnginePreference.MOBIINFER_EMBEDDED || engine == null) {
                EngineForegroundService.stop(context)
                return false
            }
        }
        if (engine == null) {
            _statusMessage.value = "エンジンプラグインが未インストールです。設定画面から最新エンジンを取得してください。"
            return false
        }

        // Live Android MemoryInfo pre-flight guard so large models don't crash/LMK-kill the app on attempt 0.
        val liveAvailBytes = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            mi.availMem.takeIf { it > 0L }
        }.getOrNull() ?: _hardware.value.availableRamBytes
        val estResident = model.estimatedResidentBytes
        val preflightTight = estResident > 0L && estResident > (liveAvailBytes * 0.85).toLong()
        val preflightVeryTight = liveAvailBytes < 2L * 1024L * 1024L * 1024L

        val baseOverrides = effectiveOverrides(model.id, s)
        var currentOverrides = baseOverrides
        // Drop stale CPU-forcing failure records caused by memory/LMK kills so GPU/NPU is retried cleanly.
        val failedSet = s.failureHistory
            .filterNot { it.reason.contains("memory", true) || it.reason.contains("mmap", true) || it.reason.contains("137") || it.reason.contains("unknown", true) }
            .toMutableSet()
        var forceNoHost = false
        var forceAdrenoLargeBuffer = false
        var forceDisableCompanions = false
        var disableOpenClMoeGemmIq = false
        var forceOpenClMoeGemvOnly = false
        var disableMoeCacheFit = false
        var extraFitReserveMiB = if (preflightVeryTight) 512 else 0
        var forceShrinkBatch = preflightVeryTight
        var forceNoMlock = preflightTight || preflightVeryTight
        var forceFitAuto = preflightTight || preflightVeryTight
        var forceLazyMode = preflightTight || preflightVeryTight
        var skipMmprojForMemory = false
        var triedDisableOptional = false
        var memoryRetryStage = 0
        var triedOpenClMoeSafe = false
        var triedOpenClGemvOnly = false

        if (preflightTight) {
            _statusMessage.value = if (s.linuxEnabled && estResident > (liveAvailBytes * 0.70).toLong()) {
                "Linux が RAM を使用中のため省メモリ構成 (--fit / lazy) で起動します"
            } else {
                "空き RAM (${formatBytes(liveAvailBytes)}) に合わせて省メモリ構成 (--fit / lazy) で起動します"
            }
        }

        for (attempt in 0 until 8) {
            slotSaveDir.mkdirs()
            val cfg = AutoAcceleratorSelector.resolve(
                hardware = _hardware.value,
                model = model,
                overrides = currentOverrides,
                engineNativeLibDir = engine.nativeLibDir,
                installedVariant = engine.variant,
                failures = failedSet,
                port = serverPort,
                host = currentHost(s),
                apiKey = apiKey,
                engineCapabilities = engineCapabilities.value,
                openClCacheDir = openClCacheDir(),
                slotSaveDir = slotSaveDir.absolutePath,
                sleepIdleSeconds = s.sleepIdleSeconds.takeIf { it > 0 },
                speedHistory = s.speedHistory,
                forceNoHost = forceNoHost,
                forceAdrenoLargeBuffer = forceAdrenoLargeBuffer,
                forceDisableCompanions = forceDisableCompanions,
                disableOpenClMoeGemmIq = disableOpenClMoeGemmIq,
                forceOpenClMoeGemvOnly = forceOpenClMoeGemvOnly,
                disableMoeCacheFit = disableMoeCacheFit,
                skipMmprojForMemory = skipMmprojForMemory,
                forceIncludeMmproj = forceIncludeMmproj,
                extraFitReserveMiB = extraFitReserveMiB,
                forceShrinkBatch = forceShrinkBatch,
                forceNoMlock = forceNoMlock,
                forceFitAuto = forceFitAuto,
                forceLazyMode = forceLazyMode,
            )
            EngineForegroundService.start(context, "${model.displayName} (${cfg.badgeLabel})")
            val ok = processManager.start(engine, cfg, serverPort, apiKey = apiKey)
            if (ok) {
                activeEngineIsMobiInfer = false
                _activeEngineModeLabel.value = "llama.cpp (${engine.llamaTag})"
                _activeBackendDetail.value = cfg.badgeLabel
                lastLoadedModel = model
                lastLoadedEngine = engine
                lastLoadedConfig = cfg
                recomputeContextEstimate()
                _statusMessage.value = "${model.displayName} を準備しました (${cfg.badgeLabel})"
                return true
            }

            val failState = serverState.value as? ServerState.Failed
            val kind = failState?.failureKind ?: FailureKind.UNKNOWN
            val msgText = failState?.message.orEmpty()
            val killedBySignalOrLmk = msgText.contains("code=137") || msgText.contains("code=9") || msgText.contains("code=134")

            if (kind == FailureKind.LINKER_ERROR) {
                if (attempt == 0) {
                    val base = hardwareDetector.detectBaseProfile()
                    _hardware.value = processManager.silentProbe(engine, base, shimDir = linkerShimDir())
                    if (_hardware.value.extraLibDirs.isNotEmpty() || _hardware.value.hexagonExtraLibDirs.isNotEmpty()) {
                        continue
                    }
                }
                EngineForegroundService.stop(context)
                return false
            }

            if (kind == FailureKind.MISSING_FILE_OR_SHARD || kind == FailureKind.INVALID_FLAG) {
                EngineForegroundService.stop(context)
                return false
            }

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

            val logs = failState?.lastLogs.orEmpty()
            if (cfg.backend == BackendType.OPENCL_ADRENO &&
                (FailureClassifier.isOpenClMoeKernelCrash(logs) || (kind == FailureKind.BACKEND_ERROR && model.isMoe))
            ) {
                if (!triedOpenClMoeSafe && cfg.env["GGML_OPENCL_MOE_GEMM_IQ"] != "0") {
                    triedOpenClMoeSafe = true
                    disableOpenClMoeGemmIq = true
                    continue
                }
                if (!triedOpenClGemvOnly) {
                    triedOpenClGemvOnly = true
                    disableOpenClMoeGemmIq = true
                    forceOpenClMoeGemvOnly = true
                    disableMoeCacheFit = true
                    continue
                }
            }

            // Tenacious progressive memory retry: start maximized, escalate only on actual failure!
            // Never permanently ban GPU/NPU into failureHistory for memory/LMK kills.
            if ((kind == FailureKind.MEMORY_OR_MMAP || killedBySignalOrLmk) && cfg.backend != BackendType.CPU) {
                when (memoryRetryStage++) {
                    0 -> {
                        if (cfg.backend == BackendType.OPENCL_ADRENO) forceAdrenoLargeBuffer = true
                        if (cfg.backend == BackendType.HEXAGON_HTP) forceNoHost = true
                        forceFitAuto = true
                        forceLazyMode = true
                        forceNoMlock = true
                        continue
                    }
                    1 -> {
                        extraFitReserveMiB = 512
                        if (!forceIncludeMmproj) skipMmprojForMemory = true
                        continue
                    }
                    2 -> {
                        extraFitReserveMiB = 1024
                        forceShrinkBatch = true
                        continue
                    }
                    3 -> {
                        extraFitReserveMiB = 1536
                        forceShrinkBatch = true
                        if (cfg.loadMode == io.github.tokumeiesu.expressllama.core.model.LoadMode.MMAP && !model.hasPerLayerEmbeddingsOrEngram) {
                            currentOverrides = currentOverrides.copy(loadMode = io.github.tokumeiesu.expressllama.core.model.LoadMode.NONE)
                        }
                        continue
                    }
                    4 -> {
                        extraFitReserveMiB = 2048
                        forceShrinkBatch = true
                        forceLazyMode = true
                        forceNoMlock = true
                        currentOverrides = currentOverrides.copy(contextSize = 2048)
                        _statusMessage.value = "メモリ超過を吸収するため省メモリ構成 (fit+2GB/ctx=2048) で再試行中…"
                        continue
                    }
                }
            }

            if (baseOverrides.backend != BackendType.AUTO) {
                EngineForegroundService.stop(context)
                return false
            }

            // Only fall back across backends on genuine non-memory backend failures.
            if (kind == FailureKind.BACKEND_ERROR) {
                failedSet += AccelerationFailureRecord(
                    modelId = model.id,
                    backend = cfg.backend,
                    speculative = cfg.speculative,
                    reason = failState?.conciseError?.take(80) ?: kind.name.lowercase(),
                )
                settingsStore.update { it.copy(failureHistory = failedSet.toList()) }
                continue
            }

            // Before dropping to slow CPU, try embedded MobiInfer if compatible and available in AUTO mode.
            if (s.enginePreference == EnginePreference.AUTO && _mobiInferInfo.value.nativeLibPresent && !mobiUnsupported) {
                if (tryLoadWithEmbeddedMobiInfer(model, s, serverPort, apiKey, forceIncludeMmproj)) {
                    return true
                }
            }

            EngineForegroundService.stop(context)
            return false
        }
        // Final fallback to embedded MobiInfer if compatible and available.
        if (s.enginePreference == EnginePreference.AUTO && _mobiInferInfo.value.nativeLibPresent && !mobiUnsupported) {
            if (tryLoadWithEmbeddedMobiInfer(model, s, serverPort, apiKey, forceIncludeMmproj)) {
                return true
            }
        }
        EngineForegroundService.stop(context)
        return false
    }

    fun deleteMainModelOnly(model: ModelAsset) {
        viewModelScope.launch(Dispatchers.IO) {
            val s = settings.value
            val failedCfgArgs = (serverState.value as? ServerState.Failed)?.config?.cliArgs.orEmpty()
            val matchesRunningOrFailed = s.activeModelId == model.id ||
                lastLoadedModel?.id == model.id ||
                failedCfgArgs.any { it == model.primaryFilePath }
            if (matchesRunningOrFailed) {
                if (serverState.value !is ServerState.Stopped) {
                    stopServer()
                }
                lastLoadedModel = null
                lastLoadedEngine = null
                lastLoadedConfig = null
            }
            val paths = (listOf(model.primaryFilePath) + model.shardPaths).distinct()
            downloadManager.removeTasksForPaths(paths.toSet())
            paths.forEach { p -> runCatching { File(p).delete() } }
            val parent = File(model.primaryFilePath).parentFile
            if (parent != null && parent.absolutePath != s.modelsDir && parent.listFiles().isNullOrEmpty()) {
                runCatching { parent.delete() }
            }
            val dirs = listOf(s.modelsDir) + s.extraScanDirs
            val remaining = scanner.scanDirectories(dirs, activeSidecarIndex.companionRules)
            _models.value = remaining
            val nextActiveId = StoragePaths.nextActiveModelIdAfterDelete(
                currentActiveId = s.activeModelId,
                deletedId = model.id,
                remainingModelIds = remaining.map { it.id },
            )
            settingsStore.update { cur ->
                cur.copy(
                    activeModelId = nextActiveId,
                    modelOverrides = cur.modelOverrides - model.id,
                    failureHistory = cur.failureHistory.filterNot { it.modelId == model.id },
                )
            }
            refreshSdModels()
            refreshUnattachedCompanions()
            recomputeContextEstimate()
            _statusMessage.value = "本体モデルを削除しました: ${model.displayName}"
        }
    }

    fun deleteSdMainModelOnly(bundle: SdModelBundle) {
        viewModelScope.launch(Dispatchers.IO) {
            val targets = setOf(bundle.primaryPath)
            downloadManager.removeTasksForPaths(targets)
            runCatching { File(bundle.primaryPath).delete() }
            val parent = File(bundle.primaryPath).parentFile
            val sdRoot = File(StoragePaths.DEFAULT_SD_MODELS_DIR).absolutePath
            if (parent != null &&
                parent.absolutePath != sdRoot &&
                parent.absolutePath != settings.value.modelsDir &&
                parent.listFiles().isNullOrEmpty()
            ) {
                runCatching { parent.delete() }
            }
            refreshSdModels()
            refreshUnattachedCompanions()
            _statusMessage.value = "Diffusion 本体モデルを削除しました: ${bundle.name}"
        }
    }

    fun deleteSingleAssetFile(filePath: String, label: String = File(filePath).name) {
        viewModelScope.launch(Dispatchers.IO) {
            val target = File(filePath)
            downloadManager.removeTasksForPaths(setOf(filePath))
            val deleted = runCatching { target.delete() }.getOrDefault(false)
            val parent = target.parentFile
            val sdRoot = File(StoragePaths.DEFAULT_SD_MODELS_DIR).absolutePath
            val modelsRoot = File(settings.value.modelsDir).absolutePath
            if (parent != null &&
                parent.absolutePath != sdRoot &&
                parent.absolutePath != modelsRoot &&
                parent.listFiles().isNullOrEmpty()
            ) {
                runCatching { parent.delete() }
            }
            settingsStore.update { cur ->
                val nextLlm = cur.modelOverrides.mapValues { (_, ov) ->
                    ov.copy(
                        extraSidecarPaths = ov.extraSidecarPaths.filterNot { it == filePath },
                        enabledSidecarPaths = ov.enabledSidecarPaths?.filterNot { it == filePath },
                    )
                }
                val nextSd = cur.sdModelOverrides.mapValues { (_, ov) ->
                    ov.copy(
                        vaePath = if (ov.vaePath == filePath) "" else ov.vaePath,
                        llmPath = if (ov.llmPath == filePath) "" else ov.llmPath,
                        clipLPath = if (ov.clipLPath == filePath) "" else ov.clipLPath,
                        t5xxlPath = if (ov.t5xxlPath == filePath) "" else ov.t5xxlPath,
                    )
                }
                cur.copy(modelOverrides = nextLlm, sdModelOverrides = nextSd)
            }
            scanModels()
            refreshSdModels()
            refreshUnattachedCompanions()
            _statusMessage.value = if (deleted) "ファイルを削除しました: $label" else "ファイル削除に失敗しました: $label"
        }
    }

    fun deleteLocalModel(model: ModelAsset) {
        viewModelScope.launch(Dispatchers.IO) {
            val s = settings.value
            val failedCfgArgs = (serverState.value as? ServerState.Failed)?.config?.cliArgs.orEmpty()
            val matchesRunningOrFailed = s.activeModelId == model.id ||
                lastLoadedModel?.id == model.id ||
                failedCfgArgs.any { it == model.primaryFilePath }
            if (matchesRunningOrFailed) {
                if (serverState.value !is ServerState.Stopped) {
                    stopServer()
                }
                lastLoadedModel = null
                lastLoadedEngine = null
                lastLoadedConfig = null
            }
            val paths = (listOf(model.primaryFilePath) + model.shardPaths + model.sidecars.map { it.filePath }).distinct()
            downloadManager.removeTasksForPaths(paths.toSet())
            paths.forEach { p -> runCatching { File(p).delete() } }
            val parent = File(model.primaryFilePath).parentFile
            if (parent != null && parent.absolutePath != s.modelsDir && parent.listFiles().isNullOrEmpty()) {
                runCatching { parent.delete() }
            }
            val dirs = listOf(s.modelsDir) + s.extraScanDirs
            val remaining = scanner.scanDirectories(dirs, activeSidecarIndex.companionRules)
            _models.value = remaining
            val nextActiveId = StoragePaths.nextActiveModelIdAfterDelete(
                currentActiveId = s.activeModelId,
                deletedId = model.id,
                remainingModelIds = remaining.map { it.id },
            )
            settingsStore.update { cur ->
                cur.copy(
                    activeModelId = nextActiveId,
                    modelOverrides = cur.modelOverrides - model.id,
                    failureHistory = cur.failureHistory.filterNot { it.modelId == model.id },
                )
            }
            recomputeContextEstimate()
            _statusMessage.value = "モデルを削除しました: ${model.displayName}"
        }
    }

    fun deleteSdModel(bundle: SdModelBundle) {
        viewModelScope.launch(Dispatchers.IO) {
            val targets = listOfNotNull(bundle.primaryPath, bundle.vaePath, bundle.llmPath, bundle.clipLPath, bundle.t5xxlPath)
                .distinct()
            downloadManager.removeTasksForPaths(targets.toSet())
            targets.forEach { p -> runCatching { File(p).delete() } }
            val parent = File(bundle.primaryPath).parentFile
            val sdRoot = File(StoragePaths.DEFAULT_SD_MODELS_DIR).absolutePath
            if (parent != null &&
                parent.absolutePath != sdRoot &&
                parent.absolutePath != settings.value.modelsDir &&
                parent.listFiles().isNullOrEmpty()
            ) {
                runCatching { parent.delete() }
            }
            refreshSdModels()
            _statusMessage.value = "Diffusion モデルを削除しました: ${bundle.name}"
        }
    }

    fun stopServer() {
        activeGenerations.values.forEach { it.cancel() }
        activeGenerations.clear()
        _generatingConversationIds.value = emptySet()
        if (activeEngineIsMobiInfer) {
            mobiInferClient.unloadAndStop()
            activeEngineIsMobiInfer = false
        }
        _activeEngineModeLabel.value = "未ロード"
        _activeBackendDetail.value = ""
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

        val attached = _pendingAttachmentDataUrl.value
        _pendingAttachmentDataUrl.value = null
        _pendingFileAttachments.value = emptyList()

        // Automatically flip the sidebar Linux switch ON when the user asks for Linux work.
        if (!settings.value.linuxEnabled && looksLikeLinuxRequest(trimmed)) {
            setLinuxEnabled(true, reason = "Linux の依頼")
        }

        val activeModel = _models.value.firstOrNull { it.id == settings.value.activeModelId }
            ?: _models.value.firstOrNull()
        val running = serverState.value as? ServerState.Running
        if (running == null && activeModel == null) {
            _statusMessage.value = "モデルが見つかりません。「モデル検索」からダウンロードしてください。"
            return
        }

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

        val now = System.currentTimeMillis()
        val convId = _activeConversationId.value ?: UUID.randomUUID().toString().also {
            _activeConversationId.value = it
        }
        val isNewConversation = (conversationMessages[convId] ?: _messages.value).isEmpty()

        val userMsg = UiChatMessage(isUser = true, text = combinedText, imageDataUrl = attached, createdAtMs = now)
        val assistantMsg = UiChatMessage(isUser = false, text = "", isStreaming = true, createdAtMs = now + 1)
        updateConversationMessages(convId) { it + userMsg + assistantMsg }

        val historySnapshot = (conversationMessages[convId] ?: _messages.value).dropLast(1)
        val conversationAlreadyUsedTools = historySnapshot.any { it.toolCalls.isNotEmpty() }
        val agentHistory = buildList {
            add(ChatPayloadMessage(role = "system", content = buildAgentSystemPrompt(activeModel)))
            for (m in historySnapshot) {
                add(ChatPayloadMessage(if (m.isUser) "user" else "assistant", m.text, m.imageDataUrl))
            }
        }.toMutableList()

        activeGenerations.remove(convId)?.cancel()
        _generatingConversationIds.update { it + convId }
        val job = viewModelScope.launch {
          try {
            // Auto-load the model currently shown in the composer if the server is not yet running
            // (or reload with mmproj if an image was attached while mmproj was deferred for RAM).
            if (serverState.value !is ServerState.Running && activeModel != null) {
                _statusMessage.value = "${activeModel.displayName} を自動読み込み中…"
                val loadedOk = loadModelInternal(activeModel, forceIncludeMmproj = attached != null)
                if (!loadedOk) {
                    val failMsg = (serverState.value as? ServerState.Failed)?.message ?: "モデルの自動読み込みに失敗しました"
                    updateConversationMessages(convId) { list ->
                        list.map { if (it.id == assistantMsg.id) it.copy(text = "応答エラー: $failMsg", isStreaming = false) else it }
                    }
                    return@launch
                }
            } else if (attached != null && activeModel?.hasMmproj == true && lastLoadedConfig?.mmprojPath == null) {
                _statusMessage.value = "画像認識のため mmproj を読み込んでいます…"
                loadModelInternal(activeModel, forceIncludeMmproj = true)
            }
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

            maybeExpandOrCompactContext(activeModel)

            val allToolRecords = mutableListOf<AgentToolCallRecord>()
            var accumulatedVisible = ""
            var accumulatedReasoning = ""
            var lastGeneratedImagePath: String? = null
            var tps: Double? = null
            var promptTps: Double? = null
            var accept: Double? = null
            val maxAgentSteps = 12
            var overflowRetried = false
            var skipToolsDueToCtx = false

            var step = 0
            while (step < maxAgentSteps) {
                val activeRunning = serverState.value as? ServerState.Running ?: break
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
                val allEnabledTools = if (skipToolsDueToCtx) emptyList() else AgentToolRegistry.enabledTools(
                    disabledIds = curSettings.disabledToolIds,
                    webEnabled = curSettings.webSearchEnabled,
                    permissionMode = curSettings.agentPermissionMode,
                )
                val activeTools = if (skipToolsDueToCtx) emptyList() else AgentToolRegistry.selectToolsForMessage(
                    userText = combinedText,
                    enabledTools = allEnabledTools,
                    smartAutoSelect = curSettings.smartToolSelection,
                    conversationUsedTools = conversationAlreadyUsedTools || allToolRecords.isNotEmpty(),
                )

                var stepRawContent = ""
                var stepExternalReasoning = ""
                var stepToolCalls: List<AgentToolCall> = emptyList()
                var stepFailed: String? = null
                var contextOverflow: ContextOverflowException? = null
                var firstOutputAtMs = 0L
                var serverPredictedTps: Double? = null

                sseClient.streamChat(
                    port = activeRunning.port,
                    apiKey = activeRunning.apiKey ?: currentApiKey(curSettings),
                    messages = agentHistory,
                    temperature = effectiveTemp,
                    maxTokens = effectiveMaxTokens,
                    reasoningEffort = effectiveEffort,
                    hasEffortLevels = props?.reasoningEffortLevels?.isNotEmpty() == true,
                    tools = activeTools,
                    isMobiInfer = activeEngineIsMobiInfer,
                )
                    .catch { e ->
                        if (e is ContextOverflowException) {
                            contextOverflow = e
                        } else {
                            stepFailed = e.message ?: "streaming error"
                        }
                    }
                    .collect { delta ->
                        when (delta) {
                            is StreamDelta.Content -> {
                                if (firstOutputAtMs == 0L) firstOutputAtMs = System.currentTimeMillis()
                                stepRawContent += delta.text
                            }
                            is StreamDelta.Reasoning -> {
                                if (firstOutputAtMs == 0L) firstOutputAtMs = System.currentTimeMillis()
                                stepExternalReasoning += delta.text
                            }
                            is StreamDelta.ToolCalls -> stepToolCalls = delta.calls
                            is StreamDelta.Speed -> {
                                serverPredictedTps = delta.tokensPerSecond ?: serverPredictedTps
                                tps = delta.tokensPerSecond ?: tps
                                promptTps = delta.promptTokensPerSecond ?: promptTps
                                accept = delta.draftAcceptance ?: accept
                            }
                            is StreamDelta.Usage -> {
                                val total = delta.promptTokens + delta.completionTokens
                                if (total > 0 && _activeConversationId.value == convId) {
                                    _usedContextTokens.value = total
                                }
                            }
                            StreamDelta.Done -> Unit
                        }
                        // Compute real-time tok/s during both thinking and generation!
                        if (firstOutputAtMs > 0L) {
                            val elapsedSec = ((System.currentTimeMillis() - firstOutputAtMs).coerceAtLeast(150L)) / 1000.0
                            val estTokens = ContextManager.estimateTokens(stepRawContent + stepExternalReasoning)
                            val liveTps = serverPredictedTps ?: (estTokens / elapsedSec).takeIf { estTokens >= 2 && it > 0.0 }
                            if (liveTps != null) {
                                tps = liveTps
                                _liveTokensPerSecond.value = liveTps
                            }
                        }
                        val parsed = ReasoningParser.split(stepRawContent, stepExternalReasoning)
                        val displayVisible = if (accumulatedVisible.isNotEmpty() && parsed.visibleText.isNotEmpty()) {
                            "$accumulatedVisible\n\n${parsed.visibleText}"
                        } else {
                            accumulatedVisible.ifEmpty { parsed.visibleText }
                        }
                        val displayReasoning = if (accumulatedReasoning.isNotEmpty() && parsed.reasoningText.isNotEmpty()) {
                            "$accumulatedReasoning\n\n${parsed.reasoningText}"
                        } else {
                            accumulatedReasoning.ifEmpty { parsed.reasoningText }
                        }
                        updateConversationMessages(convId) { list ->
                            list.map {
                                if (it.id != assistantMsg.id) return@map it
                                it.copy(
                                    text = displayVisible,
                                    reasoning = displayReasoning,
                                    toolCalls = allToolRecords.toList(),
                                    generatedImagePath = lastGeneratedImagePath,
                                    tokensPerSecond = tps,
                                    draftAcceptancePercent = accept,
                                    isStreaming = true,
                                    isThinkingInProgress = delta !is StreamDelta.Done && (
                                        parsed.isThinkingInProgress ||
                                            (stepExternalReasoning.isNotEmpty() && stepRawContent.isEmpty() && stepToolCalls.isEmpty())
                                        ),
                                )
                            }
                        }
                    }

                // Auto-recover from exceed_context_size_error (HTTP 400) by expanding -c and retrying seamlessly.
                val overflow = contextOverflow
                if (overflow != null) {
                    if (!overflowRetried && activeModel != null) {
                        overflowRetried = true
                        val needed = overflow.promptTokens + 1024
                        val maxCap = activeModel.maxContextLength.takeIf { it > 0 } ?: 131072
                        val targetPreset = ContextManager.availablePresets(maxCap)
                            .firstOrNull { it >= needed }
                            ?: minOf(maxCap, maxOf(needed, overflow.contextSize * 2))
                        if (targetPreset > overflow.contextSize && targetPreset <= maxCap) {
                            _statusMessage.value = "コンテキスト不足(${overflow.promptTokens}/${overflow.contextSize})を検出 → ${targetPreset} へ自動拡張して再試行中…"
                            settingsStore.update { it.copy(contextSettings = it.contextSettings.copy(selectedContextSize = targetPreset)) }
                            _effectiveContextLimit.value = targetPreset
                            _usedContextTokens.value = overflow.promptTokens
                            reloadActiveModelWithPreservedSlot(activeModel)
                            continue
                        } else if (!skipToolsDueToCtx) {
                            skipToolsDueToCtx = true
                            _statusMessage.value = "コンテキスト上限に収めるためツール定義を省略して再試行します"
                            continue
                        }
                    }
                    stepFailed = overflow.message
                }

                if (stepFailed != null) {
                    val errText = accumulatedVisible.ifBlank { "応答エラー: $stepFailed" }
                    updateConversationMessages(convId) { list ->
                        list.map {
                            if (it.id == assistantMsg.id) {
                                it.copy(text = errText, isStreaming = false, isThinkingInProgress = false)
                            } else it
                        }
                    }
                    persistAssistantMessage(assistantMsg.id, convId, errText, accumulatedReasoning, allToolRecords, lastGeneratedImagePath, tps, accept, activeModel)
                    return@launch
                }

                val parsedStep = ReasoningParser.split(stepRawContent, stepExternalReasoning)
                val (cleanedVisible, inlineCalls) = if (stepToolCalls.isEmpty()) {
                    ToolCallParser.extractInlineToolCalls(parsedStep.visibleText)
                } else {
                    parsedStep.visibleText to emptyList()
                }
                val finalCalls = stepToolCalls.ifEmpty { inlineCalls }

                if (parsedStep.reasoningText.isNotBlank()) {
                    accumulatedReasoning = if (accumulatedReasoning.isNotEmpty()) "$accumulatedReasoning\n\n${parsedStep.reasoningText}" else parsedStep.reasoningText
                }
                if (cleanedVisible.isNotBlank()) {
                    accumulatedVisible = if (accumulatedVisible.isNotEmpty()) "$accumulatedVisible\n\n$cleanedVisible" else cleanedVisible
                }

                if (finalCalls.isEmpty()) {
                    break
                }

                agentHistory += ChatPayloadMessage(role = "assistant", content = cleanedVisible, toolCalls = finalCalls)

                val hostCallbacks = createAgentHostCallbacks(activeModel)
                for (tc in finalCalls) {
                    val def = AgentToolRegistry.byId(tc.name)
                    val recordIdx = allToolRecords.size
                    allToolRecords += AgentToolCallRecord(
                        id = tc.id,
                        name = tc.name,
                        displayName = def?.displayName ?: tc.name,
                        argumentsPreview = tc.argumentsJson.take(240),
                        status = if (def != null && curSettings.agentPermissionMode.requiresApproval(def)) {
                            ToolCallStatus.AWAITING_APPROVAL
                        } else ToolCallStatus.RUNNING,
                    )
                    updateAssistantToolState(convId, assistantMsg.id, accumulatedVisible, accumulatedReasoning, allToolRecords, lastGeneratedImagePath, tps, accept)

                    val approved = if (def != null && curSettings.agentPermissionMode.requiresApproval(def)) {
                        requestToolApproval(
                            AgentPendingApproval(
                                callId = tc.id,
                                toolId = def.id,
                                displayName = def.displayName,
                                argumentsPreview = tc.argumentsJson.take(360),
                                risk = def.risk,
                            ),
                        )
                    } else true

                    if (!approved) {
                        allToolRecords[recordIdx] = allToolRecords[recordIdx].copy(
                            status = ToolCallStatus.DENIED,
                            outputPreview = "ユーザーが実行を拒否しました。",
                        )
                        updateAssistantToolState(convId, assistantMsg.id, accumulatedVisible, accumulatedReasoning, allToolRecords, lastGeneratedImagePath, tps, accept)
                        agentHistory += ChatPayloadMessage(role = "tool", content = "Permission denied by user.", toolCallId = tc.id, toolName = tc.name)
                        continue
                    }

                    allToolRecords[recordIdx] = allToolRecords[recordIdx].copy(status = ToolCallStatus.RUNNING)
                    updateAssistantToolState(convId, assistantMsg.id, accumulatedVisible, accumulatedReasoning, allToolRecords, lastGeneratedImagePath, tps, accept)

                    val result = toolExecutor.execute(tc, hostCallbacks) { progress ->
                        allToolRecords[recordIdx] = allToolRecords[recordIdx].copy(outputPreview = progress)
                        updateAssistantToolState(convId, assistantMsg.id, accumulatedVisible, accumulatedReasoning, allToolRecords, lastGeneratedImagePath, tps, accept)
                    }
                    if (!result.imagePath.isNullOrBlank()) {
                        lastGeneratedImagePath = result.imagePath
                    }
                    allToolRecords[recordIdx] = allToolRecords[recordIdx].copy(
                        status = if (result.ok) ToolCallStatus.DONE else ToolCallStatus.FAILED,
                        outputPreview = result.output.take(1200),
                        imagePath = result.imagePath,
                        durationMs = result.durationMs,
                    )
                    updateAssistantToolState(convId, assistantMsg.id, accumulatedVisible, accumulatedReasoning, allToolRecords, lastGeneratedImagePath, tps, accept)
                    agentHistory += ChatPayloadMessage(
                        role = "tool",
                        content = result.output.take(12_000),
                        toolCallId = tc.id,
                        toolName = tc.name,
                    )
                }

                maybeExpandOrCompactContext(activeModel)
                step++
            }

            updateConversationMessages(convId) { list ->
                list.map {
                    if (it.id != assistantMsg.id) return@map it
                    it.copy(
                        text = accumulatedVisible,
                        reasoning = accumulatedReasoning,
                        toolCalls = allToolRecords.toList(),
                        generatedImagePath = lastGeneratedImagePath,
                        tokensPerSecond = tps,
                        draftAcceptancePercent = accept,
                        isStreaming = false,
                        isThinkingInProgress = false,
                    )
                }
            }
            persistAssistantMessage(assistantMsg.id, convId, accumulatedVisible, accumulatedReasoning, allToolRecords, lastGeneratedImagePath, tps, accept, activeModel)

            // Record measured speed so AutoAcceleratorSelector automatically favors the fastest healthy backend.
            val finalRunning = serverState.value as? ServerState.Running
            if (activeModel != null && finalRunning != null && tps != null && tps!! > 0.0) {
                val rec = SpeedBenchmarkRecord(
                    modelId = activeModel.id,
                    backend = finalRunning.config.backend,
                    speculativeTypeId = finalRunning.config.speculative.name.lowercase(),
                    tokensPerSecond = tps!!,
                    promptTokensPerSecond = promptTps ?: 0.0,
                    draftAcceptancePercent = accept ?: 0.0,
                )
                settingsStore.update { s ->
                    val pruned = s.speedHistory.filterNot { it.modelId == rec.modelId && it.backend == rec.backend && it.speculativeTypeId == rec.speculativeTypeId }
                    s.copy(speedHistory = pruned + rec)
                }
            }
            if (_activeConversationId.value == convId) recomputeContextEstimate()
          } finally {
            if (activeGenerations[convId] == coroutineContext[Job]) {
                activeGenerations.remove(convId)
                _generatingConversationIds.update { it - convId }
                if (activeGenerations.isEmpty()) _liveTokensPerSecond.value = null
            }
          }
        }
        activeGenerations[convId] = job
    }

    private fun updateAssistantToolState(
        convId: String,
        msgId: String,
        visible: String,
        reasoning: String,
        records: List<AgentToolCallRecord>,
        imgPath: String?,
        tps: Double?,
        accept: Double?,
    ) {
        updateConversationMessages(convId) { list ->
            list.map {
                if (it.id != msgId) it
                else it.copy(
                    text = visible,
                    reasoning = reasoning,
                    toolCalls = records.toList(),
                    generatedImagePath = imgPath,
                    tokensPerSecond = tps,
                    draftAcceptancePercent = accept,
                    isStreaming = true,
                    isThinkingInProgress = false,
                )
            }
        }
    }

    private suspend fun persistAssistantMessage(
        msgId: String,
        convId: String,
        text: String,
        reasoning: String,
        records: List<AgentToolCallRecord>,
        imgPath: String?,
        tps: Double?,
        accept: Double?,
        activeModel: ModelAsset?,
    ) {
        val toolJson = if (records.isEmpty()) "" else runCatching { json.encodeToString(records) }.getOrDefault("")
        chatDao.upsertMessage(
            ChatMessageEntity(
                id = msgId,
                conversationId = convId,
                isUser = false,
                text = text,
                reasoning = reasoning,
                imageDataUrl = null,
                tokensPerSecond = tps,
                draftAcceptancePercent = accept,
                createdAt = System.currentTimeMillis(),
                toolCallsJson = toolJson,
                generatedImagePath = imgPath,
            ),
        )
        chatDao.touchConversation(convId, System.currentTimeMillis(), activeModel?.id, activeModel?.displayName)
    }

    private fun buildAgentSystemPrompt(activeModel: ModelAsset?): String = buildString {
        val customSys = settings.value.systemPrompt.trim()
        if (customSys.isNotEmpty()) {
            appendLine(customSys)
            appendLine()
        }
        appendLine("【エージェント実行環境】")
        appendLine("- 権限モード: ${settings.value.agentPermissionMode.displayLabel}")
        appendLine("- ワークスペース: ${if (settings.value.activeProjectDir != null) activeWorkspaceDir().absolutePath else "（未設定）"}")
        appendLine("- Linux環境: ${_linuxStatus.value.statusDetail}")
        appendLine("- diffusion.cpp 画像生成: ${when {
            _sdEngine.value != null && _sdModels.value.isNotEmpty() -> "利用可能 (${_sdModels.value.size}モデル)"
            _sdEngine.value != null -> "エンジン内蔵済 (${_sdEngine.value!!.versionTag} / モデル未配置)"
            else -> "未内蔵"
        }}")
        val enabledSkills = _skills.value.filter { it.enabled }
        if (enabledSkills.isNotEmpty()) {
            appendLine("- 利用可能スキル（必要時は read_skill で手順を参照）: ${enabledSkills.joinToString(", ") { "${it.name}(${it.description.take(40)})" }}")
        }
        val mems = settings.value.agentMemories.takeLast(8)
        if (mems.isNotEmpty()) {
            appendLine("- 記憶済みメモ:")
            mems.forEach { appendLine("  * ${it.key}: ${it.value.take(80)}") }
        }
        if (activeModel != null) {
            appendLine("- ロード中モデル: ${activeModel.displayName}")
        }
    }.trim()

    private suspend fun requestToolApproval(approval: AgentPendingApproval): Boolean {
        val def = CompletableDeferred<Boolean>()
        approvalDeferred = def
        _pendingApproval.value = approval
        return try {
            def.await()
        } finally {
            _pendingApproval.value = null
            approvalDeferred = null
        }
    }

    fun approvePendingTool() {
        approvalDeferred?.complete(true)
    }

    fun denyPendingTool() {
        approvalDeferred?.complete(false)
    }

    private suspend fun askUserInteractive(question: AgentUserQuestion): String {
        val def = CompletableDeferred<String>()
        questionDeferred = def
        _pendingQuestion.value = question
        return try {
            def.await()
        } finally {
            _pendingQuestion.value = null
            questionDeferred = null
        }
    }

    fun answerPendingQuestion(answer: String) {
        questionDeferred?.complete(answer)
    }

    private fun createAgentHostCallbacks(activeModel: ModelAsset?): AgentHostCallbacks = object : AgentHostCallbacks {
        override val hardware: HardwareProfile get() = _hardware.value
        override val installedEngines: List<InstalledEngine> get() = _installedEngines.value
        override val activeModel: ModelAsset? get() = activeModel
        override val contextUsed: Int get() = _usedContextTokens.value
        override val contextLimit: Int get() = _effectiveContextLimit.value
        override val lastTokensPerSecond: Double? get() = telemetry.value.tokensPerSecond
        override val sdEngine: InstalledSdEngine? get() = _sdEngine.value
        override val sdModels: List<SdModelBundle> get() = _sdModels.value
        override val mcpServers: List<McpServerConfig> get() = settings.value.mcpServers
        override val skillsDir: File get() = this@MainViewModel.skillsDir
        override val disabledSkills: Set<String> get() = settings.value.disabledSkillNames
        override val currentPlan: List<AgentPlanStep> get() = _currentPlan.value
        override val memories: List<AgentMemoryEntry> get() = settings.value.agentMemories
        override val goals: List<AgentGoal> get() = settings.value.agentGoals
        override val scheduledTasks: List<AgentScheduledTask> get() = settings.value.scheduledTasks
        override val subagentHistory: List<SubagentRunSummary> get() = this@MainViewModel.subagentHistory
        override val allowFullComputer: Boolean get() = settings.value.agentPermissionMode == AgentPermissionMode.FULL_COMPUTER_AUTO
        override val webEnabled: Boolean get() = settings.value.webSearchEnabled
        override val adbTarget: String get() = settings.value.adbTarget

        override fun onUpdatePlan(steps: List<AgentPlanStep>) {
            _currentPlan.value = steps
        }

        override suspend fun onSaveGoal(goal: AgentGoal) {
            settingsStore.update { s ->
                val list = s.agentGoals.filterNot { it.id == goal.id } + goal
                s.copy(agentGoals = list)
            }
        }

        override suspend fun onSaveMemory(entry: AgentMemoryEntry) {
            settingsStore.update { s ->
                val list = s.agentMemories.filterNot { it.key == entry.key } + entry
                s.copy(agentMemories = list)
            }
        }

        override suspend fun onSaveScheduledTask(task: AgentScheduledTask) {
            settingsStore.update { s -> s.copy(scheduledTasks = s.scheduledTasks.filterNot { it.id == task.id } + task) }
        }

        override suspend fun onCancelScheduledTask(id: String) {
            settingsStore.update { s -> s.copy(scheduledTasks = s.scheduledTasks.filterNot { it.id == id }) }
        }

        override suspend fun onSaveSkill(skill: AgentSkill): AgentSkill {
            val saved = SkillLoader.saveSkill(skillsDir, skill)
            _skills.value = SkillLoader.loadAll(skillsDir, settings.value.disabledSkillNames)
            return saved
        }

        override suspend fun onAskUser(question: AgentUserQuestion): String = askUserInteractive(question)

        override suspend fun onInvokeSubagent(role: String, task: String, allowWeb: Boolean): String {
            val running = serverState.value as? ServerState.Running ?: return "Error: LLM server not running"
            val s = settings.value
            val result = sseClient.completeOnce(
                port = running.port,
                apiKey = running.apiKey ?: currentApiKey(s),
                messages = listOf(
                    ChatPayloadMessage("system", "あなたは専門サブエージェント「$role」です。依頼されたタスクを正確に分析し、要点を簡潔な日本語で報告してください。"),
                    ChatPayloadMessage("user", task),
                ),
                temperature = 0.3,
                maxTokens = 1024,
                reasoningEffort = "off",
            )
            this@MainViewModel.subagentHistory += SubagentRunSummary(
                id = UUID.randomUUID().toString().take(8),
                role = role,
                task = task,
                resultSummary = result,
            )
            return "[サブエージェント:$role]\n$result"
        }

        override suspend fun onGenerateImageWithRamSwap(
            params: SdGenerationParams,
            onProgress: (String) -> Unit,
        ): SdGenerationResult = generateImageWithRamSwap(params, onProgress)

        override suspend fun onEnsureLinuxEnabled(reason: String) {
            if (!settings.value.linuxEnabled) {
                settingsStore.update { it.copy(linuxEnabled = true) }
                _statusMessage.value = "$reason のため Linux を自動で ON にしました"
            }
        }
    }

    private fun looksLikeLinuxRequest(text: String): Boolean =
        Regex("""(?i)(\blinux\b|\bubuntu\b|\bkde\b|\bplasma\b|\bapt(-get)?\b|\bdroiddeck\b|ターミナル|\bterminal\b|linuxデスクトップ|linuxアプリ|linux上)""")
            .containsMatchIn(text)

    /**
     * 4-step RAM-safe diffusion.cpp orchestration:
     * 1) Preserve KV slot & sleep/unload LLM to free RAM/VRAM
     * 2) Execute sd-cli with optimal parameters
     * 3) Return generated PNG path for conversation embedding
     * 4) Always reload LLM & restore slot cache to seamlessly resume the conversation
     */
    private suspend fun generateImageWithRamSwap(
        params: SdGenerationParams,
        onProgress: (String) -> Unit,
    ): SdGenerationResult {
        val sdEng = SdEngineLocator.find(context).also { _sdEngine.value = it }
            ?: return SdGenerationResult(ok = false, error = "内蔵 diffusion.cpp エンジン (libsd_cli.so) が見つかりません。CI ビルド版 APK をご利用ください。")
        val dirs = listOf(
            StoragePaths.DEFAULT_SD_MODELS_DIR,
            settings.value.modelsDir,
            "${settings.value.modelsDir}/sd",
        ) + settings.value.extraScanDirs
        val sdModelList = SdModelScanner.scan(dirs.distinct()).also { _sdModels.value = it }
        val preferredPath = _selectedSdModelPath.value
        val sdModel = sdModelList.firstOrNull { it.primaryPath == preferredPath } ?: sdModelList.firstOrNull()
            ?: return SdGenerationResult(ok = false, error = "${StoragePaths.DEFAULT_SD_MODELS_DIR} に diffusion モデル (.safetensors / .gguf) が見つかりません。")

        val sdOverrides = settings.value.sdModelOverrides[sdModel.primaryPath]
            ?: io.github.tokumeiesu.expressllama.core.runtime.SdModelOverrides()
        val sdInventory = SdModelScanner.listCompanionAssets(dirs.distinct()).also { _sdCompanionInventory.value = it }
        val effectiveSdModel = io.github.tokumeiesu.expressllama.core.runtime.SdParameterSelector
            .autoAttachDownloadedCompanions(sdModel, sdOverrides, sdInventory)
        // Fail fast BEFORE unloading the LLM if a standalone DiT model lacks its required text encoder.
        io.github.tokumeiesu.expressllama.core.runtime.SdParameterSelector
            .validateStandalonePrerequisites(effectiveSdModel, sdOverrides)
            ?.let { preflightError ->
                return SdGenerationResult(
                    ok = false,
                    error = preflightError,
                    modelName = effectiveSdModel.name,
                )
            }

        val savedModel = lastLoadedModel
        val savedEngine = lastLoadedEngine
        val savedConfig = lastLoadedConfig
        val wasMobiInfer = activeEngineIsMobiInfer
        val activeRun = serverState.value as? ServerState.Running
        val swapPort = activeRun?.port ?: activeServerPort
        val apiKey = activeRun?.apiKey ?: currentApiKey(settings.value)
        var slotSaved = false
        var linuxAutoStopped = false

        return try {
            // ① Cancel Whisper recording, stop Linux completely, and unload LLM/MobiInfer
            //    so EVERY byte of RAM & GPU memory is genuinely freed before diffusion.cpp launches.
            runCatching { whisperRecorder.cancel() }

            val linuxAlive = settings.value.linuxEnabled ||
                io.github.tokumeiesu.expressllama.ui.screens.DroidDeckDesktopHost.guestProcess?.isAlive == true ||
                io.github.tokumeiesu.expressllama.ui.screens.DroidDeckDesktopHost.started
            if (linuxAlive) {
                linuxAutoStopped = true
                _agentSwapBanner.value = "画像生成のため Linux を自動 OFF にしてメモリ解放中…"
                onProgress("Linux デスクトップ・音声・補助プロセスを停止して RAM 解放中…")
                settingsStore.update { it.copy(linuxEnabled = false) }
                withContext(Dispatchers.IO) {
                    runCatching { DroidDeckSessionClipboard.stop() }
                    runCatching { DroidDeckPulseAudioHost.stop() }
                    runCatching { DroidDeckDeviceControls.stop() }
                    runCatching { DroidDeckRootSpawner.stop() }
                    runCatching { BwrapSpawner.stop() }
                    io.github.tokumeiesu.expressllama.ui.screens.DroidDeckDesktopHost.stopGuestAndReleaseRam {
                        linuxBridge.killAllGuestProcesses()
                    }
                }
            }

            // Always stop LLM / MobiInfer process completely (not just router unload/sleep)
            // so mmap/OpenCL/GPU buffers are released back to Android before sd-cli starts.
            if (serverState.value is ServerState.Running || activeEngineIsMobiInfer || wasMobiInfer) {
                _agentSwapBanner.value = "画像生成のため LLM スロットを退避・プロセス停止して RAM 解放中…"
                onProgress("LLM KVスロット保存・全メモリ解放中…")
                if (wasMobiInfer || activeEngineIsMobiInfer) {
                    runCatching { mobiInferClient.unloadAndStop() }
                    activeEngineIsMobiInfer = false
                } else if (engineCapabilities.value.supportsSlotSavePath && serverState.value is ServerState.Running) {
                    slotSaved = runCatching { processManager.saveSlot(swapPort, apiKey, 0, "sd-swap.bin") }.getOrDefault(false)
                }
                // NOTE: call processManager.stop() (NOT stopServer() which cancels activeGenerations!)
                runCatching { processManager.stop() }
            }

            // Keep app in foreground priority while diffusion.cpp runs so Android LMK does not kill it.
            EngineForegroundService.start(context, "diffusion.cpp (${effectiveSdModel.name})")

            // Clean stale caches, run GC, and wait briefly for kernel to reclaim freed pages.
            cleanupCachesBeforeModelLoad()
            val sdAvailRam = withContext(Dispatchers.IO) {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
                val mi = android.app.ActivityManager.MemoryInfo()
                var lastAvail = 0L
                val startedWait = System.currentTimeMillis()
                while (System.currentTimeMillis() - startedWait < 3000L) {
                    System.gc()
                    am?.getMemoryInfo(mi)
                    val cur = mi.availMem
                    if (System.currentTimeMillis() - startedWait >= 600L && kotlin.math.abs(cur - lastAvail) < 64L * 1024L * 1024L) {
                        lastAvail = cur
                        break
                    }
                    lastAvail = cur
                    kotlinx.coroutines.delay(250L)
                }
                lastAvail.takeIf { it > 0L } ?: _hardware.value.availableRamBytes
            }

            // Ensure diffusion.cpp capabilities (including libsdopenCL.so flags) are probed before launch.
            val sdCaps = _diffusionCapabilities.value.takeIf { it.isProbed }
                ?: diffusionRunner.probeCapabilities(sdEng, _hardware.value).also { _diffusionCapabilities.value = it }

            // ② Generate image via stable-diffusion.cpp (never aborts on availMem; faithful sdcpp-on-android OpenCL)
            val freeMb = sdAvailRam / (1024L * 1024L)
            _agentSwapBanner.value = "diffusion.cpp (${effectiveSdModel.name}) で画像生成中… (空き RAM: ${freeMb} MB)"
            onProgress("RAM 確保完了 (空き ${freeMb} MB) — diffusion.cpp 起動中…")
            diffusionRunner.generate(
                engine = sdEng,
                model = effectiveSdModel,
                rawParams = params,
                hardware = _hardware.value,
                outputDir = activeGeneratedDir(),
                capabilities = sdCaps,
                overrides = sdOverrides,
                openClCacheDir = openClSdCacheDir(),
                availableRamBytes = sdAvailRam,
                onProgress = { line ->
                    _agentSwapBanner.value = "画像生成中: $line"
                    onProgress(line)
                },
            )
        } finally {
            // ④ Always reload LLM & restore slot cache to continue conversation seamlessly
            if (savedModel != null && wasMobiInfer) {
                _agentSwapBanner.value = "MobiInfer (${savedModel.displayName}) を再ロードして会話へ復帰中…"
                onProgress("LLM を再ロード中…")
                runCatching { tryLoadWithEmbeddedMobiInfer(savedModel, settings.value, swapPort, apiKey, forceIncludeMmproj = false) }
            } else if (savedModel != null && savedEngine != null && savedConfig != null) {
                _agentSwapBanner.value = "LLM (${savedModel.displayName}) を再ロードして会話へ復帰中…"
                onProgress("LLM を再ロード中…")
                val reloaded = runCatching { processManager.start(savedEngine, savedConfig, swapPort, apiKey = apiKey) }.getOrDefault(false)
                if (reloaded && slotSaved) {
                    runCatching { processManager.restoreSlot(swapPort, apiKey, 0, "sd-swap.bin") }
                }
            } else {
                EngineForegroundService.stop(context)
            }
            if (linuxAutoStopped) {
                _statusMessage.value = "画像生成のため Linux を自動 OFF にしてメモリを確保しました（サイドバーからいつでも再起動できます）"
            }
            _agentSwapBanner.value = null
        }
    }

    // ---- Context window management (selectable before/during chat, auto-expand, auto-compact) ----

    fun setContextSize(newSize: Int) {
        viewModelScope.launch {
            settingsStore.update { it.copy(contextSettings = it.contextSettings.copy(selectedContextSize = newSize)) }
            val activeModel = _models.value.firstOrNull { it.id == settings.value.activeModelId }
            val targetLabel = if (newSize == 0) "自動" else "${newSize} tokens"
            _effectiveContextLimit.value = if (newSize > 0) newSize else (activeModel?.let { previewConfigFor(it)?.contextSize } ?: 8192)
            if (serverState.value is ServerState.Running && activeModel != null) {
                _statusMessage.value = "コンテキスト上限を $targetLabel に変更し再ロード中…"
                reloadActiveModelWithPreservedSlot(activeModel)
            } else {
                _statusMessage.value = "コンテキスト上限を $targetLabel に設定しました"
            }
        }
    }

    fun setAutoExpandContext(enabled: Boolean) {
        updateSettings { it.copy(contextSettings = it.contextSettings.copy(autoExpand = enabled)) }
    }

    fun setAutoCompactContext(enabled: Boolean) {
        updateSettings { it.copy(contextSettings = it.contextSettings.copy(autoCompact = enabled)) }
    }

    private suspend fun reloadActiveModelWithPreservedSlot(model: ModelAsset) {
        val engine = lastLoadedEngine ?: pickEngineForDevice() ?: return
        val s = settingsStore.settingsFlow.first()
        val serverPort = pickLocalPort(s)
        activeServerPort = serverPort
        val apiKey = currentApiKey(s)
        val ov = effectiveOverrides(model.id, s)
        val cfg = AutoAcceleratorSelector.resolve(
            hardware = _hardware.value,
            model = model,
            overrides = ov,
            engineNativeLibDir = engine.nativeLibDir,
            installedVariant = engine.variant,
            failures = s.failureHistory.toSet(),
            port = serverPort,
            host = currentHost(s),
            apiKey = apiKey,
            engineCapabilities = engineCapabilities.value,
            openClCacheDir = openClCacheDir(),
            slotSaveDir = slotSaveDir.absolutePath,
            sleepIdleSeconds = s.sleepIdleSeconds.takeIf { it > 0 },
            speedHistory = s.speedHistory,
        )
        val ok = processManager.start(engine, cfg, serverPort, apiKey = apiKey)
        if (ok) {
            lastLoadedModel = model
            lastLoadedEngine = engine
            lastLoadedConfig = cfg
            recomputeContextEstimate()
        }
    }

    private suspend fun maybeExpandOrCompactContext(activeModel: ModelAsset?) {
        activeModel ?: return
        val s = settings.value
        val used = _usedContextTokens.value
        val limit = _effectiveContextLimit.value
        val nextExpanded = ContextManager.shouldAutoExpand(
            usedTokens = used,
            currentLimit = limit,
            settings = s.contextSettings,
            modelMaxContext = activeModel.maxContextLength,
            usableRamBytes = _hardware.value.usableLlmRamBytes,
            residentModelBytes = activeModel.estimatedResidentBytes,
        )
        if (nextExpanded != null) {
            _statusMessage.value = "コンテキストを $limit → $nextExpanded tokens に自動拡張しました"
            settingsStore.update { it.copy(contextSettings = it.contextSettings.copy(selectedContextSize = nextExpanded)) }
            _effectiveContextLimit.value = nextExpanded
            reloadActiveModelWithPreservedSlot(activeModel)
            return
        }
        val canExpandMore = ContextManager.nextExpandedContext(
            limit, activeModel.maxContextLength, _hardware.value.usableLlmRamBytes, activeModel.estimatedResidentBytes,
        ) != null
        if (ContextManager.shouldAutoCompact(used, limit, s.contextSettings, canExpandMore)) {
            compactConversationNow()
        }
    }

    fun compactConversationNow() {
        val convId = _activeConversationId.value ?: return
        val running = serverState.value as? ServerState.Running ?: return
        val currentMsgs = _messages.value
        if (currentMsgs.size < 4 || _isCompacting.value) return
        viewModelScope.launch {
            _isCompacting.value = true
            runCatching {
                val keepTail = 2
                val older = currentMsgs.dropLast(keepTail)
                val recent = currentMsgs.takeLast(keepTail)
                val transcript = older.joinToString("\n\n") { m ->
                    "${if (m.isUser) "User" else "Assistant"}: ${m.text.take(1500)}"
                }
                val summary = sseClient.completeOnce(
                    port = running.port,
                    apiKey = running.apiKey ?: currentApiKey(settings.value),
                    messages = listOf(
                        ChatPayloadMessage("system", "会話履歴の圧縮要約アシスタントです。重要な事実・決定・未完了タスクを漏らさず簡潔にまとめてください。"),
                        ChatPayloadMessage("user", ContextManager.buildCompactionPrompt(transcript)),
                    ),
                    temperature = 0.2,
                    maxTokens = 768,
                    reasoningEffort = "off",
                )
                val summaryMsg = UiChatMessage(
                    isUser = false,
                    text = "【会話サマリー（自動圧縮済み）】\n$summary",
                )
                val compacted = listOf(summaryMsg) + recent
                _messages.value = compacted
                chatDao.deleteMessagesForConversation(convId)
                val baseTime = System.currentTimeMillis()
                compacted.forEachIndexed { idx, m ->
                    chatDao.upsertMessage(
                        ChatMessageEntity(
                            id = m.id,
                            conversationId = convId,
                            isUser = m.isUser,
                            text = m.text,
                            reasoning = m.reasoning,
                            imageDataUrl = m.imageDataUrl,
                            tokensPerSecond = m.tokensPerSecond,
                            draftAcceptancePercent = m.draftAcceptancePercent,
                            createdAt = baseTime + idx,
                            generatedImagePath = m.generatedImagePath,
                        ),
                    )
                }
                recomputeContextEstimate()
                _statusMessage.value = "会話を圧縮しました（${older.size}件 → サマリー1件）"
            }.onFailure { e ->
                _statusMessage.value = "圧縮に失敗しました: ${e.message}"
            }
            _isCompacting.value = false
        }
    }

    // ---- Agent Settings, Skills & MCP ----

    fun toggleWebSearch() = updateSettings { it.copy(webSearchEnabled = !it.webSearchEnabled) }

    fun toggleSmartToolSelection(enabled: Boolean) = updateSettings { it.copy(smartToolSelection = enabled) }

    fun setAgentPermissionMode(mode: AgentPermissionMode) = updateSettings { it.copy(agentPermissionMode = mode) }

    fun toggleToolEnabled(toolId: String, enabled: Boolean) {
        updateSettings { s ->
            s.copy(disabledToolIds = if (enabled) s.disabledToolIds - toolId else s.disabledToolIds + toolId)
        }
        if (enabled && (toolId == "run_linux_command" || toolId == "install_linux_package")) {
            ensureLinuxReadyIfEnabled()
        }
    }

    fun toggleSkillEnabled(name: String, enabled: Boolean) {
        updateSettings { s ->
            s.copy(disabledSkillNames = if (enabled) s.disabledSkillNames - name else s.disabledSkillNames + name)
        }
        _skills.value = SkillLoader.loadAll(skillsDir, if (enabled) settings.value.disabledSkillNames - name else settings.value.disabledSkillNames + name)
    }

    fun saveCustomSkill(name: String, description: String, body: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val saved = SkillLoader.saveSkill(skillsDir, AgentSkill(name, description, body, source = "user"))
            _skills.value = SkillLoader.loadAll(skillsDir, settings.value.disabledSkillNames)
            _statusMessage.value = "スキルを保存しました: ${saved.name}"
        }
    }

    fun deleteCustomSkill(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            SkillLoader.deleteSkill(skillsDir, name)
            _skills.value = SkillLoader.loadAll(skillsDir, settings.value.disabledSkillNames)
            ensureLinuxReadyIfEnabled()
        }
    }

    fun importSkillFile(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("ファイルを読み込めません")
                val fallbackName = queryDisplayName(uri)?.removeSuffix(".md") ?: "imported-skill"
                val parsed = SkillLoader.parseSkillMarkdown(raw, fallbackName, source = "imported")
                SkillLoader.saveSkill(skillsDir, parsed)
                _skills.value = SkillLoader.loadAll(skillsDir, settings.value.disabledSkillNames)
                _statusMessage.value = "スキルを取り込みました: ${parsed.name}"
            }.onFailure { e ->
                _statusMessage.value = "スキル取込失敗: ${e.message}"
            }
        }
    }

    fun addMcpServer(name: String, url: String) = updateSettings { s ->
        val cfg = McpServerConfig(id = UUID.randomUUID().toString().take(8), name = name.trim(), url = url.trim())
        s.copy(mcpServers = s.mcpServers + cfg)
    }

    fun removeMcpServer(id: String) = updateSettings { s ->
        s.copy(mcpServers = s.mcpServers.filterNot { it.id == id })
    }

    fun cancelScheduledTask(id: String) {
        AgentScheduleWorker.cancel(context, id)
        updateSettings { s -> s.copy(scheduledTasks = s.scheduledTasks.filterNot { it.id == id }) }
    }

    fun reoptimizeSpeed() {
        viewModelScope.launch {
            settingsStore.update { it.copy(failureHistory = emptyList(), speedHistory = emptyList()) }
            refreshEnvironmentAndProbe()
        EngineForegroundService.onAppTaskRemoved = {
            unloadActiveModel(silent = true)
        }
            _models.value.firstOrNull { it.id == settings.value.activeModelId }?.let { loadModel(it) }
            _statusMessage.value = "最速バックエンドと最新 llama.cpp / diffusion.cpp 最適化を再検出しています…"
        }
    }

    fun stopGeneration(conversationId: String? = _activeConversationId.value) {
        val convId = conversationId ?: return
        activeGenerations.remove(convId)?.cancel()
        _generatingConversationIds.update { it - convId }
        updateConversationMessages(convId) { list ->
            list.map { if (it.isStreaming) it.copy(isStreaming = false, isThinkingInProgress = false) else it }
        }
    }

    fun editAndResendMessage(messageId: String, newText: String) {
        val convId = _activeConversationId.value ?: return
        val idx = _messages.value.indexOfFirst { it.id == messageId && it.isUser }
        if (idx < 0 || newText.isBlank()) return
        viewModelScope.launch {
            stopGeneration(convId)
            val prefix = _messages.value.take(idx)
            conversationMessages[convId] = prefix
            _messages.value = prefix
            chatDao.deleteMessagesForConversation(convId)
            val baseTime = System.currentTimeMillis() - prefix.size * 10L
            prefix.forEachIndexed { i, m ->
                chatDao.upsertMessage(
                    ChatMessageEntity(
                        id = m.id,
                        conversationId = convId,
                        isUser = m.isUser,
                        text = m.text,
                        reasoning = m.reasoning,
                        imageDataUrl = m.imageDataUrl,
                        tokensPerSecond = m.tokensPerSecond,
                        draftAcceptancePercent = m.draftAcceptancePercent,
                        createdAt = baseTime + i,
                        generatedImagePath = m.generatedImagePath,
                    ),
                )
            }
            sendMessage(newText)
        }
    }

    fun rerunMessage(messageId: String) {
        val msg = _messages.value.firstOrNull { it.id == messageId && it.isUser } ?: return
        editAndResendMessage(messageId, msg.text)
    }

    fun newChat() {
        // Never cancel running background generations when starting a new chat!
        _activeConversationId.value = null
        _messages.value = emptyList()
        recomputeContextEstimate()
    }

    // ---- Hugging Face search & auto-sidecar resolution ----

    fun setExploreMode(mode: ExploreMode) {
        _exploreMode.value = mode
        _selectedFeatureFilterId.value = null
        if (mode != ExploreMode.DOWNLOADED) {
            searchHuggingFace()
        }
    }

    fun updateHfQuery(q: String) {
        _hfQuery.value = q
    }

    fun updateHfAuthorQuery(author: String) {
        _hfAuthorQuery.value = author
    }

    fun selectHfSortOption(option: HfSortOption) {
        _hfSortOption.value = option
        searchHuggingFace()
    }

    fun selectHfFeatureFilter(featureId: String?) {
        _selectedFeatureFilterId.value = featureId
        searchHuggingFace()
    }

    fun searchHuggingFace() {
        viewModelScope.launch {
            _isSearchingHf.value = true
            runCatching {
                val client = createHfClient()
                val author = _hfAuthorQuery.value.trim().takeIf { it.isNotEmpty() }
                val sort = _hfSortOption.value
                if (_exploreMode.value == ExploreMode.DIFFUSION) {
                    client.searchDiffusionModels(query = _hfQuery.value, author = author, sort = sort)
                } else {
                    val token = _selectedFeatureFilterId.value?.let { fid ->
                        _activeFeatures.value.firstOrNull { it.id == fid }?.searchQueryToken
                    }
                    client.searchGgufModels(query = _hfQuery.value, searchToken = token, author = author, sort = sort)
                }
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
            val isDiff = _exploreMode.value == ExploreMode.DIFFUSION
            _exploreSheet.value = ExploreSheetState(repoId = repoId, isDiffusion = isDiff, isLoading = true, isLoadingReadme = true)
            launch {
                val md = runCatching { createHfClient().fetchRepoReadme(repoId) }.getOrNull()
                _exploreSheet.update { st ->
                    if (st?.repoId == repoId) st.copy(readmeMarkdown = md, isLoadingReadme = false) else st
                }
            }
            runCatching {
                val client = createHfClient()
                if (isDiff) {
                    val files = client.fetchDiffusionRepoFiles(repoId)
                    cachedDiffusionFiles = files
                    val extraFiles = files.filter { f ->
                        val l = f.path.lowercase()
                        l.endsWith(".safetensors") || l.endsWith(".gguf") || l.endsWith(".ckpt") ||
                            l.endsWith(".sft") || l.endsWith(".bin") || l.endsWith(".pt") || l.endsWith(".pth")
                    }.sortedBy { it.path.substringAfterLast('/').lowercase() }
                    val bundles = client.groupDiffusionBundles(repoId, files)
                    val recommended = bundles.firstOrNull { it.primaryFile.sizeBytes <= _hardware.value.usableLlmRamBytes * 0.7 }
                        ?: bundles.firstOrNull()
                    val plan = recommended?.let { client.resolveDiffusionDownloadPlanWithHub(repoId, it, files) }
                    val defaultUrls = plan?.companions
                        ?.filter { it.selectedByDefault }
                        ?.map { it.file.downloadUrl }
                        ?.toSet()
                        .orEmpty()
                    _exploreSheet.update { cur ->
                        ExploreSheetState(
                            repoId = repoId,
                            isDiffusion = true,
                            isLoading = false,
                            diffusionBundles = bundles,
                            selectedDiffusionBundle = recommended,
                            diffusionPlan = plan,
                            selectedSidecarPaths = defaultUrls,
                            allExtraFiles = extraFiles,
                            individualOnlyMode = bundles.isEmpty(),
                            readmeMarkdown = cur?.readmeMarkdown,
                            isLoadingReadme = cur?.isLoadingReadme ?: false,
                        )
                    }
                } else {
                    val details = client.fetchRepoDetails(repoId)
                    cachedRepoFiles = details
                    val extraFiles = details.first.filter { f ->
                        val l = f.path.lowercase()
                        l.endsWith(".gguf") || l.endsWith(".safetensors") || l.endsWith(".bin") ||
                            l.endsWith(".pt") || l.endsWith(".pth")
                    }.sortedBy { it.path.substringAfterLast('/').lowercase() }
                    val bundles = client.groupQuantBundles(details.first)
                    val recommended = pickRecommendedBundle(bundles)
                    val companionOnly = if (bundles.isEmpty()) {
                        client.extractRepoCompanions(repoId, details.first)
                    } else {
                        emptyList()
                    }
                    val defaultCompanionUrls = companionOnly.filter { it.selectedByDefault }.map { it.file.downloadUrl }.toSet()
                    _exploreSheet.update { cur ->
                        ExploreSheetState(
                            repoId = repoId,
                            isDiffusion = false,
                            isLoading = false,
                            bundles = bundles,
                            selectedBundle = recommended,
                            companionOnlyItems = companionOnly,
                            selectedSidecarPaths = defaultCompanionUrls,
                            allExtraFiles = extraFiles,
                            individualOnlyMode = bundles.isEmpty(),
                            readmeMarkdown = cur?.readmeMarkdown,
                            isLoadingReadme = cur?.isLoadingReadme ?: false,
                        )
                    }
                    if (recommended != null) resolveSidecarsFor(repoId, recommended)
                }
            }.onFailure { e ->
                _exploreSheet.update { cur ->
                    ExploreSheetState(
                        repoId = repoId,
                        isDiffusion = isDiff,
                        isLoading = false,
                        error = e.message,
                        readmeMarkdown = cur?.readmeMarkdown,
                        isLoadingReadme = cur?.isLoadingReadme ?: false,
                    )
                }
            }
        }
    }

    fun selectExploreDiffusionBundle(bundle: DiffusionModelBundle) {
        val current = _exploreSheet.value ?: return
        val localPlan = createHfClient().resolveDiffusionDownloadPlan(current.repoId, bundle, cachedDiffusionFiles)
        val localDefaults = localPlan.companions.filter { it.selectedByDefault }.map { it.file.downloadUrl }.toSet()
        _exploreSheet.value = current.copy(
            selectedDiffusionBundle = bundle,
            diffusionPlan = localPlan,
            selectedSidecarPaths = localDefaults,
            isResolvingSidecars = bundle.isStandalone,
        )
        if (bundle.isStandalone) {
            viewModelScope.launch {
                val resolved = runCatching {
                    createHfClient().resolveDiffusionDownloadPlanWithHub(current.repoId, bundle, cachedDiffusionFiles)
                }.getOrDefault(localPlan)
                _exploreSheet.update { cur ->
                    if (cur?.repoId != current.repoId || cur.selectedDiffusionBundle != bundle) cur
                    else cur.copy(
                        diffusionPlan = resolved,
                        selectedSidecarPaths = resolved.companions.filter { it.selectedByDefault }.map { it.file.downloadUrl }.toSet(),
                        isResolvingSidecars = false,
                    )
                }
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

    fun toggleIndividualOnlyMode() {
        _exploreSheet.update { st ->
            if (st == null) return@update null
            st.copy(individualOnlyMode = !st.individualOnlyMode)
        }
    }

    fun toggleExploreExtraFile(file: HfFileEntry) {
        _exploreSheet.update { st ->
            if (st == null) return@update null
            val next = st.selectedExtraFileUrls.toMutableSet()
            if (file.downloadUrl in next) next.remove(file.downloadUrl) else next.add(file.downloadUrl)
            st.copy(selectedExtraFileUrls = next)
        }
    }

    fun startSelectedDownload() {
        val st = _exploreSheet.value ?: return
        val s = settings.value
        val targetRoot = if (st.isDiffusion) StoragePaths.DEFAULT_SD_MODELS_DIR else s.modelsDir
        val pickedExtras = st.allExtraFiles.filter { it.downloadUrl in st.selectedExtraFileUrls }

        if (st.individualOnlyMode) {
            val err = downloadManager.enqueueIndividualFiles(
                repoId = st.repoId,
                files = pickedExtras,
                rootDir = targetRoot,
                hfToken = s.hfToken,
                wifiOnly = s.wifiOnlyDownloads,
                onBatchCompleted = { scanModels(); refreshSdModels() },
            )
            if (err != null) {
                _statusMessage.value = err
            } else {
                _exploreSheet.value = null
                _statusMessage.value = "個別ファイル (${pickedExtras.size}件) のダウンロードを開始しました"
            }
            return
        }

        if (st.isDiffusion) {
            val dPlan = st.diffusionPlan ?: return
            val selected = dPlan.companions.filter { it.file.downloadUrl in st.selectedSidecarPaths }
            val alreadyQueued = (listOf(dPlan.bundle.primaryFile) + selected.map { it.file }).map { it.downloadUrl }.toSet()
            val extraUnqueued = pickedExtras.filterNot { it.downloadUrl in alreadyQueued }
            val err = downloadManager.enqueueDiffusionPlan(
                plan = dPlan,
                selectedCompanions = selected,
                sdModelsRootDir = StoragePaths.DEFAULT_SD_MODELS_DIR,
                hfToken = s.hfToken,
                wifiOnly = s.wifiOnlyDownloads,
                onBatchCompleted = { refreshSdModels(); scanModels() },
            )
            if (err != null) {
                _statusMessage.value = err
            } else {
                if (extraUnqueued.isNotEmpty()) {
                    downloadManager.enqueueIndividualFiles(
                        repoId = st.repoId,
                        files = extraUnqueued,
                        rootDir = StoragePaths.DEFAULT_SD_MODELS_DIR,
                        hfToken = s.hfToken,
                        wifiOnly = s.wifiOnlyDownloads,
                        onBatchCompleted = { refreshSdModels(); scanModels() },
                    )
                }
                _exploreSheet.value = null
                _statusMessage.value = "Diffusion 本体と対応ファイル (${selected.size + extraUnqueued.size}件) を Download/ExpressLlama/sd へダウンロード開始しました"
            }
            return
        }
        val plan = st.downloadPlan
        if (plan != null) {
            val selected = plan.sidecars.filter { it.file.downloadUrl in st.selectedSidecarPaths }
            val alreadyQueued = (plan.quantBundle.shardFiles + selected.map { it.file }).map { it.downloadUrl }.toSet()
            val extraUnqueued = pickedExtras.filterNot { it.downloadUrl in alreadyQueued }
            val err = downloadManager.enqueuePlan(
                plan = plan,
                selectedSidecars = selected,
                modelsRootDir = s.modelsDir,
                hfToken = s.hfToken,
                wifiOnly = s.wifiOnlyDownloads,
                onBatchCompleted = { scanModels(); refreshSdModels() },
            )
            if (err != null) {
                _statusMessage.value = err
            } else {
                if (extraUnqueued.isNotEmpty()) {
                    downloadManager.enqueueIndividualFiles(
                        repoId = st.repoId,
                        files = extraUnqueued,
                        rootDir = s.modelsDir,
                        hfToken = s.hfToken,
                        wifiOnly = s.wifiOnlyDownloads,
                        onBatchCompleted = { scanModels(); refreshSdModels() },
                    )
                }
                _exploreSheet.value = null
                _statusMessage.value = "本体と対応ファイル (${selected.size + extraUnqueued.size}件) をダウンロード開始しました"
            }
        } else if (st.companionOnlyItems.isNotEmpty()) {
            val selected = st.companionOnlyItems.filter { it.file.downloadUrl in st.selectedSidecarPaths }
            val err = downloadManager.enqueueCompanionsOnly(
                repoId = st.repoId,
                selectedSidecars = selected,
                modelsRootDir = s.modelsDir,
                hfToken = s.hfToken,
                wifiOnly = s.wifiOnlyDownloads,
                onBatchCompleted = { scanModels(); refreshSdModels() },
            )
            if (err != null) {
                _statusMessage.value = err
            } else {
                _exploreSheet.value = null
                _statusMessage.value = "アダプタ / 同梱ファイル (${selected.size}件) をダウンロード開始しました"
            }
        } else if (pickedExtras.isNotEmpty()) {
            val err = downloadManager.enqueueIndividualFiles(
                repoId = st.repoId,
                files = pickedExtras,
                rootDir = targetRoot,
                hfToken = s.hfToken,
                wifiOnly = s.wifiOnlyDownloads,
                onBatchCompleted = { scanModels(); refreshSdModels() },
            )
            if (err != null) {
                _statusMessage.value = err
            } else {
                _exploreSheet.value = null
                _statusMessage.value = "個別ファイル (${pickedExtras.size}件) のダウンロードを開始しました"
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
                _statusMessage.value = if (updates.isEmpty()) "すべて最新バージョンです" else "${updates.size}件の更新が利用可能です"
            }
        }
    }

    fun startUpdate(update: AvailableUpdate) {
        viewModelScope.launch {
            runCatching {
                _updateProgress.value = 0f
                if (update is AvailableUpdate.EngineUpdate) {
                    // Non-app updates (llama.cpp engines, etc.) always install in-app — zero APK prompt!
                    if (update.entry.variant == "snapdragon" || update.entry.variant == "vulkan") {
                        updater.downloadAndInstallEngineInApp(
                            update = update,
                            enginesRootDir = pluginLocator.enginesRootDir(),
                        ) { dl, total ->
                            _updateProgress.value = if (total > 0L) dl.toFloat() / total.toFloat() else null
                        }
                        _updateProgress.value = null
                        _availableUpdates.update { list -> list.filterNot { it == update } }
                        refreshEnvironmentAndProbe()
                        _statusMessage.value = "エンジンをアプリ内更新しました: ${update.versionName}"
                        return@launch
                    }
                    _updateProgress.value = null
                    _availableUpdates.update { list -> list.filterNot { it == update } }
                    _statusMessage.value = "${update.label} は本体アプリ内蔵ランタイムのためアプリ内管理されます"
                    return@launch
                }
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

    private val _allFilesAccessGranted = MutableStateFlow(true)
    val allFilesAccessGranted: StateFlow<Boolean> = _allFilesAccessGranted.asStateFlow()

    @Suppress("DEPRECATION")
    private var modelDirObserver: android.os.FileObserver? = null

    private fun refreshModelDirObserver(modelsDir: String) {
        if (!hasAllFilesAccess()) return
        runCatching {
            modelDirObserver?.stopWatching()
            val dir = File(modelsDir)
            if (!dir.isDirectory) return
            val mask = android.os.FileObserver.CREATE or
                android.os.FileObserver.DELETE or
                android.os.FileObserver.MOVED_TO or
                android.os.FileObserver.MOVED_FROM or
                android.os.FileObserver.CLOSE_WRITE
            val observer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                object : android.os.FileObserver(dir, mask) {
                    override fun onEvent(event: Int, path: String?) {
                        viewModelScope.launch {
                            kotlinx.coroutines.delay(400)
                            scanModels()
                            refreshSdModels()
                        }
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                object : android.os.FileObserver(dir.absolutePath, mask) {
                    override fun onEvent(event: Int, path: String?) {
                        viewModelScope.launch {
                            kotlinx.coroutines.delay(400)
                            scanModels()
                            refreshSdModels()
                        }
                    }
                }
            }
            observer.startWatching()
            modelDirObserver = observer
        }
    }

    fun onActivityResumed() {
        val grantedNow = hasAllFilesAccess()
        _allFilesAccessGranted.value = grantedNow
        refreshEnvironmentAndProbe()
        EngineForegroundService.onAppTaskRemoved = {
            unloadActiveModel(silent = true)
        }
        scanModels()
        refreshSdModels()
        refreshModelDirObserver(settings.value.modelsDir)
        if (settings.value.linuxEnabled) {
            runCatching { DroidDeckSessionClipboard.refresh(changed = false) }
        }
        val apk = downloadedApkPendingInstall
        if (apk != null && apk.exists() && updater.canRequestPackageInstalls()) {
            downloadedApkPendingInstall = null
            _pendingPermissionUpdate.value = null
            runCatching { updater.installApk(apk) }
                .onFailure { _statusMessage.value = "インストール開始に失敗しました: ${it.message}" }
        }
    }

    fun onWindowFocusGained() {
        if (settings.value.linuxEnabled) {
            runCatching { DroidDeckSessionClipboard.refresh(changed = false) }
        }
    }

    fun rollbackEnginePlugin(variant: EngineVariant) {
        val current = pluginLocator.find(variant)
        if (current?.isInApp == true) {
            viewModelScope.launch(Dispatchers.IO) {
                unloadActiveModel(silent = true)
                runCatching { File(pluginLocator.enginesRootDir(), variant.id).deleteRecursively() }
                refreshEnvironmentAndProbe()
                _statusMessage.value = "アプリ内エンジン (${current.llamaTag}) を削除しました"
            }
            return
        }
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
            scanModels(settingsStore.settingsFlow.first())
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
            val sdCaps = _diffusionCapabilities.value
            appendLine("Diffusion (Embedded): engine=${_sdEngine.value?.versionTag ?: "none"} probed=${sdCaps.isProbed} (flags=${sdCaps.supportedFlags.size}) vulkan=${sdCaps.supportsVulkanBackend} fa=${sdCaps.supportsDiffusionFa || sdCaps.supportsFlashAttn} models=${_sdModels.value.size}")
            appendLine("Whisper (Embedded): engine=${_whisperEngine.value?.versionTag ?: "none"} models=${_whisperModels.value.size}")
            val linux = _linuxStatus.value
            appendLine("Linux (Embedded DroidDeck): proot=${linux.prootReady} wayland=${linux.waylandReady} rootfs=${linux.rootfsInstalled} desktop=${linux.desktopInstalled} audio=${DroidDeckPulseAudioHost.lastDiagnosticSummary.ifBlank { "-" }} detail=${linux.statusDetail}")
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
            val linuxDiag = buildLinuxDiagnosticReport(maxLinesPerFile = 25)
            if (linuxDiag.isNotBlank()) {
                appendLine()
                append(linuxDiag)
            }
        }
    }

    fun buildLinuxDiagnosticReport(maxLinesPerFile: Int = 80): String {
        val dir = linuxBridge.sharedLinuxDir()
        val linux = _linuxStatus.value
        val files = listOf("audio.log", "desktop.log", "desktop-console.log", "session.log", "wayland.log")
        return buildString {
            appendLine("=== ExpressLlama DroidDeck Linux Diagnostics ===")
            appendLine("proot=${linux.prootReady} wayland=${linux.waylandReady} rootfs=${linux.rootfsInstalled} desktop=${linux.desktopInstalled} ver=${linux.installedVersion ?: "-"}")
            appendLine("detail=${linux.statusDetail}")
            appendLine("sharedDir=${dir.absolutePath}")
            files.forEach { name ->
                val f = File(dir, name)
                if (f.isFile && f.length() > 0L) {
                    val tail = runCatching { f.readLines().takeLast(maxLinesPerFile) }.getOrNull().orEmpty()
                    if (tail.isNotEmpty()) {
                        appendLine("--- $name (${f.length()} bytes) ---")
                        tail.forEach { appendLine(it) }
                    }
                }
            }
        }.trim()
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
