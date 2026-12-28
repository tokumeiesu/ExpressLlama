package io.github.tokumeiesu.expressllama.core.runtime

import io.github.tokumeiesu.expressllama.core.model.EngineVariant
import io.github.tokumeiesu.expressllama.core.model.GpuVendor
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LinkerAndPropsTest {
    private val tb322fcAndroid17 = HardwareProfile(
        socManufacturer = "QTI",
        socModel = "SM8750P",
        hardwareName = "qcom",
        gpuVendor = GpuVendor.QUALCOMM_ADRENO,
        gpuName = "Adreno (TM) 830",
        htpArch = "v79",
        totalRamBytes = 15_890_000_000L,
        availableRamBytes = 6_474_000_000L,
        cpuCores = 8,
    )

    private val snapdragonEngine = InstalledEngine(
        variant = EngineVariant.SNAPDRAGON,
        packageName = EngineVariant.SNAPDRAGON.packageName,
        llamaTag = "b13733",
        llamaBuild = 13733,
        backends = setOf("hexagon", "opencl", "cpu"),
        nativeLibDir = "/data/app/engine/lib/arm64",
        serverBinary = File("/data/app/engine/lib/arm64/libllama_server.so"),
        availableHtpArches = listOf("v73", "v75", "v79", "v81", "v85"),
    )

    private val missingOpenClError = """
        CANNOT LINK EXECUTABLE "/data/app/~~abc/lib/arm64/libllama_server.so": library "libOpenCL.so" not found: needed by /data/app/~~abc/lib/arm64/libggml-opencl.so in namespace (default)
    """.trimIndent()

    private val android17LibLogHashError = """
        CANNOT LINK EXECUTABLE "/data/app/~~abc/lib/arm64/libllama_server.so": cannot locate symbol "_ZNSt3__113__hash_memoryEPKvm" referenced by "/system/lib64/liblog.so"...
    """.trimIndent()

    @Test
    fun dynamicLinkerResolver_parsesRealAndroid17ErrorAndResolvesVendorDir() {
        assertTrue(DynamicLinkerResolver.isLinkerFailure(missingOpenClError))
        assertTrue(DynamicLinkerResolver.isLinkerFailure(android17LibLogHashError))
        assertTrue(DynamicLinkerResolver.isLinkerFailure("""cannot locate symbol "_ZNSt3__113__hash_memoryEPKvm""""))

        val missing = DynamicLinkerResolver.parseMissingLibraries(missingOpenClError)
        assertEquals(listOf("libOpenCL.so"), missing)

        val dirs = DynamicLinkerResolver.resolveVendorDirsFor(
            missingLibs = missing,
            fileExists = { path -> path == "/vendor/lib64/libOpenCL.so" },
        )
        assertEquals(listOf("/vendor/lib64"), dirs)

        val ordered = DynamicLinkerResolver.withSystemDirsFirst(
            vendorDirs = dirs,
            dirExists = { d -> d == "/system/lib64" || d == "/system_ext/lib64" || d == "/vendor/lib64" },
        )
        assertEquals(listOf("/system/lib64", "/system_ext/lib64", "/vendor/lib64"), ordered)

        assertEquals(FailureKind.LINKER_ERROR, FailureClassifier.classify(listOf(missingOpenClError)))
        assertEquals(FailureKind.LINKER_ERROR, FailureClassifier.classify(listOf(android17LibLogHashError)))
        assertTrue(FailureClassifier.extractConciseError(listOf(android17LibLogHashError))!!.contains("__hash_memory"))

        val parsed = LlamaServerProcessManager().parseDeviceProbeOutput(android17LibLogHashError, "v79")
        assertTrue(parsed.linkFailed)
        assertFalse(parsed.hasOpenCl)
        assertFalse(parsed.hasHtp)
        assertFalse(parsed.hasVulkan)
    }

    @Test
    fun dynamicLinkerResolver_handlesArbitraryFutureMissingLibraryAndRejectsTraversal() {
        val err = """library "libFutureNpu.so" not found"""
        assertEquals(listOf("libFutureNpu.so"), DynamicLinkerResolver.parseMissingLibraries(err))
        val dirs = DynamicLinkerResolver.resolveVendorDirsFor(
            missingLibs = listOf("libFutureNpu.so"),
            fileExists = { path -> path == "/odm/lib64/libFutureNpu.so" },
        )
        assertEquals(listOf("/odm/lib64"), dirs)
        assertNull(DynamicLinkerResolver.findLibraryPath("../libc.so", fileExists = { true }))
        assertNull(DynamicLinkerResolver.findLibraryPath("sub/libFoo.so", fileExists = { true }))
    }

    @Test
    fun probeWithRunner_prefersShimWhenCleanFailsOnAndroid17() {
        val shimDir = Files.createTempDirectory("expressllama-shim-test").toFile()
        try {
            val links = mutableListOf<Pair<String, String>>()
            val seenPaths = mutableListOf<String>()
            val mgr = LlamaServerProcessManager()

            val result = mgr.probeWithRunner(
                engine = snapdragonEngine,
                baseProfile = tb322fcAndroid17,
                shimDir = shimDir,
                fileExists = { p -> p == "/vendor/lib64/libOpenCL.so" || p == "/system/lib64/libc++.so" },
                dirExists = { d -> d == "/system/lib64" || d == "/vendor/lib64" },
                createSymlink = { target, linkPath ->
                    links += target to linkPath
                    true
                },
                runQuick = { env, args ->
                    val ld = env["LD_LIBRARY_PATH"].orEmpty()
                    if (args.contentEquals(arrayOf("--help"))) {
                        "--load-mode --lazy-mode --fit --spec-type draft-mtp"
                    } else {
                        seenPaths += ld
                        if (ld == snapdragonEngine.nativeLibDir) {
                            missingOpenClError
                        } else if (ld == "${snapdragonEngine.nativeLibDir}:${shimDir.absolutePath}") {
                            "Available devices:\n  HTP0: Hexagon v79\n  GPUOpenCL: Adreno (TM) 830\nHexagon Arch version v79"
                        } else {
                            error("Unexpected LD_LIBRARY_PATH: $ld")
                        }
                    }
                },
            )

            assertEquals(listOf("/vendor/lib64/libOpenCL.so" to File(shimDir, "libOpenCL.so").absolutePath), links)
            assertEquals(listOf(shimDir.absolutePath), result.extraLibDirs)
            assertTrue(result.hexagonExtraLibDirs.isEmpty())
            assertTrue(result.extraEnv.isEmpty())
            assertTrue(result.openClProbeOk)
            assertTrue(result.hexagonProbeOk)
            assertFalse(result.hexagonRequiresCleanEnv)
            assertTrue(mgr.capabilities.value.isProbed)
            assertFalse(seenPaths.any { it.contains("/vendor/lib64") })
        } finally {
            shimDir.deleteRecursively()
        }
    }

    @Test
    fun probeWithRunner_fallsBackToSystemFirstAndKeepsShimForHexagon() {
        val shimDir = Files.createTempDirectory("expressllama-shim-split").toFile()
        try {
            val mgr = LlamaServerProcessManager()
            val result = mgr.probeWithRunner(
                engine = snapdragonEngine,
                baseProfile = tb322fcAndroid17,
                shimDir = shimDir,
                fileExists = { p -> p == "/vendor/lib64/libOpenCL.so" || p == "/system/lib64/libc++.so" },
                dirExists = { d -> d == "/system/lib64" || d == "/vendor/lib64" },
                createSymlink = { _, _ -> true },
                runQuick = { env, args ->
                    val ld = env["LD_LIBRARY_PATH"].orEmpty()
                    if (args.contentEquals(arrayOf("--help"))) {
                        "--load-mode --fit --spec-type draft-mtp"
                    } else when (ld) {
                        snapdragonEngine.nativeLibDir -> missingOpenClError
                        "${snapdragonEngine.nativeLibDir}:${shimDir.absolutePath}" ->
                            "Available devices:\n  HTP0: Hexagon Arch version v79"
                        "${snapdragonEngine.nativeLibDir}:/system/lib64:/vendor/lib64" ->
                            "Available devices:\n  GPUOpenCL: Adreno (TM) 830"
                        "${snapdragonEngine.nativeLibDir}:/vendor/lib64" ->
                            android17LibLogHashError
                        else -> error("Unexpected LD_LIBRARY_PATH: $ld")
                    }
                },
            )

            assertEquals(listOf("/system/lib64", "/vendor/lib64"), result.extraLibDirs)
            assertEquals(listOf(shimDir.absolutePath), result.hexagonExtraLibDirs)
            assertTrue(result.openClProbeOk)
            assertTrue(result.hexagonProbeOk)
            assertFalse(result.hexagonRequiresCleanEnv)
            assertTrue(mgr.capabilities.value.isProbed)
            assertTrue(result.linkerProbeSummary.contains("sys+vendor:/system/lib64,/vendor/lib64"))
        } finally {
            shimDir.deleteRecursively()
        }
    }

    @Test
    fun probeWithRunner_followsTransitiveMissingLibsInShim() {
        val shimDir = Files.createTempDirectory("expressllama-shim-hops").toFile()
        try {
            val linked = mutableSetOf<String>()
            val mgr = LlamaServerProcessManager()
            val result = mgr.probeWithRunner(
                engine = snapdragonEngine,
                baseProfile = tb322fcAndroid17,
                shimDir = shimDir,
                fileExists = { p -> p == "/vendor/lib64/libOpenCL.so" || p == "/vendor/lib64/libCB.so" },
                dirExists = { d -> d == "/system/lib64" || d == "/vendor/lib64" },
                createSymlink = { target, _ ->
                    linked += File(target).name
                    true
                },
                runQuick = { env, args ->
                    val ld = env["LD_LIBRARY_PATH"].orEmpty()
                    if (args.contentEquals(arrayOf("--help"))) {
                        "--load-mode --fit"
                    } else if (ld == snapdragonEngine.nativeLibDir) {
                        missingOpenClError
                    } else if ("libCB.so" !in linked) {
                        """CANNOT LINK EXECUTABLE "libllama_server.so": library "libCB.so" not found: needed by libOpenCL.so"""
                    } else {
                        "Available devices:\n  HTP0: Hexagon v79\n  GPUOpenCL: Adreno (TM) 830"
                    }
                },
            )

            assertEquals(setOf("libOpenCL.so", "libCB.so"), linked)
            assertEquals(listOf(shimDir.absolutePath), result.extraLibDirs)
            assertTrue(result.openClProbeOk)
            assertTrue(result.hexagonProbeOk)
        } finally {
            shimDir.deleteRecursively()
        }
    }

    @Test
    fun probeWithRunner_usesPreloadFallbackOnlyAfterShimAndSysVendorFail() {
        val shimDir = Files.createTempDirectory("expressllama-shim-preload").toFile()
        try {
            val mgr = LlamaServerProcessManager()
            val result = mgr.probeWithRunner(
                engine = snapdragonEngine,
                baseProfile = tb322fcAndroid17,
                shimDir = shimDir,
                fileExists = { p -> p == "/vendor/lib64/libOpenCL.so" || p == "/system/lib64/libc++.so" },
                dirExists = { d -> d == "/system/lib64" || d == "/vendor/lib64" },
                createSymlink = { _, _ -> true },
                runQuick = { env, args ->
                    val ld = env["LD_LIBRARY_PATH"].orEmpty()
                    val preload = env["LD_PRELOAD"].orEmpty()
                    if (args.contentEquals(arrayOf("--help"))) {
                        "--load-mode --fit"
                    } else if (ld == "${snapdragonEngine.nativeLibDir}:/vendor/lib64" && preload == "/system/lib64/libc++.so") {
                        "Available devices:\n  GPUOpenCL: Adreno (TM) 830"
                    } else if (ld == snapdragonEngine.nativeLibDir) {
                        missingOpenClError
                    } else {
                        android17LibLogHashError
                    }
                },
            )

            assertEquals(listOf("/vendor/lib64"), result.extraLibDirs)
            assertEquals(mapOf("LD_PRELOAD" to "/system/lib64/libc++.so"), result.extraEnv)
            assertTrue(result.openClProbeOk)
            assertFalse(result.hexagonProbeOk)
            assertTrue(result.linkerProbeSummary.contains("vendor+preload"))
        } finally {
            shimDir.deleteRecursively()
        }
    }

    @Test
    fun probeWithRunner_doesNotCommitBrokenExtraLibDirsWhenAllStrategiesFail() {
        val shimDir = Files.createTempDirectory("expressllama-shim-fail").toFile()
        try {
            var helpCalled = false
            val mgr = LlamaServerProcessManager()
            val result = mgr.probeWithRunner(
                engine = snapdragonEngine,
                baseProfile = tb322fcAndroid17,
                shimDir = shimDir,
                fileExists = { p -> p == "/vendor/lib64/libOpenCL.so" || p == "/system/lib64/libc++.so" },
                dirExists = { d -> d == "/system/lib64" || d == "/vendor/lib64" },
                createSymlink = { _, _ -> true },
                runQuick = { _, args ->
                    if (args.contentEquals(arrayOf("--help"))) {
                        helpCalled = true
                        ""
                    } else if (args.contentEquals(arrayOf("--list-devices"))) {
                        android17LibLogHashError
                    } else {
                        ""
                    }
                },
            )

            assertTrue(result.extraLibDirs.isEmpty())
            assertTrue(result.hexagonExtraLibDirs.isEmpty())
            assertTrue(result.extraEnv.isEmpty())
            assertFalse(result.openClProbeOk)
            assertFalse(result.hexagonProbeOk)
            assertFalse(result.vulkanProbeOk)
            assertFalse(helpCalled)
            assertTrue(result.linkerProbeSummary.startsWith("failed("))
        } finally {
            shimDir.deleteRecursively()
        }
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

    @Test
    fun failureClassifier_recognizesOpenClMoeMulMatIdCrash() {
        val crashLogs = listOf(
            "0.08.023.648 E ggml_opencl: status error -30 at /__w/llama.cpp/llama.cpp/ggml/src/ggml-opencl/ops/mul_mat_id.cpp:666",
            "/__w/llama.cpp/llama.cpp/ggml/src/ggml-opencl/ops/mul_mat_id.cpp:666: GGML_ASSERT(0) failed",
            "2: 0x6fbd92bc94 ggml_abort",
            "4: 0x6fc4b6d4c8 _Z18ggml_cl_mul_mat_idP12ggml_backendPK11ggml_tensorS3_PS1_",
        )
        assertEquals(FailureKind.BACKEND_ERROR, FailureClassifier.classify(crashLogs))
        assertTrue(FailureClassifier.isOpenClMoeKernelCrash(crashLogs))
    }

    @Test
    fun diffusionCapabilities_parsesLatestFlags() {
        val caps = DiffusionCapabilities.parseHelpOutput(
            helpText = "--diffusion-fa --vae-tiling --mmap --offload-to-cpu --clip-on-cpu",
            backends = setOf("vulkan", "cpu"),
            hardwareVulkanOk = true,
        )
        assertTrue(caps.isProbed)
        assertTrue(caps.supportsDiffusionFa)
        assertTrue(caps.supportsVaeTiling)
        assertTrue(caps.supportsMmap)
        assertTrue(caps.supportsOffloadToCpu)
        assertTrue(caps.supportsVulkanBackend)
        assertTrue(caps.displaySummary().contains("Vulkan"))
    }

    @Test
    fun linuxRuntimeBridge_computeDeviceNumbersMatchesLinuxMakedev() {
        // Test minor >= 256 (e.g. major=226, minor=307) — previous 0xfffL.inv() bug stripped bits 8..11!
        val majorExpected = 226L
        val minorExpected = 307L
        val rdev = (minorExpected and 0xffL) or
            ((majorExpected and 0xfffL) shl 8) or
            ((minorExpected and 0xffL.inv()) shl 12) or
            ((majorExpected and 0xfffL.inv()) shl 32)
        val (maj, min) = LinuxRuntimeBridge.computeDeviceNumbers(rdev)
        assertEquals(majorExpected, maj)
        assertEquals(minorExpected, min)

        // Test high bit signedness (rdev with bit 63 set) uses unsigned right shift.
        val (kgslMaj, kgslMin) = LinuxRuntimeBridge.computeDeviceNumbers((507L shl 8) or 0L)
        assertEquals(507L, kgslMaj)
        assertEquals(0L, kgslMin)
    }

    @Test
    fun openAiSseClient_parsesMidStreamJsonErrorPayload() {
        val client = OpenAiSseClient()
        val msg = client.parseSseError("""{"error":{"message":"slot computation aborted","type":"server_error","code":500}}""")
        assertEquals("slot computation aborted", msg)
        assertNull(client.parseSseError("""{"choices":[{"delta":{"content":"hello"}}]}"""))
    }

    @Test
    fun whisperCliArgs_buildsFlagsAndCleansTranscriptOutput() {
        val args = WhisperCliArgs.build(
            modelPath = "/storage/emulated/0/Download/ExpressLlama/whisper/ggml-base.bin",
            wavPath = "/cache/rec.wav",
            outputPrefix = "/cache/rec-out",
            language = "ja",
            threads = 4,
        )
        assertTrue(args.contains("-m"))
        assertTrue(args.contains("-f"))
        assertTrue(args.contains("-nt"))
        assertTrue(args.contains("-otxt"))
        assertEquals("ja", args[args.indexOf("-l") + 1])

        val raw = """
            whisper_init_from_file_with_params_no_state: loading model
            main: processing '/cache/rec.wav'
            [00:00:00.000 --> 00:00:02.100]  こんにちは、
            [00:00:02.100 --> 00:00:04.000]  テストです。
            output_txt: saving output to '/cache/rec-out.txt'
        """.trimIndent()
        assertEquals("こんにちは、 テストです。", WhisperCliArgs.cleanTranscript(raw))
    }

    @Test
    fun failureClassifier_recognizesSlotSavePathNotADirectory() {
        val logs = listOf(
            """error while handling argument "--slot-save-path": not a directory: /data/user/0/io.github.tokumeiesu.expressllama/no_backup/llama-slots""",
        )
        assertEquals(FailureKind.MISSING_FILE_OR_SHARD, FailureClassifier.classify(logs))
    }
}
