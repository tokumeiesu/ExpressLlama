package io.github.tokumeiesu.expressllama.core.updater

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import io.github.tokumeiesu.expressllama.core.model.EngineVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipFile

@Serializable
data class ReleaseManifest(
    val schema: Int = 1,
    val updatedAt: String = "",
    val signerSha256: String = "",
    val app: ReleaseEntry? = null,
    val engines: Map<String, EngineReleaseEntry> = emptyMap(),
)

@Serializable
data class ReleaseEntry(
    val versionName: String,
    val versionCode: Int,
    val downloadUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val publishedAt: String = "",
    val channel: String = "stable",
    val notes: String = "",
)

@Serializable
data class EngineCapabilitiesManifest(
    val speculativeTypes: List<String> = emptyList(),
    val supportedFlags: List<String> = emptyList(),
)

@Serializable
data class EngineReleaseEntry(
    val variant: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val llamaTag: String,
    val llamaBuild: Int,
    val downloadUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val pageSize16kAligned: Boolean = false,
    val publishedAt: String = "",
    val channel: String = "nightly",
    val notes: String = "",
    val capabilities: EngineCapabilitiesManifest? = null,
)

sealed interface AvailableUpdate {
    val label: String
    val versionName: String
    val versionCode: Int
    val downloadUrl: String
    val sha256: String
    val sizeBytes: Long
    val notes: String
    val expectedSignerSha256: String

    data class AppUpdate(
        val entry: ReleaseEntry,
        override val expectedSignerSha256: String,
    ) : AvailableUpdate {
        override val label = "アプリ本体"
        override val versionName = entry.versionName
        override val versionCode = entry.versionCode
        override val downloadUrl = entry.downloadUrl
        override val sha256 = entry.sha256
        override val sizeBytes = entry.sizeBytes
        override val notes = entry.notes
    }

    data class EngineUpdate(
        val entry: EngineReleaseEntry,
        override val expectedSignerSha256: String,
    ) : AvailableUpdate {
        override val label = when (entry.variant) {
            "snapdragon" -> "llama.cpp Snapdragon エンジン"
            "vulkan" -> "llama.cpp Vulkan エンジン"
            "linux" -> "DroidDeck Linux ランタイム (GPL-3.0)"
            "sd" -> "diffusion.cpp 画像生成エンジン"
            else -> "${entry.variant} エンジン"
        }
        override val versionName = entry.llamaTag
        override val versionCode = entry.llamaBuild
        override val downloadUrl = entry.downloadUrl
        override val sha256 = entry.sha256
        override val sizeBytes = entry.sizeBytes
        override val notes = entry.notes
    }
}

/**
 * Checks GitHub Releases manifests, downloads APKs with SHA-256 + signing-certificate verification,
 * guides the user through Android's "Install unknown apps" permission, and installs via PackageInstaller.
 */
class GitHubSelfUpdater(
    private val context: Context,
    private val httpClient: OkHttpClient = OkHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun canRequestPackageInstalls(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun createUnknownSourcesSettingsIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun createUninstallEngineIntent(variant: EngineVariant): Intent =
        Intent(Intent.ACTION_DELETE, Uri.parse("package:${variant.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    suspend fun fetchUpdates(
        manifestUrls: List<String>,
        currentAppVersionCode: Int,
        preferredVariant: EngineVariant,
        installedEngineBuild: Int,
        installedLinuxBuild: Int = -1,
        installedSdBuild: Int = -1,
    ): List<AvailableUpdate> = withContext(Dispatchers.IO) {
        val updates = mutableListOf<AvailableUpdate>()
        val installedAppCert = currentAppSignerSha256()

        for (url in manifestUrls) {
            runCatching {
                val req = Request.Builder().url(url).build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val manifest = json.decodeFromString<ReleaseManifest>(resp.body?.string().orEmpty())
                    val expectedCert = installedAppCert ?: manifest.signerSha256

                    manifest.app?.let { app ->
                        if (app.versionCode > currentAppVersionCode &&
                            updates.none { it is AvailableUpdate.AppUpdate }
                        ) {
                            updates += AvailableUpdate.AppUpdate(app, expectedCert)
                        }
                    }

                    manifest.engines[preferredVariant.id]?.let { eng ->
                        if (eng.llamaBuild > installedEngineBuild &&
                            updates.none { it is AvailableUpdate.EngineUpdate && it.entry.variant == eng.variant }
                        ) {
                            updates += AvailableUpdate.EngineUpdate(eng, expectedCert)
                        }
                    }
                    manifest.engines["linux"]?.let { eng ->
                        if (installedLinuxBuild >= 0 && eng.versionCode > installedLinuxBuild &&
                            updates.none { it is AvailableUpdate.EngineUpdate && it.entry.variant == "linux" }
                        ) {
                            updates += AvailableUpdate.EngineUpdate(eng, expectedCert)
                        }
                    }
                    manifest.engines["sd"]?.let { eng ->
                        if (installedSdBuild >= 0 && eng.versionCode > installedSdBuild &&
                            updates.none { it is AvailableUpdate.EngineUpdate && it.entry.variant == "sd" }
                        ) {
                            updates += AvailableUpdate.EngineUpdate(eng, expectedCert)
                        }
                    }
                }
            }
        }
        updates
    }

    suspend fun downloadAndVerifyApk(
        update: AvailableUpdate,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "${update.versionName}-${update.sha256.take(8)}.apk")
        val tmp = File(dir, "${target.name}.part")

        val req = Request.Builder().url(update.downloadUrl).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("APK ダウンロード失敗 (HTTP ${resp.code})")
            val body = resp.body ?: throw IOException("空のレスポンスです")
            val total = body.contentLength().takeIf { it > 0 } ?: update.sizeBytes
            var readTotal = 0L
            val digest = MessageDigest.getInstance("SHA-256")
            body.byteStream().use { input ->
                tmp.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        readTotal += n
                        onProgress(readTotal, total)
                    }
                }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (update.sha256.isNotBlank() && !actualSha.equals(update.sha256, ignoreCase = true)) {
                tmp.delete()
                throw SecurityException("APK SHA-256 不一致: expected=${update.sha256} actual=$actualSha")
            }
        }

        // Verify APK signing certificate matches the installed app certificate.
        val expectedCert = update.expectedSignerSha256.lowercase().replace(":", "")
        if (expectedCert.isNotBlank()) {
            val apkCert = apkSignerSha256(tmp)
                ?: run {
                    tmp.delete()
                    throw SecurityException("APK の署名証明書を取得できませんでした")
                }
            if (!apkCert.equals(expectedCert, ignoreCase = true)) {
                tmp.delete()
                throw SecurityException("APK の署名証明書が本体アプリと一致しません")
            }
        }

        if (target.exists()) target.delete()
        tmp.renameTo(target)
        target
    }

    /**
     * Downloads an engine release archive (`.apk` ZIP or `.zip` bundle), verifies SHA-256,
     * and extracts its `arm64-v8a` `.so` libraries + `capabilities.json` directly into app-private
     * `engines/<variant>/<version>/` — ZERO Android PackageInstaller / APK installation prompt!
     */
    suspend fun downloadAndInstallEngineInApp(
        update: AvailableUpdate.EngineUpdate,
        enginesRootDir: File,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        val cacheDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val tmpArchive = File(cacheDir, "engine-${update.entry.variant}-${update.entry.llamaTag}.part")
        val req = Request.Builder().url(update.downloadUrl).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("エンジンダウンロード失敗 (HTTP ${resp.code})")
            val body = resp.body ?: throw IOException("空のレスポンスです")
            val total = body.contentLength().takeIf { it > 0 } ?: update.sizeBytes
            var readTotal = 0L
            val digest = MessageDigest.getInstance("SHA-256")
            body.byteStream().use { input ->
                tmpArchive.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        readTotal += n
                        onProgress(readTotal, total)
                    }
                }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (update.sha256.isNotBlank() && !actualSha.equals(update.sha256, ignoreCase = true)) {
                tmpArchive.delete()
                throw SecurityException("エンジン SHA-256 不一致: expected=${update.sha256} actual=$actualSha")
            }
        }

        val variantDir = File(enginesRootDir, update.entry.variant).apply { mkdirs() }
        val safeTag = update.entry.llamaTag.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        val stageDir = File(variantDir, "$safeTag.tmp")
        val finalDir = File(variantDir, safeTag)
        runCatching { stageDir.deleteRecursively() }
        stageDir.mkdirs()

        try {
            var extractedSo = 0
            ZipFile(tmpArchive).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val name = entry.name
                    val targetName = when {
                        name.startsWith("lib/arm64-v8a/") && name.endsWith(".so") -> name.substringAfterLast('/')
                        !name.contains('/') && name.endsWith(".so") -> name
                        name == "assets/capabilities.json" || name == "capabilities.json" -> "capabilities.json"
                        else -> null
                    } ?: continue
                    if (targetName.contains("..")) continue
                    val out = File(stageDir, targetName)
                    zip.getInputStream(entry).use { input ->
                        out.outputStream().use { output -> input.copyTo(output) }
                    }
                    if (targetName.endsWith(".so")) {
                        extractedSo++
                        runCatching { android.system.Os.chmod(out.absolutePath, 0b111_101_101) }
                    }
                }
            }
            if (extractedSo == 0 || !File(stageDir, "libllama_server.so").isFile) {
                throw IOException("エンジンアーカイブに libllama_server.so が含まれていません")
            }
            val backends = if (update.entry.variant == "snapdragon") "hexagon,opencl,cpu" else "vulkan,cpu"
            val meta = """{"variant":"${update.entry.variant}","packageName":"${update.entry.packageName}","llamaTag":"${update.entry.llamaTag}","llamaBuild":${update.entry.llamaBuild},"backends":"$backends"}"""
            File(stageDir, "engine-meta.json").writeText(meta)

            if (finalDir.exists()) runCatching { finalDir.deleteRecursively() }
            if (!stageDir.renameTo(finalDir)) {
                stageDir.copyRecursively(finalDir, overwrite = true)
                runCatching { stageDir.deleteRecursively() }
            }
            File(variantDir, "active.txt").writeText("$safeTag\n")
            // Clean older in-app versions to save tablet storage.
            variantDir.listFiles()?.forEach { child ->
                if (child.isDirectory && child.name != safeTag && !child.name.endsWith(".tmp")) {
                    runCatching { child.deleteRecursively() }
                }
            }
            finalDir
        } finally {
            runCatching { tmpArchive.delete() }
            runCatching { if (stageDir.exists()) stageDir.deleteRecursively() }
        }
    }

    fun installApk(apkFile: File, statusReceiverAction: String = ACTION_INSTALL_STATUS) {
        if (!canRequestPackageInstalls()) {
            throw SecurityException("提供元不明なアプリのインストール許可が必要です")
        }
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("package", 0, apkFile.length()).use { out ->
                apkFile.inputStream().use { input -> input.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallResultReceiver::class.java).apply {
                action = statusReceiverAction
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pendingIntent.intentSender)
        }
    }

    private fun currentAppSignerSha256(): String? = runCatching {
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_SIGNING_CERTIFICATES,
        )
        val cert = info.signingInfo?.apkContentsSigners?.firstOrNull() ?: return@runCatching null
        sha256Hex(cert.toByteArray())
    }.getOrNull()

    private fun apkSignerSha256(apkFile: File): String? = runCatching {
        val info = context.packageManager.getPackageArchiveInfo(
            apkFile.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES,
        )
        val cert = info?.signingInfo?.apkContentsSigners?.firstOrNull() ?: return@runCatching null
        sha256Hex(cert.toByteArray())
    }.getOrNull()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        const val ACTION_INSTALL_STATUS = "io.github.tokumeiesu.expressllama.INSTALL_STATUS"
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            confirmIntent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let {
                context.startActivity(it)
            }
        }
    }
}
