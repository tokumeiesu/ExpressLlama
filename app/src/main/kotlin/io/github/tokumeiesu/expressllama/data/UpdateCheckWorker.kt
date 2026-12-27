package io.github.tokumeiesu.expressllama.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.tokumeiesu.expressllama.BuildConfig
import io.github.tokumeiesu.expressllama.MainActivity
import io.github.tokumeiesu.expressllama.core.runtime.EnginePluginLocator
import io.github.tokumeiesu.expressllama.core.runtime.HardwareDetector
import io.github.tokumeiesu.expressllama.core.updater.GitHubSelfUpdater
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Periodically checks GitHub Releases for newer app APKs or llama.cpp engine plugin APKs
 * and posts a gentle notification leading directly into the in-app update flow.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val settingsStore = AppSettingsStore(applicationContext)
        val settings = settingsStore.settingsFlow.first()
        if (!settings.autoCheckUpdates) return Result.success()

        val hardware = HardwareDetector(applicationContext).detectBaseProfile()
        val preferredVariant = hardware.preferredEngineVariant
        val installedBuild = EnginePluginLocator(applicationContext).find(preferredVariant)?.llamaBuild ?: 0
        val repo = settings.githubRepo.trim().ifBlank { BuildConfig.DEFAULT_GITHUB_REPO }

        val urls = listOf(
            "https://github.com/$repo/releases/download/app-latest/manifest.json",
            "https://github.com/$repo/releases/download/engine-${preferredVariant.id}-latest/manifest.json",
        )
        val updates = GitHubSelfUpdater(applicationContext).fetchUpdates(
            manifestUrls = urls,
            currentAppVersionCode = BuildConfig.VERSION_CODE,
            preferredVariant = preferredVariant,
            installedEngineBuild = installedBuild,
        )

        if (updates.isNotEmpty()) {
            postNotification(
                title = "ExpressLlama の更新があります",
                body = updates.joinToString(" / ") { "${it.label} ${it.versionName}" },
            )
        }
        return Result.success()
    }

    private fun postNotification(title: String, body: String) {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "ExpressLlama 更新通知",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
        val intent = PendingIntent.getActivity(
            applicationContext,
            100,
            Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(intent)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    companion object {
        private const val WORK_NAME = "express_llama_periodic_update_check"
        private const val CHANNEL_ID = "express_llama_updates"
        private const val NOTIFICATION_ID = 2001

        fun schedule(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
