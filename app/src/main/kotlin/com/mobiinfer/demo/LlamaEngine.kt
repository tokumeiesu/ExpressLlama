package com.mobiinfer.demo

import android.util.Log
import java.io.File

/**
 * Minimal JNI binding matching `libmobiinfer.so`'s exported symbols verbatim
 * (`IPADS-SAI/Mobiinfer-Android`, Apache-2.0 + Non-Commercial Additional Terms).
 * Must live in package `com.mobiinfer.demo` and file `LlamaEngine.kt` so the JVM resolves
 * `Java_com_mobiinfer_demo_LlamaEngineKt_nativeSetFilesDir` and `Java_com_mobiinfer_demo_LlamaEngine_*`.
 */
internal external fun nativeSetFilesDir(filesDir: String)

class LlamaEngine {
    external fun init(nativeLibDir: String, allowHtp: Boolean, probePath: String)
    external fun nativeSetCacheDir(cacheDir: String)
    external fun nativeGetActiveBackend(): String
    external fun nativeGetBackendDescription(): String
    external fun nativeIsLowVmem(): Boolean
    external fun load(modelPath: String, expertsPath: String?, memoryBudgetMb: Int, contextSize: Int): Int
    external fun loadMmproj(mmprojPath: String, imageMaxSliceNums: Int): Int
    external fun prepare(): Int
    external fun setEnableThinkingNative(enable: Boolean)
    external fun setSamplingTemperatureNative(temp: Float)
    external fun startLocalApiWithHostNative(host: String, port: Int, key: String): Int
    external fun stopLocalApiNative()
    external fun localApiPortNative(): Int
    external fun lastErrorNative(): String
    external fun unload()
    external fun shutdown()

    companion object {
        private const val TAG = "MobiInferBridge"
        @Volatile
        private var loaded = false

        @Synchronized
        fun ensureLibraryLoaded(): Boolean {
            if (loaded) return true
            return runCatching {
                val cpuInfo = runCatching { File("/proc/cpuinfo").readText() }.getOrDefault("")
                if (cpuInfo.contains("i8mm") && cpuInfo.contains("bf16")) {
                    runCatching { System.loadLibrary("ggml-cpu-v86") }
                        .onSuccess { Log.i(TAG, "Preloaded libggml-cpu-v86.so (ARMv8.6 i8mm+bf16)") }
                        .onFailure { Log.w(TAG, "v86 ggml-cpu unavailable, using baseline", it) }
                }
                System.loadLibrary("mobiinfer")
                loaded = true
                true
            }.getOrElse { e ->
                Log.e(TAG, "Failed loading libmobiinfer.so", e)
                false
            }
        }
    }
}
