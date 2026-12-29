package io.github.tokumeiesu.expressllama.linux

import android.content.Context
import android.os.Build
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class DroidDeckDriverPair(
    val id: String,
    val versionTag: String,
    val source: String,
    val androidDriverDir: String?,
    val androidLibraryName: String?,
    val linuxIcdPath: String?,
    val rendersToDisplayBuffers: Boolean = false,
)

/**
 * Faithful port of DroidDeck's `TurnipReleases.kt`, `DriverBundle.kt`, and
 * `LinuxVulkanDriverManager.java` (GPL-3.0-or-later).
 *
 * Automatically resolves, downloads, SHA-256 verifies, and installs the newest
 * hardware-matched Android display + Linux glibc Vulkan driver pair:
 * - Adreno (`/dev/kgsl-3d0`): `Droid-Deck/Drivers-CI` (`DD-Turnip-v*.zip` bundle),
 *   falling back to `The412Banner/Banners-Turnip` (`Turnip-<tag>-A8xx-Linux.zip` for Adreno 8xx)
 *   and finally bundled `adrenotools-turnip-sdk36.tzst`.
 * - Non-Adreno (Mali / Xclipse): `The412Banner/droiddeck-nonadreno-drivers`.
 */
object DroidDeckDriverManager {
    private const val PREFS = "droiddeck_drivers"
    private const val KEY_ID = "active_id"
    private const val KEY_TAG = "active_tag"
    private const val KEY_SOURCE = "active_source"
    private const val KEY_ANDROID_ID = "android_id"
    private const val KEY_LINUX_ID = "linux_id"
    private const val KEY_DISPLAY_BUFFERS = "display_buffers"
    private const val KEY_CHECKED_AT = "checked_at"

    private const val KGSL_NODE = "/dev/kgsl-3d0"
    private const val MALI_NODE = "/dev/mali0"
    private const val MAX_ZIP_BYTES = 512L shl 20
    private const val REFRESH_INTERVAL_MS = 12L * 3600L * 1000L

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun androidDriversRoot(context: Context): File = File(context.filesDir, "graphics_driver").apply { mkdirs() }
    private fun linuxDriversRoot(context: Context): File = File(context.filesDir, "linux_vulkan_drivers").apply { mkdirs() }
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun currentInstalled(context: Context): DroidDeckDriverPair? {
        val p = prefs(context)
        val androidId = p.getString(KEY_ANDROID_ID, null)?.takeIf { it.isNotBlank() }
        val linuxId = p.getString(KEY_LINUX_ID, null)?.takeIf { it.isNotBlank() }
        val androidDir = androidId?.let { File(androidDriversRoot(context), it) }?.takeIf { File(it, "meta.json").isFile }
        val androidLib = androidDir?.let { readJsonString(File(it, "meta.json"), "libraryName") }
        val androidValid = androidDir != null && !androidLib.isNullOrBlank() && File(androidDir, androidLib).isFile
        val linuxIcd = linuxId?.let { File(linuxDriversRoot(context), "$it/icd.json") }?.takeIf { it.isFile }
        if (!androidValid && linuxIcd == null) return null
        return DroidDeckDriverPair(
            id = p.getString(KEY_ID, null) ?: linuxId ?: androidId ?: "dd-turnip",
            versionTag = p.getString(KEY_TAG, null) ?: "",
            source = p.getString(KEY_SOURCE, null) ?: "DroidDeck",
            androidDriverDir = if (androidValid) androidDir!!.absolutePath + "/" else null,
            androidLibraryName = if (androidValid) androidLib else null,
            linuxIcdPath = linuxIcd?.absolutePath,
            rendersToDisplayBuffers = p.getBoolean(KEY_DISPLAY_BUFFERS, false),
        )
    }

    /**
     * Ensures the latest hardware-matched DroidDeck driver pair is installed.
     * Falls back seamlessly to the already-installed pair or bundled Turnip asset when offline.
     */
    suspend fun ensureLatestInstalled(
        context: Context,
        gpuName: String = "",
        forceRefresh: Boolean = false,
        onStatus: (String) -> Unit = {},
    ): DroidDeckDriverPair? = withContext(Dispatchers.IO) {
        val existing = currentInstalled(context)
        val lastChecked = prefs(context).getLong(KEY_CHECKED_AT, 0L)
        val recentlyChecked = System.currentTimeMillis() - lastChecked < REFRESH_INTERVAL_MS
        if (!forceRefresh && existing?.linuxIcdPath != null && recentlyChecked) {
            return@withContext existing
        }

        val isAdreno = File(KGSL_NODE).exists() || gpuName.contains("Adreno", ignoreCase = true)
        val installed = if (isAdreno) {
            tryInstallDdTurnipGitLab(context, existing, onStatus)
                ?: tryInstallDdTurnipBundle(context, existing, onStatus)
                ?: tryInstallBannersA8xxLinux(context, gpuName, onStatus)
        } else if (File(MALI_NODE).exists() || gpuName.contains("Mali", ignoreCase = true) || gpuName.contains("Xclipse", ignoreCase = true)) {
            tryInstallNonAdrenoPair(context, gpuName, existing, onStatus)
        } else {
            null
        }

        prefs(context).edit().putLong(KEY_CHECKED_AT, System.currentTimeMillis()).apply()
        installed ?: existing ?: TurnipDriverInstaller.ensureInstalled(context)?.let { bundled ->
            DroidDeckDriverPair(
                id = bundled.id,
                versionTag = bundled.id,
                source = "bundled",
                androidDriverDir = bundled.driverPath,
                androidLibraryName = bundled.libraryName,
                linuxIcdPath = null,
                rendersToDisplayBuffers = false,
            )
        }
    }

    /** Live GitLab mirror for `droiddeck/Drivers-CI` generic packages (active since GitHub 404). */
    private fun tryInstallDdTurnipGitLab(
        context: Context,
        existing: DroidDeckDriverPair?,
        onStatus: (String) -> Unit,
    ): DroidDeckDriverPair? = runCatching {
        onStatus("DroidDeck GitLab DD-Turnip ドライバを確認中…")
        val body = httpGet("https://gitlab.com/api/v4/projects/droiddeck%2FDrivers-CI/packages?per_page=10&sort=desc&order_by=created_at")
            ?: return null
        val pkgs = json.parseToJsonElement(body).jsonArray
        for (el in pkgs) {
            val pkg = el.jsonObject
            val tag = pkg["version"]?.jsonPrimitive?.content ?: continue
            if (!Regex("""^DD-Turnip-v\d+\.\d+\.\d+$""").matches(tag)) continue
            if (existing != null && existing.source == "DroidDeck" && existing.versionTag == tag && existing.linuxIcdPath != null) {
                return existing
            }
            val pkgId = pkg["id"]?.jsonPrimitive?.content ?: continue
            val filesBody = httpGet("https://gitlab.com/api/v4/projects/droiddeck%2FDrivers-CI/packages/$pkgId/package_files") ?: continue
            val files = json.parseToJsonElement(filesBody).jsonArray
            val zipInfo = files.firstOrNull {
                it.jsonObject["file_name"]?.jsonPrimitive?.content == "$tag.zip"
            }?.jsonObject ?: continue
            val digest = zipInfo["file_sha256"]?.jsonPrimitive?.content.orEmpty()
            val url = "https://gitlab.com/api/v4/projects/droiddeck%2FDrivers-CI/packages/generic/release-files/$tag/$tag.zip"
            onStatus("DD-Turnip ($tag) を GitLab からダウンロード中…")
            val zip = downloadAndVerify(context, url, "$tag.zip", digest)
            return try {
                onStatus("DD-Turnip ($tag) を展開・検証中…")
                installBundleZip(context, zip, tag, "DroidDeck")
            } finally {
                zip.delete()
            }
        }
        null
    }.getOrNull()

    private fun tryInstallDdTurnipBundle(
        context: Context,
        existing: DroidDeckDriverPair?,
        onStatus: (String) -> Unit,
    ): DroidDeckDriverPair? = runCatching {
        onStatus("最新の DroidDeck DD-Turnip ドライバを確認中…")
        val body = httpGet("https://api.github.com/repos/Droid-Deck/Drivers-CI/releases?per_page=10") ?: return null
        val releases = json.parseToJsonElement(body).jsonArray
        for (el in releases) {
            val r = el.jsonObject
            if (r["draft"]?.jsonPrimitive?.booleanOrNull == true) continue
            if (r["prerelease"]?.jsonPrimitive?.booleanOrNull == true) continue
            val tag = r["tag_name"]?.jsonPrimitive?.content ?: continue
            val assets = r["assets"]?.jsonArray ?: continue
            val bundleAsset = assets.firstOrNull {
                val n = it.jsonObject["name"]?.jsonPrimitive?.content.orEmpty()
                Regex("""^DD-Turnip-v\d+\.\d+\.\d+\.zip$""").matches(n)
            }?.jsonObject ?: continue

            if (existing != null && existing.source == "DroidDeck" && existing.versionTag == tag && existing.linuxIcdPath != null) {
                return existing
            }
            val url = bundleAsset["browser_download_url"]?.jsonPrimitive?.content ?: continue
            val name = bundleAsset["name"]?.jsonPrimitive?.content ?: "$tag.zip"
            val digest = bundleAsset["digest"]?.jsonPrimitive?.content.orEmpty().removePrefix("sha256:")
            onStatus("DD-Turnip ($tag) をダウンロード中…")
            val zip = downloadAndVerify(context, url, name, digest)
            return try {
                onStatus("DD-Turnip ($tag) を展開・検証中…")
                installBundleZip(context, zip, tag, "DroidDeck")
            } finally {
                zip.delete()
            }
        }
        null
    }.getOrNull()

    private fun tryInstallBannersA8xxLinux(
        context: Context,
        gpuName: String,
        onStatus: (String) -> Unit,
    ): DroidDeckDriverPair? = runCatching {
        val isA8xx = gpuName.contains("830") || gpuName.contains("825") || gpuName.contains("810") || Build.VERSION.SDK_INT >= 36
        val suffix = if (isA8xx) "-A8xx-Linux.zip" else "-Linux.zip"
        onStatus("Banners-Turnip Linux ドライバを確認中…")
        val body = httpGet("https://api.github.com/repos/The412Banner/Banners-Turnip/releases?per_page=5") ?: return null
        val releases = json.parseToJsonElement(body).jsonArray
        for (el in releases) {
            val r = el.jsonObject
            if (r["draft"]?.jsonPrimitive?.booleanOrNull == true) continue
            val tag = r["tag_name"]?.jsonPrimitive?.content ?: continue
            val assets = r["assets"]?.jsonArray ?: continue
            val linuxAsset = assets.firstOrNull {
                val n = it.jsonObject["name"]?.jsonPrimitive?.content.orEmpty()
                n == "Turnip-$tag$suffix"
            }?.jsonObject ?: continue
            val url = linuxAsset["browser_download_url"]?.jsonPrimitive?.content ?: continue
            val name = linuxAsset["name"]?.jsonPrimitive?.content ?: "$tag.zip"
            val digest = linuxAsset["digest"]?.jsonPrimitive?.content.orEmpty().removePrefix("sha256:")
            onStatus("Banners-Turnip ($tag) をダウンロード中…")
            val zip = downloadAndVerify(context, url, name, digest)
            return try {
                val linuxId = installSingleLinuxZip(context, zip, "banner-$tag")
                val bundled = TurnipDriverInstaller.ensureInstalled(context)
                savePair(
                    context = context,
                    id = "banner-$tag",
                    tag = tag,
                    source = "Banners-Turnip",
                    androidId = bundled?.id,
                    linuxId = linuxId,
                    displayBuffers = readJsonBoolean(File(linuxDriversRoot(context), "$linuxId/meta.json"), "displayBuffers"),
                )
            } finally {
                zip.delete()
            }
        }
        null
    }.getOrNull()

    private fun tryInstallNonAdrenoPair(
        context: Context,
        gpuName: String,
        existing: DroidDeckDriverPair?,
        onStatus: (String) -> Unit,
    ): DroidDeckDriverPair? = runCatching {
        val wantPrefix = when {
            gpuName.contains("Xclipse", ignoreCase = true) -> "RADV-Xclipse"
            gpuName.contains("G720", ignoreCase = true) -> "PanVK-Mali-G720"
            gpuName.contains("G615", ignoreCase = true) -> "PanVK-Mali-G615"
            gpuName.contains("G710", ignoreCase = true) || gpuName.contains("G610", ignoreCase = true) -> "PanVK-Mali-G710"
            else -> "PanVK-Mali-Kbase"
        }
        onStatus("DroidDeck 非Adreno ドライバ ($wantPrefix) を確認中…")
        val body = httpGet("https://api.github.com/repos/The412Banner/droiddeck-nonadreno-drivers/releases?per_page=100") ?: return null
        val releases = json.parseToJsonElement(body).jsonArray
        for (el in releases) {
            val r = el.jsonObject
            if (r["draft"]?.jsonPrimitive?.booleanOrNull == true) continue
            val tag = r["tag_name"]?.jsonPrimitive?.content ?: continue
            val assets = r["assets"]?.jsonArray ?: continue
            val pairAsset = assets.firstOrNull {
                val n = it.jsonObject["name"]?.jsonPrimitive?.content.orEmpty()
                n.startsWith(wantPrefix, ignoreCase = true) && n.endsWith("-Pair.zip")
            }?.jsonObject ?: continue
            val digest = pairAsset["digest"]?.jsonPrimitive?.content.orEmpty().removePrefix("sha256:")
            if (existing != null && existing.source == "Non-Adreno" && existing.versionTag == "$tag:${digest.take(8)}" && existing.linuxIcdPath != null) {
                return existing
            }
            val url = pairAsset["browser_download_url"]?.jsonPrimitive?.content ?: continue
            val name = pairAsset["name"]?.jsonPrimitive?.content ?: "$wantPrefix-Pair.zip"
            onStatus("$wantPrefix をダウンロード中…")
            val zip = downloadAndVerify(context, url, name, digest)
            return try {
                installBundleZip(context, zip, "$tag:${digest.take(8)}", "Non-Adreno")
            } finally {
                zip.delete()
            }
        }
        null
    }.getOrNull()

    private fun installBundleZip(context: Context, zipFile: File, tag: String, source: String): DroidDeckDriverPair {
        val work = File(context.cacheDir, "dd-bundle-${System.nanoTime()}").apply { mkdirs() }
        try {
            unzipSafe(zipFile, work)
            val manifestFile = File(work, "manifest.json")
            if (!manifestFile.isFile) throw IOException("manifest.json が見つかりません")
            val manifest = json.parseToJsonElement(manifestFile.readText()).jsonObject
            val driversObj = manifest["drivers"]?.jsonObject ?: throw IOException("drivers セクションがありません")
            val androidRel = driversObj["android"]?.jsonObject?.get("path")?.jsonPrimitive?.content?.trim('/')
                ?: throw IOException("android ドライバパスがありません")
            val linuxRel = driversObj["linux"]?.jsonObject?.get("path")?.jsonPrimitive?.content?.trim('/')
                ?: throw IOException("linux ドライバパスがありません")

            val safeId = sanitizeId(tag)
            // 1. Android AdrenoTools display driver half
            val androidDir = File(androidDriversRoot(context), "dd-android-$safeId")
            androidDir.deleteRecursively()
            androidDir.mkdirs()
            File(work, androidRel).listFiles()?.filter { it.isFile }?.forEach { f ->
                f.copyTo(File(androidDir, f.name), overwrite = true)
            }
            val androidMeta = File(androidDir, "meta.json")
            if (!androidMeta.isFile) throw IOException("Android meta.json がありません")

            // 2. Linux glibc Vulkan driver half
            val linuxSrc = File(work, linuxRel)
            val soFile = linuxSrc.listFiles()?.firstOrNull { it.isFile && isDriverLibrary(it.name) }
                ?: throw IOException("Linux Vulkan ドライバ (.so) が見つかりません")
            val storedName = storedLinuxLibName(soFile.name)
            val linuxDir = File(linuxDriversRoot(context), "dd-linux-$safeId")
            linuxDir.deleteRecursively()
            linuxDir.mkdirs()
            val dstSo = File(linuxDir, storedName)
            soFile.copyTo(dstSo, overwrite = true)
            runCatching { Os.chmod(dstSo.absolutePath, 0b111_101_101) }
            if (!isAarch64Elf(dstSo)) throw IOException("$storedName は AArch64 ELF ではありません")
            if (!containsAscii(dstSo, "libc.so.6")) throw IOException("$storedName は glibc ドライバではありません")

            val srcMeta = File(linuxSrc, "meta.json").takeIf { it.isFile }
                ?.let { runCatching { json.parseToJsonElement(it.readText()).jsonObject }.getOrNull() }
            val displayBuffers = srcMeta?.get("displayBuffers")?.jsonPrimitive?.booleanOrNull ?: false
            val icdJson = """
                {
                  "file_format_version": "1.0.0",
                  "ICD": {
                    "library_path": "${dstSo.absolutePath}",
                    "api_version": "1.1.274"
                  }
                }
            """.trimIndent()
            File(linuxDir, "icd.json").writeText(icdJson)
            val linuxMeta = """
                {
                  "schemaVersion": 1,
                  "kind": "linux-vulkan-icd",
                  "name": "$tag",
                  "libc": "glibc",
                  "displayBuffers": $displayBuffers,
                  "libraryName": "$storedName"
                }
            """.trimIndent()
            File(linuxDir, "meta.json").writeText(linuxMeta)

            return savePair(
                context = context,
                id = safeId,
                tag = tag,
                source = source,
                androidId = androidDir.name,
                linuxId = linuxDir.name,
                displayBuffers = displayBuffers,
            )
        } finally {
            work.deleteRecursively()
        }
    }

    private fun installSingleLinuxZip(context: Context, zipFile: File, idRaw: String): String {
        val id = sanitizeId(idRaw)
        val linuxDir = File(linuxDriversRoot(context), id).apply { deleteRecursively(); mkdirs() }
        var soName: String? = null
        var displayBuffers = false
        ZipInputStream(FileInputStream(zipFile)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) continue
                val base = File(entry.name).name
                if (isDriverLibrary(base) && soName == null) {
                    val dst = File(linuxDir, storedLinuxLibName(base))
                    FileOutputStream(dst).use { out -> zis.copyTo(out) }
                    runCatching { Os.chmod(dst.absolutePath, 0b111_101_101) }
                    soName = dst.name
                } else if (base == "meta.json") {
                    val txt = zis.readBytes().toString(StandardCharsets.UTF_8)
                    val obj = runCatching { json.parseToJsonElement(txt).jsonObject }.getOrNull()
                    displayBuffers = obj?.get("displayBuffers")?.jsonPrimitive?.booleanOrNull ?: false
                }
            }
        }
        val finalSo = soName ?: throw IOException("Linux ドライバ (.so) が含まれていません")
        val dstSo = File(linuxDir, finalSo)
        if (!isAarch64Elf(dstSo) || !containsAscii(dstSo, "libc.so.6")) {
            linuxDir.deleteRecursively()
            throw IOException("無効な Linux glibc ドライバです: $finalSo")
        }
        File(linuxDir, "icd.json").writeText(
            """{"file_format_version":"1.0.0","ICD":{"library_path":"${dstSo.absolutePath}","api_version":"1.1.274"}}""",
        )
        File(linuxDir, "meta.json").writeText(
            """{"schemaVersion":1,"kind":"linux-vulkan-icd","name":"$id","libc":"glibc","displayBuffers":$displayBuffers,"libraryName":"$finalSo"}""",
        )
        return id
    }

    private fun savePair(
        context: Context,
        id: String,
        tag: String,
        source: String,
        androidId: String?,
        linuxId: String?,
        displayBuffers: Boolean,
    ): DroidDeckDriverPair {
        prefs(context).edit()
            .putString(KEY_ID, id)
            .putString(KEY_TAG, tag)
            .putString(KEY_SOURCE, source)
            .putString(KEY_ANDROID_ID, androidId)
            .putString(KEY_LINUX_ID, linuxId)
            .putBoolean(KEY_DISPLAY_BUFFERS, displayBuffers)
            .apply()
        val androidDir = androidId?.let { File(androidDriversRoot(context), it) }
        val androidLib = androidDir?.let { readJsonString(File(it, "meta.json"), "libraryName") }
        val linuxIcd = linuxId?.let { File(linuxDriversRoot(context), "$it/icd.json") }
        return DroidDeckDriverPair(
            id = id,
            versionTag = tag,
            source = source,
            androidDriverDir = androidDir?.takeIf { it.isDirectory }?.absolutePath?.plus("/"),
            androidLibraryName = androidLib,
            linuxIcdPath = linuxIcd?.takeIf { it.isFile }?.absolutePath,
            rendersToDisplayBuffers = displayBuffers,
        )
    }

    private fun httpGet(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ExpressLlama-DroidDeck")
            .build()
        return http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }

    private fun downloadAndVerify(context: Context, url: String, fileName: String, expectedSha256: String): File {
        val out = File(context.cacheDir, "dd-drv-$fileName")
        val req = Request.Builder().url(url).header("User-Agent", "ExpressLlama-DroidDeck").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("ドライバ取得失敗 (HTTP ${resp.code})")
            val body = resp.body ?: throw IOException("空レスポンス")
            val digest = MessageDigest.getInstance("SHA-256")
            FileOutputStream(out).use { sink ->
                val buf = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        sink.write(buf, 0, n)
                        digest.update(buf, 0, n)
                    }
                }
            }
            if (expectedSha256.length == 64) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(expectedSha256, ignoreCase = true)) {
                    out.delete()
                    throw SecurityException("SHA-256 不一致: expected=${expectedSha256.take(12)} actual=${actual.take(12)}")
                }
            }
        }
        return out
    }

    private fun unzipSafe(zipFile: File, destDir: File) {
        val root = destDir.canonicalFile
        var total = 0L
        ZipInputStream(FileInputStream(zipFile)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) continue
                val out = File(root, entry.name).canonicalFile
                if (!out.path.startsWith(root.path + File.separator)) continue
                out.parentFile?.mkdirs()
                FileOutputStream(out).use { sink ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = zis.read(buf)
                        if (r <= 0) break
                        total += r
                        if (total > MAX_ZIP_BYTES) throw IOException("ドライバアーカイブが上限を超えています")
                        sink.write(buf, 0, r)
                    }
                }
            }
        }
    }

    private fun isDriverLibrary(base: String): Boolean =
        base.endsWith(".so") && (base.startsWith("libvulkan_freedreno") ||
            base.startsWith("libvulkan_panfrost") || base.startsWith("libvulkan_radeon"))

    private fun storedLinuxLibName(soName: String): String = when {
        soName.startsWith("libvulkan_panfrost") -> "libvulkan_panfrost.so"
        soName.startsWith("libvulkan_radeon") -> "libvulkan_radeon.so"
        else -> "libvulkan_freedreno.so"
    }

    private fun sanitizeId(raw: String): String =
        raw.trim().replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_', '.').take(64).ifEmpty { "dd-turnip" }

    private fun isAarch64Elf(f: File): Boolean = runCatching {
        FileInputStream(f).use { input ->
            val h = ByteArray(20)
            var n = 0
            while (n < h.size) {
                val r = input.read(h, n, h.size - n)
                if (r < 0) break
                n += r
            }
            n >= 20 && h[0] == 0x7f.toByte() && h[1] == 'E'.code.toByte() && h[2] == 'L'.code.toByte() &&
                h[3] == 'F'.code.toByte() && h[4] == 2.toByte() && h[5] == 1.toByte() &&
                (((h[18].toInt() and 0xff) or ((h[19].toInt() and 0xff) shl 8)) == 0xB7)
        }
    }.getOrDefault(false)

    private fun containsAscii(f: File, needle: String): Boolean = runCatching {
        val nb = needle.toByteArray(StandardCharsets.US_ASCII)
        FileInputStream(f).use { input ->
            val buf = ByteArray(1 shl 16)
            var carry = 0
            while (true) {
                val r = input.read(buf, carry, buf.size - carry)
                if (r <= 0) break
                val len = carry + r
                for (i in 0..(len - nb.size)) {
                    var ok = true
                    for (j in nb.indices) {
                        if (buf[i + j] != nb[j]) { ok = false; break }
                    }
                    if (ok) return true
                }
                carry = minOf(nb.size - 1, len)
                System.arraycopy(buf, len - carry, buf, 0, carry)
            }
        }
        false
    }.getOrDefault(false)

    private fun readJsonString(file: File, key: String): String? = runCatching {
        if (!file.isFile) return null
        json.parseToJsonElement(file.readText()).jsonObject[key]?.jsonPrimitive?.content
    }.getOrNull()

    private fun readJsonBoolean(file: File, key: String): Boolean = runCatching {
        if (!file.isFile) return false
        json.parseToJsonElement(file.readText()).jsonObject[key]?.jsonPrimitive?.booleanOrNull ?: false
    }.getOrDefault(false)
}
