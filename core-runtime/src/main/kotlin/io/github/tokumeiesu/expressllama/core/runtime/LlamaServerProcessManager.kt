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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.file.Files
import java.nio.file.Paths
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
    val SYSTEM_LIB_DIRS = listOf(
        "/system/lib64",
        "/system_ext/lib64",
    )

    val VENDOR_LIB_DIRS = listOf(
        "/vendor/lib64",
        "/system/vendor/lib64",
        "/odm/lib64",
        "/vendor/lib64/egl",
    )

    val STANDARD_VENDOR_LIB_DIRS = VENDOR_LIB_DIRS + listOf("/system/lib64")

    const val SYSTEM_LIBCXX_PATH = "/system/lib64/libc++.so"

    private val MISSING_LIB_REGEX = Regex("""library\s+"([^"]+)"\s+not found""", RegexOption.IGNORE_CASE)

    fun isLinkerFailure(text: String): Boolean =
        text.contains("CANNOT LINK EXECUTABLE", ignoreCase = true) ||
            MISSING_LIB_REGEX.containsMatchIn(text) ||
            text.contains("cannot locate symbol", ignoreCase = true) ||
            text.contains("dlopen failed", ignoreCase = true)

    fun parseMissingLibraries(output: String): List<String> =
        MISSING_LIB_REGEX.findAll(output)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

    fun isSafeLibraryName(name: String): Boolean =
        name.isNotBlank() &&
            !name.contains('/') &&
            !name.contains('\\') &&
            !name.contains("..") &&
            name != "."

    fun findLibraryPath(
        libName: String,
        searchDirs: List<String> = VENDOR_LIB_DIRS + SYSTEM_LIB_DIRS,
        fileExists: (String) -> Boolean = { File(it).isFile },
    ): String? {
        if (!isSafeLibraryName(libName)) return null
        for (dir in searchDirs) {
            val candidate = "${dir.trimEnd('/')}/$libName"
            if (fileExists(candidate)) return candidate
        }
        return null
    }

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

    /**
     * Prepends existing system library directories before vendor directories so older vendor copies
     * (e.g. /vendor/lib64/libc++.so on Treble/GRF Android 17 devices) never shadow platform libraries
     * required by /system/lib64/liblog.so or other system libraries.
     */
    fun withSystemDirsFirst(
        vendorDirs: List<String>,
        dirExists: (String) -> Boolean = { File(it).isDirectory },
    ): List<String> = (SYSTEM_LIB_DIRS.filter(dirExists) + vendorDirs.filter { it.isNotBlank() }).distinct()

    fun resolvePreloadLibCxx(fileExists: (String) -> Boolean = { File(it).isFile }): String? =
        SYSTEM_LIBCXX_PATH.takeIf(fileExists)

    fun clearShimDir(shimDir: File) {
        runCatching {
            if (shimDir.exists()) {
                shimDir.listFiles()?.forEach { runCatching { it.delete() } }
            }
            shimDir.mkdirs()
        }
    }

    fun populateShimDir(
        shimDir: File,
        missingLibs: List<String>,
        alreadyLinked: Set<String> = emptySet(),
        searchDirs: List<String> = VENDOR_LIB_DIRS + SYSTEM_LIB_DIRS,
        fileExists: (String) -> Boolean = { File(it).isFile },
        createSymlink: (target: String, linkPath: String) -> Boolean = ::defaultCreateSymlink,
    ): List<String> {
        if (!runCatching { shimDir.mkdirs(); shimDir.isDirectory }.getOrDefault(false)) return emptyList()
        val added = mutableListOf<String>()
        for (lib in missingLibs) {
            if (lib in alreadyLinked || !isSafeLibraryName(lib)) continue
            val target = findLibraryPath(lib, searchDirs, fileExists) ?: continue
            val linkFile = File(shimDir, lib)
            if (createSymlink(target, linkFile.absolutePath)) {
                added += lib
            }
        }
        return added
    }

    internal fun defaultCreateSymlink(target: String, linkPath: String): Boolean = runCatching {
        val link = Paths.get(linkPath)
        if (Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            Files.delete(link)
        }
        Files.createSymbolicLink(link, Paths.get(target))
        true
    }.getOrDefault(false)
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
                text.contains("not a directory") ||
                text.contains("missing split") ||
                text.contains("split file") ||
                text.contains("not all splits") ||
                text.contains("permission denied") -> FailureKind.MISSING_FILE_OR_SHARD
            text.contains("invalid argument") ||
                text.contains("unknown argument") ||
                text.contains("error while handling argument") ||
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
            // OpenCL kernel/sub-buffer errors (e.g. status error -30 / CL_INVALID_VALUE in mul_mat_id.cpp)
            // must be classified as BACKEND_ERROR before memory heuristics so MoE OpenCL recovery runs.
            text.contains("ggml_opencl: status error") ||
                text.contains("ggml_cl_mul_mat_id") ||
                text.contains("mul_mat_id.cpp") ||
                text.contains("cl_invalid_value") ||
                text.contains("0x80000414") ||
                text.contains("ggml-hex:") && text.contains("failed") ||
                text.contains("vk_error") ||
                text.contains("opencl") && (text.contains("error") || text.contains("fail") || text.contains("not available")) ||
                text.contains("clcreate") ||
                text.contains("device not found") ||
                text.contains("invalid device") ||
                text.contains("open session") && text.contains("fail") -> FailureKind.BACKEND_ERROR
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
            else -> FailureKind.UNKNOWN
        }
    }

    fun isOpenClMoeKernelCrash(logs: List<String>): Boolean {
        val text = logs.joinToString("\n").lowercase()
        return text.contains("mul_mat_id") ||
            text.contains("ggml_cl_mul_mat_id") ||
            text.contains("ggml_opencl: status error -30") ||
            text.contains("cl_invalid_value")
    }

    fun extractConciseError(logs: List<String>): String? {
        val errorLines = logs.filter { line ->
            val l = line.lowercase()
            l.contains("cannot link executable") || l.contains("cannot locate symbol") ||
                l.contains("not found") ||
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
    data class Running(
        val port: Int,
        val config: ResolvedLaunchConfig,
        val detectedHtpArch: String?,
        val apiKey: String? = null,
    ) : ServerState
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

    private val _lastLogLine = MutableStateFlow("")
    val lastLogLine: StateFlow<String> = _lastLogLine.asStateFlow()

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
     * Multi-strategy silent probe that handles Android bionic namespace isolation and
     * Treble/GRF platform-vs-vendor ABI mismatches (e.g. Android 17 /system/lib64/liblog.so
     * requiring _ZNSt3__113__hash_memoryEPKvm shadowed by older /vendor/lib64/libc++.so):
     * 1) Clean LD_LIBRARY_PATH (engine nativeLibDir only) to preserve Hexagon FastRPC HAL fallback (llama.cpp#27677).
     * 2) On missing DT_NEEDED libs, surgical symlink shim dir (only the missing libraries, no /vendor/lib64 on LD_LIBRARY_PATH).
     * 3) System-first + vendor LD_LIBRARY_PATH (/system/lib64:/system_ext/lib64:/vendor/lib64) so vendor libs never shadow system libs.
     * 4) Vendor LD_LIBRARY_PATH + LD_PRELOAD=/system/lib64/libc++.so as last-resort fallback.
     * Never commits a failing linker configuration to HardwareProfile.
     */
    private fun executablePrefix(engine: InstalledEngine): List<String> =
        if (engine.isInApp && android.os.Build.VERSION.SDK_INT >= 29 && File("/system/bin/linker64").isFile) {
            listOf("/system/bin/linker64", engine.serverBinary.absolutePath)
        } else {
            listOf(engine.serverBinary.absolutePath)
        }

    suspend fun silentProbe(
        engine: InstalledEngine,
        baseProfile: HardwareProfile,
        shimDir: File? = null,
    ): HardwareProfile = withContext(Dispatchers.IO) {
        fun runQuick(envMap: Map<String, String>, args: Array<out String>): String = runCatching {
            val pb = ProcessBuilder(executablePrefix(engine) + args)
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

        probeWithRunner(
            engine = engine,
            baseProfile = baseProfile,
            shimDir = shimDir,
            runQuick = ::runQuick,
        )
    }

    internal data class ProbeCandidate(
        val label: String,
        val extraDirs: List<String>,
        val extraEnv: Map<String, String>,
        val env: Map<String, String>,
        val parsed: ParsedDeviceProbe,
        val output: String,
    ) {
        val htpOk: Boolean get() = !parsed.linkFailed && parsed.hasHtp && !parsed.hexFailed
        val openClOk: Boolean get() = !parsed.linkFailed && parsed.hasOpenCl
        val vulkanOk: Boolean get() = !parsed.linkFailed && parsed.hasVulkan
    }

    internal fun probeWithRunner(
        engine: InstalledEngine,
        baseProfile: HardwareProfile,
        shimDir: File? = null,
        runQuick: (envMap: Map<String, String>, args: Array<out String>) -> String,
        fileExists: (String) -> Boolean = { File(it).isFile },
        dirExists: (String) -> Boolean = { File(it).isDirectory },
        createSymlink: (target: String, linkPath: String) -> Boolean = DynamicLinkerResolver::defaultCreateSymlink,
    ): HardwareProfile {
        fun makeEnv(extraDirs: List<String>, extraEnv: Map<String, String> = emptyMap()): Map<String, String> = buildMap {
            val dirs = (listOf(engine.nativeLibDir) + extraDirs).distinct()
            put("LD_LIBRARY_PATH", dirs.joinToString(":"))
            if (engine.availableHtpArches.isNotEmpty()) {
                put("ADSP_LIBRARY_PATH", engine.nativeLibDir)
                put("GGML_HEXAGON_LIBHTP_DIR", engine.nativeLibDir)
                put("GGML_HEXAGON_DEVICES", "HTP0:0")
            }
            extraEnv.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) put(k, v) }
        }

        fun tryShim(
            initialMissing: List<String>,
            searchDirs: List<String>,
            logBuf: StringBuilder,
        ): ProbeCandidate? {
            if (shimDir == null || initialMissing.isEmpty()) return null
            DynamicLinkerResolver.clearShimDir(shimDir)
            val linked = linkedSetOf<String>()
            var pending = initialMissing
            var lastCandidate: ProbeCandidate? = null

            for (hop in 0 until 6) {
                val added = DynamicLinkerResolver.populateShimDir(
                    shimDir = shimDir,
                    missingLibs = pending,
                    alreadyLinked = linked,
                    searchDirs = searchDirs,
                    fileExists = fileExists,
                    createSymlink = createSymlink,
                )
                if (added.isEmpty()) break
                linked.addAll(added)

                val shimDirs = listOf(shimDir.absolutePath)
                val shimEnv = makeEnv(shimDirs)
                val shimOut = runQuick(shimEnv, arrayOf("--list-devices"))
                val parsed = parseDeviceProbeOutput(shimOut, baseProfile.htpArch)
                val label = "shim:${linked.joinToString(",")}"
                val snipLimit = if (parsed.linkFailed) 650 else 900
                logBuf.appendLine("\n[$label]")
                logBuf.appendLine(shimOut.trim().take(snipLimit))
                lastCandidate = ProbeCandidate(label, shimDirs, emptyMap(), shimEnv, parsed, shimOut)

                if (!parsed.linkFailed) return lastCandidate
                val nextMissing = DynamicLinkerResolver.parseMissingLibraries(shimOut)
                    .filterNot { it in linked }
                if (nextMissing.isEmpty()) return lastCandidate
                pending = nextMissing
            }
            return lastCandidate
        }

        fun trySysVendor(
            initialVendorDirs: List<String>,
            logBuf: StringBuilder,
        ): ProbeCandidate? {
            val existingSystemDirs = DynamicLinkerResolver.SYSTEM_LIB_DIRS.filter(dirExists)
            var currentVendorDirs = initialVendorDirs.filter { it.isNotBlank() && it !in existingSystemDirs }
            var lastCandidate: ProbeCandidate? = null

            for (hop in 0 until 2) {
                val orderedDirs = DynamicLinkerResolver.withSystemDirsFirst(currentVendorDirs, dirExists)
                if (orderedDirs.isEmpty()) return lastCandidate
                val env = makeEnv(orderedDirs)
                val out = runQuick(env, arrayOf("--list-devices"))
                val parsed = parseDeviceProbeOutput(out, baseProfile.htpArch)
                val label = "sys+vendor:${orderedDirs.joinToString(",")}"
                val snipLimit = if (parsed.linkFailed) 650 else 900
                logBuf.appendLine("\n[$label]")
                logBuf.appendLine(out.trim().take(snipLimit))
                lastCandidate = ProbeCandidate(label, orderedDirs, emptyMap(), env, parsed, out)

                if (!parsed.linkFailed) return lastCandidate
                val nextMissing = DynamicLinkerResolver.parseMissingLibraries(out)
                val extraDirs = DynamicLinkerResolver.resolveVendorDirsFor(
                    missingLibs = nextMissing,
                    searchDirs = DynamicLinkerResolver.VENDOR_LIB_DIRS,
                    fileExists = fileExists,
                ).filterNot { it in orderedDirs }
                if (extraDirs.isEmpty()) return lastCandidate
                currentVendorDirs = (currentVendorDirs + extraDirs).distinct()
            }
            return lastCandidate
        }

        fun tryVendorWithPreload(
            vendorDirs: List<String>,
            logBuf: StringBuilder,
        ): ProbeCandidate? {
            val preloadPath = DynamicLinkerResolver.resolvePreloadLibCxx(fileExists) ?: return null
            if (vendorDirs.isEmpty()) return null
            val extraEnv = mapOf("LD_PRELOAD" to preloadPath)
            val env = makeEnv(vendorDirs, extraEnv)
            val out = runQuick(env, arrayOf("--list-devices"))
            val parsed = parseDeviceProbeOutput(out, baseProfile.htpArch)
            val label = "vendor+preload:${vendorDirs.joinToString(",")}"
            val snipLimit = if (parsed.linkFailed) 650 else 900
            logBuf.appendLine("\n[$label]")
            logBuf.appendLine(out.trim().take(snipLimit))
            return ProbeCandidate(label, vendorDirs, extraEnv, env, parsed, out)
        }

        return runCatching {
            val cleanEnv = makeEnv(emptyList())
            val probeOut = runQuick(cleanEnv, arrayOf("--list-devices"))
            val parsedClean = parseDeviceProbeOutput(probeOut, baseProfile.htpArch)
            val combinedLog = StringBuilder("[clean]\n").appendLine(probeOut.trim().take(if (parsedClean.linkFailed) 650 else 1200))

            var chosenEnv: Map<String, String>? = null
            var extraLibDirs = emptyList<String>()
            var hexagonExtraLibDirs = emptyList<String>()
            var extraEnv = emptyMap<String, String>()
            var htpFinalOk = false
            var openClFinalOk = false
            var vulkanFinalOk = false
            var detectedArch = parsedClean.htpArch
            var summary = "clean"
            var vulkanErrorSeen = probeOut.contains("VK_ERROR")

            val htpCleanOk = !parsedClean.linkFailed && parsedClean.hasHtp && !parsedClean.hexFailed

            if (!parsedClean.linkFailed) {
                chosenEnv = cleanEnv
                htpFinalOk = htpCleanOk
                openClFinalOk = parsedClean.hasOpenCl
                vulkanFinalOk = parsedClean.hasVulkan

                if (!parsedClean.hasOpenCl && baseProfile.isSnapdragon) {
                    // Some Snapdragon builds softly skip OpenCL when vendor libOpenCL.so is unreachable.
                    val openClLibs = listOf("libOpenCL.so")
                    val openClDirs = DynamicLinkerResolver.resolveVendorDirsFor(
                        missingLibs = openClLibs,
                        searchDirs = DynamicLinkerResolver.VENDOR_LIB_DIRS,
                        fileExists = fileExists,
                    )
                    val shimCand = tryShim(
                        initialMissing = openClLibs,
                        searchDirs = DynamicLinkerResolver.VENDOR_LIB_DIRS + DynamicLinkerResolver.SYSTEM_LIB_DIRS,
                        logBuf = combinedLog,
                    )
                    val workingSoftCand = if (shimCand != null && shimCand.openClOk) {
                        shimCand
                    } else if (openClDirs.isNotEmpty()) {
                        trySysVendor(openClDirs, combinedLog)?.takeIf { it.openClOk }
                    } else {
                        null
                    }
                    if (workingSoftCand != null) {
                        extraLibDirs = workingSoftCand.extraDirs
                        extraEnv = workingSoftCand.extraEnv
                        openClFinalOk = true
                        htpFinalOk = htpCleanOk || workingSoftCand.htpOk
                        vulkanFinalOk = vulkanFinalOk || workingSoftCand.vulkanOk
                        detectedArch = detectedArch ?: workingSoftCand.parsed.htpArch
                        vulkanErrorSeen = vulkanErrorSeen && workingSoftCand.output.contains("VK_ERROR")
                        summary = "clean(HTP=$htpCleanOk)+${workingSoftCand.label}(OpenCL=true)"
                    }
                }
            } else {
                val missing = DynamicLinkerResolver.parseMissingLibraries(probeOut)
                val resolvedVendorDirs = DynamicLinkerResolver.resolveVendorDirsFor(
                    missingLibs = missing,
                    searchDirs = DynamicLinkerResolver.VENDOR_LIB_DIRS,
                    fileExists = fileExists,
                )
                val vendorDirs = if (resolvedVendorDirs.isNotEmpty()) {
                    resolvedVendorDirs
                } else {
                    DynamicLinkerResolver.VENDOR_LIB_DIRS.filter(dirExists)
                }

                val working = mutableListOf<ProbeCandidate>()
                val shimCand = tryShim(
                    initialMissing = missing,
                    searchDirs = DynamicLinkerResolver.VENDOR_LIB_DIRS + DynamicLinkerResolver.SYSTEM_LIB_DIRS,
                    logBuf = combinedLog,
                )
                if (shimCand != null && !shimCand.parsed.linkFailed) {
                    working += shimCand
                }

                val needMoreBackends = working.isEmpty() ||
                    (baseProfile.isSnapdragon && !(working.any { it.openClOk } && working.any { it.htpOk }))
                if (needMoreBackends && vendorDirs.isNotEmpty()) {
                    val sysVendorCand = trySysVendor(vendorDirs, combinedLog)
                    if (sysVendorCand != null && !sysVendorCand.parsed.linkFailed) {
                        working += sysVendorCand
                    }
                }

                if (working.isEmpty() && vendorDirs.isNotEmpty()) {
                    val preloadCand = tryVendorWithPreload(vendorDirs, combinedLog)
                    if (preloadCand != null && !preloadCand.parsed.linkFailed) {
                        working += preloadCand
                    }
                }

                if (working.isNotEmpty()) {
                    val bestGeneral = working.firstOrNull { it.openClOk }
                        ?: working.firstOrNull { it.vulkanOk }
                        ?: working.firstOrNull { it.htpOk }
                        ?: working.first()
                    val bestHtp = working.firstOrNull { it.htpOk }

                    chosenEnv = bestGeneral.env
                    extraLibDirs = bestGeneral.extraDirs
                    extraEnv = bestGeneral.extraEnv
                    if (bestHtp != null && bestHtp.extraDirs != bestGeneral.extraDirs) {
                        hexagonExtraLibDirs = bestHtp.extraDirs
                    }
                    htpFinalOk = bestHtp != null
                    openClFinalOk = working.any { it.openClOk }
                    vulkanFinalOk = working.any { it.vulkanOk }
                    detectedArch = bestHtp?.parsed?.htpArch ?: bestGeneral.parsed.htpArch ?: detectedArch
                    vulkanErrorSeen = bestGeneral.output.contains("VK_ERROR") &&
                        working.none { it.vulkanOk && !it.output.contains("VK_ERROR") }

                    val hexNote = if (hexagonExtraLibDirs.isNotEmpty()) " htp=${bestHtp!!.label}" else ""
                    summary = "missing=${missing.joinToString(",")} -> ${bestGeneral.label}$hexNote"
                } else {
                    summary = "failed(missing=${missing.joinToString(",")})"
                }
            }

            _lastProbeOutput.value = combinedLog.toString().trim().take(4000)

            // Run --help using a working linker environment so EngineCapabilities always populates.
            if (chosenEnv != null) {
                val helpOut = runQuick(chosenEnv, arrayOf("--help"))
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
            }

            baseProfile.copy(
                htpArch = detectedArch ?: baseProfile.htpArch,
                hexagonProbeOk = htpFinalOk,
                openClProbeOk = openClFinalOk,
                vulkanProbeOk = vulkanFinalOk && (baseProfile.isMaliOrNonQualcommGpu || !vulkanErrorSeen),
                extraLibDirs = extraLibDirs,
                hexagonExtraLibDirs = hexagonExtraLibDirs,
                extraEnv = extraEnv,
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

        val safeArgs = config.cliArgs.toMutableList()
        val slotIdx = safeArgs.indexOf("--slot-save-path")
        if (slotIdx >= 0 && slotIdx + 1 < safeArgs.size) {
            val slotDir = File(safeArgs[slotIdx + 1])
            val ok = runCatching { slotDir.mkdirs(); slotDir.isDirectory }.getOrDefault(false)
            if (!ok) {
                safeArgs.removeAt(slotIdx + 1)
                safeArgs.removeAt(slotIdx)
            }
        }
        val cmd = executablePrefix(engine) + safeArgs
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
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty()) _lastLogLine.value = trimmed.take(140)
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
            val readyCode = runCatching {
                val req = Request.Builder()
                    .url(healthUrl)
                    .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
                    .build()
                httpClient.newCall(req).execute().use { it.code }
            }.getOrDefault(0)
            if (readyCode in 200..299 && proc.isAlive) {
                // Verify authenticated /props matches THIS process's apiKey so we never attach to a stale orphan server.
                val propsResult = fetchServerPropsWithStatus(port, apiKey)
                if (propsResult.first == 401) {
                    stop()
                    val logs = synchronized(logRing) { logRing.toList() }
                    _state.value = ServerState.Failed(
                        message = "ローカルサーバーの認証キー不一致を検出しました（古いプロセスがポートを占有中）",
                        lastLogs = logs.takeLast(40),
                        failureKind = FailureKind.BACKEND_ERROR,
                        conciseError = "HTTP 401 on /props for port $port",
                        config = config,
                    )
                    return@withContext false
                }
                _serverProps.value = propsResult.second
                _state.value = ServerState.Running(port, config, _telemetry.value.detectedHtpArch, apiKey)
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

    suspend fun fetchServerProps(port: Int, apiKey: String? = null): ServerProps? =
        fetchServerPropsWithStatus(port, apiKey).second

    private suspend fun fetchServerPropsWithStatus(port: Int, apiKey: String? = null): Pair<Int, ServerProps?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("http://127.0.0.1:$port/props")
                    .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use resp.code to null
                    resp.code to ServerProps.parseJson(resp.body?.string().orEmpty())
                }
            }.getOrDefault(0 to null)
        }

    /** Saves slot KV cache via llama-server POST /slots/{slotId}?action=save (requires --slot-save-path). */
    suspend fun saveSlot(port: Int, apiKey: String? = null, slotId: Int = 0, fileName: String = "slot-0.bin"): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = """{"filename":"$fileName"}""".toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("http://127.0.0.1:$port/slots/$slotId?action=save")
                    .post(body)
                    .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
                    .build()
                httpClient.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
        }

    /** Restores slot KV cache via llama-server POST /slots/{slotId}?action=restore. */
    suspend fun restoreSlot(port: Int, apiKey: String? = null, slotId: Int = 0, fileName: String = "slot-0.bin"): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = """{"filename":"$fileName"}""".toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("http://127.0.0.1:$port/slots/$slotId?action=restore")
                    .post(body)
                    .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
                    .build()
                httpClient.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
        }

    /** Checks llama-server /props `is_sleeping` status without waking a sleeping server. */
    suspend fun isSleeping(port: Int, apiKey: String? = null): Boolean =
        fetchServerProps(port, apiKey)?.isSleeping == true

    /**
     * Attempts router-mode unload first (`POST /models/unload?wait=1`) when supported;
     * otherwise cleanly stops the server process to release 100% of RAM/VRAM for diffusion.cpp.
     */
    suspend fun sleepOrUnloadForMemory(port: Int, apiKey: String? = null, modelId: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            if (isSleeping(port, apiKey)) return@withContext true
            if (!modelId.isNullOrBlank()) {
                val unloaded = runCatching {
                    val body = """{"model":"$modelId"}""".toRequestBody("application/json; charset=utf-8".toMediaType())
                    val req = Request.Builder()
                        .url("http://127.0.0.1:$port/models/unload?wait=1")
                        .post(body)
                        .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
                        .build()
                    httpClient.newCall(req).execute().use { it.isSuccessful }
                }.getOrDefault(false)
                if (unloaded) return@withContext true
            }
            stop()
            true
        }

    fun attachExternalRunning(
        config: ResolvedLaunchConfig,
        port: Int,
        apiKey: String? = null,
        detectedHtpArch: String? = null,
        props: ServerProps? = null,
    ) {
        stop()
        _serverProps.value = props
        _state.value = ServerState.Running(port, config, detectedHtpArch, apiKey)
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
