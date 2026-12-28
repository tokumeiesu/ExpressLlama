package io.github.tokumeiesu.expressllama.linux

import android.content.Context
import android.system.Os
import com.github.luben.zstd.ZstdInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class LinuxInstallProgress(
    val stage: String,
    val percent: Int = -1,
    val isRunning: Boolean = false,
    val error: String? = null,
)

/**
 * Installs DroidDeck's official Ubuntu 26.04 LTS ARM64 runtime (`linuxfs-ubuntu.json`)
 * and its Kubuntu Plasma desktop pack (`usr/share/droiddeck/desktop-pack.json`) directly
 * into ExpressLlama's internal storage (`filesDir/linuxfs`).
 *
 * Adapted from DroidDeck (GPL-3.0-or-later) — see THIRD_PARTY_NOTICES.md and LICENSE.
 */
object DroidDeckDesktopInstaller {
    const val CATALOG_URL =
        "https://raw.githubusercontent.com/Droid-Deck/DroidDeck-Components/main/linuxfs-ubuntu.json"
    private const val DESKTOP_PACK_INFO = "usr/share/droiddeck/desktop-pack.json"
    private const val VERSION_FILE = ".version"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    data class ArchiveSpec(
        val tag: String,
        val url: String,
        val sha256: String,
        val sizeBytes: Long,
    )

    suspend fun installRuntimeAndDesktop(
        context: Context,
        installDesktopPack: Boolean = true,
        onProgress: (LinuxInstallProgress) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDir = File(context.filesDir, "linuxfs")
            val cacheDir = File(context.cacheDir, "linux-installer").apply { mkdirs() }

            onProgress(LinuxInstallProgress("Ubuntu 26.04 カタログ取得中…", 2, true))
            val runtimeSpec = fetchRuntimeCatalog()
                ?: throw IOException("DroidDeck Linux カタログの取得に失敗しました")

            val hasRootfs = File(rootDir, "bin/sh").exists() || File(rootDir, "usr/bin/bash").exists()
            val installedVer = File(rootDir, VERSION_FILE).takeIf { it.isFile }?.readText()?.trim()

            if (!hasRootfs || installedVer != runtimeSpec.tag) {
                val archiveFile = File(cacheDir, "${runtimeSpec.tag}.tar.zst")
                downloadAndVerify(
                    spec = runtimeSpec,
                    dest = archiveFile,
                    label = "Ubuntu 26.04 LTS (${runtimeSpec.tag})",
                    onProgress = { stage, pct -> onProgress(LinuxInstallProgress(stage, pct, true)) },
                )

                val staging = File(context.filesDir, "linuxfs.new")
                if (staging.exists()) staging.deleteRecursively()
                staging.mkdirs()

                onProgress(LinuxInstallProgress("Ubuntu 26.04 LTS を展開中…", 55, true))
                extractTarZst(archiveFile, staging) { pct ->
                    onProgress(LinuxInstallProgress("Ubuntu 26.04 LTS を展開中 ($pct%)…", 55 + (pct * 20) / 100, true))
                }
                archiveFile.delete()

                // Preserve user home directory on upgrade if previous rootfs exists.
                val oldRootHome = File(rootDir, "root")
                val newRootHome = File(staging, "root")
                if (oldRootHome.isDirectory && !newRootHome.exists()) {
                    runCatching { oldRootHome.copyRecursively(newRootHome, overwrite = false) }
                }

                // Swap staging into live rootfs.
                val old = File(context.filesDir, "linuxfs.old")
                if (old.exists()) old.deleteRecursively()
                if (rootDir.exists()) rootDir.renameTo(old)
                if (!staging.renameTo(rootDir)) {
                    if (old.exists()) old.renameTo(rootDir)
                    throw IOException("linuxfs の配置に失敗しました")
                }
                old.deleteRecursively()

                File(rootDir, VERSION_FILE).writeText(runtimeSpec.tag)
                File(rootDir, "etc/resolv.conf").apply {
                    parentFile?.mkdirs()
                    writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
                }
            }

            if (installDesktopPack) {
                val packInfo = readDesktopPackInfo(rootDir)
                val desktopAlreadyPresent = File(rootDir, "usr/share/droiddeck/desktop/files.tsv.gz").isFile
                if (packInfo != null && !desktopAlreadyPresent) {
                    val packFile = File(cacheDir, "${packInfo.tag}-desktop.tar.zst")
                    downloadAndVerify(
                        spec = packInfo,
                        dest = packFile,
                        label = "Kubuntu Plasma デスクトップ (${packInfo.tag})",
                        onProgress = { stage, pct ->
                            onProgress(LinuxInstallProgress(stage, 75 + (pct * 15) / 100, true))
                        },
                    )
                    onProgress(LinuxInstallProgress("デスクトップ環境を展開中…", 92, true))
                    extractTarZst(packFile, rootDir) { pct ->
                        onProgress(LinuxInstallProgress("デスクトップ環境を展開中 ($pct%)…", 92 + (pct * 7) / 100, true))
                    }
                    packFile.delete()
                }
            }

            onProgress(LinuxInstallProgress("完了", 100, false))
            "DroidDeck Ubuntu 26.04 LTS (${runtimeSpec.tag}) の導入が完了しました"
        }.onFailure { e ->
            onProgress(LinuxInstallProgress("導入エラー", -1, false, error = e.message))
        }
    }

    private fun fetchRuntimeCatalog(): ArchiveSpec? = runCatching {
        val req = Request.Builder().url(CATALOG_URL).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val tag = obj["version"]?.jsonPrimitive?.content ?: return null
            val url = obj["url"]?.jsonPrimitive?.content ?: return null
            val sha = obj["sha256"]?.jsonPrimitive?.content ?: return null
            val size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L
            ArchiveSpec(tag, url, sha, size)
        }
    }.getOrNull()

    private fun readDesktopPackInfo(rootDir: File): ArchiveSpec? = runCatching {
        val f = File(rootDir, DESKTOP_PACK_INFO)
        if (!f.isFile) return null
        val obj = json.parseToJsonElement(f.readText()).jsonObject
        val tag = obj["tag"]?.jsonPrimitive?.content ?: return null
        val url = obj["url"]?.jsonPrimitive?.content ?: return null
        val sha = obj["sha256"]?.jsonPrimitive?.content ?: return null
        val size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L
        ArchiveSpec(tag, url, sha, size)
    }.getOrNull()

    private fun downloadAndVerify(
        spec: ArchiveSpec,
        dest: File,
        label: String,
        onProgress: (String, Int) -> Unit,
    ) {
        val part = File(dest.parentFile, "${dest.name}.part")
        val req = Request.Builder().url(spec.url).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("$label ダウンロード失敗 (HTTP ${resp.code})")
            val body = resp.body ?: throw IOException("空のレスポンスです")
            val total = body.contentLength().takeIf { it > 0 } ?: spec.sizeBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastPct = -1
            body.byteStream().use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        downloaded += n
                        if (total > 0L) {
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress("$label をダウンロード中 ($pct%)…", pct / 2)
                            }
                        }
                    }
                }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(spec.sha256, ignoreCase = true)) {
                part.delete()
                throw SecurityException("$label SHA-256 不一致: expected=${spec.sha256.take(12)} actual=${actualSha.take(12)}")
            }
        }
        if (dest.exists()) dest.delete()
        part.renameTo(dest)
    }

    private fun extractTarZst(
        archive: File,
        destRoot: File,
        onPercent: (Int) -> Unit,
    ) {
        destRoot.mkdirs()
        val normalizedRoot = destRoot.toPath().toAbsolutePath().normalize()
        val totalBytes = archive.length().coerceAtLeast(1L)
        var lastPct = -1
        FileInputStream(archive).use { fis ->
            val counting = CountingInputStream(BufferedInputStream(fis, 128 * 1024))
            ZstdInputStream(counting).use { zstd ->
                TarArchiveInputStream(zstd).use { tar ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val entry = tar.nextEntry ?: break
                        val cleanName = entry.name.removePrefix("./").trimStart('/')
                        if (cleanName.isEmpty()) continue
                        // Validate lexically so valid rootfs symlinks (e.g. bin -> /usr/bin) do not
                        // cause subsequent archive entries under bin/* to be silently skipped.
                        val targetPath = normalizedRoot.resolve(cleanName).normalize()
                        if (!targetPath.startsWith(normalizedRoot) || targetPath == normalizedRoot) continue
                        val outFile = targetPath.toFile()

                        when {
                            entry.isDirectory -> {
                                outFile.mkdirs()
                                if (entry.mode != 0) runCatching { Os.chmod(outFile.path, entry.mode and 0xFFF) }
                            }
                            entry.isSymbolicLink -> {
                                outFile.parentFile?.mkdirs()
                                runCatching {
                                    if (outFile.exists() || isSymlink(outFile)) outFile.delete()
                                    Os.symlink(entry.linkName, outFile.path)
                                }
                            }
                            entry.isLink -> {
                                val linkTarget = File(destRoot, entry.linkName.removePrefix("./").trimStart('/'))
                                outFile.parentFile?.mkdirs()
                                runCatching {
                                    if (outFile.exists()) outFile.delete()
                                    Os.link(linkTarget.path, outFile.path)
                                }
                            }
                            entry.isFile -> {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val n = tar.read(buf)
                                        if (n <= 0) break
                                        fos.write(buf, 0, n)
                                    }
                                }
                                if (entry.mode != 0) {
                                    runCatching { Os.chmod(outFile.path, entry.mode and 0xFFF) }
                                }
                            }
                        }
                        val pct = ((counting.bytesRead * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        if (pct >= lastPct + 2) {
                            lastPct = pct
                            onPercent(pct)
                        }
                    }
                }
            }
        }
    }

    private fun isSymlink(file: File): Boolean = runCatching {
        java.nio.file.Files.isSymbolicLink(file.toPath())
    }.getOrDefault(false)

    private class CountingInputStream(private val delegate: java.io.InputStream) : java.io.InputStream() {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = delegate.read()
            if (b >= 0) bytesRead++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = delegate.read(b, off, len)
            if (n > 0) bytesRead += n
            return n
        }

        override fun close() = delegate.close()
    }
}
