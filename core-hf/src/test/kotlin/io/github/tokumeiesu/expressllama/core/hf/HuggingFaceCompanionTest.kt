package io.github.tokumeiesu.expressllama.core.hf

import io.github.tokumeiesu.expressllama.core.model.SidecarKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HuggingFaceCompanionTest {

    @Test
    fun `excludes LoRA and Repair-LoRA from base quant bundles and deduplicates subfolder copies`() = runBlocking {
        val repoId = "AtomicChat/Qwen4-35B-A3B-Uncensored-GGUF"
        val files = listOf(
            HfFileEntry("Qwen4-35B-A3B-Uncensored-Repair-LoRA.gguf", 4_006_208L, null, "https://example.invalid/repair.gguf"),
            HfFileEntry("Qwen4-35B-A3B-Uncensored-LoRA.gguf", 107_287_392L, null, "https://example.invalid/lora.gguf"),
            HfFileEntry("recompute-20261205/Qwen4-35B-A3B-Uncensored-LoRA.gguf", 107_287_328L, null, "https://example.invalid/sub_lora.gguf"),
            HfFileEntry("mmproj-Qwen4-35B-A3B-F16.gguf", 899_283_104L, null, "https://example.invalid/mmproj_f16.gguf"),
            HfFileEntry("mmproj-Qwen4-35B-A3B-BF16.gguf", 902_822_048L, null, "https://example.invalid/mmproj_bf16.gguf"),
            HfFileEntry("Qwen4-35B-A3B-Uncensored-AD-Q4_K_M-00001-of-00002.gguf", 24_496_398_624L, null, "https://example.invalid/q4_1.gguf"),
            HfFileEntry("Qwen4-35B-A3B-Uncensored-AD-Q4_K_M-00002-of-00002.gguf", 14_080_315_584L, null, "https://example.invalid/q4_2.gguf"),
            HfFileEntry("recompute-20261205/gguf/Qwen4-35B-A3B-Uncensored-AD-Q4_K_M.gguf", 38_576_714_432L, null, "https://example.invalid/sub_q4.gguf"),
        )

        val client = HuggingFaceClient(baseUrl = "http://127.0.0.1:1")
        val bundles = client.groupQuantBundles(files)
        assertEquals(1, bundles.size)
        assertEquals("Q4_K_M", bundles.first().quantLabel)
        assertEquals(2, bundles.first().shardFiles.size)

        val plan = client.resolveDownloadPlan(
            repoId = repoId,
            bundle = bundles.first(),
            repoFiles = files,
            baseModels = listOf("Qwen/Qwen4-35B-A3B"),
            enableRangeProbe = false,
        )

        val loras = plan.sidecars.filter { it.kind == SidecarKind.LORA_ADAPTER }
        assertEquals(2, loras.size) // Root Repair-LoRA + root LoRA (subfolder duplicate removed)
        val repair = loras.first { it.file.path.contains("Repair-LoRA") }
        val optionalLora = loras.first { !it.file.path.contains("Repair-LoRA") }
        assertTrue(repair.selectedByDefault)
        assertFalse(optionalLora.selectedByDefault)
        assertTrue(plan.sidecars.any { it.kind == SidecarKind.MMPROJ && it.selectedByDefault })
    }

    @Test
    fun `auto-detects required VAE, T5, CLIP-L and optional LoRA companions for standalone Diffusion model`() {
        val repoId = "city96/FLUX.1-dev-gguf"
        val files = listOf(
            HfFileEntry("flux1-dev-Q4_K_S.gguf", 6_800_000_000L, null, "https://example.invalid/flux_q4.gguf"),
            HfFileEntry("ae.safetensors", 335_000_000L, null, "https://example.invalid/ae.safetensors"),
            HfFileEntry("t5xxl-Q4_K_M.gguf", 2_800_000_000L, null, "https://example.invalid/t5_q4.gguf"),
            HfFileEntry("t5xxl-fp16.gguf", 9_800_000_000L, null, "https://example.invalid/t5_fp16.gguf"),
            HfFileEntry("clip_l.safetensors", 246_000_000L, null, "https://example.invalid/clip_l.safetensors"),
            HfFileEntry("flux-turbo-lora.safetensors", 120_000_000L, null, "https://example.invalid/lora.safetensors"),
        )
        val client = HuggingFaceClient(baseUrl = "http://127.0.0.1:1")
        val bundles = client.groupDiffusionBundles(repoId, files)
        assertEquals(1, bundles.size)
        assertTrue(bundles.first().isStandalone)

        val plan = client.resolveDiffusionDownloadPlan(repoId, bundles.first(), files)
        assertEquals(4, plan.companions.size)
        assertTrue(plan.companions.any { it.file.path == "ae.safetensors" && it.selectedByDefault })
        assertTrue(plan.companions.any { it.file.path == "t5xxl-Q4_K_M.gguf" && it.selectedByDefault })
        assertTrue(plan.companions.any { it.file.path == "clip_l.safetensors" && it.selectedByDefault })
        assertTrue(plan.companions.any { it.file.path == "flux-turbo-lora.safetensors" && !it.selectedByDefault })
    }
}
