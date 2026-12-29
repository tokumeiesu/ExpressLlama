package io.github.tokumeiesu.expressllama.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.tokumeiesu.expressllama.core.hf.HfFileEntry
import io.github.tokumeiesu.expressllama.core.hf.ModelDownloadPlan
import io.github.tokumeiesu.expressllama.core.hf.ResolvedSidecar
import io.github.tokumeiesu.expressllama.core.model.SidecarKind
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
}

data class DownloadTaskState(
    val id: String,
    val title: String,
    val label: String,
    val destinationPath: String,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val error: String? = null,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val fileName: String
        get() = File(destinationPath).name.ifBlank { title }
}

private data class DownloadJobSpec(
    val file: HfFileEntry,
    val dest: File,
    val hfToken: String,
    val onBatchCompleted: () -> Unit,
)

/**
 * Resumable HTTP Range downloader storing model shards and auto-resolved sidecars together
 * inside the user-accessible shared directory (default /storage/emulated/0/Download/ExpressLlama/models/<owner>__<repo>/).
 * Supports pause, resume, retry, remove, Wi-Fi-only gating, and pre-download free-space checks.
 */
@Singleton
class ModelDownloadManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient = OkHttpClient()
    private val activeJobs = mutableMapOf<String, Job>()
    private val specs = mutableMapOf<String, DownloadJobSpec>()

    private val _tasks = MutableStateFlow<List<DownloadTaskState>>(emptyList())
    val tasks: StateFlow<List<DownloadTaskState>> = _tasks.asStateFlow()
    private var lastNotificationMs: Long = 0L
    private var foregroundRunning: Boolean = false

    fun availableStorageBytes(dirPath: String): Long = runCatching {
        val dir = File(dirPath).apply { mkdirs() }
        StatFs(dir.absolutePath).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    fun isOnUnmeteredWifi(): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }.getOrDefault(true)

    fun enqueuePlan(
        plan: ModelDownloadPlan,
        selectedSidecars: List<ResolvedSidecar>,
        modelsRootDir: String,
        hfToken: String,
        wifiOnly: Boolean = false,
        onBatchCompleted: () -> Unit,
    ): String? {
        if (wifiOnly && !isOnUnmeteredWifi()) {
            return "Wi-Fi 限定ダウンロードが有効です。Wi-Fi に接続するか設定を変更してください。"
        }
        val totalNeeded = plan.quantBundle.totalSizeBytes + selectedSidecars.sumOf { it.file.sizeBytes }
        val freeBytes = availableStorageBytes(modelsRootDir)
        if (freeBytes < totalNeeded + 256L * 1024 * 1024) {
            return "空き容量が不足しています（必要: 約 ${(totalNeeded / (1024 * 1024))} MB）"
        }

        val repoDir = File(StoragePaths.repoSubdir(modelsRootDir, plan.mainRepoId)).apply { mkdirs() }
        val entries = buildList<Triple<String, HfFileEntry, File>> {
            plan.quantBundle.shardFiles.forEachIndexed { idx, file ->
                val name = file.path.substringAfterLast('/')
                val label = if (plan.quantBundle.shardFiles.size > 1) {
                    "本体 (${idx + 1}/${plan.quantBundle.shardFiles.size})"
                } else {
                    "本体 · ${plan.quantBundle.quantLabel}"
                }
                add(Triple(label, file, File(repoDir, name)))
            }
            for (sc in selectedSidecars) {
                val base = sc.file.path.substringAfterLast('/')
                val destName = when (sc.kind) {
                    SidecarKind.DRAFT_DFLASH2 -> if (base.contains("dflash2", ignoreCase = true)) base else "draft-dflash2-$base"
                    SidecarKind.DRAFT_DFLASH -> if (base.contains("dflash", ignoreCase = true)) base else "draft-dflash-$base"
                    SidecarKind.DRAFT_DSPARK -> if (base.contains("dspark", ignoreCase = true)) base else "draft-dspark-$base"
                    SidecarKind.MTP_HEAD -> if (base.contains("mtp", ignoreCase = true)) base else "mtp-$base"
                    else -> base
                }
                val label = sc.label.ifBlank { StoragePaths.defaultLabelForSidecar(sc.kind, base) }
                add(Triple(label, sc.file, File(repoDir, destName)))
            }
        }

        val taskIds = entries.map { (label, file, dest) ->
            val id = UUID.randomUUID().toString()
            specs[id] = DownloadJobSpec(file, dest, hfToken, onBatchCompleted)
            val task = DownloadTaskState(
                id = id,
                title = plan.mainRepoId.substringAfterLast('/'),
                label = label,
                destinationPath = dest.absolutePath,
                totalBytes = file.sizeBytes,
            )
            _tasks.update { it + task }
            id
        }
        syncForegroundService(force = true)

        val batchJob = scope.launch {
            var allOk = true
            for (id in taskIds) {
                val spec = specs[id] ?: continue
                val ok = downloadFileResumable(id, spec.file, spec.dest, spec.hfToken)
                if (!ok) allOk = false
            }
            if (allOk) onBatchCompleted()
            syncForegroundService(force = true, finishedSummary = if (allOk) "${plan.mainRepoId.substringAfterLast('/')} のダウンロードが完了しました" else null)
        }
        taskIds.forEach { activeJobs[it] = batchJob }
        return null
    }

    fun enqueueIndividualFiles(
        repoId: String,
        files: List<HfFileEntry>,
        rootDir: String,
        hfToken: String,
        wifiOnly: Boolean,
        onBatchCompleted: () -> Unit,
    ): String? {
        if (files.isEmpty()) return "ダウンロードするファイルを選択してください。"
        if (wifiOnly && !isOnUnmeteredWifi()) return "Wi-Fi 限定ダウンロードが有効です。Wi-Fi に接続するか設定を変更してください。"
        val totalNeeded = files.sumOf { it.sizeBytes }
        val freeBytes = availableStorageBytes(rootDir)
        if (totalNeeded > 0L && freeBytes < totalNeeded + 256L * 1024 * 1024) {
            return "空き容量が不足しています（必要: 約 ${totalNeeded / (1024 * 1024)} MB）"
        }
        val destDir = File(StoragePaths.repoSubdir(rootDir, repoId)).apply { mkdirs() }
        val taskIds = files.map { f ->
            val base = f.path.substringAfterLast('/')
            val dest = File(destDir, base)
            val id = UUID.randomUUID().toString()
            specs[id] = DownloadJobSpec(f, dest, hfToken, onBatchCompleted)
            _tasks.update {
                it + DownloadTaskState(
                    id = id,
                    title = repoId.substringAfterLast('/'),
                    label = "個別 · $base",
                    destinationPath = dest.absolutePath,
                    totalBytes = f.sizeBytes,
                )
            }
            id
        }
        syncForegroundService(force = true)
        val batchJob = scope.launch {
            var allOk = true
            for (id in taskIds) {
                val spec = specs[id] ?: continue
                if (!downloadFileResumable(id, spec.file, spec.dest, spec.hfToken)) allOk = false
            }
            if (allOk) onBatchCompleted()
            syncForegroundService(
                force = true,
                finishedSummary = if (allOk) "${repoId.substringAfterLast('/')} の個別ファイル取得が完了しました" else null,
            )
        }
        taskIds.forEach { activeJobs[it] = batchJob }
        return null
    }

    fun enqueueCompanionsOnly(
        repoId: String,
        selectedSidecars: List<ResolvedSidecar>,
        modelsRootDir: String,
        hfToken: String,
        wifiOnly: Boolean = false,
        onBatchCompleted: () -> Unit,
    ): String? {
        if (selectedSidecars.isEmpty()) return "ダウンロードするファイルを選択してください"
        if (wifiOnly && !isOnUnmeteredWifi()) {
            return "Wi-Fi 限定ダウンロードが有効です。Wi-Fi に接続するか設定を変更してください。"
        }
        val totalNeeded = selectedSidecars.sumOf { it.file.sizeBytes }
        val freeBytes = availableStorageBytes(modelsRootDir)
        if (freeBytes < totalNeeded + 256L * 1024 * 1024) {
            return "空き容量が不足しています（必要: 約 ${(totalNeeded / (1024 * 1024))} MB）"
        }
        val destDir = File(StoragePaths.repoSubdir(modelsRootDir, repoId)).apply { mkdirs() }
        val taskIds = selectedSidecars.map { sc ->
            val base = sc.file.path.substringAfterLast('/')
            val dest = File(destDir, base)
            val id = UUID.randomUUID().toString()
            specs[id] = DownloadJobSpec(sc.file, dest, hfToken, onBatchCompleted)
            _tasks.update {
                it + DownloadTaskState(
                    id = id,
                    title = repoId.substringAfterLast('/'),
                    label = sc.label.ifBlank { StoragePaths.defaultLabelForSidecar(sc.kind, base) },
                    destinationPath = dest.absolutePath,
                    totalBytes = sc.file.sizeBytes,
                )
            }
            id
        }
        syncForegroundService(force = true)
        val batchJob = scope.launch {
            var allOk = true
            for (id in taskIds) {
                val spec = specs[id] ?: continue
                if (!downloadFileResumable(id, spec.file, spec.dest, spec.hfToken)) allOk = false
            }
            if (allOk) onBatchCompleted()
            syncForegroundService(force = true, finishedSummary = if (allOk) "${repoId.substringAfterLast('/')} の追加ファイル取得が完了しました" else null)
        }
        taskIds.forEach { activeJobs[it] = batchJob }
        return null
    }

    fun enqueueDiffusionFiles(
        repoId: String,
        files: List<HfFileEntry>,
        sdModelsRootDir: String = StoragePaths.DEFAULT_SD_MODELS_DIR,
        hfToken: String,
        wifiOnly: Boolean = false,
        onBatchCompleted: () -> Unit,
    ): String? {
        if (files.isEmpty()) return "ダウンロードするファイルを選択してください"
        if (wifiOnly && !isOnUnmeteredWifi()) {
            return "Wi-Fi 限定ダウンロードが有効です。Wi-Fi に接続するか設定を変更してください。"
        }
        val totalNeeded = files.sumOf { it.sizeBytes }
        val freeBytes = availableStorageBytes(sdModelsRootDir)
        if (freeBytes < totalNeeded + 256L * 1024 * 1024) {
            return "空き容量が不足しています（必要: 約 ${(totalNeeded / (1024 * 1024))} MB）"
        }
        val destDir = File(StoragePaths.repoSubdir(sdModelsRootDir, repoId)).apply { mkdirs() }
        val taskIds = files.map { f ->
            val base = f.path.substringAfterLast('/')
            val dest = File(destDir, base)
            val id = UUID.randomUUID().toString()
            specs[id] = DownloadJobSpec(f, dest, hfToken, onBatchCompleted)
            _tasks.update {
                it + DownloadTaskState(
                    id = id,
                    title = repoId.substringAfterLast('/'),
                    label = "Diffusion · $base",
                    destinationPath = dest.absolutePath,
                    totalBytes = f.sizeBytes,
                )
            }
            id
        }
        syncForegroundService(force = true)
        val batchJob = scope.launch {
            var allOk = true
            for (id in taskIds) {
                val spec = specs[id] ?: continue
                if (!downloadFileResumable(id, spec.file, spec.dest, spec.hfToken)) allOk = false
            }
            if (allOk) onBatchCompleted()
            syncForegroundService(force = true, finishedSummary = if (allOk) "${repoId.substringAfterLast('/')} (Diffusion) の取得が完了しました" else null)
        }
        taskIds.forEach { activeJobs[it] = batchJob }
        return null
    }

    fun enqueueDiffusionPlan(
        plan: io.github.tokumeiesu.expressllama.core.hf.DiffusionDownloadPlan,
        selectedCompanions: List<ResolvedSidecar>,
        sdModelsRootDir: String = StoragePaths.DEFAULT_SD_MODELS_DIR,
        hfToken: String,
        wifiOnly: Boolean = false,
        onBatchCompleted: () -> Unit,
    ): String? {
        val allEntries = listOf(plan.bundle.primaryFile) + selectedCompanions.map { it.file }
        return enqueueDiffusionFiles(
            repoId = plan.repoId,
            files = allEntries,
            sdModelsRootDir = sdModelsRootDir,
            hfToken = hfToken,
            wifiOnly = wifiOnly,
            onBatchCompleted = onBatchCompleted,
        )
    }

    fun pauseTask(taskId: String) {
        activeJobs.remove(taskId)?.cancel()
        updateTask(taskId) {
            if (it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED) {
                it.copy(status = DownloadStatus.PAUSED)
            } else it
        }
        syncForegroundService(force = true)
    }

    fun resumeOrRetryTask(taskId: String) {
        val spec = specs[taskId] ?: return
        activeJobs.remove(taskId)?.cancel()
        val job = scope.launch {
            val ok = downloadFileResumable(taskId, spec.file, spec.dest, spec.hfToken)
            if (ok) spec.onBatchCompleted()
            syncForegroundService(force = true, finishedSummary = if (ok) "ダウンロードが完了しました" else null)
        }
        activeJobs[taskId] = job
        syncForegroundService(force = true)
    }

    fun removeTask(taskId: String, deletePartFile: Boolean = true) {
        activeJobs.remove(taskId)?.cancel()
        val spec = specs.remove(taskId)
        if (deletePartFile && spec != null) {
            File(spec.dest.parentFile, "${spec.dest.name}.part").delete()
        }
        _tasks.update { list -> list.filterNot { it.id == taskId } }
        syncForegroundService(force = true)
    }

    fun clearFinished() {
        _tasks.update { list ->
            val keep = list.filter { it.status != DownloadStatus.COMPLETED }
            val removed = list.filter { it.status == DownloadStatus.COMPLETED }.map { it.id }
            removed.forEach { specs.remove(it); activeJobs.remove(it) }
            keep
        }
    }

    private suspend fun downloadFileResumable(
        id: String,
        file: HfFileEntry,
        dest: File,
        hfToken: String,
    ): Boolean {
        runCatching { dest.parentFile?.mkdirs() }
        val part = File(dest.parentFile, "${dest.name}.part")
        if (dest.exists() && file.sizeBytes > 0L && dest.length() == file.sizeBytes) {
            updateTask(id) { it.copy(downloadedBytes = dest.length(), status = DownloadStatus.COMPLETED) }
            return true
        }
        val existingBytes = if (part.exists()) part.length() else 0L
        updateTask(id) { it.copy(downloadedBytes = existingBytes, status = DownloadStatus.DOWNLOADING, error = null) }
        syncForegroundService(force = true)

        return try {
            val req = Request.Builder()
                .url(file.downloadUrl)
                .apply {
                    if (existingBytes > 0L) header("Range", "bytes=$existingBytes-")
                    if (hfToken.isNotBlank()) header("Authorization", "Bearer $hfToken")
                }
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IOException("HTTP ${resp.code}")
                }
                val append = resp.code == 206 && existingBytes > 0L
                val body = resp.body ?: throw IOException("空のレスポンス")
                val total = if (append) {
                    existingBytes + body.contentLength().coerceAtLeast(0L)
                } else {
                    body.contentLength().takeIf { it > 0L } ?: file.sizeBytes
                }

                var current = if (append) existingBytes else 0L
                FileOutputStream(part, append).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(128 * 1024)
                        var lastReport = 0L
                        while (coroutineContext.isActive) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            current += n
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 150L || current == total) {
                                lastReport = now
                                updateTask(id) { it.copy(downloadedBytes = current, totalBytes = maxOf(it.totalBytes, total)) }
                                syncForegroundService(force = false)
                            }
                        }
                    }
                }
                if (!coroutineContext.isActive) {
                    updateTask(id) { it.copy(status = DownloadStatus.PAUSED) }
                    return false
                }
                if (dest.exists()) dest.delete()
                moveRegularFile(part, dest)
                runCatching {
                    android.media.MediaScannerConnection.scanFile(
                        context,
                        arrayOf(dest.absolutePath),
                        null,
                        null,
                    )
                }
                updateTask(id) { it.copy(downloadedBytes = dest.length(), totalBytes = dest.length(), status = DownloadStatus.COMPLETED) }
                true
            }
        } catch (_: CancellationException) {
            updateTask(id) { it.copy(status = DownloadStatus.PAUSED) }
            false
        } catch (e: Exception) {
            updateTask(id) { it.copy(status = DownloadStatus.FAILED, error = e.message ?: "ダウンロードエラー") }
            false
        }
    }

    private fun syncForegroundService(force: Boolean, finishedSummary: String? = null) {
        val now = System.currentTimeMillis()
        val list = _tasks.value
        val active = list.filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
        if (active.isEmpty()) {
            if (foregroundRunning || finishedSummary != null) {
                foregroundRunning = false
                DownloadForegroundService.stop(context, finishedSummary)
            }
            return
        }
        if (!force && now - lastNotificationMs < 600L) return
        lastNotificationMs = now
        foregroundRunning = true

        val current = active.firstOrNull { it.status == DownloadStatus.DOWNLOADING } ?: active.first()
        val sumDl = active.sumOf { it.downloadedBytes }
        val sumTotal = active.sumOf { it.totalBytes }
        val percent = if (sumTotal > 0L) ((sumDl * 100L) / sumTotal).toInt().coerceIn(0, 100) else -1
        val dlMb = sumDl / (1024 * 1024)
        val totalMb = sumTotal / (1024 * 1024)
        val title = if (active.size > 1) {
            "ダウンロード中 (${active.size}件) · ${current.title}"
        } else {
            "ダウンロード中 · ${current.title}"
        }
        val text = if (sumTotal > 0L) {
            "${current.label} — $dlMb MB / $totalMb MB ($percent%)"
        } else {
            "${current.label} — $dlMb MB"
        }
        DownloadForegroundService.updateProgress(context, title, text, percent)
    }

    fun removeTasksForPaths(paths: Set<String>) {
        if (paths.isEmpty()) return
        val toRemove = _tasks.value.filter { it.destinationPath in paths }.map { it.id }
        toRemove.forEach { removeTask(it, deletePartFile = true) }
    }

    private fun moveRegularFile(part: File, dest: File) {
        if (part.renameTo(dest)) return
        try {
            java.nio.file.Files.move(
                part.toPath(),
                dest.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
            return
        } catch (_: Exception) {
        }
        part.inputStream().use { input ->
            FileOutputStream(dest).use { out -> input.copyTo(out) }
        }
        part.delete()
    }

    /** Downloads a single raw file (e.g. whisper.cpp ggml-base.bin) directly as a real file in Downloads. */
    suspend fun downloadRawFile(
        url: String,
        dest: File,
        title: String,
        label: String,
        expectedSizeBytes: Long = 0L,
    ): Result<File> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        runCatching {
            dest.parentFile?.mkdirs()
            if (dest.isFile && dest.length() > 1024L && (expectedSizeBytes <= 0L || dest.length() >= expectedSizeBytes * 98 / 100)) {
                return@runCatching dest
            }
            val id = UUID.randomUUID().toString()
            _tasks.update {
                it + DownloadTaskState(
                    id = id,
                    title = title,
                    label = label,
                    destinationPath = dest.absolutePath,
                    totalBytes = expectedSizeBytes,
                )
            }
            val ok = downloadFileResumable(
                id = id,
                file = HfFileEntry(path = dest.name, sizeBytes = expectedSizeBytes, downloadUrl = url),
                dest = dest,
                hfToken = "",
            )
            syncForegroundService(force = true, finishedSummary = if (ok) "${dest.name} を取得しました" else null)
            if (!ok) {
                val err = _tasks.value.firstOrNull { it.id == id }?.error ?: "ダウンロード失敗"
                throw IOException(err)
            }
            dest
        }
    }

    private fun updateTask(id: String, transform: (DownloadTaskState) -> DownloadTaskState) {
        _tasks.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }
}
