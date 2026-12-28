/*
 * ExpressLlama Linux Engine Plugin
 * Copyright (C) 2026 DroidDeck contributors
 * Modified 2026-12-28 for ExpressLlama headless Linux agent IPC.
 *
 * Adapted from DroidDeck's LinuxRuntime.java and GuestCommand.kt
 * (https://github.com/Droid-Deck/DroidDeck).
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package io.github.tokumeiesu.expressllama.engine.linux

import android.content.Context
import android.os.Environment
import android.os.Process
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.TimeUnit

data class GuestExecResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean = false,
)

object DroidDeckGuestRunner {
    const val GUEST_PATH = "/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/usr/games"

    fun rootDir(context: Context): File = File(context.filesDir, "linuxfs")

    fun liveDir(context: Context): File = File(context.noBackupFilesDir, "guest-runtime").apply { mkdirs() }

    fun prootTempDir(context: Context): File = File(liveDir(context), "proot").apply { mkdirs() }

    fun prootBinary(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libproot.so")

    fun prootLoader(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libproot-loader.so")

    fun isProotReady(context: Context): Boolean = prootBinary(context).isFile && prootLoader(context).isFile

    fun isRootfsInstalled(context: Context): Boolean {
        val root = rootDir(context)
        return File(root, "bin/sh").exists() && File(root, "usr/bin/env").exists()
    }

    /**
     * Stages minimal /etc files and fake /proc fallbacks matching DroidDeck's LinuxRuntime.java
     * so unprivileged Ubuntu proot commands work reliably on Android 12-17.
     */
    fun prepareEnvironment(context: Context) {
        val root = rootDir(context)
        File(root, "root").mkdirs()
        File(root, "tmp").mkdirs()
        val etc = File(root, "etc").apply { mkdirs() }
        val passwd = File(etc, "passwd")
        if (!passwd.isFile) {
            passwd.writeText("root:x:0:0:root:/root:/bin/bash\nnobody:x:65534:65534:nobody:/nonexistent:/usr/sbin/nologin\n", StandardCharsets.UTF_8)
        }
        val group = File(etc, "group")
        if (!group.isFile) {
            group.writeText("root:x:0:\n", StandardCharsets.UTF_8)
        }
        val resolv = File(etc, "resolv.conf")
        if (!resolv.isFile) {
            resolv.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n", StandardCharsets.UTF_8)
        }
        val hosts = File(etc, "hosts")
        if (!hosts.isFile) {
            hosts.writeText("127.0.0.1 localhost\n::1 localhost\n", StandardCharsets.UTF_8)
        }
        File(root, "etc/droiddeck/empty").mkdirs()
        val fakeProc = File(root, "etc/droiddeck/proc").apply { mkdirs() }
        val seeded = mapOf(
            "filesystems" to "",
            "file-max" to "9223372036854775807\n",
            "overcommit_memory" to "0\n",
        )
        for ((name, value) in seeded) {
            val f = File(fakeProc, name)
            if (!f.isFile) runCatching { Files.write(f.toPath(), value.toByteArray(StandardCharsets.US_ASCII)) }
        }
    }

    /** Builds the PRoot argv mirroring DroidDeck's GuestCommand.kt + LinuxRuntime.java. */
    fun buildProotCommand(context: Context, command: String, cwd: String = "/root", fakeRoot: Boolean = true): List<String> {
        val root = rootDir(context)
        val cmd = mutableListOf(
            prootBinary(context).absolutePath,
            "--kill-on-exit",
            "--link2symlink",
        )
        val uid = Process.myUid()
        if (fakeRoot) {
            cmd += "-0"
        } else {
            cmd += listOf("-i", "$uid:$uid")
        }
        cmd += listOf("-r", root.absolutePath, "-w", cwd.ifBlank { "/root" })

        fun bind(spec: String) {
            cmd += listOf("-b", spec)
        }

        bind("/dev")
        bind("/proc")
        bind("/sys")
        bind("/dev/urandom:/dev/random")
        bind("/proc/self/fd:/dev/fd")
        bind("/proc/self/fd/0:/dev/stdin")
        bind("/proc/self/fd/1:/dev/stdout")
        bind("/proc/self/fd/2:/dev/stderr")
        bind("${File(root, "etc/droiddeck/empty").absolutePath}:/sys/fs/selinux")

        val fakeProc = File(root, "etc/droiddeck/proc")
        listOf(
            "filesystems" to "/proc/filesystems",
            "file-max" to "/proc/sys/fs/file-max",
            "overcommit_memory" to "/proc/sys/vm/overcommit_memory",
        ).forEach { (local, target) ->
            val f = File(fakeProc, local)
            if (f.isFile && !File(target).canRead()) bind("${f.absolutePath}:$target")
        }

        val shm = File(liveDir(context), "shm").apply { mkdirs() }
        bind("${shm.absolutePath}:/dev/shm")

        val ext = Environment.getExternalStorageDirectory()
        if (ext != null && ext.isDirectory) {
            bind("${ext.absolutePath}:/sdcard")
        }

        val shell = if (File(root, "bin/bash").exists()) "/bin/bash" else "/bin/sh"
        cmd += listOf(
            "/usr/bin/env", "-i",
            "HOME=/root",
            "USER=root",
            "LANG=C.UTF-8",
            "PATH=$GUEST_PATH",
            "TERM=xterm-256color",
            shell, "-lc", command,
        )
        return cmd
    }

    fun exec(context: Context, command: String, cwd: String = "/root", timeoutSeconds: Int = 90): GuestExecResult {
        if (!isProotReady(context)) {
            return GuestExecResult(127, "libproot.so / libproot-loader.so not packaged in this plugin build.")
        }
        if (!isRootfsInstalled(context)) {
            return GuestExecResult(127, "Ubuntu rootfs is not installed yet in ${rootDir(context).absolutePath}.")
        }
        prepareEnvironment(context)
        val cmd = buildProotCommand(context, command, cwd)
        return runCatching {
            val pb = ProcessBuilder(cmd).directory(rootDir(context)).redirectErrorStream(true)
            pb.environment()["PROOT_LOADER"] = prootLoader(context).absolutePath
            pb.environment()["PROOT_TMP_DIR"] = prootTempDir(context).absolutePath
            val proc = pb.start()
            val outBuf = StringBuilder()
            val reader = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                        lines.forEach { line ->
                            if (outBuf.length < 128_000) outBuf.appendLine(line)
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
            GuestExecResult(
                exitCode = if (finished) proc.exitValue() else 124,
                output = outBuf.toString().trim(),
                timedOut = !finished,
            )
        }.getOrElse { e ->
            GuestExecResult(-1, "proot launch error: ${e.message}")
        }
    }
}
