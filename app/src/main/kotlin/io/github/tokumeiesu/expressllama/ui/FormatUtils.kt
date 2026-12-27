package io.github.tokumeiesu.expressllama.ui

import java.util.Locale

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val gib = bytes / (1024.0 * 1024.0 * 1024.0)
    return if (gib >= 1.0) {
        String.format(Locale.US, "%.2f GB", gib)
    } else {
        val mib = bytes / (1024.0 * 1024.0)
        String.format(Locale.US, "%.0f MB", mib)
    }
}
