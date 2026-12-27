package io.github.tokumeiesu.expressllama.core.hf

import io.github.tokumeiesu.expressllama.core.model.SidecarKind
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class HuggingFaceRangeAndShardTest {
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
    fun groupsShardsAndDetectsEmbeddedMtpViaRangeRequest() = runTest {
        val ggufHeader = buildEmbeddedMtpGguf()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/models/unsloth/Qwen3.8-UD-GGUF") -> MockResponse().setBody(
                        """
                        {
                          "id": "unsloth/Qwen3.8-UD-GGUF",
                          "siblings": [
                            { "rfilename": "Qwen3.8-UD-Q4_K_XL-00001-of-00002.gguf", "size": 3000000000 },
                            { "rfilename": "Qwen3.8-UD-Q4_K_XL-00002-of-00002.gguf", "size": 2500000000 },
                            { "rfilename": "mtp-Qwen3.8-Q8_0.gguf", "size": 350000000 }
                          ]
                        }
                        """.trimIndent(),
                    )
                    path.contains("00001-of-00002.gguf") && request.getHeader("Range") != null ->
                        MockResponse().setResponseCode(206).setBody(Buffer().write(ggufHeader))
                    path.startsWith("/api/models?filter=gguf") -> MockResponse().setBody("[]")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val client = HuggingFaceClient(
            httpClient = OkHttpClient(),
            baseUrl = server.url("").toString().trimEnd('/'),
        )
        val (files, baseModels) = client.fetchRepoDetails("unsloth/Qwen3.8-UD-GGUF")
        val bundles = client.groupQuantBundles(files)
        assertEquals(1, bundles.size)
        assertEquals(2, bundles.first().shardFiles.size)
        assertEquals(5_500_000_000L, bundles.first().totalSizeBytes)

        val plan = client.resolveDownloadPlan(
            repoId = "unsloth/Qwen3.8-UD-GGUF",
            bundle = bundles.first(),
            repoFiles = files,
            baseModels = baseModels,
            enableRangeProbe = true,
        )
        assertTrue(plan.hasEmbeddedMtp)
        // Because MTP is embedded in the main GGUF, separate mtp-*.gguf sidecar must NOT be duplicated.
        assertTrue(plan.sidecars.none { it.kind == SidecarKind.MTP_HEAD && it.selectedByDefault })
    }

    private fun buildEmbeddedMtpGguf(): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeInt(v: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun writeLong(v: Long) = out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        fun writeStr(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            writeLong(b.size.toLong())
            out.write(b)
        }
        writeInt(0x46554747)
        writeInt(3)
        writeLong(4L)
        writeLong(2L)
        writeStr("general.architecture"); writeInt(8); writeStr("qwen3")
        writeStr("qwen3.nextn_predict_layers"); writeInt(4); writeInt(1)
        return out.toByteArray()
    }
}
