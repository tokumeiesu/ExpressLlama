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

enum class FailureKind {
    MISSING_FILE_OR_SHARD,
    INVALID_FLAG,
    COMPANION_OR_SPEC,
    MEMORY_OR_MMAP,
    BACKEND_ERROR,
    UNKNOWN,
}

object FailureClassifier {
    fun classify(logs: List<String>): FailureKind {
        val text = logs.joinToString("\n").lowercase()
        return when {
            text.contains("failed to open") && text.contains(".gguf") ||
                text.contains("no such file") ||
                text.contains("missing split") ||
                text.contains("split file") ||
                text.contains("not all splits") ||
                text.contains("permission denied") -> FailureKind.MISSING_FILE_OR_SHARD
            text.contains("invalid argument") ||
                text.contains("unknown argument") ||
                text.contains("error: invalid") ||
                text.contains("argument has been removed") ||
                text.contains("unknown value for") -> FailureKind.INVALID_FLAG
            text.contains("failed to load lora") ||
                text.contains("lora") && text.contains("error") ||
                text.contains("failed to load draft") ||
                text.contains("failed to create mtp") ||
                text.contains("speculative") && (text.contains("fail") || text.contains("error") || text.contains("not compatible")) ||
                text.contains("mmproj") && (text.contains("fail") || text.contains("error")) ||
                text.contains("control vector") && text.contains("fail") -> FailureKind.COMPANION_OR_SPEC
            text.contains("out of memory") ||
                text.contains("failed to allocate") ||
                text.contains("bad_alloc") ||
                text.contains("cl_out_of_resources") ||
                text.contains("cl_mem_object_allocation_failure") ||
                text.contains("max mem alloc size") ||
                text.contains("iova") ||
                text.contains("mmap") && text.contains("fail") ||
                text.contains("failed to create_context") ||
                text.contains("ggml_assert") && text.contains("buf") -> FailureKind.MEMORY_OR_MMAP
            text.contains("0x80000414") ||
                text.contains("ggml-hex:") && text.contains("failed") ||
                text.contains("vk_error") ||
                text.contains("opencl") && (text.contains("error") || text.contains("fail") || text.contains("not available")) ||
                text.contains("clcreate") ||
                text.contains("device not found") ||
                text.contains("invalid device") ||
                text.contains("open session") && text.contains("fail") -> FailureKind.BACKEND_ERROR
            else -> FailureKind.UNKNOWN
        }
    }

    fun extractConciseError(logs: List<String>): String? {
        val errorLines = logs.filter { line ->
            val l = line.lowercase()
            l.contains("error") || l.contains("err ") || l.contains("failed") ||
                l.contains("exception") || l.contains("abort") || l.contains("cannot ") ||
                l.contains("invalid argument") || l.contains("no such file") ||
                l.contains("0x80000414") || l.contains("vk_error") || l.contains("out of memory")
        }
        return errorLines.lastOrNull()?.trim()?.take(220)
            ?: logs.lastOrNull { it.isNotBlank() }?.trim()?.take(220)
    }
}

sealed interface ServerState {
    data object Stopped : ServerState
    data class Starting(val badgeLabel: String, val reason: String) : ServerState
    data class Running(val port: Int, val config: ResolvedLaunchConfig, val detectedHtpArch: String?) : ServerState
    data class Failed(
        val message: String,
        val lastLogs: List<String>,
        val failureKind: FailureKind = FailureKind.UNKNOWN,
        val conciseError: String? = null,
        val config: ResolvedLaunchConfig? = null,
    ) : ServerState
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

    private val _lastProbeOutput = MutableStateFlow("")
    val lastProbeOutput: StateFlow<String> = _lastProbeOutput.asStateFlow()

    fun mergeCapabilitiesFromManifest(manifestCaps: EngineCapabilities) {
        val current = _capabilities.value
        val mergedFlags = current.supportedFlags + manifestCaps.supportedFlags
        val mergedSpecs = (current.speculativeTypes + manifestCaps.speculativeTypes).distinct()
        if (mergedFlags.isEmpty() && mergedSpecs.isEmpty()) return
        val build = maxOf(current.probedAtBuild, manifestCaps.probedAtBuild)
        val features = EngineCapabilities.buildDiscoveredFeatures(
            flags = mergedFlags,
            specTypes = mergedSpecs,
            source = if (current.isProbed) "engine_probe+manifest" else "engine_manifest",
        )
        _capabilities.value = EngineCapabilities(
            supportedFlags = mergedFlags,
            speculativeTypes = mergedSpecs,
            discoveredFeatures = features,
            probedAtBuild = build,
        )
    }

    /**
     * Silently runs `--list-devices` and `--help` on the installed engine plugin APK to discover
     * backend availability and supported CLI flags (e.g. --lora, --control-vector, --mmproj, --fit, future flags)
     * without showing a terminal or requiring a manual benchmark button.
     */
    suspend fun silentProbe(engine: InstalledEngine, baseProfile: HardwareProfile): HardwareProfile =
        withContext(Dispatchers.IO) {
            val envMap = buildMap {
                // Avoid adding /vendor/lib64 to LD_LIBRARY_PATH (breaks Hexagon on Android per llama.cpp#27677).
                put("LD_LIBRARY_PATH", engine.nativeLibDir)
                if (engine.availableHtpArches.isNotEmpty()) {
                    put("ADSP_LIBRARY_PATH", engine.nativeLibDir)
                    put("GGML_HEXAGON_LIBHTP_DIR", engine.nativeLibDir)
                    put("GGML_HEXAGON_DEVICES", "HTP0:0")
                }
            }

            fun runQuick(vararg args: String): String = runCatching {
                val pb = ProcessBuilder(listOf(engine.serverBinary.absolutePath) + args)
                pb.redirectErrorStream(true)
                pb.environment().putAll(envMap)
                val proc = pb.start()
                val outBuf = StringBuilder()
                val reader = Thread {
                    runCatching {
                        BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                            lines.forEach { line ->
                                if (outBuf.length < 256_000) outBuf.appendLine(line)
                            }
                        }
                    }
                }.apply { isDaemon = true; start() }
                val finished = proc.waitFor(10, TimeUnit.SECONDS)
                if (!finished) {
                    proc.destroyForcibly()
                    outBuf.appendLine("[probe timeout after 10s]")
                }
                reader.join(500)
                outBuf.toString()
            }.getOrElse { "[probe error: ${it.message}]" }

            runCatching {
                val helpOut = runQuick("--help")
                if (helpOut.isNotBlank() && !helpOut.startsWith("[probe error")) {
                    val parsed = EngineCapabilities.parseHelpOutput(helpOut, engine.llamaBuild)
                    val cur = _capabilities.value
                    val mergedFlags = parsed.supportedFlags + cur.supportedFlags
                    val mergedSpecs = (parsed.speculativeTypes + cur.speculativeTypes).distinct()
                    _capabilities.value = EngineCapabilities(
                        supportedFlags = mergedFlags,
                        speculativeTypes = mergedSpecs,
                        discoveredFeatures = EngineCapabilities.buildDiscoveredFeatures(mergedFlags, mergedSpecs, "engine_probe"),
                        probedAtBuild = engine.llamaBuild,
                    )
                }

                val out = runQuick("--list-devices")
                _lastProbeOutput.value = out.trim().take(4000)
                val hasHtp = out.contains("HTP0", ignoreCase = true) || out.contains("Hexagon", ignoreCase = true)
                val hasOpenCl = out.contains("GPUOpenCL", ignoreCase = true) || out.contains("OpenCL", ignoreCase = true)
                val hasVulkan = out.contains("Vulkan0", ignoreCase = true)
                val arch = Regex("""Hexagon Arch version (v\d+)""", RegexOption.IGNORE_CASE)
                    .find(out)?.groupValues?.get(1) ?: baseProfile.htpArch
                val hexFailed = out.contains("0x80000414") ||
                    out.contains("failed to open session", ignoreCase = true) ||
                    out.contains("failed to load libcdsprpc", ignoreCase = true)

                baseProfile.copy(
                    htpArch = arch,
                    hexagonProbeOk = hasHtp && !hexFailed,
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
            _state.value = ServerState.Failed(
                message = "エンジン起動に失敗しました: ${e.message}",
                lastLogs = emptyList(),
                failureKind = FailureKind.UNKNOWN,
                conciseError = e.message,
                config = config,
            )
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
                val kind = FailureClassifier.classify(logs)
                val concise = FailureClassifier.extractConciseError(logs)
                _state.value = ServerState.Failed(
                    message = "エンジンが異常終了しました (code=${proc.exitValue()})",
                    lastLogs = logs.takeLast(40),
                    failureKind = kind,
                    conciseError = concise,
                    config = config,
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
        val kind = FailureClassifier.classify(logs)
        val concise = FailureClassifier.extractConciseError(logs)
        _state.value = ServerState.Failed(
            message = "モデルの読み込みがタイムアウトしました",
            lastLogs = logs.takeLast(40),
            failureKind = kind,
            conciseError = concise,
            config = config,
        )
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
