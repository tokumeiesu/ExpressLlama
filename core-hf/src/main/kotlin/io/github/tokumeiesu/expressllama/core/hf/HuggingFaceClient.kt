package io.github.tokumeiesu.expressllama.core.hf

import io.github.tokumeiesu.expressllama.core.model.CompanionRule
import io.github.tokumeiesu.expressllama.core.model.FeatureDefinition
import io.github.tokumeiesu.expressllama.core.model.GgufHeaderReader
import io.github.tokumeiesu.expressllama.core.model.GgufMetadata
import io.github.tokumeiesu.expressllama.core.model.GgufQuantKind
import io.github.tokumeiesu.expressllama.core.model.SidecarKind
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

enum class HfSortOption(val label: String, val apiSort: String?) {
    TRENDING("Trending", "trendingScore"),
    MOST_LIKES("Most likes", "likes"),
    MOST_DOWNLOADS("Most downloads", "downloads"),
    RECENTLY_CREATED("Recently created", "createdAt"),
    RECENTLY_UPDATED("Recently updated", "lastModified"),
    MOST_PARAMETERS("Most parameters", null),
    LEAST_PARAMETERS("Least parameters", null),
}

enum class HfSearchFilter(val label: String) {
    ALL("すべて"),
    UNSLOTH_DYNAMIC("Unsloth Dynamic"),
    VISION("Vision (mmproj)"),
    MTP("MTP"),
    DFLASH("DFlash"),
}

@Serializable
data class HfModelSummary(
    val id: String,
    val author: String = "",
    val downloads: Long = 0L,
    val likes: Long = 0L,
    val tags: List<String> = emptyList(),
    val lastModified: String? = null,
    val gated: Boolean = false,
    val parameterCount: Long = 0L,
) {
    val isUnslothDynamic: Boolean
        get() = id.contains("unsloth", ignoreCase = true) || tags.any { it.contains("dynamic", ignoreCase = true) }
    val hintsDFlash: Boolean
        get() = id.contains("dflash", ignoreCase = true) || tags.any { it.contains("dflash", ignoreCase = true) }
    val hintsMtp: Boolean
        get() = id.contains("mtp", ignoreCase = true) || tags.any { it.contains("mtp", ignoreCase = true) }
    val hintsVision: Boolean
        get() = tags.any { it.contains("vision", ignoreCase = true) || it.contains("image-text", ignoreCase = true) } ||
            id.contains("vl", ignoreCase = true) || id.contains("gemma-4", ignoreCase = true)

    fun matchedBadges(features: List<FeatureDefinition>): List<String> {
        val haystack = buildString {
            append(id)
            append(' ')
            tags.forEach { append(it); append(' ') }
        }
        return features
            .filter { it.showAsFilterChip && it.matchesText(haystack) }
            .map { it.displayName }
            .distinct()
            .take(5)
    }
}

@Serializable
data class HfFileEntry(
    val path: String,
    val sizeBytes: Long,
    val lfsSha256: String? = null,
    val downloadUrl: String,
)

@Serializable
data class QuantBundle(
    val quantLabel: String,
    val quantKind: GgufQuantKind,
    val primaryFile: HfFileEntry,
    val shardFiles: List<HfFileEntry>,
    val totalSizeBytes: Long,
)

@Serializable
data class ResolvedSidecar(
    val kind: SidecarKind,
    val repoId: String,
    val file: HfFileEntry,
    val selectedByDefault: Boolean,
    val reason: String,
    val cliFlag: String? = null,
    val scaledCliFlag: String? = null,
    val supportsScaling: Boolean = false,
    val commaSeparated: Boolean = false,
    val adapterType: String? = null,
    val ggufType: String? = null,
    val label: String = "",
)

@Serializable
data class ModelDownloadPlan(
    val mainRepoId: String,
    val quantBundle: QuantBundle,
    val hasEmbeddedMtp: Boolean,
    val sidecars: List<ResolvedSidecar>,
) {
    val totalDefaultDownloadBytes: Long
        get() = quantBundle.totalSizeBytes + sidecars.filter { it.selectedByDefault }.sumOf { it.file.sizeBytes }
}

@Serializable
data class DiffusionModelBundle(
    val label: String,
    val primaryFile: HfFileEntry,
    val isStandalone: Boolean,
)

@Serializable
data class DiffusionDownloadPlan(
    val repoId: String,
    val bundle: DiffusionModelBundle,
    val companions: List<ResolvedSidecar>,
) {
    val totalDefaultDownloadBytes: Long
        get() = bundle.primaryFile.sizeBytes + companions.filter { it.selectedByDefault }.sumOf { it.file.sizeBytes }
}

@Serializable
data class SidecarIndex(
    val schema: Int = 3,
    val updatedAt: String = "",
    val featureDefinitions: List<FeatureDefinition> = emptyList(),
    val companionRules: List<CompanionRule> = emptyList(),
    val entries: List<SidecarIndexEntry> = emptyList(),
)

@Serializable
data class SidecarIndexEntry(
    val baseModelPattern: String,
    val sidecars: List<SidecarIndexItem> = emptyList(),
)

@Serializable
data class SidecarIndexItem(
    val kind: SidecarKind,
    val repoId: String,
    val preferredQuantPatterns: List<String> = listOf("Q4_K_M", "Q4_0", "Q8_0"),
    val notes: String = "",
)

@Serializable
private data class RawSafetensorsInfo(
    val total: Long? = null,
)

@Serializable
private data class RawHfModel(
    val id: String,
    val author: String? = null,
    val downloads: Long = 0L,
    val likes: Long = 0L,
    val tags: List<String> = emptyList(),
    val lastModified: String? = null,
    val gated: JsonElement? = null,
    val cardData: RawCardData? = null,
    val safetensors: RawSafetensorsInfo? = null,
    val siblings: List<RawSibling> = emptyList(),
)

@Serializable
private data class RawCardData(
    @SerialName("base_model") val baseModel: JsonElement? = null,
)

@Serializable
private data class RawSibling(
    val rfilename: String,
    val size: Long? = null,
    val lfs: RawLfs? = null,
)

@Serializable
private data class RawLfs(
    val sha256: String? = null,
    val size: Long? = null,
)

class HuggingFaceClient(
    private val httpClient: OkHttpClient = OkHttpClient(),
    private val baseUrl: String = "https://huggingface.co",
    private val tokenProvider: () -> String? = { null },
    private val sidecarIndex: SidecarIndex = SidecarIndex(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun searchGgufModels(
        query: String,
        filter: HfSearchFilter = HfSearchFilter.ALL,
        limit: Int = 30,
    ): List<HfModelSummary> {
        val token = when (filter) {
            HfSearchFilter.ALL -> null
            HfSearchFilter.UNSLOTH_DYNAMIC -> "UD"
            HfSearchFilter.VISION -> "vision"
            HfSearchFilter.MTP -> "MTP"
            HfSearchFilter.DFLASH -> "DFlash"
        }
        return searchGgufModels(query = query, searchToken = token, limit = limit)
    }

    suspend fun searchGgufModels(
        query: String,
        searchToken: String?,
        author: String? = null,
        sort: HfSortOption = HfSortOption.TRENDING,
        limit: Int = 30,
    ): List<HfModelSummary> = withContext(Dispatchers.IO) {
        val rawQ = query.trim()
        // Support `author:unsloth` or `owner/repo` cleanly in the main search box too!
        val authorMatch = Regex("""(?:^|\s)author:([^\s]+)""", RegexOption.IGNORE_CASE).find(rawQ)
        val effectiveAuthor = author?.trim()?.takeIf { it.isNotEmpty() }
            ?: authorMatch?.groupValues?.get(1)?.trim()
            ?: if (rawQ.contains('/') && !rawQ.contains(' ')) rawQ.substringBefore('/') else null
        val cleanedQ = (if (authorMatch != null) rawQ.removeRange(authorMatch.range).trim() else rawQ)
            .let { q -> if (effectiveAuthor != null && q.contains('/') && !q.contains(' ')) q.substringAfter('/') else q }
        val tok = searchToken?.trim().orEmpty()
        val searchTerm = buildString {
            append(cleanedQ)
            if (tok.isNotEmpty() && !cleanedQ.contains(tok, ignoreCase = true)) {
                if (isNotEmpty()) append(' ')
                append(tok)
            }
        }.trim()

        val apiSort = sort.apiSort ?: "downloads"
        val fetchLimit = if (sort.apiSort == null) maxOf(limit, 80) else limit
        val primaryUrl = "$baseUrl/api/models".toHttpUrl().newBuilder()
            .addQueryParameter("filter", "gguf")
            .addQueryParameter("sort", apiSort)
            .addQueryParameter("direction", "-1")
            .addQueryParameter("limit", fetchLimit.toString())
            .apply {
                if (!effectiveAuthor.isNullOrBlank()) addQueryParameter("author", effectiveAuthor)
                if (searchTerm.isNotEmpty()) addQueryParameter("search", searchTerm)
            }
            .build()

        val combined = linkedMapOf<String, HfModelSummary>()
        parseModelList(getText(primaryUrl.toString())).forEach { combined[it.id] = it }
        // Unified search box: single token with no explicit author:/slash also searches matching uploaders.
        if (effectiveAuthor.isNullOrBlank() && cleanedQ.isNotEmpty() && !cleanedQ.contains(' ')) {
            runCatching {
                val authorUrl = "$baseUrl/api/models".toHttpUrl().newBuilder()
                    .addQueryParameter("filter", "gguf")
                    .addQueryParameter("author", cleanedQ)
                    .addQueryParameter("sort", apiSort)
                    .addQueryParameter("direction", "-1")
                    .addQueryParameter("limit", minOf(fetchLimit, 20).toString())
                    .apply { if (tok.isNotEmpty()) addQueryParameter("search", tok) }
                    .build()
                parseModelList(getText(authorUrl.toString())).forEach { combined.putIfAbsent(it.id, it) }
            }
        }
        applyClientSort(combined.values.toList(), sort, limit)
    }

    private fun parseModelList(body: String): List<HfModelSummary> {
        val raw = json.decodeFromString<List<RawHfModel>>(body)
        return raw.map {
            val isGated = when (val g = it.gated) {
                is JsonPrimitive -> g.content != "false" && g.content.isNotBlank()
                else -> false
            }
            HfModelSummary(
                id = it.id,
                author = it.author ?: it.id.substringBefore('/', ""),
                downloads = it.downloads,
                likes = it.likes,
                tags = it.tags,
                lastModified = it.lastModified,
                gated = isGated,
                parameterCount = it.safetensors?.total ?: estimateParamsFromId(it.id),
            )
        }
    }

    suspend fun fetchRepoReadme(repoId: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val text = getText("$baseUrl/$repoId/raw/main/README.md")
            stripYamlFrontmatter(text).trim().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    suspend fun fetchRepoDetails(repoId: String): Pair<List<HfFileEntry>, List<String>> = withContext(Dispatchers.IO) {
        val url = "$baseUrl/api/models/$repoId?blobs=true"
        val raw = json.decodeFromString<RawHfModel>(getText(url))
        val files = raw.siblings
            .filter { it.rfilename.endsWith(".gguf", ignoreCase = true) }
            .map { s ->
                val size = s.lfs?.size ?: s.size ?: 0L
                val encodedPath = s.rfilename.split('/').joinToString("/") { seg ->
                    java.net.URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
                }
                HfFileEntry(
                    path = s.rfilename,
                    sizeBytes = size,
                    lfsSha256 = s.lfs?.sha256,
                    downloadUrl = "$baseUrl/$repoId/resolve/main/$encodedPath?download=true",
                )
            }
        val baseModels = extractBaseModels(raw.cardData?.baseModel)
        files to baseModels
    }

    suspend fun searchDiffusionModels(
        query: String,
        author: String? = null,
        sort: HfSortOption = HfSortOption.TRENDING,
        limit: Int = 30,
    ): List<HfModelSummary> = withContext(Dispatchers.IO) {
        val rawQ = query.trim()
        val authorMatch = Regex("""(?:^|\s)author:([^\s]+)""", RegexOption.IGNORE_CASE).find(rawQ)
        val effectiveAuthor = author?.trim()?.takeIf { it.isNotEmpty() }
            ?: authorMatch?.groupValues?.get(1)?.trim()
            ?: if (rawQ.contains('/') && !rawQ.contains(' ')) rawQ.substringBefore('/') else null
        val cleanedQ = (if (authorMatch != null) rawQ.removeRange(authorMatch.range).trim() else rawQ)
            .let { q -> if (effectiveAuthor != null && q.contains('/') && !q.contains(' ')) q.substringAfter('/') else q }
        val apiSort = sort.apiSort ?: "downloads"
        val fetchLimit = if (sort.apiSort == null) maxOf(limit, 80) else limit
        val primaryUrl = "$baseUrl/api/models".toHttpUrl().newBuilder()
            .addQueryParameter("filter", "text-to-image")
            .addQueryParameter("sort", apiSort)
            .addQueryParameter("direction", "-1")
            .addQueryParameter("limit", fetchLimit.toString())
            .apply {
                if (!effectiveAuthor.isNullOrBlank()) addQueryParameter("author", effectiveAuthor)
                if (cleanedQ.isNotEmpty()) addQueryParameter("search", cleanedQ)
            }
            .build()
        val combined = linkedMapOf<String, HfModelSummary>()
        parseModelList(getText(primaryUrl.toString())).forEach { combined[it.id] = it }
        if (effectiveAuthor.isNullOrBlank() && cleanedQ.isNotEmpty() && !cleanedQ.contains(' ')) {
            runCatching {
                val authorUrl = "$baseUrl/api/models".toHttpUrl().newBuilder()
                    .addQueryParameter("filter", "text-to-image")
                    .addQueryParameter("author", cleanedQ)
                    .addQueryParameter("sort", apiSort)
                    .addQueryParameter("direction", "-1")
                    .addQueryParameter("limit", minOf(fetchLimit, 20).toString())
                    .build()
                parseModelList(getText(authorUrl.toString())).forEach { combined.putIfAbsent(it.id, it) }
            }
        }
        applyClientSort(combined.values.toList(), sort, limit)
    }

    suspend fun fetchDiffusionRepoFiles(repoId: String): List<HfFileEntry> = withContext(Dispatchers.IO) {
        val url = "$baseUrl/api/models/$repoId?blobs=true"
        val raw = json.decodeFromString<RawHfModel>(getText(url))
        raw.siblings
            .filter { s ->
                val l = s.rfilename.lowercase()
                l.endsWith(".safetensors") || l.endsWith(".gguf") || l.endsWith(".ckpt") || l.endsWith(".sft")
            }
            .map { s ->
                val size = s.lfs?.size ?: s.size ?: 0L
                val encodedPath = s.rfilename.split('/').joinToString("/") { seg ->
                    java.net.URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
                }
                HfFileEntry(
                    path = s.rfilename,
                    sizeBytes = size,
                    lfsSha256 = s.lfs?.sha256,
                    downloadUrl = "$baseUrl/$repoId/resolve/main/$encodedPath?download=true",
                )
            }
            .sortedBy { it.sizeBytes }
    }

    private fun isDiffusionCompanionName(path: String): Boolean {
        val lower = path.lowercase()
        val fileName = lower.substringAfterLast('/')
        return fileName.contains("vae") ||
            fileName == "ae.safetensors" || fileName == "ae.sft" ||
            fileName.contains("taesd") ||
            fileName.contains("clip_l") || fileName.contains("clip_g") ||
            fileName.contains("t5xxl") || fileName.contains("umt5") ||
            fileName.contains("text_encoder") || lower.contains("text_encoder/") ||
            lower.contains("/vae/") || lower.contains("/lora/") ||
            fileName.contains("lora") || fileName.contains("controlnet") ||
            fileName.contains("ip-adapter") || fileName.contains("adapter") ||
            fileName.contains("mmproj") || fileName.contains("upscal")
    }

    private fun isStandaloneDiffusion(repoId: String, fileName: String): Boolean {
        val h = "$repoId $fileName".lowercase()
        return h.contains("flux") || h.contains("sd3") || h.contains("qwen-image") ||
            h.contains("z-image") || h.contains("z_image") || h.contains("wan") ||
            h.contains("chroma") || h.contains("hidream") || h.contains("lumina")
    }

    fun groupDiffusionBundles(repoId: String, files: List<HfFileEntry>): List<DiffusionModelBundle> {
        val candidates = files.filter { !isDiffusionCompanionName(it.path) }
            .ifEmpty { files }
            .filter { it.sizeBytes >= 100L * 1024 * 1024 || files.size <= 3 }
            .ifEmpty { files }
        return candidates
            .sortedWith(compareBy({ it.path.count { ch -> ch == '/' } }, { it.sizeBytes }))
            .map { f ->
                val name = f.path.substringAfterLast('/')
                val label = StoragePaths.detectQuantLabel(name)
                    .ifBlank { name.substringBeforeLast('.').take(28) }
                DiffusionModelBundle(
                    label = label,
                    primaryFile = f,
                    isStandalone = isStandaloneDiffusion(repoId, name),
                )
            }
    }

    fun resolveDiffusionDownloadPlan(
        repoId: String,
        bundle: DiffusionModelBundle,
        allFiles: List<HfFileEntry>,
    ): DiffusionDownloadPlan {
        val companions = mutableListOf<ResolvedSidecar>()
        val otherFiles = allFiles.filter { it.path != bundle.primaryFile.path }
        val standalone = bundle.isStandalone
        val repoLower = repoId.lowercase()

        fun pickCompact(list: List<HfFileEntry>): HfFileEntry? =
            pickByPreferredPatterns(list, listOf("Q4_K_M", "Q4_0", "Q5", "Q8_0", "fp8", "bf16", "fp16"))
                ?: list.minByOrNull { it.sizeBytes }

        // 1. VAE / Autoencoder
        val vaes = otherFiles.filter {
            val l = it.path.lowercase(); val fn = l.substringAfterLast('/')
            fn.contains("vae") || fn == "ae.safetensors" || fn == "ae.sft" || l.contains("/vae/")
        }
        pickCompact(vaes)?.let { f ->
            companions += ResolvedSidecar(
                kind = SidecarKind.OTHER_COMPANION,
                repoId = repoId,
                file = f,
                selectedByDefault = standalone || f.path.substringAfterLast('/').lowercase().startsWith("ae."),
                reason = if (standalone) "画像デコードに必須の VAE" else "同一リポジトリの VAE（色再現向上）",
                cliFlag = "--vae",
                label = "VAE (画像エンコーダ/デコーダ)",
            )
        }

        // 2. T5 / UMT5 / Qwen / LLM text encoder
        val textEncoders = otherFiles.filter {
            val l = it.path.lowercase(); val fn = l.substringAfterLast('/')
            fn.contains("t5xxl") || fn.contains("umt5") || fn.contains("text_encoder") ||
                (fn.contains("qwen") && standalone && !fn.contains("qwen-image")) ||
                l.contains("/text_encoder")
        }.filterNot { it.path in companions.map { c -> c.file.path } }
        pickCompact(textEncoders)?.let { f ->
            val fn = f.path.substringAfterLast('/')
            val isLlm = fn.contains("qwen", ignoreCase = true) || fn.contains("gemma", ignoreCase = true)
            companions += ResolvedSidecar(
                kind = SidecarKind.OTHER_COMPANION,
                repoId = repoId,
                file = f,
                selectedByDefault = standalone,
                reason = if (standalone) "プロンプト理解に必須のテキストエンコーダ" else "同一リポジトリのテキストエンコーダ",
                cliFlag = if (isLlm) "--llm" else "--t5xxl",
                label = if (isLlm) "LLM テキストエンコーダ" else "T5 テキストエンコーダ",
            )
        }

        // 3. CLIP-L
        val clipLs = otherFiles.filter { it.path.lowercase().contains("clip_l") }
        pickCompact(clipLs)?.let { f ->
            companions += ResolvedSidecar(
                kind = SidecarKind.OTHER_COMPANION,
                repoId = repoId,
                file = f,
                selectedByDefault = standalone,
                reason = "FLUX / SD3 用の必須 CLIP-L エンコーダ",
                cliFlag = "--clip_l",
                label = "CLIP-L エンコーダ",
            )
        }

        // 4. CLIP-G
        val clipGs = otherFiles.filter { it.path.lowercase().contains("clip_g") }
        pickCompact(clipGs)?.let { f ->
            val needG = repoLower.contains("sd3") || repoLower.contains("sdxl")
            companions += ResolvedSidecar(
                kind = SidecarKind.OTHER_COMPANION,
                repoId = repoId,
                file = f,
                selectedByDefault = standalone && needG,
                reason = "SD3 / SDXL 用の CLIP-G エンコーダ",
                cliFlag = "--clip_g",
                label = "CLIP-G エンコーダ",
            )
        }

        // 5. Optional LoRAs / ControlNet / Adapters / TAESD
        val usedPaths = companions.map { it.file.path }.toSet()
        otherFiles.filter { it.path !in usedPaths }.forEach { f ->
            val l = f.path.lowercase()
            val fn = f.path.substringAfterLast('/')
            when {
                l.contains("lora") || l.contains("adapter") || l.contains("hyper") || l.contains("lightning") -> {
                    companions += ResolvedSidecar(
                        kind = SidecarKind.LORA_ADAPTER,
                        repoId = repoId,
                        file = f,
                        selectedByDefault = false,
                        reason = "同一リポジトリの LoRA / 高速化アダプタ（任意）",
                        cliFlag = "--lora-model-dir",
                        label = "LoRA / アダプタ",
                    )
                }
                l.contains("controlnet") || l.contains("taesd") -> {
                    companions += ResolvedSidecar(
                        kind = SidecarKind.OTHER_COMPANION,
                        repoId = repoId,
                        file = f,
                        selectedByDefault = false,
                        reason = if (l.contains("taesd")) "高速プレビュー用 TAESD（任意）" else "ControlNet モデル（任意）",
                        cliFlag = if (l.contains("taesd")) "--taesd" else "--control-net",
                        label = if (l.contains("taesd")) "TAESD" else "ControlNet ($fn)",
                    )
                }
            }
        }

        return DiffusionDownloadPlan(repoId = repoId, bundle = bundle, companions = companions)
    }

    /**
     * Same as [resolveDiffusionDownloadPlan], plus automatic cross-repo lookup on Hugging Face
     * when a standalone DiT repo (such as `chatrlabs/Qwen-Image-2.1-Uncensored-Omni-Quantized`)
     * ships weights without its required VAE or LLM text encoder.
     */
    suspend fun resolveDiffusionDownloadPlanWithHub(
        repoId: String,
        bundle: DiffusionModelBundle,
        allFiles: List<HfFileEntry>,
    ): DiffusionDownloadPlan = withContext(Dispatchers.IO) {
        val basePlan = resolveDiffusionDownloadPlan(repoId, bundle, allFiles)
        if (!bundle.isStandalone) return@withContext basePlan
        val hasVae = basePlan.companions.any { it.cliFlag == "--vae" }
        val hasTextEnc = basePlan.companions.any { it.cliFlag == "--llm" || it.cliFlag == "--t5xxl" || it.cliFlag == "--clip_l" }
        if (hasVae && hasTextEnc) return@withContext basePlan

        val hay = "$repoId ${bundle.primaryFile.path}".lowercase()
        val isQwenImage21 = hay.contains("qwen-image-2.1") || hay.contains("qwen_image_2.1") || hay.contains("qwen-image2.1")
        val isQwenImage = !isQwenImage21 && (hay.contains("qwen-image") || hay.contains("qwen_image"))
        if (!isQwenImage21 && !isQwenImage) return@withContext basePlan

        val extras = mutableListOf<ResolvedSidecar>()
        val vaeRepo = if (isQwenImage21) "Comfy-Org/Qwen-Image-2.1" else "Comfy-Org/Qwen-Image"
        val llmRepo = if (isQwenImage21) "unsloth/Qwen3-VL-8B-Instruct-GGUF" else "unsloth/Qwen2.5-VL-7B-Instruct-GGUF"

        if (!hasVae) {
            runCatching { fetchDiffusionRepoFiles(vaeRepo) }.getOrNull()?.let { vaeFiles ->
                val picked = vaeFiles.firstOrNull {
                    val l = it.path.lowercase()
                    l.contains("vae/") && l.endsWith(".safetensors")
                } ?: vaeFiles.firstOrNull { it.path.lowercase().contains("vae") }
                picked?.let { f ->
                    extras += ResolvedSidecar(
                        kind = SidecarKind.OTHER_COMPANION,
                        repoId = vaeRepo,
                        file = f,
                        selectedByDefault = true,
                        reason = "別リポジトリ ($vaeRepo) の必須 VAE",
                        cliFlag = "--vae",
                        label = "VAE (画像デコーダ)",
                    )
                }
            }
        }
        if (!hasTextEnc) {
            runCatching { fetchDiffusionRepoFiles(llmRepo) }.getOrNull()?.let { llmFiles ->
                val ggufs = llmFiles.filter {
                    val n = it.path.substringAfterLast('/').lowercase()
                    n.endsWith(".gguf") && !n.contains("mmproj")
                }
                val picked = pickByPreferredPatterns(ggufs, listOf("Q4_K_M", "Q4_0", "UD-Q4_K_XL", "Q5_K_M", "Q8_0"))
                    ?: ggufs.minByOrNull { it.sizeBytes }
                picked?.let { f ->
                    extras += ResolvedSidecar(
                        kind = SidecarKind.OTHER_COMPANION,
                        repoId = llmRepo,
                        file = f,
                        selectedByDefault = true,
                        reason = "別リポジトリ ($llmRepo) の必須 LLM テキストエンコーダ",
                        cliFlag = "--llm",
                        label = "LLM テキストエンコーダ",
                    )
                }
            }
        }
        if (extras.isEmpty()) basePlan
        else basePlan.copy(companions = extras + basePlan.companions)
    }

    /**
     * Groups main model GGUFs (combining sharded GGUF sets) separately from companions
     * (mmproj, DFlash/MTP, LoRA, Repair-LoRA, Control Vectors, Vocoder, and rule-defined types).
     */
    fun groupQuantBundles(files: List<HfFileEntry>): List<QuantBundle> {
        val rules = sidecarIndex.companionRules
        val nonSidecars = files
            .filter { StoragePaths.classifyCompanion(it.path.substringAfterLast('/'), rules) == null }
            .sortedWith(compareBy({ it.path.count { ch -> ch == '/' } }, { it.path.lowercase() }))

        val shardGroups = linkedMapOf<String, MutableList<HfFileEntry>>()
        val singles = mutableListOf<HfFileEntry>()

        for (file in nonSidecars) {
            val name = file.path.substringAfterLast('/')
            val shard = StoragePaths.parseShard(name)
            if (shard != null) {
                val stemKey = file.path.substringBeforeLast('/', "") + "/" + shard.stem
                shardGroups.getOrPut(stemKey) { mutableListOf() }.add(file)
            } else {
                singles += file
            }
        }

        val allBundles = mutableListOf<QuantBundle>()
        for (file in singles) {
            val name = file.path.substringAfterLast('/')
            val label = StoragePaths.detectQuantLabel(name).ifBlank { name.removeSuffix(".gguf") }
            allBundles += QuantBundle(
                quantLabel = label,
                quantKind = StoragePaths.classifyQuantKind(name),
                primaryFile = file,
                shardFiles = listOf(file),
                totalSizeBytes = file.sizeBytes,
            )
        }
        for ((stemKey, shards) in shardGroups) {
            val sorted = shards.sortedBy { StoragePaths.parseShard(it.path.substringAfterLast('/'))?.index ?: 0 }
            val stemName = stemKey.substringAfterLast('/')
            val label = StoragePaths.detectQuantLabel(stemName).ifBlank { stemName }
            allBundles += QuantBundle(
                quantLabel = label,
                quantKind = StoragePaths.classifyQuantKind(stemName),
                primaryFile = sorted.first(),
                shardFiles = sorted,
                totalSizeBytes = sorted.sumOf { it.sizeBytes },
            )
        }
        // Deduplicate only exact same stem/filename copies in subfolders (preferring root level),
        // so distinct variants like PQ2_0 vs Q2_0 are ALWAYS kept separately!
        return allBundles
            .sortedWith(compareBy({ it.primaryFile.path.count { ch -> ch == '/' } }, { it.totalSizeBytes }))
            .distinctBy { b ->
                val fn = b.primaryFile.path.substringAfterLast('/')
                (StoragePaths.parseShard(fn)?.stem ?: fn.removeSuffix(".gguf")).lowercase()
            }
            .sortedWith(compareBy({ it.totalSizeBytes }, { it.primaryFile.path.lowercase() }))
    }

    companion object {
        private val PARAM_REGEX = Regex("""(?<![A-Za-z0-9])(\d+(?:\.\d+)?)\s*([BM])(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)

        fun estimateParamsFromId(repoId: String): Long {
            val match = PARAM_REGEX.find(repoId.substringAfterLast('/')) ?: return 0L
            val num = match.groupValues[1].toDoubleOrNull() ?: return 0L
            return when (match.groupValues[2].uppercase()) {
                "B" -> (num * 1_000_000_000.0).toLong()
                "M" -> (num * 1_000_000.0).toLong()
                else -> 0L
            }
        }

        fun stripYamlFrontmatter(markdown: String): String {
            if (!markdown.startsWith("---")) return markdown
            val end = markdown.indexOf("\n---", startIndex = 3)
            return if (end > 0) {
                val afterFence = markdown.indexOf('\n', startIndex = end + 4)
                if (afterFence >= 0) markdown.substring(afterFence + 1) else ""
            } else markdown
        }

        fun applyClientSort(list: List<HfModelSummary>, sort: HfSortOption, limit: Int): List<HfModelSummary> = when (sort) {
            HfSortOption.MOST_PARAMETERS -> list.sortedWith(compareByDescending<HfModelSummary> { it.parameterCount }.thenByDescending { it.downloads })
            HfSortOption.LEAST_PARAMETERS -> list.sortedWith(
                compareBy<HfModelSummary> { if (it.parameterCount > 0L) it.parameterCount else Long.MAX_VALUE }
                    .thenByDescending { it.downloads },
            )
            else -> list
        }.take(limit)
    }

    /**
     * Collects companion GGUF files from a repository (LoRA, Repair-LoRA, Control Vectors, mmproj,
     * drafts, vocoder, etc.), deduplicating subfolder duplicates by preferring root-level files.
     */
    fun extractRepoCompanions(repoId: String, repoFiles: List<HfFileEntry>): List<ResolvedSidecar> {
        val rules = sidecarIndex.companionRules
        return repoFiles
            .sortedWith(compareBy({ it.path.count { ch -> ch == '/' } }, { it.path.lowercase() }))
            .mapNotNull { file ->
                val name = file.path.substringAfterLast('/')
                val match = StoragePaths.classifyCompanion(name, rules) ?: return@mapNotNull null
                match to file
            }
            .distinctBy { (_, file) -> file.path.substringAfterLast('/').lowercase() }
            .map { (match, file) ->
                val name = file.path.substringAfterLast('/')
                ResolvedSidecar(
                    kind = match.kind,
                    repoId = repoId,
                    file = file,
                    selectedByDefault = match.defaultSelected,
                    reason = match.description.ifBlank { "同一リポジトリの ${match.label}" },
                    cliFlag = match.cliFlag,
                    scaledCliFlag = match.scaledCliFlag,
                    supportsScaling = match.supportsScaling,
                    commaSeparated = match.commaSeparated,
                    label = match.label.ifBlank { StoragePaths.defaultLabelForSidecar(match.kind, name) },
                )
            }
    }

    /**
     * 3-stage automatic companion & sidecar resolver:
     * 1) Inspect same repository for mmproj, mtp-*, *-DFlash*, *-DFlash2*, *-DSpark*, LoRA / Repair-LoRA,
     *    Control Vectors, Vocoder, and rule-defined companions; also Range-probe the main GGUF for embedded MTP
     *    and probe small ambiguous GGUFs so oddly-named adapters are reclassified via GGUF metadata.
     * 2) Search Hugging Face Hub (and curated sidecar-index.json) for matching cross-repo
     *    DFlash2 / DFlash / MTP GGUF draft repositories using normalized base model keys.
     * 3) Deduplicate and auto-select defaults (mmproj + best speculative drafter + Repair-LoRA;
     *    optional LoRAs / Control Vectors stay unchecked until toggled by the user).
     */
    suspend fun resolveDownloadPlan(
        repoId: String,
        bundle: QuantBundle,
        repoFiles: List<HfFileEntry>,
        baseModels: List<String>,
        enableRangeProbe: Boolean = true,
    ): ModelDownloadPlan = withContext(Dispatchers.IO) {
        val sidecars = mutableListOf<ResolvedSidecar>()
        val rules = sidecarIndex.companionRules

        // Stage 1a: Range-probe main GGUF header for embedded MTP (nextn_predict_layers > 0).
        val embeddedMtp = if (enableRangeProbe) {
            probeGgufMetadata(bundle.primaryFile.downloadUrl, 2_097_151)?.hasEmbeddedMtp == true
        } else {
            false
        }

        // Stage 1b: Same-repository companions (deduped so root copies beat subfolders).
        val sameRepoCompanions = repoFiles
            .sortedWith(compareBy({ it.path.count { ch -> ch == '/' } }, { it.path.lowercase() }))
            .mapNotNull { file ->
                val match = StoragePaths.classifyCompanion(file.path.substringAfterLast('/'), rules)
                match?.let { it to file }
            }
            .distinctBy { (_, file) -> file.path.substringAfterLast('/').lowercase() }

        pickBestFile(sameRepoCompanions.filter { it.first.kind == SidecarKind.MMPROJ }.map { it.second }, preferMmproj = true)?.let {
            sidecars += ResolvedSidecar(
                kind = SidecarKind.MMPROJ,
                repoId = repoId,
                file = it,
                selectedByDefault = true,
                reason = "同一リポジトリの Vision/Audio プロジェクタ",
                cliFlag = "--mmproj",
                label = "Vision / Audio (mmproj)",
            )
        }
        pickBestFile(sameRepoCompanions.filter { it.first.kind == SidecarKind.DRAFT_DFLASH2 }.map { it.second })?.let {
            sidecars += ResolvedSidecar(
                kind = SidecarKind.DRAFT_DFLASH2,
                repoId = repoId,
                file = it,
                selectedByDefault = true,
                reason = "同一リポジトリの DFlash2 ドラフト",
                label = "DFlash2 ドラフト",
            )
        }
        pickBestFile(sameRepoCompanions.filter { it.first.kind == SidecarKind.DRAFT_DFLASH }.map { it.second })?.let {
            sidecars += ResolvedSidecar(
                kind = SidecarKind.DRAFT_DFLASH,
                repoId = repoId,
                file = it,
                selectedByDefault = sidecars.none { s -> s.kind == SidecarKind.DRAFT_DFLASH2 },
                reason = "同一リポジトリの DFlash ドラフト",
                label = "DFlash ドラフト",
            )
        }
        pickBestFile(sameRepoCompanions.filter { it.first.kind == SidecarKind.DRAFT_DSPARK }.map { it.second })?.let {
            sidecars += ResolvedSidecar(
                kind = SidecarKind.DRAFT_DSPARK,
                repoId = repoId,
                file = it,
                selectedByDefault = sidecars.none { s -> s.kind == SidecarKind.DRAFT_DFLASH2 || s.kind == SidecarKind.DRAFT_DFLASH },
                reason = "同一リポジトリの DSpark ドラフト",
                label = "DSpark ドラフト",
            )
        }
        if (!embeddedMtp) {
            pickBestFile(sameRepoCompanions.filter { it.first.kind == SidecarKind.MTP_HEAD }.map { it.second })?.let {
                val hasBetter = sidecars.any { s ->
                    s.kind == SidecarKind.DRAFT_DFLASH2 || s.kind == SidecarKind.DRAFT_DFLASH || s.kind == SidecarKind.DRAFT_DSPARK
                }
                sidecars += ResolvedSidecar(
                    kind = SidecarKind.MTP_HEAD,
                    repoId = repoId,
                    file = it,
                    selectedByDefault = !hasBetter,
                    reason = "同一リポジトリの MTP ヘッド",
                    label = "MTP ヘッド",
                )
            }
        }

        // Non-speculative companions (LoRA, Repair-LoRA, Control Vector, Vocoder, custom rule companions).
        val auxKinds = setOf(
            SidecarKind.LORA_ADAPTER,
            SidecarKind.CONTROL_VECTOR,
            SidecarKind.VOCODER,
            SidecarKind.OTHER_COMPANION,
        )
        sameRepoCompanions.filter { it.first.kind in auxKinds }.forEach { (match, file) ->
            val name = file.path.substringAfterLast('/')
            sidecars += ResolvedSidecar(
                kind = match.kind,
                repoId = repoId,
                file = file,
                selectedByDefault = match.defaultSelected,
                reason = match.description.ifBlank { "同一リポジトリの ${match.label.ifBlank { name }}" },
                cliFlag = match.cliFlag,
                scaledCliFlag = match.scaledCliFlag,
                supportsScaling = match.supportsScaling,
                commaSeparated = match.commaSeparated,
                label = match.label.ifBlank { StoragePaths.defaultLabelForSidecar(match.kind, name) },
            )
        }

        // Stage 1c: Metadata-probe small unclassified GGUF files (< 512 MiB and < half main model)
        // so future adapters/control vectors without conventional filenames are still caught automatically.
        if (enableRangeProbe) {
            val existingNames = sidecars.map { it.file.path.substringAfterLast('/').lowercase() }.toSet()
            val ambiguous = repoFiles
                .filter { f ->
                    val name = f.path.substringAfterLast('/')
                    name.lowercase() !in existingNames &&
                        f.path != bundle.primaryFile.path &&
                        StoragePaths.classifyCompanion(name, rules) == null &&
                        f.sizeBytes in 1L..(512L * 1024 * 1024) &&
                        bundle.totalSizeBytes > f.sizeBytes * 2
                }
                .take(4)
            for (cand in ambiguous) {
                val meta = probeGgufMetadata(cand.downloadUrl, 65_535) ?: continue
                val metaKind = meta.classifyCompanionFromMetadata() ?: continue
                if (metaKind in auxKinds || metaKind == SidecarKind.MMPROJ) {
                    val name = cand.path.substringAfterLast('/')
                    val isLora = metaKind == SidecarKind.LORA_ADAPTER
                    val isCvec = metaKind == SidecarKind.CONTROL_VECTOR
                    sidecars += ResolvedSidecar(
                        kind = metaKind,
                        repoId = repoId,
                        file = cand,
                        selectedByDefault = metaKind == SidecarKind.MMPROJ,
                        reason = "GGUFメタデータ自動検出 (type=${meta.generalType ?: "-"}, adapter=${meta.adapterType ?: "-"})",
                        cliFlag = when (metaKind) {
                            SidecarKind.MMPROJ -> "--mmproj"
                            SidecarKind.LORA_ADAPTER -> "--lora"
                            SidecarKind.CONTROL_VECTOR -> "--control-vector"
                            SidecarKind.VOCODER -> "--model-vocoder"
                            else -> null
                        },
                        scaledCliFlag = when (metaKind) {
                            SidecarKind.LORA_ADAPTER -> "--lora-scaled"
                            SidecarKind.CONTROL_VECTOR -> "--control-vector-scaled"
                            else -> null
                        },
                        supportsScaling = isLora || isCvec,
                        commaSeparated = isLora || isCvec,
                        adapterType = meta.adapterType,
                        ggufType = meta.generalType,
                        label = StoragePaths.defaultLabelForSidecar(metaKind, name),
                    )
                }
            }
        }

        // Stage 2: Cross-repo lookup via curated index + HF search (if no DFlash2/DFlash found yet).
        val modelKey = normalizeModelKey(baseModels.firstOrNull() ?: repoId)
        val hasDFlash = sidecars.any { it.kind == SidecarKind.DRAFT_DFLASH2 || it.kind == SidecarKind.DRAFT_DFLASH }
        if (!hasDFlash && modelKey.isNotBlank()) {
            // 2a: Curated index lookup
            val indexMatches = sidecarIndex.entries.filter { entry ->
                runCatching { Regex(entry.baseModelPattern).containsMatchIn(repoId) ||
                    baseModels.any { bm -> Regex(entry.baseModelPattern).containsMatchIn(bm) }
                }.getOrDefault(false)
            }.flatMap { it.sidecars }

            for (item in indexMatches) {
                runCatching {
                    val (candidateFiles, _) = fetchRepoDetails(item.repoId)
                    val picked = pickByPreferredPatterns(candidateFiles, item.preferredQuantPatterns)
                    if (picked != null && sidecars.none { it.kind == item.kind }) {
                        sidecars += ResolvedSidecar(
                            kind = item.kind,
                            repoId = item.repoId,
                            file = picked,
                            selectedByDefault = false,
                            reason = "別リポジトリ候補（互換性確認の上で任意選択） · ${item.notes.ifBlank { item.repoId }}",
                            label = StoragePaths.defaultLabelForSidecar(item.kind, picked.path.substringAfterLast('/')),
                        )
                    }
                }
            }

            // 2b: Dynamic HF search for "<modelKey> DFlash2" / "<modelKey> DFlash"
            if (sidecars.none { it.kind == SidecarKind.DRAFT_DFLASH2 || it.kind == SidecarKind.DRAFT_DFLASH }) {
                val candidates = runCatching {
                    searchGgufModels("$modelKey DFlash", HfSearchFilter.ALL, limit = 8)
                }.getOrDefault(emptyList())

                val matched = candidates.firstOrNull { cand ->
                    val normCand = cand.id.lowercase().replace("-", "").replace("_", "")
                    val normKey = modelKey.lowercase().replace("-", "").replace("_", "")
                    normCand.contains("dflash") && normCand.contains(normKey)
                }
                if (matched != null) {
                    runCatching {
                        val (candFiles, _) = fetchRepoDetails(matched.id)
                        val kind = if (matched.id.contains("dflash2", ignoreCase = true) ||
                            candFiles.any { it.path.contains("dflash2", ignoreCase = true) }
                        ) {
                            SidecarKind.DRAFT_DFLASH2
                        } else {
                            SidecarKind.DRAFT_DFLASH
                        }
                        pickBestFile(candFiles)?.let { file ->
                            sidecars += ResolvedSidecar(
                                kind = kind,
                                repoId = matched.id,
                                file = file,
                                selectedByDefault = false,
                                reason = "別リポジトリ候補（互換性確認の上で任意選択） · ${matched.id}",
                                label = StoragePaths.defaultLabelForSidecar(kind, file.path.substringAfterLast('/')),
                            )
                        }
                    }
                }
            }
        }

        // Stage 3: Only auto-select same-repository files for compatibility safety.
        // Cross-repo suggestions remain listed and one-tap selectable, defaulting to OFF.
        val specPriority = listOf(
            SidecarKind.DRAFT_DFLASH2,
            SidecarKind.DRAFT_DFLASH,
            SidecarKind.DRAFT_DSPARK,
            SidecarKind.MTP_HEAD,
        )
        val sameRepoBestSpecKind = specPriority.firstOrNull { k ->
            sidecars.any { it.repoId == repoId && it.kind == k }
        }
        val normalized = sidecars.map { sc ->
            val isSameRepo = sc.repoId == repoId
            when {
                !isSameRepo -> sc.copy(selectedByDefault = false)
                sc.kind == SidecarKind.MMPROJ -> sc.copy(selectedByDefault = true)
                embeddedMtp && sc.kind == SidecarKind.MTP_HEAD -> sc.copy(selectedByDefault = false)
                sc.kind in specPriority -> sc.copy(selectedByDefault = sc.kind == sameRepoBestSpecKind)
                else -> sc
            }
        }

        ModelDownloadPlan(
            mainRepoId = repoId,
            quantBundle = bundle,
            hasEmbeddedMtp = embeddedMtp,
            sidecars = normalized,
        )
    }

    private fun probeGgufMetadata(downloadUrl: String, endByteInclusive: Int): GgufMetadata? = runCatching {
        val req = Request.Builder()
            .url(downloadUrl)
            .header("Range", "bytes=0-$endByteInclusive")
            .apply { tokenProvider()?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") } }
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 206) return@use null
            val bytes = resp.body?.bytes() ?: return@use null
            GgufHeaderReader.parseBytes(bytes)
        }
    }.getOrNull()

    private fun pickBestFile(files: List<HfFileEntry>, preferMmproj: Boolean = false): HfFileEntry? {
        if (files.isEmpty()) return null
        val patterns = if (preferMmproj) {
            listOf("Q8_0", "F16", "BF16")
        } else {
            listOf("Q4_K_M", "Q4_0", "Q8_0", "BF16", "F16")
        }
        return pickByPreferredPatterns(files, patterns) ?: files.minByOrNull { it.sizeBytes }
    }

    private fun pickByPreferredPatterns(files: List<HfFileEntry>, patterns: List<String>): HfFileEntry? {
        for (p in patterns) {
            val match = files.firstOrNull { it.path.contains(p, ignoreCase = true) }
            if (match != null) return match
        }
        return files.minByOrNull { it.sizeBytes }
    }

    internal fun normalizeModelKey(raw: String): String {
        val name = raw.substringAfterLast('/')
        return name
            .replace(Regex("""(?i)-GGUF$"""), "")
            .replace(Regex("""(?i)-UD-.*$"""), "")
            .replace(Regex("""(?i)-MTP$"""), "")
            .replace(Regex("""(?i)-qat$"""), "")
            .trim('-', '_')
    }

    private fun extractBaseModels(elem: JsonElement?): List<String> = when {
        elem == null -> emptyList()
        elem is JsonPrimitive && elem.isString -> listOf(elem.content)
        else -> runCatching { elem.jsonArray.mapNotNull { (it as? JsonPrimitive)?.content } }.getOrDefault(emptyList())
    }

    private fun getText(url: String): String {
        val req = Request.Builder()
            .url(url)
            .apply { tokenProvider()?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") } }
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HF API HTTP ${resp.code}: $url")
            return resp.body?.string().orEmpty()
        }
    }
}
