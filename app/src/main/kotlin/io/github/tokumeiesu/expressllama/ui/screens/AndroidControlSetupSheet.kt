package io.github.tokumeiesu.expressllama.ui.screens

import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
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
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import io.github.tokumeiesu.expressllama.data.WirelessPairingReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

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
    var detectedPairPort by remember { mutableIntStateOf(0) }

    // Automatically refresh status immediately when user approves the Shizuku dialog!
    DisposableEffect(Unit) {
        val permListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
            status = bridge.probeStatus(targetInput.trim())
            testResult = "Shizuku 権限状態が更新されました: ${status.detail}"
        }
        runCatching { Shizuku.addRequestPermissionResultListener(permListener) }
        onDispose { runCatching { Shizuku.removeRequestPermissionResultListener(permListener) } }
    }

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
            Text("Android 操作セットアップ", style = MaterialTheme.typography.titleLarge)
            Text(
                "Shizuku（公式 API・rish 不要） / Root / ワイヤレスデバッグ通知ペア設定 のいずれかでワンタップ有効化できます。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusBadgeRow(
                        "Shizuku (公式 API)",
                        status.shizukuBinderAlive && status.shizukuPermissionGranted,
                        when {
                            status.shizukuBinderAlive && status.shizukuPermissionGranted -> "許可済み（すぐ利用可）"
                            status.shizukuBinderAlive -> "起動中（未許可）"
                            status.shizukuInstalled -> "導入済（未起動）"
                            else -> "未インストール"
                        },
                    )
                    StatusBadgeRow("Root (su)", status.rootAvailable, if (status.rootAvailable) "利用可" else "未検出")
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

            // 1-tap Shizuku authorization (appears natively in Shizuku's authorized apps list!)
            Button(
                onClick = {
                    val msg = bridge.requestShizukuPermission()
                    status = bridge.probeStatus(targetInput.trim())
                    testResult = msg
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Rounded.Security, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Shizuku 権限を付与（1タップ）")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (status.shizukuInstalled) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                ctx.packageManager.getLaunchIntentForPackage(AndroidControlBridge.SHIZUKU_PACKAGE)?.let {
                                    ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Shizuku を開く")
                    }
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val res = bridge.requestRootAccess()
                            status = bridge.probeStatus(targetInput.trim())
                            testResult = "[root exit=${res.exitCode}] ${res.output.take(240)}"
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Root 権限を要求")
                }
            }

            // Wireless Debugging inline notification pairing (like Shizuku!)
            OutlinedButton(
                onClick = {
                    startPairingPortDiscovery(ctx) { port ->
                        detectedPairPort = port
                        WirelessPairingReceiver.showPairingNotification(ctx, port, targetInput.trim())
                    }
                    WirelessPairingReceiver.showPairingNotification(ctx, detectedPairPort, targetInput.trim())
                    testResult = "通知欄に6桁ペアリングコード入力通知を表示しました。開発者向けオプションの「ペア設定コードによるデバイスのペア設定」でコードを確認し、通知から入力してください。"
                    runCatching {
                        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Rounded.NotificationsActive, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("通知でワイヤレスデバッグをペア設定")
            }

            OutlinedButton(
                onClick = {
                    runCatching {
                        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
                label = { Text("ADB 接続先 (例: 127.0.0.1:40961)") },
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
                    Text("再検出")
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

private fun startPairingPortDiscovery(context: android.content.Context, onPortFound: (Int) -> Unit) {
    runCatching {
        val nsd = context.getSystemService(android.content.Context.NSD_SERVICE) as? NsdManager ?: return
        lateinit var discoveryListener: NsdManager.DiscoveryListener
        discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) {}
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onServiceLost(service: NsdServiceInfo?) {}
            override fun onServiceFound(service: NsdServiceInfo?) {
                service ?: return
                if (!service.serviceType.contains("adb-tls-pairing")) return
                runCatching {
                    @Suppress("DEPRECATION")
                    nsd.resolveService(
                        service,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
                            override fun onServiceResolved(serviceInfo: NsdServiceInfo?) {
                                val port = serviceInfo?.port ?: return
                                if (port in 1..65535) onPortFound(port)
                                runCatching { nsd.stopServiceDiscovery(discoveryListener) }
                            }
                        },
                    )
                }
            }
        }
        nsd.discoverServices("_adb-tls-pairing._tcp.", NsdManager.PROTOCOL_DNS_SD, discoveryListener)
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
