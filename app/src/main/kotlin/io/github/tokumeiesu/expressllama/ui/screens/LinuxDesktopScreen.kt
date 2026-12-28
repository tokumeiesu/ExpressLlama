package io.github.tokumeiesu.expressllama.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.droiddeck.launcher.wayland.WaylandCompositor
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeStatus
import io.github.tokumeiesu.expressllama.linux.LinuxInstallProgress
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Tracks whether the process-global DroidDeck Wayland compositor thread has already started.
 * Switching between sidebar screens detaches/reattaches the Surface instead of double-starting.
 */
private object EmbeddedCompositorHost {
    @Volatile var started: Boolean = false
    @Volatile var guestProcess: Process? = null

    fun ensureKeymap(context: Context, runtimeDir: File) {
        val dst = File(runtimeDir, "keymap.xkb")
        if (dst.isFile && dst.length() > 0L) return
        runCatching {
            context.assets.open("wayland/keymap.xkb").use { input ->
                dst.outputStream().use { out -> input.copyTo(out) }
            }
        }
    }
}

private data class QuickLinuxApp(
    val packageName: String,
    val label: String,
    val description: String,
)

private val QUICK_ARM64_APPS = listOf(
    QuickLinuxApp("firefox", "Firefox", "ARM64 Web ブラウザ"),
    QuickLinuxApp("konsole", "Konsole", "KDE 高機能ターミナル"),
    QuickLinuxApp("gimp", "GIMP", "画像編集ソフト"),
    QuickLinuxApp("libreoffice", "LibreOffice", "オフィススイート"),
    QuickLinuxApp("python3 python3-pip python3-venv", "Python 3", "開発環境・AI スクリプト"),
    QuickLinuxApp("git curl build-essential", "Git / GCC", "ソースビルド・開発ツール"),
    QuickLinuxApp("nodejs npm", "Node.js", "Web / MCP サーバー実行環境"),
    QuickLinuxApp("ffmpeg", "FFmpeg", "動画・音声変換ツール"),
    QuickLinuxApp("htop neofetch", "htop", "システム監視 CLI"),
    QuickLinuxApp("xfce4 weston", "軽量デスクトップ", "XFCE4 / Weston 互換環境"),
)

@SuppressLint("ClickableViewAccessibility")
@Composable
fun LinuxDesktopScreen(
    linuxStatus: LinuxRuntimeStatus,
    installProgress: LinuxInstallProgress,
    viewModel: MainViewModel,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var subTab by remember { mutableIntStateOf(0) } // 0: Desktop, 1: Terminal, 2: Apps
    var fullscreen by remember { mutableStateOf(false) }
    var desktopRunning by remember { mutableStateOf(EmbeddedCompositorHost.guestProcess?.isAlive == true) }
    var softwareMode by remember(linuxStatus.rootfsInstalled) {
        mutableStateOf(viewModel.isLinuxSoftwareCompositor())
    }
    var showTextBar by remember { mutableStateOf(false) }
    var textInputDraft by remember { mutableStateOf("") }
    val desktopLogs = remember { mutableStateListOf<String>() }

    var terminalCmd by remember { mutableStateOf("") }
    val terminalOutput = remember { mutableStateListOf<String>() }
    var runningTerminal by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        if (!fullscreen) {
            PrimaryTabRow(selectedTabIndex = subTab) {
                Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("デスクトップ") }, icon = { Icon(Icons.Rounded.DesktopWindows, null, Modifier.size(18.dp)) })
                Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("ターミナル") }, icon = { Icon(Icons.Rounded.Terminal, null, Modifier.size(18.dp)) })
                Tab(selected = subTab == 2, onClick = { subTab = 2 }, text = { Text("ARM64 アプリ") }, icon = { Icon(Icons.Rounded.Apps, null, Modifier.size(18.dp)) })
            }
        }

        // First-run / missing rootfs automatic installer card.
        if (!linuxStatus.rootfsInstalled) {
            Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.DesktopWindows, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                            Column {
                                Text("DroidDeck Linux デスクトップ（アプリ内蔵）", style = MaterialTheme.typography.titleMedium)
                                Text(linuxStatus.distroLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                            }
                        }
                        Text(
                            "別 APK なしで PRoot・Wayland コンポジタを ExpressLlama 本体に完全内蔵しています。Ubuntu 26.04 LTS と Kubuntu Plasma デスクトップパックを導入すると、この画面に直接 Linux デスクトップが表示されます。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("PRoot エンジン: ${if (linuxStatus.prootReady) "内蔵済" else "CI ビルドで自動内蔵"}", style = MaterialTheme.typography.labelMedium)
                                Text("Wayland コンポジタ: ${if (linuxStatus.waylandReady) "内蔵済" else "CI ビルドで自動内蔵"}", style = MaterialTheme.typography.labelMedium)
                                Text("Ubuntu 26.04 rootfs: 未導入", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        if (installProgress.isRunning) {
                            Text(installProgress.stage, style = MaterialTheme.typography.labelLarge)
                            if (installProgress.percent >= 0) {
                                LinearProgressIndicator(progress = { installProgress.percent / 100f }, modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        } else {
                            installProgress.error?.let {
                                Text("エラー: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                            Button(
                                onClick = { viewModel.installEmbeddedLinuxDesktop(includeDesktopPack = true) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Ubuntu 26.04 + デスクトップを自動導入")
                            }
                            OutlinedButton(
                                onClick = { viewModel.installEmbeddedLinuxDesktop(includeDesktopPack = false) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("CLI ベースのみ先に導入（軽量）")
                            }
                        }
                    }
                }
            }
            return@Column
        }

        when (subTab) {
            0 -> {
                // Compact control strip above Wayland display surface.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!desktopRunning) {
                        Button(
                            onClick = {
                                if (!linuxStatus.waylandReady || !linuxStatus.prootReady) {
                                    viewModel.notify("ネイティブ Wayland / PRoot がまだ組み込まれていません")
                                    return@Button
                                }
                                desktopLogs.clear()
                                val proc = viewModel.startLinuxDesktopProcess { line ->
                                    desktopLogs.add(line)
                                    if (desktopLogs.size > 100) desktopLogs.removeAt(0)
                                }
                                EmbeddedCompositorHost.guestProcess = proc
                                desktopRunning = proc != null
                            },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("起動")
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                EmbeddedCompositorHost.guestProcess?.destroyForcibly()
                                EmbeddedCompositorHost.guestProcess = null
                                desktopRunning = false
                            },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("停止")
                        }
                    }
                    FilterChip(
                        selected = softwareMode,
                        onClick = {
                            softwareMode = !softwareMode
                            viewModel.setLinuxSoftwareCompositor(softwareMode)
                        },
                        label = { Text("ソフトウェア描画") },
                    )
                    AssistChip(
                        onClick = { showTextBar = !showTextBar },
                        leadingIcon = { Icon(Icons.Rounded.Keyboard, null, Modifier.size(16.dp)) },
                        label = { Text("文字入力") },
                    )
                    IconButton(onClick = { fullscreen = !fullscreen }) {
                        Icon(if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, contentDescription = "全画面切替")
                    }
                }

                // Embedded DroidDeck Wayland compositor surface.
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black),
                ) {
                    if (linuxStatus.waylandReady) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { viewCtx ->
                                SurfaceView(viewCtx).apply {
                                    holder.addCallback(object : SurfaceHolder.Callback {
                                        override fun surfaceCreated(holder: SurfaceHolder) {
                                            val rtDir = viewModel.linuxGuestRuntimeDir()
                                            EmbeddedCompositorHost.ensureKeymap(viewCtx, rtDir)
                                            runCatching {
                                                if (!EmbeddedCompositorHost.started) {
                                                    WaylandCompositor.nativeSetScaleMode(0, 0)
                                                    WaylandCompositor.nativeStartWithSurface(
                                                        holder.surface,
                                                        rtDir.absolutePath,
                                                        null,
                                                        null,
                                                        viewCtx.applicationInfo.nativeLibraryDir,
                                                        true,
                                                    )
                                                    EmbeddedCompositorHost.started = true
                                                } else {
                                                    WaylandCompositor.nativeSetSurface(holder.surface)
                                                }
                                            }.onFailure { e ->
                                                desktopLogs.add("Wayland init error: ${e.message}")
                                            }
                                        }

                                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                            if (EmbeddedCompositorHost.started && width > 0 && height > 0) {
                                                runCatching {
                                                    WaylandCompositor.nativeSetOutputSize(width, height)
                                                    WaylandCompositor.nativeResizeOutput(width, height)
                                                }
                                            }
                                        }

                                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                                            if (EmbeddedCompositorHost.started) {
                                                runCatching { WaylandCompositor.nativeSetSurface(null) }
                                            }
                                        }
                                    })
                                    setOnTouchListener { _, event ->
                                        if (!EmbeddedCompositorHost.started) return@setOnTouchListener false
                                        val action = when (event.actionMasked) {
                                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
                                            MotionEvent.ACTION_MOVE -> 2
                                            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> 1
                                            else -> return@setOnTouchListener false
                                        }
                                        val idx = event.actionIndex
                                        val id = event.getPointerId(idx)
                                        val x = event.getX(idx).toInt()
                                        val y = event.getY(idx).toInt()
                                        runCatching {
                                            WaylandCompositor.nativeSendTouch(action, id, x, y)
                                            if (id == 0) WaylandCompositor.nativeSendPointer(action, x, y)
                                        }
                                        true
                                    }
                                }
                            },
                        )
                    } else {
                        Column(
                            modifier = Modifier.align(Alignment.Center).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Wayland コンポジタ未内蔵", color = Color.White, style = MaterialTheme.typography.titleMedium)
                            Text("GitHub Actions でビルドされたリリース APK には DroidDeck Wayland コンポジタが内蔵されます。", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    if (!desktopRunning) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.Black.copy(alpha = 0.72f),
                            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        ) {
                            Text(
                                text = if (linuxStatus.desktopInstalled) "「起動」を押すと DroidDeck Linux デスクトップを表示します"
                                else "Ubuntu 導入済み · 「起動」または「ARM64 アプリ」からデスクトップ環境を追加できます",
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }
                    }
                }

                // Optional quick key strip & text commit bar for touch typing inside Wayland.
                if (showTextBar) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = textInputDraft,
                            onValueChange = { textInputDraft = it },
                            placeholder = { Text("デスクトップへテキスト送信…") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            if (EmbeddedCompositorHost.started && textInputDraft.isNotEmpty()) {
                                runCatching { WaylandCompositor.textInputCommitAndSubmit(textInputDraft) }
                                textInputDraft = ""
                            }
                        }) { Text("送信") }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("Esc" to 1, "Tab" to 15, "Enter" to 28, "BS" to 14, "↑" to 103, "↓" to 108, "←" to 105, "→" to 106, "Super" to 125).forEach { (label, evdev) ->
                            AssistChip(
                                onClick = {
                                    if (EmbeddedCompositorHost.started) {
                                        runCatching {
                                            WaylandCompositor.nativeSendKeyOrdered(evdev, 1)
                                            WaylandCompositor.nativeSendKeyOrdered(evdev, 0)
                                        }
                                    }
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }

            1 -> {
                Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) {
                        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (terminalOutput.isEmpty()) {
                                item {
                                    Text(
                                        "内蔵 Ubuntu 26.04 ARM64 PRoot ターミナル (${linuxStatus.statusDetail})",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            items(terminalOutput) { line ->
                                Text(line, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = terminalCmd,
                            onValueChange = { terminalCmd = it },
                            placeholder = { Text("コマンドを入力（例: uname -a）") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            enabled = !runningTerminal && terminalCmd.isNotBlank(),
                            onClick = {
                                val cmd = terminalCmd.trim()
                                terminalCmd = ""
                                terminalOutput.add("$ $cmd")
                                runningTerminal = true
                                scope.launch {
                                    val res = viewModel.runEmbeddedLinuxCommand(cmd)
                                    terminalOutput.add(res.output.ifBlank { "(exit=${res.exitCode})" })
                                    runningTerminal = false
                                }
                            },
                        ) { Text(if (runningTerminal) "実行中" else "実行") }
                    }
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        Text("ARM64 Linux アプリ簡単導入（apt）", style = MaterialTheme.typography.titleMedium)
                        Text("導入したアプリはデスクトップや AI エージェントの run_linux_command / MCP からそのまま利用できます。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(QUICK_ARM64_APPS) { app ->
                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(app.label, style = MaterialTheme.typography.titleSmall)
                                    Text("${app.description} (${app.packageName})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Button(onClick = {
                                    subTab = 1
                                    val cmd = "apt-get update && apt-get install -y ${app.packageName}"
                                    terminalOutput.add("$ $cmd")
                                    runningTerminal = true
                                    scope.launch {
                                        val res = viewModel.runEmbeddedLinuxCommand(cmd, timeoutSeconds = 300)
                                        terminalOutput.add(res.output.ifBlank { "(exit=${res.exitCode})" })
                                        runningTerminal = false
                                    }
                                }) {
                                    Text("導入")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            // Keep compositor alive across tab switches; detach handled by SurfaceHolder.Callback.
        }
    }
}
