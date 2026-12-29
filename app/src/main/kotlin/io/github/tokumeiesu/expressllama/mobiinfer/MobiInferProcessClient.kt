package io.github.tokumeiesu.expressllama.mobiinfer

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

data class MobiInferEngineInfo(
    val versionTag: String,
    val nativeLibPresent: Boolean,
    val hasHexagonSkels: Boolean,
    val hasCpuV86: Boolean,
)

data class MobiInferLoadResult(
    val ok: Boolean,
    val port: Int = 0,
    val backend: String = "",
    val backendDescription: String = "",
    val probeSummary: String = "",
    val error: String? = null,
)

/**
 * UI-process client talking to the embedded `:mobiinfer` service inside ExpressLlama's own APK.
 */
class MobiInferProcessClient(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    @Volatile private var serviceMessenger: Messenger? = null
    @Volatile private var bound = false
    private var pendingConnect: CompletableDeferred<Messenger?>? = null
    @Volatile private var pendingResult: CompletableDeferred<MobiInferLoadResult>? = null

    private val replyMessenger = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val d = msg.data
            when (msg.what) {
                MobiInferService.MSG_READY -> {
                    pendingResult?.complete(
                        MobiInferLoadResult(
                            ok = true,
                            port = d.getInt(MobiInferService.KEY_PORT),
                            backend = d.getString(MobiInferService.KEY_BACKEND).orEmpty(),
                            backendDescription = d.getString(MobiInferService.KEY_BACKEND_DESC).orEmpty(),
                            probeSummary = d.getString(MobiInferService.KEY_PROBE_SUMMARY).orEmpty(),
                        ),
                    )
                }
                MobiInferService.MSG_ERROR -> {
                    pendingResult?.complete(
                        MobiInferLoadResult(
                            ok = false,
                            error = d.getString(MobiInferService.KEY_ERROR) ?: "MobiInfer error",
                        ),
                    )
                }
                MobiInferService.MSG_UNLOADED -> {
                    pendingResult?.complete(MobiInferLoadResult(ok = true))
                }
            }
        }
    })

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val m = service?.let { Messenger(it) }
            serviceMessenger = m
            bound = m != null
            pendingConnect?.complete(m)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceMessenger = null
            bound = false
            pendingConnect?.complete(null)
            pendingResult?.complete(MobiInferLoadResult(ok = false, error = "MobiInfer プロセスが終了しました"))
        }
    }

    fun inspect(): MobiInferEngineInfo {
        val libDir = File(context.applicationInfo.nativeLibraryDir)
        val hasMain = File(libDir, "libmobiinfer.so").isFile
        val hasHtp = File(libDir, "libggml-htp-v79.so").isFile || File(libDir, "libggml-htp-v75.so").isFile
        val hasV86 = File(libDir, "libggml-cpu-v86.so").isFile
        var version = "embedded"
        runCatching {
            val raw = context.assets.open("mobiinfer-engine-meta.json").bufferedReader().use { it.readText() }
            json.parseToJsonElement(raw).jsonObject["versionTag"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let {
                version = it
            }
        }
        return MobiInferEngineInfo(
            versionTag = version,
            nativeLibPresent = hasMain,
            hasHexagonSkels = hasHtp,
            hasCpuV86 = hasV86,
        )
    }

    private suspend fun ensureBound(): Messenger? {
        serviceMessenger?.let { if (bound) return it }
        val def = CompletableDeferred<Messenger?>()
        pendingConnect = def
        val intent = Intent(context, MobiInferService::class.java)
        val ok = runCatching { context.bindService(intent, conn, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        if (!ok) return null
        return withTimeoutOrNull(15_000L) { def.await() }
    }

    suspend fun loadAndStartApi(
        modelPath: String,
        mmprojPath: String?,
        memoryBudgetMb: Int,
        contextSize: Int,
        temperature: Float,
        port: Int,
        apiKey: String,
        allowHtp: Boolean = true,
        clearStaleProbe: Boolean = false,
    ): MobiInferLoadResult {
        val target = ensureBound() ?: return MobiInferLoadResult(ok = false, error = "MobiInfer サービス起動失敗")
        val def = CompletableDeferred<MobiInferLoadResult>()
        pendingResult = def
        val msg = Message.obtain(null, MobiInferService.MSG_LOAD).apply {
            replyTo = replyMessenger
            data = Bundle().apply {
                putString(MobiInferService.KEY_MODEL_PATH, modelPath)
                putString(MobiInferService.KEY_MMPROJ_PATH, mmprojPath.orEmpty())
                putString(MobiInferService.KEY_EXPERTS_PATH, "")
                putInt(MobiInferService.KEY_MEMORY_BUDGET_MB, memoryBudgetMb)
                putInt(MobiInferService.KEY_CONTEXT_SIZE, contextSize)
                putFloat(MobiInferService.KEY_TEMPERATURE, temperature)
                putInt(MobiInferService.KEY_PORT, port)
                putString(MobiInferService.KEY_API_KEY, apiKey)
                putBoolean(MobiInferService.KEY_ALLOW_HTP, allowHtp)
                putBoolean(MobiInferService.KEY_CLEAR_STALE_PROBE, clearStaleProbe)
            }
        }
        return try {
            target.send(msg)
            withTimeoutOrNull(180_000L) { def.await() }
                ?: MobiInferLoadResult(ok = false, error = "MobiInfer モデル読込がタイムアウトしました")
        } catch (t: Throwable) {
            MobiInferLoadResult(ok = false, error = t.message ?: "MobiInfer IPC error")
        } finally {
            pendingResult = null
        }
    }

    fun unloadAndStop() {
        val target = serviceMessenger
        if (target != null && bound) {
            runCatching {
                val msg = Message.obtain(null, MobiInferService.MSG_UNLOAD).apply { replyTo = replyMessenger }
                target.send(msg)
            }
        }
        if (bound) {
            runCatching { context.unbindService(conn) }
            bound = false
        }
        serviceMessenger = null
        runCatching { context.stopService(Intent(context, MobiInferService::class.java)) }
    }
}
