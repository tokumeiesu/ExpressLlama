package io.github.tokumeiesu.expressllama.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CompanionAndCapabilitiesTest {

    @Test
    fun `parseHelpOutput detects llama-server companion flags including future flags`() {
        val sampleHelp = """
            usage: llama-server [options]
              -mm, --mmproj FILE           multimodal projector
              --lora FNAME                 LoRA adapter
              --lora-scaled FNAME:SCALE    scaled LoRA adapter
              --control-vector FNAME       add control vector
              --control-vector-scaled ...  scaled control vector
              -md, --model-draft FNAME     draft model
              --spec-type TYPE             speculative decoding type
              --load-mode MODE             load mode
              --future-aux-file FNAME      hypothetical new llama.cpp companion flag
        """.trimIndent()

        val caps = EngineCapabilities.parseHelpOutput(sampleHelp, engineBuild = 13733)
        assertTrue(caps.isProbed)
        assertTrue(caps.supportsMmproj)
        assertTrue(caps.supportsLora)
        assertTrue(caps.supportsLoraScaled)
        assertTrue(caps.supportsControlVector)
        assertTrue(caps.supportsControlVectorScaled)
        assertTrue(caps.supportsDraftModel)
        assertTrue(caps.supportsSpecType)
        assertTrue(caps.supportsFlag("--future-aux-file"))
        assertFalse(caps.supportsVocoder)
        assertFalse(caps.supportsFlag("--nonexistent-flag"))
    }

    @Test
    fun `classifyCompanion separates LoRA, Repair-LoRA, control vector, vocoder, and dynamic rules`() {
        val repair = StoragePaths.classifyCompanion("Qwen4-35B-A3B-Uncensored-Repair-LoRA.gguf")
        assertNotNull(repair)
        assertEquals(SidecarKind.LORA_ADAPTER, repair!!.kind)
        assertEquals("--lora", repair.cliFlag)
        assertTrue(repair.defaultSelected)

        val lora = StoragePaths.classifyCompanion("Qwen4-35B-A3B-Uncensored-LoRA.gguf")
        assertNotNull(lora)
        assertEquals(SidecarKind.LORA_ADAPTER, lora!!.kind)
        assertFalse(lora.defaultSelected)

        val cvec = StoragePaths.classifyCompanion("my-model-control-vector.gguf")
        assertEquals(SidecarKind.CONTROL_VECTOR, cvec?.kind)

        val vocoder = StoragePaths.classifyCompanion("wavtokenizer-vocoder.gguf")
        assertEquals(SidecarKind.VOCODER, vocoder?.kind)

        assertNull(StoragePaths.classifyCompanion("Qwen4-35B-A3B-AD-Q4_K_M-00001-of-00002.gguf"))

        val dynamicRule = CompanionRule(
            id = "future-aux",
            filePattern = "(?i)style[-_]head.*\\.gguf$",
            kind = SidecarKind.OTHER_COMPANION,
            cliFlag = "--style-head",
            label = "Style Head",
        )
        val matched = StoragePaths.classifyCompanion("qwen-style-head-f16.gguf", listOf(dynamicRule))
        assertEquals(SidecarKind.OTHER_COMPANION, matched?.kind)
        assertEquals("--style-head", matched?.cliFlag)
    }

    @Test
    fun `GgufHeaderReader detects adapter general_type and lora alpha`() {
        val bytes = buildGgufWithKv(
            "general.architecture" to ("qwen4exp" to 8),
            "general.type" to ("adapter" to 8),
            "adapter.type" to ("lora" to 8),
            "adapter.lora.alpha" to (8.0f to 6),
        )
        val meta = GgufHeaderReader.parseBytes(bytes)
        assertNotNull(meta)
        assertEquals("adapter", meta!!.generalType)
        assertEquals("lora", meta.adapterType)
        assertEquals(8.0f, meta.loraAlpha)
        assertEquals(SidecarKind.LORA_ADAPTER, meta.classifyCompanionFromMetadata())
    }

    @Test
    fun `AutoAcceleratorSelector applies scaled LoRA, control vector, and future rule flags only when engine supports them`() {
        val hw = HardwareProfile(
            socManufacturer = "QUALCOMM",
            socModel = "SM8750",
            gpuVendor = GpuVendor.QUALCOMM_ADRENO,
            gpuName = "Adreno (TM) 830",
            htpArch = "v79",
            totalRamBytes = 16L * 1024 * 1024 * 1024,
            openClProbeOk = true,
            hexagonProbeOk = true,
        )
        val repairLora = SidecarAsset(
            kind = SidecarKind.LORA_ADAPTER,
            filePath = "/models/repair-lora.gguf",
            fileName = "repair-lora.gguf",
            sizeBytes = 4_000_000L,
            cliFlag = "--lora",
            scaledCliFlag = "--lora-scaled",
            supportsScaling = true,
            commaSeparated = true,
            label = "Repair LoRA",
        )
        val styleLora = SidecarAsset(
            kind = SidecarKind.LORA_ADAPTER,
            filePath = "/models/style-lora.gguf",
            fileName = "style-lora.gguf",
            sizeBytes = 100_000_000L,
            cliFlag = "--lora",
            scaledCliFlag = "--lora-scaled",
            supportsScaling = true,
            commaSeparated = true,
            label = "Style LoRA",
        )
        val cvec = SidecarAsset(
            kind = SidecarKind.CONTROL_VECTOR,
            filePath = "/models/cvec.gguf",
            fileName = "cvec.gguf",
            sizeBytes = 8_000_000L,
            cliFlag = "--control-vector",
            scaledCliFlag = "--control-vector-scaled",
            supportsScaling = true,
            commaSeparated = true,
            label = "CVec",
        )
        val futureCompanion = SidecarAsset(
            kind = SidecarKind.OTHER_COMPANION,
            filePath = "/models/future.gguf",
            fileName = "future.gguf",
            sizeBytes = 5_000_000L,
            cliFlag = "--future-aux-file",
            label = "FutureAux",
        )
        val model = ModelAsset(
            id = "m1",
            displayName = "Test",
            repoId = "test/repo",
            primaryFilePath = "/models/main.gguf",
            totalSizeBytes = 4L * 1024 * 1024 * 1024,
            quantLabel = "Q4_0",
            quantKind = GgufQuantKind.Q4_0,
            sidecars = listOf(repairLora, styleLora, cvec, futureCompanion),
        )
        val fullCaps = EngineCapabilities.parseHelpOutput(
            "--mmproj --lora --lora-scaled --control-vector --control-vector-scaled --future-aux-file --load-mode --spec-type -md",
        )
        val overrides = ModelLaunchOverrides(
            enabledSidecarPaths = listOf(repairLora.filePath, styleLora.filePath, cvec.filePath, futureCompanion.filePath),
            sidecarScales = mapOf(styleLora.filePath to 0.75f),
        )
        val cfg = AutoAcceleratorSelector.resolve(
            hardware = hw,
            model = model,
            overrides = overrides,
            engineNativeLibDir = "/data/app/engine/lib/arm64",
            installedVariant = EngineVariant.SNAPDRAGON,
            engineCapabilities = fullCaps,
        )
        assertTrue(cfg.cliArgs.contains("--lora-scaled"))
        assertTrue(cfg.cliArgs.any { it.contains("repair-lora.gguf:1.00") && it.contains("style-lora.gguf:0.75") })
        assertTrue(cfg.cliArgs.contains("--control-vector"))
        assertTrue(cfg.cliArgs.contains("--future-aux-file"))
        assertEquals(4, cfg.appliedCompanions.size)

        // Older engine without --lora-scaled / --control-vector / --future-aux-file omits unsupported flags gracefully.
        val limitedCaps = EngineCapabilities.parseHelpOutput("--mmproj --lora --load-mode")
        val cfgLimited = AutoAcceleratorSelector.resolve(
            hardware = hw,
            model = model,
            overrides = overrides,
            engineNativeLibDir = "/data/app/engine/lib/arm64",
            installedVariant = EngineVariant.SNAPDRAGON,
            engineCapabilities = limitedCaps,
        )
        assertTrue(cfgLimited.cliArgs.contains("--lora"))
        assertFalse(cfgLimited.cliArgs.contains("--lora-scaled"))
        assertFalse(cfgLimited.cliArgs.contains("--control-vector"))
        assertFalse(cfgLimited.cliArgs.contains("--future-aux-file"))
    }

    @Test
    fun `discovers dynamic spec-type algorithms and merges with index definitions`() {
        val help = """
            --mmproj FILE           multimodal projector
            --lora FNAME            LoRA adapter
            --spec-type TYPE        choices: [none, draft-simple, draft-dflash2, draft-eagle3, draft-lilicorr, draft-hypernext, ngram-mod]
        """.trimIndent()
        val caps = EngineCapabilities.parseHelpOutput(help, engineBuild = 14000)
        assertTrue(caps.speculativeTypes.contains("draft-eagle3"))
        assertTrue(caps.speculativeTypes.contains("draft-lilicorr"))
        assertTrue(caps.speculativeTypes.contains("draft-hypernext"))
        assertTrue(caps.discoveredFeatures.any { it.id == "draft-hypernext" && it.showAsFilterChip })

        val merged = EngineCapabilities.mergeFeatureDefinitions(
            engineFeatures = caps.discoveredFeatures,
            indexFeatures = listOf(
                FeatureDefinition(
                    id = "ud",
                    displayName = "UD",
                    category = FeatureCategory.QUANTIZATION,
                    searchQueryToken = "UD",
                    matchKeywords = listOf("unsloth", "ud-"),
                    priority = 98,
                    source = "index_rule",
                ),
            ),
        )
        assertTrue(merged.any { it.id == "ud" })
        assertTrue(merged.any { it.id == "draft-hypernext" })

        val hw = HardwareProfile(
            socManufacturer = "QUALCOMM",
            socModel = "SM8750",
            gpuVendor = GpuVendor.QUALCOMM_ADRENO,
            totalRamBytes = 16L * 1024 * 1024 * 1024,
            openClProbeOk = true,
        )
        val model = ModelAsset(
            id = "m2",
            displayName = "Model",
            repoId = "a/b",
            primaryFilePath = "/models/m.gguf",
            totalSizeBytes = 2L * 1024 * 1024 * 1024,
            quantLabel = "Q4_0",
            quantKind = GgufQuantKind.Q4_0,
            maxContextLength = 131072,
        )
        val cfg = AutoAcceleratorSelector.resolve(
            hardware = hw,
            model = model,
            overrides = ModelLaunchOverrides(speculativeTypeId = "draft-hypernext"),
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.SNAPDRAGON,
            engineCapabilities = caps,
        )
        val idx = cfg.cliArgs.indexOf("--spec-type")
        assertTrue(idx >= 0)
        assertEquals("draft-hypernext", cfg.cliArgs[idx + 1])
    }

    @Test
    fun `GgufHeaderReader extracts architecture context_length`() {
        val bytes = buildGgufWithKv(
            "general.architecture" to ("qwen4exp" to 8),
            "qwen4exp.context_length" to (131072 to 4),
        )
        val meta = GgufHeaderReader.parseBytes(bytes)
        assertNotNull(meta)
        assertEquals(131072, meta!!.contextLength)
    }

    private fun buildGgufWithKv(vararg entries: Pair<String, Pair<Any, Int>>): ByteArray {
        val buf = ByteBuffer.allocate(2048).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x46554747) // GGUF
        buf.putInt(3)
        buf.putLong(2L)
        buf.putLong(entries.size.toLong())
        for ((key, pair) in entries) {
            val kb = key.toByteArray(Charsets.UTF_8)
            buf.putLong(kb.size.toLong())
            buf.put(kb)
            buf.putInt(pair.second)
            when (val v = pair.first) {
                is String -> {
                    val vb = v.toByteArray(Charsets.UTF_8)
                    buf.putLong(vb.size.toLong())
                    buf.put(vb)
                }
                is Float -> buf.putFloat(v)
                is Int -> buf.putInt(v)
                else -> error("Unsupported test type")
            }
        }
        return buf.array().copyOf(buf.position())
    }
}
