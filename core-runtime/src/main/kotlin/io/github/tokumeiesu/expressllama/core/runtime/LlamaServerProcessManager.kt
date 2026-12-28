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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

enum class FailureKind {
    LINKER_ERROR,
    MISSING_FILE_OR_SHARD,
    INVALID_FLAG,
    COMPANION_OR_SPEC,
    MEMORY_OR_MMAP,
    BACKEND_ERROR,
    UNKNOWN,
}

/**
 * Generically parses Android bionic linker errors (`library "<name>" not found`) and discovers
 * which standard vendor/system library directories provide those libraries at runtime.
 * Avoids hardcoding specific vendor library names so future llama.cpp backends self-heal too.
 */
object DynamicLinkerResolver {
    val STANDARD_VENDOR_LIB_DIRS = listOf(
        "/vendor/lib64",
        "/system/vendor/lib64",
        "/odm/lib64",
        "/vendor/lib64/egl",
        "/system/lib64",
    )

    private val MISSING_LIB_REGEX = Regex("""library\s+"([^"]+)"\s+not found""", RegexOption.IGNORE_CASE)

    fun isLinkerFailure(text: String): Boolean =
        text.contains("CANNOT LINK EXECUTABLE", ignoreCase = true) ||
            MISSING_LIB_REGEX.containsMatchIn(text) ||
            text.contains("dlopen failed", ignoreCase = true)

    fun parseMissingLibraries(output: String): List<String> =
        MISSING_LIB_REGEX.findAll(output)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

    fun resolveVendorDirsFor(
        missingLibs: List<String>,
        searchDirs: List<String> = STANDARD_VENDOR_LIB_DIRS,
        fileExists: (String) -> Boolean = { File(it).isFile },
    ): List<String> {
        val found = linkedSetOf<String>()
        for (lib in missingLibs) {
            for (dir in searchDirs) {
                val candidate = "${dir.trimEnd('/')}/$lib"
                if (fileExists(candidate)) {
                    found += dir
                    break
                }
            }
        }
        return found.toList()
    }
}

/**
 * Live model/template capabilities reported by llama-server's GET /props endpoint.
 */
data class ServerProps(
    val reasoningEffortLevels: List<String> = emptyList(),
    val supportsReasoningEffort: Boolean = false,
    val supportsEnableThinking: Boolean = false,
    val supportsTools: Boolean = false,
    val supportsVision: Boolean = false,
    val supportsAudio: Boolean = false,
    val slotContextSize: Int = 0,
    val isSleeping: Boolean = false,
) {
    /** Choices offered to the user in the chat composer thinking-effort pill. */
    val selectableEffortLevels: List<String>
        get() = when {
            reasoningEffortLevels.isNotEmpty() -> reasoningEffortLevels
            supportsEnableThinking -> listOf("off", "on")
            else -> emptyList()
        }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun parseJson(raw: String): ServerProps? = runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val caps = root["chat_template_caps"]?.jsonObject
            val levels = caps?.get("reasoning_effort_levels")?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            val supportsEffort = caps?.get("supports_reasoning_effort")?.jsonPrimitive?.booleanOrNull ?: levels.isNotEmpty()
            val supportsTools = caps?.get("supports_tools")?.jsonPrimitive?.booleanOrNull ?: false
            val template = root["chat_template"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val supportsEnableThinking = template.contains("enable_thinking", ignoreCase = true)
            val modalities = root["modalities"]?.jsonObject
            val vision = modalities?.get("vision")?.jsonPrimitive?.booleanOrNull ?: false
            val audio = modalities?.get("audio")?.jsonPrimitive?.booleanOrNull ?: false
            val nCtx = root["default_generation_settings"]?.jsonObject
                ?.get("n_ctx")?.jsonPrimitive?.intOrNull ?: 0
            val sleeping = root["is_sleeping"]?.jsonPrimitive?.booleanOrNull ?: false

            ServerProps(
                reasoningEffortLevels = levels,
                supportsReasoningEffort = supportsEffort,
                supportsEnableThinking = supportsEnableThinking,
                supportsTools = supportsTools,
                supportsVision = vision,
                supportsAudio = audio,
                slotContextSize = nCtx,
                isSleeping = sleeping,
            )
        }.getOrNull()
    }
}

object FailureClassifier {
    fun classify(logs: List<String>): FailureKind {
        val text = logs.joinToString("\n").lowercase()
        return when {
            DynamicLinkerResolver.isLinkerFailure(text) -> FailureKind.LINKER_ERROR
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
            l.contains("cannot link executable") || l.contains("not found") ||
                l.contains("error") || l.contains("err ") || l.contains("failed") ||
                l.contains("exception") || l.contains("abort") || l.contains("cannot ") ||
                l.contains("invalid argument") || l.contains("no such file") ||
                l.contains("0x80000414") || l.contains("vk_error") || l.contains("out of memory")
        }
        return errorLines.lastOrNull()?.trim()?.take(240)
            ?: logs.lastOrNull { it.isNotBlank() }?.trim()?.take(240)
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

    private val _serverProps = MutableStateFlow<ServerProps?>(null)
    val serverProps: StateFlow<ServerProps?> = _serverProps.asStateFlow()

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

    internal data class ParsedDeviceProbe(
        val linkFailed: Boolean,
        val hasHtp: Boolean,
        val hasOpenCl: Boolean,
        val hasVulkan: Boolean,
        val htpArch: String?,
        val hexFailed: Boolean,
    )

    internal fun parseDeviceProbeOutput(out: String, fallbackArch: String?): ParsedDeviceProbe {
        val linkFailed = DynamicLinkerResolver.isLinkerFailure(out)
        val hasHtp = !linkFailed && (
            Regex("""\bHTP\d+""", RegexOption.IGNORE_CASE).containsMatchIn(out) ||
                Regex("""\bHexagon\b""", RegexOption.IGNORE_CASE).containsMatchIn(out)
            )
        val hasOpenCl = !linkFailed && (
            Regex("""\bGPUOpenCL\b""").containsMatchIn(out) ||
                Regex("""ggml_opencl:\s*device:""", RegexOption.IGNORE_CASE).containsMatchIn(out)
            )
        val hasVulkan = !linkFailed && Regex("""\bVulkan\d+\b""").containsMatchIn(out)
        val arch = Regex("""Hexagon Arch version (v\d+)""", RegexOption.IGNORE_CASE)
            .find(out)?.groupValues?.get(1) ?: fallbackArch
        val hexFailed = out.contains("0x80000414") ||
            out.contains("failed to open session", ignoreCase = true) ||
            out.contains("failed to load libcdsprpc", ignoreCase = true) ||
            out.contains("error 0x72", ignoreCase = true)
        return ParsedDeviceProbe(linkFailed, hasHtp, hasOpenCl, hasVulkan, arch, hexFailed)
    }

    /**
     * Dual-pass silent probe:
     * 1) Runs with clean LD_LIBRARY_PATH (engine nativeLibDir only) to preserve Hexagon FastRPC HAL fallback (llama.cpp#27677).
     * 2) If bionic reports missing DT_NEEDED libraries (e.g. libOpenCL.so on Android 16/17), dynamically discovers
     *    the vendor/system library directories that provide them and re-probes cleanly without hardcoding library names.
     */
    suspend fun silentProbe(engine: InstalledEngine, baseProfile: HardwareProfile): HardwareProfile =
        withContext(Dispatchers.IO) {
            fun makeEnv(extraDirs: List<String>): Map<String, String> = buildMap {
                val dirs = (listOf(engine.nativeLibDir) + extraDirs).distinct()
                put("LD_LIBRARY_PATH", dirs.joinToString(":"))
                if (engine.availableHtpArches.isNotEmpty()) {
                    put("ADSP_LIBRARY_PATH", engine.nativeLibDir)
                    put("GGML_HEXAGON_LIBHTP_DIR", engine.nativeLibDir)
                    put("GGML_HEXAGON_DEVICES", "HTP0:0")
                }
            }

            fun runQuick(envMap: Map<String, String>, vararg args: String): String = runCatching {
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
                val cleanEnv = makeEnv(emptyList())
                var probeOut = runQuick(cleanEnv, "--list-devices")
                var parsedClean = parseDeviceProbeOutput(probeOut, baseProfile.htpArch)
                var chosenEnv = cleanEnv
                var extraLibDirs = emptyList<String>()
                var summary = "clean"
                val combinedLog = StringBuilder("[clean]\n").appendLine(probeOut.trim().take(1800))

                var parsedFinal = parsedClean

                if (parsedClean.linkFailed) {
                    val missing = DynamicLinkerResolver.parseMissingLibraries(probeOut)
                    val resolvedDirs = DynamicLinkerResolver.resolveVendorDirsFor(missing)
                    val fallbackDirs = if (resolvedDirs.isNotEmpty()) {
                        resolvedDirs
                    } else {
                        DynamicLinkerResolver.STANDARD_VENDOR_LIB_DIRS.filter { File(it).isDirectory }
                    }
                    if (fallbackDirs.isNotEmpty()) {
                        val vendorEnv = makeEnv(fallbackDirs)
                        val retryOut = runQuick(vendorEnv, "--list-devices")
                        val parsedRetry = parseDeviceProbeOutput(retryOut, baseProfile.htpArch)
                        combinedLog.appendLine("\n[vendor:${fallbackDirs.joinToString(",")}]")
                        combinedLog.appendLine(retryOut.trim().take(1800))
                        extraLibDirs = fallbackDirs
                        chosenEnv = vendorEnv
                        parsedFinal = parsedRetry
                        summary = "missing=${missing.joinToString(",")} -> added=${fallbackDirs.joinToString(",")}"
                    }
                } else if (!parsedClean.hasOpenCl && baseProfile.isSnapdragon) {
                    // Some Snapdragon builds softly skip OpenCL when vendor libOpenCL.so is unreachable.
                    val openClDirs = DynamicLinkerResolver.resolveVendorDirsFor(listOf("libOpenCL.so"))
                    if (openClDirs.isNotEmpty()) {
                        val vendorEnv = makeEnv(openClDirs)
                        val retryOut = runQuick(vendorEnv, "--list-devices")
                        val parsedRetry = parseDeviceProbeOutput(retryOut, baseProfile.htpArch)
                        if (parsedRetry.hasOpenCl) {
                            combinedLog.appendLine("\n[opencl-vendor:${openClDirs.joinToString(",")}]")
                            combinedLog.appendLine(retryOut.trim().take(1200))
                            extraLibDirs = openClDirs
                            parsedFinal = parsedClean.copy(
                                hasOpenCl = true,
                                hasHtp = parsedClean.hasHtp || parsedRetry.hasHtp,
                                hexFailed = if (parsedClean.hasHtp) parsedClean.hexFailed else parsedRetry.hexFailed,
                            )
                            summary = "clean(HTP=${parsedClean.hasHtp})+vendor(OpenCL=true)"
                        }
                    }
                }

                _lastProbeOutput.value = combinedLog.toString().trim().take(4000)

                // Run --help using the working linker environment so EngineCapabilities always populates!
                val helpOut = runQuick(chosenEnv, "--help")
                if (helpOut.isNotBlank() && !helpOut.startsWith("[probe error") && !DynamicLinkerResolver.isLinkerFailure(helpOut)) {
                    val parsedHelp = EngineCapabilities.parseHelpOutput(helpOut, engine.llamaBuild)
                    val cur = _capabilities.value
                    val mergedFlags = parsedHelp.supportedFlags + cur.supportedFlags
                    val mergedSpecs = (parsedHelp.speculativeTypes + cur.speculativeTypes).distinct()
                    _capabilities.value = EngineCapabilities(
                        supportedFlags = mergedFlags,
                        speculativeTypes = mergedSpecs,
                        discoveredFeatures = EngineCapabilities.buildDiscoveredFeatures(mergedFlags, mergedSpecs, "engine_probe"),
                        probedAtBuild = engine.llamaBuild,
                    )
                }

                val htpCleanOk = parsedClean.hasHtp && !parsedClean.hexFailed
                val htpFinalOk = htpCleanOk || (parsedFinal.hasHtp && !parsedFinal.hexFailed)
                baseProfile.copy(
                    htpArch = parsedFinal.htpArch ?: parsedClean.htpArch ?: baseProfile.htpArch,
                    hexagonProbeOk = htpFinalOk,
                    openClProbeOk = parsedFinal.hasOpenCl,
                    vulkanProbeOk = (parsedFinal.hasVulkan || parsedClean.hasVulkan) &&
                        (baseProfile.isMaliOrNonQualcommGpu || !probeOut.contains("VK_ERROR")),
                    extraLibDirs = extraLibDirs,
                    hexagonRequiresCleanEnv = htpCleanOk && extraLibDirs.isNotEmpty(),
                    linkerProbeSummary = summary,
                )
            }.getOrDefault(baseProfile)
        }

    suspend fun start(
        engine: InstalledEngine,
        config: ResolvedLaunchConfig,
        port: Int,
        apiKey: String? = null,
        timeoutMs: Long = 120_000L,
    ): Boolean = withContext(Dispatchers.IO) {
        stop()
        logRing.clear()
        _telemetry.value = RuntimeTelemetry()
        _serverProps.value = null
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
                _serverProps.value = fetchServerProps(port, apiKey)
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

    suspend fun fetchServerProps(port: Int, apiKey: String? = null): ServerProps? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("http://127.0.0.1:$port/props")
                .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                ServerProps.parseJson(resp.body?.string().orEmpty())
            }
        }.getOrNull()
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
        _serverProps.value = null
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
