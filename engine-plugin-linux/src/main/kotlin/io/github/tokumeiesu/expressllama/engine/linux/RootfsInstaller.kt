/*
 * ExpressLlama Linux Engine Plugin
 * Copyright (C) 2026 DroidDeck contributors
 * Modified 2026-12-28 for automatic Ubuntu ARM64 rootfs installation.
 *
 * Uses DroidDeck's official Ubuntu base image URL and SHA-256 from tools/ubuntu/base.env.
 * Licensed under GPL-3.0-or-later. See LICENSE and PROVENANCE.md.
 */
package io.github.tokumeiesu.expressllama.engine.linux

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

object RootfsInstaller {
    const val UBUNTU_BASE_URL = "https://cdimage.ubuntu.com/ubuntu-base/releases/26.04/release/ubuntu-base-26.04.1-base-arm64.tar.gz"
    const val UBUNTU_BASE_SHA256 = "5a1906794ced63a71a8119c3f211ef5f0bbe0a243001b4bbd41fdf80c5b219fd"

    @Volatile
    var statusMessage: String = ""
        private set

    @Volatile
    var isInstalling: Boolean = false
        private set

    fun startInstallAsync(context: Context): Boolean {
        if (isInstalling) return false
        val app = context.applicationContext
        isInstalling = true
        statusMessage = "Ubuntu 26.04 ARM64 ベースをダウンロード準備中…"
        Thread({
            try {
                installSync(app)
                statusMessage = "Ubuntu 26.04 ARM64 rootfs 展開完了"
            } catch (e: Exception) {
                statusMessage = "エラー: ${e.message}"
            } finally {
                isInstalling = false
            }
        }, "ubuntu-rootfs-install").start()
        return true
    }

    private fun installSync(context: Context) {
        val cache = File(context.cacheDir, "rootfs-dl").apply { mkdirs() }
        val tarball = File(cache, "ubuntu-base-arm64.tar.gz")
        val conn = (URL(UBUNTU_BASE_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
        }
        val total = conn.contentLengthLong
        var readTotal = 0L
        val digest = MessageDigest.getInstance("SHA-256")
        conn.inputStream.use { inp ->
            FileOutputStream(tarball).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    digest.update(buf, 0, n)
                    readTotal += n
                    val pct = if (total > 0) " (${readTotal * 100 / total}%)" else " (${readTotal / (1024 * 1024)} MB)"
                    statusMessage = "ダウンロード中$pct…"
                }
            }
        }
        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actualSha.equals(UBUNTU_BASE_SHA256, ignoreCase = true)) {
            tarball.delete()
            error("SHA-256 不一致: expected=$UBUNTU_BASE_SHA256 actual=$actualSha")
        }

        statusMessage = "Ubuntu rootfs を展開中…"
        val root = DroidDeckGuestRunner.rootDir(context).apply { mkdirs() }
        extractTarGz(tarball, root)
        DroidDeckGuestRunner.prepareEnvironment(context)
        tarball.delete()
    }

    /** Minimal pure-Java POSIX/USTAR tar.gz extractor (handles files, dirs, symlinks safely). */
    private fun extractTarGz(tarGz: File, destRoot: File) {
        val canonicalRoot = destRoot.canonicalPath
        GZIPInputStream(BufferedInputStream(FileInputStream(tarGz), 64 * 1024)).use { gzis ->
            val header = ByteArray(512)
            while (true) {
                if (!readFully(gzis, header)) break
                if (header.all { it == 0.toByte() }) break
                val name = cString(header, 0, 100)
                val prefix = cString(header, 345, 155)
                val fullName = (if (prefix.isNotEmpty()) "$prefix/$name" else name).removePrefix("./").trimStart('/')
                val size = parseOctal(header, 124, 12)
                val typeFlag = header[156].toInt().toChar()
                val linkName = cString(header, 157, 100)

                val outFile = File(destRoot, fullName)
                val skipBytes = ((size + 511L) / 512L) * 512L
                if (fullName.isEmpty() || !outFile.canonicalPath.startsWith(canonicalRoot)) {
                    skipFully(gzis, skipBytes)
                    continue
                }
                when (typeFlag) {
                    '5' -> {
                        outFile.mkdirs()
                        skipFully(gzis, skipBytes)
                    }
                    '2' -> {
                        outFile.parentFile?.mkdirs()
                        runCatching {
                            if (outFile.exists()) outFile.delete()
                            android.system.Os.symlink(linkName, outFile.absolutePath)
                        }
                        skipFully(gzis, skipBytes)
                    }
                    '0', '\u0000' -> {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var remaining = size
                            val buf = ByteArray(16 * 1024)
                            while (remaining > 0L) {
                                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                val n = gzis.read(buf, 0, toRead)
                                if (n <= 0) break
                                fos.write(buf, 0, n)
                                remaining -= n
                            }
                        }
                        val pad = skipBytes - size
                        if (pad > 0) skipFully(gzis, pad)
                        val mode = parseOctal(header, 100, 8).toInt()
                        if ((mode and 0b001_000_000) != 0) outFile.setExecutable(true, false)
                    }
                    else -> skipFully(gzis, skipBytes)
                }
            }
        }
    }

    private fun readFully(inp: java.io.InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val n = inp.read(buf, off, buf.size - off)
            if (n <= 0) return off > 0
            off += n
        }
        return true
    }

    private fun skipFully(inp: java.io.InputStream, count: Long) {
        var left = count
        val tmp = ByteArray(4096)
        while (left > 0L) {
            val n = inp.read(tmp, 0, minOf(tmp.size.toLong(), left).toInt())
            if (n <= 0) break
            left -= n
        }
    }

    private fun cString(buf: ByteArray, offset: Int, len: Int): String {
        val end = (offset until offset + len).firstOrNull { buf[it] == 0.toByte() } ?: (offset + len)
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun parseOctal(buf: ByteArray, offset: Int, len: Int): Long {
        val s = cString(buf, offset, len).trim()
        return if (s.isEmpty()) 0L else runCatching { s.toLong(8) }.getOrDefault(0L)
    }
}
