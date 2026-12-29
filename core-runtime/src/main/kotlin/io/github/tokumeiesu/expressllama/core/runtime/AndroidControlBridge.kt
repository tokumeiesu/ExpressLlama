package io.github.tokumeiesu.expressllama.core.runtime

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

enum class AndroidControlBackend {
    NONE,
    ROOT,
    ADB_WIRELESS,
    SHIZUKU,
}

data class AndroidControlStatus(
    val rootAvailable: Boolean,
    val shizukuInstalled: Boolean,
    val shizukuReady: Boolean,
    val adbBinaryAvailable: Boolean,
    val adbTarget: String,
    val adbConnected: Boolean,
    val activeBackend: AndroidControlBackend,
    val detail: String,
)

/**
 * ARTEMIS + Shizuku-equivalent standalone Android control bridge.
 * Strictly honors Android security boundaries: works ONLY via user-granted Root (`su`),
 * installed/activated Shizuku (`moe.shizuku.privileged.api`), or user-paired Wireless Debugging ADB
 * (`adb connect 127.0.0.1:<port>`). Never attempts silent privilege escalation.
 */
class AndroidControlBridge(private val context: Context) {

    fun probeStatus(adbTarget: String = ""): AndroidControlStatus {
        val rootOk = checkRootAvailable()
        val shizukuInstalled = isPackageInstalled(SHIZUKU_PACKAGE)
        val rishFile = findRishBinary()
        val shizukuReady = shizukuInstalled && rishFile != null
        val adbBin = findAdbBinary()
        val cleanTarget = adbTarget.trim()
        val adbConnected = cleanTarget.isNotEmpty() && adbBin != null && isTcpPortReachable(cleanTarget)

        val backend = when {
            rootOk -> AndroidControlBackend.ROOT
            adbConnected -> AndroidControlBackend.ADB_WIRELESS
            shizukuReady -> AndroidControlBackend.SHIZUKU
            else -> AndroidControlBackend.NONE
        }
        val detail = when (backend) {
            AndroidControlBackend.ROOT -> "Root (su) が利用可能です"
            AndroidControlBackend.ADB_WIRELESS -> "ワイヤレスデバッグ ADB ($cleanTarget) 接続可能"
            AndroidControlBackend.SHIZUKU -> "Shizuku + rish が利用可能です"
            AndroidControlBackend.NONE -> buildString {
                if (shizukuInstalled && rishFile == null) {
                    append("Shizuku はインストール済みですが rish が未配置です。")
                } else if (cleanTarget.isNotEmpty() && adbBin == null) {
                    append("端末内に adb バイナリが見つかりません（Linux/Termux 内導入または Shizuku を利用してください）。")
                } else {
                    append("ワイヤレスデバッグ（ADB）・Shizuku・Root のいずれかを設定してください。")
                }
            }
        }
        return AndroidControlStatus(
            rootAvailable = rootOk,
            shizukuInstalled = shizukuInstalled,
            shizukuReady = shizukuReady,
            adbBinaryAvailable = adbBin != null,
            adbTarget = cleanTarget,
            adbConnected = adbConnected,
            activeBackend = backend,
            detail = detail,
        )
    }

    suspend fun runShell(
        command: String,
        adbTarget: String = "",
        timeoutSeconds: Int = 25,
    ): ShellExecutionResult = withContext(Dispatchers.IO) {
        val status = probeStatus(adbTarget)
        val execCmd: List<String> = when (status.activeBackend) {
            AndroidControlBackend.ROOT -> listOf("su", "-c", command)
            AndroidControlBackend.ADB_WIRELESS -> {
                val adb = findAdbBinary() ?: return@withContext ShellExecutionResult(
                    exitCode = 127,
                    output = "adb バイナリが見つかりません。",
                    backend = "android-control-unavailable",
                )
                listOf(adb, "-s", status.adbTarget, "shell", command)
            }
            AndroidControlBackend.SHIZUKU -> {
                val rish = findRishBinary() ?: return@withContext ShellExecutionResult(
                    exitCode = 127,
                    output = "rish が見つかりません。",
                    backend = "android-control-unavailable",
                )
                listOf("sh", rish.absolutePath, "-c", command)
            }
            AndroidControlBackend.NONE -> return@withContext ShellExecutionResult(
                exitCode = 126,
                output = "Android 操作権限が未設定です。${status.detail}\n設定画面の「Android 操作セットアップ」からワイヤレスデバッグまたは Shizuku/Root を有効化してください。",
                backend = "android-control-unavailable",
            )
        }
        runProcess(execCmd, status.activeBackend.name.lowercase(), timeoutSeconds)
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
            ShellExecutionResult(
                exitCode = if (finished) proc.exitValue() else 124,
                output = out.toString().trim(),
                timedOut = !finished,
                backend = backend,
            )
        }.getOrElse { e ->
            ShellExecutionResult(exitCode = -1, output = "Error: ${e.message}", backend = backend)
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

    private fun findAdbBinary(): String? {
        val candidates = listOf(
            File(context.applicationInfo.nativeLibraryDir, "libadb.so").absolutePath,
            File(context.filesDir, "linuxfs/usr/bin/adb").absolutePath,
            "/system/bin/adb",
            "/data/data/com.termux/files/usr/bin/adb",
        )
        return candidates.firstOrNull { File(it).let { f -> f.isFile && f.canExecute() } }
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
