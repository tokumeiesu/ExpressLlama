package io.github.tokumeiesu.expressllama.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.BuildConfig
import io.github.tokumeiesu.expressllama.core.model.BackendType
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import io.github.tokumeiesu.expressllama.core.model.SpeculativeMode
import io.github.tokumeiesu.expressllama.core.runtime.InstalledEngine
import io.github.tokumeiesu.expressllama.core.updater.AvailableUpdate
import io.github.tokumeiesu.expressllama.data.AppSettings
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import io.github.tokumeiesu.expressllama.ui.formatBytes

@Composable
fun SettingsScreen(
    settings: AppSettings,
    hardware: HardwareProfile,
    installedEngines: List<InstalledEngine>,
    updates: List<AvailableUpdate>,
    viewModel: MainViewModel,
) {
    val ctx = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var modelsDirInput by remember(settings.modelsDir) { mutableStateOf(settings.modelsDir) }
    var extraDirInput by remember { mutableStateOf("") }
    var githubRepoInput by remember(settings.githubRepo) { mutableStateOf(settings.githubRepo) }
    var hfTokenInput by remember(settings.hfToken) { mutableStateOf(settings.hfToken) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("設定", style = MaterialTheme.typography.headlineSmall)
        }

        // Engine & GitHub Self-Update Card
        item {
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("エンジンと更新（GitHub Releases）", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "本体: v${BuildConfig.VERSION_NAME} / 端末: ${hardware.socModel} (${hardware.gpuName}) · RAM ${formatBytes(hardware.totalRamBytes)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        buildString {
                            append("検出: ")
                            if (hardware.hexagonProbeOk) append("Hexagon ${hardware.htpArch ?: "NPU"} ")
                            if (hardware.openClProbeOk) append("OpenCL ")
                            if (hardware.vulkanProbeOk) append("Vulkan ")
                            append("CPU")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    if (installedEngines.isEmpty()) {
                        Text(
                            "エンジン Plugin APK がまだ未インストールです。下の「更新を確認」から導入してください。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    } else {
                        installedEngines.forEach { eng ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    "${eng.variant.id}: ${eng.llamaTag}",
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(onClick = { viewModel.rollbackEnginePlugin(eng.variant) }) {
                                    Text("Plugin削除")
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.checkForUpdates(silent = false) }, modifier = Modifier.weight(1f)) {
                            Text("更新を確認")
                        }
                        if (updates.isNotEmpty()) {
                            Button(onClick = { viewModel.startUpdate(updates.first()) }, modifier = Modifier.weight(1f)) {
                                Text("${updates.first().versionName} を更新")
                            }
                        }
                    }
                    OutlinedButton(onClick = { viewModel.refreshSidecarIndexFromGitHub() }, modifier = Modifier.fillMaxWidth()) {
                        Text("DFlash / MTP サイドカー索引を最新化")
                    }
                    OutlinedTextField(
                        value = githubRepoInput,
                        onValueChange = { githubRepoInput = it },
                        label = { Text("GitHub リポジトリ (owner/repo)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = { viewModel.updateSettings { it.copy(githubRepo = githubRepoInput.trim()) } }) {
                        Text("リポジトリ設定を保存")
                    }
                }
            }
        }

        // Shared non-root model directory Card
        item {
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("モデル保存先（共有フォルダ）", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "root 不要でファイラ・Termux・他アプリからもアクセスできる場所に保存します。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!viewModel.hasAllFilesAccess()) {
                        Button(onClick = { ctx.startActivity(viewModel.createAllFilesAccessIntent()) }) {
                            Text("すべてのファイルへのアクセスを許可")
                        }
                    }
                    OutlinedTextField(
                        value = modelsDirInput,
                        onValueChange = { modelsDirInput = it },
                        label = { Text("保存ディレクトリ") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = { viewModel.updateSettings { it.copy(modelsDir = modelsDirInput.trim()) } }) {
                        Text("保存先を更新")
                    }

                    if (settings.extraScanDirs.isNotEmpty()) {
                        Text("追加スキャンフォルダ", style = MaterialTheme.typography.labelLarge)
                        settings.extraScanDirs.forEach { dir ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(dir, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                IconButton(onClick = { viewModel.removeExtraScanDir(dir) }) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "削除")
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = extraDirInput,
                        onValueChange = { extraDirInput = it },
                        label = { Text("追加スキャン先（例: /storage/emulated/0/Models）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = {
                            viewModel.addExtraScanDir(extraDirInput)
                            extraDirInput = ""
                        },
                    ) {
                        Text("フォルダを追加")
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Wi-Fi 接続時のみダウンロード", modifier = Modifier.weight(1f))
                        Switch(
                            checked = settings.wifiOnlyDownloads,
                            onCheckedChange = { checked -> viewModel.updateSettings { it.copy(wifiOnlyDownloads = checked) } },
                        )
                    }
                }
            }
        }

        // Local OpenAI-compatible Server Card
        item {
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("OpenAI 互換ローカルサーバー", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("LAN 内の他端末から接続を許可", modifier = Modifier.weight(1f))
                        Switch(
                            checked = settings.exposeLanApi,
                            onCheckedChange = { checked -> viewModel.updateSettings { it.copy(exposeLanApi = checked) } },
                        )
                    }
                    Text(
                        "URL: ${viewModel.localServerEndpoint()}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    if (settings.exposeLanApi && settings.lanApiKey.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                "API Key: ${settings.lanApiKey}",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(settings.lanApiKey))
                                    viewModel.notify("API キーをコピーしました")
                                },
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "コピー")
                            }
                        }
                    }
                }
            }
        }

        // Optional acceleration overrides
        item {
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("アクセラレーション既定値（任意）", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "通常は「AUTO」のままにすると、Hexagon NPU / Adreno OpenCL / Vulkan (Mali含む) と DFlash2 / DFlash / MTP を自動選択します。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BackendType.entries.forEach { b ->
                            FilterChip(
                                selected = settings.defaultBackend == b,
                                onClick = { viewModel.updateSettings { it.copy(defaultBackend = b) } },
                                label = { Text(b.name) },
                            )
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SpeculativeMode.entries.forEach { sm ->
                            FilterChip(
                                selected = settings.defaultSpeculative == sm,
                                onClick = { viewModel.updateSettings { it.copy(defaultSpeculative = sm) } },
                                label = { Text(sm.name) },
                            )
                        }
                    }
                }
            }
        }

        // System prompt & generation parameters
        item {
            var sysPromptInput by remember(settings.systemPrompt) { mutableStateOf(settings.systemPrompt) }
            var tempInput by remember(settings.temperature) { mutableStateOf(settings.temperature) }
            var maxTokensInput by remember(settings.maxTokens) { mutableStateOf(settings.maxTokens.toString()) }

            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("生成パラメータ・システムプロンプト", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = sysPromptInput,
                        onValueChange = { sysPromptInput = it },
                        label = { Text("システムプロンプト") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Temperature: ${"%.2f".format(tempInput)}", style = MaterialTheme.typography.labelLarge)
                    androidx.compose.material3.Slider(
                        value = tempInput,
                        onValueChange = { tempInput = it },
                        valueRange = 0f..1.5f,
                    )
                    OutlinedTextField(
                        value = maxTokensInput,
                        onValueChange = { maxTokensInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("最大出力トークン数") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = {
                            viewModel.updateSettings {
                                it.copy(
                                    systemPrompt = sysPromptInput,
                                    temperature = tempInput,
                                    maxTokens = maxTokensInput.toIntOrNull()?.coerceIn(64, 16384) ?: 2048,
                                )
                            }
                            viewModel.notify("生成設定を保存しました")
                        },
                    ) {
                        Text("生成設定を保存")
                    }
                }
            }
        }

        // Diagnostics & fallback reset
        item {
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("診断・トラブルシューティング", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "記録済みフォールバック履歴: ${settings.failureHistory.size}件（エンジン更新時に自動リセットされます）",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(viewModel.buildDiagnosticReport()))
                                viewModel.notify("診断レポートをコピーしました（トークン除外済）")
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("診断レポートをコピー")
                        }
                        OutlinedButton(
                            onClick = { viewModel.clearFailureHistory() },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("履歴リセット")
                        }
                    }
                }
            }
        }

        // Hugging Face token & appearance
        item {
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Hugging Face / 外観", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = hfTokenInput,
                        onValueChange = { hfTokenInput = it },
                        label = { Text("Hugging Face トークン（Gatedモデル用・任意）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = { viewModel.updateSettings { it.copy(hfToken = hfTokenInput.trim()) } }) {
                        Text("トークンを保存")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Dynamic Color（壁紙色追従）", modifier = Modifier.weight(1f))
                        Switch(
                            checked = settings.dynamicColor,
                            onCheckedChange = { checked -> viewModel.updateSettings { it.copy(dynamicColor = checked) } },
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("バックグラウンドで更新を定期通知", modifier = Modifier.weight(1f))
                        Switch(
                            checked = settings.autoCheckUpdates,
                            onCheckedChange = { checked -> viewModel.updateSettings { it.copy(autoCheckUpdates = checked) } },
                        )
                    }
                }
            }
        }
    }
}
