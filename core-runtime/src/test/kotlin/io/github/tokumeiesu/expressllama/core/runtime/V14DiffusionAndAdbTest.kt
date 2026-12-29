package io.github.tokumeiesu.expressllama.core.runtime

import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V14DiffusionAndAdbTest {
    @Test
    fun sdParameterSelectorAppliesOverridesAndSafeFallback() {
        val hw = HardwareProfile(totalRamBytes = 15L * 1024 * 1024 * 1024, cpuCores = 8)
        val model = SdModelBundle(
            name = "flux-schnell",
            primaryPath = "/models/sd/flux.safetensors",
            isStandaloneDiffusion = true,
            sizeBytes = 4L * 1024 * 1024 * 1024,
        )
        val overrides = SdModelOverrides(
            width = 640,
            height = 640,
            steps = 6,
            cfgScale = 1.5f,
            sampler = "euler",
            vaePath = "/models/sd/ae.safetensors",
        )
        val merged = SdParameterSelector.applyOverrides(SdGenerationParams(prompt = "cat"), overrides)
        val resolved = SdParameterSelector.resolve(merged, model, hw)
        assertEquals(640, resolved.width)
        assertEquals(6, resolved.steps)
        assertEquals(1.5f, resolved.cfgScale)

        val caps = DiffusionCapabilities(
            isProbed = true,
            supportedFlags = setOf("--diffusion-fa", "--sampling-method", "--vae-tiling", "--mmap", "--offload-to-cpu"),
            supportsDiffusionFa = true,
            supportsVaeTiling = true,
            supportsMmap = true,
            supportsOffloadToCpu = true,
        )
        val normalArgs = SdParameterSelector.buildCliArgs(model, resolved, "/out.png", 6, lowRam = false, capabilities = caps, overrides = overrides, safeFallback = false)
        assertTrue("--diffusion-fa" in normalArgs)
        assertTrue("--sampling-method" in normalArgs)
        assertTrue("--vae" in normalArgs)

        val fallbackArgs = SdParameterSelector.buildCliArgs(model, resolved, "/out.png", 6, lowRam = true, capabilities = caps, overrides = overrides, safeFallback = true)
        assertFalse("--diffusion-fa" in fallbackArgs)
        assertFalse("--sampling-method" in fallbackArgs)
        assertTrue("--vae-tiling" in fallbackArgs)
        assertTrue("--offload-to-cpu" in fallbackArgs)
        assertTrue("--mmap" in fallbackArgs)
    }

    @Test
    fun androidControlParsesHostPortSafely() {
        assertEquals("127.0.0.1" to 37521, AndroidControlBridge.parseHostPort("127.0.0.1:37521"))
        assertNull(AndroidControlBridge.parseHostPort("127.0.0.1"))
        assertNull(AndroidControlBridge.parseHostPort("127.0.0.1:99999"))
        assertNull(AndroidControlBridge.parseHostPort(""))
    }
}
