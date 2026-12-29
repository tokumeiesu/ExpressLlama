package io.github.tokumeiesu.expressllama.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.droiddeck.launcher.session.KgslBusy
import com.droiddeck.launcher.session.KgslClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File

data class SystemMetrics(
    val cpuPercent: Int? = null,
    val cpuSource: String = "",
    val gpuPercent: Int? = null,
    val gpuSource: String = "",
    val gpuClockMhz: Int? = null,
    val gpuMaxClockMhz: Int? = null,
    val ramUsedBytes: Long = 0L,
    val ramTotalBytes: Long = 0L,
    /** Process RSS bytes resident in physical RAM (llama-server child if running, else app process). */
    val processRssBytes: Long = 0L,
    /** Process pages spilled out to swap/zram (`VmSwap`). */
    val processSwapBytes: Long = 0L,
    /** System-wide swap/zram used & total from `/proc/meminfo`. */
    val swapUsedBytes: Long = 0L,
    val swapTotalBytes: Long = 0L,
    val processLabel: String = "app",
    val temperatureCelsius: Float? = null,
    val timestampMs: Long = 0L,
) {
    val ramPercent: Int
        get() = if (ramTotalBytes > 0L) ((ramUsedBytes * 100L) / ramTotalBytes).toInt().coerceIn(0, 100) else 0
    val swapPercent: Int
        get() = if (swapTotalBytes > 0L) ((swapUsedBytes * 100L) / swapTotalBytes).toInt().coerceIn(0, 100) else 0
}

/**
 * Lightweight live hardware telemetry reader for Android 17 / Snapdragon Adreno / ARM devices.
 * Reads standard Android APIs (`ActivityManager.MemoryInfo`, battery sensor), sysfs nodes matching
 * DroidDeck's `GpuStatsComponent`, and automatically falls back to DroidDeck's native `libgpuclock.so`
 * (`KgslBusy` memstore timestamps + `KgslClock` GPU cycle counter) when SELinux blocks kgsl sysfs.
 */
class SystemResourceMonitor(private val context: Context) {
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private var prevCpuTotal: Long = -1L
    private var prevCpuIdle: Long = -1L

    fun observe(intervalMs: Long = 1500L): Flow<SystemMetrics> = flow {
        val kgslExists = File("/dev/kgsl-3d0").exists() || File("/sys/class/kgsl/kgsl-3d0").exists()
        var memstoreReader: KgslBusy.Reader? = null
        var prevBusyCounts: LongArray? = null
        var clockSampler: KgslClock.Sampler? = null
        var memstoreTried = false
        var clockTried = false
        var peakGpuMhz = 0
        try {
            while (true) {
                val sample = sampleOnce(
                    kgslExists = kgslExists,
                    getMemstore = {
                        if (!memstoreTried) {
                            memstoreTried = true
                            memstoreReader = runCatching { KgslBusy.open() }.getOrNull()
                            memstoreReader?.run(true)
                        }
                        memstoreReader
                    },
                    prevCounts = prevBusyCounts,
                    updatePrevCounts = { prevBusyCounts = it },
                    getClockSampler = {
                        if (!clockTried) {
                            clockTried = true
                            clockSampler = runCatching { KgslClock.open() }.getOrNull()
                        }
                        clockSampler
                    },
                    observedPeakMhz = peakGpuMhz,
                    updatePeakMhz = { if (it > peakGpuMhz) peakGpuMhz = it },
                )
                emit(sample)
                delay(intervalMs.coerceAtLeast(500L))
            }
        } finally {
            runCatching {
                memstoreReader?.run(false)
                memstoreReader?.close()
            }
            runCatching { clockSampler?.close() }
        }
    }.flowOn(Dispatchers.IO)

    fun sampleOnce(
        kgslExists: Boolean = File("/dev/kgsl-3d0").exists(),
        getMemstore: () -> KgslBusy.Reader? = { null },
        prevCounts: LongArray? = null,
        updatePrevCounts: (LongArray) -> Unit = {},
        getClockSampler: () -> KgslClock.Sampler? = { null },
        observedPeakMhz: Int = 0,
        updatePeakMhz: (Int) -> Unit = {},
    ): SystemMetrics {
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val totalRam = memInfo.totalMem.coerceAtLeast(0L)
        val usedRam = (totalRam - memInfo.availMem).coerceAtLeast(0L)

        val (cpuPct, cpuSrc) = readCpuPercent()
        val sysfsGpu = readGpuSysfsBusyPercent()
        var gpuCurMhz = readFreqMhz(gpuClockPaths())
        val gpuMaxMhz = readFreqMhz(
            listOf(
                "/sys/class/kgsl/kgsl-3d0/devfreq/max_freq",
                "/sys/class/kgsl/kgsl-3d0/max_gpuclk",
                "/sys/kernel/gpu/gpu_max_clock",
            ),
        )
        if (gpuCurMhz != null && gpuCurMhz > 0) updatePeakMhz(gpuCurMhz)

        var gpuPct: Int? = sysfsGpu?.first
        var gpuSrc: String = sysfsGpu?.second.orEmpty()

        // Android 17 SELinux fallback 1: DroidDeck's native kgsl memstore reader (real whole-GPU busy %).
        if (gpuPct == null && kgslExists) {
            val reader = getMemstore()
            val cur = reader?.counts()
            if (cur != null && cur.size >= 3) {
                if (prevCounts != null && cur[1] > prevCounts[1]) {
                    val dBusy = (cur[0] - prevCounts[0]).coerceAtLeast(0L)
                    val dTotal = cur[1] - prevCounts[1]
                    if (dTotal > 0L) {
                        gpuPct = ((dBusy * 100L) / dTotal).toInt().coerceIn(0, 100)
                        gpuSrc = "kgsl-memstore"
                    }
                }
                updatePrevCounts(cur)
            }
        }

        // Android 17 SELinux fallback 2: DroidDeck's native GPU cycle counter for live clock MHz.
        if (gpuCurMhz == null && kgslExists) {
            val clk = getClockSampler()?.mhz()
            if (clk != null && clk > 0) {
                gpuCurMhz = clk
                updatePeakMhz(clk)
            }
        }

        // Final fallback if only GPU clock is available: report clock-based ratio transparently as "(clk)".
        val denomMhz = gpuMaxMhz ?: maxOf(observedPeakMhz, 1100).takeIf { gpuCurMhz != null && it > 0 }
        if (gpuPct == null && gpuCurMhz != null && denomMhz != null && denomMhz > 0) {
            gpuPct = ((gpuCurMhz * 100) / denomMhz).coerceIn(0, 100)
            gpuSrc = "gpu-clk"
        }

        val tempC = readTemperatureCelsius()
        val (swapUsed, swapTotal) = readSystemSwapBytes()
        val (procRss, procSwap, procLabel) = readProcessMemoryBreakdown()

        return SystemMetrics(
            cpuPercent = cpuPct,
            cpuSource = cpuSrc,
            gpuPercent = gpuPct,
            gpuSource = gpuSrc,
            gpuClockMhz = gpuCurMhz,
            gpuMaxClockMhz = gpuMaxMhz,
            ramUsedBytes = usedRam,
            ramTotalBytes = totalRam,
            processRssBytes = procRss,
            processSwapBytes = procSwap,
            swapUsedBytes = swapUsed,
            swapTotalBytes = swapTotal,
            processLabel = procLabel,
            temperatureCelsius = tempC,
            timestampMs = System.currentTimeMillis(),
        )
    }

    private fun readSystemSwapBytes(): Pair<Long, Long> {
        var totalKb = 0L
        var freeKb = 0L
        runCatching {
            File("/proc/meminfo").useLines { lines ->
                lines.forEach { line ->
                    when {
                        line.startsWith("SwapTotal:") -> totalKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                        line.startsWith("SwapFree:") -> freeKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                    }
                }
            }
        }
        val total = totalKb * 1024L
        val used = (totalKb - freeKb).coerceAtLeast(0L) * 1024L
        return used to total
    }

    private fun readProcessMemoryBreakdown(): Triple<Long, Long, String> {
        var totalResident = 0L
        var totalSwap = 0L
        var foundLlama = false
        var foundMobi = false
        val myPid = android.os.Process.myPid()
        runCatching {
            File("/proc").listFiles { f -> f.isDirectory && f.name.all(Char::isDigit) }?.forEach { procDir ->
                val pid = procDir.name.toIntOrNull() ?: return@forEach
                val cmdline = runCatching { File(procDir, "cmdline").readText() }.getOrDefault("")
                val isLlama = cmdline.contains("llama_server") || cmdline.contains("llama-server")
                val isMobi = cmdline.contains(":mobiinfer")
                if (pid == myPid || isLlama || isMobi) {
                    if (isLlama) foundLlama = true
                    if (isMobi) foundMobi = true
                    val (rss, swap) = parseProcResidentAndSwap(procDir)
                    totalResident += rss
                    totalSwap += swap
                }
            }
        }
        val label = when {
            foundMobi -> "app+mobiinfer"
            foundLlama -> "app+llama-server"
            else -> "app"
        }
        return Triple(totalResident, totalSwap, label)
    }

    /**
     * Reads true non-double-counted proportional resident memory (`Pss:` from `smaps_rollup`),
     * falling back to `RssAnon + RssShmem` from `status` (excluding reclaimable clean mmap file
     * cache that made `VmRSS` exceed total device RAM used in `ActivityManager.MemoryInfo`).
     */
    private fun parseProcResidentAndSwap(procDir: File): Pair<Long, Long> {
        var pssKb = -1L
        var swapPssKb = -1L
        runCatching {
            val rollup = File(procDir, "smaps_rollup")
            if (rollup.isFile && rollup.canRead()) {
                rollup.useLines { lines ->
                    lines.forEach { line ->
                        when {
                            line.startsWith("Pss:") -> pssKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: pssKb
                            line.startsWith("SwapPss:") -> swapPssKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: swapPssKb
                        }
                    }
                }
            }
        }
        var rssAnonKb = 0L
        var rssShmemKb = 0L
        var vmRssKb = 0L
        var vmSwapKb = 0L
        runCatching {
            File(procDir, "status").useLines { lines ->
                lines.forEach { line ->
                    when {
                        line.startsWith("RssAnon:") -> rssAnonKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                        line.startsWith("RssShmem:") -> rssShmemKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                        line.startsWith("VmRSS:") -> vmRssKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                        line.startsWith("VmSwap:") -> vmSwapKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                    }
                }
            }
        }
        val residentKb = when {
            pssKb > 0L -> pssKb
            rssAnonKb > 0L || rssShmemKb > 0L -> rssAnonKb + rssShmemKb
            else -> vmRssKb
        }
        val swapKb = if (swapPssKb >= 0L) swapPssKb else vmSwapKb
        return (residentKb * 1024L) to (swapKb * 1024L)
    }

    private fun readCpuPercent(): Pair<Int?, String> {
        val statLine = runCatching {
            File("/proc/stat").useLines { lines -> lines.firstOrNull { it.startsWith("cpu ") } }
        }.getOrNull()
        if (statLine != null) {
            val parts = statLine.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (parts.size >= 4) {
                val idle = parts[3] + (parts.getOrNull(4) ?: 0L)
                val total = parts.sum()
                if (prevCpuTotal >= 0L && total > prevCpuTotal) {
                    val dTotal = total - prevCpuTotal
                    val dIdle = (idle - prevCpuIdle).coerceAtLeast(0L)
                    prevCpuTotal = total
                    prevCpuIdle = idle
                    val pct = (((dTotal - dIdle) * 100L) / dTotal).toInt().coerceIn(0, 100)
                    return pct to "/proc/stat"
                }
                prevCpuTotal = total
                prevCpuIdle = idle
            }
        }
        val ratios = mutableListOf<Float>()
        for (i in 0 until 16) {
            val cur = readFirstLong("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq") ?: continue
            val max = readFirstLong("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq") ?: continue
            if (max > 0L && cur >= 0L) ratios += (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        }
        return if (ratios.isNotEmpty()) {
            (ratios.average() * 100.0).toInt().coerceIn(0, 100) to "cpufreq"
        } else {
            null to ""
        }
    }

    private fun readGpuSysfsBusyPercent(): Pair<Int, String>? {
        val singleValuePaths = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load",
            "/sys/class/kgsl/kgsl-3d0/gpuload",
            "/sys/kernel/gpu/gpu_busy",
        )
        for (p in singleValuePaths) {
            val text = runCatching { File(p).readText().trim() }.getOrNull() ?: continue
            val num = Regex("""(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            return num.coerceIn(0, 100) to "sysfs"
        }
        val pair = runCatching { File("/sys/class/kgsl/kgsl-3d0/gpubusy").readText().trim() }.getOrNull()
        if (!pair.isNullOrEmpty()) {
            val vals = pair.split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }
            if (vals.size >= 2 && vals[1] > 0L) {
                return ((vals[0] * 100L) / vals[1]).toInt().coerceIn(0, 100) to "gpubusy"
            }
        }
        return null
    }

    private fun gpuClockPaths(): List<String> = buildList {
        add("/sys/class/kgsl/kgsl-3d0/clock_mhz")
        add("/sys/class/kgsl/kgsl-3d0/gpu_clock")
        add("/sys/class/kgsl/kgsl-3d0/gpuclk")
        add("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq")
        add("/sys/kernel/gpu/gpu_clock")
        add("/sys/class/misc/mali0/device/cur_freq")
        add("/sys/class/devfreq/3d00000.qcom,kgsl-3d0/cur_freq")
        runCatching {
            File("/sys/class/devfreq").list()?.sorted()?.forEach { node ->
                if (node.contains("kgsl") || node.contains("gpu")) add("/sys/class/devfreq/$node/cur_freq")
            }
        }
    }

    private fun readFreqMhz(paths: List<String>): Int? {
        for (p in paths) {
            val raw = readFirstLong(p) ?: continue
            if (raw > 0L) {
                return when {
                    raw > 10_000_000L -> (raw / 1_000_000L).toInt()
                    raw > 10_000L -> (raw / 1_000L).toInt()
                    else -> raw.toInt()
                }
            }
        }
        return null
    }

    private fun readFirstLong(path: String): Long? = runCatching {
        File(path).readText().trim().toLongOrNull()
    }.getOrNull()

    private fun readTemperatureCelsius(): Float? {
        // Prefer real skin / battery temperature so internal CPU junction burst sensors (e.g. 105.7°C
        // on SM8750P) are never misleadingly shown as "端末温度".
        val skinTemp = runCatching {
            File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }
                ?.mapNotNull { zone ->
                    val type = runCatching { File(zone, "type").readText().trim().lowercase() }.getOrDefault("")
                    val isDeviceBody = type.contains("skin") || type.contains("xo-therm") ||
                        type.contains("quiet-therm") || type == "battery" || type.contains("rear") || type.contains("surface")
                    if (!isDeviceBody) return@mapNotNull null
                    val raw = readFirstLong(File(zone, "temp").path) ?: return@mapNotNull null
                    val c = if (raw > 1000L) raw / 1000f else raw.toFloat()
                    c.takeIf { it in 15f..70f }
                }
                ?.maxOrNull()
        }.getOrNull()

        val batteryTemp = runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val raw = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            if (raw in 50..800) raw / 10f else null
        }.getOrNull()

        return batteryTemp ?: skinTemp
    }
}
