package io.github.tokumeiesu.expressllama

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuOpen
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import io.github.tokumeiesu.expressllama.core.runtime.InstalledEngine
import io.github.tokumeiesu.expressllama.data.db.ConversationEntity
import io.github.tokumeiesu.expressllama.ui.ExploreMode
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import io.github.tokumeiesu.expressllama.ui.screens.ChatScreen
import io.github.tokumeiesu.expressllama.ui.screens.ExploreScreen
import io.github.tokumeiesu.expressllama.ui.screens.LibraryScreen
import io.github.tokumeiesu.expressllama.ui.screens.LinuxDesktopScreen
import io.github.tokumeiesu.expressllama.ui.screens.SettingsScreen
import io.github.tokumeiesu.expressllama.ui.theme.ExpressLlamaTheme
import io.github.tokumeiesu.expressllama.ui.i18n.LocalStrings
import io.github.tokumeiesu.expressllama.ui.i18n.LocalizedStrings
import io.github.tokumeiesu.expressllama.data.AppThemeMode
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.launch

import androidx.activity.SystemBarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import android.graphics.Color as AndroidColor

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by viewModel.settings.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (settings.themeMode) {
                AppThemeMode.SYSTEM -> systemDark
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }
            val localizedStrings = remember(settings.appLanguage) {
                LocalizedStrings.load(this@MainActivity, settings.appLanguage)
            }
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                )
                onDispose {}
            }
            CompositionLocalProvider(LocalStrings provides localizedStrings) {
                ExpressLlamaTheme(
                    darkTheme = darkTheme,
                    dynamicColor = settings.dynamicColor,
                    colorTheme = settings.colorTheme,
                ) {
                    ExpressLlamaRoot(viewModel)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onActivityResumed()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            viewModel.onWindowFocusGained()
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            viewModel.unloadActiveModel(silent = true)
        }
        super.onDestroy()
    }
}

@Composable
private fun ExpressLlamaRoot(viewModel: MainViewModel) {
    val settings by viewModel.settings.collectAsState()
    val hardware by viewModel.hardware.collectAsState()
    val engines by viewModel.installedEngines.collectAsState()
    val capabilities by viewModel.engineCapabilities.collectAsState()
    val activeFeatures by viewModel.activeFeatures.collectAsState()
    val models by viewModel.models.collectAsState()
    val conversations by viewModel.conversations.collectAsState()
    val activeConversationId by viewModel.activeConversationId.collectAsState()
    val serverState by viewModel.serverState.collectAsState()
    val serverProps by viewModel.serverProps.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val liveTokensPerSecond by viewModel.liveTokensPerSecond.collectAsState()
    val lastServerLogLine by viewModel.lastServerLogLine.collectAsState()
    val systemMetrics by viewModel.systemMetrics.collectAsState()
    val generatingConversationIds by viewModel.generatingConversationIds.collectAsState()
    val messages by viewModel.messages.collectAsState()
    val expandedReasoningIds by viewModel.expandedReasoningIds.collectAsState()
    val collapsedReasoningIds by viewModel.collapsedReasoningIds.collectAsState()
    val usedContextTokens by viewModel.usedContextTokens.collectAsState()
    val effectiveContextLimit by viewModel.effectiveContextLimit.collectAsState()
    val isCompacting by viewModel.isCompacting.collectAsState()
    val planSteps by viewModel.currentPlan.collectAsState()
    val skills by viewModel.skills.collectAsState()
    val linuxStatus by viewModel.linuxStatus.collectAsState()
    val linuxInstallProgress by viewModel.linuxInstallProgress.collectAsState()
    val sdEngine by viewModel.sdEngine.collectAsState()
    val whisperEngine by viewModel.whisperEngine.collectAsState()
    val whisperModels by viewModel.whisperModels.collectAsState()
    val mobiInferInfo by viewModel.mobiInferInfo.collectAsState()
    val activeEngineModeLabel by viewModel.activeEngineModeLabel.collectAsState()
    val activeBackendDetail by viewModel.activeBackendDetail.collectAsState()
    val isRecordingVoice by viewModel.isRecordingVoice.collectAsState()
    val isTranscribingVoice by viewModel.isTranscribingVoice.collectAsState()
    val voiceStatusText by viewModel.voiceStatusText.collectAsState()
    val diffusionCapabilities by viewModel.diffusionCapabilities.collectAsState()
    val sdModels by viewModel.sdModels.collectAsState()
    val sdCompanionInventory by viewModel.sdCompanionInventory.collectAsState()
    val selectedSdModelPath by viewModel.selectedSdModelPath.collectAsState()
    val exploreMode by viewModel.exploreMode.collectAsState()
    val pendingApproval by viewModel.pendingApproval.collectAsState()
    val pendingQuestion by viewModel.pendingQuestion.collectAsState()
    val agentSwapBanner by viewModel.agentSwapBanner.collectAsState()
    val pendingAttachment by viewModel.pendingAttachmentDataUrl.collectAsState()
    val pendingFileAttachments by viewModel.pendingFileAttachments.collectAsState()
    val downloads by viewModel.downloads.collectAsState()
    val updates by viewModel.availableUpdates.collectAsState()
    val updateProgress by viewModel.updateProgress.collectAsState()
    val permissionUpdate by viewModel.pendingPermissionUpdate.collectAsState()
    val hfQuery by viewModel.hfQuery.collectAsState()
    val hfAuthorQuery by viewModel.hfAuthorQuery.collectAsState()
    val hfSortOption by viewModel.hfSortOption.collectAsState()
    val selectedFeatureFilterId by viewModel.selectedFeatureFilterId.collectAsState()
    val hfResults by viewModel.hfResults.collectAsState()
    val isSearchingHf by viewModel.isSearchingHf.collectAsState()
    val exploreSheet by viewModel.exploreSheet.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()

    val strings = LocalStrings.current
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableIntStateOf(0) }
    var tabletSidebarOpen by remember { mutableStateOf(false) }
    val hostView = LocalView.current

    LaunchedEffect(statusMessage) {
        statusMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.dismissStatusMessage()
        }
    }

    DisposableEffect(hostView) {
        onDispose {
            val activity = hostView.context as? ComponentActivity ?: return@onDispose
            WindowCompat.getInsetsController(activity.window, hostView)
                .show(WindowInsetsCompat.Type.systemBars())
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        val isWideScreen = maxWidth >= 720.dp
        val linuxFullscreen = selectedTab == 3 &&
            (if (isWideScreen) !tabletSidebarOpen else drawerState.isClosed)

        LaunchedEffect(linuxFullscreen, hostView) {
            val activity = hostView.context as? ComponentActivity ?: return@LaunchedEffect
            val controller = WindowCompat.getInsetsController(activity.window, hostView)
            if (linuxFullscreen) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }

        val openOrToggleSidebar: () -> Unit = {
            if (isWideScreen) {
                tabletSidebarOpen = !tabletSidebarOpen
            } else {
                scope.launch {
                    if (drawerState.isClosed) drawerState.open() else drawerState.close()
                }
            }
        }

        val closeSidebarIfOverlay: () -> Unit = {
            if (!isWideScreen) {
                scope.launch { drawerState.close() }
            }
        }

        val sidebarContent: @Composable (onCollapse: () -> Unit) -> Unit = { onCollapse ->
            ExpressLlamaSidebarContent(
                selectedTab = selectedTab,
                linuxEnabled = settings.linuxEnabled,
                conversations = conversations,
                activeConversationId = activeConversationId,
                generatingConversationIds = generatingConversationIds,
                hardware = hardware,
                installedEngines = engines,
                onCollapse = onCollapse,
                onNewChat = {
                    viewModel.newChat()
                    selectedTab = 0
                    closeSidebarIfOverlay()
                },
                onSelectTab = { tab ->
                    selectedTab = tab
                    closeSidebarIfOverlay()
                },
                onToggleLinux = { enabled ->
                    viewModel.setLinuxEnabled(enabled)
                },
                onSelectConversation = { convId ->
                    viewModel.selectConversation(convId)
                    selectedTab = 0
                    closeSidebarIfOverlay()
                },
                onDeleteConversation = { viewModel.deleteConversation(it) },
            )
        }

        val mainArea: @Composable (showMenuButton: Boolean) -> Unit = { showMenuButton ->
            Scaffold(
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
                    )
                },
                // Top + horizontal bars only; Linux fullscreen mode suppresses all inset padding when sidebar is closed.
                contentWindowInsets = if (selectedTab == 3) WindowInsets(0)
                else WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .then(
                            if (selectedTab == 3) Modifier
                            else Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
                        ),
                ) {
                    // Chat (0), Explore (1), and Linux fullscreen (3) have no duplicate top header bar.
                    if (selectedTab != 0 && selectedTab != 1 && selectedTab != 3) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (showMenuButton) {
                                FilledIconButton(
                                    onClick = openOrToggleSidebar,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                    ),
                                ) {
                                    Icon(Icons.Rounded.Menu, contentDescription = strings["nav.open_sidebar"])
                                }
                            }
                            Text(
                                text = when (selectedTab) {
                                    3 -> strings["linux.title"]
                                    else -> strings["settings.title"]
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    // In-app update notification banner (app APK & llama.cpp engine plugin APK).
                    AnimatedVisibility(visible = updates.isNotEmpty()) {
                        val first = updates.firstOrNull() ?: return@AnimatedVisibility
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
                                    Text(
                                        strings.format("update.available", first.label, first.versionName),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = { viewModel.dismissUpdateBanner() }) {
                                        Text(strings["update.later"])
                                    }
                                    Button(onClick = { viewModel.startUpdate(first) }) {
                                        Text(strings["update.now"])
                                    }
                                }
                                updateProgress?.let { p ->
                                    Spacer(Modifier.size(6.dp))
                                    LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (selectedTab) {
                            0 -> ChatScreen(
                                models = models,
                                activeModelId = settings.activeModelId,
                                settings = settings,
                                serverState = serverState,
                                serverProps = serverProps,
                                activeReasoningEffort = settings.activeModelId?.let { settings.modelOverrides[it]?.reasoningEffort },
                                telemetry = telemetry,
                                liveTokensPerSecond = liveTokensPerSecond,
                                lastServerLogLine = lastServerLogLine,
                                systemMetrics = systemMetrics,
                                engineModeLabel = activeEngineModeLabel,
                                backendDetail = activeBackendDetail,
                                generatingConversationIds = generatingConversationIds,
                                activeConversationId = activeConversationId,
                                engineCapabilities = capabilities,
                                messages = messages,
                                expandedReasoningIds = expandedReasoningIds,
                                collapsedReasoningIds = collapsedReasoningIds,
                                usedContextTokens = usedContextTokens,
                                effectiveContextLimit = effectiveContextLimit,
                                isCompacting = isCompacting,
                                planSteps = planSteps,
                                skills = skills,
                                linuxStatus = linuxStatus,
                                sdEngine = sdEngine,
                                whisperEngine = whisperEngine,
                                isRecordingWhisper = isRecordingVoice,
                                isTranscribingWhisper = isTranscribingVoice,
                                voiceStatusText = voiceStatusText,
                                diffusionCapabilities = diffusionCapabilities,
                                sdModels = sdModels,
                                sdCompanionInventory = sdCompanionInventory,
                                selectedSdModelPath = selectedSdModelPath,
                                pendingApproval = pendingApproval,
                                pendingQuestion = pendingQuestion,
                                agentSwapBanner = agentSwapBanner,
                                pendingAttachment = pendingAttachment,
                                pendingFileAttachments = pendingFileAttachments,
                                showMenuButton = showMenuButton,
                                onOpenSidebar = openOrToggleSidebar,
                                viewModel = viewModel,
                                onNavigateExplore = {
                                    viewModel.setExploreMode(ExploreMode.LLM)
                                    selectedTab = 1
                                },
                                onNavigateExploreDiffusion = {
                                    viewModel.setExploreMode(ExploreMode.DIFFUSION)
                                    selectedTab = 1
                                },
                            )
                            1 -> ExploreScreen(
                                query = hfQuery,
                                authorQuery = hfAuthorQuery,
                                sortOption = hfSortOption,
                                exploreMode = exploreMode,
                                activeFeatures = activeFeatures,
                                selectedFeatureFilterId = selectedFeatureFilterId,
                                results = hfResults,
                                isSearching = isSearchingHf,
                                hardware = hardware,
                                engineCapabilities = capabilities,
                                modelsDir = settings.modelsDir,
                                localModels = models,
                                sdModels = sdModels,
                                sdCompanionInventory = sdCompanionInventory,
                                selectedSdModelPath = selectedSdModelPath,
                                settings = settings,
                                downloads = downloads,
                                exploreSheet = exploreSheet,
                                showMenuButton = showMenuButton,
                                onOpenSidebar = openOrToggleSidebar,
                                viewModel = viewModel,
                                onModelSelectedForChat = { selectedTab = 0 },
                            )
                            3 -> LinuxDesktopScreen(
                                linuxEnabled = settings.linuxEnabled,
                                linuxStatus = linuxStatus,
                                installProgress = linuxInstallProgress,
                                inputMode = settings.linuxInputMode,
                                showMenuButton = showMenuButton,
                                onOpenSidebar = openOrToggleSidebar,
                                viewModel = viewModel,
                            )
                            else -> SettingsScreen(
                                settings = settings,
                                models = models,
                                hardware = hardware,
                                systemMetrics = systemMetrics,
                                engineModeLabel = activeEngineModeLabel,
                                backendDetail = activeBackendDetail,
                                installedEngines = engines,
                                mobiInferInfo = mobiInferInfo,
                                linuxStatus = linuxStatus,
                                sdEngine = sdEngine,
                                whisperEngine = whisperEngine,
                                whisperModels = whisperModels,
                                engineCapabilities = capabilities,
                                diffusionCapabilities = diffusionCapabilities,
                                updates = updates,
                                viewModel = viewModel,
                            )
                        }
                    }
                }
            }
        }

        if (isWideScreen) {
            Row(modifier = Modifier.fillMaxSize()) {
                AnimatedVisibility(
                    visible = tabletSidebarOpen,
                    enter = expandHorizontally() + fadeIn(),
                    exit = shrinkHorizontally() + fadeOut(),
                ) {
                    // Surface spans full vertical height edge-to-edge so status/nav bar areas match sidebar color.
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .width(292.dp)
                            .fillMaxHeight(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)),
                        ) {
                            sidebarContent { tabletSidebarOpen = false }
                        }
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    mainArea(!tabletSidebarOpen)
                }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        modifier = Modifier.width(292.dp),
                        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        windowInsets = WindowInsets(0),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)),
                        ) {
                            sidebarContent { scope.launch { drawerState.close() } }
                        }
                    }
                },
            ) {
                mainArea(true)
            }
        }
    }

    // Guided dialog for "Install unknown apps" permission before PackageInstaller runs.
    if (permissionUpdate != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissPermissionDialog() },
            title = { Text(strings["update.perm_title"]) },
            text = {
                Text(strings.format("update.perm_desc", permissionUpdate!!.label, permissionUpdate!!.versionName))
            },
            confirmButton = {
                Button(onClick = { viewModel.openUnknownSourcesPermission() }) {
                    Text(strings["update.open_settings"])
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissPermissionDialog() }) {
                    Text(strings["common.cancel"])
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExpressLlamaSidebarContent(
    selectedTab: Int,
    linuxEnabled: Boolean,
    conversations: List<ConversationEntity>,
    activeConversationId: String?,
    generatingConversationIds: Set<String>,
    hardware: HardwareProfile,
    installedEngines: List<InstalledEngine>,
    onCollapse: () -> Unit,
    onNewChat: () -> Unit,
    onSelectTab: (Int) -> Unit,
    onToggleLinux: (Boolean) -> Unit,
    onSelectConversation: (String) -> Unit,
    onDeleteConversation: (String) -> Unit,
) {
    val strings = LocalStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 10.dp),
    ) {
        // Pinned compact header raised up one notch (Gemini-style).
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "ExpressLlama",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onCollapse, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Rounded.MenuOpen, contentDescription = strings["nav.close_sidebar"])
            }
        }

        // Everything below the header scrolls together like Google Gemini (new chat, nav, divider, history).
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item(key = "nav_new_chat") {
                Spacer(Modifier.height(6.dp))
                Surface(
                    onClick = onNewChat,
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.EditNote, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = strings["nav.new_chat"],
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            item(key = "nav_explore") {
                NavigationDrawerItem(
                    label = { Text(strings["nav.explore"]) },
                    selected = selectedTab == 1,
                    onClick = { onSelectTab(1) },
                    icon = { Icon(Icons.Rounded.AutoAwesome, null) },
                    colors = NavigationDrawerItemDefaults.colors(),
                )
            }

            item(key = "nav_linux") {
                val isSelected = selectedTab == 3
                Surface(
                    onClick = { onSelectTab(3) },
                    shape = RoundedCornerShape(28.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.DesktopWindows,
                            contentDescription = null,
                            tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = strings["nav.linux"],
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = linuxEnabled,
                            onCheckedChange = onToggleLinux,
                        )
                    }
                }
            }

            item(key = "history_header") {
                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                Text(
                    text = strings["nav.history"],
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }

            if (conversations.isEmpty()) {
                item(key = "history_empty") {
                    Text(
                        text = strings["nav.empty_history"],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            } else {
                items(conversations, key = { it.id }) { conv ->
                    val isCurrent = conv.id == activeConversationId && selectedTab == 0
                    val isConvGenerating = conv.id in generatingConversationIds
                    var menuExpanded by remember(conv.id) { mutableStateOf(false) }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (isCurrent) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onSelectConversation(conv.id) },
                                    onLongClick = { menuExpanded = true },
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (isConvGenerating) {
                                    LoadingIndicator(modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = conv.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (isCurrent) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    conv.modelName?.let {
                                        Text(
                                            text = it,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(strings["common.delete"], color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDeleteConversation(conv.id)
                                },
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                val engineLabel = installedEngines.firstOrNull()?.let { "${it.variant.id} ${it.llamaTag}" } ?: strings["nav.engine_not_installed"]
                Text(
                    text = hardware.socModel.ifBlank { hardware.gpuName.ifBlank { "ARM64" } },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = engineLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { onSelectTab(4) }) {
                Icon(
                    Icons.Rounded.Settings,
                    contentDescription = strings["nav.settings"],
                    tint = if (selectedTab == 4) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
