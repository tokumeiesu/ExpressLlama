package io.github.tokumeiesu.expressllama.linux

import android.content.Context
import android.os.Build
import android.system.Os
import android.util.Log
import com.github.luben.zstd.ZstdInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32

/**
 * Port of DroidDeck's `PulseAudioComponent` (GPL-3.0-or-later):
 * runs PulseAudio 13.0 with `module-directaudio-native-sink` (and `module-aaudio-sink` fallback),
 * invoking binaries in `filesDir` through `/system/bin/linker64` (matching DroidDeck `HostProcess.dataExecutable`)
 * because Android 10–17 (`targetSdk >= 29`) rejects direct `execve()` from app data directories with `EACCES`.
 */
object DroidDeckPulseAudioHost {
    private const val TAG = "DDPulseAudio"
    private const val LINKER = "/system/bin/linker64"
    private const val SOCKET_NAME = "PS0"
    private const val BUNDLE_STAMP = "2026-10-08-pa13-directaudio-native"

    private val PA_LIBS = listOf(
        "libltdl.so",
        "libpulseaudio.so",
        "libpulse.so",
        "libpulsecommon-13.0.so",
        "libpulsecore-13.0.so",
        "libsndfile.so",
        "libffi.so",
    )

    @Volatile private var process: Process? = null
    @Volatile private var running = false
    @Volatile private var generation = 0L
    @Volatile var lastDiagnosticSummary: String = ""
        private set

    fun workingDir(context: Context): File = File(context.applicationContext.filesDir, "pulseaudio")

    fun socketFile(context: Context): File = File(workingDir(context), SOCKET_NAME)

    /** Matches DroidDeck `HostProcess.dataExecutable()`: required on API 29+ for binaries under `filesDir`. */
    private fun dataExecutable(path: String): List<String> =
        if (Build.VERSION.SDK_INT >= 29 && File(LINKER).isFile) listOf(LINKER, path) else listOf(path)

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
                lastDiagnosticSummary = "unpack_failed"
                return
            }
        }
        runCatching { if (pactl.isFile) Os.chmod(pactl.absolutePath, 0b111_111_001) }
        val modulesArm64 = File(modulesDir, "arm64")
        runCatching {
            modulesArm64.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".so")) {
                    runCatching { Os.chmod(f.absolutePath, 0b111_101_101) }
                }
            }
        }
        copyLibsFromNativeDir(app, workDir)

        val sock = socketFile(app)
        runCatching { sock.delete() }
        val controlDir = DroidDeckDeviceControls.directory(rootfsDir).apply { mkdirs() }
        val daemonPath = File(workDir, "libpulseaudio.so").takeIf { it.isFile }
            ?: File(app.applicationInfo.nativeLibraryDir, "libpulseaudio.so")
        if (!daemonPath.isFile) {
            Log.e(TAG, "libpulseaudio.so missing at ${daemonPath.absolutePath}")
            lastDiagnosticSummary = "libpulseaudio_missing"
            return
        }

        val directMod = File(modulesDir, "arm64/module-directaudio-native-sink.so").absolutePath
        val aaudioMod = File(modulesDir, "arm64/module-aaudio-sink.so").absolutePath
        // Write default.pa matching DroidDeck PulseAudioComponent verbatim (plus dl-search-path).
        val paConfig = buildString {
            appendLine("load-module module-native-protocol-unix auth-anonymous=1 auth-cookie-enabled=0 socket=\"${sock.absolutePath}\"")
            appendLine(".nofail")
            appendLine("load-module module-directaudio-native-sink sink_name=DirectAudio performance_mode=1 adaptive=1 decay=0 limiter=1 watchdog=1 volume=1.0 control_dir=${controlDir.absolutePath}")
            appendLine("set-default-sink DirectAudio")
            appendLine("load-module module-suspend-on-idle timeout=5")
            appendLine(".fail")
        }
        File(workDir, "default.pa").writeText(paConfig)
        Log.i(TAG, "DirectAudio module path: $directMod, AAudio: $aaudioMod")

        val ldPath = "/system/lib64:${modulesArm64.absolutePath}:${workDir.absolutePath}:${app.applicationInfo.nativeLibraryDir}"
        val cmd = dataExecutable(daemonPath.absolutePath) + listOf(
            "--system=false",
            "--disable-shm=true",
            "--fail=false",
            "-n",
            "--file=default.pa",
            "--dl-search-path=${modulesArm64.absolutePath}",
            "--daemonize=false",
            "--use-pid-file=false",
            "--exit-idle-time=-1",
            "--log-level=info",
        )
        val pb = ProcessBuilder(cmd).apply {
            directory(workDir)
            redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = ldPath
            environment()["HOME"] = workDir.absolutePath
            environment()["TMPDIR"] = workDir.absolutePath
            environment()["ANDROID_ROOT"] = "/system"
            environment()["ANDROID_DATA"] = "/data"
            environment()["PULSE_DL_SEARCH_PATH"] = modulesArm64.absolutePath
        }

        val logFile = sharedLogDir?.let { File(it.apply { mkdirs() }, "audio.log") }
        runCatching { logFile?.writeText("== ExpressLlama DroidDeck PulseAudio starting (via ${cmd.first()}) ==\n") }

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

    private fun copyLibsFromNativeDir(app: Context, workDir: File) {
        val nativeDir = File(app.applicationInfo.nativeLibraryDir)
        for (lib in PA_LIBS) {
            val src = File(nativeDir, lib)
            if (!src.isFile) {
                Log.w(TAG, "$lib missing from ${nativeDir.absolutePath}")
                continue
            }
            val dst = File(workDir, lib)
            if (dst.isFile && dst.length() == src.length() && dst.lastModified() >= src.lastModified()) continue
            var tmp: File? = null
            runCatching {
                tmp = File.createTempFile("$lib.", ".tmp", workDir)
                src.inputStream().use { input ->
                    FileOutputStream(tmp).use { out -> input.copyTo(out) }
                }
                Os.chmod(tmp!!.absolutePath, 0b111_111_001)
                try {
                    Files.move(tmp!!.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp!!.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                tmp = null
            }.onFailure {
                Log.w(TAG, "copy $lib failed", it)
                runCatching { tmp?.delete() }
            }
        }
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
        val deadline = System.currentTimeMillis() + 25_000L
        var sinks: String? = null
        while (running && myGen == generation && System.currentTimeMillis() < deadline) {
            if (sock.exists()) {
                val (ok, out) = runPactl(pactl, sock, workDir, ldPath, "list", "short", "sinks")
                if (ok) {
                    sinks = out
                    break
                } else if (out.isNotBlank()) {
                    note("pactl probe: ${out.trim().take(200)}")
                }
            }
            runCatching { Thread.sleep(300L) }
        }
        if (sinks == null) {
            lastDiagnosticSummary = "daemon_no_response_25s"
            note("PulseAudio daemon did not answer pactl in 25s")
            return
        }
        var activeSink: String? = when {
            sinks.contains("DirectAudio") -> "DirectAudio"
            sinks.contains("AAudioSink") -> "AAudioSink"
            else -> null
        }
        if (activeSink == null) {
            for (attempt in 1..5) {
                if (!running || myGen != generation) return
                if (attempt == 1) {
                    val (ok1, out1) = runPactl(
                        pactl, sock, workDir, ldPath,
                        "load-module", "module-directaudio-native-sink",
                        "sink_name=DirectAudio", "performance_mode=1", "adaptive=1",
                        "decay=0", "limiter=1", "watchdog=1", "volume=1.0",
                        "control_dir=${controlDir.absolutePath}",
                    )
                    if (ok1) {
                        activeSink = "DirectAudio"
                        break
                    }
                    note("DirectAudio(perf=1) failed: ${out1.trim().take(200)}")
                }
                runPactl(pactl, sock, workDir, ldPath, "unload-module", "module-directaudio-native-sink")
                val (ok0, out0) = runPactl(
                    pactl, sock, workDir, ldPath,
                    "load-module", "module-directaudio-native-sink",
                    "sink_name=DirectAudio", "performance_mode=0", "adaptive=1",
                    "decay=0", "limiter=1", "watchdog=1", "volume=1.0",
                    "control_dir=${controlDir.absolutePath}",
                )
                if (ok0) {
                    activeSink = "DirectAudio"
                    break
                }
                note("DirectAudio(perf=0) attempt=$attempt failed: ${out0.trim().take(200)}")
                val (okA, outA) = runPactl(
                    pactl, sock, workDir, ldPath,
                    "load-module", "module-aaudio-sink",
                    "sink_name=AAudioSink", "sink_properties=module-suspend-on-idle.timeout=-1",
                    "performance_mode=0", "adaptive=1", "volume=1.0",
                    "control_dir=${controlDir.absolutePath}",
                )
                if (okA) {
                    activeSink = "AAudioSink"
                    break
                }
                note("AAudioSink attempt=$attempt failed: ${outA.trim().take(200)}")
                runCatching { Thread.sleep(1500L) }
            }
        }
        if (activeSink != null) {
            runPactl(pactl, sock, workDir, ldPath, "set-default-sink", activeSink)
            runPactl(pactl, sock, workDir, ldPath, "set-sink-mute", activeSink, "0")
            runPactl(pactl, sock, workDir, ldPath, "set-sink-volume", activeSink, "100%")
            lastDiagnosticSummary = "sink=$activeSink (unmuted 100%)"
            note("Audio sink ready & unmuted: $activeSink")
        } else {
            lastDiagnosticSummary = "no_sink_after_5_retries"
            note("No audio sink could be initialized after 5 retries")
        }
    }

    private fun runPactl(
        pactl: File,
        sock: File,
        workDir: File,
        ldPath: String,
        vararg args: String,
    ): Pair<Boolean, String> = runCatching {
        val cmd = dataExecutable(pactl.absolutePath) + args.toList()
        val pb = ProcessBuilder(cmd).apply {
            directory(workDir)
            redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = ldPath
            environment()["HOME"] = workDir.absolutePath
            environment()["TMPDIR"] = workDir.absolutePath
            environment()["ANDROID_ROOT"] = "/system"
            environment()["ANDROID_DATA"] = "/data"
            environment()["PULSE_SERVER"] = "unix:${sock.absolutePath}"
        }
        val p = pb.start()
        val text = p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (!p.waitFor(5, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            return false to "timeout"
        }
        (p.exitValue() == 0) to text
    }.getOrElse { e -> false to (e.message ?: e.javaClass.simpleName) }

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
