package io.github.tokumeiesu.expressllama.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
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
    val gpuClockMhz: Int? = null,
    val gpuMaxClockMhz: Int? = null,
    val ramUsedBytes: Long = 0L,
    val ramTotalBytes: Long = 0L,
    val temperatureCelsius: Float? = null,
    val timestampMs: Long = 0L,
) {
    val ramPercent: Int
        get() = if (ramTotalBytes > 0L) ((ramUsedBytes * 100L) / ramTotalBytes).toInt().coerceIn(0, 100) else 0
}

/**
 * Lightweight live hardware telemetry reader for Android 17 / Snapdragon Adreno / ARM devices.
 * Uses Android APIs (`ActivityManager.MemoryInfo`, battery sticky intent) plus readable sysfs nodes
 * (`/sys/class/kgsl/kgsl-3d0`, `/proc/stat`, `cpufreq`, `/sys/class/thermal`), degrading gracefully
 * wherever SELinux restricts access.
 */
class SystemResourceMonitor(private val context: Context) {
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private var prevCpuTotal: Long = -1L
    private var prevCpuIdle: Long = -1L

    fun observe(intervalMs: Long = 1500L): Flow<SystemMetrics> = flow {
        while (true) {
            emit(sampleOnce())
            delay(intervalMs.coerceAtLeast(500L))
        }
    }.flowOn(Dispatchers.IO)

    fun sampleOnce(): SystemMetrics {
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val totalRam = memInfo.totalMem.coerceAtLeast(0L)
        val usedRam = (totalRam - memInfo.availMem).coerceAtLeast(0L)

        val (cpuPct, cpuSrc) = readCpuPercent()
        val gpuPct = readAdrenoGpuBusyPercent()
        val gpuCurMhz = readFreqMhz(
            "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",
            "/sys/class/kgsl/kgsl-3d0/gpuclk",
        )
        val gpuMaxMhz = readFreqMhz(
            "/sys/class/kgsl/kgsl-3d0/devfreq/max_freq",
            "/sys/class/kgsl/kgsl-3d0/max_gpuclk",
        )
        val tempC = readTemperatureCelsius()

        return SystemMetrics(
            cpuPercent = cpuPct,
            cpuSource = cpuSrc,
            gpuPercent = gpuPct,
            gpuClockMhz = gpuCurMhz,
            gpuMaxClockMhz = gpuMaxMhz,
            ramUsedBytes = usedRam,
            ramTotalBytes = totalRam,
            temperatureCelsius = tempC,
            timestampMs = System.currentTimeMillis(),
        )
    }

    private fun readCpuPercent(): Pair<Int?, String> {
        // 1) Try /proc/stat delta (exact CPU utilization when permitted).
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
        // 2) Android 17 SELinux fallback: approximate active load from CPU scaling frequency ratios.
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

    private fun readAdrenoGpuBusyPercent(): Int? {
        // Primary: /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage ("42 %" or "42")
        val direct = runCatching { File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage").readText().trim() }.getOrNull()
        if (!direct.isNullOrEmpty()) {
            val num = Regex("""(\d+)""").find(direct)?.groupValues?.get(1)?.toIntOrNull()
            if (num != null) return num.coerceIn(0, 100)
        }
        // Secondary: /sys/class/kgsl/kgsl-3d0/gpubusy ("<busy> <total>")
        val pair = runCatching { File("/sys/class/kgsl/kgsl-3d0/gpubusy").readText().trim() }.getOrNull()
        if (!pair.isNullOrEmpty()) {
            val vals = pair.split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }
            if (vals.size >= 2 && vals[1] > 0L) {
                return ((vals[0] * 100L) / vals[1]).toInt().coerceIn(0, 100)
            }
        }
        return null
    }

    private fun readFreqMhz(vararg paths: String): Int? {
        for (p in paths) {
            val raw = readFirstLong(p) ?: continue
            if (raw > 0L) {
                return if (raw > 10_000_000L) (raw / 1_000_000L).toInt() else (raw / 1_000L).toInt()
            }
        }
        return null
    }

    private fun readFirstLong(path: String): Long? = runCatching {
        File(path).readText().trim().toLongOrNull()
    }.getOrNull()

    private fun readTemperatureCelsius(): Float? {
        // Always-available battery sensor (tenths of °C).
        val batteryTemp = runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val raw = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            if (raw in 50..1000) raw / 10f else null
        }.getOrNull()

        // Optional readable thermal zone peak (SoC/skin).
        val zoneMax = runCatching {
            File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }
                ?.mapNotNull { zone ->
                    val raw = readFirstLong(File(zone, "temp").path) ?: return@mapNotNull null
                    val c = if (raw > 1000L) raw / 1000f else raw.toFloat()
                    c.takeIf { it in 15f..115f }
                }
                ?.maxOrNull()
        }.getOrNull()

        return zoneMax ?: batteryTemp
    }
}
