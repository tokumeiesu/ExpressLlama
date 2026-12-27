package io.github.tokumeiesu.expressllama.core.runtime

import io.github.tokumeiesu.expressllama.core.model.GgufHeaderReader
import io.github.tokumeiesu.expressllama.core.model.ModelAsset
import io.github.tokumeiesu.expressllama.core.model.SidecarAsset
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Scans the shared non-root model directory (default: /storage/emulated/0/Download/ExpressLlama/models)
 * directly on disk so users can drop GGUF files from Termux, PC USB MTP, or other apps with zero copy.
 */
class SharedModelScanner {
    suspend fun scanDirectories(dirs: List<String>): List<ModelAsset> = withContext(Dispatchers.IO) {
        val results = mutableListOf<ModelAsset>()
        for (dirPath in dirs.distinct()) {
            val root = File(dirPath)
            if (!root.isDirectory || !root.canRead()) continue
            val folders = buildList {
                add(root)
                root.walkTopDown().maxDepth(3).filter { it.isDirectory && it != root }.forEach(::add)
            }
            for (folder in folders) {
                val ggufs = folder.listFiles()?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
                    .orEmpty()
                if (ggufs.isEmpty()) continue

                val sidecars = ggufs.mapNotNull { f ->
                    StoragePaths.classifySidecarFileName(f.name)?.let { kind ->
                        SidecarAsset(
                            kind = kind,
                            filePath = f.absolutePath,
                            fileName = f.name,
                            sizeBytes = f.length(),
                        )
                    }
                }
                val mainFiles = ggufs.filter { StoragePaths.classifySidecarFileName(it.name) == null }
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
                    results += buildAsset(f, listOf(f), folder, sidecars)
                }
                for ((_, shards) in shardGroups) {
                    val sorted = shards.sortedBy { StoragePaths.parseShard(it.name)?.index ?: 0 }
                    results += buildAsset(sorted.first(), sorted, folder, sidecars)
                }
            }
        }
        results.distinctBy { it.primaryFilePath }.sortedBy { it.displayName.lowercase() }
    }

    private fun buildAsset(
        primary: File,
        allShards: List<File>,
        folder: File,
        sidecars: List<SidecarAsset>,
    ): ModelAsset {
        val header = runCatching { GgufHeaderReader.readFile(primary) }.getOrNull()
        val quantLabel = StoragePaths.detectQuantLabel(primary.name)
        val repoGuess = folder.name.replace("__", "/")
        val id = MessageDigest.getInstance("SHA-1")
            .digest(primary.absolutePath.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }

        return ModelAsset(
            id = id,
            displayName = header?.modelName?.takeIf { it.isNotBlank() }
                ?: primary.name.removeSuffix(".gguf"),
            repoId = repoGuess,
            primaryFilePath = primary.absolutePath,
            shardPaths = allShards.map { it.absolutePath },
            totalSizeBytes = allShards.sumOf { it.length() },
            quantLabel = quantLabel,
            quantKind = StoragePaths.classifyQuantKind(primary.name),
            architecture = header?.architecture,
            hasEmbeddedMtp = header?.hasEmbeddedMtp == true,
            hasPerLayerEmbeddingsOrEngram = header?.hasPerLayerEmbeddingOrEngram == true,
            sidecars = sidecars,
        )
    }
}
