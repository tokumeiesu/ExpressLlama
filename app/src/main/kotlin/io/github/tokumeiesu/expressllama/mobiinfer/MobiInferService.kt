package io.github.tokumeiesu.expressllama.mobiinfer

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.system.Os
import android.util.Log
import com.mobiinfer.demo.LlamaEngine
import com.mobiinfer.demo.nativeSetFilesDir
import java.io.File
import java.util.concurrent.Executors

/**
 * Runs MobiInfer-Android's native engine (`libmobiinfer.so` + Hexagon HTP v73..v85 + CPU v86 +
 * Vulkan + elastic MoE slab cache) inside an isolated `:mobiinfer` process of ExpressLlama's OWN APK.
 * Zero external APK required, and native signals/OOMs cannot take down ExpressLlama's UI process.
 */
class MobiInferService : Service() {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "mobiinfer-engine").apply { isDaemon = true }
    }
    @Volatile private var engine: LlamaEngine? = null
    @Volatile private var initialized = false
    @Volatile private var modelLoaded = false

    private val incomingHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val replyTo = msg.replyTo
            val data = msg.data
            when (msg.what) {
                MSG_LOAD -> {
                    executor.execute {
                        handleLoad(data, replyTo)
                    }
                }
                MSG_UNLOAD -> {
                    executor.execute {
                        handleUnload(replyTo)
                    }
                }
                else -> super.handleMessage(msg)
            }
        }
    }

    private val messenger = Messenger(incomingHandler)

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private fun handleLoad(data: Bundle, replyTo: Messenger?) {
        val modelPath = data.getString(KEY_MODEL_PATH).orEmpty()
        val mmprojPath = data.getString(KEY_MMPROJ_PATH)?.takeIf { it.isNotBlank() }
        val expertsPath = data.getString(KEY_EXPERTS_PATH).orEmpty() // "" enables server-first HTTP path for any GGUF
        val memoryBudgetMb = data.getInt(KEY_MEMORY_BUDGET_MB, 5600)
        val contextSize = data.getInt(KEY_CONTEXT_SIZE, 4096)
        val temperature = data.getFloat(KEY_TEMPERATURE, 0.7f)
        val port = data.getInt(KEY_PORT, 18082)
        val apiKey = data.getString(KEY_API_KEY).orEmpty()
        val allowHtp = data.getBoolean(KEY_ALLOW_HTP, true)

        val clearStaleProbe = data.getBoolean(KEY_CLEAR_STALE_PROBE, false)

        try {
            val nativeLibDir = applicationInfo.nativeLibraryDir
            // Match MobiInfer-Android upstream native initialization: expose ADSP_LIBRARY_PATH / HTP dir
            // before loading libmobiinfer.so so libcdsprpc.so locates libggml-htp-v*.so reliably.
            runCatching { Os.setenv("ADSP_LIBRARY_PATH", nativeLibDir, true) }
            runCatching { Os.setenv("GGML_HEXAGON_LIBHTP_DIR", nativeLibDir, true) }
            if (!LlamaEngine.ensureLibraryLoaded()) {
                replyError(replyTo, "libmobiinfer.so を読み込めませんでした")
                return
            }
            val eng = engine ?: LlamaEngine().also { engine = it }
            if (!initialized) {
                runCatching { nativeSetFilesDir(filesDir.absolutePath) }
                runCatching { eng.nativeSetCacheDir(cacheDir.absolutePath) }
                // Let MobiInfer's native ScopedHtpProbeFile manage htp-probe.pending -> .done directly
                // (never write a competing Kotlin pending marker that could permanently lock HTP off).
                val pendingFile = File(noBackupFilesDir, "htp-probe.pending")
                val doneFile = File(noBackupFilesDir, "htp-probe.pending.done")
                if (clearStaleProbe && pendingFile.isFile) {
                    runCatching { pendingFile.delete() }
                }
                val safeAllowHtp = allowHtp && !pendingFile.isFile
                val probePath = if (safeAllowHtp) pendingFile.absolutePath else ""
                eng.init(nativeLibDir, safeAllowHtp, probePath)
                if (doneFile.isFile) {
                    Log.i(TAG, "HTP probe done: ${runCatching { doneFile.readText().take(400) }.getOrDefault("")}")
                } else if (pendingFile.isFile) {
                    Log.w(TAG, "HTP probe still pending after init")
                }
                initialized = true
            }
            if (modelLoaded) {
                runCatching { eng.stopLocalApiNative() }
                runCatching { eng.unload() }
                modelLoaded = false
            }

            val rcLoad = eng.load(modelPath, expertsPath, memoryBudgetMb, contextSize)
            if (rcLoad != 0) {
                val err = runCatching { eng.lastErrorNative() }.getOrDefault("load failed (rc=$rcLoad)")
                replyError(replyTo, "MobiInfer load failed (rc=$rcLoad): $err")
                return
            }
            if (mmprojPath != null && File(mmprojPath).canRead()) {
                val rcMm = eng.loadMmproj(mmprojPath, 9)
                if (rcMm != 0) {
                    Log.w(TAG, "loadMmproj failed (rc=$rcMm), continuing text-only")
                }
            }
            runCatching { eng.setSamplingTemperatureNative(temperature.coerceIn(0.0f, 1.5f)) }
            runCatching { eng.setEnableThinkingNative(false) }
            val rcPrep = eng.prepare()
            if (rcPrep != 0) {
                val err = runCatching { eng.lastErrorNative() }.getOrDefault("prepare failed (rc=$rcPrep)")
                runCatching { eng.unload() }
                replyError(replyTo, "MobiInfer prepare failed (rc=$rcPrep): $err")
                return
            }
            val boundPort = eng.startLocalApiWithHostNative("127.0.0.1", port, apiKey)
            if (boundPort <= 0) {
                val err = runCatching { eng.lastErrorNative() }.getOrDefault("startLocalApi failed (rc=$boundPort)")
                runCatching { eng.unload() }
                replyError(replyTo, "MobiInfer Local API failed (rc=$boundPort): $err")
                return
            }
            modelLoaded = true
            val backend = runCatching { eng.nativeGetActiveBackend() }.getOrDefault("CPU")
            val desc = runCatching { eng.nativeGetBackendDescription() }.getOrDefault("MobiInfer")
            val probeSummary = runCatching {
                val done = File(noBackupFilesDir, "htp-probe.pending.done")
                val pend = File(noBackupFilesDir, "htp-probe.pending")
                when {
                    done.isFile -> done.readText().trim().lines().takeLast(3).joinToString(" | ")
                    pend.isFile -> "HTP probe interrupted (fallback active)"
                    else -> ""
                }
            }.getOrDefault("")
            val reply = Message.obtain(null, MSG_READY).apply {
                this.data = Bundle().apply {
                    putInt(KEY_PORT, boundPort)
                    putString(KEY_BACKEND, backend)
                    putString(KEY_BACKEND_DESC, desc)
                    putString(KEY_PROBE_SUMMARY, probeSummary)
                }
            }
            runCatching { replyTo?.send(reply) }
        } catch (t: Throwable) {
            Log.e(TAG, "handleLoad error", t)
            replyError(replyTo, "MobiInfer error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun handleUnload(replyTo: Messenger?) {
        runCatching {
            engine?.let { eng ->
                runCatching { eng.stopLocalApiNative() }
                runCatching { eng.unload() }
                modelLoaded = false
            }
        }
        val reply = Message.obtain(null, MSG_UNLOADED)
        runCatching { replyTo?.send(reply) }
        stopSelf()
    }

    private fun replyError(replyTo: Messenger?, error: String) {
        val reply = Message.obtain(null, MSG_ERROR).apply {
            data = Bundle().apply { putString(KEY_ERROR, error) }
        }
        runCatching { replyTo?.send(reply) }
    }

    override fun onDestroy() {
        runCatching {
            engine?.let { eng ->
                runCatching { eng.stopLocalApiNative() }
                runCatching { eng.unload() }
                runCatching { eng.shutdown() }
            }
        }
        executor.shutdownNow()
        super.onDestroy()
        // Force exit of isolated :mobiinfer process so all HTP DMA & slab allocations return to OS immediately.
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    companion object {
        private const val TAG = "MobiInferService"
        const val MSG_LOAD = 1
        const val MSG_UNLOAD = 2
        const val MSG_READY = 10
        const val MSG_ERROR = 11
        const val MSG_UNLOADED = 12

        const val KEY_MODEL_PATH = "modelPath"
        const val KEY_MMPROJ_PATH = "mmprojPath"
        const val KEY_EXPERTS_PATH = "expertsPath"
        const val KEY_MEMORY_BUDGET_MB = "memoryBudgetMb"
        const val KEY_CONTEXT_SIZE = "contextSize"
        const val KEY_TEMPERATURE = "temperature"
        const val KEY_PORT = "port"
        const val KEY_API_KEY = "apiKey"
        const val KEY_ALLOW_HTP = "allowHtp"
        const val KEY_CLEAR_STALE_PROBE = "clearStaleProbe"
        const val KEY_BACKEND = "backend"
        const val KEY_BACKEND_DESC = "backendDesc"
        const val KEY_PROBE_SUMMARY = "probeSummary"
        const val KEY_ERROR = "error"
    }
}
