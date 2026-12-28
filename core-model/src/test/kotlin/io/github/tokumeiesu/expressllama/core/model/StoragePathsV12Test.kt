package io.github.tokumeiesu.expressllama.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoragePathsV12Test {

    @Test
    fun resolveTreeUriToPosixPath_handlesPrimaryRawHomeAndSdCard() {
        assertEquals(
            "/storage/emulated/0/Download/ExpressLlama/models",
            StoragePaths.resolveTreeUriToPosixPath("primary:Download/ExpressLlama/models"),
        )
        assertEquals(
            "/storage/emulated/0",
            StoragePaths.resolveTreeUriToPosixPath("primary:"),
        )
        assertEquals(
            "/storage/emulated/0/Documents/LLM",
            StoragePaths.resolveTreeUriToPosixPath("home:LLM"),
        )
        assertEquals(
            "/storage/emulated/0/CustomModels",
            StoragePaths.resolveTreeUriToPosixPath("raw:/storage/emulated/0/CustomModels/"),
        )
        assertEquals(
            "/storage/12AB-34CD/Models",
            StoragePaths.resolveTreeUriToPosixPath("12AB-34CD:Models"),
        )
        assertNull(StoragePaths.resolveTreeUriToPosixPath(""))
        assertNull(StoragePaths.resolveTreeUriToPosixPath("downloads:msf"))
    }

    @Test
    fun nextActiveModelIdAfterDelete_prunesDeletedAndStaleIds() {
        assertEquals("m2", StoragePaths.nextActiveModelIdAfterDelete("m1", "m1", listOf("m2", "m3")))
        assertNull(StoragePaths.nextActiveModelIdAfterDelete("m1", "m1", emptyList()))
        assertEquals("m2", StoragePaths.nextActiveModelIdAfterDelete("m2", "m1", listOf("m2", "m3")))
        assertEquals("m3", StoragePaths.nextActiveModelIdAfterDelete("missing", "m1", listOf("m3")))
        assertNull(StoragePaths.nextActiveModelIdAfterDelete("missing", "m1", emptyList()))
    }

    @Test
    fun detectQuantLabel_distinguishesPQ2AndQ2() {
        assertEquals("PQ2_0", StoragePaths.detectQuantLabel("Ternary-Bonsai-2-9B-PQ2_0.gguf"))
        assertEquals("Q2_0", StoragePaths.detectQuantLabel("Ternary-Bonsai-2-9B-Q2_0.gguf"))
    }
}
