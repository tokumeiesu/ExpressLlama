package io.github.tokumeiesu.expressllama.core.runtime

import io.github.tokumeiesu.expressllama.core.model.CompanionRule
import io.github.tokumeiesu.expressllama.core.model.GgufHeaderReader
import io.github.tokumeiesu.expressllama.core.model.GgufMetadata
import io.github.tokumeiesu.expressllama.core.model.ModelAsset
import io.github.tokumeiesu.expressllama.core.model.SidecarAsset
import io.github.tokumeiesu.expressllama.core.model.SidecarKind
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Scans the shared non-root model directory (default: /storage/emulated/0/Download/ExpressLlama/models)
 * directly on disk so users can drop GGUF files from Termux, PC USB MTP, or other apps with zero copy.
 * Detects LoRA, Control Vectors, mmproj, DFlash/MTP, and future companions via both filename rules
 * and binary GGUF metadata (general.type / adapter.type).
 */
class SharedModelScanner {
    suspend fun scanDirectories(
        dirs: List<String>,
        extraCompanionRules: List<CompanionRule> = emptyList(),
        perModelExtraFiles: Map<String, List<String>> = emptyMap(),
        perModelExtraDirs: Map<String, List<String>> = emptyMap(),
    ): List<ModelAsset> = withContext(Dispatchers.IO) {
        val results = mutableListOf<ModelAsset>()
        for (dirPath in dirs.distinct()) {
            val root = File(dirPath)
            if (!root.isDirectory || !root.canRead()) continue
            val folders = buildList {
                add(root)
                root.walkTopDown().maxDepth(5).filter { it.isDirectory && it != root }.forEach(::add)
            }
            for (folder in folders) {
                val ggufs = folder.listFiles()?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
                    .orEmpty()
                if (ggufs.isEmpty()) continue

                val headers = ggufs.associateWith { f -> runCatching { GgufHeaderReader.readFile(f) }.getOrNull() }
                val sidecars = mutableListOf<SidecarAsset>()
                val mainFiles = mutableListOf<File>()

                for (f in ggufs) {
                    val header = headers[f]
                    val nameMatch = StoragePaths.classifyCompanion(f.name, extraCompanionRules)
                    val metaKind = header?.classifyCompanionFromMetadata()
                    val resolvedKind = nameMatch?.kind ?: metaKind

                    if (resolvedKind != null) {
                        val cliFlag = nameMatch?.cliFlag ?: when (resolvedKind) {
                            SidecarKind.MMPROJ -> "--mmproj"
                            SidecarKind.LORA_ADAPTER -> "--lora"
                            SidecarKind.CONTROL_VECTOR -> "--control-vector"
                            SidecarKind.VOCODER -> "--model-vocoder"
                            else -> null
                        }
                        val scaledCliFlag = nameMatch?.scaledCliFlag ?: when (resolvedKind) {
                            SidecarKind.LORA_ADAPTER -> "--lora-scaled"
                            SidecarKind.CONTROL_VECTOR -> "--control-vector-scaled"
                            else -> null
                        }
                        sidecars += SidecarAsset(
                            kind = resolvedKind,
                            filePath = f.absolutePath,
                            fileName = f.name,
                            sizeBytes = f.length(),
                            cliFlag = cliFlag,
                            scaledCliFlag = scaledCliFlag,
                            supportsScaling = nameMatch?.supportsScaling
                                ?: (resolvedKind == SidecarKind.LORA_ADAPTER || resolvedKind == SidecarKind.CONTROL_VECTOR),
                            commaSeparated = nameMatch?.commaSeparated
                                ?: (resolvedKind == SidecarKind.LORA_ADAPTER || resolvedKind == SidecarKind.CONTROL_VECTOR),
                            adapterType = header?.adapterType,
                            ggufType = header?.generalType,
                            label = nameMatch?.label?.takeIf { it.isNotBlank() }
                                ?: StoragePaths.defaultLabelForSidecar(resolvedKind, f.name),
                        )
                    } else {
                        mainFiles += f
                    }
                }

                val shardGroups = linkedMapOf<String, MutableList<File>>()
                val singles = mutableListOf<File>()
                for (f in mainFiles) {
                    val shard = StoragePaths.parseShard(f.name)
                    if (shard != null) {
                        shardGroups.getOrPut(shard.stem) { mutableListOf() }.add(f)
                    } else {
                        singles += f
                    }
                }

                for (f in singles) {
                    results += buildAsset(f, listOf(f), expectedShardCount = 1, folder, sidecars, headers[f], headers)
                }
                for ((_, shards) in shardGroups) {
                    val sorted = shards.sortedBy { StoragePaths.parseShard(it.name)?.index ?: 0 }
                    val expected = StoragePaths.parseShard(sorted.first().name)?.total ?: sorted.size
                    results += buildAsset(sorted.first(), sorted, expectedShardCount = expected, folder, sidecars, headers[sorted.first()], headers)
                }
            }
        }
        val deduped = results.distinctBy { it.primaryFilePath }.sortedBy { it.displayName.lowercase() }
        if (perModelExtraFiles.isEmpty() && perModelExtraDirs.isEmpty()) return@withContext deduped
        deduped.map { asset ->
            val extraFiles = perModelExtraFiles[asset.id].orEmpty()
            val extraDirs = perModelExtraDirs[asset.id].orEmpty()
            if (extraFiles.isEmpty() && extraDirs.isEmpty()) return@map asset
            val candidateFiles = buildList {
                extraFiles.forEach { p -> File(p).takeIf { it.isFile }?.let(::add) }
                extraDirs.forEach { d ->
                    val dir = File(d)
                    if (dir.isDirectory && dir.canRead()) {
                        dir.listFiles()?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }?.forEach(::add)
                    }
                }
            }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
                .filter { it.absolutePath != asset.primaryFilePath && it.absolutePath !in asset.shardPaths }
            if (candidateFiles.isEmpty()) return@map asset
            val existingPaths = asset.sidecars.map { it.filePath }.toSet()
            val added = candidateFiles.filter { it.absolutePath !in existingPaths }.map { f ->
                val header = runCatching { GgufHeaderReader.readFile(f) }.getOrNull()
                val nameMatch = StoragePaths.classifyCompanion(f.name, extraCompanionRules)
                val metaKind = header?.classifyCompanionFromMetadata()
                val kind = nameMatch?.kind ?: metaKind ?: SidecarKind.DRAFT_SIMPLE
                val cliFlag = nameMatch?.cliFlag ?: when (kind) {
                    SidecarKind.MMPROJ -> "--mmproj"
                    SidecarKind.LORA_ADAPTER -> "--lora"
                    SidecarKind.CONTROL_VECTOR -> "--control-vector"
                    SidecarKind.VOCODER -> "--model-vocoder"
                    SidecarKind.DRAFT_SIMPLE -> "--model-draft"
                    else -> null
                }
                val scaledFlag = nameMatch?.scaledCliFlag ?: when (kind) {
                    SidecarKind.LORA_ADAPTER -> "--lora-scaled"
                    SidecarKind.CONTROL_VECTOR -> "--control-vector-scaled"
                    else -> null
                }
                SidecarAsset(
                    kind = kind,
                    filePath = f.absolutePath,
                    fileName = f.name,
                    sizeBytes = f.length(),
                    cliFlag = cliFlag,
                    scaledCliFlag = scaledFlag,
                    supportsScaling = nameMatch?.supportsScaling
                        ?: (kind == SidecarKind.LORA_ADAPTER || kind == SidecarKind.CONTROL_VECTOR),
                    commaSeparated = nameMatch?.commaSeparated
                        ?: (kind == SidecarKind.LORA_ADAPTER || kind == SidecarKind.CONTROL_VECTOR),
                    adapterType = header?.adapterType,
                    ggufType = header?.generalType,
                    label = nameMatch?.label?.takeIf { it.isNotBlank() }
                        ?: StoragePaths.defaultLabelForSidecar(kind, f.name),
                )
            }
            if (added.isEmpty()) asset
            else asset.copy(sidecars = (asset.sidecars + added).sortedWith(compareBy({ it.kind.ordinal }, { it.fileName.lowercase() })))
        }
    }

    private fun buildAsset(
        primary: File,
        allShards: List<File>,
        expectedShardCount: Int,
        folder: File,
        sidecars: List<SidecarAsset>,
        header: GgufMetadata?,
        allHeaders: Map<File, GgufMetadata?>,
    ): ModelAsset {
        val quantLabel = StoragePaths.detectQuantLabel(primary.name)
        val repoGuess = folder.name.replace("__", "/")
        val id = MessageDigest.getInstance("SHA-1")
            .digest(primary.absolutePath.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }

        val lazyBytes = if (header?.hasPerLayerEmbeddingOrEngram == true && allShards.size >= 2) {
            allShards.drop(1).sumOf { shard ->
                val sh = allHeaders[shard]
                if (sh != null && sh.tensorCount in 1L..4L && shard.length() >= 4L * 1024L * 1024L * 1024L) {
                    shard.length()
                } else {
                    0L
                }
            }
        } else {
            0L
        }

        return ModelAsset(
            id = id,
            displayName = header?.modelName?.takeIf { it.isNotBlank() }
                ?: primary.name.removeSuffix(".gguf"),
            repoId = repoGuess,
            primaryFilePath = primary.absolutePath,
            shardPaths = allShards.map { it.absolutePath },
            expectedShardCount = expectedShardCount,
            totalSizeBytes = allShards.sumOf { it.length() },
            lazyDiskBytes = lazyBytes,
            quantLabel = quantLabel,
            quantKind = StoragePaths.classifyQuantKind(primary.name),
            architecture = header?.architecture,
            maxContextLength = header?.contextLength ?: 0,
            isMoe = header?.isMoe == true,
            expertCount = header?.expertCount ?: 0,
            hasEmbeddedMtp = header?.hasEmbeddedMtp == true,
            hasPerLayerEmbeddingsOrEngram = header?.hasPerLayerEmbeddingOrEngram == true,
            sidecars = sidecars.sortedWith(compareBy({ it.kind.ordinal }, { it.fileName.lowercase() })),
        )
    }
}
