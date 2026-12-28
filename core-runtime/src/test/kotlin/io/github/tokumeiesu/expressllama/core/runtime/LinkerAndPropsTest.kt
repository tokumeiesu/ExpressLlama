package io.github.tokumeiesu.expressllama.core.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkerAndPropsTest {
    @Test
    fun dynamicLinkerResolver_parsesRealAndroid17ErrorAndResolvesVendorDir() {
        val err = """
            CANNOT LINK EXECUTABLE "/data/app/~~abc/lib/arm64/libllama_server.so": library "libOpenCL.so" not found: needed by /data/app/~~abc/lib/arm64/libggml-opencl.so in namespace (default)
        """.trimIndent()

        assertTrue(DynamicLinkerResolver.isLinkerFailure(err))
        val missing = DynamicLinkerResolver.parseMissingLibraries(err)
        assertEquals(listOf("libOpenCL.so"), missing)

        val dirs = DynamicLinkerResolver.resolveVendorDirsFor(
            missingLibs = missing,
            fileExists = { path -> path == "/vendor/lib64/libOpenCL.so" },
        )
        assertEquals(listOf("/vendor/lib64"), dirs)

        assertEquals(FailureKind.LINKER_ERROR, FailureClassifier.classify(listOf(err)))
        val parsed = LlamaServerProcessManager().parseDeviceProbeOutput(err, "v79")
        assertTrue(parsed.linkFailed)
        assertFalse(parsed.hasOpenCl)
        assertFalse(parsed.hasHtp)
        assertFalse(parsed.hasVulkan)
    }

    @Test
    fun dynamicLinkerResolver_handlesArbitraryFutureMissingLibrary() {
        val err = """library "libFutureNpu.so" not found"""
        assertEquals(listOf("libFutureNpu.so"), DynamicLinkerResolver.parseMissingLibraries(err))
        val dirs = DynamicLinkerResolver.resolveVendorDirsFor(
            missingLibs = listOf("libFutureNpu.so"),
            fileExists = { path -> path == "/odm/lib64/libFutureNpu.so" },
        )
        assertEquals(listOf("/odm/lib64"), dirs)
    }

    @Test
    fun serverProps_parsesQwen4ReasoningEffortLevelsAndRequestPayload() {
        val json = """
            {
              "chat_template": "{% set enable_thinking = enable_thinking | default(none) %}",
              "chat_template_caps": {
                "supports_reasoning_effort": true,
                "supports_tools": true,
                "reasoning_effort_levels": ["off", "low", "high", "xhigh"]
              },
              "modalities": { "vision": true, "audio": false },
              "default_generation_settings": { "n_ctx": 8192 },
              "is_sleeping": false
            }
        """.trimIndent()

        val props = ServerProps.parseJson(json)
        assertNotNull(props)
        assertEquals(listOf("off", "low", "high", "xhigh"), props!!.selectableEffortLevels)
        assertTrue(props.supportsTools)
        assertTrue(props.supportsVision)
        assertEquals(8192, props.slotContextSize)

        val client = OpenAiSseClient()
        val reqXHigh = client.buildChatRequestJson(
            messages = listOf(ChatPayloadMessage("user", "こんにちは")),
            temperature = 0.7,
            maxTokens = 1024,
            reasoningEffort = "xhigh",
            hasEffortLevels = true,
        )
        assertTrue(reqXHigh.contains("\"reasoning_effort\":\"xhigh\""))
        assertFalse(reqXHigh.contains("enable_thinking"))

        val reqOffWithLevels = client.buildChatRequestJson(
            messages = listOf(ChatPayloadMessage("user", "hi")),
            temperature = 0.7,
            maxTokens = 512,
            reasoningEffort = "off",
            hasEffortLevels = true,
        )
        assertTrue(reqOffWithLevels.contains("\"reasoning_effort\":\"off\""))
        assertFalse(reqOffWithLevels.contains("enable_thinking"))

        val reqOffFallback = client.buildChatRequestJson(
            messages = listOf(ChatPayloadMessage("user", "hi")),
            temperature = 0.7,
            maxTokens = 512,
            reasoningEffort = "off",
            hasEffortLevels = false,
        )
        assertTrue(reqOffFallback.contains("\"enable_thinking\":false"))
    }
}
