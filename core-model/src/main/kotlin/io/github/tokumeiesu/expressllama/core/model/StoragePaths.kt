package io.github.tokumeiesu.expressllama.core.model

/**
 * Shared, non-root-accessible storage conventions for GGUF models and sidecars.
 * Files live under /storage/emulated/0/Download/ExpressLlama/models by default so users can
 * inspect, back up, or share them directly with Termux, PocketPal, file managers, or PC USB MTP.
 */
object StoragePaths {
    const val DEFAULT_SHARED_MODELS_DIR = "/storage/emulated/0/Download/ExpressLlama/models"
    const val APP_MEDIA_FALLBACK_SUBDIR = "Android/media/io.github.tokumeiesu.expressllama/models"

    private val SHARD_REGEX = Regex("""^(.+)-(\d{5})-of-(\d{5})\.gguf$""", RegexOption.IGNORE_CASE)
    private val QUANT_REGEX = Regex(
        """(?i)(UD-(?:I?Q\d+(?:_[A-Z0-9]+)*)|IQ\d+_[A-Z0-9]+|Q\d+_(?:K_[SML]|K|0|1|NL)|MXFP4|BF16|F16|F32)""",
    )

    fun sanitizeRepoFolder(repoId: String): String =
        repoId.trim().replace('/', '_').replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .replace("_", "__")
            .take(120)

    fun repoSubdir(baseDir: String, repoId: String): String {
        val cleanBase = baseDir.trimEnd('/')
        val folder = repoId.trim().replace('/', '_').let { raw ->
            // Keep owner__repo readable while preventing traversal.
            raw.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        }
        return "$cleanBase/${repoId.trim().split('/').joinToString("__") { seg -> seg.replace(Regex("""[^A-Za-z0-9._-]"""), "_") }}"
    }

    data class ShardInfo(val stem: String, val index: Int, val total: Int)

    fun parseShard(fileName: String): ShardInfo? {
        val match = SHARD_REGEX.matchEntire(fileName) ?: return null
        val stem = match.groupValues[1]
        val index = match.groupValues[2].toIntOrNull() ?: return null
        val total = match.groupValues[3].toIntOrNull() ?: return null
        if (total <= 1 || index !in 1..total) return null
        return ShardInfo(stem, index, total)
    }

    fun detectQuantLabel(fileName: String): String {
        return QUANT_REGEX.find(fileName)?.value?.uppercase() ?: ""
    }

    fun classifyQuantKind(fileNameOrLabel: String): GgufQuantKind {
        val upper = fileNameOrLabel.uppercase()
        return when {
            upper.contains("UD-") || upper.contains("UNSLOTH-DYNAMIC") -> GgufQuantKind.UD_MIXED
            upper.contains("MXFP4") -> GgufQuantKind.MXFP4
            Regex("""\bQ4_0\b|_Q4_0|-Q4_0""").containsMatchIn(upper) -> GgufQuantKind.Q4_0
            Regex("""\bQ8_0\b|_Q8_0|-Q8_0""").containsMatchIn(upper) -> GgufQuantKind.Q8_0
            upper.contains("IQ") -> GgufQuantKind.I_QUANT
            upper.contains("_K") -> GgufQuantKind.K_QUANT
            upper.contains("F16") || upper.contains("BF16") || upper.contains("F32") -> GgufQuantKind.FP16_BF16
            else -> GgufQuantKind.OTHER
        }
    }

    fun classifySidecarFileName(fileName: String): SidecarKind? {
        val lower = fileName.lowercase()
        if (!lower.endsWith(".gguf")) return null
        return when {
            lower.contains("mmproj") -> SidecarKind.MMPROJ
            lower.contains("dflash2") || lower.contains("dflash-2") -> SidecarKind.DRAFT_DFLASH2
            lower.contains("dspark") -> SidecarKind.DRAFT_DSPARK
            lower.contains("dflash") -> SidecarKind.DRAFT_DFLASH
            lower.startsWith("mtp-") || lower.contains("-mtp-") || lower.endsWith("-mtp.gguf") || lower.contains("mtp_head") -> SidecarKind.MTP_HEAD
            else -> null
        }
    }
}
