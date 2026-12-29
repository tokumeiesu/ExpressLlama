package io.github.tokumeiesu.expressllama.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.core.agent.AgentPendingApproval
import io.github.tokumeiesu.expressllama.core.agent.AgentPermissionMode
import io.github.tokumeiesu.expressllama.core.agent.AgentPlanStep
import io.github.tokumeiesu.expressllama.core.agent.AgentSkill
import io.github.tokumeiesu.expressllama.core.agent.AgentToolCallRecord
import io.github.tokumeiesu.expressllama.core.agent.AgentToolRegistry
import io.github.tokumeiesu.expressllama.core.agent.AgentUserQuestion
import io.github.tokumeiesu.expressllama.core.agent.PlanStepStatus
import io.github.tokumeiesu.expressllama.core.agent.ToolCallStatus
import io.github.tokumeiesu.expressllama.core.model.ContextManager
import io.github.tokumeiesu.expressllama.core.model.EngineCapabilities
import io.github.tokumeiesu.expressllama.core.model.ModelAsset
import io.github.tokumeiesu.expressllama.core.model.ModelLaunchOverrides
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import io.github.tokumeiesu.expressllama.core.runtime.DiffusionCapabilities
import io.github.tokumeiesu.expressllama.core.runtime.InstalledSdEngine
import io.github.tokumeiesu.expressllama.core.runtime.InstalledWhisperEngine
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeStatus
import io.github.tokumeiesu.expressllama.core.runtime.RuntimeTelemetry
import io.github.tokumeiesu.expressllama.core.runtime.SdCompanionInventory
import io.github.tokumeiesu.expressllama.core.runtime.SdModelBundle
import io.github.tokumeiesu.expressllama.ui.i18n.LocalStrings
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import io.github.tokumeiesu.expressllama.core.runtime.ServerProps
import io.github.tokumeiesu.expressllama.core.runtime.ServerState
import io.github.tokumeiesu.expressllama.data.AppSettings
import io.github.tokumeiesu.expressllama.data.SystemMetrics
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import io.github.tokumeiesu.expressllama.ui.PendingFileAttachment
import io.github.tokumeiesu.expressllama.ui.UiChatMessage
import io.github.tokumeiesu.expressllama.ui.components.MarkdownText
import io.github.tokumeiesu.expressllama.ui.formatBytes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableIntStateOf
import java.io.File
import java.text.NumberFormat
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatTokenCount(n: Int): String = NumberFormat.getNumberInstance(Locale.US).format(n)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    models: List<ModelAsset>,
    activeModelId: String?,
    settings: AppSettings,
    serverState: ServerState,
    serverProps: ServerProps?,
    activeReasoningEffort: String?,
    telemetry: RuntimeTelemetry,
    liveTokensPerSecond: Double?,
    lastServerLogLine: String,
    systemMetrics: SystemMetrics,
    engineModeLabel: String = "",
    backendDetail: String = "",
    generatingConversationIds: Set<String>,
    activeConversationId: String?,
    engineCapabilities: EngineCapabilities,
    messages: List<UiChatMessage>,
    expandedReasoningIds: Set<String>,
    collapsedReasoningIds: Set<String>,
    usedContextTokens: Int,
    effectiveContextLimit: Int,
    isCompacting: Boolean,
    planSteps: List<AgentPlanStep>,
    skills: List<AgentSkill>,
    linuxStatus: LinuxRuntimeStatus,
    sdEngine: InstalledSdEngine?,
    whisperEngine: InstalledWhisperEngine?,
    isRecordingWhisper: Boolean,
    isTranscribingWhisper: Boolean,
    voiceStatusText: String?,
    diffusionCapabilities: DiffusionCapabilities,
    sdModels: List<SdModelBundle>,
    sdCompanionInventory: SdCompanionInventory = SdCompanionInventory(),
    selectedSdModelPath: String?,
    pendingApproval: AgentPendingApproval?,
    pendingQuestion: AgentUserQuestion?,
    agentSwapBanner: String?,
    pendingAttachment: String?,
    pendingFileAttachments: List<PendingFileAttachment>,
    showMenuButton: Boolean,
    onOpenSidebar: () -> Unit,
    viewModel: MainViewModel,
    onNavigateExplore: () -> Unit,
    onNavigateExploreDiffusion: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    var questionText by remember { mutableStateOf("") }
    var showModelPicker by remember { mutableStateOf(false) }
    var showSdModelPicker by remember { mutableStateOf(false) }
    var editingSdModel by remember { mutableStateOf<SdModelBundle?>(null) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showErrorSheet by remember { mutableStateOf(false) }
    var showEffortMenu by remember { mutableStateOf(false) }
    var showProjectMenu by remember { mutableStateOf(false) }
    var showNewProjectDialog by remember { mutableStateOf(false) }
    var newProjectName by remember { mutableStateOf("") }
    var showPermissionMenu by remember { mutableStateOf(false) }
    val projectDirPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.addProjectDirFromTreeUri(uri)
    }
    var showContextSheet by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var showMonitorSheet by remember { mutableStateOf(false) }
    var actionTargetMsg by remember { mutableStateOf<UiChatMessage?>(null) }
    var selectingTextMsg by remember { mutableStateOf<UiChatMessage?>(null) }
    var editingMsg by remember { mutableStateOf<UiChatMessage?>(null) }
    var editDraft by remember { mutableStateOf("") }
    var editingModelOptions by remember { mutableStateOf<ModelAsset?>(null) }
    var isListeningVoice by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val strings = LocalStrings.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val speechRecognizer = remember(ctx) {
        if (SpeechRecognizer.isRecognitionAvailable(ctx)) {
            runCatching { SpeechRecognizer.createSpeechRecognizer(ctx) }.getOrNull()
        } else null
    }
    val voiceIntentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        isListeningVoice = false
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) input = if (input.isBlank()) spoken else "$input $spoken"
        }
    }
    fun startVoiceRecognition() {
        val sr = speechRecognizer
        if (sr == null) {
            runCatching {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.forLanguageTag(strings.languageCode).toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PROMPT, strings["chat.voice_start"])
                }
                voiceIntentLauncher.launch(intent)
            }.onFailure { viewModel.notify(strings["chat.voice_unavailable"]) }
            return
        }
        val baseInput = input
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { isListeningVoice = true }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                isListeningVoice = false
                if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                    runCatching { sr.cancel() }
                }
            }
            override fun onResults(results: Bundle?) {
                isListeningVoice = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (spoken.isNotBlank()) input = if (baseInput.isBlank()) spoken else "$baseInput $spoken"
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (partial.isNotBlank()) input = if (baseInput.isBlank()) partial else "$baseInput $partial"
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        runCatching {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            sr.startListening(intent)
        }.onFailure {
            isListeningVoice = false
            viewModel.notify(strings["chat.voice_failed"])
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (whisperEngine != null) {
                viewModel.toggleWhisperVoiceInput { spoken ->
                    input = if (input.isBlank()) spoken else "$input $spoken"
                }
            } else {
                startVoiceRecognition()
            }
        } else {
            viewModel.notify(strings["chat.voice_perm"])
        }
    }
    DisposableEffect(speechRecognizer) {
        onDispose { runCatching { speechRecognizer?.destroy() } }
    }
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    val activeModel = models.firstOrNull { it.id == activeModelId }
    val isGenerating = (activeConversationId != null && activeConversationId in generatingConversationIds) ||
        messages.any { it.isStreaming }
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val scope = rememberCoroutineScope()

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.attachImage(uri)
    }
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.attachDocument(uri)
    }
    val skillPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importSkillFile(uri)
    }

    // Sticky-bottom auto-follow: users can freely scroll up/down during streaming;
    // auto-follow pauses immediately when dragged away and resumes only when scrolled back to bottom.
    val isPinnedToBottom by remember {
        androidx.compose.runtime.derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
            last.index >= info.totalItemsCount - 1 &&
                last.offset + last.size <= info.viewportEndOffset + 120
        }
    }
    LaunchedEffect(
        messages.size,
        messages.lastOrNull()?.text?.length,
        messages.lastOrNull()?.reasoning?.length,
        imeBottomPx > 0,
    ) {
        if (messages.isNotEmpty() && isPinnedToBottom && !listState.isScrollInProgress) {
            listState.scrollToItem(messages.lastIndex, scrollOffset = Int.MAX_VALUE)
        }
    }

    val enabledToolCount = remember(settings.disabledToolIds, settings.webSearchEnabled, settings.agentPermissionMode) {
        AgentToolRegistry.enabledTools(
            disabledIds = settings.disabledToolIds,
            webEnabled = settings.webSearchEnabled,
            permissionMode = settings.agentPermissionMode,
        ).size
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Minimal top bar: menu button (when sidebar closed) + live accelerator/speed pill.
        // Model selector lives inside the composer pill; New Chat lives in the sidebar (no duplicate).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showMenuButton) {
                FilledIconButton(
                    onClick = onOpenSidebar,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Icon(Icons.Rounded.Menu, contentDescription = strings["nav.open_sidebar"])
                }
            }
            when (serverState) {
                is ServerState.Running -> {
                    Surface(
                        onClick = { showModelPicker = true },
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.Bolt, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(
                                text = serverState.config.badgeLabel,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val shownTps = liveTokensPerSecond ?: telemetry.tokensPerSecond
                            shownTps?.let { tps ->
                                val accept = if (liveTokensPerSecond == null) telemetry.draftAcceptancePercent?.let { " · ${it.toInt()}%" }.orEmpty() else ""
                                Text(
                                    text = "${"%.1f".format(tps)} tok/s$accept",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                        }
                    }
                }
                else -> Spacer(Modifier.height(4.dp))
            }
            Spacer(Modifier.weight(1f))
            // Live GPU / CPU / RAM compact pill (tappable for detailed resource monitor sheet).
            Surface(
                onClick = { showMonitorSheet = true },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                val cpuText = systemMetrics.cpuPercent?.let { "CPU $it%" }
                val gpuText = when {
                    systemMetrics.gpuPercent != null && systemMetrics.gpuSource == "gpu-clk" -> "GPU ${systemMetrics.gpuPercent}%(clk)"
                    systemMetrics.gpuPercent != null -> "GPU ${systemMetrics.gpuPercent}%"
                    systemMetrics.gpuClockMhz != null -> "GPU ${systemMetrics.gpuClockMhz}MHz"
                    else -> null
                }
                val ramText = if (systemMetrics.ramTotalBytes > 0L) {
                    "RAM ${"%.1f".format(Locale.US, systemMetrics.ramUsedBytes / (1024.0 * 1024.0 * 1024.0))}G"
                } else null
                val tpsText = if (isGenerating) (liveTokensPerSecond ?: telemetry.tokensPerSecond)?.let { "${"%.1f".format(Locale.US, it)} tok/s" } else null
                val summary = listOfNotNull(tpsText, cpuText, gpuText, ramText).joinToString(" · ").ifBlank { strings["chat.monitor_btn"] }
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Rounded.Memory, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (planSteps.isNotEmpty()) {
                val doneCount = planSteps.count { it.status == PlanStepStatus.DONE }
                AssistChip(
                    onClick = { showToolsSheet = true },
                    leadingIcon = { Icon(Icons.Rounded.CheckCircle, null, Modifier.size(15.dp)) },
                    label = { Text(strings.format("chat.plan_pill", doneCount, planSteps.size)) },
                )
            }
        }

        // RAM swap banner during diffusion.cpp image generation.
        AnimatedVisibility(visible = agentSwapBanner != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LoadingIndicator(modifier = Modifier.size(22.dp))
                    Text(
                        text = agentSwapBanner.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }
        }

        // Loading / Error banners.
        when (serverState) {
            is ServerState.Starting -> {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        LoadingIndicator(modifier = Modifier.size(26.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.format("chat.loading_model", serverState.badgeLabel),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                text = serverState.reason,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            is ServerState.Failed -> {
                Surface(
                    onClick = { showErrorSheet = true },
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = serverState.message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        serverState.conciseError?.takeIf { it.isNotBlank() }?.let { errLine ->
                            Text(
                                text = errLine,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.88f),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = strings["chat.tap_for_logs"],
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            else -> Unit
        }

        // Chat transcript or empty welcome screen.
        if (messages.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 28.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(30.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = if (models.isEmpty()) strings["chat.empty_start"] else strings["chat.empty_ask"],
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    if (models.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = strings.format("chat.empty_desc", engineCapabilities.displaySummary()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(18.dp))
                        Surface(
                            onClick = onNavigateExplore,
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.primary,
                        ) {
                            Text(
                                text = strings["chat.browse_models"],
                                color = MaterialTheme.colorScheme.onPrimary,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(messages, key = { it.id }) { msg ->
                    val expanded = when {
                        msg.id in expandedReasoningIds -> true
                        msg.id in collapsedReasoningIds -> false
                        msg.isThinkingInProgress -> true
                        else -> false
                    }
                    ChatBubble(
                        msg = msg,
                        reasoningExpanded = expanded,
                        lastServerLogLine = lastServerLogLine,
                        liveTokensPerSecond = if (msg.isStreaming) liveTokensPerSecond else null,
                        menuExpanded = actionTargetMsg?.id == msg.id,
                        onDismissMenu = { actionTargetMsg = null },
                        onCopy = {
                            clipboard.setText(AnnotatedString(msg.text))
                            viewModel.notify(strings["common.copied"])
                            actionTargetMsg = null
                        },
                        onSelectText = {
                            selectingTextMsg = msg
                            actionTargetMsg = null
                        },
                        onEdit = {
                            editDraft = msg.text
                            editingMsg = msg
                            actionTargetMsg = null
                        },
                        onRerun = {
                            viewModel.rerunMessage(msg.id)
                            actionTargetMsg = null
                        },
                        onToggleReasoning = { viewModel.toggleReasoning(msg.id, expanded) },
                        onLongPress = { actionTargetMsg = msg },
                    )
                }
            }
        }

        // Inline approval request card when permission mode requires user confirmation.
        AnimatedVisibility(visible = pendingApproval != null) {
            val req = pendingApproval ?: return@AnimatedVisibility
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings.format("chat.approval_title", req.displayName), style = MaterialTheme.typography.titleSmall)
                    Text(
                        req.argumentsPreview,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.denyPendingTool() }, modifier = Modifier.weight(1f)) { Text(strings["chat.deny"]) }
                        Button(onClick = { viewModel.approvePendingTool() }, modifier = Modifier.weight(1f)) { Text(strings["chat.approve_run"]) }
                    }
                }
            }
        }

        // Inline ask_user interactive card.
        AnimatedVisibility(visible = pendingQuestion != null) {
            val q = pendingQuestion ?: return@AnimatedVisibility
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(q.question, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    if (q.options.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            q.options.forEach { opt ->
                                Button(onClick = { viewModel.answerPendingQuestion(opt) }) { Text(opt) }
                            }
                        }
                    }
                    if (q.allowFreeText) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = questionText,
                                onValueChange = { questionText = it },
                                placeholder = { Text(strings["chat.ask_placeholder"]) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Button(onClick = {
                                if (questionText.isNotBlank()) {
                                    viewModel.answerPendingQuestion(questionText.trim())
                                    questionText = ""
                                }
                            }) { Text(strings["common.send"]) }
                        }
                    }
                }
            }
        }

        // Live whisper.cpp voice status pill (recording / transcribing / first-run model fetch).
        AnimatedVisibility(visible = !voiceStatusText.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isRecordingWhisper) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isTranscribingWhisper || !isRecordingWhisper) {
                        LoadingIndicator(modifier = Modifier.size(16.dp))
                    } else {
                        Icon(Icons.Rounded.Mic, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onErrorContainer)
                    }
                    Text(
                        text = voiceStatusText.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isRecordingWhisper) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Attachment preview chips.
        AnimatedVisibility(visible = pendingAttachment != null || pendingFileAttachments.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (pendingAttachment != null) {
                    AssistChip(
                        onClick = { viewModel.clearAttachment() },
                        label = { Text(strings["chat.attaching_image"]) },
                        leadingIcon = { Icon(Icons.Rounded.Image, null, Modifier.size(16.dp)) },
                        trailingIcon = { Icon(Icons.Rounded.Close, null, Modifier.size(16.dp)) },
                    )
                }
                pendingFileAttachments.forEach { file ->
                    AssistChip(
                        onClick = { viewModel.removeFileAttachment(file.id) },
                        label = { Text("${file.fileName} (${formatBytes(file.sizeBytes)})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Rounded.Description, null, Modifier.size(16.dp)) },
                        trailingIcon = { Icon(Icons.Rounded.Close, null, Modifier.size(16.dp)) },
                    )
                }
            }
        }

        // Redesigned floating composer matching screenshot layout:
        // [+] [● Model ⌄] [💡 effort ⌄] [◎ used / limit · %] [🌐] [🔌 ツール N] [🛡 権限モード]  [↑]
        val effortLevels = serverProps?.selectableEffortLevels.orEmpty().ifEmpty { listOf("off", "low", "high", "xhigh") }
        val currentEffortLabel = activeReasoningEffort?.takeIf { it.isNotBlank() } ?: "auto"
        val ctxRatio = ContextManager.usageRatio(usedContextTokens, effectiveContextLimit).coerceIn(0f, 1f)
        val dotColor = when (serverState) {
            is ServerState.Running -> Color(0xFF22C55E) // Bright green dot when model is loaded
            is ServerState.Starting -> MaterialTheme.colorScheme.tertiary
            is ServerState.Failed -> MaterialTheme.colorScheme.error
            ServerState.Stopped -> MaterialTheme.colorScheme.outline
        }

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            tonalElevation = 1.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Column(modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)) {
                // Project folder picker pill matching reference layout ([📁 ExpressLlama ⌄]).
                val currentProjPath = settings.activeProjectDir
                val currentProjLabel = currentProjPath?.let { File(it).name.ifBlank { it } } ?: strings["chat.project_none"]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        Surface(
                            onClick = { showProjectMenu = true },
                            shape = RoundedCornerShape(10.dp),
                            color = Color.Transparent,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = if (currentProjPath != null) Icons.Rounded.Folder else Icons.Rounded.FolderOff,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = currentProjLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Icon(
                                    Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = showProjectMenu,
                            onDismissRequest = { showProjectMenu = false },
                        ) {
                            settings.recentProjectDirs.forEach { projPath ->
                                val selected = currentProjPath == projPath
                                val name = File(projPath).name.ifBlank { projPath }
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Rounded.Folder, null, Modifier.size(18.dp)) },
                                    text = {
                                        Text(
                                            text = name,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    trailingIcon = if (selected) {
                                        { Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                                    } else null,
                                    onClick = {
                                        viewModel.selectProjectDir(projPath)
                                        showProjectMenu = false
                                    },
                                )
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null, Modifier.size(18.dp)) },
                                text = { Text(strings["chat.project_new"]) },
                                onClick = {
                                    showProjectMenu = false
                                    newProjectName = ""
                                    showNewProjectDialog = true
                                },
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Rounded.FolderOff, null, Modifier.size(18.dp)) },
                                text = { Text(strings["chat.project_none"]) },
                                trailingIcon = if (currentProjPath == null) {
                                    { Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                                } else null,
                                onClick = {
                                    viewModel.selectProjectDir(null)
                                    showProjectMenu = false
                                },
                            )
                        }
                    }
                }

                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = {
                        Text(
                            if (serverState is ServerState.Running) strings["chat.placeholder_ready"] else strings["chat.placeholder_idle"],
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        )
                    },
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // 1. [+] Attach circle button
                        Surface(
                            onClick = { showAttachSheet = true },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                            modifier = Modifier.size(34.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Add, contentDescription = strings["chat.attach"], modifier = Modifier.size(18.dp))
                            }
                        }

                        // 2. [● Model ⌄] selector pill (moved from top bar)
                        ComposerPill(onClick = { showModelPicker = true }) {
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                            Text(
                                text = (activeModel?.displayName ?: strings["chat.model_select"]).take(16).let {
                                    if ((activeModel?.displayName?.length ?: 0) > 16) "$it…" else it
                                },
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(15.dp))
                        }

                        // 2b. [🎨 Diffusion ⌄] selector pill (same UX as LLM model selector)
                        val activeSd = sdModels.firstOrNull { it.primaryPath == selectedSdModelPath } ?: sdModels.firstOrNull()
                        ComposerPill(onClick = { showSdModelPicker = true }) {
                            Icon(
                                Icons.Rounded.Palette,
                                null,
                                Modifier.size(14.dp),
                                tint = if (sdEngine != null && activeSd != null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = (activeSd?.name ?: strings["chat.sd_label"]).take(14).let {
                                    if ((activeSd?.name?.length ?: 0) > 14) "$it…" else it
                                },
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(15.dp))
                        }

                        // 3. [💡 xhigh ⌄] reasoning effort dropdown pill
                        Box {
                            ComposerPill(onClick = { showEffortMenu = true }) {
                                Icon(Icons.Rounded.Lightbulb, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(currentEffortLabel, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(15.dp))
                            }
                            DropdownMenu(
                                expanded = showEffortMenu,
                                onDismissRequest = { showEffortMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("auto") },
                                    trailingIcon = if (activeReasoningEffort == null) {
                                        { Icon(Icons.Rounded.Check, null, Modifier.size(16.dp)) }
                                    } else null,
                                    onClick = {
                                        activeModel?.let { viewModel.setModelReasoningEffort(it.id, null) }
                                        showEffortMenu = false
                                    },
                                )
                                effortLevels.forEach { level ->
                                    val selected = activeReasoningEffort == level
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                level,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            )
                                        },
                                        trailingIcon = if (selected) {
                                            { Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                                        } else null,
                                        onClick = {
                                            activeModel?.let { viewModel.setModelReasoningEffort(it.id, level) }
                                            showEffortMenu = false
                                        },
                                    )
                                }
                            }
                        }

                        // 4. [◎ used / limit · %] context window & auto-expand/compact pill
                        ComposerPill(onClick = { showContextSheet = true }) {
                            val ringColor = if (ctxRatio >= 0.85f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            val trackColor = MaterialTheme.colorScheme.outlineVariant
                            Canvas(modifier = Modifier.size(13.dp)) {
                                drawArc(trackColor, 0f, 360f, false, style = Stroke(2.dp.toPx()))
                                drawArc(ringColor, -90f, 360f * ctxRatio, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                            }
                            Text(
                                text = "${formatTokenCount(usedContextTokens)} / ${formatTokenCount(effectiveContextLimit)} · ${"%.1f".format(ctxRatio * 100f)} %",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (ctxRatio >= 0.90f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }

                        // 5. [🌐] Web access toggle button (filled when active like screenshot)
                        Surface(
                            onClick = { viewModel.toggleWebSearch() },
                            shape = CircleShape,
                            color = if (settings.webSearchEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, if (settings.webSearchEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                            modifier = Modifier.size(34.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.TravelExplore,
                                    contentDescription = strings["chat.web_toggle"],
                                    modifier = Modifier.size(17.dp),
                                    tint = if (settings.webSearchEnabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        // 6. [🔌 ツール N] Tools & Skills pill
                        ComposerPill(onClick = { showToolsSheet = true }) {
                            Icon(Icons.Rounded.Extension, null, Modifier.size(14.dp))
                            Text(strings.format("chat.tools_pill", enabledToolCount), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }

                        // 7. [🛡 コンピューター全体・自動] Permission mode pill
                        Box {
                            ComposerPill(onClick = { showPermissionMenu = true }) {
                                Icon(Icons.Rounded.Security, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(strings["enum.perm_short.${settings.agentPermissionMode.id}"], style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                            DropdownMenu(
                                expanded = showPermissionMenu,
                                onDismissRequest = { showPermissionMenu = false },
                            ) {
                                AgentPermissionMode.entries.forEach { mode ->
                                    val selected = settings.agentPermissionMode == mode
                                    DropdownMenuItem(
                                        text = { Text(strings["enum.perm.${mode.id}"], fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
                                        trailingIcon = if (selected) {
                                            { Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                                        } else null,
                                        onClick = {
                                            viewModel.setAgentPermissionMode(mode)
                                            showPermissionMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 7b. Voice input microphone button (prefers embedded offline whisper.cpp)
                    val voiceActive = isRecordingWhisper || isListeningVoice
                    Surface(
                        onClick = {
                            if (whisperEngine != null) {
                                val hasMic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED
                                if (hasMic) {
                                    viewModel.toggleWhisperVoiceInput { spoken ->
                                        input = if (input.isBlank()) spoken else "$input $spoken"
                                    }
                                } else {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            } else if (isListeningVoice) {
                                runCatching { speechRecognizer?.stopListening() }
                                isListeningVoice = false
                            } else {
                                val hasMic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED
                                if (hasMic) startVoiceRecognition()
                                else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        shape = CircleShape,
                        color = if (voiceActive) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (voiceActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                        modifier = Modifier.size(34.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isTranscribingWhisper) {
                                LoadingIndicator(modifier = Modifier.size(16.dp))
                            } else {
                                Icon(
                                    imageVector = if (voiceActive) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                    contentDescription = if (voiceActive) strings["chat.voice_stop"] else strings["chat.voice_start"],
                                    modifier = Modifier.size(18.dp),
                                    tint = if (voiceActive) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // 8. [↑] / [■] Send / Stop circular button pinned on right
                    FilledIconButton(
                        onClick = {
                            if (isGenerating) {
                                viewModel.stopGeneration()
                            } else {
                                keyboardController?.hide()
                                focusManager.clearFocus()
                                val text = input
                                input = ""
                                viewModel.sendMessage(text)
                                scope.launch {
                                    if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
                                }
                            }
                        },
                        shape = if (isGenerating) RoundedCornerShape(12.dp) else CircleShape,
                        modifier = Modifier.size(36.dp),
                    ) {
                        AnimatedContent(targetState = isGenerating, label = "sendStop") { generating ->
                            Icon(
                                imageVector = if (generating) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                                contentDescription = if (generating) strings["common.stop"] else strings["common.send"],
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showContextSheet) {
        ContextControlSheet(
            usedTokens = usedContextTokens,
            currentLimit = effectiveContextLimit,
            modelMaxContext = activeModel?.maxContextLength ?: 0,
            maxOutputTokens = viewModel.currentMaxOutputTokens(),
            contextSettings = settings.contextSettings,
            isCompacting = isCompacting,
            onSelectContextSize = { viewModel.setContextSize(it) },
            onChangeMaxOutputTokens = { viewModel.setMaxOutputTokens(it) },
            onToggleAutoExpand = { viewModel.setAutoExpandContext(it) },
            onToggleAutoCompact = { viewModel.setAutoCompactContext(it) },
            onCompactNow = { viewModel.compactConversationNow() },
            onDismiss = { showContextSheet = false },
        )
    }

    if (showToolsSheet) {
        ToolsAndSkillsSheet(
            disabledToolIds = settings.disabledToolIds,
            smartToolSelection = settings.smartToolSelection,
            skills = skills,
            onToggleSmartToolSelection = { viewModel.toggleSmartToolSelection(it) },
            onToggleTool = { id, on -> viewModel.toggleToolEnabled(id, on) },
            onToggleSkill = { name, on -> viewModel.toggleSkillEnabled(name, on) },
            onSaveSkill = { name, desc, body -> viewModel.saveCustomSkill(name, desc, body) },
            onDeleteSkill = { name -> viewModel.deleteCustomSkill(name) },
            onImportSkillFile = { skillPicker.launch(arrayOf("text/*", "application/octet-stream")) },
            onDismiss = { showToolsSheet = false },
        )
    }

    if (showMonitorSheet) {
        SystemMonitorSheet(
            metrics = systemMetrics,
            telemetry = telemetry,
            liveTokensPerSecond = liveTokensPerSecond,
            activeModelLazyBytes = activeModel?.lazyDiskBytes ?: 0L,
            engineModeLabel = engineModeLabel,
            backendDetail = backendDetail,
            onDismiss = { showMonitorSheet = false },
        )
    }

    editingSdModel?.let { targetSd ->
        DiffusionModelOptionsSheet(
            model = targetSd,
            companionInventory = sdCompanionInventory,
            initial = settings.sdModelOverrides[targetSd.primaryPath]
                ?: io.github.tokumeiesu.expressllama.core.runtime.SdModelOverrides(),
            onSave = { ov -> viewModel.saveSdModelOverrides(targetSd.primaryPath, ov) },
            onDismiss = { editingSdModel = null },
        )
    }

    if (showSdModelPicker) {
        LaunchedEffect(Unit) {
            viewModel.refreshSdModels()
        }
        ModalBottomSheet(
            onDismissRequest = { showSdModelPicker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 28.dp),
            ) {
                Text(strings["chat.sd_select"], style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                if (sdModels.isEmpty()) {
                    Text(
                        strings.format("chat.sd_none", StoragePaths.DEFAULT_SD_MODELS_DIR),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            showSdModelPicker = false
                            onNavigateExploreDiffusion()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(strings["chat.sd_explore"])
                    }
                } else {
                    val backendBadge = if (sdEngine != null) diffusionCapabilities.displaySummary() else strings["chat.sd_preparing"]
                    sdModels.forEach { m ->
                        val selected = m.primaryPath == selectedSdModelPath
                        ElevatedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp)
                                .clickable {
                                    viewModel.selectSdModel(m.primaryPath)
                                    viewModel.notify(m.name)
                                    showSdModelPicker = false
                                },
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Rounded.Palette,
                                    null,
                                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(m.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        buildString {
                                            append(formatBytes(m.sizeBytes))
                                            append(if (m.isStandaloneDiffusion) " · Standalone" else " · Checkpoint")
                                            append(" · $backendBadge")
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                                if (selected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                                IconButton(onClick = { editingSdModel = m }) {
                                    Icon(Icons.Rounded.Tune, contentDescription = strings["common.settings"], tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectingTextMsg?.let { target ->
        AlertDialog(
            onDismissRequest = { selectingTextMsg = null },
            title = { Text(strings["chat.select_text_title"]) },
            text = {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        Text(target.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(target.text))
                    viewModel.notify(strings["common.copied"])
                    selectingTextMsg = null
                }) { Text(strings["chat.copy_all"]) }
            },
            dismissButton = {
                TextButton(onClick = { selectingTextMsg = null }) { Text(strings["common.close"]) }
            },
        )
    }

    editingMsg?.let { target ->
        AlertDialog(
            onDismissRequest = { editingMsg = null },
            title = { Text(strings["chat.edit_rerun_title"]) },
            text = {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.editAndResendMessage(target.id, editDraft)
                    editingMsg = null
                }) { Text(strings["chat.menu_rerun"]) }
            },
            dismissButton = {
                TextButton(onClick = { editingMsg = null }) { Text(strings["common.cancel"]) }
            },
        )
    }

    if (showAttachSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(strings["chat.attach_title"], style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth().clickable {
                        showAttachSheet = false
                        imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings["chat.attach_image"], style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (activeModel?.hasMmproj == true) strings["chat.attach_image_ok"]
                                else strings["chat.attach_image_no_mmproj"],
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth().clickable {
                        showAttachSheet = false
                        documentPicker.launch(arrayOf("*/*"))
                    },
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AttachFile, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings["chat.attach_doc"], style = MaterialTheme.typography.titleMedium)
                            Text(
                                strings["chat.attach_doc_desc"],
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth().clickable {
                        showAttachSheet = false
                        skillPicker.launch(arrayOf("text/*", "application/octet-stream"))
                    },
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Extension, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings["chat.attach_skill"], style = MaterialTheme.typography.titleMedium)
                            Text(
                                strings["chat.attach_skill_desc"],
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNewProjectDialog) {
        AlertDialog(
            onDismissRequest = { showNewProjectDialog = false },
            title = { Text(strings["chat.project_dialog_title"]) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newProjectName,
                        onValueChange = { newProjectName = it },
                        label = { Text(strings["chat.project_name_hint"]) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        StoragePaths.DEFAULT_PROJECTS_DIR,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = {
                            showNewProjectDialog = false
                            projectDirPicker.launch(null)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Folder, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings["chat.project_pick_saf"])
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = newProjectName.isNotBlank(),
                    onClick = {
                        viewModel.createAndSelectProjectSubdir(newProjectName)
                        showNewProjectDialog = false
                    },
                ) {
                    Text(strings["chat.project_create"])
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewProjectDialog = false }) {
                    Text(strings["common.cancel"])
                }
            },
        )
    }

    if (showModelPicker) {
        LaunchedEffect(Unit) {
            viewModel.scanModels()
        }
        ModalBottomSheet(
            onDismissRequest = { showModelPicker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 28.dp),
            ) {
                Text(strings["chat.model_select"], style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                if (models.isEmpty()) {
                    Text(
                        strings["chat.model_none"],
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    models.forEach { model ->
                        val preview = viewModel.previewConfigFor(model)
                        val isLoaded = (serverState is ServerState.Running || serverState is ServerState.Starting) &&
                            activeModelId == model.id
                        ElevatedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp)
                                .clickable {
                                    viewModel.loadModel(model)
                                    showModelPicker = false
                                },
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Memory, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(model.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        buildString {
                                            append(formatBytes(model.totalSizeBytes))
                                            if (model.lazyDiskBytes > 0L) append(" (${strings.format("chat.lazy_ufs", formatBytes(model.lazyDiskBytes))})")
                                            if (preview != null) append(" · ${strings.format("chat.auto_prefix", preview.badgeLabel)}")
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                                IconButton(onClick = { editingModelOptions = model }) {
                                    Icon(Icons.Rounded.Tune, contentDescription = strings["chat.model_settings"], tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(
                                    onClick = { viewModel.unloadActiveModel() },
                                    enabled = isLoaded,
                                ) {
                                    Icon(
                                        Icons.Rounded.PowerSettingsNew,
                                        contentDescription = strings["chat.unload"],
                                        tint = if (isLoaded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingModelOptions?.let { model ->
        ModelOptionsSheet(
            model = model,
            existing = settings.modelOverrides[model.id] ?: ModelLaunchOverrides(),
            engineCapabilities = engineCapabilities,
            onSave = { updated ->
                viewModel.saveModelOverride(model.id, updated)
                editingModelOptions = null
                viewModel.notify(strings["common.save"])
            },
            onDismiss = { editingModelOptions = null },
        )
    }

    if (showErrorSheet && serverState is ServerState.Failed) {
        ModalBottomSheet(
            onDismissRequest = { showErrorSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(strings["chat.error_detail_title"], style = MaterialTheme.typography.titleLarge)
                Text("${serverState.message} (${serverState.failureKind.name})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                serverState.conciseError?.takeIf { it.isNotBlank() }?.let { errLine ->
                    Text(errLine, style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(viewModel.buildDiagnosticReport()))
                        viewModel.notify(strings["common.copied"])
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(strings["chat.copy_diagnostics"])
                }
                if (serverState.lastLogs.isNotEmpty()) {
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = serverState.lastLogs.joinToString("\n"),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerPill(
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            content()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatBubble(
    msg: UiChatMessage,
    reasoningExpanded: Boolean,
    lastServerLogLine: String,
    liveTokensPerSecond: Double?,
    menuExpanded: Boolean,
    onDismissMenu: () -> Unit,
    onCopy: () -> Unit,
    onSelectText: () -> Unit,
    onEdit: () -> Unit,
    onRerun: () -> Unit,
    onToggleReasoning: () -> Unit,
    onLongPress: () -> Unit,
) {
    val strings = LocalStrings.current
    val contentColor = if (msg.isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val timestampLabel = remember(msg.createdAtMs, strings.languageCode) {
        runCatching {
            val locale = Locale.forLanguageTag(strings.languageCode)
            SimpleDateFormat("MMM d, H:mm", locale).format(Date(msg.createdAtMs))
        }.getOrDefault("")
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (msg.isUser) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        if (msg.isUser) {
            Box {
                Surface(
                    shape = RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .widthIn(max = 520.dp)
                        .clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                        .combinedClickable(onClick = {}, onLongClick = onLongPress),
                ) {
                    Text(
                        text = msg.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = contentColor,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
                MessageContextMenu(
                    expanded = menuExpanded,
                    isUser = true,
                    timestampLabel = timestampLabel,
                    onDismiss = onDismissMenu,
                    onCopy = onCopy,
                    onSelectText = onSelectText,
                    onEdit = onEdit,
                    onRerun = onRerun,
                )
            }
        } else {
            // Full-width assistant response directly on canvas (matching screenshot 2 ChatGPT style).
            Box(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .combinedClickable(onClick = {}, onLongClick = onLongPress)
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                ) {
                    if (msg.reasoning.isNotBlank() || msg.isThinkingInProgress) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onToggleReasoning)
                                .padding(bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (msg.isThinkingInProgress) {
                                LoadingIndicator(modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            val liveSuffix = if (msg.isThinkingInProgress && liveTokensPerSecond != null) {
                                " · ${"%.1f".format(Locale.US, liveTokensPerSecond)} tok/s"
                            } else ""
                            Text(
                                text = when {
                                    msg.isThinkingInProgress -> strings.format("chat.thinking", liveSuffix)
                                    reasoningExpanded -> strings["chat.thinking_hide"]
                                    else -> strings["chat.thinking_show"]
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Icon(
                                if (reasoningExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                null,
                                Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        AnimatedVisibility(visible = reasoningExpanded && msg.reasoning.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            ) {
                                Text(
                                    text = msg.reasoning,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                    }

                    if (msg.toolCalls.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            msg.toolCalls.forEach { tc -> ToolCallCard(tc) }
                        }
                    }

                    if (!msg.generatedImagePath.isNullOrBlank()) {
                        val bitmap = remember(msg.generatedImagePath) {
                            runCatching {
                                val f = File(msg.generatedImagePath)
                                if (f.isFile) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
                            }.getOrNull()
                        }
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = strings["chat.generated_image"],
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp)
                                    .clip(RoundedCornerShape(14.dp)),
                            )
                        }
                    }

                    if (msg.isStreaming && msg.text.isEmpty() && !msg.isThinkingInProgress && msg.toolCalls.isEmpty()) {
                        var waitSec by remember(msg.id) { mutableIntStateOf(0) }
                        LaunchedEffect(msg.id) {
                            while (true) {
                                delay(1000)
                                waitSec++
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LoadingIndicator(modifier = Modifier.size(22.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = if (waitSec >= 2) strings.format("chat.waiting_response", waitSec) else strings["chat.generating"],
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (waitSec >= 3 && lastServerLogLine.isNotBlank()) {
                                    Text(
                                        text = lastServerLogLine,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    } else if (msg.text.isNotEmpty()) {
                        MarkdownText(markdown = msg.text, textColor = contentColor)
                    }

                    val shownTps = if (msg.isStreaming) liveTokensPerSecond else msg.tokensPerSecond
                    if (shownTps != null) {
                        Spacer(Modifier.height(6.dp))
                        val accept = if (!msg.isStreaming) msg.draftAcceptancePercent?.let { " · ${strings.format("chat.draft_accept", it.toInt())}" }.orEmpty() else ""
                        Text(
                            text = "${"%.1f".format(Locale.US, shownTps)} tok/s$accept",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                MessageContextMenu(
                    expanded = menuExpanded,
                    isUser = false,
                    timestampLabel = timestampLabel,
                    onDismiss = onDismissMenu,
                    onCopy = onCopy,
                    onSelectText = onSelectText,
                    onEdit = onEdit,
                    onRerun = onRerun,
                )
            }
        }
    }
}

@Composable
private fun MessageContextMenu(
    expanded: Boolean,
    isUser: Boolean,
    timestampLabel: String,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onSelectText: () -> Unit,
    onEdit: () -> Unit,
    onRerun: () -> Unit,
) {
    val strings = LocalStrings.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(18.dp),
    ) {
        if (timestampLabel.isNotBlank()) {
            Text(
                text = timestampLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
        }
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)) },
            text = { Text(strings["common.copy"]) },
            onClick = onCopy,
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Rounded.SelectAll, null, Modifier.size(18.dp)) },
            text = { Text(strings["chat.menu_select_text"]) },
            onClick = onSelectText,
        )
        if (isUser) {
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Rounded.Edit, null, Modifier.size(18.dp)) },
                text = { Text(strings["chat.menu_edit"]) },
                onClick = onEdit,
            )
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)) },
                text = { Text(strings["chat.menu_rerun"]) },
                onClick = onRerun,
            )
        }
    }
}

@Composable
private fun ToolCallCard(tc: AgentToolCallRecord) {
    var expanded by remember(tc.id) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (tc.status) {
                    ToolCallStatus.RUNNING, ToolCallStatus.AWAITING_APPROVAL -> LoadingIndicator(Modifier.size(14.dp))
                    ToolCallStatus.DONE -> Icon(Icons.Rounded.CheckCircle, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.secondary)
                    ToolCallStatus.FAILED, ToolCallStatus.DENIED -> Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.error)
                }
                Icon(Icons.Rounded.Build, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    text = tc.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (tc.durationMs > 0L) {
                    Text("${tc.durationMs}ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (expanded) {
                Text(
                    text = tc.argumentsPreview,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                tc.outputPreview?.takeIf { it.isNotBlank() }?.let { out ->
                    Text(
                        text = out,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 14,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
