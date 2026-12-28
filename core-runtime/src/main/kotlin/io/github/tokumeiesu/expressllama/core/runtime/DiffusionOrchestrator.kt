package io.github.tokumeiesu.expressllama.core.runtime

import android.content.Context
import android.content.pm.PackageManager
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.TimeUnit

const val SD_PLUGIN_PACKAGE = "io.github.tokumeiesu.expressllama.engine.sd"

data class InstalledSdEngine(
    val packageName: String,
    val versionTag: String,
    val backends: Set<String>,
    val nativeLibDir: String,
    val cliBinary: File,
    val serverBinary: File?,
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

data class SdGenerationParams(
    val prompt: String,
    val negativePrompt: String = "",
    val width: Int = 512,
    val height: Int = 512,
    val steps: Int = 0, // 0 = auto
    val cfgScale: Float = 0f, // 0 = auto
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

object SdEngineLocator {
    fun find(context: Context): InstalledSdEngine? = runCatching {
        val pm = context.packageManager
        val info = pm.getApplicationInfo(SD_PLUGIN_PACKAGE, PackageManager.GET_META_DATA)
        val pkgInfo = pm.getPackageInfo(SD_PLUGIN_PACKAGE, 0)
        val libDir = info.nativeLibraryDir ?: return@runCatching null
        val cli = File(libDir, "libsd_cli.so")
        if (!cli.exists()) return@runCatching null
        val server = File(libDir, "libsd_server.so").takeIf { it.exists() }
        val meta = info.metaData
        val tag = meta?.getString("io.github.tokumeiesu.expressllama.sd.tag") ?: pkgInfo.versionName ?: "unknown"
        val backends = meta?.getString("io.github.tokumeiesu.expressllama.sd.backends")
            ?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }?.toSet()
            ?: setOf("cpu")
        InstalledSdEngine(SD_PLUGIN_PACKAGE, tag, backends, libDir, cli, server)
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
    ): List<String> = buildList {
        if (model.isStandaloneDiffusion) {
            add("--diffusion-model"); add(model.primaryPath)
        } else {
            add("-m"); add(model.primaryPath)
        }
        model.vaePath?.let { add("--vae"); add(it) }
        if (model.isStandaloneDiffusion) {
            model.llmPath?.let { add("--llm"); add(it) }
            model.clipLPath?.let { add("--clip_l"); add(it) }
            if (model.llmPath == null) model.t5xxlPath?.let { add("--t5xxl"); add(it) }
        }
        add("-p"); add(params.prompt)
        if (params.negativePrompt.isNotBlank()) {
            add("-n"); add(params.negativePrompt)
        }
        add("-W"); add(params.width.toString())
        add("-H"); add(params.height.toString())
        add("--steps"); add(params.steps.toString())
        add("--cfg-scale"); add("%.2f".format(java.util.Locale.US, params.cfgScale))
        if (params.seed >= 0L) {
            add("-s"); add(params.seed.toString())
        }
        add("-t"); add(threads.coerceIn(2, 8).toString())
        if (lowRam) add("--vae-tiling")
        add("-o"); add(outputPath)
    }
}

class DiffusionRunner {
    suspend fun generate(
        engine: InstalledSdEngine,
        model: SdModelBundle,
        rawParams: SdGenerationParams,
        hardware: HardwareProfile,
        outputDir: File,
        onProgress: (String) -> Unit = {},
    ): SdGenerationResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        outputDir.mkdirs()
        val outFile = File(outputDir, "sd-${UUID.randomUUID().toString().take(8)}.png")
        val resolved = SdParameterSelector.resolve(rawParams, model, hardware)
        val lowRam = hardware.totalRamBytes < 13L * 1024 * 1024 * 1024 || model.sizeBytes > 3L * 1024 * 1024 * 1024
        val args = SdParameterSelector.buildCliArgs(
            model = model,
            params = resolved,
            outputPath = outFile.absolutePath,
            threads = if (hardware.isSnapdragon8Elite) 6 else (hardware.cpuCores - 2).coerceIn(2, 6),
            lowRam = lowRam,
        )
        val libDirs = buildList {
            add(engine.nativeLibDir)
            hardware.extraLibDirs.forEach { if (it.isNotBlank() && it != engine.nativeLibDir) add(it) }
        }.distinct()

        val pb = ProcessBuilder(listOf(engine.cliBinary.absolutePath) + args).apply {
            redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = libDirs.joinToString(":")
            hardware.extraEnv.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) environment()[k] = v }
        }

        val logTail = ArrayDeque<String>(30)
        runCatching {
            val proc = pb.start()
            val reader = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                        lines.forEach { line ->
                            if (logTail.size >= 30) logTail.removeFirst()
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
                return@withContext SdGenerationResult(
                    ok = false,
                    error = "画像生成がタイムアウトしました (10分)",
                    durationMs = System.currentTimeMillis() - startMs,
                    modelName = model.name,
                )
            }
            reader.join(1000)
            val ok = proc.exitValue() == 0 && outFile.isFile && outFile.length() > 0L
            SdGenerationResult(
                ok = ok,
                outputPath = if (ok) outFile.absolutePath else null,
                width = resolved.width,
                height = resolved.height,
                steps = resolved.steps,
                cfgScale = resolved.cfgScale,
                seed = resolved.seed,
                durationMs = System.currentTimeMillis() - startMs,
                error = if (ok) null else logTail.joinToString("\n").takeLast(600),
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
