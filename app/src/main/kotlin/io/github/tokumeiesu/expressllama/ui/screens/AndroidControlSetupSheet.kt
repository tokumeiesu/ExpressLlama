package io.github.tokumeiesu.expressllama.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.core.runtime.AndroidControlBackend
import io.github.tokumeiesu.expressllama.core.runtime.AndroidControlBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AndroidControlSetupSheet(
    adbTarget: String,
    onSaveAdbTarget: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val bridge = remember(ctx) { AndroidControlBridge(ctx) }
    var targetInput by remember(adbTarget) { mutableStateOf(adbTarget.ifBlank { "127.0.0.1:5555" }) }
    var status by remember { mutableStateOf(bridge.probeStatus(adbTarget)) }
    var testResult by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Android 操作セットアップ (ARTEMIS / Shizuku / ADB)", style = MaterialTheme.typography.titleLarge)
            Text(
                "AI エージェントが画面取得・タップ・スワイプ・文字入力・アプリ起動を端末単体で行うための安全な権限ガイドです。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Live detection badges
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusBadgeRow("Root (su)", status.rootAvailable, if (status.rootAvailable) "利用可" else "未検出")
                    StatusBadgeRow(
                        "Shizuku",
                        status.shizukuReady,
                        when {
                            status.shizukuReady -> "利用可"
                            status.shizukuInstalled -> "導入済（rish未配置）"
                            else -> "未インストール"
                        },
                    )
                    StatusBadgeRow(
                        "Wireless Debugging / ADB",
                        status.adbConnected,
                        if (status.adbConnected) "接続中 (${status.adbTarget})" else if (status.adbBinaryAvailable) "未接続" else "adb未検出",
                    )
                    Text(
                        "現在の経路: ${status.activeBackend.name} — ${status.detail}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (status.activeBackend != AndroidControlBackend.NONE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                    )
                }
            }

            // Visual step-by-step guide
            StepCard(
                step = "1",
                title = "開発者向けオプションを有効化",
                body = "設定 → デバイス情報 → ビルド番号を 7 回タップして開発者向けオプションを表示します。",
            )
            StepCard(
                step = "2",
                title = "ワイヤレスデバッグを ON（または Shizuku を起動）",
                body = "下のボタンから開発者向けオプションを開き、「ワイヤレスデバッグ」を有効にして、表示された IP:ポート を確認してください。",
            )
            StepCard(
                step = "3",
                title = "接続先ポートを設定してテスト",
                body = "ペアリングは「ペア設定コードによるデバイスのペア設定」で完了後、接続ポート（例: 127.0.0.1:37521）を下に入力します。Root 端末では自動検出されます。",
            )

            Button(
                onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }.onFailure {
                        runCatching {
                            ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Rounded.DeveloperMode, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("開発者向けオプションを開く")
            }

            OutlinedTextField(
                value = targetInput,
                onValueChange = { targetInput = it },
                label = { Text("ADB 接続先 (例: 127.0.0.1:37521)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        onSaveAdbTarget(targetInput.trim())
                        status = bridge.probeStatus(targetInput.trim())
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("保存して再検出")
                }
                Button(
                    onClick = {
                        onSaveAdbTarget(targetInput.trim())
                        scope.launch {
                            status = withContext(Dispatchers.IO) { bridge.probeStatus(targetInput.trim()) }
                            val res = bridge.deviceState(targetInput.trim())
                            testResult = "[${res.backend} exit=${res.exitCode}]\n${res.output.take(360)}"
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.Security, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("接続テスト")
                }
            }

            testResult?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(msg, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(12.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun StatusBadgeRow(label: String, ok: Boolean, stateText: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(
                if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Info,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
        Text(
            stateText,
            style = MaterialTheme.typography.labelSmall,
            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StepCard(step: String, title: String, body: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    step,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
