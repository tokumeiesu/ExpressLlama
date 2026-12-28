package io.github.tokumeiesu.expressllama.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

class AgentScheduleWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val title = inputData.getString(KEY_TITLE) ?: "ExpressLlama スケジュールタスク"
        val prompt = inputData.getString(KEY_PROMPT).orEmpty()
        showNotification(title, prompt.take(120))
        return Result.success()
    }

    private fun showNotification(title: String, body: String) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "expressllama_scheduled_tasks"
        if (nm.getNotificationChannel(channelId) == null) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "エージェント予定タスク", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val notif = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body.ifBlank { "予定時刻になりました。ExpressLlama を開いて確認してください。" })
            .setAutoCancel(true)
            .build()
        nm.notify(title.hashCode(), notif)
    }

    companion object {
        private const val KEY_TITLE = "task_title"
        private const val KEY_PROMPT = "task_prompt"

        fun scheduleOneShot(context: Context, taskId: String, title: String, prompt: String, delaySeconds: Long) {
            val req = OneTimeWorkRequestBuilder<AgentScheduleWorker>()
                .setInitialDelay(delaySeconds.coerceAtLeast(10L), TimeUnit.SECONDS)
                .setInputData(workDataOf(KEY_TITLE to title, KEY_PROMPT to prompt))
                .addTag("agent_task_$taskId")
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("agent_task_$taskId", ExistingWorkPolicy.REPLACE, req)
        }

        fun schedulePeriodic(context: Context, taskId: String, title: String, prompt: String, intervalMinutes: Long) {
            val req = PeriodicWorkRequestBuilder<AgentScheduleWorker>(
                intervalMinutes.coerceAtLeast(15L),
                TimeUnit.MINUTES,
            )
                .setInputData(workDataOf(KEY_TITLE to title, KEY_PROMPT to prompt))
                .addTag("agent_task_$taskId")
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("agent_task_$taskId", ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun cancel(context: Context, taskId: String) {
            WorkManager.getInstance(context).cancelAllWorkByTag("agent_task_$taskId")
        }
    }
}
