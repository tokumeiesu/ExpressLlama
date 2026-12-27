package io.github.tokumeiesu.expressllama.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.github.tokumeiesu.expressllama.MainActivity

/**
 * Foreground dataSync service keeping multi-GB GGUF model and companion downloads alive
 * when ExpressLlama moves to the background or the screen turns off.
 */
class DownloadForegroundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val action = intent?.action ?: ACTION_UPDATE
        if (action == ACTION_STOP) {
            val summary = intent?.getStringExtra(EXTRA_TEXT)
            if (!summary.isNullOrBlank()) {
                postFinishedNotification(summary)
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "モデルをダウンロード中"
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: "バックグラウンドで継続中…"
        val progress = intent?.getIntExtra(EXTRA_PROGRESS, -1) ?: -1
        val notification = buildProgressNotification(title, text, progress)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        postFinishedNotification("OSの時間制限によりダウンロードが一時停止しました。アプリを開くと再開できます。")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "ExpressLlama モデルダウンロード",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    DONE_CHANNEL_ID,
                    "ExpressLlama ダウンロード完了",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
    }

    private fun buildProgressNotification(title: String, text: String, progress: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress.coerceIn(0, 100), progress < 0)
            .setContentIntent(openIntent)
            .build()
    }

    private fun postFinishedNotification(summary: String) {
        val nm = getSystemService(NotificationManager::class.java)
        val openIntent = PendingIntent.getActivity(
            this,
            11,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, DONE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("ExpressLlama")
            .setContentText(summary)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        runCatching { nm.notify(DONE_NOTIFICATION_ID, notification) }
    }

    companion object {
        private const val CHANNEL_ID = "express_llama_downloads"
        private const val DONE_CHANNEL_ID = "express_llama_downloads_done"
        private const val NOTIFICATION_ID = 1002
        private const val DONE_NOTIFICATION_ID = 1003
        private const val ACTION_UPDATE = "io.github.tokumeiesu.expressllama.DOWNLOAD_UPDATE"
        private const val ACTION_STOP = "io.github.tokumeiesu.expressllama.DOWNLOAD_STOP"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_TEXT = "text"
        private const val EXTRA_PROGRESS = "progress"

        fun updateProgress(context: Context, title: String, text: String, progressPercent: Int) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_TEXT, text)
                putExtra(EXTRA_PROGRESS, progressPercent)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context, finishedSummary: String? = null) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_STOP
                if (finishedSummary != null) putExtra(EXTRA_TEXT, finishedSummary)
            }
            runCatching {
                if (finishedSummary != null) {
                    context.startService(intent)
                } else {
                    context.stopService(Intent(context, DownloadForegroundService::class.java))
                }
            }
        }
    }
}
