package io.github.tokumeiesu.expressllama.core.runtime

import android.content.Context
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class LinuxRuntimeStatus(
    val pluginInstalled: Boolean,
    val prootReady: Boolean,
    val rootfsInstalled: Boolean,
    val waylandReady: Boolean = false,
    val desktopInstalled: Boolean = false,
    val distroLabel: String = "Ubuntu 26.04 LTS ARM64 (DroidDeck)",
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
 * Verbatim port of DroidDeck's embedded PRoot + DRM/KGSL + Zink/Turnip Linux runtime (GPL-3.0-or-later).
 *
 * Storage layout:
 * - POSIX rootfs tree (`bin/`, `usr/`, `lib/`, `var/`) resides in `filesDir/linuxfs` because Android
 *   FUSE/sdcardfs rejects Unix symlinks, hardlinks, chmod +x, and AF_UNIX sockets on `/storage/emulated/0`.
 * - User-facing Linux shared directory is `/storage/emulated/0/Download/ExpressLlama/linux` and is
 *   bind-mounted at `/root/Shared` and `/sdcard/Download/ExpressLlama/linux` so every app can read/write it.
 */
class LinuxRuntimeBridge(private val context: Context) {

    @Volatile private var lastDesktopBinds: List<String> = emptyList()

    fun rootfsDir(): File = File(context.filesDir, "linuxfs")

    fun sharedLinuxDir(): File = File(StoragePaths.DEFAULT_LINUX_DIR).apply { runCatching { mkdirs() } }

    fun guestRuntimeDir(): File = File(context.noBackupFilesDir, "guest-runtime").apply {
        mkdirs()
        runCatching { Os.chmod(absolutePath, 0b111_000_000) }
    }

    fun prootTmpDir(): File = File(guestRuntimeDir(), "proot").apply { mkdirs() }

    fun prootBinary(): File = File(context.applicationInfo.nativeLibraryDir, "libproot.so")

    fun prootLoaderBinary(): File = File(context.applicationInfo.nativeLibraryDir, "libproot-loader.so")

    fun waylandLib(): File = File(context.applicationInfo.nativeLibraryDir, "libdroiddeckwayland.so")

    fun queryStatus(): LinuxRuntimeStatus {
        val prootOk = prootBinary().isFile && prootLoaderBinary().isFile
        val waylandOk = waylandLib().isFile
        val root = rootfsDir()
        val hasShell = (File(root, "bin/sh").exists() || File(root, "usr/bin/bash").exists()) &&
            File(root, "usr/bin/env").exists()
        val hasDesktop = File(root, "usr/share/droiddeck/desktop/files.tsv.gz").isFile ||
            File(root, "usr/bin/startplasma-wayland").exists() ||
            File(root, "usr/bin/kwin_wayland").exists()
        val version = File(root, ".version").takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
        val detail = when {
            !prootOk -> "ネイティブ PRoot 未組込"
            !hasShell -> "PRoot・Wayland 内蔵済（Ubuntu ルート修復・取得待ち）"
            hasDesktop -> "ハードウェア描画準備完了 (${version ?: "Ubuntu 26.04"})"
            else -> "Ubuntu ベース導入済 (${version ?: "base"})"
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

    /** Always enforce hardware rendering (`opengl` / Zink+Turnip) — software compositor mode is retired. */
    private fun enforceHardwareCompositor() {
        val marker = File(rootfsDir(), "usr/share/droiddeck/kwin-compositor")
        runCatching {
            marker.parentFile?.mkdirs()
            marker.writeText("opengl\n")
        }
    }

    private fun vulkanIcd(): File? {
        val icdDir = File(rootfsDir(), "usr/share/vulkan/icd.d")
        val manifests = icdDir.listFiles { _, name -> name.endsWith(".json") }.orEmpty()
        return manifests.firstOrNull { it.name.contains("freedreno") } ?: manifests.firstOrNull()
    }

    private fun appendBind(cmd: MutableList<String>, spec: String) {
        cmd.add("-b")
        cmd.add(spec)
    }

    /**
     * Stages DroidDeck's desktop launcher and helper scripts (`assets/droiddeck-overlay/...`)
     * into `filesDir/linuxfs/...`, preserving executable bits so `droiddeck-session lxqt`
     * invokes the real KDE Plasma `droiddeck-desktop` startup script.
     */
    fun stageDroidDeckOverlay(force: Boolean = false) {
        val root = rootfsDir()
        if (!root.isDirectory) return
        val stamp = File(root, ".expressllama-overlay-v14")
        if (!force && stamp.isFile &&
            File(root, "usr/local/bin/droiddeck-session").isFile &&
            File(root, "usr/local/bin/droiddeck-desktop").isFile
        ) return
        fun copyTree(assetPath: String) {
            val children = runCatching { context.assets.list(assetPath) }.getOrNull().orEmpty()
            if (children.isEmpty()) {
                val rel = assetPath.removePrefix("droiddeck-overlay/").trimStart('/')
                if (rel.isEmpty()) return
                val dst = File(root, rel)
                runCatching {
                    dst.parentFile?.mkdirs()
                    context.assets.open(assetPath).use { input ->
                        dst.outputStream().use { out -> input.copyTo(out) }
                    }
                    val executable = rel.startsWith("usr/local/bin/") ||
                        rel.startsWith("usr/local/libexec/")
                    Os.chmod(dst.path, if (executable) 0b111_101_101 else 0b110_100_100)
                }
            } else {
                for (child in children) {
                    copyTree("$assetPath/$child")
                }
            }
        }
        runCatching {
            copyTree("droiddeck-overlay")
            val bwrapFile = File(root, "etc/droiddeck/bwrap-socket")
            bwrapFile.parentFile?.mkdirs()
            bwrapFile.writeText("${context.packageName}.bwrap")
            val rootFile = File(root, "etc/droiddeck/root-socket")
            rootFile.parentFile?.mkdirs()
            rootFile.writeText("${context.packageName}.root")
            stamp.writeText("ok\n")
        }
    }

    /** Verbatim DroidDeck GPU render node stand-in (`/dev/kgsl-3d0` -> `/dev/dri/renderD*` + `/sys/dev/char`). */
    private fun bindGpuNode(cmd: MutableList<String>) {
        val standIn = when {
            File(KGSL_DEVICE).exists() -> KGSL_DEVICE
            File(MALI_DEVICE).exists() -> MALI_DEVICE
            else -> DRM_RENDER_NODES.firstOrNull { File(it).exists() }
        } ?: return

        val kgsl = standIn == KGSL_DEVICE
        val st = runCatching { Os.stat(standIn) }.getOrNull() ?: return
        val (major, minor) = computeDeviceNumbers(st.st_rdev)
        val node = "renderD$minor"
        val base = File(guestRuntimeDir(), "drm")
        val dri = File(base, "dri")
        val device = File(base, "sys/$major:$minor/device")
        val drm = File(device, "drm/$node")
        runCatching {
            dri.mkdirs()
            drm.mkdirs()
            File(dri, node).createNewFile()
            Files.write(File(drm, "dev").toPath(), "$major:$minor\n".toByteArray(StandardCharsets.UTF_8))
            val uevent = if (kgsl) "DRIVER=kgsl-3d0\nMODALIAS=platform:kgsl-3d0\n"
            else "DRIVER=mali\nMODALIAS=platform:mali\n"
            Files.write(File(device, "uevent").toPath(), uevent.toByteArray(StandardCharsets.UTF_8))
            val subsystem = File(device, "subsystem")
            if (!Files.isSymbolicLink(subsystem.toPath())) Os.symlink("/sys/bus/platform", subsystem.path)
            if (kgsl) {
                val driver = File(device, "driver")
                if (!Files.isSymbolicLink(driver.toPath())) Os.symlink("/sys/bus/platform/drivers/msm_drm", driver.path)
            }
        }.onFailure { return }

        appendBind(cmd, "${File(base, "sys").path}:/sys/dev/char")
        appendBind(cmd, "${dri.path}:/dev/dri")
        appendBind(cmd, "$standIn:/dev/dri/$node")

        if (File("/sys/class/drm").list() == null) {
            val drmClass = File(base, "class").apply { mkdirs() }
            runCatching {
                drmClass.listFiles()?.forEach { Files.deleteIfExists(it.toPath()) }
                Os.symlink("/sys/dev/char/$major:$minor", File(drmClass, node).path)
                appendBind(cmd, "${drmClass.path}:/sys/class/drm")
            }
        }
        if (File("/sys/class/powercap").list() == null) {
            val empty = File(base, "empty-powercap").apply { mkdirs() }
            appendBind(cmd, "${empty.path}:/sys/class/powercap")
        }
    }

    private fun seedFakeProc(cmd: MutableList<String>, root: File) {
        val fakeProc = File(root, "etc/droiddeck/proc").apply { mkdirs() }
        val seeded = mapOf(
            "pci_devices" to "",
            "filesystems" to "",
            "file-max" to "9223372036854775807\n",
            "overcommit_memory" to "0\n",
        )
        seeded.forEach { (name, body) ->
            val f = File(fakeProc, name)
            if (!f.isFile) runCatching { f.writeText(body, Charsets.US_ASCII) }
        }
        val mappings = listOf(
            "filesystems" to "/proc/filesystems",
            "pci_devices" to "/proc/bus/pci/devices",
            "file-max" to "/proc/sys/fs/file-max",
            "overcommit_memory" to "/proc/sys/vm/overcommit_memory",
        )
        mappings.forEach { (name, target) ->
            val f = File(fakeProc, name)
            if (f.isFile && !File(target).canRead()) appendBind(cmd, "${f.path}:$target")
        }
        val emptyDir = File(root, "etc/droiddeck/empty").apply { mkdirs() }
        appendBind(cmd, "${emptyDir.path}:/sys/fs/selinux")
        val backlightDir = File(root, "etc/droiddeck/backlight").apply { mkdirs() }
        if (File("/sys/class/backlight").list() == null) {
            appendBind(cmd, "${backlightDir.path}:/sys/class/backlight")
        }
        if (File("/sys/class/thermal").list() == null) {
            val noThermal = File(root, "etc/droiddeck/no-thermal").apply { mkdirs() }
            appendBind(cmd, "${noThermal.path}:/sys/class/thermal")
        }
        val pciDenied = runCatching {
            if (File("/sys/bus/pci/devices").listFiles() == null) {
                Os.stat("/sys/bus/pci/devices")
                true
            } else false
        }.getOrElse { it is ErrnoException }
        if (pciDenied) appendBind(cmd, "${emptyDir.path}:/sys/bus/pci/devices")
        bindAdrenoStats(cmd)
    }

    /** Matches upstream DroidDeck `LinuxRuntime.bindAdrenoStats()` for GPU clock/load/temp nodes. */
    private fun bindAdrenoStats(cmd: MutableList<String>) {
        val kgsl = "/sys/class/kgsl/kgsl-3d0/"
        val gpuLoad = listOf(kgsl + "gpu_busy_percentage", kgsl + "devfreq/gpu_load").firstOrNull { File(it).canRead() }
        val gpuClock = listOf(kgsl + "devfreq/cur_freq", kgsl + "gpuclk").firstOrNull { File(it).canRead() }
        val gpuTemp = listOf(kgsl + "temp", kgsl + "devfreq/temp").firstOrNull { File(it).canRead() }
        if (gpuLoad != null) appendBind(cmd, "$gpuLoad:/sys/kernel/debug/dri/0/perf_now")
        if (gpuClock != null) appendBind(cmd, "$gpuClock:/sys/devices/platform/soc@0/3d00000.gpu/devfreq/3d00000.gpu/cur_freq")
        if (gpuTemp != null) {
            appendBind(cmd, "$gpuTemp:/sys/class/thermal/thermal_zone28/temp")
            appendBind(cmd, "$gpuTemp:/sys/class/thermal/thermal_zone26/temp")
        }
    }

    fun buildProotCommand(
        guestArgs: List<String>,
        cwd: String = "/root",
        fakeRoot: Boolean = true,
        includeDesktopBinds: Boolean = false,
    ): List<String> {
        val root = rootfsDir()
        val rt = guestRuntimeDir()
        val shared = sharedLinuxDir()
        val shm = File(rt, "shm").apply { mkdirs() }
        val cmd = mutableListOf<String>()
        cmd.add(prootBinary().absolutePath)
        cmd.add("--kill-on-exit")
        val hostUname = runCatching { Os.uname() }.getOrNull()
        val kernelRel = if (hostUname != null) {
            "\\${hostUname.sysname}\\localhost\\${hostUname.release}\\${hostUname.version}\\${hostUname.machine}\\localdomain\\-1\\"
        } else {
            "6.8.0-droiddeck"
        }
        cmd.add("--kernel-release=$kernelRel")
        if (fakeRoot) {
            cmd.add("-0")
            cmd.add("--link2symlink")
        } else {
            val uid = android.os.Process.myUid()
            cmd.add("-i")
            cmd.add("$uid:$uid")
        }
        cmd.add("-r"); cmd.add(root.absolutePath)
        cmd.add("-w"); cmd.add(cwd)

        appendBind(cmd, "/dev")
        appendBind(cmd, "/proc")
        appendBind(cmd, "/sys")
        appendBind(cmd, "/dev/urandom:/dev/random")
        appendBind(cmd, "/proc/self/fd:/dev/fd")
        appendBind(cmd, "/proc/self/fd/0:/dev/stdin")
        appendBind(cmd, "/proc/self/fd/1:/dev/stdout")
        appendBind(cmd, "/proc/self/fd/2:/dev/stderr")
        appendBind(cmd, context.filesDir.absolutePath)
        appendBind(cmd, context.cacheDir.absolutePath)
        appendBind(cmd, rt.absolutePath)
        appendBind(cmd, "${rt.absolutePath}:$GUEST_RUNTIME_DIR")
        appendBind(cmd, "${shm.absolutePath}:/dev/shm")

        if (File("/system/fonts").isDirectory) {
            appendBind(cmd, "/system/fonts:/usr/local/share/fonts/android")
        }
        // User-accessible shared Linux folder (`Download/ExpressLlama/linux`) exposed cleanly inside the guest.
        if (shared.isDirectory) {
            appendBind(cmd, "${shared.absolutePath}:/root/Shared")
            appendBind(cmd, "${shared.absolutePath}:/root/Downloads")
        }
        val ext = File("/storage/emulated/0")
        if (ext.isDirectory) {
            // Bind shared storage at its EXACT host path (matching DroidDeck `LinuxRuntime.java:256`)
            // so DD_DEBUG_DIR and DD_LOG (/storage/emulated/0/Download/ExpressLlama/linux/...) resolve!
            appendBind(cmd, ext.absolutePath)
            appendBind(cmd, "${ext.absolutePath}:/sdcard")
        }

        if (includeDesktopBinds) {
            seedFakeProc(cmd, root)
            bindGpuNode(cmd)
            val specs = mutableListOf<String>()
            var idx = 0
            while (idx + 1 < cmd.size) {
                if (cmd[idx] == "-b") {
                    specs += cmd[idx + 1]
                    idx += 2
                } else {
                    idx++
                }
            }
            lastDesktopBinds = specs
        }

        cmd.addAll(guestArgs)
        return cmd
    }

    /**
     * Exposes the active desktop's bind mounts (GPU render-node stand-in, `/sys/dev/char`,
     * Android fonts, shared storage, etc.) to `BwrapSpawner` so Flatpak / Discover apps see
     * the exact same hardware & paths as the main KDE Plasma desktop.
     */
    fun desktopBindsForSandbox(): List<String> =
        lastDesktopBinds.filterNot { it.startsWith("/proc/self/fd/") }

    /**
     * Builds an isolated PRoot `-0 --link2symlink` command for `DroidDeckRootSpawner`
     * (matching DroidDeck `RootSpawner.kt` + `LinuxRuntime.rootPrefix`).
     */
    fun buildRootHelperProotCommand(guestArgs: List<String>, cwd: String = "/root"): List<String> {
        val root = rootfsDir()
        val cmd = mutableListOf<String>()
        cmd.add(prootBinary().absolutePath)
        cmd.add("--kill-on-exit")
        val hostUname = runCatching { Os.uname() }.getOrNull()
        val kernelRel = if (hostUname != null) {
            "\\${hostUname.sysname}\\localhost\\${hostUname.release}\\${hostUname.version}\\${hostUname.machine}\\localdomain\\-1\\"
        } else {
            "6.8.0-droiddeck"
        }
        cmd.add("--kernel-release=$kernelRel")
        cmd.add("-0")
        cmd.add("--link2symlink")
        cmd.add("-r"); cmd.add(root.absolutePath)
        cmd.add("-w"); cmd.add(cwd)
        val binds = lastDesktopBinds.filterNot { it.startsWith("/proc/self/fd/") }
        if (binds.isNotEmpty()) {
            binds.forEach { appendBind(cmd, it) }
        } else {
            appendBind(cmd, "/dev")
            appendBind(cmd, "/proc")
            appendBind(cmd, "/sys")
            appendBind(cmd, context.filesDir.absolutePath)
            appendBind(cmd, context.cacheDir.absolutePath)
            appendBind(cmd, guestRuntimeDir().absolutePath)
            appendBind(cmd, "${guestRuntimeDir().absolutePath}:$GUEST_RUNTIME_DIR")
        }
        cmd.addAll(guestArgs)
        return cmd
    }

    /** Exact DroidDeck `SessionService.addClientEnvironment` for hardware-accelerated KWin/Zink/Turnip desktop. */
    fun buildDroidDeckGuestEnvArgs(
        displayDriverId: String,
        width: Int = 1280,
        height: Int = 720,
        linuxVulkanIcdPath: String? = null,
    ): List<String> {
        val locale = Locale.getDefault()
        val lang = when (locale.language) {
            "ja" -> "ja_JP.UTF-8"
            else -> "C.UTF-8"
        }
        val tz = TimeZone.getDefault().id
        val clipFile = File(context.filesDir, "session/android-clipboard").apply { parentFile?.mkdirs() }
        val logDir = sharedLinuxDir()
        val sessionLog = File(logDir, "session.log")
        return buildList {
            add("/usr/bin/env")
            add("-i")
            add("HOME=/root")
            add("USER=root")
            add("PATH=$GUEST_PATH")
            add("TERM=xterm-256color")
            add("LANG=$lang")
            if (locale.language == "ja") add("LANGUAGE=ja:en")
            add("TZ=$tz")
            add("XDG_RUNTIME_DIR=$GUEST_RUNTIME_DIR")
            add("XDG_DATA_HOME=/root/.local/share")
            add("XDG_CONFIG_HOME=/root/.config")
            add("XDG_CACHE_HOME=/root/.cache")
            add("XDG_DATA_DIRS=/usr/local/share:/usr/share")
            add("XDG_CONFIG_DIRS=/etc/xdg")
            add("XDG_SESSION_TYPE=wayland")
            add("WAYLAND_DISPLAY=wayland-0")
            add("DD_WIDTH=${width.coerceAtLeast(320)}")
            add("DD_HEIGHT=${height.coerceAtLeast(240)}")
            add("DD_DEBUG_DIR=${logDir.absolutePath}")
            add("DD_LOG=${sessionLog.absolutePath}")
            add("DD_LAUNCH_DIR=${guestRuntimeDir().absolutePath}")
            add("DD_IME_DIR=${File(guestRuntimeDir(), "agent").apply { mkdirs() }.absolutePath}")
            add("QT_QPA_PLATFORM=wayland")
            add("GDK_BACKEND=wayland,x11")
            add("SDL_VIDEODRIVER=wayland")
            add("MOZ_ENABLE_WAYLAND=1")
            add("GAMESCOPE_FORCE_GENERAL_QUEUE=1")
            add("MESA_LOADER_DRIVER_OVERRIDE=zink")
            add("GALLIUM_DRIVER=zink")
            add("LIBGL_KOPPER_DRI2=true")
            // Match DroidDeck SessionService.kt Adreno defaults (sysmem + lazy Zink descriptors + glthread).
            if (File(KGSL_DEVICE).exists()) {
                add("TU_DEBUG=sysmem")
                // Keep KWin on hardware OpenGL (KWIN_COMPOSE=O2) while Plasma Qt6Quick clients
                // render via wl_shm software backend instead of broken nested kgsl/renderD0 dmabufs.
                add("DD_PLASMA_QUICK_SOFTWARE=1")
            }
            add("ZINK_DESCRIPTORS=lazy")
            add("ZINK_DEBUG=compact")
            add("mesa_glthread=true")
            add("MESA_NO_ERROR=1")
            add("MESA_DISK_CACHE_DATABASE=1")
            add("GLIBC_TUNABLES=glibc.pthread.rseq=0:glibc.malloc.top_pad=16777216")
            add("DD_ANDROID_CLIPBOARD=${clipFile.absolutePath}")
            val guestClipFile = File(context.filesDir, "session/guest-clipboard/active/text").apply { parentFile?.mkdirs() }
            add("DD_GUEST_CLIPBOARD=${guestClipFile.absolutePath}")
            add("DROIDDECK_DISPLAY_DRIVER=${displayDriverId.ifBlank { "system" }}")
            add("DD_OPEN_DRIVER=1")
            add("DD_SYNC=1")
            add("DD_SYNC_FALLBACK=1")
            add("DD_FSYNC_FIRST=1")
            add("DROIDDECK_BWRAP_SOCKET=${context.packageName}.bwrap")
            add("PULSE_SERVER=unix:${File(context.filesDir, "pulseaudio/PS0").absolutePath}")
            val resolvedIcd = linuxVulkanIcdPath?.takeIf { File(it).isFile } ?: vulkanIcd()?.absolutePath
            resolvedIcd?.let { icd ->
                add("VK_ICD_FILENAMES=$icd")
                add("VK_DRIVER_FILES=$icd")
                add("DD_VK_DRIVER=$icd")
            }
        }
    }

    fun applyHostProotEnv(env: MutableMap<String, String>) {
        env["PROOT_LOADER"] = prootLoaderBinary().absolutePath
        env["PROOT_TMP_DIR"] = prootTmpDir().absolutePath
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { Os.chmod(guestRuntimeDir().absolutePath, 0b111_000_000) }
        }
    }

    fun resolveDesktopStartCommand(
        displayDriverId: String,
        width: Int = 1280,
        height: Int = 720,
        linuxVulkanIcdPath: String? = null,
    ): List<String> {
        val root = rootfsDir()
        val envPrefix = buildDroidDeckGuestEnvArgs(displayDriverId, width, height, linuxVulkanIcdPath)
        // DroidDeck's SessionService.MODE_DESKTOP is "lxqt" (NOT "desktop", which execs pcmanfm!).
        val body = when {
            File(root, "usr/local/bin/droiddeck-session").isFile &&
                File(root, "usr/local/bin/droiddeck-desktop").isFile ->
                listOf("bash", "/usr/local/bin/droiddeck-session", "lxqt")
            File(root, "usr/local/bin/droiddeck-desktop").isFile ->
                listOf("bash", "/usr/local/bin/droiddeck-desktop")
            File(root, "usr/bin/startplasma-wayland").isFile ->
                listOf("dbus-run-session", "startplasma-wayland")
            File(root, "usr/bin/kwin_wayland").isFile ->
                listOf("dbus-run-session", "kwin_wayland", "--xwayland", "konsole")
            File(root, "usr/bin/labwc").isFile ->
                listOf("dbus-run-session", "labwc")
            else ->
                listOf("bash", "-lc", "exec dbus-run-session startplasma-wayland || exec kwin_wayland --xwayland konsole")
        }
        return envPrefix + body
    }

    /** Matches DroidDeck `LinuxRuntime.writeAccounts()` so root & Android storage groups match uid. */
    private fun writeAccounts(fakeRoot: Boolean) {
        runCatching {
            val root = rootfsDir()
            val uid = android.os.Process.myUid()
            val passwd = File(root, "etc/passwd")
            passwd.parentFile?.mkdirs()
            val pLines = buildList {
                if (fakeRoot) {
                    add("root:x:0:0:root:/root:/bin/bash")
                    add("root:x:$uid:$uid:root:/root:/bin/bash")
                } else {
                    add("root:x:$uid:$uid:root:/root:/bin/bash")
                    add("root:x:0:0:root:/root:/bin/bash")
                }
                if (passwd.isFile) {
                    passwd.readLines().forEach { line ->
                        val f = line.split(':')
                        if (f.size > 2 && f[0] != "root" && f[2] != "0" && f[2] != uid.toString()) add(line)
                    }
                }
            }
            passwd.writeText(pLines.joinToString("\n") + "\n")

            val group = File(root, "etc/group")
            val gLines = buildList {
                if (fakeRoot) {
                    add("root:x:0:")
                    add("root:x:$uid:")
                } else {
                    add("root:x:$uid:")
                    add("root:x:0:")
                }
                val seen = mutableSetOf<String>()
                if (group.isFile) {
                    group.readLines().forEach { line ->
                        val f = line.split(':')
                        if (f.size > 2 && f[0] != "root" && f[2] != "0" && f[2] != uid.toString()) {
                            seen += f[0]
                            add(line)
                        }
                    }
                }
                if ("sdcard_rw" !in seen) add("sdcard_rw:x:1015:root")
                if ("media_rw" !in seen) add("media_rw:x:1023:root")
                if ("everybody" !in seen) add("everybody:x:9997:root")
            }
            group.writeText(gLines.joinToString("\n") + "\n")
        }
    }

    fun startDesktopProcess(
        displayDriverId: String,
        width: Int = 1280,
        height: Int = 720,
        linuxVulkanIcdPath: String? = null,
        onLog: (String) -> Unit = {},
    ): Process? {
        val status = queryStatus()
        if (!status.prootReady || !status.rootfsInstalled) return null
        stageDroidDeckOverlay()
        enforceHardwareCompositor()
        // Revert v0.1.22 regression: switching PRoot to `-i uid:uid` (`fakeRoot = false`) caused
        // ksmserver/dbus/plasma permission crashes on the PRoot-managed rootfs. Keep `-0 --link2symlink`,
        // which booted Plasma wallpaper + panel + Firefox cleanly in v0.1.20/v0.1.21.
        val useFakeRoot = true
        writeAccounts(fakeRoot = useFakeRoot)
        val root = rootfsDir()
        File(root, "etc/resolv.conf").apply {
            parentFile?.mkdirs()
            if (!exists() || length() == 0L) {
                runCatching { writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n") }
            }
        }
        val logFile = File(sharedLinuxDir(), "desktop-console.log")
        val cmd = buildProotCommand(
            guestArgs = resolveDesktopStartCommand(displayDriverId, width, height, linuxVulkanIcdPath),
            cwd = "/root",
            fakeRoot = useFakeRoot,
            includeDesktopBinds = true,
        )
        val pb = ProcessBuilder(cmd).apply {
            redirectErrorStream(true)
            val devNull = File("/dev/null")
            if (devNull.exists()) redirectInput(ProcessBuilder.Redirect.from(devNull))
        }
        applyHostProotEnv(pb.environment())
        return runCatching {
            val proc = pb.start()
            Thread {
                runCatching {
                    logFile.writeText("--- DroidDeck desktop console (${width}x${height}, driver=$displayDriverId, icd=${linuxVulkanIcdPath ?: "rootfs"}) ---\n")
                    BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                        var bytesWritten = 0L
                        lines.forEach { line ->
                            if (bytesWritten < 512_000L) {
                                runCatching { logFile.appendText(line + "\n") }
                                bytesWritten += line.length + 1L
                            }
                            onLog(line)
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            proc
        }.getOrNull()
    }

    /**
     * Aggressively terminates PRoot and any detached KDE Plasma / Wayland / PipeWire / D-Bus
     * guest processes belonging to this app UID so toggling Linux OFF actually frees RAM.
     */
    fun killAllGuestProcesses(): Int {
        val myPid = android.os.Process.myPid()
        val matchTokens = listOf(
            "libproot.so",
            "droiddeck-session",
            "droiddeck-desktop",
            "droiddeck-login1",
            "droiddeck-pipewire",
            "droiddeck-pad-defaults",
            "droiddeck-desktop-clipboard",
            "droiddeck-clipboard",
            "droiddeck-ime",
            "droiddeck-text-input",
            "droiddeck-root",
            "droiddeck-bwrap",
            "startplasma-wayland",
            "plasma_session",
            "kwin_wayland",
            "plasmashell",
            "plasma-welcome",
            "kded6",
            "ksmserver",
            "kglobalacceld",
            "krunner",
            "Xwayland",
            "pipewire",
            "wireplumber",
            "libpulseaudio.so",
            "dbus-daemon",
            "/linuxfs",
        )
        val targets = mutableListOf<Int>()
        runCatching {
            File("/proc").listFiles { f -> f.isDirectory && f.name.all(Char::isDigit) }?.forEach { procDir ->
                val pid = procDir.name.toIntOrNull() ?: return@forEach
                if (pid <= 1 || pid == myPid) return@forEach
                val cmdline = runCatching { File(procDir, "cmdline").readBytes().toString(Charsets.UTF_8) }.getOrDefault("")
                if (cmdline.isNotEmpty() && matchTokens.any { cmdline.contains(it) }) {
                    targets += pid
                }
            }
        }
        targets.forEach { pid -> runCatching { Os.kill(pid, 15) } } // SIGTERM
        if (targets.isNotEmpty()) {
            runCatching { Thread.sleep(350L) }
            targets.forEach { pid -> runCatching { Os.kill(pid, 9) } } // SIGKILL survivors
        }
        // Remove stale runtime sockets/shm temp files (preserving keymap.xkb and proot/ dir).
        runCatching {
            val rt = guestRuntimeDir()
            rt.listFiles()?.forEach { child ->
                when (child.name) {
                    "keymap.xkb", "wayland-0", "wayland-0.lock", "proot", "drm", "xkb" -> Unit
                    "shm" -> child.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
                    else -> runCatching { child.deleteRecursively() }
                }
            }
        }
        return targets.size
    }

    suspend fun runLinuxCommand(
        command: String,
        cwd: String = "/root/Shared",
        timeoutSeconds: Int = 90,
        allowHostFallback: Boolean = true,
        fallbackCwd: File = context.filesDir,
    ): ShellExecutionResult = withContext(Dispatchers.IO) {
        val status = queryStatus()
        if (status.prootReady && status.rootfsInstalled) {
            val shell = if (File(rootfsDir(), "usr/bin/bash").exists()) "/usr/bin/bash" else "/bin/sh"
            val guestCmd = listOf(
                "/usr/bin/env",
                "HOME=/root",
                "USER=root",
                "TERM=xterm-256color",
                "LANG=C.UTF-8",
                "PATH=$GUEST_PATH",
                "XDG_RUNTIME_DIR=$GUEST_RUNTIME_DIR",
                "WAYLAND_DISPLAY=wayland-0",
                "DISPLAY=:0",
                shell,
                "-c",
                command,
            )
            val cmd = buildProotCommand(
                guestArgs = guestCmd,
                cwd = cwd,
                fakeRoot = true,
                includeDesktopBinds = false,
            )
            return@withContext runCatching {
                val pb = ProcessBuilder(cmd).apply { redirectErrorStream(true) }
                applyHostProotEnv(pb.environment())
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
                output = "内蔵 Linux 環境（Ubuntu ルート）が未導入です。(${status.statusDetail})",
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

    companion object {
        private const val KGSL_DEVICE = "/dev/kgsl-3d0"
        private const val MALI_DEVICE = "/dev/mali0"
        private const val GUEST_RUNTIME_DIR = "/run/droiddeck"
        private const val GUEST_PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/usr/games"
        private val DRM_RENDER_NODES = arrayOf(
            "/dev/dri/renderD128",
            "/dev/dri/renderD129",
            "/dev/dri/renderD130",
            "/dev/dri/renderD131",
        )

        /** Matches Linux `major()`/`minor()` and DroidDeck `LinuxRuntime.deviceNumbers()` verbatim. */
        fun computeDeviceNumbers(dev: Long): Pair<Long, Long> {
            val major = ((dev ushr 8) and 0xfffL) or ((dev ushr 32) and 0xfffL.inv())
            val minor = (dev and 0xffL) or ((dev ushr 12) and 0xffL.inv())
            return major to minor
        }
    }
}
