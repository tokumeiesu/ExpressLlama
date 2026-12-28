package io.github.tokumeiesu.expressllama.core.runtime

import android.content.Context
import android.os.Build
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

data class LinuxRuntimeStatus(
    val pluginInstalled: Boolean,
    val prootReady: Boolean,
    val rootfsInstalled: Boolean,
    val waylandReady: Boolean = false,
    val desktopInstalled: Boolean = false,
    val distroLabel: String = "Ubuntu 26.04 LTS ARM64 (DroidDeck 内蔵)",
    val statusDetail: String = "",
    val installedVersion: String? = null,
)

data class ShellExecutionResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean = false,
    val backend: String = "android-sh",
)

/**
 * In-process embedded DroidDeck Linux runtime (GPL-3.0-or-later).
 * Executes the bundled `libproot.so` / `libproot-loader.so` directly from this app's
 * `nativeLibraryDir` without requiring any separate companion APK or IPC bridge.
 */
class LinuxRuntimeBridge(private val context: Context) {

    fun rootfsDir(): File = File(context.filesDir, "linuxfs")

    fun guestRuntimeDir(): File = File(context.noBackupFilesDir, "guest-runtime").apply { mkdirs() }

    fun prootTmpDir(): File = File(guestRuntimeDir(), "proot").apply { mkdirs() }

    fun prootBinary(): File = File(context.applicationInfo.nativeLibraryDir, "libproot.so")

    fun prootLoaderBinary(): File = File(context.applicationInfo.nativeLibraryDir, "libproot-loader.so")

    fun waylandLib(): File = File(context.applicationInfo.nativeLibraryDir, "libdroiddeckwayland.so")

    fun queryStatus(): LinuxRuntimeStatus {
        val prootOk = prootBinary().isFile && prootLoaderBinary().isFile
        val waylandOk = waylandLib().isFile
        val root = rootfsDir()
        val hasShell = File(root, "bin/sh").exists() || File(root, "usr/bin/bash").exists()
        val hasDesktop = File(root, "usr/share/droiddeck/desktop/files.tsv.gz").isFile ||
            File(root, "usr/local/bin/droiddeck-session").isFile ||
            File(root, "usr/bin/kwin_wayland").isFile ||
            File(root, "usr/bin/gamescope").isFile ||
            File(root, "usr/bin/startxfce4").isFile
        val version = File(root, ".version").takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
        val detail = when {
            !prootOk -> "ネイティブ PRoot 未組込（CI ビルドで自動内蔵）"
            !hasShell -> "PRoot・Wayland 内蔵済（Ubuntu ルート未導入）"
            hasDesktop -> "準備完了 (${version ?: "Ubuntu 26.04"}) · デスクトップ利用可"
            else -> "Ubuntu 準備完了 (${version ?: "base"}) · デスクトップ未導入"
        }
        return LinuxRuntimeStatus(
            pluginInstalled = prootOk || waylandOk,
            prootReady = prootOk,
            rootfsInstalled = hasShell,
            waylandReady = waylandOk,
            desktopInstalled = hasDesktop,
            statusDetail = detail,
            installedVersion = version,
        )
    }

    fun isSoftwareCompositorForced(): Boolean {
        val marker = File(rootfsDir(), "usr/share/droiddeck/kwin-compositor")
        return marker.isFile && runCatching { marker.readText().trim() == "software" }.getOrDefault(false)
    }

    fun setSoftwareCompositorForced(enabled: Boolean): Boolean = runCatching {
        val marker = File(rootfsDir(), "usr/share/droiddeck/kwin-compositor")
        marker.parentFile?.mkdirs()
        marker.writeText(if (enabled) "software\n" else "opengl\n")
        true
    }.getOrDefault(false)

    fun buildProotCommand(
        guestArgs: List<String>,
        cwd: String = "/root",
        fakeRoot: Boolean = true,
        includeDesktopBinds: Boolean = false,
    ): List<String> {
        val root = rootfsDir()
        val rt = guestRuntimeDir()
        return buildList {
            add(prootBinary().absolutePath)
            add("--kill-on-exit")
            add("--kernel-release=6.8.0-expressllama")
            if (fakeRoot) {
                add("-0")
                add("--link2symlink")
            }
            add("-r"); add(root.absolutePath)
            add("-w"); add(cwd)
            add("-b"); add("/dev")
            add("-b"); add("/proc")
            add("-b"); add("/sys")
            add("-b"); add("/dev/urandom:/dev/random")
            add("-b"); add("/proc/self/fd:/dev/fd")
            add("-b"); add("${rt.absolutePath}:/run/droiddeck")
            if (File("/system/fonts").isDirectory) {
                add("-b"); add("/system/fonts:/usr/local/share/fonts/android")
            }
            if (File("/storage/emulated/0").isDirectory) {
                add("-b"); add("/storage/emulated/0:/sdcard")
            }
            if (includeDesktopBinds) {
                val emptyDir = File(root, "etc/droiddeck/empty").apply { mkdirs() }
                add("-b"); add("${emptyDir.absolutePath}:/sys/fs/selinux")
                val tmpDir = File(root, "tmp").apply { mkdirs() }
                add("-b"); add("${tmpDir.absolutePath}:/dev/shm")
            }
            addAll(guestArgs)
        }
    }

    fun applyGuestEnv(env: MutableMap<String, String>, waylandDisplay: String = "wayland-0") {
        env["PROOT_LOADER"] = prootLoaderBinary().absolutePath
        env["PROOT_TMP_DIR"] = prootTmpDir().absolutePath
        env["HOME"] = "/root"
        env["USER"] = "root"
        env["TERM"] = "xterm-256color"
        env["LANG"] = "C.UTF-8"
        env["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/usr/games"
        env["XDG_RUNTIME_DIR"] = "/run/droiddeck"
        env["WAYLAND_DISPLAY"] = waylandDisplay
        env["XDG_SESSION_TYPE"] = "wayland"
        env["QT_QPA_PLATFORM"] = "wayland"
        env["GDK_BACKEND"] = "wayland,x11"
        env["SDL_VIDEODRIVER"] = "wayland"
        env["MOZ_ENABLE_WAYLAND"] = "1"
        env["DISPLAY"] = ":0"
        env["PULSE_SERVER"] = "unix:/run/droiddeck/pulse/native"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { Os.chmod(guestRuntimeDir().absolutePath, 0b111_000_000) }
        }
    }

    fun resolveDesktopStartCommand(): List<String> {
        val root = rootfsDir()
        return when {
            File(root, "usr/local/bin/droiddeck-session").isFile ->
                listOf("/usr/bin/env", "bash", "/usr/local/bin/droiddeck-session", "desktop")
            File(root, "usr/bin/startplasma-wayland").isFile ->
                listOf("/usr/bin/env", "dbus-run-session", "startplasma-wayland")
            File(root, "usr/bin/kwin_wayland").isFile ->
                listOf("/usr/bin/env", "dbus-run-session", "kwin_wayland", "--xwayland", "konsole")
            File(root, "usr/bin/labwc").isFile ->
                listOf("/usr/bin/env", "dbus-run-session", "labwc")
            File(root, "usr/bin/weston").isFile ->
                listOf("/usr/bin/env", "weston", "--backend=wayland-backend.so")
            else ->
                listOf("/bin/sh", "-c", "echo 'デスクトップ環境がまだ導入されていません。アプリ導入タブからデスクトップまたは GUI アプリをインストールしてください。' && sleep 3")
        }
    }

    fun startDesktopProcess(onLog: (String) -> Unit = {}): Process? {
        val status = queryStatus()
        if (!status.prootReady || !status.rootfsInstalled) return null
        val root = rootfsDir()
        File(root, "etc/resolv.conf").apply {
            parentFile?.mkdirs()
            if (!exists() || length() == 0L) {
                runCatching { writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n") }
            }
        }
        val cmd = buildProotCommand(
            guestArgs = resolveDesktopStartCommand(),
            cwd = "/root",
            fakeRoot = true,
            includeDesktopBinds = true,
        )
        val pb = ProcessBuilder(cmd).apply { redirectErrorStream(true) }
        applyGuestEnv(pb.environment())
        return runCatching {
            val proc = pb.start()
            Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                        lines.forEach { onLog(it) }
                    }
                }
            }.apply { isDaemon = true; start() }
            proc
        }.getOrNull()
    }

    suspend fun runLinuxCommand(
        command: String,
        cwd: String = "/root",
        timeoutSeconds: Int = 90,
        allowHostFallback: Boolean = true,
        fallbackCwd: File = context.filesDir,
    ): ShellExecutionResult = withContext(Dispatchers.IO) {
        val status = queryStatus()
        if (status.prootReady && status.rootfsInstalled) {
            val shell = if (File(rootfsDir(), "usr/bin/bash").exists()) "/usr/bin/bash" else "/bin/sh"
            val cmd = buildProotCommand(
                guestArgs = listOf(shell, "-c", command),
                cwd = cwd,
                fakeRoot = true,
            )
            return@withContext runCatching {
                val pb = ProcessBuilder(cmd).apply { redirectErrorStream(true) }
                applyGuestEnv(pb.environment())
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
                    backend = "droiddeck-linux-embedded",
                )
            }.getOrElse { e ->
                ShellExecutionResult(exitCode = -1, output = "PRoot error: ${e.message}", backend = "droiddeck-linux-embedded")
            }
        }
        if (!allowHostFallback) {
            return@withContext ShellExecutionResult(
                exitCode = 127,
                output = "内蔵 Linux 環境（Ubuntu ルート）が未導入です。サイドバーの「Linux」から自動導入してください。(${status.statusDetail})",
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
