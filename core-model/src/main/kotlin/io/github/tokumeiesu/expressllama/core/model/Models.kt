package io.github.tokumeiesu.expressllama.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class BackendType {
    AUTO,
    HEXAGON_HTP,
    OPENCL_ADRENO,
    VULKAN,
    CPU,
}

@Serializable
enum class SpeculativeMode {
    AUTO,
    DRAFT_DFLASH2,
    DRAFT_DFLASH,
    DRAFT_DSPARK,
    DRAFT_MTP,
    NONE,
}

@Serializable
enum class LoadMode(val cliValue: String) {
    AUTO("auto"),
    MMAP("mmap"),
    DIO("dio"),
    NONE("none"),
}

@Serializable
enum class LazyMode(val cliValue: String) {
    AUTO("auto"),
    ON("on"),
    OFF("off"),
}

@Serializable
enum class SidecarKind {
    MMPROJ,
    MTP_HEAD,
    DRAFT_DFLASH,
    DRAFT_DFLASH2,
    DRAFT_DSPARK,
    DRAFT_SIMPLE,
    LORA_ADAPTER,
    CONTROL_VECTOR,
    VOCODER,
    OTHER_COMPANION,
}

@Serializable
enum class FeatureCategory {
    QUANTIZATION,
    MULTIMODAL,
    SPECULATIVE,
    ADAPTER,
    AUDIO,
    COMPANION,
}

/**
 * Definition-driven capability descriptor shared across Hugging Face search chips,
 * result badges, companion classification, and runtime flag wiring.
 * Produced dynamically from `llama-server --help`, engine release manifest, and remote sidecar-index.json
 * so new llama.cpp formats/algorithms appear automatically without hardcoding fixed slots.
 */
@Serializable
data class FeatureDefinition(
    val id: String,
    val displayName: String,
    val category: FeatureCategory = FeatureCategory.COMPANION,
    val cliFlag: String? = null,
    val specTypeValue: String? = null,
    val searchQueryToken: String? = null,
    val matchKeywords: List<String> = emptyList(),
    val priority: Int = 50,
    val source: String = "engine_probe",
    val showAsFilterChip: Boolean = true,
) {
    fun matchesText(text: String): Boolean {
        val lower = text.lowercase()
        val keywords = if (matchKeywords.isNotEmpty()) matchKeywords else listOfNotNull(searchQueryToken, displayName, id)
        return keywords.any { kw -> kw.isNotBlank() && lower.contains(kw.lowercase()) }
    }
}

/**
 * Dynamic companion file classification rule (extensible via remote sidecar-index.json
 * so future llama.cpp auxiliary GGUF formats work without requiring an app update).
 */
@Serializable
data class CompanionRule(
    val id: String,
    val filePattern: String,
    val kind: SidecarKind = SidecarKind.OTHER_COMPANION,
    val cliFlag: String? = null,
    val scaledCliFlag: String? = null,
    val specTypeValue: String? = null,
    val supportsScaling: Boolean = false,
    val commaSeparated: Boolean = false,
    val defaultSelected: Boolean = false,
    val label: String = "",
    val description: String = "",
)

/**
 * Runtime capabilities discovered directly from `llama-server --help` on the installed engine plugin.
 * Lets ExpressLlama automatically adapt to newly added llama.cpp companion flags and speculative types
 * and avoid passing flags that an older installed engine does not support.
 */
@Serializable
data class EngineCapabilities(
    val supportedFlags: Set<String> = emptySet(),
    val speculativeTypes: List<String> = emptyList(),
    val discoveredFeatures: List<FeatureDefinition> = emptyList(),
    val probedAtBuild: Int = 0,
) {
    val isProbed: Boolean get() = supportedFlags.isNotEmpty() || speculativeTypes.isNotEmpty()

    fun supportsFlag(flag: String): Boolean {
        if (supportedFlags.isEmpty()) return true // Optimistic fallback before first probe completes.
        return flag.lowercase() in supportedFlags
    }

    fun supportsSpecTypeValue(value: String): Boolean {
        if (speculativeTypes.isEmpty()) return true
        return value.lowercase() in speculativeTypes.map { it.lowercase() }
    }

    val supportsMmproj: Boolean get() = supportsFlag("--mmproj") || supportsFlag("-mm")
    val supportsLora: Boolean get() = supportsFlag("--lora")
    val supportsLoraScaled: Boolean get() = supportsFlag("--lora-scaled")
    val supportsControlVector: Boolean get() = supportsFlag("--control-vector")
    val supportsControlVectorScaled: Boolean get() = supportsFlag("--control-vector-scaled")
    val supportsDraftModel: Boolean get() = supportsFlag("--model-draft") || supportsFlag("-md") || supportsFlag("--spec-draft-model")
    val supportsSpecType: Boolean get() = supportsFlag("--spec-type")
    val supportsVocoder: Boolean get() = supportsFlag("--model-vocoder") || supportsFlag("-mv")
    val supportsLoadMode: Boolean get() = supportsFlag("--load-mode")
    val supportsLazyMode: Boolean get() = supportsFlag("--lazy-mode")
    val supportsFit: Boolean get() = supportsFlag("--fit") || supportsFlag("-fit")
    val supportsFitTarget: Boolean get() = supportsFlag("--fit-target") || supportsFlag("-fitt")
    val supportsFitCtx: Boolean get() = supportsFlag("--fit-ctx") || supportsFlag("-fitc")
    val supportsMoeCacheFit: Boolean get() = supportsFlag("--moe-cache-fit")
    val supportsMoeCacheMib: Boolean get() = supportsFlag("--moe-cache-mib")
    val supportsNCpuMoe: Boolean get() = supportsFlag("--n-cpu-moe") || supportsFlag("-ncmoe")
    val supportsNoHost: Boolean get() = supportsFlag("--no-host")
    val supportsThreadsBatch: Boolean get() = supportsFlag("--threads-batch") || supportsFlag("-tb")
    val supportsBatchSize: Boolean get() = supportsFlag("--batch-size") || supportsFlag("-b")
    val supportsUbatchSize: Boolean get() = supportsFlag("--ubatch-size") || supportsFlag("-ub")
    val supportsCtxCheckpoints: Boolean get() = supportsFlag("--ctx-checkpoints") || supportsFlag("-ctxcp")
    val supportsKvUnified: Boolean get() = supportsFlag("--kv-unified")
    val supportsSleepIdleSeconds: Boolean get() = supportsFlag("--sleep-idle-seconds")
    val supportsSlotSavePath: Boolean get() = supportsFlag("--slot-save-path")
    val supportsNgramMod: Boolean get() = supportsSpecTypeValue("ngram-mod")
    val supportsNgramSimple: Boolean get() = supportsSpecTypeValue("ngram-simple")
    val supportsJinja: Boolean get() = supportsFlag("--jinja")

    /** Returns the highest-priority self-speculative ngram mode supported by this engine (zero extra RAM). */
    fun bestSelfSpeculativeType(): String? = when {
        speculativeTypes.isEmpty() -> null
        "ngram-mod" in speculativeTypes.map { it.lowercase() } -> "ngram-mod"
        "ngram-simple" in speculativeTypes.map { it.lowercase() } -> "ngram-simple"
        else -> speculativeTypes.firstOrNull { it.startsWith("ngram-", ignoreCase = true) }
    }

    fun supportsSidecar(kind: SidecarKind, customCliFlag: String? = null): Boolean = when {
        !customCliFlag.isNullOrBlank() -> supportsFlag(customCliFlag)
        kind == SidecarKind.MMPROJ -> supportsMmproj
        kind == SidecarKind.LORA_ADAPTER -> supportsLora || supportsLoraScaled
        kind == SidecarKind.CONTROL_VECTOR -> supportsControlVector || supportsControlVectorScaled
        kind == SidecarKind.VOCODER -> supportsVocoder
        kind == SidecarKind.MTP_HEAD ||
            kind == SidecarKind.DRAFT_DFLASH ||
            kind == SidecarKind.DRAFT_DFLASH2 ||
            kind == SidecarKind.DRAFT_DSPARK ||
            kind == SidecarKind.DRAFT_SIMPLE -> supportsSpecType || supportsDraftModel
        else -> false
    }

    fun displaySummary(): String {
        val parts = discoveredFeatures
            .filter { it.category in setOf(FeatureCategory.SPECULATIVE, FeatureCategory.MULTIMODAL, FeatureCategory.ADAPTER) }
            .map { it.displayName }
            .distinct()
            .take(5)
        return if (parts.isNotEmpty()) parts.joinToString(" / ") else "最新の高速化・追加ファイル"
    }

    companion object {
        val DEFAULT = EngineCapabilities()

        private val FLAG_REGEX = Regex("""(?<![A-Za-z0-9])(--[a-z][a-z0-9-]*|-[a-zA-Z]{1,4})(?=[\s,=/\]]|$)""")
        private val SPEC_TOKEN_REGEX = Regex("""\b((?:draft|ngram)-[a-z0-9][a-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        private val AUX_FLAG_SKIP_SUFFIXES = listOf(
            "-offload", "-url", "-auto", "-scaled", "-layers", "-max", "-min",
            "-threads", "-device", "-range", "-size", "-count", "-prio", "-poll",
            "-mask", "-strict", "-hf", "-type-k", "-type-v", "-without-apply",
            "-override-tensor", "-draft-n", "-draft-p", "-draft-hf", "-batch", "-draft",
        )
        private val KNOWN_AUX_FLAG_PREFIXES = listOf(
            "--mmproj", "--lora", "--control-vector", "--model-vocoder",
            "--adapter-", "--projector-", "--audio-model", "--vision-model",
        )

        fun parseHelpOutput(
            helpText: String,
            engineBuild: Int = 0,
            extraSpecTypes: List<String> = emptyList(),
        ): EngineCapabilities {
            val flags = FLAG_REGEX.findAll(helpText)
                .map { it.groupValues[1].lowercase() }
                .filter { it.startsWith("--") || it.length in 2..4 }
                .toSet()

            val parsedSpecTypes = buildSet {
                // Capture draft-* / ngram-* tokens mentioned anywhere in --help or --spec-type section.
                val specSectionStart = helpText.indexOf("--spec-type", ignoreCase = true)
                if (specSectionStart >= 0) {
                    val slice = helpText.substring(specSectionStart, minOf(helpText.length, specSectionStart + 800))
                    val choiceMatch = Regex("""(?i)(?:choices|allowed|available|values)\s*[:=]\s*\[?([^\]\n]+)""").find(slice)
                    if (choiceMatch != null) {
                        choiceMatch.groupValues[1].split(',', '|', ' ')
                            .map { it.trim().trim('`', '"', '\'', '(', ')').lowercase() }
                            .filter { it.matches(Regex("""[a-z][a-z0-9-]{2,}""")) && it != "none" && it != "default" }
                            .forEach { add(it) }
                    }
                    SPEC_TOKEN_REGEX.findAll(slice).forEach { add(it.groupValues[1].lowercase()) }
                }
                SPEC_TOKEN_REGEX.findAll(helpText).forEach { add(it.groupValues[1].lowercase()) }
                extraSpecTypes.map { it.trim().lowercase() }
                    .filter { it.isNotEmpty() && it != "none" }
                    .forEach { add(it) }
            }.toList()

            val features = buildDiscoveredFeatures(flags, parsedSpecTypes, source = "engine_probe")
            return EngineCapabilities(
                supportedFlags = flags,
                speculativeTypes = parsedSpecTypes,
                discoveredFeatures = features,
                probedAtBuild = engineBuild,
            )
        }

        fun fromManifest(specTypes: List<String>, flags: Set<String>, engineBuild: Int): EngineCapabilities {
            val cleanSpecs = specTypes.map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != "none" }.distinct()
            return EngineCapabilities(
                supportedFlags = flags.map { it.lowercase() }.toSet(),
                speculativeTypes = cleanSpecs,
                discoveredFeatures = buildDiscoveredFeatures(flags, cleanSpecs, source = "engine_manifest"),
                probedAtBuild = engineBuild,
            )
        }

        fun buildDiscoveredFeatures(
            flags: Set<String>,
            specTypes: List<String>,
            source: String = "engine_probe",
        ): List<FeatureDefinition> = buildList {
            if ("--mmproj" in flags || "-mm" in flags) {
                add(
                    FeatureDefinition(
                        id = "mmproj",
                        displayName = "Vision",
                        category = FeatureCategory.MULTIMODAL,
                        cliFlag = "--mmproj",
                        searchQueryToken = "vision",
                        matchKeywords = listOf("vision", "mmproj", "image-text", "vl", "gemma-4"),
                        priority = 90,
                        source = source,
                    ),
                )
            }
            if ("--lora" in flags || "--lora-scaled" in flags) {
                add(
                    FeatureDefinition(
                        id = "lora",
                        displayName = "LoRA",
                        category = FeatureCategory.ADAPTER,
                        cliFlag = "--lora",
                        searchQueryToken = "LoRA",
                        matchKeywords = listOf("lora", "adapter"),
                        priority = 60,
                        source = source,
                        showAsFilterChip = false,
                    ),
                )
            }
            if ("--control-vector" in flags || "--control-vector-scaled" in flags) {
                add(
                    FeatureDefinition(
                        id = "control-vector",
                        displayName = "Control Vector",
                        category = FeatureCategory.ADAPTER,
                        cliFlag = "--control-vector",
                        searchQueryToken = "control-vector",
                        matchKeywords = listOf("control-vector", "control_vector", "cvec"),
                        priority = 45,
                        source = source,
                        showAsFilterChip = false,
                    ),
                )
            }
            if ("--model-vocoder" in flags || "-mv" in flags) {
                add(
                    FeatureDefinition(
                        id = "vocoder",
                        displayName = "Vocoder",
                        category = FeatureCategory.AUDIO,
                        cliFlag = "--model-vocoder",
                        searchQueryToken = "vocoder",
                        matchKeywords = listOf("vocoder", "wavtokenizer"),
                        priority = 40,
                        source = source,
                        showAsFilterChip = false,
                    ),
                )
            }

            // Discover all speculative decoding algorithms dynamically from llama.cpp --spec-type!
            for (spec in specTypes) {
                if (spec == "draft-simple" || spec == "none") continue
                val shortName = spec.removePrefix("draft-").removePrefix("ngram-")
                val display = formatSpecDisplayName(spec)
                val isDraftAlgo = spec.startsWith("draft-")
                val priority = when {
                    spec == "draft-dflash2" -> 100
                    spec.startsWith("draft-dflash") -> 95
                    spec == "draft-dspark" -> 90
                    spec == "draft-eagle3" -> 85
                    spec == "draft-lilicorr" -> 82
                    spec == "draft-mtp" -> 80
                    isDraftAlgo -> 75 // Any brand-new future draft-* algorithm is prioritized automatically.
                    else -> 30 // ngram-* self-speculation modes
                }
                add(
                    FeatureDefinition(
                        id = spec,
                        displayName = display,
                        category = FeatureCategory.SPECULATIVE,
                        cliFlag = "--spec-type",
                        specTypeValue = spec,
                        searchQueryToken = if (isDraftAlgo) shortName else null,
                        matchKeywords = listOf(shortName, spec),
                        priority = priority,
                        source = source,
                        showAsFilterChip = isDraftAlgo,
                    ),
                )
            }

            // Auto-surface any newly introduced companion file flags in future llama.cpp versions.
            val knownIds = mapOf(
                "--mmproj" to "mmproj",
                "--lora" to "lora",
                "--control-vector" to "control-vector",
                "--model-vocoder" to "vocoder",
            )
            for (flag in flags) {
                if (flag in knownIds.keys) continue
                if (KNOWN_AUX_FLAG_PREFIXES.none { flag.startsWith(it) }) continue
                if (AUX_FLAG_SKIP_SUFFIXES.any { flag.endsWith(it) }) continue
                val rawId = flag.removePrefix("--")
                val label = rawId.split('-').joinToString(" ") { part ->
                    part.replaceFirstChar { it.uppercase() }
                }
                add(
                    FeatureDefinition(
                        id = rawId,
                        displayName = label,
                        category = FeatureCategory.COMPANION,
                        cliFlag = flag,
                        searchQueryToken = null,
                        matchKeywords = listOf(rawId, rawId.replace('-', '_')),
                        priority = 35,
                        source = source,
                        showAsFilterChip = false,
                    ),
                )
            }
        }

        fun mergeFeatureDefinitions(
            engineFeatures: List<FeatureDefinition>,
            indexFeatures: List<FeatureDefinition>,
        ): List<FeatureDefinition> {
            val map = linkedMapOf<String, FeatureDefinition>()
            // Index definitions provide curated labels/keywords/quantization definitions (e.g. UD).
            indexFeatures.forEach { map[it.id.lowercase()] = it }
            // Engine-probed definitions represent what the currently installed llama.cpp actually supports.
            engineFeatures.forEach { eng ->
                val key = eng.id.lowercase()
                val existing = map[key]
                map[key] = if (existing != null) {
                    existing.copy(
                        cliFlag = eng.cliFlag ?: existing.cliFlag,
                        specTypeValue = eng.specTypeValue ?: existing.specTypeValue,
                        source = eng.source,
                    )
                } else {
                    eng
                }
            }
            return map.values.sortedWith(
                compareByDescending<FeatureDefinition> { it.priority }
                    .thenBy { it.category.ordinal }
                    .thenBy { it.displayName.lowercase() },
            )
        }

        fun formatSpecDisplayName(spec: String): String = when (spec.lowercase()) {
            "draft-dflash2" -> "DFlash2"
            "draft-dflash" -> "DFlash"
            "draft-dspark" -> "DSpark"
            "draft-mtp" -> "MTP"
            "draft-eagle3" -> "Eagle3"
            "draft-lilicorr" -> "LiliCorr"
            else -> spec.removePrefix("draft-").split('-').joinToString(" ") {
                if (it.length <= 3) it.uppercase() else it.replaceFirstChar { ch -> ch.uppercase() }
            }
        }
    }
}

@Serializable
enum class GgufQuantKind {
    Q4_0,
    Q8_0,
    MXFP4,
    UD_MIXED,
    K_QUANT,
    I_QUANT,
    FP16_BF16,
    OTHER,
}

@Serializable
enum class GpuVendor {
    QUALCOMM_ADRENO,
    ARM_MALI,
    GOOGLE_TENSOR,
    OTHER,
    UNKNOWN,
}

@Serializable
enum class EngineVariant(val id: String, val packageName: String) {
    SNAPDRAGON("snapdragon", "io.github.tokumeiesu.expressllama.engine.snapdragon"),
    VULKAN("vulkan", "io.github.tokumeiesu.expressllama.engine.vulkan"),
}

@Serializable
enum class RamFitLevel {
    COMFORTABLE,
    RECOMMENDED,
    TIGHT,
    EXCEEDS,
}

@Serializable
data class HardwareProfile(
    val socManufacturer: String = "",
    val socModel: String = "",
    val hardwareName: String = "",
    val gpuVendor: GpuVendor = GpuVendor.UNKNOWN,
    val gpuName: String = "",
    val htpArch: String? = null,
    val totalRamBytes: Long = 0L,
    val availableRamBytes: Long = 0L,
    val cpuCores: Int = 8,
    val supportsOpenCl: Boolean = false,
    val supportsVulkan: Boolean = false,
    val hexagonProbeOk: Boolean = false,
    val openClProbeOk: Boolean = false,
    val vulkanProbeOk: Boolean = false,
    val vulkanCoopmatDisabled: Boolean = false,
    /** Vendor/system library dirs dynamically discovered when a plugin hits missing DT_NEEDED libraries. */
    val extraLibDirs: List<String> = emptyList(),
    /** Optional cleaner library dirs specifically for Hexagon HTP (e.g. symlink shim without /vendor/lib64) when clean env failed to link. */
    val hexagonExtraLibDirs: List<String> = emptyList(),
    /** Optional extra linker environment variables (e.g. LD_PRELOAD=/system/lib64/libc++.so) when system-first search alone cannot link. */
    val extraEnv: Map<String, String> = emptyMap(),
    /** True when Hexagon NPU succeeded without vendor library dirs on LD_LIBRARY_PATH (per llama.cpp#27677). */
    val hexagonRequiresCleanEnv: Boolean = false,
    val linkerProbeSummary: String = "",
) {
    val isSnapdragon: Boolean
        get() = socManufacturer.contains("qualcomm", ignoreCase = true) ||
            socModel.startsWith("SM", ignoreCase = true) ||
            gpuVendor == GpuVendor.QUALCOMM_ADRENO

    val isSnapdragon8Elite: Boolean
        get() = socModel.contains("SM8750", ignoreCase = true) ||
            hardwareName.contains("sun", ignoreCase = true) ||
            gpuName.contains("Adreno (TM) 830", ignoreCase = true)

    val isMaliOrNonQualcommGpu: Boolean
        get() = gpuVendor == GpuVendor.ARM_MALI || gpuVendor == GpuVendor.GOOGLE_TENSOR

    /**
     * Adaptive usable RAM budget for model + sidecar + KV cache.
     * On >=14 GiB devices (e.g. 14.8 GB Snapdragon 8 Elite tablets), reserving 4 GiB unnecessarily
     * capped resident memory at ~10.8 GB; using Mobiinfer-calibrated elastic watermarks (~2.2-2.8 GiB
     * reserve) lets hot MoE experts and KV cache stay in RAM while leaving headroom above Android lmkd.
     */
    val usableLlmRamBytes: Long
        get() = if (totalRamBytes > 0L) {
            val gib = 1024L * 1024L * 1024L
            val reserve = when {
                totalRamBytes >= 14L * gib -> (2.2 * gib).toLong()
                totalRamBytes >= 10L * gib -> (2.5 * gib).toLong()
                else -> (2.8 * gib).toLong()
            }
            (totalRamBytes - reserve).coerceAtLeast(gib)
        } else {
            4L * 1024 * 1024 * 1024
        }

    val preferredEngineVariant: EngineVariant
        get() = if (isSnapdragon) EngineVariant.SNAPDRAGON else EngineVariant.VULKAN

    fun estimateRamFit(totalModelAndSidecarBytes: Long): RamFitLevel {
        val estimatedTotal = (totalModelAndSidecarBytes * 1.2).toLong() + 512L * 1024 * 1024
        val budget = usableLlmRamBytes
        return when {
            estimatedTotal <= budget * 0.6 -> RamFitLevel.COMFORTABLE
            estimatedTotal <= budget * 0.85 -> RamFitLevel.RECOMMENDED
            estimatedTotal <= budget -> RamFitLevel.TIGHT
            else -> RamFitLevel.EXCEEDS
        }
    }
}

@Serializable
data class SidecarAsset(
    val kind: SidecarKind,
    val filePath: String,
    val fileName: String,
    val sizeBytes: Long,
    val sourceRepo: String = "",
    val cliFlag: String? = null,
    val scaledCliFlag: String? = null,
    val supportsScaling: Boolean = false,
    val commaSeparated: Boolean = false,
    val adapterType: String? = null,
    val ggufType: String? = null,
    val label: String = "",
)

@Serializable
data class ModelAsset(
    val id: String,
    val displayName: String,
    val repoId: String,
    val primaryFilePath: String,
    val shardPaths: List<String> = emptyList(),
    val expectedShardCount: Int = 1,
    val totalSizeBytes: Long,
    val lazyDiskBytes: Long = 0L,
    val quantLabel: String = "",
    val quantKind: GgufQuantKind = GgufQuantKind.OTHER,
    val architecture: String? = null,
    val maxContextLength: Int = 0,
    val isMoe: Boolean = false,
    val expertCount: Int = 0,
    val hasEmbeddedMtp: Boolean = false,
    val hasPerLayerEmbeddingsOrEngram: Boolean = false,
    val sidecars: List<SidecarAsset> = emptyList(),
) {
    /** Approximate RAM/VRAM footprint excluding lazy-read UFS/SSD shards (e.g. PLE/Engram tables). */
    val estimatedResidentBytes: Long
        get() = (totalSizeBytes - lazyDiskBytes).coerceAtLeast(0L)
    val hasMissingShards: Boolean
        get() = expectedShardCount > 1 && shardPaths.size < expectedShardCount
    val hasMmproj: Boolean get() = sidecars.any { it.kind == SidecarKind.MMPROJ }
    val hasExternalMtp: Boolean get() = sidecars.any { it.kind == SidecarKind.MTP_HEAD }
    val hasDFlash2: Boolean get() = sidecars.any { it.kind == SidecarKind.DRAFT_DFLASH2 }
    val hasDFlash: Boolean get() = sidecars.any { it.kind == SidecarKind.DRAFT_DFLASH }
    val hasDSpark: Boolean get() = sidecars.any { it.kind == SidecarKind.DRAFT_DSPARK }
    val loraAdapters: List<SidecarAsset> get() = sidecars.filter { it.kind == SidecarKind.LORA_ADAPTER }
    val controlVectors: List<SidecarAsset> get() = sidecars.filter { it.kind == SidecarKind.CONTROL_VECTOR }
    val hasLora: Boolean get() = loraAdapters.isNotEmpty()
    val hasControlVector: Boolean get() = controlVectors.isNotEmpty()
}

@Serializable
data class ModelLaunchOverrides(
    val backend: BackendType = BackendType.AUTO,
    val speculative: SpeculativeMode = SpeculativeMode.AUTO,
    /** Dynamic --spec-type identifier ("auto" | "none" | any value discovered from llama-server --help). */
    val speculativeTypeId: String = "auto",
    val loadMode: LoadMode = LoadMode.AUTO,
    val lazyMode: LazyMode = LazyMode.AUTO,
    val contextSize: Int = 0, // 0 = auto
    val flashAttention: String = "auto", // auto | on | off
    val draftMaxTokens: Int = 0, // 0 = auto
    val maxTokens: Int = 0, // 0 = use global default
    val temperature: Float? = null, // null = use global default
    /** Per-model reasoning/thinking effort level reported by llama-server /props (null = template default). */
    val reasoningEffort: String? = null,
    val kvCacheTypeK: String? = null,
    val kvCacheTypeV: String? = null,
    val htpSessionCount: Int = 0, // 0 = auto
    val customArgs: String = "",
    /** null = auto (enable mmproj & repair LoRA by default; optional LoRA/cvec stay user-selectable). */
    val enabledSidecarPaths: List<String>? = null,
    /** Optional per-file scaling factors for LoRA / control vector / scalable companion files. */
    val sidecarScales: Map<String, Float> = emptyMap(),
    /** Manually linked companion files (draft/mmproj/LoRA/cvec/vocoder) by absolute file path. */
    val extraSidecarPaths: List<String> = emptyList(),
    /** Manually linked companion directories scanned for `.gguf` adapters/drafts for this model. */
    val extraSidecarDirs: List<String> = emptyList(),
)

@Serializable
data class SpeedBenchmarkRecord(
    val modelId: String,
    val backend: BackendType,
    val speculativeTypeId: String,
    val tokensPerSecond: Double,
    val promptTokensPerSecond: Double = 0.0,
    val draftAcceptancePercent: Double = 0.0,
    val measuredAt: Long = System.currentTimeMillis(),
)

@Serializable
data class AccelerationFailureRecord(
    val modelId: String,
    val backend: BackendType,
    val speculative: SpeculativeMode,
    val reason: String,
)

@Serializable
data class ResolvedLaunchConfig(
    val backend: BackendType,
    val deviceArg: String?,
    val nGpuLayers: Int,
    val speculative: SpeculativeMode,
    val draftModelPath: String?,
    val mmprojPath: String?,
    val draftMaxTokens: Int,
    val draftPMin: Float?,
    val loadMode: LoadMode,
    val lazyMode: LazyMode,
    val flashAttention: String,
    val contextSize: Int,
    val threads: Int,
    val kvCacheTypeK: String?,
    val kvCacheTypeV: String?,
    val env: Map<String, String>,
    val cliArgs: List<String>,
    val badgeLabel: String,
    val reasonSummary: String,
    val appliedCompanions: List<String> = emptyList(),
    val fitAuto: Boolean = false,
)
