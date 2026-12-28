package io.github.tokumeiesu.expressllama.core.runtime

import android.content.Context
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

const val LINUX_PLUGIN_PACKAGE = "io.github.tokumeiesu.expressllama.engine.linux"
const val LINUX_PLUGIN_AUTHORITY = "io.github.tokumeiesu.expressllama.engine.linux.bridge"

data class LinuxRuntimeStatus(
    val pluginInstalled: Boolean,
    val prootReady: Boolean,
    val rootfsInstalled: Boolean,
    val distroLabel: String = "Ubuntu 26.04 ARM64 (DroidDeck proot)",
    val statusDetail: String = "",
)

data class ShellExecutionResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean = false,
    val backend: String = "android-sh",
)

/**
 * IPC bridge to the standalone GPL-3.0 `engine-plugin-linux` companion APK
 * (which packages DroidDeck-derived PRoot/Linux runtime code separately from this Apache-2.0 app).
 * Falls back cleanly to Android `/system/bin/sh` when the Linux plugin or rootfs is not yet installed.
 */
class LinuxRuntimeBridge(private val context: Context) {
    private val bridgeUri = Uri.parse("content://$LINUX_PLUGIN_AUTHORITY")

    fun queryStatus(): LinuxRuntimeStatus {
        val installed = runCatching {
            context.packageManager.getPackageInfo(LINUX_PLUGIN_PACKAGE, 0)
            true
        }.getOrDefault(false)
        if (!installed) {
            return LinuxRuntimeStatus(
                pluginInstalled = false,
                prootReady = false,
                rootfsInstalled = false,
                statusDetail = "未導入（Android シェルで動作中）",
            )
        }
        return runCatching {
            val reply = context.contentResolver.call(bridgeUri, "status", null, null)
            LinuxRuntimeStatus(
                pluginInstalled = true,
                prootReady = reply?.getBoolean("prootReady") ?: false,
                rootfsInstalled = reply?.getBoolean("rootfsInstalled") ?: false,
                statusDetail = reply?.getString("detail").orEmpty(),
            )
        }.getOrElse { e ->
            LinuxRuntimeStatus(
                pluginInstalled = true,
                prootReady = false,
                rootfsInstalled = false,
                statusDetail = "接続エラー: ${e.message}",
            )
        }
    }

    fun triggerRootfsInstall(): String = runCatching {
        val reply = context.contentResolver.call(bridgeUri, "install_rootfs", null, null)
        reply?.getString("detail") ?: "Ubuntu rootfs の導入を開始しました"
    }.getOrElse { "Linux プラグイン未導入: ${it.message}" }

    fun launchDesktop(): String = runCatching {
        val reply = context.contentResolver.call(bridgeUri, "launch_desktop", null, null)
        reply?.getString("output") ?: "デスクトップ起動に失敗しました"
    }.getOrElse { "Linux プラグイン未導入: ${it.message}" }

    suspend fun runLinuxCommand(
        command: String,
        cwd: String = "/root",
        timeoutSeconds: Int = 90,
        allowHostFallback: Boolean = true,
        fallbackCwd: File = context.filesDir,
    ): ShellExecutionResult = withContext(Dispatchers.IO) {
        val status = queryStatus()
        if (status.pluginInstalled && status.prootReady && status.rootfsInstalled) {
            val reply = runCatching {
                val extras = Bundle().apply {
                    putString("command", command)
                    putString("cwd", cwd)
                    putInt("timeoutSeconds", timeoutSeconds.coerceIn(1, 300))
                }
                context.contentResolver.call(bridgeUri, "exec", null, extras)
            }.getOrNull()
            if (reply != null) {
                return@withContext ShellExecutionResult(
                    exitCode = reply.getInt("exitCode", -1),
                    output = reply.getString("output").orEmpty(),
                    timedOut = reply.getBoolean("timedOut", false),
                    backend = "droiddeck-linux-proot",
                )
            }
        }
        if (!allowHostFallback) {
            return@withContext ShellExecutionResult(
                exitCode = 127,
                output = "DroidDeck Linux プラグインまたは Ubuntu rootfs が未導入です。ツール設定から導入してください。(${status.statusDetail})",
                backend = "unavailable",
            )
        }
        runHostShell(command = command, cwd = fallbackCwd, timeoutSeconds = timeoutSeconds)
    }

    suspend fun runHostShell(
        command: String,
        cwd: File,
        timeoutSeconds: Int = 60,
    ): ShellExecutionResult = withContext(Dispatchers.IO) {
        cwd.mkdirs()
        runCatching {
            val pb = ProcessBuilder("/system/bin/sh", "-c", command).apply {
                directory(cwd)
                redirectErrorStream(true)
            }
            val proc = pb.start()
            val outBuf = StringBuilder()
            val reader = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                        lines.forEach { line ->
                            if (outBuf.length < 64_000) outBuf.appendLine(line)
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val finished = proc.waitFor(timeoutSeconds.coerceIn(1, 300).toLong(), TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                outBuf.appendLine("[timed out after ${timeoutSeconds}s]")
            }
            reader.join(1000)
            ShellExecutionResult(
                exitCode = if (finished) proc.exitValue() else 124,
                output = outBuf.toString().trim(),
                timedOut = !finished,
                backend = "android-sh",
            )
        }.getOrElse { e ->
            ShellExecutionResult(exitCode = -1, output = "Shell error: ${e.message}", backend = "android-sh")
        }
    }
}
