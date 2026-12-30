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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.droiddeck.launcher.input.EvdevKeys
import com.droiddeck.launcher.wayland.WaylandCompositor
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeStatus
import io.github.tokumeiesu.expressllama.data.LinuxInputMode
import io.github.tokumeiesu.expressllama.linux.DroidDeckDriverManager
import io.github.tokumeiesu.expressllama.linux.DroidDeckDriverPair
import io.github.tokumeiesu.expressllama.linux.LinuxInstallProgress
import io.github.tokumeiesu.expressllama.linux.TurnipDriverInfo
import io.github.tokumeiesu.expressllama.linux.TurnipDriverInstaller
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import io.github.tokumeiesu.expressllama.ui.i18n.LocalStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

internal fun mapViewToWaylandInput(x: Float, y: Float, viewW: Int, viewH: Int): Pair<Int, Int> {
    if (viewW <= 0 || viewH <= 0) return x.toInt() to y.toInt()
    val nx = ((x / viewW.toFloat()) * 1920f).toInt().coerceIn(0, 1920)
    val ny = ((y / viewH.toFloat()) * 1080f).toInt().coerceIn(0, 1080)
    return nx to ny
}

internal data class LinuxBootState(
    val status: String = "Initializing DroidDeck Wayland compositor…",
    val elapsedSec: Int = 0,
    val error: String? = null,
    val hasFirstFrame: Boolean = false,
)

/**
 * Faithful port of DroidDeck's `CompositorHost.kt` (GPL-3.0-or-later):
 * - Runs the native Wayland compositor's display-priority vsync thread (`nativeStartVsync()` on API 33+,
 *   with `Choreographer.postVsyncCallback` / `nativeFrameTimeline` + `nativeVsync` fallback).
 * - Configures pacing & output dimensions before `nativeStartWithSurface()`.
 * - Keeps the compositor thread alive across sidebar screen switches and cleanly pauses vsync on detach.
 */
internal object DroidDeckDesktopHost {
    @Volatile var started: Boolean = false
    @Volatile var startedDriverId: String? = null
    @Volatile var compositorSocketReady: Boolean = false
    @Volatile var guestProcess: Process? = null
    @Volatile var activeDriver: TurnipDriverInfo? = null
    @Volatile var activeDriverPair: DroidDeckDriverPair? = null
    @Volatile var firstFrameSeen: Boolean = false
    @Volatile var lastSurfaceWidth: Int = 1280
    @Volatile var lastSurfaceHeight: Int = 720
    @Volatile var vsyncRunning: Boolean = false
    @Volatile var vsyncGeneration: Int = 0
    @Volatile var attachedSurface: Surface? = null
    @Volatile var lastGuestLogLines: List<String> = emptyList()

    // Process-wide persistent boot scope so switching tabs NEVER resets elapsed seconds or cancels boot!
    private val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var bootJob: Job? = null
    private val _bootState = MutableStateFlow(LinuxBootState())
    val bootState: StateFlow<LinuxBootState> = _bootState.asStateFlow()

    fun markFirstFrame() {
        firstFrameSeen = true
        _bootState.update { it.copy(hasFirstFrame = true, error = null) }
    }

    /**
     * Step 1 (DroidDeck parity): resolve & install the latest hardware-matched Android+Linux
     * driver pair BEFORE calling `nativeStartWithSurface` so the Wayland compositor and the
     * KWin/Zink guest never run mismatched Turnip versions on frame 0!
     */
    suspend fun ensureDriverPairReady(
        context: Context,
        gpuName: String,
    ): DroidDeckDriverPair? {
        activeDriverPair?.let { return it }
        val pair = DroidDeckDriverManager.ensureLatestInstalled(
            context = context.applicationContext,
            gpuName = gpuName,
            onStatus = { msg ->
                _bootState.update { it.copy(status = msg) }
            },
        )
        activeDriverPair = pair
        return pair
    }

    @Synchronized
    fun ensureBooting(
        context: Context,
        linuxStatus: LinuxRuntimeStatus,
        gpuName: String,
        rtDir: File,
        sharedDir: File,
        launchGuest: (driverId: String, linuxIcdPath: String?, width: Int, height: Int, onLog: (String) -> Unit) -> Process?,
    ) {
        if (firstFrameSeen) return
        if (!linuxStatus.rootfsInstalled || !linuxStatus.prootReady || !linuxStatus.waylandReady) return
        if (bootJob?.isActive == true) return
        val existingError = _bootState.value.error
        if (existingError != null && guestProcess?.isAlive != true) return

        bootJob = hostScope.launch {
            _bootState.update { it.copy(error = null) }
            val socketFile = File(rtDir, "wayland-0")
            val startedAtMs = SystemClock.elapsedRealtime()
            fun elapsed() = ((SystemClock.elapsedRealtime() - startedAtMs) / 1000L).toInt()

            while (SystemClock.elapsedRealtime() - startedAtMs < 20_000L) {
                val fault = runCatching { WaylandCompositor.compositorFault() }.getOrDefault("")
                if (fault.isNotBlank()) {
                    _bootState.update { it.copy(error = "Compositor error: $fault", elapsedSec = elapsed()) }
                    return@launch
                }
                if (started && socketFile.exists()) {
                    compositorSocketReady = true
                    break
                }
                _bootState.update {
                    it.copy(
                        elapsedSec = elapsed(),
                        status = if (!started) {
                            "Waiting for Wayland compositor… (${elapsed()}s)"
                        } else {
                            "Preparing wayland-0 socket… (${elapsed()}s)"
                        },
                    )
                }
                delay(200)
            }

            if (!socketFile.exists()) {
                val logTail = readLogTail(File(sharedDir, "wayland.log"))
                _bootState.update {
                    it.copy(
                        elapsedSec = elapsed(),
                        error = buildString {
                            appendLine("Wayland socket (wayland-0) was not created.")
                            if (logTail.isNotBlank()) append(logTail)
                        }.trim(),
                    )
                }
                return@launch
            }

            if (guestProcess?.isAlive != true) {
                clearGuestLogs()
                val pair = activeDriverPair ?: DroidDeckDriverManager.ensureLatestInstalled(
                    context = context.applicationContext,
                    gpuName = gpuName,
                    onStatus = { msg ->
                        _bootState.update { it.copy(status = "$msg (${elapsed()}s)", elapsedSec = elapsed()) }
                    },
                )
                activeDriverPair = pair
                // Verbatim DroidDeck SessionService.kt:1488: tell compositor whether the Linux Vulkan driver
                // renders directly into Android display buffers before the guest connects!
                runCatching {
                    WaylandCompositor.nativeSetDisplayBufferDriver(pair?.rendersToDisplayBuffers == true)
                }
                _bootState.update {
                    it.copy(
                        status = "Starting KDE Plasma desktop (${pair?.versionTag ?: "system"})… (${elapsed()}s)",
                        elapsedSec = elapsed(),
                    )
                }
                val proc = launchGuest(
                    pair?.id ?: activeDriver?.id ?: "system",
                    pair?.linuxIcdPath,
                    lastSurfaceWidth,
                    lastSurfaceHeight,
                ) { line ->
                    appendGuestLog(line)
                }
                guestProcess = proc
                if (proc == null) {
                    _bootState.update {
                        it.copy(
                            elapsedSec = elapsed(),
                            error = "Failed to start PRoot guest process (${linuxStatus.statusDetail}).",
                        )
                    }
                    return@launch
                }
            }

            while (!firstFrameSeen) {
                if (firstFrameSeen) break
                val fault = runCatching { WaylandCompositor.compositorFault() }.getOrDefault("")
                if (fault.isNotBlank()) {
                    _bootState.update { it.copy(error = "Compositor error: $fault", elapsedSec = elapsed()) }
                    return@launch
                }
                val proc = guestProcess
                if (proc != null && !proc.isAlive) {
                    val exit = runCatching { proc.exitValue() }.getOrDefault(-1)
                    val desktopTail = readLogTail(File(sharedDir, "desktop.log"), maxLines = 16)
                    val sessionTail = readLogTail(File(sharedDir, "session.log"), maxLines = 10)
                    val memTail = lastGuestLogLines.joinToString("\n")
                    _bootState.update {
                        it.copy(
                            elapsedSec = elapsed(),
                            error = buildString {
                                appendLine("Desktop exited (code=$exit)")
                                val tail = listOf(desktopTail, sessionTail).filter { s -> s.isNotBlank() }.joinToString("\n---\n")
                                    .ifBlank { memTail }
                                if (tail.isNotBlank()) append(tail)
                            }.trim(),
                        )
                    }
                    return@launch
                }
                val sec = elapsed()
                // Safeguard: if Plasma has already reported live on wayland-0 for >=25s without a compositor fault,
                // dismiss the lingering boot overlay even if the first-frame callback raced before listener attach.
                if (sec >= 25 && fault.isBlank() && proc?.isAlive == true) {
                    val desktopLog = readLogTail(File(sharedDir, "desktop.log"), maxLines = 24)
                    if (desktopLog.contains("Plasma on wayland-0")) {
                        markFirstFrame()
                        break
                    }
                }
                val latest = lastGuestLogLines.lastOrNull()
                if (firstFrameSeen) break
                _bootState.update { cur ->
                    if (cur.hasFirstFrame || firstFrameSeen) cur
                    else cur.copy(
                        elapsedSec = sec,
                        status = if (latest != null) {
                            "Starting (${sec}s): $latest"
                        } else {
                            "Starting DroidDeck Linux desktop… (${sec}s)"
                        },
                    )
                }
                delay(1000)
            }
        }
    }

    @Synchronized
    fun stopGuestAndReleaseRam(onKillTree: () -> Unit = {}) {
        bootJob?.cancel()
        bootJob = null
        val proc = guestProcess
        guestProcess = null
        if (proc != null) {
            runCatching { proc.destroy() }
            runCatching { proc.destroyForcibly() }
        }
        runCatching { onKillTree() }
        firstFrameSeen = false
        clearGuestLogs()
        pauseVsync()
        if (started) {
            runCatching {
                WaylandCompositor.nativeResetFirstFrame()
                WaylandCompositor.nativeSetTickRate(0f)
                WaylandCompositor.nativeSetSurface(null)
            }
        }
        attachedSurface = null
        System.gc()
        _bootState.value = LinuxBootState(status = "")
    }

    @Synchronized
    fun restartBoot(
        context: Context,
        linuxStatus: LinuxRuntimeStatus,
        gpuName: String,
        rtDir: File,
        sharedDir: File,
        launchGuest: (driverId: String, linuxIcdPath: String?, width: Int, height: Int, onLog: (String) -> Unit) -> Process?,
    ) {
        bootJob?.cancel()
        bootJob = null
        guestProcess?.destroyForcibly()
        guestProcess = null
        firstFrameSeen = false
        runCatching { WaylandCompositor.nativeResetFirstFrame() }
        clearGuestLogs()
        _bootState.value = LinuxBootState()
        ensureBooting(context, linuxStatus, gpuName, rtDir, sharedDir, launchGuest)
    }

    fun combinedLogDump(sharedDir: File): String = buildString {
        appendLine("=== ExpressLlama DroidDeck Linux Logs ===")
        appendLine("started=$started socketReady=$compositorSocketReady firstFrame=$firstFrameSeen driver=${activeDriver?.id ?: "system"}")
        appendLine("size=${lastSurfaceWidth}x$lastSurfaceHeight")
        _bootState.value.error?.let {
            appendLine("--- bootError ---")
            appendLine(it)
        }
        listOf("audio.log", "clipboard.log", "desktop.log", "desktop-console.log", "session.log", "wayland.log").forEach { name ->
            val tail = readLogTail(File(sharedDir, name), maxLines = 60)
            if (tail.isNotBlank()) {
                appendLine("--- $name ---")
                appendLine(tail)
            }
        }
        if (lastGuestLogLines.isNotEmpty()) {
            appendLine("--- memory tail ---")
            appendLine(lastGuestLogLines.joinToString("\n"))
        }
    }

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
            // Match DroidDeck SessionPrefs defaults: renderOnCommit=true & UBWC enabled for Adreno.
            WaylandCompositor.nativeSetRenderOnCommit(true)
            WaylandCompositor.nativeSetUbwc(true)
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
                startedDriverId = driver?.id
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
private class DroidDeckImeBridge(
    context: Context,
    private val runtimeDir: File,
) : View(context) {
    private val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private val sendExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "dd-ime-send").apply { isDaemon = true }
    }
    var shown: Boolean = false
        private set

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        visibility = VISIBLE
        layoutParams = FrameLayout.LayoutParams(1, 1)
    }

    /**
     * Faithful port of DroidDeck's `SessionTextInput` delivery pipeline:
     * 1) Sends UTF-8 text to `droiddeck-text-input`'s `text-input.sock`, which tries KWin
     *    `zwp_input_method_v1` (`ime-text.sock`) first and automatically falls back to
     *    X11 `XTest` / `xclip` Ctrl+V for Xwayland apps (Firefox X11, GIMP, Electron, etc.).
     * 2) Falls back to `ime-text.sock` directly if `text-input.sock` is not listening.
     * 3) Falls back to outer `WaylandCompositor.textInputCommit` as last resort.
     */
    private fun sendTextToSocket(sockFile: File, utf8: ByteArray, timeoutMs: Int): Boolean {
        if (!sockFile.exists()) return false
        return runCatching {
            android.net.LocalSocket().use { sock ->
                sock.connect(
                    android.net.LocalSocketAddress(
                        sockFile.absolutePath,
                        android.net.LocalSocketAddress.Namespace.FILESYSTEM,
                    ),
                )
                sock.soTimeout = timeoutMs
                val out = sock.outputStream
                val header = byteArrayOf(
                    ((utf8.size ushr 24) and 0xFF).toByte(),
                    ((utf8.size ushr 16) and 0xFF).toByte(),
                    ((utf8.size ushr 8) and 0xFF).toByte(),
                    (utf8.size and 0xFF).toByte(),
                )
                out.write(header)
                out.write(utf8)
                out.flush()
                val ack = sock.inputStream.read()
                ack == 1
            }
        }.getOrDefault(false)
    }

    private fun sendTextToGuest(text: String) {
        if (text.isEmpty()) return
        sendExecutor.execute {
            val controls = mapOf('\n' to 28, '\r' to 28, '\b' to 14, '\t' to 15, '\u007F' to 111)
            val chunk = StringBuilder()
            fun flushChunk() {
                if (chunk.isEmpty()) return
                val payloadStr = chunk.toString()
                chunk.setLength(0)
                val utf8 = payloadStr.toByteArray(Charsets.UTF_8)
                if (utf8.isEmpty() || utf8.size > 65536) return
                val delivered = sendTextToSocket(File(runtimeDir, "text-input.sock"), utf8, 3000) ||
                    sendTextToSocket(File(runtimeDir, "ime-text.sock"), utf8, 1200)
                if (!delivered) {
                    runCatching { WaylandCompositor.textInputCommit(payloadStr) }
                }
            }
            for (ch in text) {
                val evdev = controls[ch]
                if (evdev != null) {
                    flushChunk()
                    runCatching {
                        WaylandCompositor.nativeSendKeyOrdered(evdev, 1)
                        WaylandCompositor.nativeSendKeyOrdered(evdev, 0)
                    }
                } else {
                    chunk.append(ch)
                }
            }
            flushChunk()
        }
    }

    fun toggle() {
        if (shown) hide() else show()
    }

    override fun onCheckIsTextEditor(): Boolean = shown

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!shown) return null
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return object : BaseInputConnection(this, false) {
            // Keep composing text local (faithful to DroidDeck KeyboardHost.kt) so Gboard/Japanese
            // IME commits cleanly via droiddeck-ime's ime-text.sock instead of sending preedit
            // to the outer Wayland compositor that has no active text-input client.
            private var composingText = ""

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                composingText = ""
                if (!text.isNullOrEmpty()) sendTextToGuest(text.toString())
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                composingText = text?.toString().orEmpty()
                return true
            }

            override fun finishComposingText(): Boolean {
                val pending = composingText
                composingText = ""
                if (pending.isNotEmpty()) sendTextToGuest(pending)
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0) {
                    sendExecutor.execute {
                        repeat(beforeLength.coerceAtMost(32)) {
                            runCatching {
                                WaylandCompositor.nativeSendKeyOrdered(14, 1)
                                WaylandCompositor.nativeSendKeyOrdered(14, 0)
                            }
                        }
                    }
                }
                if (afterLength > 0) {
                    sendExecutor.execute {
                        repeat(afterLength.coerceAtMost(32)) {
                            runCatching {
                                WaylandCompositor.nativeSendKeyOrdered(111, 1)
                                WaylandCompositor.nativeSendKeyOrdered(111, 0)
                            }
                        }
                    }
                }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                val evdev = EvdevKeys.fromKeyCode(event.keyCode)
                if (evdev > 0) {
                    val state = if (event.action == KeyEvent.ACTION_DOWN) 1 else if (event.action == KeyEvent.ACTION_UP) 0 else return true
                    sendExecutor.execute {
                        runCatching { WaylandCompositor.nativeSendKeyOrdered(evdev, state) }
                    }
                    return true
                }
                if (event.action == KeyEvent.ACTION_DOWN && event.unicodeChar > 0) {
                    sendTextToGuest(String(Character.toChars(event.unicodeChar)))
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
            val ok = imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
            if (!ok) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching { windowInsetsController?.show(WindowInsets.Type.ime()) }
                }
                postDelayed({
                    if (shown) {
                        requestFocus()
                        imm.restartInput(this)
                        val retryOk = imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
                        if (!retryOk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            runCatching { windowInsetsController?.show(WindowInsets.Type.ime()) }
                        }
                    }
                }, 80L)
            }
        }
    }

    fun hide() {
        post {
            shown = false
            imm.hideSoftInputFromWindow(windowToken, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { windowInsetsController?.hide(WindowInsets.Type.ime()) }
            }
            isFocusable = false
            isFocusableInTouchMode = false
            clearFocus()
        }
    }

    fun release() {
        sendExecutor.shutdownNow()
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
    linuxEnabled: Boolean,
    linuxStatus: LinuxRuntimeStatus,
    installProgress: LinuxInstallProgress,
    inputMode: LinuxInputMode,
    showMenuButton: Boolean,
    onOpenSidebar: () -> Unit,
    viewModel: MainViewModel,
) {
    val ctx = LocalContext.current
    val strings = LocalStrings.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val bootState by DroidDeckDesktopHost.bootState.collectAsState()
    val hasFirstFrame = bootState.hasFirstFrame || DroidDeckDesktopHost.firstFrameSeen
    val bootStatus = bootState.status
    val bootError = bootState.error
    var lastTouchMs by remember { mutableStateOf(0L) }
    var lastTouchY by remember { mutableStateOf(0f) }
    var activeImeBridge by remember { mutableStateOf<DroidDeckImeBridge?>(null) }

    if (!linuxEnabled) {
        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.align(Alignment.Center).padding(28.dp),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(strings["linux.off_title"], style = MaterialTheme.typography.titleMedium)
                    Text(
                        strings["linux.off_desc"],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = { viewModel.setLinuxEnabled(true) }) {
                        Text(strings["linux.turn_on"])
                    }
                }
            }
            if (showMenuButton) {
                FilledIconButton(
                    onClick = onOpenSidebar,
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp).size(36.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Icon(Icons.Rounded.Menu, contentDescription = strings["nav.open_sidebar"], modifier = Modifier.size(18.dp))
                }
            }
        }
        return
    }

    // Automatically install Ubuntu 26.04 LTS + Kubuntu Plasma desktop on first visit (zero buttons).
    LaunchedEffect(linuxEnabled, linuxStatus.rootfsInstalled, linuxStatus.desktopInstalled, installProgress.isRunning) {
        if ((!linuxStatus.rootfsInstalled || !linuxStatus.desktopInstalled) &&
            !installProgress.isRunning &&
            installProgress.error == null
        ) {
            viewModel.installEmbeddedLinuxDesktop(includeDesktopPack = true)
        }
    }

    // Resolve the matched DroidDeck driver pair FIRST so SurfaceView starts the compositor
    // with the exact same Turnip build that the KWin/Zink Linux guest loads!
    var resolvedPair by remember { mutableStateOf(DroidDeckDesktopHost.activeDriverPair) }
    var driverPrepDone by remember { mutableStateOf(DroidDeckDesktopHost.activeDriverPair != null || DroidDeckDesktopHost.started) }
    LaunchedEffect(linuxEnabled, linuxStatus.rootfsInstalled, linuxStatus.desktopInstalled, linuxStatus.prootReady, linuxStatus.waylandReady) {
        if (linuxEnabled) {
            runCatching { io.github.tokumeiesu.expressllama.linux.DroidDeckSessionClipboard.refresh(changed = false) }
        }
        if (linuxStatus.rootfsInstalled && linuxStatus.prootReady && linuxStatus.waylandReady) {
            if (!driverPrepDone) {
                resolvedPair = DroidDeckDesktopHost.ensureDriverPairReady(ctx, viewModel.hardware.value.gpuName)
                driverPrepDone = true
            }
            DroidDeckDesktopHost.ensureBooting(
                context = ctx,
                linuxStatus = linuxStatus,
                gpuName = viewModel.hardware.value.gpuName,
                rtDir = viewModel.linuxGuestRuntimeDir(),
                sharedDir = viewModel.sharedLinuxDir(),
                launchGuest = { driverId, linuxIcdPath, w, h, onLog ->
                    viewModel.startLinuxDesktopProcess(driverId, w, h, linuxIcdPath, onLog)
                },
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (linuxStatus.waylandReady && linuxStatus.rootfsInstalled && driverPrepDone) {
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
                    val rtDir = viewModel.linuxGuestRuntimeDir()
                    val imeBridge = DroidDeckImeBridge(viewCtx, rtDir).also { activeImeBridge = it }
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
                            DroidDeckDesktopHost.markFirstFrame()
                        }
                        WaylandCompositor.setTextInputListener { enabled, _, _, _, _, _ ->
                            val tappedRecently = lastTouchMs > 0L && (SystemClock.uptimeMillis() - lastTouchMs < 15_000L)
                            val cfg = viewCtx.resources.configuration
                            val hasHardKeyboard = cfg.keyboard == Configuration.KEYBOARD_QWERTY &&
                                cfg.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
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
                            val pair = resolvedPair ?: DroidDeckDesktopHost.activeDriverPair ?: DroidDeckDriverManager.currentInstalled(viewCtx)
                            val driver = if (pair?.androidDriverDir != null && pair.androidLibraryName != null) {
                                TurnipDriverInfo(pair.id, pair.androidDriverDir, pair.androidLibraryName)
                            } else {
                                DroidDeckDesktopHost.activeDriver ?: TurnipDriverInstaller.ensureInstalled(viewCtx).also {
                                    DroidDeckDesktopHost.activeDriver = it
                                }
                            }
                            runCatching {
                                WaylandCompositor.nativeSetDisplayBufferDriver(pair?.rendersToDisplayBuffers == true)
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
                            lastTouchY = event.y
                        }
                        val isMouse = event.isFromSource(InputDevice.SOURCE_MOUSE) ||
                            event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
                        val viewW = surfaceView.width.takeIf { it > 0 } ?: DroidDeckDesktopHost.lastSurfaceWidth
                        val viewH = surfaceView.height.takeIf { it > 0 } ?: DroidDeckDesktopHost.lastSurfaceHeight
                        if (isMouse) {
                            val (nx, ny) = mapViewToWaylandInput(event.x, event.y, viewW, viewH)
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    runCatching {
                                        WaylandCompositor.nativeSendPointer(1, nx, ny)
                                        WaylandCompositor.nativeSendSceneInput(WaylandCompositor.SCENE_BUTTON, 272, 1)
                                    }
                                }
                                MotionEvent.ACTION_MOVE -> {
                                    runCatching { WaylandCompositor.nativeSendPointer(1, nx, ny) }
                                }
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                    runCatching { WaylandCompositor.nativeSendSceneInput(WaylandCompositor.SCENE_BUTTON, 272, 0) }
                                }
                            }
                            return@setOnTouchListener true
                        }

                        if (latestInputMode.value == LinuxInputMode.DIRECT_TOUCH) {
                            // 3-finger tap toggles the Android soft keyboard anytime (DroidDeck BottomDesktopPanel parity).
                            if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount == 3) {
                                runCatching { WaylandCompositor.nativeSendTouch(3, -1, 0, 0) }
                                imeBridge.toggle()
                                return@setOnTouchListener true
                            }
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
                                    val (nx, ny) = mapViewToWaylandInput(event.getX(i), event.getY(i), viewW, viewH)
                                    runCatching {
                                        WaylandCompositor.nativeSendTouch(1, event.getPointerId(i), nx, ny)
                                    }
                                }
                            } else {
                                val idx = event.actionIndex
                                val (nx, ny) = mapViewToWaylandInput(event.getX(idx), event.getY(idx), viewW, viewH)
                                runCatching {
                                    WaylandCompositor.nativeSendTouch(action, event.getPointerId(idx), nx, ny)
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
                                    if (event.pointerCount == 3) {
                                        twoFingerDrag = false
                                        imeBridge.toggle()
                                        return@setOnTouchListener true
                                    }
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
                                val viewW = surfaceView.width.takeIf { it > 0 } ?: DroidDeckDesktopHost.lastSurfaceWidth
                                val viewH = surfaceView.height.takeIf { it > 0 } ?: DroidDeckDesktopHost.lastSurfaceHeight
                                val (nx, ny) = mapViewToWaylandInput(event.x, event.y, viewW, viewH)
                                runCatching { WaylandCompositor.nativeSendPointer(1, nx, ny) }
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
                        text = installProgress.stage.ifBlank { strings["linux.preparing"] },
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
                    installProgress.error?.let { errText ->
                        Text(errText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                clipboard.setText(AnnotatedString(errText))
                                viewModel.notify(strings["linux.error_copied"])
                            }) {
                                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings["common.copy"])
                            }
                            Button(onClick = {
                                viewModel.installEmbeddedLinuxDesktop(includeDesktopPack = true)
                            }) {
                                Text(strings["common.retry"])
                            }
                        }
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
                            bootStatus.ifBlank { strings["linux.booting"] },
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                clipboard.setText(AnnotatedString(DroidDeckDesktopHost.combinedLogDump(viewModel.sharedLinuxDir())))
                                viewModel.notify(strings["linux.log_copied"])
                            }) {
                                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings["linux.copy_log"])
                            }
                            Button(onClick = {
                                DroidDeckDesktopHost.restartBoot(
                                    context = ctx,
                                    linuxStatus = linuxStatus,
                                    gpuName = viewModel.hardware.value.gpuName,
                                    rtDir = viewModel.linuxGuestRuntimeDir(),
                                    sharedDir = viewModel.sharedLinuxDir(),
                                    launchGuest = { driverId, linuxIcdPath, w, h, onLog ->
                                        viewModel.startLinuxDesktopProcess(driverId, w, h, linuxIcdPath, onLog)
                                    },
                                )
                            }) {
                                Text(strings["common.retry"])
                            }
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
                Icon(Icons.Rounded.Menu, contentDescription = strings["nav.open_sidebar"], modifier = Modifier.size(18.dp))
            }
        }
    }

    // Watch droiddeck-ime's `ime.json` report (exact port of DroidDeck AgentGuest.kt / BottomDesktop.kt)
    // so Android's soft keyboard opens/closes automatically whenever a guest text field focuses inside KWin.
    DisposableEffect(linuxEnabled, linuxStatus.rootfsInstalled, activeImeBridge) {
        val bridge = activeImeBridge
        val agentDir = File(viewModel.linuxGuestRuntimeDir(), "agent").apply { mkdirs() }
        val mainHandler = Handler(android.os.Looper.getMainLooper())
        fun applyImeSnapshot(file: File) {
            val focused = runCatching {
                org.json.JSONObject(file.readText()).optBoolean("textField")
            }.getOrNull() ?: return
            mainHandler.post {
                val b = activeImeBridge ?: return@post
                val cfg = ctx.resources.configuration
                val hasHardKeyboard = cfg.keyboard == Configuration.KEYBOARD_QWERTY &&
                    cfg.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
                val tappedRecently = lastTouchMs > 0L && (SystemClock.uptimeMillis() - lastTouchMs < 15_000L)
                if (focused && !hasHardKeyboard && (tappedRecently || b.shown)) {
                    b.show()
                } else if (!focused && b.shown) {
                    b.hide()
                }
            }
        }
        @Suppress("DEPRECATION")
        val imeObserver = object : android.os.FileObserver(
            agentDir.absolutePath,
            android.os.FileObserver.MOVED_TO or android.os.FileObserver.CLOSE_WRITE,
        ) {
            override fun onEvent(event: Int, path: String?) {
                if (path != "ime.json") return
                applyImeSnapshot(File(agentDir, path))
            }
        }.apply {
            if (bridge != null && linuxEnabled && linuxStatus.rootfsInstalled) {
                startWatching()
                File(agentDir, "ime.json").takeIf { it.isFile }?.let(::applyImeSnapshot)
            }
        }
        onDispose {
            runCatching { imeObserver.stopWatching() }
            runCatching { WaylandCompositor.setTextInputListener(null) }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activeImeBridge?.release()
            activeImeBridge = null
        }
    }
}

private fun readLogTail(file: File, maxLines: Int = 8): String = runCatching {
    if (!file.isFile || file.length() == 0L) return ""
    file.readLines().takeLast(maxLines).joinToString("\n").take(900)
}.getOrDefault("")
