package com.droiddeck.launcher.session

internal object KgslErrors {
    fun describe(code: Int): String {
        if (code == 0) return "no error code"
        if (code == KgslClock.RANGE_CHECK_FAILED) return "sample out of range"
        val name = runCatching { android.system.OsConstants.errnoName(-code) }.getOrNull()
        return if (name != null) "$name ($code)" else "error $code"
    }
}
