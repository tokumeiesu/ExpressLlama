package io.github.tokumeiesu.expressllama.ui.screens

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.core.hf.HfModelSummary
import io.github.tokumeiesu.expressllama.core.hf.ResolvedSidecar
import io.github.tokumeiesu.expressllama.core.model.EngineCapabilities
import io.github.tokumeiesu.expressllama.core.model.FeatureDefinition
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import io.github.tokumeiesu.expressllama.core.model.RamFitLevel
import io.github.tokumeiesu.expressllama.core.model.SidecarKind
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import io.github.tokumeiesu.expressllama.data.DownloadTaskState
import io.github.tokumeiesu.expressllama.ui.ExploreMode
import io.github.tokumeiesu.expressllama.ui.ExploreSheetState
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import io.github.tokumeiesu.expressllama.ui.formatBytes

@Composable
fun ExploreScreen(
    query: String,
    exploreMode: ExploreMode,
    activeFeatures: List<FeatureDefinition>,
    selectedFeatureFilterId: String?,
    results: List<HfModelSummary>,
    isSearching: Boolean,
    hardware: HardwareProfile,
    engineCapabilities: EngineCapabilities,
    modelsDir: String,
    downloads: List<DownloadTaskState>,
    exploreSheet: ExploreSheetState?,
    viewModel: MainViewModel,
) {
    val filterChips = activeFeatures.filter { it.showAsFilterChip && !it.searchQueryToken.isNullOrBlank() }

    LaunchedEffect(Unit) {
        if (results.isEmpty()) viewModel.searchHuggingFace()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("Hugging Face モデル検索", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = exploreMode == ExploreMode.LLM,
                    onClick = { viewModel.setExploreMode(ExploreMode.LLM) },
                    label = { Text("LLM (GGUF)") },
                )
                FilterChip(
                    selected = exploreMode == ExploreMode.DIFFUSION,
                    onClick = { viewModel.setExploreMode(ExploreMode.DIFFUSION) },
                    label = { Text("Diffusion (画像生成)") },
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { viewModel.updateHfQuery(it) },
                placeholder = {
                    Text(
                        if (exploreMode == ExploreMode.DIFFUSION) "FLUX / SDXL / Qwen-Image など"
                        else "Qwen4 / Gemma 4 / モデル名など",
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                trailingIcon = {
                    IconButton(onClick = { viewModel.searchHuggingFace() }) {
                        Icon(Icons.Rounded.Search, contentDescription = "検索")
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.searchHuggingFace() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            if (exploreMode == ExploreMode.LLM) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = selectedFeatureFilterId == null,
                        onClick = { viewModel.selectHfFeatureFilter(null) },
                        label = { Text("すべて") },
                    )
                    filterChips.forEach { feat ->
                        FilterChip(
                            selected = selectedFeatureFilterId == feat.id,
                            onClick = { viewModel.selectHfFeatureFilter(feat.id) },
                            label = { Text(feat.displayName) },
                        )
                    }
                }
            }
        }

        if (downloads.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("ダウンロード (${downloads.size})", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                        if (downloads.any { it.status.name == "COMPLETED" || it.status.name == "FAILED" }) {
                            Text(
                                "完了分を消去",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { viewModel.clearFinishedDownloads() },
                            )
                        }
                    }
                    downloads.take(4).forEach { dl ->
                        val pct = (dl.progress * 100f).toInt().coerceIn(0, 100)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                dl.title,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                if (dl.status.name == "COMPLETED") "完了" else "$pct%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
            }
        }

        if (isSearching) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator(modifier = Modifier.size(44.dp))
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(results, key = { it.id }) { item ->
                    val badges = item.matchedBadges(activeFeatures)
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.openExploreRepo(item.id) },
                        shape = RoundedCornerShape(22.dp),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = item.id,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "DL ${item.downloads} · ♥ ${item.likes}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                badges.forEach { MiniBadge(it) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (exploreSheet != null) {
        ModalBottomSheet(
            onDismissRequest = { viewModel.dismissExploreSheet() },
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
                Text(exploreSheet.repoId, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                Text(
                    "保存先: ${if (exploreSheet.isDiffusion) StoragePaths.DEFAULT_SD_MODELS_DIR else modelsDir}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))

                when {
                    exploreSheet.isLoading -> Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        LoadingIndicator(modifier = Modifier.size(36.dp))
                    }

                    exploreSheet.error != null -> Text(
                        "取得エラー: ${exploreSheet.error}",
                        color = MaterialTheme.colorScheme.error,
                    )

                    exploreSheet.isDiffusion -> {
                        Text("メインモデル / 量子化を選択", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(6.dp))
                        if (exploreSheet.diffusionBundles.isEmpty()) {
                            Text("対応ファイルが見つかりませんでした。", style = MaterialTheme.typography.bodyMedium)
                        } else {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                exploreSheet.diffusionBundles.forEach { bundle ->
                                    FilterChip(
                                        selected = exploreSheet.selectedDiffusionBundle?.primaryFile?.path == bundle.primaryFile.path,
                                        onClick = { viewModel.selectExploreDiffusionBundle(bundle) },
                                        label = { Text("${bundle.label} (${formatBytes(bundle.primaryFile.sizeBytes)})") },
                                    )
                                }
                            }
                            exploreSheet.selectedDiffusionBundle?.let { bundle ->
                                val fit = hardware.estimateRamFit(bundle.primaryFile.sizeBytes)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = when (fit) {
                                        RamFitLevel.COMFORTABLE -> "この端末で余裕を持って動作します"
                                        RamFitLevel.RECOMMENDED -> "この端末で快適〜推奨サイズです"
                                        RamFitLevel.TIGHT -> "メモリ上限付近です（解像度自動制限あり）"
                                        RamFitLevel.EXCEEDS -> "この端末のメモリを超える可能性があります"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (fit == RamFitLevel.EXCEEDS) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                                )
                            }

                            Spacer(Modifier.height(14.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(10.dp))

                            Text("自動検出された同時ダウンロード・アダプタ", style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(6.dp))

                            val dPlan = exploreSheet.diffusionPlan
                            if (dPlan == null || dPlan.companions.isEmpty()) {
                                Text(
                                    "追加の VAE・テキストエンコーダ・アダプタは見つかりませんでした。",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                dPlan.companions.forEach { sc ->
                                    CompanionDownloadRow(
                                        sc = sc,
                                        checked = sc.file.downloadUrl in exploreSheet.selectedSidecarPaths,
                                        supported = true,
                                        onToggle = { viewModel.toggleExploreSidecar(sc) },
                                    )
                                }
                            }

                            Spacer(Modifier.height(16.dp))
                            val totalBytes = (exploreSheet.selectedDiffusionBundle?.primaryFile?.sizeBytes ?: 0L) +
                                (exploreSheet.diffusionPlan?.companions
                                    ?.filter { it.file.downloadUrl in exploreSheet.selectedSidecarPaths }
                                    ?.sumOf { it.file.sizeBytes } ?: 0L)
                            Button(
                                onClick = { viewModel.startSelectedDownload() },
                                enabled = exploreSheet.diffusionPlan != null,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                            ) {
                                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("まとめてダウンロード (${formatBytes(totalBytes)})")
                            }
                        }
                    }

                    exploreSheet.bundles.isEmpty() && exploreSheet.companionOnlyItems.isNotEmpty() -> {
                        Text(
                            "アダプタ / 追加ファイル単体リポジトリ",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(6.dp))
                        exploreSheet.companionOnlyItems.forEach { sc ->
                            CompanionDownloadRow(
                                sc = sc,
                                checked = sc.file.downloadUrl in exploreSheet.selectedSidecarPaths,
                                supported = engineCapabilities.supportsSidecar(sc.kind, sc.cliFlag),
                                onToggle = { viewModel.toggleExploreSidecar(sc) },
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        val totalBytes = exploreSheet.companionOnlyItems
                            .filter { it.file.downloadUrl in exploreSheet.selectedSidecarPaths }
                            .sumOf { it.file.sizeBytes }
                        Button(
                            onClick = { viewModel.startSelectedDownload() },
                            enabled = exploreSheet.selectedSidecarPaths.isNotEmpty(),
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) {
                            Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("選択ファイルをダウンロード (${formatBytes(totalBytes)})")
                        }
                    }

                    else -> {
                        Text("量子化を選択", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            exploreSheet.bundles.forEach { bundle ->
                                val shardSuffix = if (bundle.shardFiles.size > 1) " · ${bundle.shardFiles.size}分割" else ""
                                FilterChip(
                                    selected = exploreSheet.selectedBundle?.primaryFile?.path == bundle.primaryFile.path,
                                    onClick = { viewModel.selectExploreBundle(bundle) },
                                    label = { Text("${bundle.quantLabel} (${formatBytes(bundle.totalSizeBytes)}$shardSuffix)") },
                                )
                            }
                        }

                        exploreSheet.selectedBundle?.let { bundle ->
                            val fit = hardware.estimateRamFit(bundle.totalSizeBytes)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = when (fit) {
                                    RamFitLevel.COMFORTABLE -> "この端末で余裕を持って動作します"
                                    RamFitLevel.RECOMMENDED -> "この端末で快適〜推奨サイズです"
                                    RamFitLevel.TIGHT -> "メモリ上限付近です（長文時に注意）"
                                    RamFitLevel.EXCEEDS -> "この端末のメモリを超える可能性があります"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (fit == RamFitLevel.EXCEEDS) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                            )
                        }

                        Spacer(Modifier.height(14.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(10.dp))

                        Text("自動検出された同時ダウンロード・アダプタ", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(6.dp))

                        if (exploreSheet.isResolvingSidecars) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                LoadingIndicator(modifier = Modifier.size(22.dp))
                                Text("対応ファイル（${engineCapabilities.displaySummary()}）を探索中…", style = MaterialTheme.typography.bodyMedium)
                            }
                        } else {
                            val plan = exploreSheet.downloadPlan
                            if (plan?.hasEmbeddedMtp == true) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                                    Icon(Icons.Rounded.Bolt, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
                                    Spacer(Modifier.width(8.dp))
                                    Text("本体に MTP が同梱されています（追加DL不要）", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            if (plan != null && plan.sidecars.isEmpty() && !plan.hasEmbeddedMtp) {
                                Text(
                                    "追加のサイドカー・アダプタは見つかりませんでした。",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            plan?.sidecars?.forEach { sc ->
                                CompanionDownloadRow(
                                    sc = sc,
                                    isCrossRepo = sc.repoId != exploreSheet.repoId,
                                    checked = sc.file.downloadUrl in exploreSheet.selectedSidecarPaths,
                                    supported = engineCapabilities.supportsSidecar(sc.kind, sc.cliFlag),
                                    onToggle = { viewModel.toggleExploreSidecar(sc) },
                                )
                            }
                        }

                        Spacer(Modifier.height(16.dp))
                        val totalBytes = (exploreSheet.selectedBundle?.totalSizeBytes ?: 0L) +
                            (exploreSheet.downloadPlan?.sidecars
                                ?.filter { it.file.downloadUrl in exploreSheet.selectedSidecarPaths }
                                ?.sumOf { it.file.sizeBytes } ?: 0L)

                        Button(
                            onClick = { viewModel.startSelectedDownload() },
                            enabled = exploreSheet.downloadPlan != null,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) {
                            Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("まとめてダウンロード (${formatBytes(totalBytes)})")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompanionDownloadRow(
    sc: ResolvedSidecar,
    isCrossRepo: Boolean = false,
    checked: Boolean,
    supported: Boolean,
    onToggle: () -> Unit,
) {
    val fileName = sc.file.path.substringAfterLast('/')
    val icon = when (sc.kind) {
        SidecarKind.MMPROJ -> Icons.Rounded.Image
        SidecarKind.LORA_ADAPTER, SidecarKind.CONTROL_VECTOR -> Icons.Rounded.Tune
        SidecarKind.VOCODER -> Icons.Rounded.GraphicEq
        SidecarKind.OTHER_COMPANION -> Icons.Rounded.Extension
        else -> Icons.Rounded.AutoAwesome
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Icon(
            icon,
            null,
            Modifier.size(18.dp),
            tint = if (supported) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "${sc.label.ifBlank { StoragePaths.defaultLabelForSidecar(sc.kind, fileName) }} · ${formatBytes(sc.file.sizeBytes)}",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isCrossRepo) {
                    MiniBadge("別リポ・任意")
                }
                if (!supported) {
                    MiniBadge("エンジン未対応")
                } else if (!sc.cliFlag.isNullOrBlank()) {
                    MiniBadge(sc.cliFlag!!)
                }
            }
            Text(
                text = "$fileName · ${sc.reason}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MiniBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
