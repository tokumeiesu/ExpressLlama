package io.github.tokumeiesu.expressllama.linux

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Base64
import android.util.Log
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeBridge
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Faithful port of DroidDeck's `BwrapSpawner.kt` (GPL-3.0-or-later):
 * enables Flatpak / KDE Discover sandboxing inside PRoot on Android by serving
 * `\0<packageName>.bwrap` requests, mapping GPU Turnip/Zink ICDs into `/run/droiddeck-gpu`,
 * stripping incompatible rootfs PipeWire/LD_PRELOAD overrides, shimming Electron/Chromium
 * `zypak-wrapper`, handling symlinks across read-only binds, and guarding `env` absence.
 */
object BwrapSpawner {
    private const val TAG = "BwrapSpawner"
    private const val GPU_DIR = "/run/droiddeck-gpu"
    private const val GL_ICD_DIR = "/usr/lib/aarch64-linux-gnu/GL/vulkan/icd.d"
    private const val NET_LINK = "etc/droiddeck-net"
    private val ROOTFS_PIPEWIRE = listOf("PIPEWIRE_MODULE_DIR", "SPA_PLUGIN_DIR", "PIPEWIRE_CONFIG_DIR")
    private val SDL_AUDIO_DRIVER_KEYS = listOf("SDL_AUDIODRIVER", "SDL_AUDIO_DRIVER")
    private val LIB_DIRS = listOf("usr/lib/aarch64-linux-gnu", "usr/lib")
    private val GPU_LIBS = listOf("libdisplay-info.so.3", "libdisplay-info.so.2", "libSPIRV-Tools.so", "libSPIRV-Tools-opt.so")
    private const val ZYPAK_SHIM =
        "#!/bin/sh\nprogram=\$1\nshift\nif [ -n \"\${ELECTRON_RUN_AS_NODE:-}\" ]; then\n  exec \"\$program\" \"\$@\"\nfi\nexec \"\$program\" --no-sandbox \"\$@\"\n"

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
        val bwrapRoot = File(bridge.guestRuntimeDir(), "bwrap")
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

    internal data class Bind(val host: String, val guest: String) {
        val spec: String get() = if (host == guest) host else "$host:$guest"

        companion object {
            fun parse(spec: String): Bind {
                val colon = spec.indexOf(':')
                return if (colon < 0) Bind(spec, spec) else Bind(spec.substring(0, colon), spec.substring(colon + 1))
            }
        }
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

    private fun withKernelPaths(sessionBinds: List<Bind>): List<Bind> =
        sessionBinds + sessionBinds.filter { it.host == it.guest }.mapNotNull { bind ->
            runCatching { File(bind.host).canonicalPath }.getOrNull()
                ?.takeIf { it != bind.guest && sessionBinds.none { other -> other.guest == it } }
                ?.let { Bind(bind.host, it) }
        }

    private fun inRoot(root: File, guestPath: String): File? {
        var f = root
        for (part in guestPath.split('/').filter { it.isNotEmpty() }) {
            if (part == "..") return null
            f = File(f, part)
            if (Files.isSymbolicLink(f.toPath())) return null
        }
        return f
    }

    private fun normalize(path: String): String {
        val out = ArrayList<String>()
        for (part in path.split('/')) when (part) {
            "", "." -> Unit
            ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
            else -> out.add(part)
        }
        return "/" + out.joinToString("/")
    }

    private fun runtimeLib(rootfs: String, name: String): File? =
        LIB_DIRS.map { File(rootfs, "$it/$name") }.firstOrNull { it.exists() }

    private fun chmod(f: File, mode: Int) {
        runCatching { Os.chmod(f.path, mode) }
    }

    private fun withoutRootfsSettings(env: MutableMap<String, String>, rootfs: String) {
        env.keys.removeAll { it.startsWith("DDNATV_") && it != "DDNATV_USER" }
        for (key in ROOTFS_PIPEWIRE) {
            if (env[key]?.startsWith("/usr/local/lib/droiddeck-pipewire") == true) env.remove(key)
        }
        if (env["SDL_VIDEODRIVER"] == "x11" && env["DISPLAY"].isNullOrEmpty() && !env["WAYLAND_DISPLAY"].isNullOrEmpty()) {
            env.remove("SDL_VIDEODRIVER")
        }
        env["LD_PRELOAD"]?.let { preload ->
            val kept = preload.split(':').filter { it.isNotEmpty() && it != rootfs && !it.startsWith("$rootfs/") }
            if (kept.isEmpty()) env.remove("LD_PRELOAD") else env["LD_PRELOAD"] = kept.joinToString(":")
        }
    }

    private fun sdlAudioOnPulse(env: MutableMap<String, String>) {
        if (env["PULSE_SERVER"].isNullOrEmpty()) return
        for (key in SDL_AUDIO_DRIVER_KEYS) {
            val drivers = env[key]?.split(',')?.map { it.trim() } ?: continue
            if (drivers.none { it.equals("pipewire", true) } || drivers.any { it.equals("pulseaudio", true) }) continue
            env[key] = drivers.map { if (it.equals("pipewire", true)) "pulseaudio" else it }.joinToString(",")
        }
    }

    private fun icdDir(root: File, icd: File): Bind {
        val dir = File(root.parentFile, "icd.d").apply { mkdirs() }
        icd.copyTo(File(dir, icd.name), overwrite = true)
        return Bind(dir.path, GL_ICD_DIR)
    }

    private fun gpu(rootfs: String, root: File, env: MutableMap<String, String>, glIcd: Boolean): List<Bind>? {
        val kgslAvailable = File("/dev/kgsl-3d0").exists()
        val driver = runtimeLib(rootfs, "libvulkan_freedreno.so")
        if (driver == null || !kgslAvailable) {
            if (!kgslAvailable &&
                !env.containsKey("VK_ICD_FILENAMES") &&
                !env.containsKey("VK_DRIVER_FILES") &&
                !env.containsKey("MESA_LOADER_DRIVER_OVERRIDE") &&
                !env.containsKey("GALLIUM_DRIVER") &&
                !env.containsKey("LIBGL_ALWAYS_SOFTWARE")
            ) {
                env["LIBGL_ALWAYS_SOFTWARE"] = "1"
            }
            return null
        }
        if (env.containsKey("VK_ICD_FILENAMES") || env.containsKey("VK_DRIVER_FILES")) return null
        if (env["LIBGL_ALWAYS_SOFTWARE"] == "1" && env["GAMESCOPE_WAYLAND_DISPLAY"] == null) return null
        val binds = arrayListOf(Bind(driver.canonicalPath, "$GPU_DIR/libvulkan_freedreno.so"))
        for (name in GPU_LIBS) {
            val f = runtimeLib(rootfs, name) ?: continue
            binds.add(Bind(f.canonicalPath, "$GPU_DIR/$name"))
        }
        val icd = File(root.parentFile, "freedreno_icd.json")
        icd.writeText("{\"file_format_version\": \"1.0.0\", \"ICD\": {\"library_path\": \"$GPU_DIR/libvulkan_freedreno.so\", \"api_version\": \"1.4.0\"}}\n")
        binds.add(Bind(icd.path, "$GPU_DIR/freedreno_icd.json"))
        if (glIcd) binds.add(icdDir(root, icd))
        env["VK_DRIVER_FILES"] = "$GPU_DIR/freedreno_icd.json"
        env["VK_ICD_FILENAMES"] = "$GPU_DIR/freedreno_icd.json"
        if (!env.containsKey("MESA_LOADER_DRIVER_OVERRIDE") && !env.containsKey("GALLIUM_DRIVER")) {
            env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            env["GALLIUM_DRIVER"] = "zink"
        }
        env["LD_LIBRARY_PATH"] = listOf(env["LD_LIBRARY_PATH"], GPU_DIR).filter { !it.isNullOrEmpty() }.joinToString(":")
        return binds
    }

    private fun zypakShims(binds: List<Bind>, root: File, dir: File): List<Bind> {
        val wrappers = listOf("/app/bin/zypak-wrapper.sh", "/app/bin/zypak-wrapper").filter { guest ->
            val host = File(hostPath(binds, root.path, guest)).toPath()
            Files.isRegularFile(host, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(host)
        }
        if (wrappers.isEmpty()) return emptyList()
        val shim = File(dir, "zypak-wrapper")
        shim.writeText(ZYPAK_SHIM)
        chmod(shim, 0x1ed)
        return wrappers.map { Bind(shim.path, it) }
    }

    private fun genericCpuinfo(bridge: LinuxRuntimeBridge): File? = runCatching {
        val rt = bridge.guestRuntimeDir()
        val out = File(rt, "cpuinfo-generic")
        val text = File("/proc/cpuinfo").readLines()
            .filterNot {
                it.startsWith("CPU implementer") ||
                    it.startsWith("CPU part") ||
                    it.startsWith("CPU variant") ||
                    it.startsWith("CPU revision")
            }
            .joinToString("\n", postfix = "\n")
        if (!out.isFile || out.readText() != text) {
            val staged = File.createTempFile("cpuinfo", null, rt)
            staged.writeText(text)
            if (!staged.renameTo(out)) staged.delete()
        }
        out
    }.onFailure { Log.w(TAG, "cpuinfo", it) }.getOrNull()

    private fun browserSandboxes(env: MutableMap<String, String>) {
        env.putIfAbsent("ZYPAK_ZYGOTE_STRATEGY_SPAWN", "0")
        env.putIfAbsent("QTWEBENGINE_DISABLE_SANDBOX", "1")
        if (env.containsKey("DISPLAY") && env["WAYLAND_DISPLAY"].isNullOrEmpty()) env["XDG_SESSION_TYPE"] = "x11"
        for (name in listOf(
            "MOZ_DISABLE_CONTENT_SANDBOX",
            "MOZ_DISABLE_GMP_SANDBOX",
            "MOZ_DISABLE_RDD_SANDBOX",
            "MOZ_DISABLE_SOCKET_PROCESS_SANDBOX",
            "MOZ_DISABLE_UTILITY_SANDBOX",
            "MOZ_SHM_NO_SEALS",
        )) {
            env.putIfAbsent(name, "1")
        }
    }

    private fun serve(context: Context, bridge: LinuxRuntimeBridge, client: LocalSocket) {
        val id = seq.incrementAndGet()
        val dir = File(bridge.guestRuntimeDir(), "bwrap/$id")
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
                runSandbox(context, bridge, request, dir, client, out, id)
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
        client: LocalSocket,
        out: DataOutputStream,
        id: Int,
    ) {
        val rootfs = bridge.rootfsDir().absolutePath
        val rt = bridge.guestRuntimeDir().absolutePath
        val shared = bridge.sharedLinuxDir().absolutePath
        val baseBinds = buildList {
            val fromDesktop = bridge.desktopBindsForSandbox()
            if (fromDesktop.isNotEmpty()) {
                fromDesktop.forEach { add(Bind.parse(it)) }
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
                if (File("/system/fonts").isDirectory) add(Bind("/system/fonts", "/usr/local/share/fonts/android"))
                if (File("/storage/emulated/0").isDirectory) {
                    add(Bind("/storage/emulated/0", "/storage/emulated/0"))
                    add(Bind("/storage/emulated/0", "/sdcard"))
                }
            }
        }
        val sessionBinds = withKernelPaths(baseBinds)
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
                    if (!File(all.first().host).exists()) {
                        if (!op.optBoolean("try")) Log.w(TAG, "sandbox source $src is missing; left out")
                        continue
                    }
                    all.forEach { addBind(it) }
                }
                "proc" -> bindsFor(sessionBinds, rootfs, "/proc", dest).forEach { addBind(it) }
                "dev" -> bindsFor(sessionBinds, rootfs, "/dev", dest).forEach { addBind(it) }
                "dir" -> {
                    val perms = op.optInt("perms", 0x1ed)
                    val here = writable(dest)
                    when {
                        op.optBoolean("empty") && covering(dest) != null ->
                            addBind(Bind(newScratch().apply { mkdirs(); chmod(this, perms) }.path, dest))
                        here != null && (here.isDirectory || here.mkdirs()) -> chmod(here, perms)
                        File(hostPath(binds, root.path, dest)).isDirectory -> Unit
                        else -> addBind(Bind(newScratch().apply { mkdirs(); chmod(this, perms) }.path, dest))
                    }
                }
                "file" -> {
                    val data = Base64.decode(op.getString("data"), Base64.DEFAULT)
                    val here = writable(dest)
                    val f = if (here != null && here.parentFile?.let { it.isDirectory || it.mkdirs() } == true) here
                    else newScratch().also { addBind(Bind(it.path, dest)) }
                    f.writeBytes(data)
                    chmod(f, op.optInt("perms", 0x1b6))
                }
                "symlink" -> {
                    val target = op.getString("target")
                    val link = writable(dest)
                    if (link != null) {
                        link.parentFile?.mkdirs()
                        if (!Files.isSymbolicLink(link.toPath()) && !link.exists()) {
                            runCatching { Files.createSymbolicLink(link.toPath(), Paths.get(target)) }
                        }
                    } else {
                        val abs = if (target.startsWith("/")) target else normalize(dest.substringBeforeLast('/') + "/" + target)
                        val host = hostPath(binds, root.path, abs)
                        if (File(host).exists()) addBind(Bind(host, dest))
                    }
                }
            }
        }
        if (binds.any { it.guest == "/proc" }) genericCpuinfo(bridge)?.let { addBind(Bind(it.path, "/proc/cpuinfo")) }
        val argv = request.getJSONArray("argv").let { a -> (0 until a.length()).map { a.getString(it) } }
        val env = LinkedHashMap<String, String>()
        request.optJSONObject("env")?.let { e -> e.keys().forEach { k -> env[k] = e.getString(k) } }
        withoutRootfsSettings(env, rootfs)
        env.putIfAbsent("PULSE_SERVER", "unix:${File(context.filesDir, "pulseaudio/PS0").absolutePath}")
        sdlAudioOnPulse(env)

        val envTool = request.optString("envTool").takeIf { it.startsWith("/") } ?: "/usr/bin/env"
        if (request.optString("envTool").isEmpty() && binds.any { it.guest == "/dev" }) {
            val glIcd = covering(GL_ICD_DIR) != null && File(hostPath(binds, root.path, GL_ICD_DIR)).isDirectory
            gpu(rootfs, root, env, glIcd = glIcd)?.forEach { addBind(it) }
        }
        zypakShims(binds, root, dir).forEach { addBind(it) }
        File(rootfs, NET_LINK).takeIf { it.isFile }?.let { addBind(Bind(it.path, "/$NET_LINK")) }
        File(rootfs, "etc/resolv.conf").takeIf { it.isFile }?.let {
            if (covering("/etc/resolv.conf") == null) addBind(Bind(it.path, "/etc/resolv.conf"))
        }
        browserSandboxes(env)
        // Stability defaults for GTK4 / GEGL / OpenMP apps inside PRoot/Adreno.
        env.putIfAbsent("GEGL_USE_OPENCL", "no")
        env.putIfAbsent("GEGL_THREADS", "2")
        env.putIfAbsent("GSK_RENDERER", "cairo")
        env.putIfAbsent("GDK_GL", "disable")
        env.putIfAbsent("GDK_DISABLE", "vulkan")
        env.putIfAbsent("NO_AT_BRIDGE", "1")
        env.putIfAbsent("QT_X11_NO_MITSHM", "1")
        env.putIfAbsent("OMP_WAIT_POLICY", "PASSIVE")
        env.putIfAbsent("GLIBC_TUNABLES", "glibc.pthread.rseq=0:glibc.malloc.top_pad=16777216")

        val cwd = request.optString("cwd", "/").ifEmpty { "/" }
        val hasEnv = File(hostPath(binds, root.path, envTool)).let { it.exists() || Files.isSymbolicLink(it.toPath()) }
        val cmd = mutableListOf<String>()
        cmd.add(bridge.prootBinary().absolutePath)
        cmd.add("--kill-on-exit")
        cmd.add("-0")
        cmd.add("--link2symlink")
        cmd.add("-r"); cmd.add(root.absolutePath)
        cmd.add("-w"); cmd.add(cwd)
        binds.forEach { b -> cmd.add("-b"); cmd.add(b.spec) }
        if (hasEnv) {
            cmd.add(envTool)
            cmd.add("-i")
            env.forEach { (k, v) -> cmd.add("$k=$v") }
        }
        cmd.addAll(argv)

        val pb = ProcessBuilder(cmd)
        pb.environment().apply {
            clear()
            if (!hasEnv) putAll(env - "LD_PRELOAD")
        }
        bridge.applyHostProotEnv(pb.environment())
        val proc = pb.start()
        val pid = runCatching {
            proc.javaClass.getDeclaredField("pid").apply { isAccessible = true }.getInt(proc)
        }.getOrDefault(-1)
        Log.i(TAG, "sandbox $id pid=$pid: ${argv.joinToString(" ")} (${binds.size} binds, hasEnv=$hasEnv)")
        frame(out, 'P', (if (pid > 0) pid.toString() else "").toByteArray())

        Thread({
            try {
                while (client.inputStream.read() >= 0) Unit
            } catch (_: IOException) {
            }
            if (proc.isAlive) {
                if (pid > 0) runCatching { Os.kill(pid, OsConstants.SIGQUIT) } else proc.destroy()
                runCatching {
                    if (!proc.waitFor(3, TimeUnit.SECONDS)) proc.destroyForcibly()
                }
            }
        }, "bwrap-$id-watch").apply { isDaemon = true; start() }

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
