package io.github.tokumeiesu.expressllama.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import io.github.tokumeiesu.expressllama.core.runtime.AndroidControlBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Shizuku-style inline Wireless Debugging pairing notification (`RemoteInput`).
 * Users enter the 6-digit pairing code directly inside the notification shade without
 * leaving Android Developer Options!
 */
class WirelessPairingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_ADB_PAIR_REPLY) return
        val pending = goAsync()
        val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_PAIR_CODE)?.toString().orEmpty().trim()
        val port = intent.getIntExtra(EXTRA_PAIR_PORT, 0)
        val connectTarget = intent.getStringExtra(EXTRA_CONNECT_TARGET).orEmpty().ifBlank { "127.0.0.1:$port" }

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val bridge = AndroidControlBridge(context)
                val pairTarget = if (port in 1..65535) "127.0.0.1:$port" else connectTarget
                val pairRes = bridge.pairWirelessAdb(pairTarget, reply)
                val summary = if (pairRes.exitCode == 0) {
                    "ペアリング成功 ($pairTarget)\n${pairRes.output.take(120)}"
                } else {
                    "ペアリング結果 (exit=${pairRes.exitCode}): ${pairRes.output.take(180)}"
                }
                showResultNotification(context, summary)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_ADB_PAIR_REPLY = "io.github.tokumeiesu.expressllama.ACTION_ADB_PAIR_REPLY"
        const val KEY_PAIR_CODE = "adb_pair_code"
        const val EXTRA_PAIR_PORT = "extra_pair_port"
        const val EXTRA_CONNECT_TARGET = "extra_connect_target"
        private const val CHANNEL_ID = "wireless_adb_pairing"
        private const val NOTIF_ID = 41002

        fun showPairingNotification(context: Context, pairingPort: Int, targetHint: String = "") {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureChannel(nm)

            val remoteInput = RemoteInput.Builder(KEY_PAIR_CODE)
                .setLabel("6桁のペアリングコードを入力")
                .build()

            val replyIntent = Intent(context, WirelessPairingReceiver::class.java).apply {
                action = ACTION_ADB_PAIR_REPLY
                putExtra(EXTRA_PAIR_PORT, pairingPort)
                putExtra(EXTRA_CONNECT_TARGET, targetHint)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val replyPending = PendingIntent.getBroadcast(context, 0, replyIntent, flags)

            val action = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                "コードを入力してペア設定",
                replyPending,
            ).addRemoteInput(remoteInput).build()

            val body = if (pairingPort in 1..65535) {
                "ペアリングポート検出: 127.0.0.1:$pairingPort — 開発者向けオプションに表示された6桁コードを入力してください。"
            } else {
                "「ペア設定コードによるデバイスのペア設定」を開いてから6桁コードを入力してください（接続先: ${targetHint.ifBlank { "127.0.0.1" }}）。"
            }

            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle("ExpressLlama ワイヤレスデバッグ")
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .addAction(action)
                .build()
            nm.notify(NOTIF_ID, notif)
        }

        private fun showResultNotification(context: Context, message: String) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureChannel(nm)
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("ExpressLlama ワイヤレスデバッグ")
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIF_ID, notif)
        }

        private fun ensureChannel(nm: NotificationManager) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "ワイヤレスデバッグ ペア設定",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "通知から直接6桁のペアリングコードを入力して ADB 接続します"
            }
            nm.createNotificationChannel(ch)
        }
    }
}
