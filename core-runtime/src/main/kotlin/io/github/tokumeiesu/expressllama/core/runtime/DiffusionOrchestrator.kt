package io.github.tokumeiesu.expressllama.core.runtime

import android.content.Context
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.TimeUnit

data class DiffusionCapabilities(
    val isProbed: Boolean = false,
    val supportedFlags: Set<String> = emptySet(),
    val supportsDiffusionFa: Boolean = false,
    val supportsFlashAttn: Boolean = false,
    val supportsVaeTiling: Boolean = false,
    val supportsVaeConvDirect: Boolean = false,
    val supportsDiffusionConvDirect: Boolean = false,
    val supportsMmap: Boolean = false,
    val supportsClipOnCpu: Boolean = false,
    val supportsVaeOnCpu: Boolean = false,
    val supportsOffloadToCpu: Boolean = false,
    val supportsVulkanBackend: Boolean = false,
) {
    fun displaySummary(): String = buildList {
        if (supportsVulkanBackend) add("Vulkan")
        if (supportsDiffusionFa || supportsFlashAttn) add("FlashAttn")
        if (supportsVaeTiling) add("VAEタイル")
        if (supportsMmap) add("mmap")
        if (supportsOffloadToCpu) add("CPUオフロード")
    }.ifEmpty { listOf("CPU") }.joinToString(" / ")

    companion object {
        val DEFAULT = DiffusionCapabilities()
        private val FLAG_REGEX = Regex("""(?<![A-Za-z0-9])(--[a-z][a-z0-9-]*|-[a-zA-Z]{1,3})(?=[\s,=/\]]|$)""")

        fun parseHelpOutput(helpText: String, backends: Set<String>, hardwareVulkanOk: Boolean): DiffusionCapabilities {
            val flags = FLAG_REGEX.findAll(helpText).map { it.groupValues[1].lowercase() }.toSet()
            return DiffusionCapabilities(
                isProbed = flags.isNotEmpty(),
                supportedFlags = flags,
                supportsDiffusionFa = "--diffusion-fa" in flags,
                supportsFlashAttn = "--flash-attn" in flags,
                supportsVaeTiling = "--vae-tiling" in flags,
                supportsVaeConvDirect = "--vae-conv-direct" in flags,
                supportsDiffusionConvDirect = "--diffusion-conv-direct" in flags,
                supportsMmap = "--mmap" in flags,
                supportsClipOnCpu = "--clip-on-cpu" in flags,
                supportsVaeOnCpu = "--vae-on-cpu" in flags,
                supportsOffloadToCpu = "--offload-to-cpu" in flags,
                supportsVulkanBackend = ("vulkan" in backends) && hardwareVulkanOk,
            )
        }
    }
}

data class InstalledSdEngine(
    val packageName: String,
    val versionTag: String,
    val backends: Set<String>,
    val nativeLibDir: String,
    val cliBinary: File,
    val serverBinary: File?,
    val isEmbedded: Boolean = true,
)

data class SdModelBundle(
    val name: String,
    val primaryPath: String,
    val isStandaloneDiffusion: Boolean,
    val vaePath: String? = null,
    val llmPath: String? = null,
    val clipLPath: String? = null,
    val t5xxlPath: String? = null,
    val sizeBytes: Long = 0L,
)

@Serializable
data class SdModelOverrides(
    val width: Int = 0, // 0 = auto
    val height: Int = 0, // 0 = auto
    val steps: Int = 0, // 0 = auto
    val cfgScale: Float = 0f, // 0 = auto
    val sampler: String = "", // "" = auto (e.g. euler, euler_a, dpm++2m, lcm)
    val seed: Long = -1L, // -1 = random
    val negativePrompt: String = "",
    val vaePath: String = "",
    val llmPath: String = "",
    val clipLPath: String = "",
    val t5xxlPath: String = "",
    val vaeTiling: Boolean? = null, // null = auto
    val offloadToCpu: Boolean? = null, // null = auto
    val flashAttn: Boolean? = null, // null = auto
    val mmap: Boolean? = null, // null = auto
    val forceCpu: Boolean = false,
)

data class SdGenerationParams(
    val prompt: String,
    val negativePrompt: String = "",
    val width: Int = 512,
    val height: Int = 512,
    val steps: Int = 0, // 0 = auto
    val cfgScale: Float = 0f, // 0 = auto
    val sampler: String = "",
    val seed: Long = -1L,
)

data class SdGenerationResult(
    val ok: Boolean,
    val outputPath: String? = null,
    val width: Int = 512,
    val height: Int = 512,
    val steps: Int = 0,
    val cfgScale: Float = 0f,
    val seed: Long = -1L,
    val durationMs: Long = 0L,
    val error: String? = null,
    val modelName: String? = null,
)

/**
 * Locates the embedded `stable-diffusion.cpp` engine (`libsd_cli.so`) directly inside
 * the main app's `nativeLibraryDir` — no separate APK required.
 */
object SdEngineLocator {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun find(context: Context): InstalledSdEngine? = runCatching {
        val libDir = context.applicationInfo.nativeLibraryDir ?: return@runCatching null
        val cli = File(libDir, "libsd_cli.so")
        if (!cli.exists()) return@runCatching null
        val server = File(libDir, "libsd_server.so").takeIf { it.exists() }
        var tag = "embedded"
        var backends = setOf("vulkan", "cpu")
        runCatching {
            val raw = context.assets.open("sd-engine-meta.json").bufferedReader().use { it.readText() }
            val obj = json.parseToJsonElement(raw).jsonObject
            obj["versionTag"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { tag = it }
            obj["backends"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content.trim().lowercase().takeIf(String::isNotEmpty) }
                ?.toSet()?.takeIf { it.isNotEmpty() }?.let { backends = it }
        }
        InstalledSdEngine(
            packageName = context.packageName,
            versionTag = tag,
            backends = backends,
            nativeLibDir = libDir,
            cliBinary = cli,
            serverBinary = server,
            isEmbedded = true,
        )
    }.getOrNull()
}

object SdModelScanner {
    private val DIFFUSION_HINTS = listOf(
        "flux", "sdxl", "sd3", "sd15", "sd-1", "stable-diffusion", "wan",
        "qwen-image", "z-image", "z_image", "chroma", "turbo", "lightning", "lcm",
        "illustrious", "pony", "dreamshaper", "juggernaut", "realistic",
    )
    private val SIDECAR_HINTS = listOf("vae", "ae.", "clip_l", "clip_g", "t5xxl", "text_encoder", "mmproj", "lora")

    fun scan(dirs: List<String>): List<SdModelBundle> {
        val candidates = mutableListOf<File>()
        for (dirPath in dirs) {
            val dir = File(dirPath)
            if (!dir.isDirectory) continue
            dir.walkTopDown().maxDepth(3).forEach { f ->
                if (!f.isFile) return@forEach
                val lower = f.name.lowercase()
                val extOk = lower.endsWith(".safetensors") || lower.endsWith(".ckpt") || lower.endsWith(".gguf")
                if (!extOk || f.length() < 150L * 1024 * 1024) return@forEach
                if (SIDECAR_HINTS.any { lower.contains(it) }) return@forEach
                val inSdDir = f.parentFile?.name?.lowercase() in setOf("sd", "diffusion", "image", "stable-diffusion")
                val looksDiffusion = inSdDir ||
                    lower.endsWith(".safetensors") ||
                    lower.endsWith(".ckpt") ||
                    DIFFUSION_HINTS.any { lower.contains(it) }
                if (looksDiffusion) candidates += f
            }
        }
        return candidates.distinctBy { it.canonicalPath }.sortedBy { it.length() }.map { primary ->
            val siblings = primary.parentFile?.listFiles { f -> f.isFile }.orEmpty()
            fun findSibling(vararg tokens: String): String? =
                siblings.firstOrNull { sf ->
                    sf.canonicalPath != primary.canonicalPath &&
                        tokens.any { t -> sf.name.lowercase().contains(t) }
                }?.absolutePath
            val lower = primary.name.lowercase()
            val standalone = lower.contains("flux") || lower.contains("qwen-image") ||
                lower.contains("z-image") || lower.contains("z_image") || lower.contains("wan") || lower.contains("sd3")
            SdModelBundle(
                name = primary.nameWithoutExtension,
                primaryPath = primary.absolutePath,
                isStandaloneDiffusion = standalone,
                vaePath = findSibling("vae", "ae.safetensors", "ae.sft"),
                llmPath = findSibling("qwen", "t5xxl", "umt5"),
                clipLPath = findSibling("clip_l"),
                t5xxlPath = findSibling("t5xxl"),
                sizeBytes = primary.length(),
            )
        }
    }
}

object SdParameterSelector {
    fun applyOverrides(params: SdGenerationParams, overrides: SdModelOverrides): SdGenerationParams =
        params.copy(
            negativePrompt = params.negativePrompt.ifBlank { overrides.negativePrompt },
            width = if (overrides.width > 0) overrides.width else params.width,
            height = if (overrides.height > 0) overrides.height else params.height,
            steps = if (overrides.steps > 0) overrides.steps else params.steps,
            cfgScale = if (overrides.cfgScale > 0f) overrides.cfgScale else params.cfgScale,
            sampler = params.sampler.ifBlank { overrides.sampler },
            seed = if (params.seed >= 0L) params.seed else overrides.seed,
        )

    fun applyCompanionOverrides(model: SdModelBundle, overrides: SdModelOverrides): SdModelBundle =
        model.copy(
            vaePath = overrides.vaePath.trim().takeIf { it.isNotEmpty() } ?: model.vaePath,
            llmPath = overrides.llmPath.trim().takeIf { it.isNotEmpty() } ?: model.llmPath,
            clipLPath = overrides.clipLPath.trim().takeIf { it.isNotEmpty() } ?: model.clipLPath,
            t5xxlPath = overrides.t5xxlPath.trim().takeIf { it.isNotEmpty() } ?: model.t5xxlPath,
        )

    fun resolve(params: SdGenerationParams, model: SdModelBundle, hardware: HardwareProfile): SdGenerationParams {
        val lower = model.name.lowercase()
        val isFlux = lower.contains("flux") || lower.contains("z-image") || lower.contains("z_image")
        val isTurbo = lower.contains("schnell") || lower.contains("turbo") || lower.contains("lightning") || lower.contains("lcm")
        val autoSteps = when {
            params.steps > 0 -> params.steps.coerceIn(1, 50)
            isTurbo -> 4
            isFlux -> 12
            else -> 18
        }
        val autoCfg = when {
            params.cfgScale > 0f -> params.cfgScale
            isFlux && isTurbo -> 1.0f
            isTurbo -> 1.8f
            isFlux -> 3.5f
            else -> 6.5f
        }
        val maxDim = if (hardware.totalRamBytes >= 11L * 1024 * 1024 * 1024) 768 else 512
        val w = (params.width.coerceIn(256, maxDim) / 64) * 64
        val h = (params.height.coerceIn(256, maxDim) / 64) * 64
        return params.copy(
            width = w.coerceAtLeast(256),
            height = h.coerceAtLeast(256),
            steps = autoSteps,
            cfgScale = autoCfg,
        )
    }

    fun buildCliArgs(
        model: SdModelBundle,
        params: SdGenerationParams,
        outputPath: String,
        threads: Int,
        lowRam: Boolean,
        capabilities: DiffusionCapabilities = DiffusionCapabilities.DEFAULT,
        overrides: SdModelOverrides = SdModelOverrides(),
        safeFallback: Boolean = false,
    ): List<String> = buildList {
        val effModel = applyCompanionOverrides(model, overrides)
        if (effModel.isStandaloneDiffusion) {
            add("--diffusion-model"); add(effModel.primaryPath)
        } else {
            add("-m"); add(effModel.primaryPath)
        }
        effModel.vaePath?.let { add("--vae"); add(it) }
        if (effModel.isStandaloneDiffusion) {
            effModel.llmPath?.let { add("--llm"); add(it) }
            effModel.clipLPath?.let { add("--clip_l"); add(it) }
            if (effModel.llmPath == null) effModel.t5xxlPath?.let { add("--t5xxl"); add(it) }
        }
        add("-p"); add(params.prompt)
        if (params.negativePrompt.isNotBlank()) {
            add("-n"); add(params.negativePrompt)
        }
        add("-W"); add(params.width.toString())
        add("-H"); add(params.height.toString())
        add("--steps"); add(params.steps.toString())
        add("--cfg-scale"); add("%.2f".format(java.util.Locale.US, params.cfgScale))
        if (params.sampler.isNotBlank() && !safeFallback && capabilities.supportsFlag("--sampling-method")) {
            add("--sampling-method"); add(params.sampler)
        }
        if (params.seed >= 0L) {
            add("-s"); add(params.seed.toString())
        }
        add("-t"); add(threads.coerceIn(2, 8).toString())
        val wantFa = if (safeFallback) false else (overrides.flashAttn ?: true)
        if (wantFa) {
            if (capabilities.supportsDiffusionFa) add("--diffusion-fa")
            else if (capabilities.supportsFlashAttn) add("--flash-attn")
        }
        val wantVaeTiling = if (safeFallback) true else (overrides.vaeTiling ?: lowRam)
        val wantMmap = if (safeFallback) true else (overrides.mmap ?: lowRam)
        val wantOffload = if (safeFallback) true else (overrides.offloadToCpu ?: lowRam)
        if (wantVaeTiling && (!capabilities.isProbed || capabilities.supportsVaeTiling)) add("--vae-tiling")
        if (wantMmap && capabilities.supportsMmap) add("--mmap")
        if (wantOffload && capabilities.supportsOffloadToCpu) add("--offload-to-cpu")
        add("-o"); add(outputPath)
    }

    private fun DiffusionCapabilities.supportsFlag(flag: String): Boolean =
        isProbed && flag.lowercase() in supportedFlags
}

class DiffusionRunner {
    suspend fun probeCapabilities(
        engine: InstalledSdEngine,
        hardware: HardwareProfile,
    ): DiffusionCapabilities = withContext(Dispatchers.IO) {
        runCatching {
            val pb = ProcessBuilder(listOf(engine.cliBinary.absolutePath, "--help")).apply {
                redirectErrorStream(true)
                val libDirs = buildList {
                    add(engine.nativeLibDir)
                    hardware.extraLibDirs.forEach { if (it.isNotBlank() && it != engine.nativeLibDir) add(it) }
                }.distinct()
                environment()["LD_LIBRARY_PATH"] = libDirs.joinToString(":")
            }
            val proc = pb.start()
            val out = StringBuilder()
            val reader = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                        lines.forEach { if (out.length < 128_000) out.appendLine(it) }
                    }
                }
            }.apply { isDaemon = true; start() }
            if (!proc.waitFor(8, TimeUnit.SECONDS)) proc.destroyForcibly()
            reader.join(500)
            DiffusionCapabilities.parseHelpOutput(
                helpText = out.toString(),
                backends = engine.backends,
                hardwareVulkanOk = hardware.vulkanProbeOk || hardware.supportsVulkan,
            )
        }.getOrDefault(
            DiffusionCapabilities(
                supportsVulkanBackend = ("vulkan" in engine.backends) && hardware.supportsVulkan,
            ),
        )
    }

    suspend fun generate(
        engine: InstalledSdEngine,
        model: SdModelBundle,
        rawParams: SdGenerationParams,
        hardware: HardwareProfile,
        outputDir: File,
        capabilities: DiffusionCapabilities = DiffusionCapabilities.DEFAULT,
        overrides: SdModelOverrides = SdModelOverrides(),
        onProgress: (String) -> Unit = {},
    ): SdGenerationResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        if (!engine.cliBinary.isFile) {
            return@withContext SdGenerationResult(
                ok = false,
                error = "libsd_cli.so が見つかりません: ${engine.cliBinary.absolutePath}",
                durationMs = System.currentTimeMillis() - startMs,
                modelName = model.name,
            )
        }
        outputDir.mkdirs()
        val outFile = File(outputDir, "sd-${UUID.randomUUID().toString().take(8)}.png")
        val mergedParams = SdParameterSelector.applyOverrides(rawParams, overrides)
        val resolved = SdParameterSelector.resolve(mergedParams, model, hardware)
        val lowRam = hardware.totalRamBytes < 13L * 1024 * 1024 * 1024 || model.sizeBytes > 3L * 1024 * 1024 * 1024
        val threads = if (hardware.isSnapdragon8Elite) 6 else (hardware.cpuCores - 2).coerceIn(2, 6)

        val firstAttempt = runSingleAttempt(
            engine = engine,
            model = model,
            resolved = resolved,
            outFile = outFile,
            threads = threads,
            lowRam = lowRam,
            hardware = hardware,
            capabilities = capabilities,
            overrides = overrides,
            safeFallback = overrides.forceCpu,
            startMs = startMs,
            onProgress = onProgress,
        )
        if (firstAttempt.ok || overrides.forceCpu || firstAttempt.error?.contains("タイムアウト") == true) {
            return@withContext firstAttempt
        }

        // Automatic safe-mode retry (CPU + vae-tiling + mmap + offload-to-cpu, no FlashAttn/Vulkan).
        onProgress("初回実行が失敗したため安全モード (CPU/省メモリ) で再試行中…")
        runCatching { outFile.delete() }
        val fallbackAttempt = runSingleAttempt(
            engine = engine,
            model = model,
            resolved = resolved,
            outFile = outFile,
            threads = threads,
            lowRam = true,
            hardware = hardware,
            capabilities = capabilities,
            overrides = overrides,
            safeFallback = true,
            startMs = startMs,
            onProgress = onProgress,
        )
        if (fallbackAttempt.ok) return@withContext fallbackAttempt
        fallbackAttempt.copy(
            error = buildString {
                appendLine("[初回試行エラー]")
                appendLine(firstAttempt.error.orEmpty().take(500))
                appendLine("[安全モード再試行エラー]")
                append(fallbackAttempt.error.orEmpty().take(500))
            }.trim(),
        )
    }

    private fun runSingleAttempt(
        engine: InstalledSdEngine,
        model: SdModelBundle,
        resolved: SdGenerationParams,
        outFile: File,
        threads: Int,
        lowRam: Boolean,
        hardware: HardwareProfile,
        capabilities: DiffusionCapabilities,
        overrides: SdModelOverrides,
        safeFallback: Boolean,
        startMs: Long,
        onProgress: (String) -> Unit,
    ): SdGenerationResult {
        val args = SdParameterSelector.buildCliArgs(
            model = model,
            params = resolved,
            outputPath = outFile.absolutePath,
            threads = threads,
            lowRam = lowRam,
            capabilities = capabilities,
            overrides = overrides,
            safeFallback = safeFallback,
        )
        val libDirs = buildList {
            add(engine.nativeLibDir)
            hardware.extraLibDirs.forEach { if (it.isNotBlank() && it != engine.nativeLibDir) add(it) }
        }.distinct()

        val pb = ProcessBuilder(listOf(engine.cliBinary.absolutePath) + args).apply {
            redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = libDirs.joinToString(":")
            if (safeFallback) {
                // Disable Vulkan device discovery on fallback to recover cleanly from driver/shader faults.
                environment()["GGML_VK_VISIBLE_DEVICES"] = "-1"
            } else {
                hardware.extraEnv.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) environment()[k] = v }
            }
        }

        val logTail = ArrayDeque<String>(35)
        return runCatching {
            val proc = pb.start()
            val reader = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                        lines.forEach { line ->
                            if (logTail.size >= 35) logTail.removeFirst()
                            logTail.addLast(line)
                            if (line.contains('/') || line.contains("step", ignoreCase = true) || line.contains("vae", ignoreCase = true)) {
                                onProgress(line.trim().take(120))
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val finished = proc.waitFor(10, TimeUnit.MINUTES)
            if (!finished) {
                proc.destroyForcibly()
                return SdGenerationResult(
                    ok = false,
                    error = "画像生成がタイムアウトしました (10分)",
                    durationMs = System.currentTimeMillis() - startMs,
                    modelName = model.name,
                )
            }
            reader.join(1000)
            val exitCode = proc.exitValue()
            val ok = exitCode == 0 && outFile.isFile && outFile.length() > 0L
            SdGenerationResult(
                ok = ok,
                outputPath = if (ok) outFile.absolutePath else null,
                width = resolved.width,
                height = resolved.height,
                steps = resolved.steps,
                cfgScale = resolved.cfgScale,
                seed = resolved.seed,
                durationMs = System.currentTimeMillis() - startMs,
                error = if (ok) null else "exit=$exitCode\nargs=${args.joinToString(" ").take(240)}\n${logTail.joinToString("\n")}".takeLast(900),
                modelName = model.name,
            )
        }.getOrElse { e ->
            SdGenerationResult(
                ok = false,
                error = e.message ?: "sd-cli 起動失敗",
                durationMs = System.currentTimeMillis() - startMs,
                modelName = model.name,
            )
        }
    }
}
