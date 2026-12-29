package io.github.tokumeiesu.expressllama.linux

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Port of DroidDeck's `DeviceControlsComponent` (GPL-3.0-or-later):
 * bridges Android's `AudioManager.STREAM_MUSIC` volume & mute state with the Linux guest's
 * `/etc/droiddeck-device-controls/{volume.state,volume.request,mute.request}` files so
 * Plasma's volume applet and PulseAudio sink never stay stuck muted.
 */
object DroidDeckDeviceControls {
    private const val TAG = "DDDeviceControls"
    private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
    private const val STREAM_MUTE_CHANGED_ACTION = "android.media.STREAM_MUTE_CHANGED_ACTION"
    private val REQUESTS = setOf("volume.request", "mute.request")

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var appContext: Context? = null
    private var controlDir: File? = null
    private var observer: FileObserver? = null
    private var receiver: BroadcastReceiver? = null
    private var lastState = ""

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            consume()
            publish()
            handler.postDelayed(this, 300L)
        }
    }

    fun directory(rootfsDir: File): File = File(rootfsDir, "etc/droiddeck-device-controls")

    @Synchronized
    fun start(context: Context, rootfsDir: File) {
        if (running) return
        val app = context.applicationContext
        val dir = directory(rootfsDir).apply { mkdirs() }
        appContext = app
        controlDir = dir
        REQUESTS.forEach {
            File(dir, it).delete()
            File(dir, "$it.processing").delete()
        }
        // Ensure Android media stream starts unmuted if completely silenced by mistake? No — respect user volume,
        // just publish accurate state immediately and handle guest unmute requests reliably.
        running = true
        lastState = ""
        handler.post {
            val br = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    if (running) publish()
                }
            }
            receiver = br
            val filter = IntentFilter().apply {
                addAction(VOLUME_CHANGED_ACTION)
                addAction(STREAM_MUTE_CHANGED_ACTION)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    app.registerReceiver(br, filter, null, handler, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    app.registerReceiver(br, filter, null, handler)
                }
            }
            @Suppress("DEPRECATION")
            val obs = object : FileObserver(dir.path, CLOSE_WRITE or MOVED_TO) {
                override fun onEvent(event: Int, path: String?) {
                    if (path in REQUESTS) handler.post { if (running) consume() }
                }
            }
            observer = obs
            runCatching { obs.startWatching() }
            publish()
            handler.postDelayed(refreshRunnable, 300L)
        }
    }

    @Synchronized
    fun stop() {
        running = false
        handler.post {
            handler.removeCallbacks(refreshRunnable)
            runCatching { observer?.stopWatching() }
            observer = null
            val app = appContext
            val br = receiver
            if (app != null && br != null) {
                runCatching { app.unregisterReceiver(br) }
            }
            receiver = null
        }
    }

    private fun consume() {
        val app = appContext ?: return
        val dir = controlDir ?: return
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        for (name in REQUESTS) {
            val file = File(dir, name)
            if (!file.isFile) continue
            val claimed = File(dir, "$name.processing")
            try {
                Files.move(
                    file.toPath(),
                    claimed.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
                if (claimed.length() > 64L) continue
                val text = claimed.readText().trim()
                when (name) {
                    "volume.request" -> text.toIntOrNull()?.let { lvl ->
                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, lvl.coerceIn(0, max), 0)
                    }
                    "mute.request" -> when (text) {
                        "0" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                        "1" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed handling $name", e)
            } finally {
                claimed.delete()
                publish(force = true)
            }
        }
    }

    private fun publish(force: Boolean = false) {
        val app = appContext ?: return
        val dir = controlDir ?: return
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            dir.mkdirs()
            val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val muted = audio.isStreamMute(AudioManager.STREAM_MUSIC)
            val state = "$level $max ${if (muted) 1 else 0}\n"
            if (!force && state == lastState) return
            val tmp = File(dir, "volume.state.tmp")
            tmp.writeText(state)
            Files.move(
                tmp.toPath(),
                File(dir, "volume.state").toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            lastState = state
        }
    }
}
