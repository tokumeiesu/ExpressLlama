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
    val supportsAttnType: Boolean = false,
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
    val supportsOpenClBackend: Boolean = false,
    val supportsTaesd: Boolean = false,
    val supportsAutoFit: Boolean = false,
) {
    internal fun supportsFlag(flag: String): Boolean =
        isProbed && flag.lowercase() in supportedFlags

    fun displaySummary(): String = buildList {
        if (supportsOpenClBackend) add("OpenCL")
        if (supportsVulkanBackend) add("Vulkan")
        if (supportsAttnType || supportsDiffusionFa || supportsFlashAttn) add("FlashAttn")
        if (supportsVaeTiling) add("VAEタイル")
        if (supportsTaesd) add("TAESD")
        if (supportsDiffusionConvDirect || supportsVaeConvDirect) add("DirectConv")
        if (supportsMmap) add("mmap")
        if (supportsOffloadToCpu) add("CPUオフロード")
    }.ifEmpty { listOf("CPU") }.joinToString(" / ")

    companion object {
        val DEFAULT = DiffusionCapabilities()
        private val FLAG_REGEX = Regex("""(?<![A-Za-z0-9])(--[a-z][a-z0-9-]*|-[a-zA-Z]{1,3})(?=[\s,=/\]]|$)""")

        fun parseHelpOutput(
            helpText: String,
            backends: Set<String>,
            hardwareVulkanOk: Boolean,
            hardwareOpenClOk: Boolean = false,
        ): DiffusionCapabilities {
            val flags = FLAG_REGEX.findAll(helpText).map { it.groupValues[1].lowercase() }.toSet()
            return DiffusionCapabilities(
                isProbed = flags.isNotEmpty(),
                supportedFlags = flags,
                supportsAttnType = "--attn-type" in flags,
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
                supportsOpenClBackend = ("opencl" in backends) && hardwareOpenClOk,
                supportsTaesd = "--taesd" in flags,
                supportsAutoFit = "--auto-fit" in flags,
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
    val openClCliBinary: File? = null,
    val openClProbeBinary: File? = null,
    val cpuCliBinary: File? = null,
    val isEmbedded: Boolean = true,
)

data class SdCompanionInventory(
    val vaes: List<String> = emptyList(),
    val taesds: List<String> = emptyList(),
    val textEncoders: List<String> = emptyList(),
    val clipLs: List<String> = emptyList(),
    val t5xxls: List<String> = emptyList(),
)

data class SdModelBundle(
    val name: String,
    val primaryPath: String,
    val isStandaloneDiffusion: Boolean,
    val vaePath: String? = null,
    val taesdPath: String? = null,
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
    val scheduler: String = "",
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
        // Prefer user-provided sdcpp-on-android libsdopenCL.so (built with Adreno OpenCL 3.0 kernels),
        // falling back to CI-built libsd_opencl_cli.so if absent.
        val openClCli = File(libDir, "libsdopenCL.so").takeIf { it.exists() }
            ?: File(libDir, "libsd_opencl_cli.so").takeIf { it.exists() }
        val openClProbe = File(libDir, "libchkopenCL.so").takeIf { it.exists() }
        val cpuCli = File(libDir, "libsd.so").takeIf { it.exists() }
        if (!cli.exists() && openClCli == null && cpuCli == null) return@runCatching null
        val primaryCli = cli.takeIf { it.exists() } ?: openClCli ?: cpuCli!!
        val server = File(libDir, "libsd_server.so").takeIf { it.exists() }
        var tag = "embedded"
        val metaBackends = mutableSetOf<String>()
        runCatching {
            val raw = context.assets.open("sd-engine-meta.json").bufferedReader().use { it.readText() }
            val obj = json.parseToJsonElement(raw).jsonObject
            obj["versionTag"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { tag = it }
            obj["backends"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content.trim().lowercase().takeIf(String::isNotEmpty) }
                ?.forEach { metaBackends += it }
        }
        val backends = buildSet {
            addAll(metaBackends)
            if (openClCli != null) add("opencl")
            if (cli.exists() && "vulkan" !in metaBackends) add("vulkan")
            add("cpu")
        }
        if (openClCli?.name == "libsdopenCL.so" && !tag.contains("sdcpp")) {
            tag = "sdcpp-opencl ($tag)"
        }
        InstalledSdEngine(
            packageName = context.packageName,
            versionTag = tag,
            backends = backends,
            nativeLibDir = libDir,
            cliBinary = primaryCli,
            serverBinary = server,
            openClCliBinary = openClCli,
            openClProbeBinary = openClProbe,
            cpuCliBinary = cpuCli,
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
    private val SIDECAR_HINTS = listOf(
        "vae", "taesd", "taef1", "ae.", "clip_l", "clip_g", "t5xxl", "umt5", "text_encoder", "mmproj", "lora",
        "qwen3vl", "qwen3-vl", "qwen3.5", "qwen_2.5_vl", "qwen2.5-vl", "qwen2_5_vl",
    )

    private val COMPANION_SUBDIRS = listOf(
        "vae", "text_encoder", "text_encoders", "clip",
        "split_files/vae", "split_files/text_encoders", "split_files/clip",
    )

    private fun collectCompanionCandidates(primary: File, scanRoot: File?): List<File> {
        val seen = linkedMapOf<String, File>()
        fun addDir(dir: File?, recursive: Boolean = false) {
            if (dir == null || !dir.isDirectory) return
            val files = if (recursive) {
                dir.walkTopDown().maxDepth(3).filter { it.isFile }.toList()
            } else {
                dir.listFiles { f -> f.isFile }.orEmpty().toList()
            }
            for (f in files) {
                val lower = f.name.lowercase()
                val extOk = lower.endsWith(".safetensors") || lower.endsWith(".ckpt") ||
                    lower.endsWith(".gguf") || lower.endsWith(".sft")
                if (!extOk) continue
                val key = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                seen.putIfAbsent(key, f)
            }
        }
        val parent = primary.parentFile
        // 1. Same directory and known companion subdirectories inside the model repo folder.
        addDir(parent)
        COMPANION_SUBDIRS.forEach { sub -> addDir(parent?.let { File(it, sub) }) }
        // 2. Repo root (when model sits in diffusion_models/, unet/, etc.) and the shared scan root.
        val grandParent = parent?.parentFile
        if (parent != null && parent.name.lowercase() in setOf("diffusion_models", "unet", "models")) {
            addDir(grandParent)
            COMPANION_SUBDIRS.forEach { sub -> addDir(grandParent?.let { File(it, sub) }) }
        }
        if (scanRoot != null && scanRoot.isDirectory) {
            addDir(scanRoot, recursive = true)
        } else if (grandParent != null && grandParent.name.lowercase() in setOf("sd", "diffusion", "image", "stable-diffusion")) {
            addDir(grandParent, recursive = true)
        }
        return seen.values.toList()
    }

    fun listCompanionAssets(dirs: List<String>): SdCompanionInventory {
        val seen = linkedMapOf<String, File>()
        for (dirPath in dirs) {
            val dir = File(dirPath)
            if (!dir.isDirectory) continue
            dir.walkTopDown().maxDepth(4).forEach { f ->
                if (!f.isFile) return@forEach
                val lower = f.name.lowercase()
                val extOk = lower.endsWith(".safetensors") || lower.endsWith(".gguf") ||
                    lower.endsWith(".ckpt") || lower.endsWith(".sft") || lower.endsWith(".bin")
                val minBytes = if (lower.contains("taesd") || lower.contains("taef1")) 1L * 1024 * 1024 else 16L * 1024 * 1024
                if (!extOk || f.length() < minBytes) return@forEach
                val key = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                seen.putIfAbsent(key, f)
            }
        }
        val files = seen.values.sortedBy { it.name.lowercase() }
        val taesds = files.filter {
            val l = it.name.lowercase()
            l.contains("taesd") || l.contains("taef1")
        }.map { it.absolutePath }
        val vaes = files.filter {
            val l = it.name.lowercase(); val p = it.parentFile?.name?.lowercase().orEmpty()
            !l.contains("taesd") && !l.contains("taef1") &&
                (l.contains("vae") || l == "ae.safetensors" || l == "ae.sft" || p == "vae")
        }.map { it.absolutePath }
        val clipLs = files.filter { it.name.lowercase().contains("clip_l") }.map { it.absolutePath }
        val t5xxls = files.filter {
            val l = it.name.lowercase()
            l.contains("t5xxl") || l.contains("umt5")
        }.map { it.absolutePath }
        val textEncoders = files.filter {
            val l = it.name.lowercase(); val p = it.parentFile?.name?.lowercase().orEmpty()
            val explicitTe = l.contains("qwen3vl") || l.contains("qwen3-vl") || l.contains("qwen3.5") ||
                l.contains("qwen2.5-vl") || l.contains("qwen_2.5_vl") || l.contains("qwen2_5_vl") ||
                l.contains("text_encoder") || p.contains("text_encoder") ||
                l.contains("t5xxl") || l.contains("umt5")
            val fallbackTe = l.endsWith(".gguf") &&
                (l.contains("qwen") || l.contains("gemma") || l.contains("llama")) &&
                it.length() <= 10L * 1024 * 1024 * 1024 // Skip giant chat LLMs (e.g. 20GB+ MoE) during auto-detect.
            !l.contains("qwen-image") && !l.contains("qwen_image") && !l.contains("mmproj") &&
                (explicitTe || fallbackTe)
        }.map { it.absolutePath }
        return SdCompanionInventory(vaes = vaes, taesds = taesds, textEncoders = textEncoders, clipLs = clipLs, t5xxls = t5xxls)
    }

    fun scan(dirs: List<String>): List<SdModelBundle> {
        val candidates = mutableListOf<Pair<File, File>>()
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
                if (looksDiffusion) candidates += f to dir
            }
        }
        return candidates.distinctBy { it.first.canonicalPath }.sortedBy { it.first.length() }.map { (primary, scanRoot) ->
            val primaryCanon = runCatching { primary.canonicalPath }.getOrDefault(primary.absolutePath)
            val companionFiles = collectCompanionCandidates(primary, scanRoot).filter {
                runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) != primaryCanon
            }
            fun findSibling(vararg tokens: String): String? =
                companionFiles.firstOrNull { sf ->
                    val l = sf.name.lowercase()
                    tokens.any { t -> l.contains(t) }
                }?.absolutePath
            val lower = primary.name.lowercase()
            val standalone = lower.contains("flux") || lower.contains("qwen-image") || lower.contains("qwen_image") ||
                lower.contains("z-image") || lower.contains("z_image") || lower.contains("wan") || lower.contains("sd3")
            val isQwen21 = lower.contains("qwen-image-2.1") || lower.contains("qwen_image_2.1")
            val llmPath = when {
                isQwen21 -> findSibling("qwen3vl", "qwen3-vl", "qwen3.5", "qwen_2.5_vl", "qwen2.5-vl", "qwen2_5_vl", "text_encoder")
                lower.contains("qwen") -> findSibling("qwen_2.5_vl", "qwen2.5-vl", "qwen2_5_vl", "qwen3vl", "qwen3-vl", "text_encoder", "t5xxl", "umt5")
                else -> findSibling("qwen", "text_encoder", "t5xxl", "umt5")
            }
            val vaePath = when {
                isQwen21 -> findSibling("qwen_image_2.1_vae", "qwen-image-2.1-vae", "qwen_image_vae", "vae", "ae.safetensors", "ae.sft")
                lower.contains("qwen") -> findSibling("qwen_image_vae", "qwen_image_2.1_vae", "vae", "ae.safetensors", "ae.sft")
                else -> findSibling("vae", "ae.safetensors", "ae.sft")
            }
            val taesdPath = when {
                lower.contains("flux") -> findSibling("taef1")
                lower.contains("sdxl") || lower.contains("ssd") || lower.contains("vega") -> findSibling("taesdxl")
                else -> findSibling("taesd_decoder", "taesd.safetensors", "taesd")
            }
            SdModelBundle(
                name = primary.nameWithoutExtension,
                primaryPath = primary.absolutePath,
                isStandaloneDiffusion = standalone,
                vaePath = vaePath,
                taesdPath = taesdPath,
                llmPath = llmPath,
                clipLPath = findSibling("clip_l"),
                t5xxlPath = findSibling("t5xxl", "umt5"),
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
        val isSdxs = lower.contains("sdxs")
        val isStarOrNitro = lower.contains("star") || lower.contains("nitro")
        val isLcm = params.sampler.contains("lcm", ignoreCase = true) || lower.contains("lcm")
        val isFlux = lower.contains("flux") || lower.contains("z-image") || lower.contains("z_image")
        val isTurbo = lower.contains("schnell") || lower.contains("turbo") || lower.contains("lightning") || isLcm
        // Match sdcpp-on-android-main SDActivity.java:1159-1184 defaults.
        val autoSteps = when {
            params.steps > 0 -> params.steps.coerceIn(1, 50)
            isSdxs || isStarOrNitro -> 1
            isTurbo -> 4
            isFlux -> 12
            else -> 18
        }
        val autoCfg = when {
            params.cfgScale > 0f -> params.cfgScale
            isSdxs || isStarOrNitro -> 1.0f
            isFlux && isTurbo -> 1.0f
            isTurbo -> 1.8f
            isFlux -> 3.5f
            else -> 6.5f
        }
        val autoScheduler = params.scheduler.ifBlank {
            when {
                isSdxs -> "discrete"
                isStarOrNitro -> "sgm_uniform"
                else -> ""
            }
        }
        val maxDim = if (hardware.totalRamBytes >= 11L * 1024 * 1024 * 1024) 768 else 512
        val w = (params.width.coerceIn(256, maxDim) / 64) * 64
        val h = (params.height.coerceIn(256, maxDim) / 64) * 64
        return params.copy(
            width = w.coerceAtLeast(256),
            height = h.coerceAtLeast(256),
            steps = autoSteps,
            cfgScale = autoCfg,
            scheduler = autoScheduler,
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
        useOpenClBinary: Boolean = false,
        memorySaver: Boolean = false,
    ): List<String> = buildList {
        val effModel = applyCompanionOverrides(model, overrides)
        if (effModel.isStandaloneDiffusion) {
            add("--diffusion-model"); add(effModel.primaryPath)
        } else {
            add("-m"); add(effModel.primaryPath)
        }
        if (effModel.taesdPath != null && capabilities.supportsFlag("--taesd")) {
            // Tiny AutoEncoder dramatically reduces memory & decode time (per sdcpp-on-android-main).
            add("--taesd"); add(effModel.taesdPath)
        } else {
            effModel.vaePath?.let { add("--vae"); add(it) }
        }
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
        if (params.scheduler.isNotBlank() && !safeFallback && capabilities.supportsFlag("--scheduler")) {
            add("--scheduler"); add(params.scheduler)
        }
        if (params.seed >= 0L) {
            add("-s"); add(params.seed.toString())
        }
        add("-t"); add(if (useOpenClBinary) threads.coerceIn(2, 4).toString() else threads.coerceIn(2, 6).toString())
        // Faithful copy of sdcpp-on-android-main SDActivity.java:473: ONLY disable --auto-fit on
        // NitroSD-Real / Diff-InstructSTAR; let all other models (Qwen-Image, FLUX, SDXL, etc.) use
        // sd.cpp's built-in automatic Adreno GPU + RAM fitting for maximum hardware utilization.
        val upperName = effModel.name.uppercase()
        if (upperName.contains("NITROSD-REAL") || upperName.contains("DIFF-INSTRUCTSTAR")) {
            if (capabilities.supportsFlag("--timestep-shift")) {
                add("--timestep-shift"); add(if (upperName.contains("NITRO")) "250" else "400")
            }
            if (capabilities.supportsAutoFit) {
                add("--auto-fit"); add("off")
            }
        }
        // Faithful copy of sdcpp-on-android-main SDActivity.java:490 & GpuCheckListener:
        // OpenCL runs clean without --vae-tiling, --mmap, --offload-to-cpu, or forced FlashAttn
        // unless memorySaver is engaged (tight RAM / retry after OOM) or explicitly overridden.
        val wantFa = when {
            safeFallback -> false
            overrides.flashAttn != null -> overrides.flashAttn
            useOpenClBinary -> false
            else -> true
        }
        if (wantFa) {
            when {
                capabilities.supportsAttnType -> {
                    add("--attn-type"); add("off,diffusion=flash")
                }
                capabilities.supportsDiffusionFa -> add("--diffusion-fa")
                capabilities.supportsFlashAttn -> add("--flash-attn")
            }
        }
        if (!useOpenClBinary && capabilities.supportsFlag("--backend")) {
            if (safeFallback) {
                add("--backend"); add("cpu")
            } else if (capabilities.supportsVulkanBackend && !overrides.forceCpu) {
                add("--backend"); add("vulkan")
            }
        }
        if (!safeFallback) {
            if (capabilities.supportsDiffusionConvDirect) add("--diffusion-conv-direct")
            if (capabilities.supportsVaeConvDirect) add("--vae-conv-direct")
        }
        val wantVaeTiling = when {
            safeFallback || memorySaver -> true
            overrides.vaeTiling != null -> overrides.vaeTiling
            useOpenClBinary -> false
            else -> lowRam
        }
        val wantMmap = when {
            safeFallback || memorySaver -> true
            overrides.mmap != null -> overrides.mmap
            useOpenClBinary -> false
            else -> lowRam
        }
        val wantOffload = when {
            safeFallback || memorySaver -> true
            overrides.offloadToCpu != null -> overrides.offloadToCpu
            useOpenClBinary -> false
            else -> lowRam
        }
        if (wantVaeTiling && effModel.taesdPath == null && (!capabilities.isProbed || capabilities.supportsVaeTiling)) add("--vae-tiling")
        if (wantMmap && capabilities.supportsMmap) add("--mmap")
        if (wantOffload && capabilities.supportsOffloadToCpu) add("--offload-to-cpu")
        if (memorySaver || safeFallback) {
            if (capabilities.supportsClipOnCpu) add("--clip-on-cpu")
            if (capabilities.supportsVaeOnCpu && effModel.taesdPath == null) add("--vae-on-cpu")
        }
        if (capabilities.supportsFlag("-v")) add("-v")
        add("-o"); add(outputPath)
    }

    /**
     * Automatically attaches the best matching downloaded text encoder / VAE when a standalone
     * DiT model is missing one (searching across all shared model/sd directories).
     */
    fun autoAttachDownloadedCompanions(
        model: SdModelBundle,
        overrides: SdModelOverrides,
        inventory: SdCompanionInventory,
    ): SdModelBundle {
        val eff = applyCompanionOverrides(model, overrides)
        if (!eff.isStandaloneDiffusion) return eff
        val lower = eff.name.lowercase()
        val pickedVae = eff.vaePath ?: when {
            lower.contains("qwen-image-2.1") || lower.contains("qwen_image_2.1") ->
                inventory.vaes.firstOrNull { it.contains("2.1", ignoreCase = true) && it.contains("qwen", ignoreCase = true) }
            lower.contains("qwen") ->
                inventory.vaes.firstOrNull { it.contains("qwen", ignoreCase = true) }
            else -> null
        } ?: inventory.vaes.firstOrNull()
        val pickedLlm = eff.llmPath ?: when {
            lower.contains("qwen-image-2.1") || lower.contains("qwen_image_2.1") ->
                inventory.textEncoders.firstOrNull {
                    val n = it.lowercase()
                    n.contains("qwen3vl") || n.contains("qwen3-vl") || n.contains("qwen3.5")
                } ?: inventory.textEncoders.firstOrNull { it.contains("qwen", ignoreCase = true) }
            lower.contains("qwen") ->
                inventory.textEncoders.firstOrNull {
                    val n = it.lowercase()
                    n.contains("qwen2.5-vl") || n.contains("qwen_2.5_vl") || n.contains("qwen")
                }
            else -> null
        } ?: if (eff.clipLPath == null && eff.t5xxlPath == null) inventory.textEncoders.firstOrNull() else null
        val pickedTaesd = eff.taesdPath ?: when {
            lower.contains("flux") -> inventory.taesds.firstOrNull { it.contains("taef1", ignoreCase = true) }
            lower.contains("sdxl") || lower.contains("ssd") || lower.contains("vega") ->
                inventory.taesds.firstOrNull { it.contains("taesdxl", ignoreCase = true) }
            lower.contains("sd1") || lower.contains("sd-1") || lower.contains("sdxs") || lower.contains("tiny-sd") ->
                inventory.taesds.firstOrNull {
                    val n = it.lowercase()
                    n.contains("taesd") && !n.contains("taesdxl") && !n.contains("taef1")
                }
            else -> null
        }
        return eff.copy(
            vaePath = pickedVae,
            taesdPath = pickedTaesd,
            llmPath = pickedLlm,
            clipLPath = eff.clipLPath ?: if (lower.contains("flux") || lower.contains("sd3")) inventory.clipLs.firstOrNull() else null,
            t5xxlPath = eff.t5xxlPath ?: if (lower.contains("flux") || lower.contains("sd3")) inventory.t5xxls.firstOrNull() else null,
        )
    }

    /** Returns a clear preflight error when a standalone DiT model lacks its required text encoder. */
    fun validateStandalonePrerequisites(model: SdModelBundle, overrides: SdModelOverrides = SdModelOverrides()): String? {
        val eff = applyCompanionOverrides(model, overrides)
        if (!eff.isStandaloneDiffusion) return null
        val hasEncoder = eff.llmPath != null || eff.clipLPath != null || eff.t5xxlPath != null
        if (hasEncoder) return null
        val lower = eff.name.lowercase()
        val hint = when {
            lower.contains("qwen-image-2.1") || lower.contains("qwen_image_2.1") ->
                "推奨: unsloth/Qwen3-VL-8B-Instruct-GGUF (Q4_K_M 等 → --llm) と Comfy-Org/Qwen-Image-2.1 の vae/qwen_image_2.1_vae_bf16.safetensors (→ --vae)"
            lower.contains("qwen-image") || lower.contains("qwen_image") ->
                "推奨: unsloth/Qwen2.5-VL-7B-Instruct-GGUF (→ --llm) と Comfy-Org/Qwen-Image の qwen_image_vae.safetensors (→ --vae)"
            lower.contains("flux") ->
                "推奨: clip_l + t5xxl (テキストエンコーダ) と ae.safetensors (→ --vae)"
            else ->
                "テキストエンコーダ (--llm / --t5xxl / --clip_l) と VAE (--vae) が必要です"
        }
        val missing = buildList {
            add("テキストエンコーダ (--llm / --t5xxl / --clip_l)")
            if (eff.vaePath == null) add("VAE (--vae)")
        }.joinToString("・")
        return buildString {
            appendLine("${eff.name} は DiT 単体モデルのため、$missing が必要です（未指定のため LLM 解放前に中断しました）。")
            appendLine(hint)
            append("チャット下部の Diffusion モデル選択 → ⚙️ 設定 からファイルパスを指定するか、Hugging Face モデル検索から同時ダウンロードしてください。")
        }
    }

    // ECMA-48 CSI escape sequence strip (matching sdcpp-on-android-main sdIOThread.java).
    private val ANSI_REGEX = Regex("""\u001B\[[0-?]*[ -/]*[@-~]|\[[0-9;?]*[KH]|\r""")

    internal fun stripAnsi(raw: String): String = ANSI_REGEX.replace(raw, "").trim()

    internal fun isNonRetryableOnCpu(errorText: String?): Boolean {
        val l = errorText.orEmpty().lowercase()
        return l.contains("prompt encoding failed") ||
            l.contains("llm_conditioner") ||
            l.contains("no such file") ||
            l.contains("failed to open") ||
            l.contains("failed to load") ||
            l.contains("invalid argument") ||
            l.contains("unknown argument") ||
            l.contains("missing")
    }

    internal fun buildErrorSummary(exitCode: Int, args: List<String>, logLines: Collection<String>): String {
        val list = logLines.map(::stripAnsi).filter { it.isNotBlank() }
        val criticalRegex = Regex("""(?i)\b(error|required|invalid|failed|cannot|missing|assert|abort)\b""")
        val critical = list.filter { criticalRegex.containsMatchIn(it) }.takeLast(8)
        val tail = list.takeLast(8)
        val body = (critical + tail).distinct().joinToString("\n")
        return buildString {
            appendLine("exit=$exitCode")
            if (critical.isNotEmpty()) {
                appendLine("原因: ${critical.last().trim().take(280)}")
            }
            appendLine("args=${args.joinToString(" ").take(600)}")
            if (body.isNotBlank()) append(body.takeLast(700))
        }.trim()
    }
}

class DiffusionRunner {
    /** Exact port of `sdcpp-on-android-main`'s `SDActivity.checkOpenCLdriver()` using `libchkopenCL.so`. */
    private fun checkOpenClDriver(engine: InstalledSdEngine, hardware: HardwareProfile): Boolean {
        val probe = engine.openClProbeBinary
        if (probe != null && probe.isFile) {
            val passed = runCatching {
                val pb = ProcessBuilder(listOf(probe.absolutePath)).apply {
                    redirectErrorStream(true)
                    environment()["LD_LIBRARY_PATH"] = "/vendor/lib64"
                }
                val proc = pb.start()
                if (!proc.waitFor(5, TimeUnit.SECONDS)) {
                    proc.destroyForcibly()
                    false
                } else {
                    proc.exitValue() == 0
                }
            }.getOrDefault(false)
            if (passed) return true
        }
        return hardware.openClProbeOk || File("/vendor/lib64/libOpenCL.so").isFile
    }

    suspend fun probeCapabilities(
        engine: InstalledSdEngine,
        hardware: HardwareProfile,
    ): DiffusionCapabilities = withContext(Dispatchers.IO) {
        val openClReady = ("opencl" in engine.backends) &&
            engine.openClCliBinary != null &&
            checkOpenClDriver(engine, hardware)
        runCatching {
            val probeBin = engine.openClCliBinary?.takeIf { openClReady } ?: engine.cliBinary
            val pb = ProcessBuilder(listOf(probeBin.absolutePath, "--help")).apply {
                redirectErrorStream(true)
                val libDirs = buildList {
                    add(engine.nativeLibDir)
                    hardware.extraLibDirs.forEach { if (it.isNotBlank() && it != engine.nativeLibDir) add(it) }
                    listOf("/vendor/lib64", "/system/lib64").forEach { if (File(it).isDirectory && it !in this) add(it) }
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
                hardwareOpenClOk = openClReady,
            )
        }.getOrDefault(
            DiffusionCapabilities(
                supportsVulkanBackend = ("vulkan" in engine.backends) && hardware.supportsVulkan,
                supportsOpenClBackend = openClReady,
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
        openClCacheDir: String? = null,
        availableRamBytes: Long = 0L,
        onProgress: (String) -> Unit = {},
    ): SdGenerationResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val hasOpenCl = engine.openClCliBinary?.isFile == true && checkOpenClDriver(engine, hardware)
        if (!engine.cliBinary.isFile && !hasOpenCl && engine.cpuCliBinary?.isFile != true) {
            return@withContext SdGenerationResult(
                ok = false,
                error = "libsdopenCL.so / libsd_cli.so / libsd.so が見つかりません: ${engine.cliBinary.absolutePath}",
                durationMs = System.currentTimeMillis() - startMs,
                modelName = model.name,
            )
        }
        SdParameterSelector.validateStandalonePrerequisites(model, overrides)?.let { preflightError ->
            return@withContext SdGenerationResult(
                ok = false,
                error = preflightError,
                durationMs = System.currentTimeMillis() - startMs,
                modelName = model.name,
            )
        }
        // NEVER abort on availableRamBytes and NEVER pre-cripple attempt 0 with --offload-to-cpu!
        // Match sdcpp-on-android-main SDActivity.java + sd.cpp's built-in --auto-fit on attempt 0
        // for full Adreno OpenCL utilization, then retry with memorySaver=true only if needed.
        outputDir.mkdirs()
        val outFile = File(outputDir, "sd-${UUID.randomUUID().toString().take(8)}.png")
        val mergedParams = SdParameterSelector.applyOverrides(rawParams, overrides)
        val resolved = SdParameterSelector.resolve(mergedParams, model, hardware)
        val lowRam = hardware.totalRamBytes < 13L * 1024 * 1024 * 1024 || model.sizeBytes > 3L * 1024 * 1024 * 1024
        val preferOpenCl = !overrides.forceCpu && hasOpenCl && hardware.isSnapdragon
        val threads = if (preferOpenCl) 4 else if (hardware.isSnapdragon8Elite) 6 else (hardware.cpuCores - 2).coerceIn(2, 6)

        if (preferOpenCl) {
            onProgress("Adreno OpenCL 高速モード (${engine.openClCliBinary?.name ?: "opencl"}) で生成中…")
        }
        val activeJob = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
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
            useOpenClBinary = preferOpenCl,
            memorySaver = false,
            openClCacheDir = openClCacheDir,
            startMs = startMs,
            timeoutMinutes = 15L,
            stallTimeoutSeconds = 600L,
            isCancelled = { activeJob?.isActive == false },
            onProgress = onProgress,
        )
        if (firstAttempt.ok || overrides.forceCpu || activeJob?.isActive == false) {
            return@withContext firstAttempt
        }

        // Do NOT waste minutes falling back when prompt encoding / missing encoder / bad args failed.
        if (SdParameterSelector.isNonRetryableOnCpu(firstAttempt.error)) {
            val encoderNote = buildString {
                appendLine()
                appendLine("[ヒント] --llm=${model.llmPath ?: "未設定"} / --vae=${model.vaePath ?: "未設定"}")
                append("テキストエンコーダがモデル種別（Qwen-Image-2.1 なら Qwen3-VL / Qwen2.5-VL 等）と一致しているか、Diffusion モデル設定で確認してください。")
            }
            return@withContext firstAttempt.copy(error = firstAttempt.error.orEmpty() + encoderNote)
        }

        // Retry 1b: OpenCL with aggressive memory-saver flags (mmap + offload-to-cpu + clip/vae-on-cpu + vae-tiling).
        if (preferOpenCl) {
            onProgress("OpenCL 省メモリモード (--mmap / --offload-to-cpu / --vae-tiling) で再試行中…")
            runCatching { outFile.delete() }
            val oclSaverAttempt = runSingleAttempt(
                engine = engine,
                model = model,
                resolved = resolved,
                outFile = outFile,
                threads = threads,
                lowRam = true,
                hardware = hardware,
                capabilities = capabilities,
                overrides = overrides,
                safeFallback = false,
                useOpenClBinary = true,
                memorySaver = true,
                openClCacheDir = openClCacheDir,
                startMs = startMs,
                timeoutMinutes = 15L,
                stallTimeoutSeconds = 600L,
                isCancelled = { activeJob?.isActive == false },
                onProgress = onProgress,
            )
            if (oclSaverAttempt.ok || activeJob?.isActive == false) return@withContext oclSaverAttempt
            if (SdParameterSelector.isNonRetryableOnCpu(oclSaverAttempt.error)) {
                return@withContext oclSaverAttempt
            }
        }

        // Retry 2: GPU/Vulkan compatibility mode (disable FlashAttn + disable coopmat + memorySaver) before CPU.
        if (engine.cliBinary.isFile && capabilities.supportsVulkanBackend) {
            onProgress("Vulkan 互換モード (coopmat 無効 / FlashAttn 無効 / 省メモリ) で再試行中…")
            runCatching { outFile.delete() }
            val vkCompatAttempt = runSingleAttempt(
                engine = engine,
                model = model,
                resolved = resolved,
                outFile = outFile,
                threads = threads,
                lowRam = true,
                hardware = hardware.copy(vulkanCoopmatDisabled = true),
                capabilities = capabilities,
                overrides = overrides.copy(flashAttn = false),
                safeFallback = false,
                useOpenClBinary = false,
                memorySaver = true,
                openClCacheDir = openClCacheDir,
                startMs = startMs,
                timeoutMinutes = 15L,
                stallTimeoutSeconds = 600L,
                isCancelled = { activeJob?.isActive == false },
                onProgress = onProgress,
            )
            if (vkCompatAttempt.ok || activeJob?.isActive == false) return@withContext vkCompatAttempt
            if (SdParameterSelector.isNonRetryableOnCpu(vkCompatAttempt.error)) {
                return@withContext vkCompatAttempt
            }
        }

        // Retry 3: CPU safe mode (never drops out early; up to 20 min).
        onProgress("GPU 実行に失敗したため安全モード (CPU/省メモリ・最大20分) で再試行中…")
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
            useOpenClBinary = false,
            memorySaver = true,
            openClCacheDir = openClCacheDir,
            startMs = startMs,
            timeoutMinutes = 20L,
            stallTimeoutSeconds = 600L,
            isCancelled = { activeJob?.isActive == false },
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
        useOpenClBinary: Boolean = false,
        memorySaver: Boolean = false,
        openClCacheDir: String? = null,
        startMs: Long,
        timeoutMinutes: Long = 15L,
        stallTimeoutSeconds: Long = 600L,
        isCancelled: () -> Boolean = { false },
        onProgress: (String) -> Unit,
    ): SdGenerationResult {
        val binary = when {
            useOpenClBinary && engine.openClCliBinary?.isFile == true -> engine.openClCliBinary
            safeFallback && !model.isStandaloneDiffusion && engine.cpuCliBinary?.isFile == true -> engine.cpuCliBinary
            else -> engine.cliBinary
        }
        val args = SdParameterSelector.buildCliArgs(
            model = model,
            params = resolved,
            outputPath = outFile.absolutePath,
            threads = threads,
            lowRam = lowRam,
            capabilities = capabilities,
            overrides = overrides,
            safeFallback = safeFallback,
            useOpenClBinary = useOpenClBinary,
            memorySaver = memorySaver,
        )
        val libDirs = if (useOpenClBinary) {
            // Exact match to sdcpp-on-android-main SDActivity.java:530.
            listOf(engine.nativeLibDir, "/vendor/lib64").filter { it.isNotBlank() }.distinct()
        } else {
            buildList {
                add(engine.nativeLibDir)
                hardware.extraLibDirs.forEach { if (it.isNotBlank() && it != engine.nativeLibDir) add(it) }
                listOf("/vendor/lib64", "/system/lib64").forEach { if (File(it).isDirectory && it !in this) add(it) }
            }.distinct()
        }

        val pb = ProcessBuilder(listOf(binary.absolutePath) + args).apply {
            directory(outFile.parentFile)
            redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = libDirs.joinToString(":")
            if (safeFallback) {
                // Clear GGML_VK_VISIBLE_DEVICES (never "-1", which ggml-vulkan parses as UINT64_MAX!).
                environment()["GGML_VK_VISIBLE_DEVICES"] = ""
            } else if (useOpenClBinary) {
                // Exact match to sdcpp-on-android-main sdIOThread.java + enable Adreno-optimized kernels.
                val cachePath = openClCacheDir?.takeIf { it.isNotBlank() }?.also { File(it).mkdirs() }
                if (cachePath != null) environment()["GGML_OPENCL_KERNEL_CACHE_DIR"] = cachePath
                environment()["GGML_OPENCL_USE_ADRENO_KERNELS"] = "1"
            } else {
                if (capabilities.supportsVulkanBackend) {
                    environment()["GGML_VK_VISIBLE_DEVICES"] = "0"
                }
                if (hardware.vulkanCoopmatDisabled) {
                    environment()["GGML_VK_DISABLE_COOPMAT"] = "1"
                }
                hardware.extraEnv.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) environment()[k] = v }
            }
        }
        // Save exact invocation matching sdcpp-on-android-main SDActivity.java (.sh).
        runCatching {
            val outDir = outFile.parentFile
            if (outDir != null) {
                val envPrefix = if (useOpenClBinary) "LD_LIBRARY_PATH=${libDirs.joinToString(":")}" else ""
                File(outDir, "sd-last.sh").writeText(
                    buildString {
                        if (envPrefix.isNotBlank()) append(envPrefix).append(' ')
                        append(binary.name).append(' ')
                        appendLine(args.joinToString(" ") { if (it.contains(' ')) "\"$it\"" else it })
                    },
                )
            }
        }

        val logTail = ArrayDeque<String>(40)
        val lastActivityMs = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        return runCatching {
            val proc = pb.start()
            val reader = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                        lines.forEach { rawLine ->
                            val line = SdParameterSelector.stripAnsi(rawLine)
                            if (line.isBlank()) return@forEach
                            lastActivityMs.set(System.currentTimeMillis())
                            if (logTail.size >= 40) logTail.removeFirst()
                            logTail.addLast(line)
                            if (line.contains('/') || line.contains("step", ignoreCase = true) ||
                                line.contains("vae", ignoreCase = true) || line.contains("vulkan", ignoreCase = true) ||
                                line.contains("opencl", ignoreCase = true)
                            ) {
                                onProgress(line.take(120))
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val deadlineMs = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(timeoutMinutes)
            var stalled = false
            var timedOut = false
            var cancelled = false
            while (true) {
                if (proc.waitFor(5, TimeUnit.SECONDS)) break
                if (isCancelled() || Thread.currentThread().isInterrupted) {
                    cancelled = true
                    proc.destroyForcibly()
                    break
                }
                val now = System.currentTimeMillis()
                if (now - lastActivityMs.get() >= TimeUnit.SECONDS.toMillis(stallTimeoutSeconds)) {
                    stalled = true
                    proc.destroyForcibly()
                    break
                }
                if (now >= deadlineMs) {
                    timedOut = true
                    proc.destroyForcibly()
                    break
                }
            }
            if (cancelled || stalled || timedOut) {
                reader.join(500)
                val reason = when {
                    cancelled -> "ユーザー操作により画像生成を停止しました"
                    stalled -> "画像生成が長時間無応答でした（${stallTimeoutSeconds}秒）"
                    else -> "画像生成がタイムアウトしました (${timeoutMinutes}分)"
                }
                runCatching {
                    outFile.parentFile?.let {
                        File(it, "sd-last.log.txt").writeText(logTail.joinToString("\n") + "\n== $reason\n")
                    }
                }
                return SdGenerationResult(
                    ok = false,
                    error = reason + logTail.lastOrNull()?.let { "\n直前ログ: $it" }.orEmpty(),
                    durationMs = System.currentTimeMillis() - startMs,
                    modelName = model.name,
                )
            }
            reader.join(1000)
            runCatching {
                outFile.parentFile?.let { File(it, "sd-last.log.txt").writeText(logTail.joinToString("\n") + "\n") }
            }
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
                error = if (ok) null else SdParameterSelector.buildErrorSummary(exitCode, args, logTail),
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
