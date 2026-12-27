package io.github.tokumeiesu.expressllama.data

import io.github.tokumeiesu.expressllama.core.hf.HfFileEntry
import io.github.tokumeiesu.expressllama.core.hf.ModelDownloadPlan
import io.github.tokumeiesu.expressllama.core.hf.ResolvedSidecar
import io.github.tokumeiesu.expressllama.core.model.SidecarKind
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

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
}

/**
 * Resumable HTTP Range downloader storing model shards and auto-resolved sidecars together
 * inside the user-accessible shared directory (default /storage/emulated/0/Download/ExpressLlama/models/<owner>__<repo>/).
 */
@Singleton
class ModelDownloadManager @Inject constructor() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient = OkHttpClient()
    private val activeJobs = mutableMapOf<String, Job>()

    private val _tasks = MutableStateFlow<List<DownloadTaskState>>(emptyList())
    val tasks: StateFlow<List<DownloadTaskState>> = _tasks.asStateFlow()

    fun enqueuePlan(
        plan: ModelDownloadPlan,
        selectedSidecars: List<ResolvedSidecar>,
        modelsRootDir: String,
        hfToken: String,
        onBatchCompleted: () -> Unit,
    ) {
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
                val label = when (sc.kind) {
                    SidecarKind.MMPROJ -> "Vision / Audio (mmproj)"
                    SidecarKind.DRAFT_DFLASH2 -> "DFlash2 ドラフト"
                    SidecarKind.DRAFT_DFLASH -> "DFlash ドラフト"
                    SidecarKind.DRAFT_DSPARK -> "DSpark ドラフト"
                    SidecarKind.MTP_HEAD -> "MTP ヘッド"
                    SidecarKind.DRAFT_SIMPLE -> "ドラフトモデル"
                }
                add(Triple(label, sc.file, File(repoDir, destName)))
            }
        }

        val taskIds = entries.map { (label, file, dest) ->
            val id = UUID.randomUUID().toString()
            val task = DownloadTaskState(
                id = id,
                title = plan.mainRepoId.substringAfterLast('/'),
                label = label,
                destinationPath = dest.absolutePath,
                totalBytes = file.sizeBytes,
            )
            _tasks.update { it + task }
            Triple(id, file, dest)
        }

        scope.launch {
            var allOk = true
            for ((id, file, dest) in taskIds) {
                val ok = downloadFileResumable(id, file, dest, hfToken)
                if (!ok) allOk = false
            }
            if (allOk) onBatchCompleted()
        }
    }

    fun cancelTask(taskId: String) {
        activeJobs.remove(taskId)?.cancel()
        updateTask(taskId) { it.copy(status = DownloadStatus.PAUSED) }
    }

    fun clearFinished() {
        _tasks.update { list -> list.filter { it.status != DownloadStatus.COMPLETED } }
    }

    private suspend fun downloadFileResumable(
        id: String,
        file: HfFileEntry,
        dest: File,
        hfToken: String,
    ): Boolean {
        val part = File(dest.parentFile, "${dest.name}.part")
        if (dest.exists() && file.sizeBytes > 0L && dest.length() == file.sizeBytes) {
            updateTask(id) { it.copy(downloadedBytes = dest.length(), status = DownloadStatus.COMPLETED) }
            return true
        }
        val existingBytes = if (part.exists()) part.length() else 0L
        updateTask(id) { it.copy(downloadedBytes = existingBytes, status = DownloadStatus.DOWNLOADING, error = null) }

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
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            current += n
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 150L || current == total) {
                                lastReport = now
                                updateTask(id) { it.copy(downloadedBytes = current, totalBytes = maxOf(it.totalBytes, total)) }
                            }
                        }
                    }
                }
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    throw IOException("ファイル移動に失敗: ${dest.name}")
                }
                updateTask(id) { it.copy(downloadedBytes = dest.length(), totalBytes = dest.length(), status = DownloadStatus.COMPLETED) }
                true
            }
        } catch (e: Exception) {
            updateTask(id) { it.copy(status = DownloadStatus.FAILED, error = e.message ?: "ダウンロードエラー") }
            false
        }
    }

    private fun updateTask(id: String, transform: (DownloadTaskState) -> DownloadTaskState) {
        _tasks.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }
}
