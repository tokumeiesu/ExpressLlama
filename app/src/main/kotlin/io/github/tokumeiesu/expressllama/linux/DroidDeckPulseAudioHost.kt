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
 * Faithful port of DroidDeck's `PulseAudioComponent.java` (GPL-3.0-or-later):
 * - Runs PulseAudio 13.0 via `/system/bin/linker64` (Android 10-17 `targetSdk >= 29`).
 * - Matches DroidDeck's `LD_LIBRARY_PATH=/system/lib64:<modules>:<workingDir>` and `default.pa` verbatim.
 * - Includes `HostLifecycle` crash-restart backoff (switching from `performance_mode=1` to `0`)
 *   and bounded `pactl` fallback (`DirectAudio(perf=1)` -> `DirectAudio(perf=0)` -> `AAudioSink(perf=0)`).
 * - Tries `--dl-search-path=<modules/arm64>` first, and retries cleanly without it if needed.
 */
object DroidDeckPulseAudioHost {
    private const val TAG = "DDPulseAudio"
    private const val LINKER = "/system/bin/linker64"
    private const val SOCKET_NAME = "PS0"
    private const val BUNDLE_STAMP = "2026-10-08-pa13-directaudio-native"
    private const val MAX_STARTUP_RESTARTS = 4
    private val RESTART_DELAYS_MS = longArrayOf(250L, 1000L, 2000L, 4000L)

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
    @Volatile private var preferStandardPerfMode = false
    @Volatile private var useDlSearchPath = true
    @Volatile private var sinkReady = false
    @Volatile private var crashRestarts = 0
    @Volatile var lastDiagnosticSummary: String = ""
        private set

    fun workingDir(context: Context): File = File(context.applicationContext.filesDir, "pulseaudio")

    fun socketFile(context: Context): File = File(workingDir(context), SOCKET_NAME)

    private fun dataExecutable(path: String): List<String> =
        if (Build.VERSION.SDK_INT >= 29 && File(LINKER).isFile) listOf(LINKER, path) else listOf(path)

    @Synchronized
    fun start(context: Context, rootfsDir: File, sharedLogDir: File? = null) {
        val app = context.applicationContext
        if (running && process?.isAlive == true && socketFile(app).exists()) return
        stop()
        val myGen = ++generation
        running = true
        preferStandardPerfMode = false
        useDlSearchPath = true
        sinkReady = false
        crashRestarts = 0
        Thread({
            runCatching { launchDaemon(app, rootfsDir, sharedLogDir, myGen) }
                .onFailure {
                    lastDiagnosticSummary = "launch_exception: ${it.message}"
                    Log.e(TAG, "Failed starting PulseAudio host", it)
                }
        }, "dd-pulseaudio").apply {
            isDaemon = true
            start()
        }
    }

    /** Waits briefly for `PS0` to appear so Plasma / `plasma-pa` see PulseAudio on startup. */
    fun awaitSocket(context: Context, timeoutMs: Long = 2500L): Boolean {
        val sock = socketFile(context)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (sock.exists()) return true
            if (!running) return false
            runCatching { Thread.sleep(80L) }
        }
        return sock.exists()
    }

    @Synchronized
    fun stop() {
        running = false
        ++generation
        sinkReady = false
        val proc = process
        process = null
        if (proc != null) {
            runCatching { proc.destroy() }
            runCatching { proc.destroyForcibly() }
        }
    }

    private fun launchDaemon(app: Context, rootfsDir: File, sharedLogDir: File?, myGen: Long) {
        if (!running || myGen != generation) return
        val workDir = workingDir(app).apply {
            mkdirs()
            runCatching { Os.chmod(absolutePath, 0b111_111_001) }
        }
        val modulesDir = File(workDir, "modules")
        val modulesArm64 = File(modulesDir, "arm64")
        val stamp = File(modulesDir, ".bundle")
        val want = "$BUNDLE_STAMP-${bundleChecksum(app)}"
        val have = runCatching { stamp.readText().trim() }.getOrNull()
        val pactl = File(workDir, "pactl")
        if (resolveAvailableSinks(modulesArm64).isEmpty() || !pactl.isFile || have != want) {
            Log.i(TAG, "Unpacking pulseaudio.tzst ($want)")
            runCatching { modulesDir.deleteRecursively() }
            if (extractBundle(app, workDir)) {
                runCatching { stamp.writeText(want) }
            } else {
                lastDiagnosticSummary = "unpack_failed"
                Log.e(TAG, "Could not unpack pulseaudio.tzst")
                return
            }
        }
        val availableSinks = resolveAvailableSinks(modulesArm64)
        runCatching { if (pactl.isFile) Os.chmod(pactl.absolutePath, 0b111_111_001) }
        runCatching {
            modulesArm64.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".so")) {
                    f.setExecutable(true, false)
                }
            }
        }
        copyLibsFromNativeDir(app, workDir)

        val sock = socketFile(app)
        runCatching { sock.delete() }
        val controlDir = DroidDeckDeviceControls.directory(rootfsDir).apply { mkdirs() }
        val daemonPath = File(workDir, "libpulseaudio.so")
        if (!daemonPath.isFile) {
            lastDiagnosticSummary = "libpulseaudio_missing"
            Log.e(TAG, "libpulseaudio.so missing at ${daemonPath.absolutePath}")
            return
        }

        val initialPerfMode = if (preferStandardPerfMode) "0" else "1"
        val primarySpec = availableSinks.firstOrNull()
        val paConfig = buildString {
            appendLine("load-module module-native-protocol-unix auth-anonymous=1 auth-cookie-enabled=0 socket=\"${sock.absolutePath}\"")
            appendLine(".nofail")
            if (primarySpec != null) {
                appendLine(buildLoadModuleCommand(primarySpec, initialPerfMode, controlDir))
                appendLine("set-default-sink ${primarySpec.sinkName}")
            }
            appendLine("load-module module-suspend-on-idle timeout=5")
            appendLine(".fail")
        }
        File(workDir, "default.pa").writeText(paConfig)

        // Exact DroidDeck PulseAudioComponent.java:233 LD_LIBRARY_PATH order.
        val ldPath = "/system/lib64:${modulesArm64.absolutePath}:${workDir.absolutePath}"
        val extraArgs = buildList {
            add("--system=false")
            add("--disable-shm=true")
            add("--fail=false")
            add("-n")
            add("--file=default.pa")
            if (useDlSearchPath) add("--dl-search-path=${modulesArm64.absolutePath}")
            add("--daemonize=false")
            add("--use-pid-file=false")
            add("--exit-idle-time=-1")
            add("--log-level=info")
        }
        val cmd = dataExecutable(daemonPath.absolutePath) + extraArgs
        val pb = ProcessBuilder(cmd).apply {
            directory(workDir)
            redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = ldPath
            environment()["HOME"] = workDir.absolutePath
            environment()["TMPDIR"] = workDir.absolutePath
        }

        val logFile = sharedLogDir?.let { File(it.apply { mkdirs() }, "audio.log") }
        runCatching {
            logFile?.writeText(
                "== PulseAudio starting (perf=$initialPerfMode, dlSearch=$useDlSearchPath, sinks=${availableSinks.joinToString { it.moduleName }})\n",
            )
        }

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

        // Watch daemon exit & restart cleanly matching DroidDeck HostLifecycle.
        Thread({
            val status = runCatching { proc.waitFor() }.getOrDefault(-1)
            if (!running || myGen != generation) return@Thread
            synchronized(this) {
                if (!running || myGen != generation || process !== proc) return@Thread
                process = null
            }
            val delayMs = if (sinkReady) {
                sinkReady = false
                crashRestarts = 0
                0L
            } else {
                if (useDlSearchPath && !sock.exists()) {
                    // Retry once without --dl-search-path if the binary rejected it.
                    useDlSearchPath = false
                } else {
                    preferStandardPerfMode = true
                }
                if (crashRestarts >= MAX_STARTUP_RESTARTS) {
                    val tail = readLogTail(logFile)
                    lastDiagnosticSummary = "exited($status) after $MAX_STARTUP_RESTARTS retries${if (tail.isNotBlank()) ": $tail" else ""}"
                    runCatching { logFile?.appendText("== $lastDiagnosticSummary\n") }
                    return@Thread
                }
                RESTART_DELAYS_MS[crashRestarts.coerceAtMost(RESTART_DELAYS_MS.lastIndex)].also { crashRestarts++ }
            }
            Log.w(TAG, "PulseAudio exited ($status); restarting in ${delayMs}ms (perf=${if (preferStandardPerfMode) 0 else 1}, dlSearch=$useDlSearchPath)")
            if (delayMs > 0L) runCatching { Thread.sleep(delayMs) }
            if (running && myGen == generation) {
                runCatching { launchDaemon(app, rootfsDir, sharedLogDir, myGen) }
            }
        }, "dd-pulse-watch").apply { isDaemon = true; start() }

        ensureSinkAndUnmute(pactl, sock, workDir, modulesArm64, ldPath, controlDir, logFile, myGen, proc)
    }

    private data class SinkSpec(
        val moduleName: String,
        val sinkName: String,
        val argsBuilder: (perfMode: String, controlDir: File) -> List<String>,
    )

    /**
     * ExpressLlama's bundled `pulseaudio.tzst` ships `module-aaudio-classic-sink.so` (not
     * `module-directaudio-native-sink.so` / `module-aaudio-sink.so`, which upstream builds in CI).
     * Detect whichever Android sink module(s) actually exist so we only pass supported modargs.
     */
    private fun resolveAvailableSinks(modulesArm64: File): List<SinkSpec> = buildList {
        if (File(modulesArm64, "module-directaudio-native-sink.so").isFile) {
            add(
                SinkSpec("module-directaudio-native-sink", "DirectAudio") { perf, ctrl ->
                    listOf(
                        "sink_name=DirectAudio", "performance_mode=$perf", "adaptive=1",
                        "decay=0", "limiter=1", "watchdog=1", "volume=1.0",
                        "control_dir=${ctrl.absolutePath}",
                    )
                },
            )
        }
        if (File(modulesArm64, "module-aaudio-sink.so").isFile) {
            add(
                SinkSpec("module-aaudio-sink", "AAudioSink") { perf, ctrl ->
                    listOf(
                        "sink_name=AAudioSink", "sink_properties=module-suspend-on-idle.timeout=-1",
                        "performance_mode=$perf", "adaptive=1", "volume=1.0",
                        "control_dir=${ctrl.absolutePath}",
                    )
                },
            )
        }
        if (File(modulesArm64, "module-aaudio-classic-sink.so").isFile) {
            add(
                SinkSpec("module-aaudio-classic-sink", "DirectAudio") { perf, _ ->
                    listOf(
                        "sink_name=DirectAudio",
                        "sink_properties=device.description=Android_audio_output",
                        "performance_mode=$perf",
                        "adaptive=1",
                        "volume=1.0",
                    )
                },
            )
        }
    }

    private fun buildLoadModuleCommand(spec: SinkSpec, perfMode: String, controlDir: File): String =
        (listOf("load-module", spec.moduleName) + spec.argsBuilder(perfMode, controlDir)).joinToString(" ")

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
        modulesArm64: File,
        ldPath: String,
        controlDir: File,
        logFile: File?,
        myGen: Long,
        proc: Process,
    ) {
        fun note(msg: String) {
            Log.i(TAG, msg)
            runCatching { logFile?.appendText("== $msg\n") }
        }
        val started = System.currentTimeMillis()
        val deadline = started + 30_000L
        var sinks: String? = null
        var socketSeen = false
        while (running && myGen == generation && proc.isAlive && System.currentTimeMillis() < deadline) {
            if (sock.exists()) {
                socketSeen = true
                val (ok, out) = runPactl(pactl, sock, workDir, ldPath, "list", "short", "sinks")
                if (ok) {
                    sinks = out
                    break
                } else if (out.isNotBlank()) {
                    note("pactl probe: ${out.trim().take(200)}")
                }
            }
            runCatching { Thread.sleep(250L) }
        }
        note("daemon ${if (sinks != null) "answered" else "did not answer"} in ${System.currentTimeMillis() - started}ms (socket=$socketSeen, pactl=${pactl.isFile})")
        if (sinks == null) {
            if (proc.isAlive) {
                lastDiagnosticSummary = "daemon_no_response_30s (socket=$socketSeen): ${readLogTail(logFile)}"
            }
            return
        }
        val candidates = resolveAvailableSinks(modulesArm64)
        var activeSink: String? = when {
            sinks.contains("DirectAudio") -> "DirectAudio"
            sinks.contains("AAudioSink") -> "AAudioSink"
            else -> null
        }
        if (activeSink == null && candidates.isNotEmpty()) {
            for (attempt in 1..5) {
                if (!running || myGen != generation || !proc.isAlive) return
                for (spec in candidates) {
                    val modes = if (attempt == 1 && !preferStandardPerfMode) listOf("1", "0") else listOf("0")
                    for (mode in modes) {
                        if (!running || myGen != generation || !proc.isAlive) return
                        runPactl(pactl, sock, workDir, ldPath, "unload-module", spec.moduleName)
                        val cmdArgs = listOf("load-module", spec.moduleName) + spec.argsBuilder(mode, controlDir)
                        val (ok, out) = runPactl(pactl, sock, workDir, ldPath, *cmdArgs.toTypedArray())
                        if (ok) {
                            activeSink = spec.sinkName
                            if (mode == "0") preferStandardPerfMode = true
                            note("loaded ${spec.moduleName} (perf=$mode) as ${spec.sinkName}")
                            break
                        }
                        note("${spec.moduleName}(perf=$mode) attempt=$attempt failed: ${out.trim().take(200)}")
                    }
                    if (activeSink != null) break
                }
                if (activeSink != null) break
                runCatching { Thread.sleep(1500L) }
            }
        }
        if (activeSink != null) {
            sinkReady = true
            crashRestarts = 0
            runPactl(pactl, sock, workDir, ldPath, "set-default-sink", activeSink)
            runPactl(pactl, sock, workDir, ldPath, "set-sink-mute", activeSink, "0")
            runPactl(pactl, sock, workDir, ldPath, "set-sink-volume", activeSink, "100%")
            lastDiagnosticSummary = "sink=$activeSink (unmuted 100%, perf=${if (preferStandardPerfMode) 0 else 1}, dlSearch=$useDlSearchPath)"
            note("Audio sink ready & unmuted: $activeSink")
        } else {
            lastDiagnosticSummary = "no_sink_after_5_retries: ${readLogTail(logFile)}"
            note("No audio sink could be initialized after 5 retries")
        }
    }

    private fun readLogTail(logFile: File?): String = runCatching {
        if (logFile == null || !logFile.isFile) return ""
        logFile.readLines().takeLast(6).joinToString(" | ").take(320)
    }.getOrDefault("")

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
                        } else if (entry.isFile) {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { fos -> tar.copyTo(fos) }
                            if ((entry.mode and 0b001_001_001) != 0) {
                                out.setExecutable(true, false)
                            }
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
