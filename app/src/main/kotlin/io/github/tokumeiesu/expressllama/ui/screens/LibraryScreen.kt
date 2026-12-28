package io.github.tokumeiesu.expressllama.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.core.model.BackendType
import io.github.tokumeiesu.expressllama.core.model.EngineCapabilities
import io.github.tokumeiesu.expressllama.core.model.LoadMode
import io.github.tokumeiesu.expressllama.core.model.ModelAsset
import io.github.tokumeiesu.expressllama.core.model.ModelLaunchOverrides
import io.github.tokumeiesu.expressllama.core.model.SidecarAsset
import io.github.tokumeiesu.expressllama.core.model.SidecarKind
import io.github.tokumeiesu.expressllama.core.model.SpeculativeMode
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import io.github.tokumeiesu.expressllama.core.runtime.SdModelBundle
import io.github.tokumeiesu.expressllama.data.AppSettings
import io.github.tokumeiesu.expressllama.data.DownloadStatus
import io.github.tokumeiesu.expressllama.data.DownloadTaskState
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import io.github.tokumeiesu.expressllama.ui.formatBytes
import java.util.Locale

@Composable
fun LibraryScreen(
    models: List<ModelAsset>,
    sdModels: List<SdModelBundle>,
    downloads: List<DownloadTaskState>,
    settings: AppSettings,
    engineCapabilities: EngineCapabilities,
    viewModel: MainViewModel,
    onLoaded: () -> Unit,
) {
    var editingModel by remember { mutableStateOf<ModelAsset?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("モデルライブラリ", style = MaterialTheme.typography.headlineSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.FolderOpen, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            settings.modelsDir,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = { viewModel.scanModels() }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "再スキャン")
                }
            }
        }

        if (downloads.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("ダウンロード状況", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (downloads.any { it.status == DownloadStatus.COMPLETED }) {
                        TextButton(onClick = { viewModel.clearFinishedDownloads() }) {
                            Icon(Icons.Rounded.ClearAll, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("完了を消去")
                        }
                    }
                }
            }
            items(downloads, key = { it.id }) { task ->
                ElevatedCard(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${task.title} · ${task.label}", style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = when (task.status) {
                                        DownloadStatus.QUEUED -> "待機中"
                                        DownloadStatus.DOWNLOADING -> "${formatBytes(task.downloadedBytes)} / ${formatBytes(task.totalBytes)}"
                                        DownloadStatus.PAUSED -> "一時停止 (${formatBytes(task.downloadedBytes)} / ${formatBytes(task.totalBytes)})"
                                        DownloadStatus.COMPLETED -> "完了 (${formatBytes(task.totalBytes)})"
                                        DownloadStatus.FAILED -> "エラー: ${task.error.orEmpty()}"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (task.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            when (task.status) {
                                DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                                    IconButton(onClick = { viewModel.pauseDownload(task.id) }) {
                                        Icon(Icons.Rounded.Pause, contentDescription = "一時停止")
                                    }
                                }
                                DownloadStatus.PAUSED, DownloadStatus.FAILED -> {
                                    IconButton(onClick = { viewModel.resumeOrRetryDownload(task.id) }) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = "再開")
                                    }
                                }
                                DownloadStatus.COMPLETED -> Unit
                            }
                            IconButton(onClick = { viewModel.removeDownload(task.id) }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "削除")
                            }
                        }
                        if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.QUEUED || task.status == DownloadStatus.PAUSED) {
                            Spacer(Modifier.height(6.dp))
                            LinearWavyProgressIndicator(
                                progress = { task.progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        item {
            Text("保存済み LLM モデル (${models.size})", style = MaterialTheme.typography.titleMedium)
        }

        if (models.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "このフォルダに .gguf ファイルを置くか、「モデル検索」からダウンロードすると自動で認識します（分割 GGUF・DFlash2・MTP・LoRA・Control Vector・mmproj を自動分類）。",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            Text("Diffusion モデル (${sdModels.size}) — ${StoragePaths.DEFAULT_SD_MODELS_DIR}", style = MaterialTheme.typography.titleMedium)
        }
        if (sdModels.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "Download/ExpressLlama/sd に .safetensors / .gguf を配置するか、「モデル検索」→「Diffusion」タブから追加できます。",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(sdModels, key = { it.primaryPath }) { sd ->
                ElevatedCard(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(sd.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(formatBytes(sd.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = {
                            viewModel.selectSdModel(sd.primaryPath)
                            viewModel.notify("画像生成モデルを選択しました: ${sd.name}")
                            onLoaded()
                        }) { Text("選択") }
                    }
                }
            }
        }

        items(models, key = { it.id }) { model ->
            val preview = viewModel.previewConfigFor(model)
            ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(model.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        buildString {
                            append(formatBytes(model.totalSizeBytes))
                            if (model.lazyDiskBytes > 0L) {
                                append(" (RAM約 ${formatBytes(model.estimatedResidentBytes)} + UFS遅延 ${formatBytes(model.lazyDiskBytes)})")
                            }
                            append(" · ")
                            append(model.quantLabel.ifBlank { model.quantKind.name })
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (model.hasMissingShards) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "分割ファイル不足 (${model.shardPaths.size}/${model.expectedShardCount}) — 全シャードを同じフォルダに配置してください",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (preview != null) {
                            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Bolt, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        "自動: ${preview.badgeLabel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                            }
                        }
                        if (model.isMoe) TagChip("MoE")
                        if (model.hasPerLayerEmbeddingsOrEngram) TagChip("UFS遅延読込")
                        if (model.hasEmbeddedMtp) TagChip("同梱MTP")
                        val groupedKinds = model.sidecars.groupBy { it.kind }
                        groupedKinds.forEach { (kind, list) ->
                            val short = when (kind) {
                                SidecarKind.LORA_ADAPTER -> if (list.size > 1) "LoRA ×${list.size}" else "LoRA"
                                SidecarKind.CONTROL_VECTOR -> if (list.size > 1) "CVec ×${list.size}" else "Control Vector"
                                SidecarKind.MMPROJ -> "mmproj"
                                SidecarKind.DRAFT_DFLASH2 -> "DFlash2"
                                SidecarKind.DRAFT_DFLASH -> "DFlash"
                                SidecarKind.DRAFT_DSPARK -> "DSpark"
                                SidecarKind.MTP_HEAD -> "MTP"
                                SidecarKind.VOCODER -> "Vocoder"
                                else -> kind.name
                            }
                            TagChip(short)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                viewModel.loadModel(model)
                                onLoaded()
                            },
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("使う")
                        }
                        OutlinedButton(
                            onClick = { editingModel = model },
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("オプション")
                        }
                    }
                }
            }
        }
    }

    editingModel?.let { model ->
        val existing = settings.modelOverrides[model.id] ?: ModelLaunchOverrides()
        var backend by remember { mutableStateOf(existing.backend) }
        var spec by remember { mutableStateOf(existing.speculative) }
        var loadMode by remember { mutableStateOf(existing.loadMode) }
        var customArgs by remember { mutableStateOf(existing.customArgs) }

        val initialEnabled = remember(model.id, existing) {
            existing.enabledSidecarPaths?.toSet() ?: model.sidecars.filter { sc ->
                when (sc.kind) {
                    SidecarKind.MMPROJ -> true
                    SidecarKind.LORA_ADAPTER -> sc.fileName.contains("repair", ignoreCase = true)
                    SidecarKind.DRAFT_DFLASH2, SidecarKind.DRAFT_DFLASH, SidecarKind.DRAFT_DSPARK, SidecarKind.MTP_HEAD -> true
                    else -> false
                }
            }.map { it.filePath }.toSet()
        }
        var enabledPaths by remember { mutableStateOf(initialEnabled) }
        val scalesMap = remember(model.id, existing) {
            mutableStateMapOf<String, Float>().apply { putAll(existing.sidecarScales) }
        }

        ModalBottomSheet(
            onDismissRequest = { editingModel = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 28.dp),
            ) {
                Text("詳細オプション（任意）", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                Text(
                    "通常は「自動」のままで最適な NPU / GPU と DFlash2・MTP・Repair LoRA を連携します。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (model.sidecars.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(10.dp))
                    Text("同梱ファイル・アダプタ連携", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    model.sidecars.forEach { sc ->
                        CompanionToggleRow(
                            sc = sc,
                            checked = sc.filePath in enabledPaths,
                            supported = engineCapabilities.supportsSidecar(sc.kind, sc.cliFlag),
                            scale = scalesMap[sc.filePath] ?: 1.0f,
                            onCheckedChange = { on ->
                                enabledPaths = if (on) enabledPaths + sc.filePath else enabledPaths - sc.filePath
                            },
                            onScaleChange = { scalesMap[sc.filePath] = it },
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))
                Text("バックエンド", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BackendType.entries.forEach { b ->
                        FilterChip(selected = backend == b, onClick = { backend = b }, label = { Text(b.name) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("高速化（投機デコード）", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpeculativeMode.entries.forEach { sm ->
                        FilterChip(selected = spec == sm, onClick = { spec = sm }, label = { Text(sm.name) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("読み込み方式 (--load-mode)", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LoadMode.entries.forEach { lm ->
                        FilterChip(selected = loadMode == lm, onClick = { loadMode = lm }, label = { Text(lm.cliValue) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = customArgs,
                    onValueChange = { customArgs = it },
                    label = { Text("追加引数（任意）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = {
                        viewModel.saveModelOverride(
                            model.id,
                            existing.copy(
                                backend = backend,
                                speculative = spec,
                                loadMode = loadMode,
                                customArgs = customArgs,
                                enabledSidecarPaths = enabledPaths.toList(),
                                sidecarScales = scalesMap.toMap(),
                            ),
                        )
                        editingModel = null
                    },
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("保存")
                }
            }
        }
    }
}

@Composable
private fun CompanionToggleRow(
    sc: SidecarAsset,
    checked: Boolean,
    supported: Boolean,
    scale: Float,
    onCheckedChange: (Boolean) -> Unit,
    onScaleChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = checked, onCheckedChange = onCheckedChange)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${sc.label.ifBlank { StoragePaths.defaultLabelForSidecar(sc.kind, sc.fileName) }} (${formatBytes(sc.sizeBytes)})",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(sc.fileName)
                        if (!sc.cliFlag.isNullOrBlank()) append(" · ${sc.cliFlag}")
                        if (!supported) append(" (エンジン未対応)")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (supported) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (checked && sc.supportsScaling) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 48.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "適用強度 ${"%.2f".format(Locale.US, scale)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(86.dp),
                )
                Slider(
                    value = scale,
                    onValueChange = onScaleChange,
                    valueRange = 0.1f..2.0f,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TagChip(label: String) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
