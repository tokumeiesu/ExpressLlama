package io.github.tokumeiesu.expressllama.linux

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import android.system.Os
import android.util.Base64
import android.util.Log
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeBridge
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicInteger

/**
 * Port of DroidDeck's `BwrapSpawner` (GPL-3.0-or-later):
 * enables Flatpak / KDE Discover sandboxing inside PRoot on Android where user namespaces are
 * unavailable, by serving `\0<packageName>.bwrap` requests and launching isolated PRoot helpers.
 */
object BwrapSpawner {
    private const val TAG = "BwrapSpawner"
    private val seq = AtomicInteger()
    @Volatile private var server: LocalServerSocket? = null

    fun socketName(context: Context): String = "${context.packageName}.bwrap"

    @Synchronized
    fun start(context: Context, bridge: LinuxRuntimeBridge) {
        if (server != null) return
        val app = context.applicationContext
        val name = socketName(app)
        val socket = try {
            LocalServerSocket(name)
        } catch (e: IOException) {
            Log.e(TAG, "Cannot listen on $name", e)
            return
        }
        server = socket
        runCatching {
            val sockFile = File(bridge.rootfsDir(), "etc/droiddeck/bwrap-socket")
            sockFile.parentFile?.mkdirs()
            sockFile.writeText(name)
        }
        val bwrapRoot = File(app.cacheDir, "bwrap")
        runCatching { bwrapRoot.deleteRecursively() }
        Thread({
            while (true) {
                val client = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                Thread({ serve(app, bridge, client) }, "bwrap-${seq.get() + 1}").apply {
                    isDaemon = true
                    start()
                }
            }
        }, "bwrap-server").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    private data class Bind(val host: String, val guest: String) {
        val spec: String get() = if (host == guest) host else "$host:$guest"
    }

    private fun under(path: String, dir: String): Boolean =
        dir == "/" || path == dir || path.startsWith(if (dir.endsWith("/")) dir else "$dir/")

    private fun hostPath(sessionBinds: List<Bind>, rootfs: String, guest: String): String {
        val best = sessionBinds.filter { under(guest, it.guest) }.maxByOrNull { it.guest.length }
            ?: return rootfs.trimEnd('/') + guest
        val rest = guest.substring(best.guest.length).trimStart('/')
        return if (rest.isEmpty()) best.host else best.host.trimEnd('/') + "/" + rest
    }

    private fun bindsFor(sessionBinds: List<Bind>, rootfs: String, src: String, dest: String): List<Bind> {
        val out = ArrayList<Bind>()
        out.add(Bind(hostPath(sessionBinds, rootfs, src), dest))
        for (b in sessionBinds.sortedBy { it.guest.length }) {
            if (b.guest != src && under(b.guest, src)) {
                out.add(Bind(b.host, dest.trimEnd('/') + "/" + b.guest.substring(src.length).trimStart('/')))
            }
        }
        return out
    }

    private fun inRoot(root: File, guestPath: String): File =
        File(root, guestPath.trimStart('/'))

    private fun serve(context: Context, bridge: LinuxRuntimeBridge, client: LocalSocket) {
        val id = seq.incrementAndGet()
        val dir = File(context.cacheDir, "bwrap/$id")
        client.use {
            val out = DataOutputStream(client.outputStream)
            try {
                if (client.peerCredentials.uid != Process.myUid()) return
                val input = DataInputStream(client.inputStream)
                val kind = input.readUnsignedByte()
                val size = input.readInt()
                if (size < 0 || size > 32 * 1024 * 1024) return
                val body = ByteArray(size).also { input.readFully(it) }
                if (kind != 'R'.code) return
                val request = JSONObject(String(body, Charsets.UTF_8))
                runSandbox(context, bridge, request, dir, out)
            } catch (e: Exception) {
                Log.w(TAG, "Sandbox $id failed", e)
                runCatching {
                    frame(out, 'E', (e.message ?: e.toString()).toByteArray())
                    frame(out, 'X', "1".toByteArray())
                }
            } finally {
                runCatching { dir.deleteRecursively() }
            }
        }
    }

    private fun runSandbox(
        context: Context,
        bridge: LinuxRuntimeBridge,
        request: JSONObject,
        dir: File,
        out: DataOutputStream,
    ) {
        val rootfs = bridge.rootfsDir().absolutePath
        val rt = bridge.guestRuntimeDir().absolutePath
        val shared = bridge.sharedLinuxDir().absolutePath
        val sessionBinds = buildList {
            val fromDesktop = bridge.desktopBindsForSandbox()
            if (fromDesktop.isNotEmpty()) {
                fromDesktop.forEach { spec ->
                    val parts = spec.split(':', limit = 2)
                    if (parts.size == 2) add(Bind(parts[0], parts[1]))
                    else add(Bind(spec, spec))
                }
            } else {
                add(Bind("/dev", "/dev"))
                add(Bind("/proc", "/proc"))
                add(Bind("/sys", "/sys"))
                add(Bind(rt, "/run/droiddeck"))
                add(Bind(File(rt, "shm").path, "/dev/shm"))
                add(Bind(context.filesDir.absolutePath, context.filesDir.absolutePath))
                add(Bind(context.cacheDir.absolutePath, context.cacheDir.absolutePath))
                add(Bind(shared, "/root/Shared"))
                add(Bind(shared, "/root/Downloads"))
                if (File("/system/fonts").isDirectory) {
                    add(Bind("/system/fonts", "/usr/local/share/fonts/android"))
                }
                if (File("/storage/emulated/0").isDirectory) {
                    add(Bind("/storage/emulated/0", "/storage/emulated/0"))
                    add(Bind("/storage/emulated/0", "/sdcard"))
                }
            }
        }
        val root = File(dir, "root").apply { mkdirs() }
        val binds = ArrayList<Bind>()
        var scratch = 0
        fun addBind(b: Bind) {
            binds.removeAll { it.guest == b.guest }
            binds.add(b)
        }
        fun covering(dest: String) = binds.filter { under(dest, it.guest) }.maxByOrNull { it.guest.length }
        fun newScratch() = File(dir, "x${scratch++}")
        fun writable(dest: String): File? {
            val cover = covering(dest) ?: return inRoot(root, dest)
            if (!under(cover.host, dir.path)) return null
            return inRoot(File(cover.host), dest.substring(cover.guest.length))
        }

        val ops = request.getJSONArray("ops")
        for (i in 0 until ops.length()) {
            val op = ops.getJSONObject(i)
            val dest = op.optString("dest")
            when (op.getString("t")) {
                "bind" -> {
                    val src = op.getString("src")
                    val all = bindsFor(sessionBinds, rootfs, src, dest)
                    if (!File(all.first().host).exists()) continue
                    all.forEach { addBind(it) }
                }
                "proc" -> bindsFor(sessionBinds, rootfs, "/proc", dest).forEach { addBind(it) }
                "dev" -> bindsFor(sessionBinds, rootfs, "/dev", dest).forEach { addBind(it) }
                "dir" -> {
                    val perms = op.optInt("perms", 0x1ed)
                    val here = writable(dest)
                    when {
                        op.optBoolean("empty") && covering(dest) != null ->
                            addBind(Bind(newScratch().apply { mkdirs(); runCatching { Os.chmod(path, perms) } }.path, dest))
                        here != null && (here.isDirectory || here.mkdirs()) -> runCatching { Os.chmod(here.path, perms) }
                        else -> addBind(Bind(newScratch().apply { mkdirs(); runCatching { Os.chmod(path, perms) } }.path, dest))
                    }
                }
                "file" -> {
                    val data = Base64.decode(op.getString("data"), Base64.DEFAULT)
                    val here = writable(dest)
                    val f = if (here != null && here.parentFile?.let { it.isDirectory || it.mkdirs() } == true) here
                    else newScratch().also { addBind(Bind(it.path, dest)) }
                    f.writeBytes(data)
                    runCatching { Os.chmod(f.path, op.optInt("perms", 0x1b6)) }
                }
                "symlink" -> {
                    val target = op.getString("target")
                    val link = writable(dest)
                    if (link != null) {
                        link.parentFile?.mkdirs()
                        if (!Files.isSymbolicLink(link.toPath()) && !link.exists()) {
                            runCatching { Files.createSymbolicLink(link.toPath(), Paths.get(target)) }
                        }
                    }
                }
            }
        }

        val argv = request.getJSONArray("argv").let { a -> (0 until a.length()).map { a.getString(it) } }
        val env = LinkedHashMap<String, String>()
        request.optJSONObject("env")?.let { e -> e.keys().forEach { k -> env[k] = e.getString(k) } }
        // Disable nested browser sandboxes and unstable GPU/GEGL/OpenMP paths inside PRoot Flatpak apps.
        env["MOZ_DISABLE_CONTENT_SANDBOX"] = "1"
        env["MOZ_DISABLE_GMP_SANDBOX"] = "1"
        env["MOZ_DISABLE_RDD_SANDBOX"] = "1"
        env["MOZ_DISABLE_SOCKET_PROCESS_SANDBOX"] = "1"
        env["MOZ_DISABLE_UTILITY_SANDBOX"] = "1"
        env["MOZ_SHM_NO_SEALS"] = "1"
        env["ZYPAK_ZYGOTE_STRATEGY_SPAWN"] = "0"
        env.putIfAbsent("GEGL_USE_OPENCL", "no")
        env.putIfAbsent("GEGL_THREADS", "2")
        env.putIfAbsent("GSK_RENDERER", "cairo")
        env.putIfAbsent("GDK_GL", "disable")
        env.putIfAbsent("GDK_DISABLE", "vulkan")
        env.putIfAbsent("NO_AT_BRIDGE", "1")
        env.putIfAbsent("QT_X11_NO_MITSHM", "1")
        env.putIfAbsent("OMP_WAIT_POLICY", "PASSIVE")
        env.putIfAbsent("GLIBC_TUNABLES", "glibc.pthread.rseq=0:glibc.malloc.top_pad=16777216")
        env.putIfAbsent("PULSE_SERVER", "unix:${File(context.filesDir, "pulseaudio/PS0").absolutePath}")
        val cwd = request.optString("cwd", "/").ifEmpty { "/" }

        val cmd = mutableListOf<String>()
        cmd.add(bridge.prootBinary().absolutePath)
        cmd.add("--kill-on-exit")
        cmd.add("-0")
        cmd.add("--link2symlink")
        cmd.add("-r"); cmd.add(root.absolutePath)
        cmd.add("-w"); cmd.add(cwd)
        binds.forEach { b -> cmd.add("-b"); cmd.add(b.spec) }
        cmd.add("/usr/bin/env"); cmd.add("-i")
        env.forEach { (k, v) -> cmd.add("$k=$v") }
        cmd.addAll(argv)

        val pb = ProcessBuilder(cmd)
        bridge.applyHostProotEnv(pb.environment())
        val proc = pb.start()
        frame(out, 'P', ByteArray(0))
        val errThread = Thread {
            runCatching {
                val buf = ByteArray(4096)
                while (true) {
                    val n = proc.errorStream.read(buf)
                    if (n <= 0) break
                    frame(out, 'E', buf.copyOf(n))
                }
            }
        }.apply { isDaemon = true; start() }
        runCatching {
            val buf = ByteArray(8192)
            while (true) {
                val n = proc.inputStream.read(buf)
                if (n <= 0) break
                frame(out, 'O', buf.copyOf(n))
            }
        }
        val code = proc.waitFor()
        errThread.join(1000)
        frame(out, 'X', code.toString().toByteArray())
    }

    private fun frame(out: DataOutputStream, kind: Char, payload: ByteArray) {
        synchronized(out) {
            out.writeByte(kind.code)
            out.writeInt(payload.size)
            if (payload.isNotEmpty()) out.write(payload)
            out.flush()
        }
    }
}
