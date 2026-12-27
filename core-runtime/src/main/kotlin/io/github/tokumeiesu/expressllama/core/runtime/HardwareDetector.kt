package io.github.tokumeiesu.expressllama.core.runtime

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import io.github.tokumeiesu.expressllama.core.model.GpuVendor
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import java.io.File

class HardwareDetector(private val context: Context) {
    fun detectBaseProfile(): HardwareProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val socMfg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER.orEmpty() else ""
        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.orEmpty() else ""
        val hwName = Build.HARDWARE.orEmpty()
        val gpuRenderer = queryGlRenderer().orEmpty()

        val gpuVendor = classifyGpuVendor(socMfg, socModel, hwName, gpuRenderer)
        val hasOpenCl = File("/system/vendor/lib64/libOpenCL.so").exists() ||
            File("/vendor/lib64/libOpenCL.so").exists() ||
            File("/system/lib64/libOpenCL.so").exists()
        val hasVulkan = context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        val hasCdsprpc = File("/vendor/lib64/libcdsprpc.so").exists() ||
            File("/system/vendor/lib64/libcdsprpc.so").exists()

        val isSnapdragon = socMfg.contains("qualcomm", ignoreCase = true) ||
            socModel.startsWith("SM", ignoreCase = true) ||
            gpuVendor == GpuVendor.QUALCOMM_ADRENO

        val defaultHtpArch = when {
            socModel.contains("SM8850", ignoreCase = true) -> "v81"
            socModel.contains("SM8750", ignoreCase = true) || gpuRenderer.contains("830") -> "v79"
            socModel.contains("SM8650", ignoreCase = true) -> "v75"
            isSnapdragon -> "v73"
            else -> null
        }

        return HardwareProfile(
            socManufacturer = socMfg.ifBlank { Build.MANUFACTURER },
            socModel = socModel.ifBlank { Build.MODEL },
            hardwareName = hwName,
            gpuVendor = gpuVendor,
            gpuName = gpuRenderer.ifBlank { if (isSnapdragon) "Adreno" else "GPU" },
            htpArch = defaultHtpArch,
            totalRamBytes = memInfo.totalMem,
            availableRamBytes = memInfo.availMem,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            supportsOpenCl = hasOpenCl,
            supportsVulkan = hasVulkan,
            // Updated silently by SilentProbeRunner once an engine plugin is installed.
            hexagonProbeOk = isSnapdragon && hasCdsprpc,
            openClProbeOk = isSnapdragon && hasOpenCl,
            vulkanProbeOk = hasVulkan && gpuVendor != GpuVendor.QUALCOMM_ADRENO,
            vulkanCoopmatDisabled = gpuVendor == GpuVendor.ARM_MALI,
        )
    }

    private fun classifyGpuVendor(
        socMfg: String,
        socModel: String,
        hwName: String,
        renderer: String,
    ): GpuVendor {
        val combined = "$socMfg $socModel $hwName $renderer".lowercase()
        return when {
            combined.contains("adreno") || combined.contains("qualcomm") || Regex("""\bsm\d{4}\b""").containsMatchIn(combined) ->
                GpuVendor.QUALCOMM_ADRENO
            combined.contains("mali") || combined.contains("immortalis") -> GpuVendor.ARM_MALI
            combined.contains("tensor") || combined.contains("gs101") || combined.contains("gs201") ||
                combined.contains("zuma") || combined.contains("zumapro") -> GpuVendor.GOOGLE_TENSOR
            renderer.isNotBlank() -> GpuVendor.OTHER
            else -> GpuVendor.UNKNOWN
        }
    }

    private fun queryGlRenderer(): String? = runCatching {
        val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(dpy, version, 0, version, 1)) return@runCatching null
        val attrib = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(dpy, attrib, 0, configs, 0, 1, numConfigs, 0)
        val cfg = configs.firstOrNull() ?: return@runCatching null
        val surfAttr = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        val surf = EGL14.eglCreatePbufferSurface(dpy, cfg, surfAttr, 0)
        val ctxAttr = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, ctxAttr, 0)
        EGL14.eglMakeCurrent(dpy, surf, surf, ctx)
        val renderer = GLES20.glGetString(GLES20.GL_RENDERER)
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(dpy, surf)
        EGL14.eglDestroyContext(dpy, ctx)
        EGL14.eglTerminate(dpy)
        renderer
    }.getOrNull()
}
