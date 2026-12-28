package io.github.tokumeiesu.expressllama.core.hf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HuggingFaceV13Test {

    @Test
    fun groupQuantBundles_keepsDistinctPQ2AndQ2FilesWithFullNames() {
        val client = HuggingFaceClient()
        val files = listOf(
            HfFileEntry("Ternary-Bonsai-2-9B-PQ2_0.gguf", 2_500_000_000L, downloadUrl = "https://example/pq2"),
            HfFileEntry("Ternary-Bonsai-2-9B-Q2_0.gguf", 2_600_000_000L, downloadUrl = "https://example/q2"),
            HfFileEntry("Ternary-Bonsai-2-9B-Q4_K_M.gguf", 5_400_000_000L, downloadUrl = "https://example/q4"),
        )
        val bundles = client.groupQuantBundles(files)
        assertEquals(3, bundles.size)
        assertTrue(bundles.any { it.quantLabel == "PQ2_0" && it.primaryFile.path == "Ternary-Bonsai-2-9B-PQ2_0.gguf" })
        assertTrue(bundles.any { it.quantLabel == "Q2_0" && it.primaryFile.path == "Ternary-Bonsai-2-9B-Q2_0.gguf" })
        assertTrue(bundles.any { it.quantLabel == "Q4_K_M" && it.primaryFile.path == "Ternary-Bonsai-2-9B-Q4_K_M.gguf" })
    }

    @Test
    fun stripYamlFrontmatter_removesHeaderAndPreservesMarkdown() {
        val md = """
            ---
            license: apache-2.0
            tags:
              - gguf
            ---
            # Recommended Quants
            Use PQ2_0 for mobile.
        """.trimIndent()
        val cleaned = HuggingFaceClient.stripYamlFrontmatter(md).trim()
        assertEquals("# Recommended Quants\nUse PQ2_0 for mobile.", cleaned)
    }

    @Test
    fun applyClientSort_sortsByParametersAndEstimatesFromRepoId() {
        val models = listOf(
            HfModelSummary("org/model-4B-gguf", downloads = 100, parameterCount = HuggingFaceClient.estimateParamsFromId("org/model-4B-gguf")),
            HfModelSummary("org/model-35B-gguf", downloads = 50, parameterCount = HuggingFaceClient.estimateParamsFromId("org/model-35B-gguf")),
            HfModelSummary("org/model-9B-gguf", downloads = 200, parameterCount = HuggingFaceClient.estimateParamsFromId("org/model-9B-gguf")),
        )
        assertEquals(
            listOf("org/model-35B-gguf", "org/model-9B-gguf", "org/model-4B-gguf"),
            HuggingFaceClient.applyClientSort(models, HfSortOption.MOST_PARAMETERS, 10).map { it.id },
        )
        assertEquals(
            listOf("org/model-4B-gguf", "org/model-9B-gguf", "org/model-35B-gguf"),
            HuggingFaceClient.applyClientSort(models, HfSortOption.LEAST_PARAMETERS, 10).map { it.id },
        )
    }
}
