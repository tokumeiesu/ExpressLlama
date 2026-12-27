package io.github.tokumeiesu.expressllama

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import io.github.tokumeiesu.expressllama.ui.screens.ChatScreen
import io.github.tokumeiesu.expressllama.ui.screens.ExploreScreen
import io.github.tokumeiesu.expressllama.ui.screens.LibraryScreen
import io.github.tokumeiesu.expressllama.ui.screens.SettingsScreen
import io.github.tokumeiesu.expressllama.ui.theme.ExpressLlamaTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by viewModel.settings.collectAsState()
            ExpressLlamaTheme(dynamicColor = settings.dynamicColor) {
                ExpressLlamaRoot(viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onActivityResumed()
    }
}

@Composable
private fun ExpressLlamaRoot(viewModel: MainViewModel) {
    val settings by viewModel.settings.collectAsState()
    val hardware by viewModel.hardware.collectAsState()
    val engines by viewModel.installedEngines.collectAsState()
    val models by viewModel.models.collectAsState()
    val conversations by viewModel.conversations.collectAsState()
    val activeConversationId by viewModel.activeConversationId.collectAsState()
    val serverState by viewModel.serverState.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val messages by viewModel.messages.collectAsState()
    val pendingAttachment by viewModel.pendingAttachmentDataUrl.collectAsState()
    val downloads by viewModel.downloads.collectAsState()
    val updates by viewModel.availableUpdates.collectAsState()
    val updateProgress by viewModel.updateProgress.collectAsState()
    val permissionUpdate by viewModel.pendingPermissionUpdate.collectAsState()
    val hfQuery by viewModel.hfQuery.collectAsState()
    val hfFilter by viewModel.hfFilter.collectAsState()
    val hfResults by viewModel.hfResults.collectAsState()
    val isSearchingHf by viewModel.isSearchingHf.collectAsState()
    val exploreSheet by viewModel.exploreSheet.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by remember { mutableIntStateOf(0) }

    LaunchedEffect(statusMessage) {
        statusMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.dismissStatusMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.ChatBubble, null) },
                    label = { Text("チャット") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.AutoAwesome, null) },
                    label = { Text("モデル検索") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Folder, null) },
                    label = { Text("ライブラリ") },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Rounded.Settings, null) },
                    label = { Text("設定") },
                )
            }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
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
                                "${first.label} ${first.versionName} が利用可能です",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { viewModel.dismissUpdateBanner() }) {
                                Text("後で")
                            }
                            Button(onClick = { viewModel.startUpdate(first) }) {
                                Text("更新")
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
                        conversations = conversations,
                        activeConversationId = activeConversationId,
                        serverState = serverState,
                        telemetry = telemetry,
                        messages = messages,
                        pendingAttachment = pendingAttachment,
                        viewModel = viewModel,
                        onNavigateExplore = { selectedTab = 1 },
                    )
                    1 -> ExploreScreen(
                        query = hfQuery,
                        filter = hfFilter,
                        results = hfResults,
                        isSearching = isSearchingHf,
                        hardware = hardware,
                        modelsDir = settings.modelsDir,
                        exploreSheet = exploreSheet,
                        viewModel = viewModel,
                    )
                    2 -> LibraryScreen(
                        models = models,
                        downloads = downloads,
                        settings = settings,
                        viewModel = viewModel,
                        onLoaded = { selectedTab = 0 },
                    )
                    else -> SettingsScreen(
                        settings = settings,
                        hardware = hardware,
                        installedEngines = engines,
                        updates = updates,
                        viewModel = viewModel,
                    )
                }
            }
        }
    }

    // Guided dialog for "Install unknown apps" permission before PackageInstaller runs.
    if (permissionUpdate != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissPermissionDialog() },
            title = { Text("アプリの更新許可が必要です") },
            text = {
                Text(
                    "GitHub Releases から取得した ${permissionUpdate!!.label}（${permissionUpdate!!.versionName}）をインストールするため、次の設定画面で「この提供元のアプリを許可」をオンにしてください。戻ると自動で続行します。",
                )
            },
            confirmButton = {
                Button(onClick = { viewModel.openUnknownSourcesPermission() }) {
                    Text("設定を開く")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissPermissionDialog() }) {
                    Text("キャンセル")
                }
            },
        )
    }
}
