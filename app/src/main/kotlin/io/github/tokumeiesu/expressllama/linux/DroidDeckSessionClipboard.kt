package io.github.tokumeiesu.expressllama.linux

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.system.Os
import android.util.Log
import com.droiddeck.launcher.wayland.WaylandCompositor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Verbatim port of DroidDeck's `SessionClipboard.kt` + `GuestClipboardTextReader.kt` (GPL-3.0-or-later):
 * synchronizes Android clipboard text with both native Wayland clients (`WaylandCompositor`) and
 * Xwayland / KDE Plasma Klipper (`droiddeck-desktop-clipboard` via `DD_ANDROID_CLIPBOARD` and
 * `DD_GUEST_CLIPBOARD` queue files).
 */
object DroidDeckSessionClipboard {
    private const val TAG = "DDSessionClipboard"
    private const val MAX_CHARACTERS = 262144
    private const val MAX_BYTES = MAX_CHARACTERS * 4
    private const val SESSION_DIR = "active"

    private val handler = Handler(Looper.getMainLooper())
    private val lock = Any()

    @Volatile private var active = false
    private var appContext: Context? = null
    private var clipboard: ClipboardManager? = null
    private var hostFile: File? = null
    private var guestFileRef: File? = null
    private var guestObserver: FileObserver? = null
    private var guestExecutor: ExecutorService? = null
    private var shared: String? = null
    private var echo: String? = null
    private var guestWrite: String? = null
    private var published = false
    private var lastSelectionText: String? = null
    private var lastSelectionTimestamp: Long? = null
    @Volatile private var generation = 0L

    private val androidListener = ClipboardManager.OnPrimaryClipChangedListener {
        handler.post { refresh(changed = true) }
    }

    private val guestWaylandListener = object : WaylandCompositor.ClipboardListener {
        override fun onGuestClipboardText(text: String) {
            handler.post {
                if (active && WaylandCompositor.isClipboardListener(this)) {
                    applyGuestText(text)
                }
            }
        }
    }

    fun androidFile(context: Context): File =
        File(context.applicationContext.filesDir, "session/android-clipboard")

    fun guestFile(context: Context): File =
        File(context.applicationContext.filesDir, "session/guest-clipboard/$SESSION_DIR/text")

    @Synchronized
    fun start(context: Context) {
        val app = context.applicationContext
        if (active) {
            refresh(changed = false)
            return
        }
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        appContext = app
        clipboard = cm
        hostFile = androidFile(app)
        val gFile = guestFile(app)
        guestFileRef = gFile
        active = true
        runCatching {
            // Clear stale ready items from earlier sessions while keeping folder present.
            gFile.parentFile?.mkdirs()
            gFile.parentFile?.listFiles()?.forEach {
                if (it.name.startsWith("${gFile.name}.queue.")) it.delete()
            }
        }
        cm.addPrimaryClipChangedListener(androidListener)
        runCatching { WaylandCompositor.setClipboardListener(guestWaylandListener) }
        watchGuestQueue(gFile)
        handler.post { refresh(changed = false) }
    }

    @Synchronized
    fun stop() {
        if (!active) return
        active = false
        clipboard?.removePrimaryClipChangedListener(androidListener)
        runCatching { WaylandCompositor.clearClipboardListener(guestWaylandListener) }
        synchronized(lock) {
            guestObserver?.stopWatching()
            guestObserver = null
            guestExecutor?.shutdownNow()
            guestExecutor = null
        }
        handler.removeCallbacksAndMessages(null)
    }

    fun refresh(changed: Boolean = false) {
        if (!active) return
        val cm = clipboard ?: return
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return
        if (clip.itemCount == 0) return
        val text = runCatching { clip.getItemAt(0)?.coerceToText(appContext)?.toString() }.getOrNull()
        val ts = clip.description?.timestamp
        if (text != lastSelectionText || ts != lastSelectionTimestamp) {
            if (guestWrite == null || guestWrite != text) {
                generation++
            }
            lastSelectionText = text
            lastSelectionTimestamp = ts
        }
        if (echo != null && text == echo) {
            echo = null
            return
        }
        echo = null
        if (!changed && published && text == shared) return
        publishToGuest(text)
    }

    private fun publishToGuest(text: String?) {
        val hf = hostFile ?: return
        published = true
        shared = text
        runCatching { WaylandCompositor.setClipboardText(text) }
        val parent = hf.parentFile ?: return
        val pending = File(parent, "android-clipboard.pending")
        try {
            parent.mkdirs()
            pending.writeText(text.orEmpty(), Charsets.UTF_8)
            Os.rename(pending.path, hf.path)
        } catch (e: Exception) {
            Log.w(TAG, "Could not publish Android clipboard to Linux", e)
        } finally {
            runCatching { pending.delete() }
        }
    }

    private fun applyGuestText(text: String) {
        val cm = clipboard ?: return
        if (text.isEmpty()) return
        shared = text
        published = true
        if (lastSelectionText != text) {
            echo = text
            guestWrite = text
            try {
                cm.setPrimaryClip(ClipData.newPlainText("ExpressLlama", text))
                lastSelectionText = text
                lastSelectionTimestamp = runCatching { cm.primaryClip?.description?.timestamp }.getOrNull()
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not copy Linux clipboard text to Android", e)
                echo = null
            } finally {
                guestWrite = null
            }
        }
    }

    private fun watchGuestQueue(guestFile: File) {
        val parent = guestFile.parentFile ?: return
        parent.mkdirs()
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "dd-clipboard").apply { isDaemon = true } }
        @Suppress("DEPRECATION")
        val observer = object : FileObserver(parent.path, MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path == null || !isGuestQueueFile(guestFile, path)) return
                val gen = generation
                val file = File(parent, path)
                executor.execute { consumeGuestFile(this, file, gen) }
            }
        }
        synchronized(lock) {
            guestObserver?.stopWatching()
            guestExecutor?.shutdownNow()
            guestObserver = observer
            guestExecutor = executor
            observer.startWatching()
        }
    }

    private fun isGuestQueueFile(guestFile: File, name: String): Boolean =
        name.startsWith("${guestFile.name}.queue.") && name.endsWith(".ready")

    private fun consumeGuestFile(source: FileObserver, file: File, admittedGen: Long) {
        if (!active || guestObserver !== source) return
        val claimed = File(file.parentFile, "${file.name}.${System.nanoTime()}.claimed")
        if (!file.renameTo(claimed)) return
        val text = try {
            readGuestText(claimed)
        } catch (e: IOException) {
            Log.w(TAG, "Failed reading Linux clipboard item", e)
            null
        } finally {
            runCatching { claimed.delete() }
        }
        if (text.isNullOrEmpty()) return
        handler.post {
            if (active && admittedGen == generation) {
                applyGuestText(text)
            }
        }
    }

    private fun readGuestText(file: File): String? {
        if (file.length() > MAX_BYTES) return null
        val output = ByteArrayOutputStream()
        FileInputStream(file).use { input ->
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buf)
                if (count < 0) break
                total += count
                if (total > MAX_BYTES) return null
                output.write(buf, 0, count)
            }
        }
        val text = String(output.toByteArray(), Charsets.UTF_8)
        return text.takeIf { it.codePointCount(0, it.length) <= MAX_CHARACTERS }
    }
}
