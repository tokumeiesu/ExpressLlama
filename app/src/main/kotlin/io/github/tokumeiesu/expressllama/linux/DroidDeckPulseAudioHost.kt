package io.github.tokumeiesu.expressllama.linux

import android.content.Context
import android.system.Os
import android.util.Log
import com.github.luben.zstd.ZstdInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32

/**
 * Port of DroidDeck's `PulseAudioComponent` (GPL-3.0-or-later):
 * runs PulseAudio 13.0 with `module-directaudio-native-sink` (and `module-aaudio-sink` fallback)
 * directly from ExpressLlama's `nativeLibraryDir`, ensuring Linux desktop audio works and is
 * unmuted by default instead of leaving Plasma's audio applet stuck on Muted.
 */
object DroidDeckPulseAudioHost {
    private const val TAG = "DDPulseAudio"
    private const val SOCKET_NAME = "PS0"
    private const val BUNDLE_STAMP = "2026-10-08-pa13-directaudio-native"

    @Volatile private var process: Process? = null
    @Volatile private var running = false
    @Volatile private var generation = 0L

    fun workingDir(context: Context): File = File(context.applicationContext.filesDir, "pulseaudio")

    fun socketFile(context: Context): File = File(workingDir(context), SOCKET_NAME)

    @Synchronized
    fun start(context: Context, rootfsDir: File, sharedLogDir: File? = null) {
        val app = context.applicationContext
        if (running && process?.isAlive == true && socketFile(app).exists()) return
        stop()
        val myGen = ++generation
        running = true
        Thread({
            runCatching { launchDaemon(app, rootfsDir, sharedLogDir, myGen) }
                .onFailure { Log.e(TAG, "Failed starting PulseAudio host", it) }
        }, "dd-pulseaudio").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        running = false
        ++generation
        val proc = process
        process = null
        if (proc != null) {
            runCatching { proc.destroy() }
            runCatching { proc.destroyForcibly() }
        }
    }

    private fun launchDaemon(app: Context, rootfsDir: File, sharedLogDir: File?, myGen: Long) {
        val workDir = workingDir(app).apply {
            mkdirs()
            runCatching { Os.chmod(absolutePath, 0b111_111_001) }
        }
        val modulesDir = File(workDir, "modules")
        val stamp = File(modulesDir, ".bundle")
        val want = "$BUNDLE_STAMP-${bundleChecksum(app)}"
        val have = runCatching { stamp.readText().trim() }.getOrNull()
        val pactl = File(workDir, "pactl")
        if (!File(modulesDir, "arm64/module-aaudio-sink.so").isFile ||
            !File(modulesDir, "arm64/module-directaudio-native-sink.so").isFile ||
            !pactl.isFile ||
            have != want
        ) {
            Log.i(TAG, "Unpacking pulseaudio.tzst ($want)")
            runCatching { modulesDir.deleteRecursively() }
            if (extractBundle(app, workDir)) {
                runCatching { stamp.writeText(want) }
            } else {
                Log.e(TAG, "Could not unpack pulseaudio.tzst")
                return
            }
        }
        runCatching { if (pactl.isFile) Os.chmod(pactl.absolutePath, 0b111_111_001) }

        val sock = socketFile(app)
        runCatching { sock.delete() }
        val controlDir = DroidDeckDeviceControls.directory(rootfsDir).apply { mkdirs() }
        val nativeLibDir = app.applicationInfo.nativeLibraryDir
        val daemon = File(nativeLibDir, "libpulseaudio.so")
        if (!daemon.isFile) {
            Log.e(TAG, "libpulseaudio.so missing at ${daemon.absolutePath}")
            return
        }

        // Write default.pa (mirrors DroidDeck verbatim, adding explicit unmute + 100% sink volume).
        val paConfig = buildString {
            appendLine("load-module module-native-protocol-unix auth-anonymous=1 auth-cookie-enabled=0 socket=\"${sock.absolutePath}\"")
            appendLine(".nofail")
            appendLine("load-module module-directaudio-native-sink sink_name=DirectAudio performance_mode=1 adaptive=1 decay=0 limiter=1 watchdog=1 volume=1.0 control_dir=${controlDir.absolutePath}")
            appendLine("set-default-sink DirectAudio")
            appendLine("set-sink-mute @DEFAULT_SINK@ 0")
            appendLine("set-sink-volume @DEFAULT_SINK@ 100%")
            appendLine("load-module module-suspend-on-idle timeout=5")
            appendLine(".fail")
        }
        File(workDir, "default.pa").writeText(paConfig)

        val modulesArm64 = File(modulesDir, "arm64")
        val ldPath = "/system/lib64:${modulesArm64.absolutePath}:$nativeLibDir:${workDir.absolutePath}"
        val pb = ProcessBuilder(
            daemon.absolutePath,
            "--system=false",
            "--disable-shm=true",
            "--fail=false",
            "-n",
            "--file=default.pa",
            "--daemonize=false",
            "--use-pid-file=false",
            "--exit-idle-time=-1",
            "--log-level=info",
        ).apply {
            directory(workDir)
            redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = ldPath
            environment()["HOME"] = workDir.absolutePath
            environment()["TMPDIR"] = workDir.absolutePath
        }

        val logFile = sharedLogDir?.let { File(it.apply { mkdirs() }, "audio.log") }
        runCatching { logFile?.writeText("== ExpressLlama DroidDeck PulseAudio starting ==\n") }

        val proc = pb.start()
        synchronized(this) {
            if (!running || myGen != generation) {
                proc.destroyForcibly()
                return
            }
            process = proc
        }
        Thread({
            runCatching {
                BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                    var written = 0L
                    lines.forEach { line ->
                        if (logFile != null && written < 256_000L) {
                            runCatching { logFile.appendText(line + "\n") }
                            written += line.length + 1L
                        }
                    }
                }
            }
        }, "dd-pulse-log").apply { isDaemon = true; start() }

        ensureSinkAndUnmute(pactl, sock, workDir, ldPath, controlDir, logFile, myGen)
    }

    private fun ensureSinkAndUnmute(
        pactl: File,
        sock: File,
        workDir: File,
        ldPath: String,
        controlDir: File,
        logFile: File?,
        myGen: Long,
    ) {
        fun note(msg: String) {
            Log.i(TAG, msg)
            runCatching { logFile?.appendText("== $msg\n") }
        }
        val deadline = System.currentTimeMillis() + 20_000L
        var sinks: String? = null
        while (running && myGen == generation && System.currentTimeMillis() < deadline) {
            if (sock.exists()) {
                sinks = runPactl(pactl, sock, workDir, ldPath, "list", "short", "sinks")
                if (sinks != null) break
            }
            runCatching { Thread.sleep(250L) }
        }
        if (sinks == null) {
            note("PulseAudio daemon did not answer in 20s")
            return
        }
        var activeSink: String? = when {
            sinks.contains("DirectAudio") -> "DirectAudio"
            sinks.contains("AAudioSink") -> "AAudioSink"
            else -> null
        }
        if (activeSink == null) {
            // Fallback to non-MMAP DirectAudio (performance_mode=0) or plain AAudioSink.
            for (attempt in 1..3) {
                if (!running || myGen != generation) return
                runPactl(pactl, sock, workDir, ldPath, "unload-module", "module-directaudio-native-sink")
                val loadedDirect = runPactl(
                    pactl, sock, workDir, ldPath,
                    "load-module", "module-directaudio-native-sink",
                    "sink_name=DirectAudio", "performance_mode=0", "adaptive=1",
                    "decay=0", "limiter=1", "watchdog=1", "volume=1.0",
                    "control_dir=${controlDir.absolutePath}",
                )
                if (loadedDirect != null) {
                    activeSink = "DirectAudio"
                    break
                }
                val loadedPlain = runPactl(
                    pactl, sock, workDir, ldPath,
                    "load-module", "module-aaudio-sink",
                    "sink_name=AAudioSink", "sink_properties=module-suspend-on-idle.timeout=-1",
                    "performance_mode=0", "adaptive=1", "volume=1.0",
                    "control_dir=${controlDir.absolutePath}",
                )
                if (loadedPlain != null) {
                    activeSink = "AAudioSink"
                    break
                }
                runCatching { Thread.sleep(1000L) }
            }
        }
        if (activeSink != null) {
            runPactl(pactl, sock, workDir, ldPath, "set-default-sink", activeSink)
            runPactl(pactl, sock, workDir, ldPath, "set-sink-mute", activeSink, "0")
            runPactl(pactl, sock, workDir, ldPath, "set-sink-volume", activeSink, "100%")
            note("Audio sink ready & unmuted: $activeSink")
        } else {
            note("No audio sink could be initialized")
        }
    }

    private fun runPactl(
        pactl: File,
        sock: File,
        workDir: File,
        ldPath: String,
        vararg args: String,
    ): String? = runCatching {
        val pb = ProcessBuilder(listOf(pactl.absolutePath) + args).apply {
            directory(workDir)
            redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = ldPath
            environment()["HOME"] = workDir.absolutePath
            environment()["TMPDIR"] = workDir.absolutePath
            environment()["PULSE_SERVER"] = "unix:${sock.absolutePath}"
        }
        val p = pb.start()
        val text = p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (!p.waitFor(5, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            return null
        }
        if (p.exitValue() == 0) text else null
    }.getOrNull()

    private fun bundleChecksum(app: Context): String = runCatching {
        val crc = CRC32()
        app.assets.open("pulseaudio.tzst").use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                crc.update(buf, 0, n)
            }
        }
        crc.value.toString(16)
    }.getOrDefault("0")

    private fun extractBundle(app: Context, destDir: File): Boolean = runCatching {
        app.assets.open("pulseaudio.tzst").use { raw ->
            ZstdInputStream(BufferedInputStream(raw)).use { zstd ->
                TarArchiveInputStream(zstd).use { tar ->
                    while (true) {
                        val entry = tar.nextEntry ?: break
                        val cleanName = entry.name.trimStart('.', '/')
                        if (cleanName.isEmpty() || cleanName.contains("..")) continue
                        val out = File(destDir, cleanName)
                        if (!out.canonicalPath.startsWith(destDir.canonicalPath)) continue
                        if (entry.isDirectory) {
                            out.mkdirs()
                        } else if (entry.isSymbolicLink) {
                            out.parentFile?.mkdirs()
                            runCatching { out.delete() }
                            runCatching { Os.symlink(entry.linkName, out.absolutePath) }
                        } else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { fos -> tar.copyTo(fos) }
                            val mode = entry.mode and 0b111_111_111
                            if (mode != 0) runCatching { Os.chmod(out.absolutePath, mode) }
                        }
                    }
                }
            }
        }
        true
    }.getOrElse {
        Log.e(TAG, "extractBundle failed", it)
        false
    }
}
