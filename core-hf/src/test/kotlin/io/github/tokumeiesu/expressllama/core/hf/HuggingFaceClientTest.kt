package io.github.tokumeiesu.expressllama.core.hf

import io.github.tokumeiesu.expressllama.core.model.SidecarKind
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HuggingFaceClientTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun resolvesSameRepoMmprojAndCrossRepoDFlash2Automatically() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/models/unsloth/Qwen3.5-9B-GGUF") -> MockResponse().setBody(
                        """
                        {
                          "id": "unsloth/Qwen3.5-9B-GGUF",
                          "cardData": { "base_model": "Qwen/Qwen3.5-9B" },
                          "siblings": [
                            { "rfilename": "Qwen3.5-9B-UD-Q4_K_XL.gguf", "size": 5500000000 },
                            { "rfilename": "mmproj-Q8_0.gguf", "size": 450000000 }
                          ]
                        }
                        """.trimIndent(),
                    )
                    path.startsWith("/api/models/inco/Qwen3.5-9B-DFlash2-GGUF") -> MockResponse().setBody(
                        """
                        {
                          "id": "inco/Qwen3.5-9B-DFlash2-GGUF",
                          "siblings": [
                            { "rfilename": "Qwen3.5-9B-DFlash2-Q4_K_M.gguf", "size": 350000000 },
                            { "rfilename": "Qwen3.5-9B-DFlash2-BF16.gguf", "size": 900000000 }
                          ]
                        }
                        """.trimIndent(),
                    )
                    path.startsWith("/api/models?filter=gguf") -> MockResponse().setBody(
                        """
                        [
                          { "id": "inco/Qwen3.5-9B-DFlash2-GGUF", "downloads": 9999 }
                        ]
                        """.trimIndent(),
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val client = HuggingFaceClient(
            httpClient = OkHttpClient(),
            baseUrl = server.url("").toString().trimEnd('/'),
        )
        val (files, baseModels) = client.fetchRepoDetails("unsloth/Qwen3.5-9B-GGUF")
        val bundles = client.groupQuantBundles(files)
        assertEquals(1, bundles.size)
        assertEquals("UD-Q4_K_XL", bundles.first().quantLabel)

        val plan = client.resolveDownloadPlan(
            repoId = "unsloth/Qwen3.5-9B-GGUF",
            bundle = bundles.first(),
            repoFiles = files,
            baseModels = baseModels,
            enableRangeProbe = false,
        )
        assertTrue(plan.sidecars.any { it.kind == SidecarKind.MMPROJ && it.selectedByDefault })
        val dflash2 = plan.sidecars.first { it.kind == SidecarKind.DRAFT_DFLASH2 }
        assertFalse(dflash2.selectedByDefault)
        assertTrue(dflash2.reason.contains("別リポジトリ"))
        assertEquals("Qwen3.5-9B-DFlash2-Q4_K_M.gguf", dflash2.file.path)
        assertFalse(plan.hasEmbeddedMtp)
    }
}
