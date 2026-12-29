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
import io.github.tokumeiesu.expressllama.data.EnginePreference
import io.github.tokumeiesu.expressllama.data.LinuxInputMode
import io.github.tokumeiesu.expressllama.mobiinfer.MobiInferEngineInfo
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
    engineModeLabel: String = "",
    backendDetail: String = "",
    installedEngines: List<InstalledEngine>,
    mobiInferInfo: MobiInferEngineInfo = MobiInferEngineInfo("v0.5.14", false, false, false),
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
                    if (engineModeLabel.isNotBlank() || backendDetail.isNotBlank()) {
                        Text(
                            strings.format("monitor.engine_mode", engineModeLabel.ifBlank { "—" }) +
                                if (backendDetail.isNotBlank()) " · $backendDetail" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("RAM", style = MaterialTheme.typography.labelLarge)
                        Text(
                            if (systemMetrics.ramTotalBytes > 0L) {
                                "${formatBytes(systemMetrics.ramUsedBytes)} / ${formatBytes(systemMetrics.ramTotalBytes)} (${systemMetrics.ramPercent}%)"
                            } else strings["monitor.measuring"],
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
                        Text(systemMetrics.cpuPercent?.let { "$it%" } ?: strings["monitor.unavailable"], style = MaterialTheme.typography.labelMedium)
                    }
                    LinearProgressIndicator(progress = { (systemMetrics.cpuPercent ?: 0) / 100f }, modifier = Modifier.fillMaxWidth())
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            "GPU (Adreno)" + if (systemMetrics.gpuSource.isNotBlank()) " (${systemMetrics.gpuSource})" else "",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            buildString {
                                append(systemMetrics.gpuPercent?.let { "$it%" } ?: if (systemMetrics.gpuClockMhz != null) strings["monitor.running"] else strings["monitor.unavailable"])
                                systemMetrics.gpuClockMhz?.let { append(" · $it MHz") }
                            },
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    LinearProgressIndicator(progress = { (systemMetrics.gpuPercent ?: 0) / 100f }, modifier = Modifier.fillMaxWidth())
                    systemMetrics.temperatureCelsius?.let { temp ->
                        Text(
                            strings.format("settings.temp_label", "%.1f".format(Locale.US, temp)),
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
                    Text(strings["settings.engine_section"], style = MaterialTheme.typography.titleMedium)
                    Text(
                        strings.format("settings.engine_summary", BuildConfig.VERSION_NAME, hardware.socModel, hardware.gpuName, formatBytes(hardware.totalRamBytes)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        buildString {
                            append(strings["settings.detected"])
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
                            strings["settings.hexagon_missing"],
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    OutlinedButton(
                        onClick = { viewModel.reoptimizeSpeed() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings["settings.reoptimize"])
                    }
                    if (settings.speedHistory.isNotEmpty()) {
                        Text(
                            strings["settings.speed_history"] + settings.speedHistory.takeLast(4).joinToString(" / ") {
                                "${it.backend.name}: ${"%.1f".format(it.tokensPerSecond)} tok/s"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (engineCapabilities.isProbed) {
                        val memCaps = buildList {
                            if (engineCapabilities.supportsFit) add("--fit")
                            if (engineCapabilities.supportsLazyMode) add("UFS lazy")
                            if (engineCapabilities.supportsMoeCacheFit) add("MoE cache")
                        }.joinToString(" / ")
                        Text(
                            strings.format(
                                "settings.llama_caps",
                                engineCapabilities.displaySummary() + if (memCaps.isNotBlank()) " · $memCaps" else "",
                                engineCapabilities.supportedFlags.size,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (sdEngine != null) {
                        Text(
                            strings.format("settings.sd_caps", diffusionCapabilities.displaySummary(), sdEngine.versionTag, diffusionCapabilities.supportedFlags.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        strings["settings.mobiinfer_note"],
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        strings["settings.engine_pref"],
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EnginePreference.entries.forEach { pref ->
                            val labelKey = when (pref) {
                                EnginePreference.AUTO -> "enum.engine_pref.auto"
                                EnginePreference.MOBIINFER_EMBEDDED -> "enum.engine_pref.mobiinfer"
                                EnginePreference.LLAMA_CPP_PLUGIN -> "enum.engine_pref.llama_cpp"
                            }
                            FilterChip(
                                selected = settings.enginePreference == pref,
                                onClick = { viewModel.updateSettings { it.copy(enginePreference = pref) } },
                                label = { Text(strings[labelKey]) },
                            )
                        }
                    }
                    Text(
                        strings.format(
                            "settings.mobiinfer_embedded_status",
                            mobiInferInfo.versionTag,
                            if (mobiInferInfo.nativeLibPresent) "✓" else "—",
                            if (mobiInferInfo.hasHexagonSkels) "HTP" else "CPU",
                            if (mobiInferInfo.hasCpuV86) "v86" else "std",
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (installedEngines.isEmpty()) {
                        Text(
                            strings["settings.no_engine"],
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
                                    Text(strings["settings.remove_plugin"])
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.checkForUpdates(silent = false) }, modifier = Modifier.weight(1f)) {
                            Text(strings["settings.check_updates"])
                        }
                        if (updates.isNotEmpty()) {
                            Button(onClick = { viewModel.startUpdate(updates.first()) }, modifier = Modifier.weight(1f)) {
                                Text("${updates.first().versionName} ${strings["update.now"]}")
                            }
                        }
                    }
                    OutlinedButton(onClick = { viewModel.refreshSidecarIndexFromGitHub() }, modifier = Modifier.fillMaxWidth()) {
                        Text(strings["settings.refresh_index"])
                    }
                    OutlinedTextField(
                        value = githubRepoInput,
                        onValueChange = { githubRepoInput = it },
                        label = { Text(strings["settings.github_repo"]) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = { viewModel.updateSettings { it.copy(githubRepo = githubRepoInput.trim()) } }) {
                        Text(strings["settings.save_repo"])
                    }
                }
            }
        }

        // Shared non-root model directory Card
        item {
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings["settings.storage_section"], style = MaterialTheme.typography.titleMedium)
                    Text(
                        strings["settings.storage_desc"],
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!viewModel.hasAllFilesAccess()) {
                        Button(onClick = { ctx.startActivity(viewModel.createAllFilesAccessIntent()) }) {
                            Text(strings["settings.grant_all_files"])
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(strings["settings.models_dir"], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(settings.modelsDir, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Button(
                        onClick = { modelsDirPicker.launch(null) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings["common.change_folder"])
                    }

                    Text(strings["settings.extra_dirs"], style = MaterialTheme.typography.labelLarge)
                    if (settings.extraScanDirs.isEmpty()) {
                        Text(
                            strings["settings.extra_dirs_empty"],
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        settings.extraScanDirs.forEach { dir ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                                ) {
                                    Text(dir, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                    IconButton(onClick = { viewModel.removeExtraScanDir(dir) }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = strings["common.delete"])
                                    }
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { extraScanDirPicker.launch(null) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings["common.add_folder"])
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(strings["settings.wifi_only"], modifier = Modifier.weight(1f))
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
                    Text(strings["settings.server_section"], style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(strings["settings.expose_lan"], modifier = Modifier.weight(1f))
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
                                    viewModel.notify(strings["common.copied"])
                                },
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = strings["common.copy"])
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
                    Text(strings["settings.accel_section"], style = MaterialTheme.typography.titleMedium)
                    Text(
                        strings.format("settings.accel_desc", engineCapabilities.displaySummary()),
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
                    Text(strings["settings.spec_list"], style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    Text(strings["settings.embedded_section"], style = MaterialTheme.typography.titleMedium)
                    Text(
                        strings.format("settings.linux_runtime", linuxStatus.statusDetail),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        strings.format("settings.linux_desc", StoragePaths.DEFAULT_LINUX_DIR),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = { viewModel.refreshDroidDeckDrivers() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings["settings.refresh_drivers"])
                    }
                    Text(strings["settings.linux_input_mode"], style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinuxInputMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.linuxInputMode == mode,
                                onClick = { viewModel.setLinuxInputMode(mode) },
                                label = { Text(strings["enum.linux_input.${mode.name.lowercase()}"]) },
                            )
                        }
                    }
                    Text(
                        strings.format("settings.sd_runtime", sdEngine?.let { "${it.versionTag} · ${diffusionCapabilities.displaySummary()}" } ?: strings["chat.sd_preparing"]),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        strings["settings.sd_desc"],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        strings.format("settings.whisper_runtime", whisperEngine?.let { "${it.versionTag} · ${whisperModels.size}" } ?: strings["chat.sd_preparing"]),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        strings.format("settings.whisper_desc", StoragePaths.DEFAULT_WHISPER_MODELS_DIR),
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
                    Text(strings["settings.mcp_section"], style = MaterialTheme.typography.titleMedium)
                    Text(
                        strings["settings.mcp_desc"],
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
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = strings["common.delete"])
                            }
                        }
                    }
                    OutlinedTextField(value = mcpName, onValueChange = { mcpName = it }, label = { Text(strings["settings.mcp_name"]) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = mcpUrl, onValueChange = { mcpUrl = it }, label = { Text(strings["settings.mcp_url"]) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            if (mcpName.isNotBlank() && mcpUrl.isNotBlank()) {
                                viewModel.addMcpServer(mcpName, mcpUrl)
                                mcpName = ""; mcpUrl = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(strings["settings.mcp_add"]) }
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
            val initialTemp = if (selectedModel != null) {
                perModelOverride.temperature ?: settings.temperature
            } else {
                settings.temperature
            }

            var tempSlider by remember(selectedModelId, initialTemp) { mutableFloatStateOf(initialTemp) }

            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(strings["settings.gen_section"], style = MaterialTheme.typography.titleMedium)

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
                                        text = if (selectedModel != null) strings["settings.target_model"] else strings["settings.target_scope"],
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = selectedModel?.displayName ?: strings["settings.global_default_empty"],
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = strings["chat.model_select"])
                            }
                        }
                        DropdownMenu(
                            expanded = modelMenuExpanded,
                            onDismissRequest = { modelMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(strings["settings.global_default"]) },
                                onClick = {
                                    selectedModelId = null
                                    modelMenuExpanded = false
                                },
                            )
                            models.forEach { m ->
                                val cap = viewModel.maxTokensLimitFor(m)
                                DropdownMenuItem(
                                    text = { Text("${m.displayName} (${"%,d".format(Locale.US, cap)})") },
                                    onClick = {
                                        selectedModelId = m.id
                                        modelMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    Text(
                        strings["settings.max_tokens_moved"],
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
                        label = { Text(strings["settings.sys_prompt"]) },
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
                                    viewModel.notify(strings["common.save"])
                                } else {
                                    viewModel.updateSettings {
                                        it.copy(
                                            systemPrompt = sysPromptInput,
                                            temperature = tempSlider,
                                        )
                                    }
                                    viewModel.notify(strings["common.save"])
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (selectedModel != null) strings["settings.save_model_gen"] else strings["settings.save_gen"])
                        }
                        if (selectedModel != null && (perModelOverride.maxTokens > 0 || perModelOverride.temperature != null)) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.saveModelOverride(
                                        selectedModel.id,
                                        perModelOverride.copy(maxTokens = 0, temperature = null),
                                    )
                                },
                            ) {
                                Text(strings["settings.reset_default"])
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
                    Text(strings["settings.diag_section"], style = MaterialTheme.typography.titleMedium)
                    Text(
                        strings.format("settings.diag_count", settings.failureHistory.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(viewModel.buildDiagnosticReport()))
                                viewModel.notify(strings["common.copied"])
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(strings["settings.diag_copy"])
                        }
                        OutlinedButton(
                            onClick = { viewModel.clearFailureHistory() },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(strings["settings.diag_reset"])
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(viewModel.buildLinuxDiagnosticReport()))
                            viewModel.notify(strings["linux.log_copied"])
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings["settings.linux_diag_copy"])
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
                        strings["settings.android_control_desc"],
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
                                label = { Text(strings["enum.color_theme.${ct.name.lowercase()}"]) },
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
                                label = { Text(strings["enum.theme_mode.${mode.name.lowercase()}"]) },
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
                        label = { Text(strings["settings.hf_token"]) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = { viewModel.updateSettings { it.copy(hfToken = hfTokenInput.trim()) } }) {
                        Text(strings["settings.save_token"])
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(strings["settings.auto_update_notif"], modifier = Modifier.weight(1f))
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
