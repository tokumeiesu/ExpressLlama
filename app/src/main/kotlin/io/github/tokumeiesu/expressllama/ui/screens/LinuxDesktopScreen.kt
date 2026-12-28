package io.github.tokumeiesu.expressllama.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import java.io.File

/**
 * Process-wide host state for DroidDeck's native Wayland compositor thread.
 * Switching sidebar screens reattaches the Surface cleanly without double-starting.
 */
private object DroidDeckDesktopHost {
    @Volatile var started: Boolean = false
    @Volatile var guestProcess: Process? = null
    @Volatile var activeDriver: TurnipDriverInfo? = null
    @Volatile var firstFrameSeen: Boolean = false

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
 * opening 「Linux」 in the sidebar immediately provisions (if first run) and renders the
 * hardware-accelerated Turnip/Zink Kubuntu Plasma desktop directly.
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

    // Automatically boot DroidDeck guest desktop session once rootfs is ready.
    LaunchedEffect(linuxStatus.rootfsInstalled, linuxStatus.prootReady, linuxStatus.waylandReady) {
        if (linuxStatus.rootfsInstalled && linuxStatus.prootReady && linuxStatus.waylandReady &&
            DroidDeckDesktopHost.guestProcess?.isAlive != true
        ) {
            val driver = DroidDeckDesktopHost.activeDriver ?: TurnipDriverInstaller.ensureInstalled(ctx).also {
                DroidDeckDesktopHost.activeDriver = it
            }
            DroidDeckDesktopHost.guestProcess = viewModel.startLinuxDesktopProcess(driver?.id ?: "system") {}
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
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            panForIme()
                        }
                        v.onApplyWindowInsets(insets)
                    }

                    // Bind Wayland text-input-unstable-v3 directly to Android IME show/hide.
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
                        WaylandCompositor.setTextInputFallbackListener { text, token ->
                            if (text.isNotEmpty()) runCatching { WaylandCompositor.textInputCommit(text) }
                            true
                        }
                    }

                    surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            val rtDir = viewModel.linuxGuestRuntimeDir()
                            DroidDeckDesktopHost.ensureKeymap(viewCtx, rtDir)
                            val logPath = File(viewModel.sharedLinuxDir(), "wayland.log")
                            val driver = DroidDeckDesktopHost.activeDriver ?: TurnipDriverInstaller.ensureInstalled(viewCtx).also {
                                DroidDeckDesktopHost.activeDriver = it
                            }
                            runCatching {
                                if (!DroidDeckDesktopHost.started) {
                                    WaylandCompositor.setSessionLogFile(logPath)
                                    runCatching { android.system.Os.setenv("DD_WAYLAND_LOG", logPath.absolutePath, true) }
                                    WaylandCompositor.nativeSetScaleMode(0, 0)
                                    WaylandCompositor.nativeStartWithSurface(
                                        holder.surface,
                                        rtDir.absolutePath,
                                        driver?.driverPath,
                                        driver?.libraryName,
                                        viewCtx.applicationInfo.nativeLibraryDir,
                                        true,
                                    )
                                    DroidDeckDesktopHost.started = true
                                } else {
                                    WaylandCompositor.nativeSetSurface(holder.surface)
                                }
                                WaylandCompositor.nativeSetCursorComposite(latestInputMode.value == LinuxInputMode.TRACKPAD)
                            }
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            if (width > 0 && height > 0) {
                                fullH = height
                                if (DroidDeckDesktopHost.started) {
                                    runCatching {
                                        WaylandCompositor.nativeSetOutputSize(width, height)
                                        WaylandCompositor.nativeResizeOutput(width, height)
                                    }
                                }
                            }
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            if (DroidDeckDesktopHost.started) {
                                runCatching { WaylandCompositor.nativeSetSurface(null) }
                            }
                        }
                    })

                    // Touch input (Direct Touch default, Trackpad selectable in Settings) + Mouse button support.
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
                            // Trackpad mode: relative deltas + tap click + 2-finger scroll/right-click.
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
                                        val btn = if (twoFingerDrag) 273 else 272 // BTN_RIGHT / BTN_LEFT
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

                    // Hardware mouse hover, scroll wheel, and secondary/middle buttons.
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
                                    MotionEvent.BUTTON_SECONDARY -> 273 // BTN_RIGHT
                                    MotionEvent.BUTTON_TERTIARY -> 274  // BTN_MIDDLE
                                    else -> 272                         // BTN_LEFT
                                }
                                runCatching {
                                    WaylandCompositor.nativeSendSceneInput(WaylandCompositor.SCENE_BUTTON, btn, down)
                                }
                                true
                            }
                            else -> false
                        }
                    }

                    // Hardware keyboard passthrough using DroidDeck's exact EvdevKeys table.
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

        // Minimal automatic first-run provisioning overlay (no buttons/tabs).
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
                color = Color.Black.copy(alpha = 0.72f),
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LoadingIndicator(modifier = Modifier.size(32.dp))
                    Text(
                        "DroidDeck Linux デスクトップを起動中…",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                    )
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
