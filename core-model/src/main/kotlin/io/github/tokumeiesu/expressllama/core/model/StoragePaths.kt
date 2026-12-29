package io.github.tokumeiesu.expressllama.core.model

/**
 * Shared, non-root-accessible storage conventions for GGUF models and sidecars.
 * Files live under /storage/emulated/0/Download/ExpressLlama/models by default so users can
 * inspect, back up, or share them directly with Termux, PocketPal, file managers, or PC USB MTP.
 */
object StoragePaths {
    const val DEFAULT_SHARED_MODELS_DIR = "/storage/emulated/0/Download/ExpressLlama/models"
    const val DEFAULT_SD_MODELS_DIR = "/storage/emulated/0/Download/ExpressLlama/sd"
    const val DEFAULT_WHISPER_MODELS_DIR = "/storage/emulated/0/Download/ExpressLlama/whisper"
    const val DEFAULT_LINUX_DIR = "/storage/emulated/0/Download/ExpressLlama/linux"
    const val DEFAULT_PROJECTS_DIR = "/storage/emulated/0/Documents/ExpressLlama"
    const val APP_MEDIA_FALLBACK_SUBDIR = "Android/media/io.github.tokumeiesu.expressllama/models"

    /**
     * Converts an Android SAF OpenDocumentTree documentId (e.g. `primary:Download/MyModels`,
     * `raw:/storage/emulated/0/Download`, or `<SD_UUID>:Models`) into a real POSIX path.
     */
    fun resolveTreeUriToPosixPath(
        documentId: String?,
        externalStorageRoot: String = "/storage/emulated/0",
    ): String? {
        val raw = documentId?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (raw.startsWith("raw:", ignoreCase = true)) {
            return raw.substring(4).trim().trimEnd('/').ifEmpty { null }
        }
        val root = externalStorageRoot.trimEnd('/').ifEmpty { "/storage/emulated/0" }
        val colonIdx = raw.indexOf(':')
        if (colonIdx < 0) return null
        val volume = raw.substring(0, colonIdx).trim()
        val rel = raw.substring(colonIdx + 1).trim().trim('/')
        return when {
            volume.equals("primary", ignoreCase = true) -> if (rel.isEmpty()) root else "$root/$rel"
            volume.equals("home", ignoreCase = true) -> if (rel.isEmpty()) "$root/Documents" else "$root/Documents/$rel"
            volume.matches(Regex("^[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}$")) ->
                if (rel.isEmpty()) "/storage/$volume" else "/storage/$volume/$rel"
            else -> null
        }
    }

    /**
     * Pure helper for pruning stale model state when a model is deleted from disk or picker.
     */
    fun nextActiveModelIdAfterDelete(
        currentActiveId: String?,
        deletedId: String,
        remainingModelIds: List<String>,
    ): String? = when {
        currentActiveId == null -> remainingModelIds.firstOrNull()
        currentActiveId == deletedId -> remainingModelIds.firstOrNull()
        currentActiveId in remainingModelIds -> currentActiveId
        else -> remainingModelIds.firstOrNull()
    }

    private val SHARD_REGEX = Regex("""^(.+)-(\d{5})-of-(\d{5})\.gguf$""", RegexOption.IGNORE_CASE)
    private val QUANT_REGEX = Regex(
        """(?i)(?<![A-Za-z0-9])(UD-(?:I?Q\d+(?:_[A-Z0-9]+)*)|[PT]Q\d+(?:_[A-Z0-9]+)*|IQ\d+_[A-Z0-9]+|Q\d+_(?:K_[SML]|K|0|1|NL|[A-Z0-9]+)|MXFP4|BF16|F16|F32)(?![A-Za-z0-9])""",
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

    data class CompanionMatch(
        val kind: SidecarKind,
        val cliFlag: String? = null,
        val scaledCliFlag: String? = null,
        val supportsScaling: Boolean = false,
        val commaSeparated: Boolean = false,
        val defaultSelected: Boolean = false,
        val label: String = "",
        val description: String = "",
    )

    private val LORA_REGEX = Regex("""(?i)(^|[-_./])(repair[-_]?lora|lora|adapter)([-_./]|\.gguf$)""")
    private val CVEC_REGEX = Regex("""(?i)(control[-_]?vector|cvec|steering[-_]?vec)""")
    private val VOCODER_REGEX = Regex("""(?i)(vocoder|wavtokenizer)""")
    private val MTP_REGEX = Regex("""(?i)(^mtp[-_]|[-_]mtp[-_]|[-_]mtp\.gguf$|mtp[-_]?head)""")

    fun classifyCompanion(
        fileName: String,
        extraRules: List<CompanionRule> = emptyList(),
    ): CompanionMatch? {
        val lower = fileName.lowercase()
        if (!lower.endsWith(".gguf")) return null

        // Check dynamically updated rules from sidecar-index.json first so new formats override cleanly.
        for (rule in extraRules) {
            val matched = runCatching { Regex(rule.filePattern).containsMatchIn(fileName) }.getOrDefault(false)
            if (matched) {
                return CompanionMatch(
                    kind = rule.kind,
                    cliFlag = rule.cliFlag,
                    scaledCliFlag = rule.scaledCliFlag,
                    supportsScaling = rule.supportsScaling,
                    commaSeparated = rule.commaSeparated,
                    defaultSelected = rule.defaultSelected,
                    label = rule.label,
                    description = rule.description,
                )
            }
        }

        return when {
            lower.contains("mmproj") -> CompanionMatch(
                kind = SidecarKind.MMPROJ,
                cliFlag = "--mmproj",
                defaultSelected = true,
                label = "Vision / Audio (mmproj)",
                description = "マルチモーダル用プロジェクタ",
            )
            lower.contains("dflash2") || lower.contains("dflash-2") -> CompanionMatch(
                kind = SidecarKind.DRAFT_DFLASH2,
                defaultSelected = true,
                label = "DFlash2 ドラフト",
                description = "投機デコード（DFlash2）",
            )
            lower.contains("dspark") -> CompanionMatch(
                kind = SidecarKind.DRAFT_DSPARK,
                defaultSelected = true,
                label = "DSpark ドラフト",
                description = "投機デコード（DSpark）",
            )
            lower.contains("dflash") -> CompanionMatch(
                kind = SidecarKind.DRAFT_DFLASH,
                defaultSelected = true,
                label = "DFlash ドラフト",
                description = "投機デコード（DFlash）",
            )
            MTP_REGEX.containsMatchIn(lower) -> CompanionMatch(
                kind = SidecarKind.MTP_HEAD,
                defaultSelected = true,
                label = "MTP ヘッド",
                description = "マルチトークン予測ヘッド",
            )
            LORA_REGEX.containsMatchIn(lower) -> {
                val isRepair = lower.contains("repair")
                CompanionMatch(
                    kind = SidecarKind.LORA_ADAPTER,
                    cliFlag = "--lora",
                    scaledCliFlag = "--lora-scaled",
                    supportsScaling = true,
                    commaSeparated = true,
                    defaultSelected = isRepair,
                    label = if (isRepair) "Repair LoRA アダプタ" else "LoRA アダプタ",
                    description = if (isRepair) "量子化補正・修復用 LoRA（--lora 対応）" else "追加 LoRA アダプタ（複数適用・スケール可）",
                )
            }
            CVEC_REGEX.containsMatchIn(lower) -> CompanionMatch(
                kind = SidecarKind.CONTROL_VECTOR,
                cliFlag = "--control-vector",
                scaledCliFlag = "--control-vector-scaled",
                supportsScaling = true,
                commaSeparated = true,
                defaultSelected = false,
                label = "Control Vector",
                description = "制御ベクトル（--control-vector 対応）",
            )
            VOCODER_REGEX.containsMatchIn(lower) -> CompanionMatch(
                kind = SidecarKind.VOCODER,
                cliFlag = "--model-vocoder",
                defaultSelected = false,
                label = "Vocoder / 音声モデル",
                description = "音声合成用ボコーダ",
            )
            else -> null
        }
    }

    fun classifySidecarFileName(
        fileName: String,
        extraRules: List<CompanionRule> = emptyList(),
    ): SidecarKind? = classifyCompanion(fileName, extraRules)?.kind

    fun defaultLabelForSidecar(kind: SidecarKind, fileName: String = ""): String = when (kind) {
        SidecarKind.MMPROJ -> "Vision / Audio (mmproj)"
        SidecarKind.DRAFT_DFLASH2 -> "DFlash2 ドラフト"
        SidecarKind.DRAFT_DFLASH -> "DFlash ドラフト"
        SidecarKind.DRAFT_DSPARK -> "DSpark ドラフト"
        SidecarKind.MTP_HEAD -> "MTP ヘッド"
        SidecarKind.DRAFT_SIMPLE -> "ドラフトモデル"
        SidecarKind.LORA_ADAPTER -> if (fileName.contains("repair", ignoreCase = true)) "Repair LoRA アダプタ" else "LoRA アダプタ"
        SidecarKind.CONTROL_VECTOR -> "Control Vector"
        SidecarKind.VOCODER -> "Vocoder"
        SidecarKind.OTHER_COMPANION -> "追加ファイル"
    }
}
