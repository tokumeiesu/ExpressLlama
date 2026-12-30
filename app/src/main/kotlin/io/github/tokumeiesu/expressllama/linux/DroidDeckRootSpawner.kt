package io.github.tokumeiesu.expressllama.linux

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Log
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeBridge
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * Verbatim port of DroidDeck's `RootSpawner.kt` (GPL-3.0-or-later):
 * runs privileged guest commands (`pkexec`, `packagekitd`, `apt`, etc.) requested by
 * `/usr/local/bin/droiddeck-root` in an isolated PRoot `-0 --link2symlink` helper process,
 * allowing the main desktop session itself to run cleanly at `-i <uid>:<uid>` (`fakeRoot = false`)
 * exactly like upstream DroidDeck.
 */
object DroidDeckRootSpawner {
    private const val TAG = "DDRootSpawner"
    private val seq = AtomicInteger()
    @Volatile private var server: LocalServerSocket? = null

    fun socketName(context: Context): String = "${context.packageName}.root"

    @Synchronized
    fun start(context: Context, bridge: LinuxRuntimeBridge) {
        if (server != null) return
        val app = context.applicationContext
        val name = socketName(app)
        val sock = try {
            LocalServerSocket(name)
        } catch (e: IOException) {
            Log.e(TAG, "cannot listen on $name", e)
            return
        }
        server = sock
        Thread({
            while (server === sock) {
                val client = try {
                    sock.accept()
                } catch (_: IOException) {
                    break
                }
                Thread({ serve(app, bridge, client) }, "dd-root-${seq.get() + 1}").apply {
                    isDaemon = true
                    start()
                }
            }
        }, "dd-root-server").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        val sock = server
        server = null
        runCatching { sock?.close() }
    }

    private fun serve(context: Context, bridge: LinuxRuntimeBridge, client: LocalSocket) {
        val id = seq.incrementAndGet()
        val received = ArrayList<FileDescriptor>()
        client.use {
            val out = DataOutputStream(client.outputStream)
            try {
                if (client.peerCredentials.uid != Process.myUid()) {
                    Log.w(TAG, "refused root for uid ${client.peerCredentials.uid}")
                    return
                }
                val input = DataInputStream(client.inputStream)
                val kind = input.readUnsignedByte()
                client.ancillaryFileDescriptors?.let { received.addAll(it) }
                val bodyLen = input.readInt()
                if (bodyLen < 0 || bodyLen > 1024 * 1024) return
                val body = ByteArray(bodyLen).also { input.readFully(it) }
                client.ancillaryFileDescriptors?.let { received.addAll(it) }
                if (kind != 'R'.code) return
                runRequest(bridge, JSONObject(String(body, Charsets.UTF_8)), received, input, out, id)
            } catch (e: Exception) {
                Log.e(TAG, "root $id failed", e)
                runCatching {
                    frame(out, 'E', (e.message ?: e.toString()).toByteArray())
                    frame(out, 'X', "1".toByteArray())
                }
            } finally {
                received.forEach { fd -> runCatching { Os.close(fd) } }
            }
        }
    }

    private class Stdio(val redirect: ProcessBuilder.Redirect?, val fd: FileDescriptor?, val dup: ParcelFileDescriptor?)

    private fun stdio(fd: FileDescriptor?, write: Boolean): Stdio {
        if (fd == null) return Stdio(null, null, null)
        val dup = try { ParcelFileDescriptor.dup(fd) } catch (_: IOException) { return Stdio(null, fd, null) }
        val path = File("/proc/self/fd/${dup.fd}")
        val opens = try {
            if (write) FileOutputStream(path, true).close() else FileInputStream(path).close()
            true
        } catch (_: IOException) {
            false
        }
        if (!opens) return Stdio(null, fd, dup)
        val redirect = if (write) ProcessBuilder.Redirect.appendTo(path) else ProcessBuilder.Redirect.from(path)
        return Stdio(redirect, fd, dup)
    }

    private fun pump(from: InputStream, to: OutputStream, name: String) =
        Thread({
            val buffer = ByteArray(16384)
            try {
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    to.write(buffer, 0, n)
                    to.flush()
                }
            } catch (_: IOException) {
            } finally {
                runCatching { to.close() }
            }
        }, name).apply {
            isDaemon = true
            start()
        }

    private fun runRequest(
        bridge: LinuxRuntimeBridge,
        request: JSONObject,
        fds: List<FileDescriptor>,
        input: DataInputStream,
        out: DataOutputStream,
        id: Int,
    ) {
        val argv = request.getJSONArray("argv").let { a -> (0 until a.length()).map { a.getString(it) } }
        if (argv.isEmpty()) throw IOException("no command")
        val cwd = request.optString("cwd", "/root").ifEmpty { "/root" }
        val guest = mutableListOf("/usr/bin/env", "-i")
        request.optJSONObject("env")?.let { e -> e.keys().forEach { k -> guest.add("$k=${e.getString(k)}") } }
        guest.addAll(argv)
        val cmd = bridge.buildRootHelperProotCommand(guestArgs = guest, cwd = cwd)
        val builder = ProcessBuilder(cmd).directory(bridge.rootfsDir())
        bridge.applyHostProotEnv(builder.environment())
        val streams = listOf(stdio(fds.getOrNull(0), false), stdio(fds.getOrNull(1), true), stdio(fds.getOrNull(2), true))
        try {
            builder.redirectInput(streams[0].redirect ?: ProcessBuilder.Redirect.PIPE)
            builder.redirectOutput(streams[1].redirect ?: ProcessBuilder.Redirect.PIPE)
            builder.redirectError(streams[2].redirect ?: ProcessBuilder.Redirect.PIPE)
            val process = builder.start()
            val pid = pidOf(process)
            Log.i(TAG, "root $id pid=$pid: ${argv.joinToString(" ")}")
            synchronized(out) { frame(out, 'P', pid.toString().toByteArray()) }
            val pumps = ArrayList<Thread>()
            if (streams[0].redirect == null) {
                val fd = streams[0].fd
                if (fd != null) pumps.add(pump(FileInputStream(fd), process.outputStream, "dd-root-$id-in"))
                else runCatching { process.outputStream.close() }
            }
            if (streams[1].redirect == null) {
                pumps.add(pump(process.inputStream, streams[1].fd?.let { FileOutputStream(it) } ?: OutputStream.nullOutputStream(), "dd-root-$id-out"))
            }
            if (streams[2].redirect == null) {
                pumps.add(pump(process.errorStream, streams[2].fd?.let { FileOutputStream(it) } ?: OutputStream.nullOutputStream(), "dd-root-$id-err"))
            }
            Thread({
                try {
                    while (true) {
                        val kind = input.readUnsignedByte()
                        val bodyLen = input.readInt()
                        if (bodyLen < 0 || bodyLen > 1024) break
                        val body = ByteArray(bodyLen).also { input.readFully(it) }
                        if (kind == 'S'.code && pid > 1) {
                            String(body).trim().toIntOrNull()?.let { signalTree(pid, it) }
                        }
                    }
                } catch (_: IOException) {
                }
                if (process.isAlive && pid > 1) {
                    signalTree(pid, OsConstants.SIGHUP)
                    Process.sendSignal(pid, OsConstants.SIGQUIT)
                }
            }, "dd-root-$id-watch").apply {
                isDaemon = true
                start()
            }
            val status = process.waitFor()
            pumps.filter { it.name.endsWith("-out") || it.name.endsWith("-err") }.forEach { it.join(2000) }
            runCatching { synchronized(out) { frame(out, 'X', status.toString().toByteArray()) } }
        } finally {
            streams.forEach { s -> runCatching { s.dup?.close() } }
        }
    }

    private fun pidOf(process: java.lang.Process): Int = runCatching {
        if (Build.VERSION.SDK_INT >= 26) {
            process.javaClass.getDeclaredField("pid").apply { isAccessible = true }.getInt(process)
        } else {
            Regex("pid=(\\d+)").find(process.toString())?.groupValues?.get(1)?.toInt() ?: -1
        }
    }.getOrDefault(-1)

    private fun signalTree(top: Int, signal: Int) {
        val parents = HashMap<Int, Int>()
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            val stat = runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@forEach
            val fields = stat.substringAfterLast(')').trim().split(' ')
            fields.getOrNull(1)?.toIntOrNull()?.let { parents[pid] = it }
        }
        val tree = HashSet<Int>()
        var grew = true
        while (grew) {
            grew = false
            for ((pid, parent) in parents) {
                if (pid !in tree && (parent == top || parent in tree)) {
                    tree.add(pid)
                    grew = true
                }
            }
        }
        tree.forEach { runCatching { Process.sendSignal(it, signal) } }
    }

    private fun frame(out: DataOutputStream, kind: Char, payload: ByteArray) {
        out.writeByte(kind.code)
        out.writeInt(payload.size)
        out.write(payload)
        out.flush()
    }
}
