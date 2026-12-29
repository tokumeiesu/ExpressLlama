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
    const val CATALOG_URL_GITLAB =
        "https://gitlab.com/droiddeck/DroidDeck-Components/-/raw/main/linuxfs-ubuntu.json"
    const val CATALOG_URL =
        "https://raw.githubusercontent.com/Droid-Deck/DroidDeck-Components/main/linuxfs-ubuntu.json"
    private const val GITLAB_RELEASES_API =
        "https://gitlab.com/api/v4/projects/droiddeck%2FDroidDeck-Components/releases?per_page=20"
    private const val GITLAB_PACKAGE_BASE =
        "https://gitlab.com/api/v4/projects/90847639/packages/generic/release-files"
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
                ?: throw IOException("DroidDeck Linux カタログの取得に失敗しました（GitLab / GitHub とも応答なし）")

                val hasRootfs = isRootfsComplete(rootDir) &&
                File(rootDir, "usr/local/bin/droiddeck-session").exists()
            val installedVer = File(rootDir, VERSION_FILE).takeIf { it.isFile }?.readText()?.trim()

            // Force clean re-extraction if a previous build left a partial rootfs (e.g. missing /usr/bin/env).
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
                val stats = extractTarZst(archiveFile, staging) { pct ->
                    onProgress(LinuxInstallProgress("Ubuntu 26.04 LTS を展開中 ($pct%)…", 55 + (pct * 20) / 100, true))
                }
                archiveFile.delete()

                if (!isRootfsComplete(staging)) {
                    val missing = buildList {
                        if (!File(staging, "bin/sh").exists() && !File(staging, "usr/bin/bash").exists()) add("sh/bash")
                        if (!File(staging, "usr/bin/env").exists()) add("/usr/bin/env")
                    }.joinToString(", ")
                    staging.deleteRecursively()
                    throw IOException(
                        "Ubuntu 展開後の必須ファイルが不足しています ($missing) " +
                            "[entries=${stats.entries}, symlinks=${stats.symlinksCreated}, symlinkFail=${stats.symlinkFailures}, sample=${stats.firstFailure.orEmpty()}]",
                    )
                }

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
                val desktopAlreadyPresent = File(rootDir, "usr/share/droiddeck/desktop/files.tsv.gz").isFile &&
                    File(rootDir, "usr/bin/startplasma-wayland").exists() &&
                    File(rootDir, ".droiddeck-pkg-desktop-kde").takeIf { it.isFile }?.readText()?.trim() == packInfo?.tag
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
                    prepareDesktopPackInstall(rootDir)
                    extractTarZst(packFile, rootDir) { pct ->
                        onProgress(LinuxInstallProgress("デスクトップ環境を展開中 ($pct%)…", 92 + (pct * 7) / 100, true))
                    }
                    finishDesktopPackInstall(rootDir)
                    File(rootDir, ".droiddeck-pkg-desktop-kde").writeText(packInfo.tag)
                    packFile.delete()
                }
            }

            onProgress(LinuxInstallProgress("完了", 100, false))
            "DroidDeck Ubuntu 26.04 LTS (${runtimeSpec.tag}) の導入が完了しました"
        }.onFailure { e ->
            onProgress(LinuxInstallProgress("導入エラー", -1, false, error = e.message))
        }
    }

    /**
     * Multi-source live catalog resolver:
     * 1) Official GitLab raw `linuxfs-ubuntu.json` (active after GitHub 404 on 2026-12-29)
     * 2) Official GitHub raw `linuxfs-ubuntu.json`
     * 3) GitLab Releases API selecting the newest `ubuntu-*` release dynamically
     */
    internal fun fetchRuntimeCatalog(): ArchiveSpec? {
        for (url in listOf(CATALOG_URL_GITLAB, CATALOG_URL)) {
            val spec = parseCatalogFromUrl(url)
            if (spec != null) return spec
        }
        return fetchLatestUbuntuFromGitLabReleases()
    }

    private fun parseCatalogFromUrl(url: String): ArchiveSpec? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", "ExpressLlama-DroidDeck").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val tag = obj["version"]?.jsonPrimitive?.content ?: return null
            val rawUrl = obj["url"]?.jsonPrimitive?.content ?: return null
            val sha = obj["sha256"]?.jsonPrimitive?.content ?: return null
            val size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L
            ArchiveSpec(tag, rawUrl, sha, size)
        }
    }.getOrNull()

    private fun fetchLatestUbuntuFromGitLabReleases(): ArchiveSpec? = runCatching {
        val req = Request.Builder().url(GITLAB_RELEASES_API).header("User-Agent", "ExpressLlama-DroidDeck").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val arr = json.parseToJsonElement(resp.body?.string().orEmpty()).let {
                it as? kotlinx.serialization.json.JsonArray ?: return null
            }
            val latest = arr.mapNotNull { el ->
                val o = el.jsonObject
                val tag = o["tag_name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                if (!tag.startsWith("ubuntu-")) return@mapNotNull null
                val links = (o["assets"]?.jsonObject?.get("links") as? kotlinx.serialization.json.JsonArray) ?: return@mapNotNull null
                val tarUrl = links.firstOrNull {
                    it.jsonObject["name"]?.jsonPrimitive?.content == "$tag.tar.zst"
                }?.jsonObject?.get("url")?.jsonPrimitive?.content ?: return@mapNotNull null
                val shaUrl = links.firstOrNull {
                    it.jsonObject["name"]?.jsonPrimitive?.content == "$tag.sha256"
                }?.jsonObject?.get("url")?.jsonPrimitive?.content
                Triple(tag, tarUrl, shaUrl)
            }.firstOrNull() ?: return null
            val sha = latest.third?.let { sUrl ->
                runCatching {
                    http.newCall(Request.Builder().url(sUrl).header("User-Agent", "ExpressLlama-DroidDeck").build()).execute().use { sr ->
                        if (!sr.isSuccessful) null
                        else sr.body?.string()?.trim()?.split(Regex("""\s+"""))?.firstOrNull()?.takeIf { it.length == 64 }
                    }
                }.getOrNull()
            }.orEmpty()
            ArchiveSpec(latest.first, latest.second, sha, 0L)
        }
    }.getOrNull()

    /**
     * Rewrites defunct GitHub `Droid-Deck/DroidDeck-Components` release URLs to live GitLab mirrors
     * while preserving SHA-256 verification across every mirror candidate.
     */
    internal fun resolveDownloadCandidates(primaryUrl: String, tag: String): List<String> {
        val candidates = linkedSetOf<String>()
        val fileName = primaryUrl.substringAfterLast('/').substringBefore('?')
        val ghPrefix = "https://github.com/Droid-Deck/DroidDeck-Components/releases/download/"
        if (primaryUrl.startsWith(ghPrefix) && tag.isNotBlank() && fileName.isNotBlank()) {
            val rest = primaryUrl.removePrefix(ghPrefix)
            val parsedTag = rest.substringBefore('/').ifBlank { tag }
            candidates += "$GITLAB_PACKAGE_BASE/$parsedTag/$fileName"
            candidates += "https://gitlab.com/droiddeck/DroidDeck-Components/-/releases/$parsedTag/downloads/$fileName"
        }
        candidates += primaryUrl
        return candidates.toList()
    }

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
        val urls = resolveDownloadCandidates(spec.url, spec.tag)
        var lastError: Throwable? = null
        for (candidateUrl in urls) {
            try {
                val req = Request.Builder().url(candidateUrl).header("User-Agent", "ExpressLlama-DroidDeck").build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("$label ダウンロード失敗 (HTTP ${resp.code}) [$candidateUrl]")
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
                    if (spec.sha256.length == 64) {
                        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                        if (!actualSha.equals(spec.sha256, ignoreCase = true)) {
                            part.delete()
                            throw SecurityException("$label SHA-256 不一致: expected=${spec.sha256.take(12)} actual=${actualSha.take(12)}")
                        }
                    }
                }
                if (dest.exists()) dest.delete()
                part.renameTo(dest)
                return
            } catch (e: SecurityException) {
                throw e
            } catch (t: Throwable) {
                lastError = t
                part.delete()
            }
        }
        throw (lastError ?: IOException("$label ダウンロード失敗"))
    }

    fun isRootfsComplete(rootDir: File): Boolean =
        (File(rootDir, "bin/sh").exists() || File(rootDir, "usr/bin/bash").exists()) &&
            File(rootDir, "usr/bin/env").exists()

    data class ExtractStats(
        val entries: Int,
        val symlinksCreated: Int,
        val symlinkFailures: Int,
        val firstFailure: String?,
    )

    /** Matches upstream DroidDeck `DesktopPack.prepareInstall`. */
    private fun prepareDesktopPackInstall(root: File) {
        val live = File(root, "var/lib/dpkg/status")
        val before = File(root, "var/lib/dpkg/status.droiddeck")
        if (!before.exists() && live.isFile) {
            runCatching {
                java.nio.file.Files.copy(
                    live.toPath(),
                    before.toPath(),
                    java.nio.file.StandardCopyOption.COPY_ATTRIBUTES,
                )
            }
        }
    }

    /** Matches upstream DroidDeck `DesktopPack.finishInstall` (removes replaced files & merges dpkg status). */
    private fun finishDesktopPackInstall(root: File) {
        val manifest = File(root, "usr/share/droiddeck/desktop/files.tsv.gz")
        if (manifest.isFile) {
            val normalizedRoot = root.toPath().toAbsolutePath().normalize()
            runCatching {
                java.util.zip.GZIPInputStream(manifest.inputStream()).bufferedReader().useLines { lines ->
                    val removals = lines.mapNotNull { line ->
                        val parts = line.split('\t', limit = 5)
                        if (parts.size == 5 && parts[0] == "R") parts[1] to parts[4] else null
                    }.sortedByDescending { it.second.length }.toList()
                    for ((type, rel) in removals) {
                        val clean = rel.trimStart('/')
                        if (clean.isEmpty()) continue
                        val p = normalizedRoot.resolve(clean).normalize()
                        if (!p.startsWith(normalizedRoot)) continue
                        runCatching {
                            if (type == "D") p.toFile().delete()
                            else java.nio.file.Files.deleteIfExists(p)
                        }
                    }
                }
            }
        }
        val live = File(root, "var/lib/dpkg/status")
        val packStatus = File(root, "usr/share/droiddeck/desktop/dpkg-status")
        val before = File(root, "var/lib/dpkg/status.droiddeck")
        if (live.isFile && !packStatus.exists()) {
            runCatching { java.nio.file.Files.copy(live.toPath(), packStatus.toPath()) }
        }
        runCatching { java.nio.file.Files.deleteIfExists(before.toPath()) }
    }

    private fun extractTarZst(
        archive: File,
        destRoot: File,
        onPercent: (Int) -> Unit,
    ): ExtractStats {
        destRoot.mkdirs()
        val normalizedRoot = destRoot.toPath().toAbsolutePath().normalize()
        val totalBytes = archive.length().coerceAtLeast(1L)
        var lastPct = -1
        var entryCount = 0
        // Verbatim DroidDeck LinuxRuntimeInstaller.extract(): defer ALL symlinks until after regular
        // files and hard links finish so symlinked parent directories never shadow or redirect writes.
        val deferredLinks = LinkedHashMap<File, String>()
        FileInputStream(archive).use { fis ->
            val counting = CountingInputStream(BufferedInputStream(fis, 128 * 1024))
            // Enable multi-frame decoding so concatenated zstd archives never stop after frame 1.
            ZstdInputStream(counting).apply { setContinuous(true) }.use { zstd ->
                TarArchiveInputStream(zstd).use { tar ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val entry = tar.nextEntry ?: break
                        entryCount++
                        val cleanName = entry.name.removePrefix("./").trimStart('/')
                        if (cleanName.isEmpty()) continue
                        val targetPath = normalizedRoot.resolve(cleanName).normalize()
                        if (!targetPath.startsWith(normalizedRoot) || targetPath == normalizedRoot) continue
                        val outFile = targetPath.toFile()

                        when {
                            entry.isDirectory -> {
                                outFile.mkdirs()
                                if (entry.mode != 0) runCatching { Os.chmod(outFile.path, entry.mode and 0xFFF) }
                            }
                            entry.isSymbolicLink -> {
                                deferredLinks.remove(outFile)
                                deferredLinks[outFile] = entry.linkName
                            }
                            entry.isLink -> {
                                val linkClean = entry.linkName.removePrefix("./").trimStart('/')
                                val linkPath = normalizedRoot.resolve(linkClean).normalize()
                                if (!linkPath.startsWith(normalizedRoot)) continue
                                val linkTarget = linkPath.toFile()
                                deferredLinks.remove(outFile)
                                outFile.parentFile?.mkdirs()
                                val part = File(outFile.parentFile, ".dd-part-${Integer.toHexString(outFile.name.hashCode())}")
                                part.delete()
                                runCatching {
                                    Os.link(linkTarget.path, part.path)
                                }.onFailure {
                                    if (linkTarget.isFile) {
                                        runCatching {
                                            java.nio.file.Files.copy(
                                                linkTarget.toPath(),
                                                part.toPath(),
                                                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                                            )
                                        }
                                    }
                                }
                                if (java.nio.file.Files.exists(part.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                                    atomicPlace(part, outFile)
                                }
                            }
                            entry.isFile -> {
                                deferredLinks.remove(outFile)
                                outFile.parentFile?.mkdirs()
                                val part = File(outFile.parentFile, ".dd-part-${Integer.toHexString(outFile.name.hashCode())}")
                                FileOutputStream(part).use { fos ->
                                    while (true) {
                                        val n = tar.read(buf)
                                        if (n <= 0) break
                                        fos.write(buf, 0, n)
                                    }
                                }
                                if ((entry.mode and 0b001_001_001) != 0) {
                                    part.setExecutable(true, false)
                                }
                                if (entry.mode != 0) {
                                    runCatching { Os.chmod(part.path, entry.mode and 0xFFF) }
                                }
                                atomicPlace(part, outFile)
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
        // Second pass: create deferred symlinks exactly like DroidDeck's LinuxRuntimeInstaller.
        var symlinksCreated = 0
        var symlinkFailures = 0
        var firstFailure: String? = null
        for ((linkFile, linkTarget) in deferredLinks) {
            try {
                linkFile.parentFile?.mkdirs()
                val part = File(linkFile.parentFile, ".dd-part-${Integer.toHexString(linkFile.name.hashCode())}")
                java.nio.file.Files.deleteIfExists(part.toPath())
                Os.symlink(linkTarget, part.path)
                atomicPlace(part, linkFile)
                symlinksCreated++
            } catch (e: Exception) {
                symlinkFailures++
                if (firstFailure == null) firstFailure = "${linkFile.name}->$linkTarget: ${e.message}"
                runCatching {
                    File(linkFile.parentFile, ".dd-part-${Integer.toHexString(linkFile.name.hashCode())}").delete()
                }
            }
        }
        return ExtractStats(entryCount, symlinksCreated, symlinkFailures, firstFailure)
    }

    private fun atomicPlace(part: File, dest: File) {
        val dstPath = dest.toPath()
        if (java.nio.file.Files.isDirectory(dstPath, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            runCatching { java.nio.file.Files.delete(dstPath) }
        }
        try {
            java.nio.file.Files.move(
                part.toPath(),
                dstPath,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            java.nio.file.Files.move(
                part.toPath(),
                dstPath,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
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
