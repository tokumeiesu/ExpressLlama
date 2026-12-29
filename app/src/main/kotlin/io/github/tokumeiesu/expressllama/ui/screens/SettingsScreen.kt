package io.github.tokumeiesu.expressllama.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.BuildConfig
import io.github.tokumeiesu.expressllama.core.model.BackendType
import io.github.tokumeiesu.expressllama.core.model.EngineCapabilities
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import io.github.tokumeiesu.expressllama.core.model.ModelAsset
import io.github.tokumeiesu.expressllama.core.model.ModelLaunchOverrides
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import io.github.tokumeiesu.expressllama.core.runtime.DiffusionCapabilities
import io.github.tokumeiesu.expressllama.core.runtime.InstalledEngine
import io.github.tokumeiesu.expressllama.core.runtime.InstalledSdEngine
import io.github.tokumeiesu.expressllama.core.runtime.InstalledWhisperEngine
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeStatus
import io.github.tokumeiesu.expressllama.core.runtime.WhisperModelInfo
import io.github.tokumeiesu.expressllama.core.updater.AvailableUpdate
import io.github.tokumeiesu.expressllama.data.AppColorTheme
import io.github.tokumeiesu.expressllama.data.AppSettings
import io.github.tokumeiesu.expressllama.data.AppThemeMode
import io.github.tokumeiesu.expressllama.data.LinuxInputMode
import io.github.tokumeiesu.expressllama.data.SystemMetrics
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import io.github.tokumeiesu.expressllama.ui.formatBytes
import io.github.tokumeiesu.expressllama.ui.i18n.LocalStrings
import io.github.tokumeiesu.expressllama.ui.i18n.LocalizedStrings
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettings,
    models: List<ModelAsset>,
    hardware: HardwareProfile,
    systemMetrics: SystemMetrics,
    installedEngines: List<InstalledEngine>,
    linuxStatus: LinuxRuntimeStatus,
    sdEngine: InstalledSdEngine?,
    whisperEngine: InstalledWhisperEngine?,
    whisperModels: List<WhisperModelInfo>,
    engineCapabilities: EngineCapabilities,
    diffusionCapabilities: DiffusionCapabilities,
    updates: List<AvailableUpdate>,
    viewModel: MainViewModel,
) {
    val ctx = LocalContext.current
    val strings = LocalStrings.current
    val availableLanguages = remember(ctx) { LocalizedStrings.availableLanguages(ctx) }
    var showAndroidControlSetup by remember { mutableStateOf(false) }
    val activeModelLazyBytes = models.firstOrNull { it.id == settings.activeModelId }?.lazyDiskBytes ?: 0L
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var modelsDirInput by remember(settings.modelsDir) { mutableStateOf(settings.modelsDir) }
    var extraDirInput by remember { mutableStateOf("") }
    var githubRepoInput by remember(settings.githubRepo) { mutableStateOf(settings.githubRepo) }
    var hfTokenInput by remember(settings.hfToken) { mutableStateOf(settings.hfToken) }
    val extraScanDirPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.addExtraScanDirFromTreeUri(uri)
    }
    val modelsDirPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.setModelsDirFromTreeUri(uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(strings["settings.title"], style = MaterialTheme.typography.headlineSmall)
        }

        // Live GPU / CPU / RAM / Temperature Monitor Card
        item {
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings["settings.monitor"], style = MaterialTheme.typography.titleMedium)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("RAM", style = MaterialTheme.typography.labelLarge)
                        Text(
                            if (systemMetrics.ramTotalBytes > 0L) {
                                "${formatBytes(systemMetrics.ramUsedBytes)} / ${formatBytes(systemMetrics.ramTotalBytes)} (${systemMetrics.ramPercent}%)"
                            } else "計測中…",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    LinearProgressIndicator(progress = { systemMetrics.ramPercent / 100f }, modifier = Modifier.fillMaxWidth())
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(strings["settings.ram_resident"], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(formatBytes(systemMetrics.processRssBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    val spilledBytes = systemMetrics.processSwapBytes + activeModelLazyBytes
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(strings["settings.ram_overflow"], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "${formatBytes(spilledBytes)} (UFS ${formatBytes(activeModelLazyBytes)} / Swap ${formatBytes(systemMetrics.processSwapBytes)})",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (spilledBytes > 0L) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("CPU" + if (systemMetrics.cpuSource.isNotBlank()) " (${systemMetrics.cpuSource})" else "", style = MaterialTheme.typography.labelLarge)
                        Text(systemMetrics.cpuPercent?.let { "$it%" } ?: "取得不可", style = MaterialTheme.typography.labelMedium)
                    }
                    LinearProgressIndicator(progress = { (systemMetrics.cpuPercent ?: 0) / 100f }, modifier = Modifier.fillMaxWidth())
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            "GPU (Adreno)" + if (systemMetrics.gpuSource.isNotBlank()) " (${systemMetrics.gpuSource})" else "",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            buildString {
                                append(systemMetrics.gpuPercent?.let { "$it%" } ?: if (systemMetrics.gpuClockMhz != null) "動作中" else "取得不可")
                                systemMetrics.gpuClockMhz?.let { append(" · $it MHz") }
                            },
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    LinearProgressIndicator(progress = { (systemMetrics.gpuPercent ?: 0) / 100f }, modifier = Modifier.fillMaxWidth())
                    systemMetrics.temperatureCelsius?.let { temp ->
                        Text(
                            "温度: ${"%.1f".format(Locale.US, temp)} °C",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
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
                    if (hardware.isSnapdragon && !hardware.hexagonProbeOk && installedEngines.isNotEmpty()) {
                        Text(
                            "Hexagon NPU が検出されませんでした。端末の FastRPC / 権限状況は下の「診断レポートをコピー」から確認できます。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    OutlinedButton(
                        onClick = { viewModel.reoptimizeSpeed() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("最速バックエンド・最新 llama.cpp と diffusion.cpp 最適化を再検出")
                    }
                    if (settings.speedHistory.isNotEmpty()) {
                        Text(
                            "実測速度履歴: " + settings.speedHistory.takeLast(4).joinToString(" / ") {
                                "${it.backend.name}: ${"%.1f".format(it.tokensPerSecond)} tok/s"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (engineCapabilities.isProbed) {
                        val memCaps = buildList {
                            if (engineCapabilities.supportsFit) add("--fit")
                            if (engineCapabilities.supportsLazyMode) add("UFS遅延")
                            if (engineCapabilities.supportsMoeCacheFit) add("MoEキャッシュ")
                        }.joinToString(" / ")
                        Text(
                            "llama.cpp 検出機能: ${engineCapabilities.displaySummary()}${if (memCaps.isNotBlank()) " · $memCaps" else ""} (${engineCapabilities.supportedFlags.size} flags)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (sdEngine != null) {
                        Text(
                            "diffusion.cpp 検出機能: ${diffusionCapabilities.displaySummary()} (${sdEngine.versionTag} / ${diffusionCapabilities.supportedFlags.size} flags)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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
                        Text("エンジン機能定義・索引を最新化")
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { viewModel.updateSettings { it.copy(modelsDir = modelsDirInput.trim()) } },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("保存先を更新")
                        }
                        Button(
                            onClick = { modelsDirPicker.launch(null) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("保存先を変更")
                        }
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                viewModel.addExtraScanDir(extraDirInput)
                                extraDirInput = ""
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("パスで追加")
                        }
                        Button(
                            onClick = { extraScanDirPicker.launch(null) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("フォルダを追加")
                        }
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

        // Optional acceleration overrides (speculative modes come dynamically from llama-server --help!)
        item {
            val dynamicSpecChoices = remember(engineCapabilities.speculativeTypes) {
                buildList {
                    add("auto" to "AUTO")
                    add("none" to "NONE")
                    engineCapabilities.speculativeTypes
                        .filter { it != "none" }
                        .forEach { st -> add(st to EngineCapabilities.formatSpecDisplayName(st)) }
                }
            }
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("アクセラレーション既定値（任意）", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "通常は「AUTO」のままにすると、端末と導入済みエンジン（${engineCapabilities.displaySummary()}）から最適な構成を自動選択します。",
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
                    Text("投機デコード方式（エンジン検出リスト）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        dynamicSpecChoices.forEach { (id, label) ->
                            FilterChip(
                                selected = settings.defaultSpeculativeTypeId == id,
                                onClick = { viewModel.updateSettings { it.copy(defaultSpeculativeTypeId = id) } },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }
        }

        // Embedded DroidDeck Linux Desktop & diffusion.cpp runtime status
        item {
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("内蔵ランタイム（Linux・diffusion.cpp・whisper.cpp）", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "DroidDeck Linux デスクトップ（GPL-3.0 内蔵）: ${linuxStatus.statusDetail}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        "サイドバーの「Linux」を開くと即座に DroidDeck ハードウェア描画デスクトップが起動します。共有フォルダ: ${StoragePaths.DEFAULT_LINUX_DIR}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = { viewModel.refreshDroidDeckDrivers() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("DroidDeck 最新 GPU ドライバを確認・自動更新")
                    }
                    Text("Linux 操作モード（マウス接続は常時自動対応）", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinuxInputMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.linuxInputMode == mode,
                                onClick = { viewModel.setLinuxInputMode(mode) },
                                label = { Text(mode.label) },
                            )
                        }
                    }
                    Text(
                        "diffusion.cpp（MIT 内蔵）: ${sdEngine?.let { "${it.versionTag} · ${diffusionCapabilities.displaySummary()}" } ?: "CI リリース版で自動内蔵"}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        "diffusion.cpp は本体アプリに完全内蔵されており、llama.cpp と同じ更新周期（1日2回）で最新コミットを自動追従します。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "whisper.cpp（MIT 内蔵）: ${whisperEngine?.let { "${it.versionTag} · モデル ${whisperModels.size}件" } ?: "CI リリース版で自動内蔵"}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        "音声入力モデル保存先: ${StoragePaths.DEFAULT_WHISPER_MODELS_DIR}（初回マイク押下時に ggml-base.bin を自動取得）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // MCP Servers (moved from chat sheet to Settings)
        item {
            var mcpName by remember { mutableStateOf("") }
            var mcpUrl by remember { mutableStateOf("") }
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("MCP サーバー設定", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "HTTP JSON-RPC 2.0 MCP サーバーを追加すると、エージェントの call_mcp_tool から自動連携できます。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    settings.mcpServers.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(s.name, style = MaterialTheme.typography.labelLarge)
                                Text(s.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { viewModel.removeMcpServer(s.id) }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "削除")
                            }
                        }
                    }
                    OutlinedTextField(value = mcpName, onValueChange = { mcpName = it }, label = { Text("サーバー名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = mcpUrl, onValueChange = { mcpUrl = it }, label = { Text("URL (http/https)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            if (mcpName.isNotBlank() && mcpUrl.isNotBlank()) {
                                viewModel.addMcpServer(mcpName, mcpUrl)
                                mcpName = ""; mcpUrl = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("MCP サーバーを追加") }
                }
            }
        }

        // System prompt & per-model temperature (max output tokens is unified in the chat composer context sheet!)
        item {
            var sysPromptInput by remember(settings.systemPrompt) { mutableStateOf(settings.systemPrompt) }
            var selectedModelId by remember(models, settings.activeModelId) {
                mutableStateOf(
                    when {
                        settings.activeModelId != null && models.any { it.id == settings.activeModelId } -> settings.activeModelId
                        models.isNotEmpty() -> models.first().id
                        else -> null
                    },
                )
            }
            var modelMenuExpanded by remember { mutableStateOf(false) }
            val selectedModel = models.firstOrNull { it.id == selectedModelId }
            val perModelOverride = selectedModel?.id?.let { settings.modelOverrides[it] } ?: ModelLaunchOverrides()
            val sliderMax = viewModel.maxTokensLimitFor(selectedModel).coerceAtLeast(128)
            val initialMaxTokens = if (selectedModel != null) {
                (perModelOverride.maxTokens.takeIf { it > 0 } ?: settings.maxTokens).coerceIn(64, sliderMax)
            } else {
                settings.maxTokens.coerceIn(64, sliderMax)
            }
            val initialTemp = if (selectedModel != null) {
                perModelOverride.temperature ?: settings.temperature
            } else {
                settings.temperature
            }

            var tempSlider by remember(selectedModelId, initialTemp) { mutableFloatStateOf(initialTemp) }
            var maxTokensSlider by remember(selectedModelId, initialMaxTokens, sliderMax) {
                mutableFloatStateOf(initialMaxTokens.toFloat())
            }

            LaunchedEffect(sliderMax) {
                if (maxTokensSlider > sliderMax.toFloat()) {
                    maxTokensSlider = sliderMax.toFloat()
                }
            }

            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("生成パラメータ・モデル別設定", style = MaterialTheme.typography.titleMedium)

                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            onClick = { modelMenuExpanded = true },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (selectedModel != null) "対象モデル" else "対象範囲",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = selectedModel?.displayName ?: "全体既定（モデル未導入）",
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "モデル選択")
                            }
                        }
                        DropdownMenu(
                            expanded = modelMenuExpanded,
                            onDismissRequest = { modelMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("全体既定（全モデル共通）") },
                                onClick = {
                                    selectedModelId = null
                                    modelMenuExpanded = false
                                },
                            )
                            models.forEach { m ->
                                val cap = viewModel.maxTokensLimitFor(m)
                                DropdownMenuItem(
                                    text = { Text("${m.displayName} (上限 ${"%,d".format(Locale.US, cap)})") },
                                    onClick = {
                                        selectedModelId = m.id
                                        modelMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    Text(
                        "最大出力トークン数とコンテキスト上限は、チャット入力欄の「使用量 / 上限」ピルからいつでも一括変更できます。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Text("Temperature: ${"%.2f".format(Locale.US, tempSlider)}", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = tempSlider,
                        onValueChange = { tempSlider = it },
                        valueRange = 0f..1.5f,
                    )

                    OutlinedTextField(
                        value = sysPromptInput,
                        onValueChange = { sysPromptInput = it },
                        label = { Text("システムプロンプト（共通）") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (selectedModel != null) {
                                    viewModel.saveModelOverride(
                                        selectedModel.id,
                                        perModelOverride.copy(temperature = tempSlider),
                                    )
                                    viewModel.updateSettings { it.copy(systemPrompt = sysPromptInput) }
                                    viewModel.notify("${selectedModel.displayName} の生成設定を保存しました")
                                } else {
                                    viewModel.updateSettings {
                                        it.copy(
                                            systemPrompt = sysPromptInput,
                                            temperature = tempSlider,
                                        )
                                    }
                                    viewModel.notify("全体既定の生成設定を保存しました")
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (selectedModel != null) "このモデルの設定を保存" else "生成設定を保存")
                        }
                        if (selectedModel != null && (perModelOverride.maxTokens > 0 || perModelOverride.temperature != null)) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.saveModelOverride(
                                        selectedModel.id,
                                        perModelOverride.copy(maxTokens = 0, temperature = null),
                                    )
                                    viewModel.notify("全体既定値に戻しました")
                                },
                            ) {
                                Text("既定に戻す")
                            }
                        }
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
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(viewModel.buildLinuxDiagnosticReport()))
                            viewModel.notify("Linux 診断ログをコピーしました")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Linux 診断ログをコピー")
                    }
                }
            }
        }

        // ARTEMIS + Shizuku / Wireless Debugging Android Control Setup Card
        item {
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings["settings.android_control"], style = MaterialTheme.typography.titleMedium)
                    Text(
                        "ワイヤレスデバッグ（ADB）・Shizuku・Root のいずれかを使って AI エージェントが画面取得・タップ・入力・アプリ起動を行えるようにします。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { showAndroidControlSetup = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(strings["settings.android_control_open"])
                    }
                }
            }
        }

        // Hugging Face token, color theme, display mode & modular language selector
        item {
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(strings["settings.appearance"], style = MaterialTheme.typography.titleMedium)
                    Text(strings["settings.color_theme"], style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppColorTheme.entries.forEach { ct ->
                            FilterChip(
                                selected = settings.colorTheme == ct,
                                onClick = {
                                    viewModel.updateSettings {
                                        it.copy(
                                            colorTheme = ct,
                                            dynamicColor = (ct == AppColorTheme.DYNAMIC),
                                        )
                                    }
                                },
                                label = { Text(ct.label) },
                            )
                        }
                    }
                    Text(strings["settings.theme_mode"], style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { viewModel.updateSettings { it.copy(themeMode = mode) } },
                                label = { Text(mode.label) },
                            )
                        }
                    }
                    Text(strings["settings.language"], style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = settings.appLanguage == "auto",
                            onClick = { viewModel.updateSettings { it.copy(appLanguage = "auto") } },
                            label = { Text(strings["settings.language_auto"]) },
                        )
                        availableLanguages.forEach { opt ->
                            FilterChip(
                                selected = settings.appLanguage == opt.code,
                                onClick = { viewModel.updateSettings { it.copy(appLanguage = opt.code) } },
                                label = { Text(opt.displayName) },
                            )
                        }
                    }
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

    if (showAndroidControlSetup) {
        AndroidControlSetupSheet(
            adbTarget = settings.adbTarget,
            onSaveAdbTarget = { target -> viewModel.updateSettings { it.copy(adbTarget = target) } },
            onDismiss = { showAndroidControlSetup = false },
        )
    }
}

private fun snapTokens(raw: Float, maxCap: Int): Int {
    val step = when {
        maxCap >= 65536 -> 256
        maxCap >= 16384 -> 128
        else -> 64
    }
    val rounded = ((raw / step).roundToInt() * step).coerceIn(64, maxCap)
    return if (raw >= maxCap - step / 2f) maxCap else rounded
}
