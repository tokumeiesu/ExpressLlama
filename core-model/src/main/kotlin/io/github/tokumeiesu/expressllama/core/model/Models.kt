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

    /** Conservative budget for model + sidecar + KV cache (leaves ~3.5-4 GiB for Android OS & UI). */
    val usableLlmRamBytes: Long
        get() = if (totalRamBytes > 0L) {
            val reserve = 4L * 1024 * 1024 * 1024
            (totalRamBytes - reserve).coerceAtLeast(1024L * 1024 * 1024)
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
)

@Serializable
data class ModelAsset(
    val id: String,
    val displayName: String,
    val repoId: String,
    val primaryFilePath: String,
    val shardPaths: List<String> = emptyList(),
    val totalSizeBytes: Long,
    val quantLabel: String = "",
    val quantKind: GgufQuantKind = GgufQuantKind.OTHER,
    val architecture: String? = null,
    val hasEmbeddedMtp: Boolean = false,
    val hasPerLayerEmbeddingsOrEngram: Boolean = false,
    val sidecars: List<SidecarAsset> = emptyList(),
) {
    val hasMmproj: Boolean get() = sidecars.any { it.kind == SidecarKind.MMPROJ }
    val hasExternalMtp: Boolean get() = sidecars.any { it.kind == SidecarKind.MTP_HEAD }
    val hasDFlash2: Boolean get() = sidecars.any { it.kind == SidecarKind.DRAFT_DFLASH2 }
    val hasDFlash: Boolean get() = sidecars.any { it.kind == SidecarKind.DRAFT_DFLASH }
    val hasDSpark: Boolean get() = sidecars.any { it.kind == SidecarKind.DRAFT_DSPARK }
}

@Serializable
data class ModelLaunchOverrides(
    val backend: BackendType = BackendType.AUTO,
    val speculative: SpeculativeMode = SpeculativeMode.AUTO,
    val loadMode: LoadMode = LoadMode.AUTO,
    val lazyMode: LazyMode = LazyMode.AUTO,
    val contextSize: Int = 0, // 0 = auto
    val flashAttention: String = "auto", // auto | on | off
    val draftMaxTokens: Int = 0, // 0 = auto
    val kvCacheTypeK: String? = null,
    val kvCacheTypeV: String? = null,
    val htpSessionCount: Int = 0, // 0 = auto
    val customArgs: String = "",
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
)
