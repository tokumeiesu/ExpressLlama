package io.github.tokumeiesu.expressllama.core.hf

import io.github.tokumeiesu.expressllama.core.model.GgufHeaderReader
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
data class SidecarIndex(
    val schema: Int = 1,
    val updatedAt: String = "",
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
private data class RawHfModel(
    val id: String,
    val author: String? = null,
    val downloads: Long = 0L,
    val likes: Long = 0L,
    val tags: List<String> = emptyList(),
    val lastModified: String? = null,
    val gated: JsonElement? = null,
    val cardData: RawCardData? = null,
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
    ): List<HfModelSummary> = withContext(Dispatchers.IO) {
        val searchTerm = buildString {
            append(query.trim())
            when (filter) {
                HfSearchFilter.ALL -> Unit
                HfSearchFilter.UNSLOTH_DYNAMIC -> if (!query.contains("UD", ignoreCase = true)) append(" UD")
                HfSearchFilter.VISION -> if (!query.contains("VL", ignoreCase = true)) append(" vision")
                HfSearchFilter.MTP -> if (!query.contains("mtp", ignoreCase = true)) append(" MTP")
                HfSearchFilter.DFLASH -> if (!query.contains("dflash", ignoreCase = true)) append(" DFlash")
            }
        }.trim()

        val url = "$baseUrl/api/models".toHttpUrl().newBuilder()
            .addQueryParameter("filter", "gguf")
            .addQueryParameter("sort", if (searchTerm.isBlank()) "trendingScore" else "downloads")
            .addQueryParameter("direction", "-1")
            .addQueryParameter("limit", limit.toString())
            .apply {
                if (searchTerm.isNotEmpty()) addQueryParameter("search", searchTerm)
            }
            .build()

        val body = getText(url.toString())
        val raw = json.decodeFromString<List<RawHfModel>>(body)
        raw.map {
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
            )
        }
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

    /**
     * Groups main model GGUFs (combining sharded GGUF sets) separately from sidecars.
     */
    fun groupQuantBundles(files: List<HfFileEntry>): List<QuantBundle> {
        val nonSidecars = files.filter { StoragePaths.classifySidecarFileName(it.path.substringAfterLast('/')) == null }
        val shardGroups = linkedMapOf<String, MutableList<HfFileEntry>>()
        val singles = mutableListOf<HfFileEntry>()

        for (file in nonSidecars) {
            val name = file.path.substringAfterLast('/')
            val shard = StoragePaths.parseShard(name)
            if (shard != null) {
                shardGroups.getOrPut(shard.stem) { mutableListOf() }.add(file)
            } else {
                singles += file
            }
        }

        val bundles = mutableListOf<QuantBundle>()
        for (file in singles) {
            val name = file.path.substringAfterLast('/')
            val label = StoragePaths.detectQuantLabel(name).ifBlank { name.removeSuffix(".gguf") }
            bundles += QuantBundle(
                quantLabel = label,
                quantKind = StoragePaths.classifyQuantKind(name),
                primaryFile = file,
                shardFiles = listOf(file),
                totalSizeBytes = file.sizeBytes,
            )
        }
        for ((stem, shards) in shardGroups) {
            val sorted = shards.sortedBy { StoragePaths.parseShard(it.path.substringAfterLast('/'))?.index ?: 0 }
            val label = StoragePaths.detectQuantLabel(stem).ifBlank { stem }
            bundles += QuantBundle(
                quantLabel = label,
                quantKind = StoragePaths.classifyQuantKind(stem),
                primaryFile = sorted.first(),
                shardFiles = sorted,
                totalSizeBytes = sorted.sumOf { it.sizeBytes },
            )
        }
        return bundles.sortedBy { it.totalSizeBytes }
    }

    /**
     * 3-stage automatic sidecar resolver:
     * 1) Inspect same repository for mmproj, mtp-*, *-DFlash*, *-DFlash2*, *-DSpark*
     *    and fetch the first 2 MiB of the main GGUF via HTTP Range to detect embedded MTP.
     * 2) Search Hugging Face Hub (and curated sidecar-index.json) for matching cross-repo
     *    DFlash2 / DFlash / MTP GGUF draft repositories using normalized base model keys.
     * 3) Deduplicate and auto-select the newest/best mobile-friendly quantizations by default
     *    (DFlash2 > DFlash > DSpark > MTP, plus mmproj if available).
     */
    suspend fun resolveDownloadPlan(
        repoId: String,
        bundle: QuantBundle,
        repoFiles: List<HfFileEntry>,
        baseModels: List<String>,
        enableRangeProbe: Boolean = true,
    ): ModelDownloadPlan = withContext(Dispatchers.IO) {
        val sidecars = mutableListOf<ResolvedSidecar>()

        // Stage 1a: Range-probe main GGUF header for embedded MTP (nextn_predict_layers > 0).
        val embeddedMtp = if (enableRangeProbe) {
            probeEmbeddedMtp(bundle.primaryFile.downloadUrl)
        } else {
            false
        }

        // Stage 1b: Same-repository sidecars.
        val sameRepoSidecars = repoFiles.mapNotNull { file ->
            val kind = StoragePaths.classifySidecarFileName(file.path.substringAfterLast('/'))
            kind?.let { it to file }
        }

        pickBestFile(sameRepoSidecars.filter { it.first == SidecarKind.MMPROJ }.map { it.second }, preferMmproj = true)?.let {
            sidecars += ResolvedSidecar(SidecarKind.MMPROJ, repoId, it, selectedByDefault = true, reason = "同一リポジトリの Vision/Audio プロジェクタ")
        }
        pickBestFile(sameRepoSidecars.filter { it.first == SidecarKind.DRAFT_DFLASH2 }.map { it.second })?.let {
            sidecars += ResolvedSidecar(SidecarKind.DRAFT_DFLASH2, repoId, it, selectedByDefault = true, reason = "同一リポジトリの DFlash2 ドラフト")
        }
        pickBestFile(sameRepoSidecars.filter { it.first == SidecarKind.DRAFT_DFLASH }.map { it.second })?.let {
            sidecars += ResolvedSidecar(
                SidecarKind.DRAFT_DFLASH,
                repoId,
                it,
                selectedByDefault = sidecars.none { s -> s.kind == SidecarKind.DRAFT_DFLASH2 },
                reason = "同一リポジトリの DFlash ドラフト",
            )
        }
        pickBestFile(sameRepoSidecars.filter { it.first == SidecarKind.DRAFT_DSPARK }.map { it.second })?.let {
            sidecars += ResolvedSidecar(
                SidecarKind.DRAFT_DSPARK,
                repoId,
                it,
                selectedByDefault = sidecars.none { s -> s.kind == SidecarKind.DRAFT_DFLASH2 || s.kind == SidecarKind.DRAFT_DFLASH },
                reason = "同一リポジトリの DSpark ドラフト",
            )
        }
        if (!embeddedMtp) {
            pickBestFile(sameRepoSidecars.filter { it.first == SidecarKind.MTP_HEAD }.map { it.second })?.let {
                val hasBetter = sidecars.any { s ->
                    s.kind == SidecarKind.DRAFT_DFLASH2 || s.kind == SidecarKind.DRAFT_DFLASH || s.kind == SidecarKind.DRAFT_DSPARK
                }
                sidecars += ResolvedSidecar(
                    SidecarKind.MTP_HEAD,
                    repoId,
                    it,
                    selectedByDefault = !hasBetter,
                    reason = "同一リポジトリの MTP ヘッド",
                )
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
                        val isTopPriority = item.kind == SidecarKind.DRAFT_DFLASH2 ||
                            sidecars.none { it.kind == SidecarKind.DRAFT_DFLASH2 }
                        sidecars += ResolvedSidecar(
                            kind = item.kind,
                            repoId = item.repoId,
                            file = picked,
                            selectedByDefault = isTopPriority,
                            reason = item.notes.ifBlank { "既知の互換サイドカー (${item.repoId})" },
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
                                selectedByDefault = true,
                                reason = "HF自動検出 (${matched.id})",
                            )
                        }
                    }
                }
            }
        }

        // Stage 3: Ensure only the highest-priority speculative drafter defaults to ON (mmproj stays ON).
        val specPriority = listOf(
            SidecarKind.DRAFT_DFLASH2,
            SidecarKind.DRAFT_DFLASH,
            SidecarKind.DRAFT_DSPARK,
            SidecarKind.MTP_HEAD,
        )
        val bestSpecKind = specPriority.firstOrNull { k -> sidecars.any { it.kind == k } }
        val normalized = sidecars.map { sc ->
            when {
                sc.kind == SidecarKind.MMPROJ -> sc.copy(selectedByDefault = true)
                embeddedMtp && sc.kind == SidecarKind.MTP_HEAD -> sc.copy(selectedByDefault = false)
                sc.kind == bestSpecKind -> sc.copy(selectedByDefault = true)
                else -> sc.copy(selectedByDefault = false)
            }
        }

        ModelDownloadPlan(
            mainRepoId = repoId,
            quantBundle = bundle,
            hasEmbeddedMtp = embeddedMtp,
            sidecars = normalized,
        )
    }

    private fun probeEmbeddedMtp(downloadUrl: String): Boolean = runCatching {
        val req = Request.Builder()
            .url(downloadUrl)
            .header("Range", "bytes=0-2097151")
            .apply { tokenProvider()?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") } }
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 206) return@use false
            val bytes = resp.body?.bytes() ?: return@use false
            GgufHeaderReader.parseBytes(bytes)?.hasEmbeddedMtp == true
        }
    }.getOrDefault(false)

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
