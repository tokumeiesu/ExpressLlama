package io.github.tokumeiesu.expressllama.core.runtime

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

enum class AndroidControlBackend {
    NONE,
    ROOT,
    SHIZUKU_API,
    SHIZUKU_RISH,
    ADB_WIRELESS,
}

data class AndroidControlStatus(
    val rootAvailable: Boolean,
    val shizukuInstalled: Boolean,
    val shizukuBinderAlive: Boolean,
    val shizukuPermissionGranted: Boolean,
    val shizukuReady: Boolean,
    val adbBinaryAvailable: Boolean,
    val adbTarget: String,
    val adbConnected: Boolean,
    val activeBackend: AndroidControlBackend,
    val detail: String,
)

/**
 * ARTEMIS + Shizuku-equivalent standalone Android control bridge.
 *
 * Uses official Shizuku SDK (`dev.rikka.shizuku:api` + `ShizukuProvider`) so ExpressLlama
 * appears directly in Shizuku's authorized apps list with 1-tap toggle/request — no manual
 * `rish` file required! Also supports Root (`su -c`) and paired Wireless Debugging ADB.
 */
class AndroidControlBridge(private val context: Context) {

    fun probeStatus(adbTarget: String = ""): AndroidControlStatus {
        val rootOk = checkRootAvailable()
        val shizukuInstalled = isPackageInstalled(SHIZUKU_PACKAGE)
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val permGranted = binderAlive && runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val rishFile = findRishBinary()
        val shizukuApiOk = binderAlive && permGranted
        val shizukuRishOk = shizukuInstalled && rishFile != null
        val shizukuReady = shizukuApiOk || shizukuRishOk
        val adbBin = findAdbBinary()
        val cleanTarget = adbTarget.trim()
        val adbConnected = cleanTarget.isNotEmpty() && adbBin != null && isTcpPortReachable(cleanTarget)

        val backend = when {
            rootOk -> AndroidControlBackend.ROOT
            shizukuApiOk -> AndroidControlBackend.SHIZUKU_API
            adbConnected -> AndroidControlBackend.ADB_WIRELESS
            shizukuRishOk -> AndroidControlBackend.SHIZUKU_RISH
            else -> AndroidControlBackend.NONE
        }
        val detail = when (backend) {
            AndroidControlBackend.ROOT -> "Root (su) が利用可能です"
            AndroidControlBackend.SHIZUKU_API -> "Shizuku API 権限付与済み（rish 不要・即時利用可）"
            AndroidControlBackend.ADB_WIRELESS -> "ワイヤレスデバッグ ADB ($cleanTarget) 接続可能"
            AndroidControlBackend.SHIZUKU_RISH -> "Shizuku + rish が利用可能です"
            AndroidControlBackend.NONE -> when {
                shizukuInstalled && binderAlive && !permGranted ->
                    "Shizuku は起動中です。「Shizuku 権限を付与」をタップして許可してください。"
                shizukuInstalled && !binderAlive ->
                    "Shizuku はインストール済みですが未起動です。Shizuku を開いてサービスを開始してください。"
                else ->
                    "「Shizuku 権限を付与」「Root 権限を要求」「ペアリング通知を表示」のいずれかで設定できます。"
            }
        }
        return AndroidControlStatus(
            rootAvailable = rootOk,
            shizukuInstalled = shizukuInstalled,
            shizukuBinderAlive = binderAlive,
            shizukuPermissionGranted = permGranted,
            shizukuReady = shizukuReady,
            adbBinaryAvailable = adbBin != null,
            adbTarget = cleanTarget,
            adbConnected = adbConnected,
            activeBackend = backend,
            detail = detail,
        )
    }

    /** Triggers the official Shizuku runtime permission popup (same mechanism as Material Files). */
    fun requestShizukuPermission(requestCode: Int = SHIZUKU_REQUEST_CODE): String {
        val installed = isPackageInstalled(SHIZUKU_PACKAGE)
        if (!installed) return "Shizuku アプリがインストールされていません。"
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) return "Shizuku サービスが未起動です。Shizuku を開いてワイヤレスデバッグまたは Root で開始してください。"
        val granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        if (granted) return "Shizuku 権限はすでに許可されています。"
        if (runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)) {
            return "Shizuku アプリ内の「アプリ」一覧から ExpressLlama のスイッチを ON にしてください。"
        }
        return runCatching {
            Shizuku.requestPermission(requestCode)
            "Shizuku 許可ダイアログを表示しました。"
        }.getOrElse { e -> "Shizuku 許可リクエスト失敗: ${e.message}" }
    }

    /** Triggers su permission dialog on Rooted devices (Magisk / KernelSU / APatch). */
    suspend fun requestRootAccess(): ShellExecutionResult = withContext(Dispatchers.IO) {
        val suPaths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su")
        if (suPaths.none { File(it).exists() }) {
            return@withContext ShellExecutionResult(127, "Root (su) が検出されませんでした。", backend = "root")
        }
        runProcess(listOf("su", "-c", "id"), "root", 15)
    }

    fun findAdbBinary(): String? {
        val candidates = listOf(
            File(context.applicationInfo.nativeLibraryDir, "libadb.so").absolutePath,
            File(context.filesDir, "linuxfs/usr/bin/adb").absolutePath,
            "/system/bin/adb",
            "/data/data/com.termux/files/usr/bin/adb",
        )
        return candidates.firstOrNull { File(it).let { f -> f.isFile && f.canExecute() } }
    }

    suspend fun pairWirelessAdb(hostPort: String, code: String): ShellExecutionResult = withContext(Dispatchers.IO) {
        val adb = findAdbBinary() ?: return@withContext ShellExecutionResult(
            exitCode = 127,
            output = "端末内に adb バイナリが見つかりません。Shizuku 連携（1タップ）または Linux/Termux の adb を利用してください。",
            backend = "adb-pair",
        )
        val cleanCode = code.filter(Char::isDigit)
        if (cleanCode.length != 6) {
            return@withContext ShellExecutionResult(2, "ペアリングコードは6桁の数字で入力してください。", backend = "adb-pair")
        }
        runProcess(listOf(adb, "pair", hostPort.trim(), cleanCode), "adb-pair", 20)
    }

    suspend fun connectWirelessAdb(hostPort: String): ShellExecutionResult = withContext(Dispatchers.IO) {
        val adb = findAdbBinary() ?: return@withContext ShellExecutionResult(
            exitCode = 127,
            output = "adb バイナリが見つかりません。",
            backend = "adb-connect",
        )
        runProcess(listOf(adb, "connect", hostPort.trim()), "adb-connect", 15)
    }

    suspend fun runShell(
        command: String,
        adbTarget: String = "",
        timeoutSeconds: Int = 25,
    ): ShellExecutionResult = withContext(Dispatchers.IO) {
        val status = probeStatus(adbTarget)
        when (status.activeBackend) {
            AndroidControlBackend.ROOT -> runProcess(listOf("su", "-c", command), "root", timeoutSeconds)
            AndroidControlBackend.SHIZUKU_API -> runViaShizukuApi(command, timeoutSeconds)
            AndroidControlBackend.ADB_WIRELESS -> {
                val adb = findAdbBinary() ?: return@withContext ShellExecutionResult(
                    exitCode = 127,
                    output = "adb バイナリが見つかりません。",
                    backend = "android-control-unavailable",
                )
                runProcess(listOf(adb, "-s", status.adbTarget, "shell", command), "adb_wireless", timeoutSeconds)
            }
            AndroidControlBackend.SHIZUKU_RISH -> {
                val rish = findRishBinary() ?: return@withContext ShellExecutionResult(
                    exitCode = 127,
                    output = "rish が見つかりません。",
                    backend = "android-control-unavailable",
                )
                runProcess(listOf("sh", rish.absolutePath, "-c", command), "shizuku_rish", timeoutSeconds)
            }
            AndroidControlBackend.NONE -> ShellExecutionResult(
                exitCode = 126,
                output = "Android 操作権限が未設定です。${status.detail}",
                backend = "android-control-unavailable",
            )
        }
    }

    /** Executes shell command directly via official Shizuku IPC process API (no `rish` needed). */
    private fun runViaShizukuApi(command: String, timeoutSeconds: Int): ShellExecutionResult = runCatching {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
        val proc = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
        readProcessResult(proc, "shizuku-api", timeoutSeconds)
    }.getOrElse { e ->
        ShellExecutionResult(exitCode = -1, output = "Shizuku IPC error: ${e.message}", backend = "shizuku-api")
    }

    suspend fun dumpUiHierarchy(adbTarget: String = ""): ShellExecutionResult =
        runShell("uiautomator dump /dev/tty 2>/dev/null | head -c 48000", adbTarget, timeoutSeconds = 30)

    suspend fun tap(x: Int, y: Int, adbTarget: String = ""): ShellExecutionResult =
        runShell("input tap $x $y", adbTarget)

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 300, adbTarget: String = ""): ShellExecutionResult =
        runShell("input swipe $x1 $y1 $x2 $y2 ${durationMs.coerceIn(50, 5000)}", adbTarget)

    suspend fun typeText(text: String, adbTarget: String = ""): ShellExecutionResult {
        val escaped = text.replace("\\", "\\\\").replace("\"", "\\\"").replace(" ", "%s").replace("'", "\\'")
        return runShell("input text \"$escaped\"", adbTarget)
    }

    suspend fun keyevent(code: String, adbTarget: String = ""): ShellExecutionResult {
        val safe = code.trim().takeIf { it.matches(Regex("""^[A-Za-z0-9_]+$""")) }
            ?: return ShellExecutionResult(2, "Invalid keyevent code: $code", backend = "validation")
        return runShell("input keyevent $safe", adbTarget)
    }

    suspend fun launchApp(packageName: String, adbTarget: String = ""): ShellExecutionResult {
        val safe = packageName.trim().takeIf { it.matches(Regex("""^[A-Za-z0-9._]+$""")) }
            ?: return ShellExecutionResult(2, "Invalid package name: $packageName", backend = "validation")
        return runShell("monkey -p $safe -c android.intent.category.LAUNCHER 1", adbTarget)
    }

    suspend fun listApps(filter: String = "", adbTarget: String = ""): ShellExecutionResult {
        val safeFilter = filter.trim().lowercase().replace(Regex("""[^a-z0-9._-]"""), "")
        val cmd = if (safeFilter.isEmpty()) "pm list packages -3 | sort | head -n 120"
        else "pm list packages | grep -i '$safeFilter' | sort | head -n 120"
        return runShell(cmd, adbTarget)
    }

    suspend fun screenshot(outputPath: String, adbTarget: String = ""): ShellExecutionResult {
        val safePath = outputPath.trim().replace("'", "")
        return runShell("screencap -p '$safePath' && ls -lh '$safePath'", adbTarget, timeoutSeconds = 20)
    }

    suspend fun deviceState(adbTarget: String = ""): ShellExecutionResult =
        runShell(
            "dumpsys window displays | grep -E 'mCurrentFocus|init=|app=' | head -n 12; dumpsys battery | head -n 12",
            adbTarget,
        )

    private fun runProcess(cmd: List<String>, backend: String, timeoutSeconds: Int): ShellExecutionResult =
        runCatching {
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            readProcessResult(proc, backend, timeoutSeconds)
        }.getOrElse { e ->
            ShellExecutionResult(exitCode = -1, output = "Error: ${e.message}", backend = backend)
        }

    private fun readProcessResult(proc: Process, backend: String, timeoutSeconds: Int): ShellExecutionResult {
        val out = StringBuilder()
        val reader = Thread {
            runCatching {
                BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                    lines.forEach { if (out.length < 48_000) out.appendLine(it) }
                }
            }
        }.apply { isDaemon = true; start() }
        val finished = proc.waitFor(timeoutSeconds.coerceIn(5, 120).toLong(), TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            out.appendLine("[timed out after ${timeoutSeconds}s]")
        }
        reader.join(1000)
        return ShellExecutionResult(
            exitCode = if (finished) proc.exitValue() else 124,
            output = out.toString().trim(),
            timedOut = !finished,
            backend = backend,
        )
    }

    private fun isPackageInstalled(pkg: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
        true
    }.getOrDefault(false)

    private fun checkRootAvailable(): Boolean = runCatching {
        val suPaths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su")
        if (suPaths.none { File(it).exists() }) return@runCatching false
        val proc = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
        val ok = proc.waitFor(2, TimeUnit.SECONDS) && proc.exitValue() == 0
        if (!ok) proc.destroyForcibly()
        ok
    }.getOrDefault(false)

    private fun findRishBinary(): File? {
        val candidates = listOf(
            File(context.filesDir, "rish/rish"),
            File("/storage/emulated/0/Download/ExpressLlama/linux/rish"),
            File("/data/local/tmp/rish"),
        )
        return candidates.firstOrNull { it.isFile && it.canRead() }
    }

    private fun isTcpPortReachable(hostPort: String): Boolean {
        val parsed = parseHostPort(hostPort) ?: return false
        return runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(parsed.first, parsed.second), 600)
                true
            }
        }.getOrDefault(false)
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val SHIZUKU_REQUEST_CODE = 41001

        fun parseHostPort(raw: String): Pair<String, Int>? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val idx = trimmed.lastIndexOf(':')
            if (idx <= 0 || idx == trimmed.lastIndex) return null
            val host = trimmed.substring(0, idx).trim()
            val port = trimmed.substring(idx + 1).toIntOrNull() ?: return null
            if (host.isEmpty() || port !in 1..65535) return null
            return host to port
        }
    }
}
