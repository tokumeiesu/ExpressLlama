package io.github.tokumeiesu.expressllama.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process as AndroidProcess
import android.os.SystemClock
import android.system.Os
import android.text.InputType
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.droiddeck.launcher.input.EvdevKeys
import com.droiddeck.launcher.wayland.WaylandCompositor
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeStatus
import io.github.tokumeiesu.expressllama.data.LinuxInputMode
import io.github.tokumeiesu.expressllama.linux.LinuxInstallProgress
import io.github.tokumeiesu.expressllama.linux.TurnipDriverInfo
import io.github.tokumeiesu.expressllama.linux.TurnipDriverInstaller
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import kotlinx.coroutines.delay
import java.io.File

/**
 * Faithful port of DroidDeck's `CompositorHost.kt` (GPL-3.0-or-later):
 * - Runs the native Wayland compositor's display-priority vsync thread (`nativeStartVsync()` on API 33+,
 *   with `Choreographer.postVsyncCallback` / `nativeFrameTimeline` + `nativeVsync` fallback).
 * - Configures pacing & output dimensions before `nativeStartWithSurface()`.
 * - Keeps the compositor thread alive across sidebar screen switches and cleanly pauses vsync on detach.
 */
private object DroidDeckDesktopHost {
    @Volatile var started: Boolean = false
    @Volatile var compositorSocketReady: Boolean = false
    @Volatile var guestProcess: Process? = null
    @Volatile var activeDriver: TurnipDriverInfo? = null
    @Volatile var firstFrameSeen: Boolean = false
    @Volatile var lastSurfaceWidth: Int = 1280
    @Volatile var lastSurfaceHeight: Int = 720
    @Volatile var vsyncRunning: Boolean = false
    @Volatile var vsyncGeneration: Int = 0
    @Volatile var attachedSurface: Surface? = null
    @Volatile var lastGuestLogLines: List<String> = emptyList()

    private val vsyncThread: HandlerThread by lazy {
        HandlerThread("droiddeck-vsync", AndroidProcess.THREAD_PRIORITY_DISPLAY).apply { start() }
    }
    private val vsyncHandler: Handler by lazy { Handler(vsyncThread.looper) }

    private fun postVsync(generation: Int) {
        val choreographer = Choreographer.getInstance()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            choreographer.postVsyncCallback { data ->
                if (generation != vsyncGeneration) return@postVsyncCallback
                val lines = data.frameTimelines
                val line = data.preferredFrameTimeline
                val period = if (lines.size > 1) {
                    lines[1].expectedPresentationTimeNanos - lines[0].expectedPresentationTimeNanos
                } else {
                    0L
                }
                WaylandCompositor.nativeFrameTimeline(line.expectedPresentationTimeNanos, line.deadlineNanos, period)
                WaylandCompositor.nativeVsync(data.frameTimeNanos)
                if (vsyncRunning) postVsync(generation)
            }
            return
        }
        choreographer.postFrameCallback { frameTimeNanos ->
            if (generation != vsyncGeneration) return@postFrameCallback
            WaylandCompositor.nativeVsync(frameTimeNanos)
            if (vsyncRunning) postVsync(generation)
        }
    }

    private fun resumeVsync() {
        if (vsyncRunning) return
        val generation = ++vsyncGeneration
        vsyncRunning = true
        vsyncHandler.post {
            synchronized(this) {
                if (!vsyncRunning || generation != vsyncGeneration) return@post
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !WaylandCompositor.nativeStartVsync()) {
                    postVsync(generation)
                }
            }
        }
    }

    private fun pauseVsync() {
        vsyncRunning = false
        ++vsyncGeneration
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { WaylandCompositor.nativeStopVsync() }
        }
    }

    @Synchronized
    fun startOrAttach(
        context: Context,
        surface: Surface,
        rtDir: File,
        logPath: File,
        driver: TurnipDriverInfo?,
        width: Int,
        height: Int,
        refreshHz: Float,
    ) {
        ensureKeymap(context, rtDir)
        logPath.parentFile?.mkdirs()
        if (width > 0 && height > 0) {
            lastSurfaceWidth = width
            lastSurfaceHeight = height
        }
        runCatching {
            val clockFile = File(rtDir, "tmp/.dd-clock").apply { parentFile?.mkdirs() }
            WaylandCompositor.nativeSetClockControl(clockFile.path)
            WaylandCompositor.nativeSetRenderOnCommit(false)
            WaylandCompositor.nativeSetBlackFrameInsertion(false)
            WaylandCompositor.nativeSetFpsLimit(0)
            WaylandCompositor.nativeSetLayerFrameRate(refreshHz)
            WaylandCompositor.nativeSetOutputRefreshRate(refreshHz)
            if (Build.VERSION.SDK_INT >= 31 && surface.isValid) {
                runCatching {
                    surface.setFrameRate(refreshHz, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS)
                }
            }
            if (!started) {
                WaylandCompositor.setSessionLogFile(logPath)
                runCatching { Os.setenv("DD_WAYLAND_LOG", logPath.absolutePath, true) }
                WaylandCompositor.nativeSetScaleMode(0, 0)
                WaylandCompositor.nativeSetOutputSize(lastSurfaceWidth, lastSurfaceHeight)
                WaylandCompositor.nativeStartWithSurface(
                    surface,
                    rtDir.absolutePath,
                    driver?.driverPath,
                    driver?.libraryName,
                    context.applicationInfo.nativeLibraryDir,
                    true,
                )
                started = true
            } else {
                WaylandCompositor.nativeSetSurface(surface)
                if (width > 0 && height > 0) {
                    WaylandCompositor.nativeSetOutputSize(width, height)
                    WaylandCompositor.nativeResizeOutput(width, height)
                }
            }
            attachedSurface = surface
            resumeVsync()
        }
    }

    @Synchronized
    fun detach(surface: Surface?) {
        if (!started) return
        if (surface != null && attachedSurface != null && attachedSurface !== surface) return
        attachedSurface = null
        pauseVsync()
        runCatching {
            WaylandCompositor.nativeSetTickRate(0f)
            WaylandCompositor.nativeSetSurface(null)
        }
    }

    fun ensureKeymap(context: Context, runtimeDir: File) {
        val dst = File(runtimeDir, "keymap.xkb")
        if (dst.isFile && dst.length() > 0L) return
        runCatching {
            context.assets.open("wayland/keymap.xkb").use { input ->
                dst.outputStream().use { out -> input.copyTo(out) }
            }
        }
    }

    fun appendGuestLog(line: String) {
        synchronized(this) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return
            lastGuestLogLines = (lastGuestLogLines + trimmed.take(180)).takeLast(12)
        }
    }

    fun clearGuestLogs() {
        synchronized(this) { lastGuestLogLines = emptyList() }
    }
}

/**
 * Pure DroidDeck Wayland IME bridge (ported from `KeyboardHost.kt`, GPL-3.0-or-later).
 * Shows/hides the Android soft keyboard automatically whenever a guest Wayland text field
 * gains/loses focus via `text-input-unstable-v3`, forwarding Japanese/English composition verbatim.
 */
private class DroidDeckImeBridge(context: Context) : View(context) {
    private val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    var shown: Boolean = false
        private set

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        visibility = VISIBLE
        layoutParams = FrameLayout.LayoutParams(1, 1)
    }

    override fun onCheckIsTextEditor(): Boolean = shown

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!shown) return null
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!text.isNullOrEmpty()) runCatching { WaylandCompositor.textInputCommit(text.toString()) }
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val s = text?.toString().orEmpty()
                runCatching { WaylandCompositor.textInputPreedit(s, s.length) }
                return true
            }

            override fun finishComposingText(): Boolean {
                runCatching { WaylandCompositor.textInputPreedit("", 0) }
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0 || afterLength > 0) {
                    runCatching { WaylandCompositor.textInputDelete(beforeLength, afterLength) }
                }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                val evdev = EvdevKeys.fromKeyCode(event.keyCode)
                if (evdev > 0) {
                    val state = if (event.action == KeyEvent.ACTION_DOWN) 1 else if (event.action == KeyEvent.ACTION_UP) 0 else return true
                    runCatching { WaylandCompositor.nativeSendKeyOrdered(evdev, state) }
                    return true
                }
                if (event.action == KeyEvent.ACTION_DOWN && event.unicodeChar > 0) {
                    runCatching { WaylandCompositor.textInputCommit(String(Character.toChars(event.unicodeChar))) }
                    return true
                }
                return true
            }
        }
    }

    fun show() {
        post {
            shown = true
            isFocusable = true
            isFocusableInTouchMode = true
            requestFocus()
            imm.restartInput(this)
            imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    fun hide() {
        post {
            shown = false
            imm.hideSoftInputFromWindow(windowToken, 0)
            isFocusable = false
            isFocusableInTouchMode = false
            clearFocus()
        }
    }
}

/**
 * Fullscreen, zero-clutter DroidDeck Wayland Linux Desktop view.
 * No tabs, no manual start/install/software/fullscreen/keyboard buttons:
 * opening 「Linux」 in the sidebar immediately provisions (if first run), starts the Wayland
 * compositor + vsync loop, waits for `wayland-0`, and launches DroidDeck's real KDE Plasma session (`lxqt`).
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun LinuxDesktopScreen(
    linuxStatus: LinuxRuntimeStatus,
    installProgress: LinuxInstallProgress,
    inputMode: LinuxInputMode,
    showMenuButton: Boolean,
    onOpenSidebar: () -> Unit,
    viewModel: MainViewModel,
) {
    val ctx = LocalContext.current
    var hasFirstFrame by remember { mutableStateOf(DroidDeckDesktopHost.firstFrameSeen) }
    var bootStatus by remember { mutableStateOf("DroidDeck Wayland コンポジタを初期化中…") }
    var bootError by remember { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }
    var lastTouchMs by remember { mutableStateOf(0L) }
    var lastTouchY by remember { mutableStateOf(0f) }

    // Automatically install Ubuntu 26.04 LTS + Kubuntu Plasma desktop on first visit (zero buttons).
    LaunchedEffect(linuxStatus.rootfsInstalled, linuxStatus.desktopInstalled, installProgress.isRunning) {
        if ((!linuxStatus.rootfsInstalled || !linuxStatus.desktopInstalled) &&
            !installProgress.isRunning &&
            installProgress.error == null
        ) {
            viewModel.installEmbeddedLinuxDesktop(includeDesktopPack = true)
        }
    }

    // Wait strictly for Wayland compositor attach + `wayland-0` socket BEFORE launching guest session
    // (eliminates the race where `droiddeck-session` starts before the compositor socket exists).
    LaunchedEffect(
        linuxStatus.rootfsInstalled,
        linuxStatus.desktopInstalled,
        linuxStatus.prootReady,
        linuxStatus.waylandReady,
        retryToken,
    ) {
        if (!linuxStatus.rootfsInstalled || !linuxStatus.prootReady || !linuxStatus.waylandReady) return@LaunchedEffect
        bootError = null
        val rtDir = viewModel.linuxGuestRuntimeDir()
        val socketFile = File(rtDir, "wayland-0")

        var waitedMs = 0
        while (waitedMs < 15_000) {
            val fault = runCatching { WaylandCompositor.compositorFault() }.getOrDefault("")
            if (fault.isNotBlank()) {
                bootError = "コンポジタエラー: $fault"
                return@LaunchedEffect
            }
            if (DroidDeckDesktopHost.started && socketFile.exists()) {
                DroidDeckDesktopHost.compositorSocketReady = true
                break
            }
            bootStatus = if (!DroidDeckDesktopHost.started) {
                "Wayland コンポジタ起動待機中…"
            } else {
                "wayland-0 ソケット準備中… (${waitedMs / 1000}秒)"
            }
            delay(150)
            waitedMs += 150
        }

        if (!socketFile.exists()) {
            val logTail = readLogTail(File(viewModel.sharedLinuxDir(), "wayland.log"))
            bootError = buildString {
                appendLine("Wayland ソケット (wayland-0) が作成されませんでした。")
                if (logTail.isNotBlank()) append(logTail)
            }.trim()
            return@LaunchedEffect
        }

        if (DroidDeckDesktopHost.guestProcess?.isAlive != true) {
            DroidDeckDesktopHost.clearGuestLogs()
            bootStatus = "KDE Plasma デスクトップを起動中…"
            val driver = DroidDeckDesktopHost.activeDriver ?: TurnipDriverInstaller.ensureInstalled(ctx).also {
                DroidDeckDesktopHost.activeDriver = it
            }
            val proc = viewModel.startLinuxDesktopProcess(
                displayDriverId = driver?.id ?: "system",
                width = DroidDeckDesktopHost.lastSurfaceWidth,
                height = DroidDeckDesktopHost.lastSurfaceHeight,
                onLog = { line -> DroidDeckDesktopHost.appendGuestLog(line) },
            )
            DroidDeckDesktopHost.guestProcess = proc
            if (proc == null) {
                bootError = "PRoot ゲストプロセスを起動できませんでした (${linuxStatus.statusDetail})。"
                return@LaunchedEffect
            }
        }

        // Monitor first frame, compositor faults, and guest exit so we never spin endlessly.
        var elapsedSec = 0
        while (!DroidDeckDesktopHost.firstFrameSeen) {
            val fault = runCatching { WaylandCompositor.compositorFault() }.getOrDefault("")
            if (fault.isNotBlank()) {
                bootError = "コンポジタエラー: $fault"
                return@LaunchedEffect
            }
            val proc = DroidDeckDesktopHost.guestProcess
            if (proc != null && !proc.isAlive) {
                val exit = runCatching { proc.exitValue() }.getOrDefault(-1)
                val desktopTail = readLogTail(File(viewModel.sharedLinuxDir(), "desktop.log"))
                val memTail = DroidDeckDesktopHost.lastGuestLogLines.joinToString("\n")
                bootError = buildString {
                    appendLine("デスクトップが終了しました (code=$exit)")
                    val tail = desktopTail.ifBlank { memTail }
                    if (tail.isNotBlank()) append(tail)
                }.trim()
                return@LaunchedEffect
            }
            val latest = DroidDeckDesktopHost.lastGuestLogLines.lastOrNull()
            bootStatus = if (latest != null) {
                "起動中 (${elapsedSec}秒): $latest"
            } else {
                "DroidDeck Linux デスクトップを起動中… (${elapsedSec}秒)"
            }
            delay(1000)
            elapsedSec++
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (linuxStatus.waylandReady && linuxStatus.rootfsInstalled) {
            val latestInputMode = remember { mutableStateOf(inputMode) }
            latestInputMode.value = inputMode

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewCtx ->
                    val container = FrameLayout(viewCtx).apply {
                        setBackgroundColor(AndroidColor.BLACK)
                        isFocusable = true
                        isFocusableInTouchMode = true
                        clipChildren = true
                    }
                    val imeBridge = DroidDeckImeBridge(viewCtx)
                    var fullH = 0
                    var lastX = 0f
                    var lastY = 0f
                    var downX = 0f
                    var downY = 0f
                    var downAt = 0L
                    var twoFingerDrag = false
                    var moved = false

                    val surfaceView = SurfaceView(viewCtx).apply {
                        isFocusable = true
                        isFocusableInTouchMode = true
                        defaultFocusHighlightEnabled = false
                    }

                    fun panForIme() {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
                        val imeBottom = container.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
                        val visible = (fullH - imeBottom).coerceAtLeast(1)
                        val hidden = (fullH - visible).coerceAtLeast(0)
                        surfaceView.translationY = if (hidden == 0 || !imeBridge.shown) 0f
                        else -(lastTouchY - visible * 0.42f).coerceIn(0f, hidden.toFloat())
                    }

                    container.setOnApplyWindowInsetsListener { v, insets ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) panForIme()
                        v.onApplyWindowInsets(insets)
                    }

                    runCatching {
                        WaylandCompositor.setFirstFrameListener {
                            DroidDeckDesktopHost.firstFrameSeen = true
                            container.post { hasFirstFrame = true }
                        }
                        WaylandCompositor.setTextInputListener { enabled, _, _, _, _, _ ->
                            val tappedRecently = SystemClock.uptimeMillis() - lastTouchMs < 1500L
                            val hasHardKeyboard = viewCtx.resources.configuration.hardKeyboardHidden ==
                                Configuration.HARDKEYBOARDHIDDEN_NO
                            if (enabled && !hasHardKeyboard && (tappedRecently || imeBridge.shown)) {
                                imeBridge.show()
                            } else if (!enabled && imeBridge.shown) {
                                imeBridge.hide()
                            }
                            container.post { panForIme() }
                        }
                        WaylandCompositor.setTextInputFallbackListener { text, _ ->
                            if (text.isNotEmpty()) runCatching { WaylandCompositor.textInputCommit(text) }
                            true
                        }
                    }

                    fun currentRefreshHz(): Float = runCatching {
                        val dm = viewCtx.getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager
                        @Suppress("DEPRECATION")
                        (dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f).coerceIn(30f, 240f)
                    }.getOrDefault(60f)

                    surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            val rtDir = viewModel.linuxGuestRuntimeDir()
                            val logPath = File(viewModel.sharedLinuxDir(), "wayland.log")
                            val driver = DroidDeckDesktopHost.activeDriver ?: TurnipDriverInstaller.ensureInstalled(viewCtx).also {
                                DroidDeckDesktopHost.activeDriver = it
                            }
                            val frame = holder.surfaceFrame
                            val w = frame?.width()?.takeIf { it > 0 } ?: viewCtx.resources.displayMetrics.widthPixels
                            val h = frame?.height()?.takeIf { it > 0 } ?: viewCtx.resources.displayMetrics.heightPixels
                            DroidDeckDesktopHost.startOrAttach(
                                context = viewCtx,
                                surface = holder.surface,
                                rtDir = rtDir,
                                logPath = logPath,
                                driver = driver,
                                width = w,
                                height = h,
                                refreshHz = currentRefreshHz(),
                            )
                            runCatching {
                                WaylandCompositor.nativeSetCursorComposite(latestInputMode.value == LinuxInputMode.TRACKPAD)
                            }
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            if (width > 0 && height > 0) {
                                fullH = height
                                DroidDeckDesktopHost.lastSurfaceWidth = width
                                DroidDeckDesktopHost.lastSurfaceHeight = height
                                if (DroidDeckDesktopHost.started) {
                                    runCatching {
                                        WaylandCompositor.nativeSetOutputSize(width, height)
                                        WaylandCompositor.nativeResizeOutput(width, height)
                                    }
                                }
                            }
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            DroidDeckDesktopHost.detach(holder.surface)
                        }
                    })

                    surfaceView.setOnTouchListener { _, event ->
                        if (!DroidDeckDesktopHost.started) return@setOnTouchListener true
                        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP) {
                            lastTouchMs = SystemClock.uptimeMillis()
                        }
                        val isMouse = event.isFromSource(InputDevice.SOURCE_MOUSE) ||
                            event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
                        if (isMouse) {
                            val x = event.x.toInt()
                            val y = event.y.toInt()
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    runCatching {
                                        WaylandCompositor.nativeSendPointer(1, x, y)
                                        WaylandCompositor.nativeSendSceneInput(WaylandCompositor.SCENE_BUTTON, 272, 1)
                                    }
                                }
                                MotionEvent.ACTION_MOVE -> {
                                    runCatching { WaylandCompositor.nativeSendPointer(1, x, y) }
                                }
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                    runCatching { WaylandCompositor.nativeSendSceneInput(WaylandCompositor.SCENE_BUTTON, 272, 0) }
                                }
                            }
                            return@setOnTouchListener true
                        }

                        if (latestInputMode.value == LinuxInputMode.DIRECT_TOUCH) {
                            val action = when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
                                MotionEvent.ACTION_MOVE -> 1
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> 2
                                MotionEvent.ACTION_CANCEL -> {
                                    runCatching { WaylandCompositor.nativeSendTouch(3, -1, 0, 0) }
                                    return@setOnTouchListener true
                                }
                                else -> return@setOnTouchListener true
                            }
                            if (event.actionMasked == MotionEvent.ACTION_DOWN) lastTouchY = event.y
                            if (action == 1) {
                                for (i in 0 until event.pointerCount) {
                                    runCatching {
                                        WaylandCompositor.nativeSendTouch(1, event.getPointerId(i), event.getX(i).toInt(), event.getY(i).toInt())
                                    }
                                }
                            } else {
                                val idx = event.actionIndex
                                runCatching {
                                    WaylandCompositor.nativeSendTouch(action, event.getPointerId(idx), event.getX(idx).toInt(), event.getY(idx).toInt())
                                }
                            }
                        } else {
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    lastX = event.x; lastY = event.y
                                    downX = event.x; downY = event.y
                                    downAt = SystemClock.uptimeMillis()
                                    moved = false; twoFingerDrag = false
                                }
                                MotionEvent.ACTION_POINTER_DOWN -> {
                                    if (event.pointerCount >= 2) twoFingerDrag = true
                                }
                                MotionEvent.ACTION_MOVE -> {
                                    val dx = event.x - lastX
                                    val dy = event.y - lastY
                                    lastX = event.x; lastY = event.y
                                    if (kotlin.math.abs(event.x - downX) > 10f || kotlin.math.abs(event.y - downY) > 10f) {
                                        moved = true
                                    }
                                    if (twoFingerDrag && event.pointerCount >= 2) {
                                        runCatching {
                                            WaylandCompositor.nativeSendSceneInput(
                                                WaylandCompositor.SCENE_WHEEL,
                                                (dy * 2.5f).toInt(),
                                                0,
                                            )
                                        }
                                    } else {
                                        runCatching { WaylandCompositor.sendPointerDelta(dx * 1.35f, dy * 1.35f) }
                                    }
                                }
                                MotionEvent.ACTION_UP -> {
                                    val quick = SystemClock.uptimeMillis() - downAt < 280L
                                    if (quick && !moved) {
                                        val btn = if (twoFingerDrag) 273 else 272
                                        runCatching {
                                            WaylandCompositor.nativeSendSceneInput(WaylandCompositor.SCENE_BUTTON, btn, 1)
                                            WaylandCompositor.nativeSendSceneInput(WaylandCompositor.SCENE_BUTTON, btn, 0)
                                        }
                                    }
                                    twoFingerDrag = false
                                }
                            }
                        }
                        true
                    }

                    surfaceView.setOnGenericMotionListener { _, event ->
                        if (!DroidDeckDesktopHost.started || !event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                            return@setOnGenericMotionListener false
                        }
                        when (event.actionMasked) {
                            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER -> {
                                runCatching { WaylandCompositor.nativeSendPointer(1, event.x.toInt(), event.y.toInt()) }
                                true
                            }
                            MotionEvent.ACTION_SCROLL -> {
                                val v = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                                if (v != 0f) {
                                    runCatching {
                                        WaylandCompositor.nativeSendSceneInput(
                                            WaylandCompositor.SCENE_WHEEL,
                                            (v * WaylandCompositor.WHEEL_STEP_UNITS).toInt(),
                                            0,
                                        )
                                    }
                                }
                                true
                            }
                            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> {
                                val down = if (event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS) 1 else 0
                                val btn = when (event.actionButton) {
                                    MotionEvent.BUTTON_SECONDARY -> 273
                                    MotionEvent.BUTTON_TERTIARY -> 274
                                    else -> 272
                                }
                                runCatching {
                                    WaylandCompositor.nativeSendSceneInput(WaylandCompositor.SCENE_BUTTON, btn, down)
                                }
                                true
                            }
                            else -> false
                        }
                    }

                    surfaceView.setOnKeyListener { _, keyCode, event ->
                        if (!DroidDeckDesktopHost.started || keyCode == KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
                        val evdev = EvdevKeys.fromKeyCode(keyCode)
                        if (evdev > 0) {
                            val state = if (event.action == KeyEvent.ACTION_DOWN) 1 else if (event.action == KeyEvent.ACTION_UP) 0 else return@setOnKeyListener true
                            runCatching { WaylandCompositor.nativeSendKeyOrdered(evdev, state) }
                            return@setOnKeyListener true
                        }
                        if (event.action == KeyEvent.ACTION_DOWN && event.unicodeChar > 0) {
                            runCatching { WaylandCompositor.textInputCommit(String(Character.toChars(event.unicodeChar))) }
                            return@setOnKeyListener true
                        }
                        false
                    }

                    container.addView(imeBridge)
                    container.addView(surfaceView, FrameLayout.LayoutParams(-1, -1))
                    container
                },
                update = {
                    if (DroidDeckDesktopHost.started) {
                        runCatching {
                            WaylandCompositor.nativeSetCursorComposite(inputMode == LinuxInputMode.TRACKPAD)
                        }
                    }
                },
            )
        }

        // Minimal automatic first-run provisioning overlay.
        if (!linuxStatus.rootfsInstalled || installProgress.isRunning) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                modifier = Modifier.align(Alignment.Center).padding(28.dp),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LoadingIndicator(modifier = Modifier.size(40.dp))
                    Text(
                        text = installProgress.stage.ifBlank { "DroidDeck Linux 環境を自動準備中…" },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (installProgress.percent >= 0) {
                        LinearProgressIndicator(
                            progress = { installProgress.percent / 100f },
                            modifier = Modifier.fillMaxWidth(0.75f),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(0.75f))
                    }
                    installProgress.error?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        } else if (!hasFirstFrame) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.Black.copy(alpha = 0.78f),
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (bootError == null) {
                        LoadingIndicator(modifier = Modifier.size(32.dp))
                        Text(
                            bootStatus,
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            bootError.orEmpty(),
                            color = Color(0xFFFFB4AB),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            maxLines = 12,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Button(onClick = {
                            DroidDeckDesktopHost.guestProcess?.destroyForcibly()
                            DroidDeckDesktopHost.guestProcess = null
                            bootError = null
                            retryToken++
                        }) {
                            Text("再試行")
                        }
                    }
                }
            }
        }

        // Only a minimal floating sidebar toggle when the sidebar is closed (fullscreen Linux view).
        if (showMenuButton) {
            FilledIconButton(
                onClick = onOpenSidebar,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .size(36.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = Color.Black.copy(alpha = 0.35f),
                    contentColor = Color.White.copy(alpha = 0.85f),
                ),
            ) {
                Icon(Icons.Rounded.Menu, contentDescription = "サイドバーを開く", modifier = Modifier.size(18.dp))
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { WaylandCompositor.setTextInputListener(null) }
        }
    }
}

private fun readLogTail(file: File, maxLines: Int = 8): String = runCatching {
    if (!file.isFile || file.length() == 0L) return ""
    file.readLines().takeLast(maxLines).joinToString("\n").take(900)
}.getOrDefault("")
