package com.droiddeck.launcher.session

import android.util.Log

/**
 * GPU clock from the GPU's own cycle counter, for Adreno devices whose kgsl clock nodes are
 * SELinux-blocked for apps (app/src/main/cpp/droiddeck/gpuclock/kgsl_clock.c). GPL-3.0-or-later.
 */
object KgslClock {
    private const val TAG = "KgslClock"

    @JvmStatic private external fun nativeOpen(error: IntArray): Long
    @JvmStatic private external fun nativeSample(handle: Long): Int
    @JvmStatic private external fun nativeClose(handle: Long)

    private val loaded: Boolean by lazy {
        runCatching { System.loadLibrary("gpuclock") }.onFailure { Log.w(TAG, "gpuclock library: $it") }.isSuccess
    }

    class Sampler internal constructor(private var handle: Long) : AutoCloseable {
        @Synchronized fun mhz(): Int? = sample().takeIf { it > 0 }

        @Synchronized fun sample(): Int = if (handle == 0L) CLOSED else nativeSample(handle)

        @Synchronized override fun close() {
            if (handle != 0L) nativeClose(handle)
            handle = 0L
        }
    }

    private const val CLOSED = -9
    const val RANGE_CHECK_FAILED = -1000

    @Volatile var status = "not tried"

    fun open(): Sampler? {
        if (!loaded) {
            status = "gpuclock library did not load"
            return null
        }
        val error = IntArray(1)
        val handle = runCatching { nativeOpen(error) }.getOrDefault(0L)
        if (handle == 0L) {
            status = "open failed: ${KgslErrors.describe(error[0])}"
            return null
        }
        val sampler = Sampler(handle)
        var code = 0
        val first = (0 until 3).firstNotNullOfOrNull {
            code = sampler.sample()
            code.takeIf { it > 0 }
        }
        if (first == null) {
            status = "no usable reading: ${KgslErrors.describe(code)}"
            sampler.close()
            return null
        }
        status = "working ($first MHz)"
        return sampler
    }
}
