package io.github.tokumeiesu.expressllama.core.runtime

import io.github.tokumeiesu.expressllama.core.model.EngineCapabilities
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import io.github.tokumeiesu.expressllama.core.model.ResolvedLaunchConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

sealed interface ServerState {
    data object Stopped : ServerState
    data class Starting(val badgeLabel: String, val reason: String) : ServerState
    data class Running(val port: Int, val config: ResolvedLaunchConfig, val detectedHtpArch: String?) : ServerState
    data class Failed(val message: String, val lastLogs: List<String>) : ServerState
}

data class RuntimeTelemetry(
    val tokensPerSecond: Double? = null,
    val promptTokensPerSecond: Double? = null,
    val draftAcceptancePercent: Double? = null,
    val draftMeanLength: Double? = null,
    val detectedHtpArch: String? = null,
)

class LlamaServerProcessManager(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build(),
) {
    private var process: Process? = null
    private val logRing = ArrayDeque<String>(250)

    private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)
    val state: StateFlow<ServerState> = _state.asStateFlow()

    private val _telemetry = MutableStateFlow(RuntimeTelemetry())
    val telemetry: StateFlow<RuntimeTelemetry> = _telemetry.asStateFlow()

    private val _capabilities = MutableStateFlow(EngineCapabilities.DEFAULT)
    val capabilities: StateFlow<EngineCapabilities> = _capabilities.asStateFlow()

    /**
     * Silently runs `--list-devices` and `--help` on the installed engine plugin APK to discover
     * backend availability and supported CLI flags (e.g. --lora, --control-vector, --mmproj, future flags)
     * without showing a terminal or requiring a manual benchmark button.
     */
    suspend fun silentProbe(engine: InstalledEngine, baseProfile: HardwareProfile): HardwareProfile =
        withContext(Dispatchers.IO) {
            val envMap = buildMap {
                // Avoid adding /vendor/lib64 to LD_LIBRARY_PATH (breaks Hexagon on Android per llama.cpp#27677).
                put("LD_LIBRARY_PATH", engine.nativeLibDir)
                if (engine.availableHtpArches.isNotEmpty()) {
                    put("ADSP_LIBRARY_PATH", engine.nativeLibDir)
                    put("GGML_HEXAGON_DEVICES", "HTP0")
                }
            }

            fun runQuick(vararg args: String): String = runCatching {
                val pb = ProcessBuilder(listOf(engine.serverBinary.absolutePath) + args)
                pb.redirectErrorStream(true)
                pb.environment().putAll(envMap)
                val proc = pb.start()
                val out = BufferedReader(InputStreamReader(proc.inputStream)).readText()
                proc.waitFor(5, TimeUnit.SECONDS)
                if (proc.isAlive) proc.destroyForcibly()
                out
            }.getOrDefault("")

            runCatching {
                val helpOut = runQuick("--help")
                if (helpOut.isNotBlank()) {
                    _capabilities.value = EngineCapabilities.parseHelpOutput(helpOut, engine.llamaBuild)
                }

                val out = runQuick("--list-devices")
                val hasHtp = out.contains("HTP0", ignoreCase = true) || out.contains("Hexagon", ignoreCase = true)
                val hasOpenCl = out.contains("GPUOpenCL", ignoreCase = true) || out.contains("OpenCL", ignoreCase = true)
                val hasVulkan = out.contains("Vulkan0", ignoreCase = true)
                val arch = Regex("""Hexagon Arch version (v\d+)""", RegexOption.IGNORE_CASE)
                    .find(out)?.groupValues?.get(1) ?: baseProfile.htpArch

                baseProfile.copy(
                    htpArch = arch,
                    hexagonProbeOk = hasHtp && !out.contains("0x80000414"),
                    openClProbeOk = hasOpenCl,
                    vulkanProbeOk = hasVulkan && (baseProfile.isMaliOrNonQualcommGpu || !out.contains("VK_ERROR")),
                )
            }.getOrDefault(baseProfile)
        }

    suspend fun start(
        engine: InstalledEngine,
        config: ResolvedLaunchConfig,
        port: Int,
        timeoutMs: Long = 90_000L,
    ): Boolean = withContext(Dispatchers.IO) {
        stop()
        logRing.clear()
        _telemetry.value = RuntimeTelemetry()
        _state.value = ServerState.Starting(config.badgeLabel, config.reasonSummary)

        val cmd = listOf(engine.serverBinary.absolutePath) + config.cliArgs
        val pb = ProcessBuilder(cmd).apply {
            redirectErrorStream(true)
            environment().putAll(config.env)
        }

        val proc = try {
            pb.start()
        } catch (e: Exception) {
            _state.value = ServerState.Failed("エンジン起動に失敗しました: ${e.message}", emptyList())
            return@withContext false
        }
        process = proc

        val readerThread = Thread {
            runCatching {
                BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                    lines.forEach { line ->
                        synchronized(logRing) {
                            if (logRing.size >= 250) logRing.removeFirst()
                            logRing.addLast(line)
                        }
                        parseTelemetry(line)
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val deadline = System.currentTimeMillis() + timeoutMs
        val healthUrl = "http://127.0.0.1:$port/health"
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive) {
                readerThread.join(500)
                val logs = synchronized(logRing) { logRing.toList() }
                _state.value = ServerState.Failed(
                    "エンジンが異常終了しました (code=${proc.exitValue()})",
                    logs.takeLast(30),
                )
                return@withContext false
            }
            val ready = runCatching {
                httpClient.newCall(Request.Builder().url(healthUrl).build()).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (ready) {
                _state.value = ServerState.Running(port, config, _telemetry.value.detectedHtpArch)
                return@withContext true
            }
            delay(350)
        }

        stop()
        val logs = synchronized(logRing) { logRing.toList() }
        _state.value = ServerState.Failed("モデルの読み込みがタイムアウトしました", logs.takeLast(30))
        false
    }

    fun stop() {
        process?.let { proc ->
            if (proc.isAlive) {
                proc.destroy()
                if (!proc.waitFor(2, TimeUnit.SECONDS)) {
                    proc.destroyForcibly()
                }
            }
        }
        process = null
        _state.value = ServerState.Stopped
    }

    fun recentLogs(): List<String> = synchronized(logRing) { logRing.toList() }

    private fun parseTelemetry(line: String) {
        val prev = _telemetry.value
        var next = prev
        Regex("""Hexagon Arch version (v\d+)""", RegexOption.IGNORE_CASE).find(line)?.let {
            next = next.copy(detectedHtpArch = it.groupValues[1])
        }
        Regex("""eval time.*,\s*([\d.]+)\s*tokens per second""", RegexOption.IGNORE_CASE).find(line)?.let { m ->
            val v = m.groupValues[1].toDoubleOrNull()
            next = if (line.contains("prompt eval", ignoreCase = true)) {
                next.copy(promptTokensPerSecond = v)
            } else {
                next.copy(tokensPerSecond = v)
            }
        }
        Regex("""draft acceptance\s*[:=]\s*([\d.]+)\s*%""", RegexOption.IGNORE_CASE).find(line)?.let { m ->
            next = next.copy(draftAcceptancePercent = m.groupValues[1].toDoubleOrNull())
        }
        Regex("""mean len\s*[:=]\s*([\d.]+)""", RegexOption.IGNORE_CASE).find(line)?.let { m ->
            next = next.copy(draftMeanLength = m.groupValues[1].toDoubleOrNull())
        }
        if (next != prev) _telemetry.value = next
    }
}
