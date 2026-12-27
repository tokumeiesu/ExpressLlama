package io.github.tokumeiesu.expressllama.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalContext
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
    var modelsDirInput by remember(settings.modelsDir) { mutableStateOf(settings.modelsDir) }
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
                        Text("起動時に更新を自動チェック", modifier = Modifier.weight(1f))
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
