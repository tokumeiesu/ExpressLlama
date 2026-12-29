package io.github.tokumeiesu.expressllama.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.core.hf.HfModelSummary
import io.github.tokumeiesu.expressllama.core.hf.HfSortOption
import io.github.tokumeiesu.expressllama.core.hf.ResolvedSidecar
import io.github.tokumeiesu.expressllama.ui.components.MarkdownText
import io.github.tokumeiesu.expressllama.core.model.EngineCapabilities
import io.github.tokumeiesu.expressllama.core.model.FeatureDefinition
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import io.github.tokumeiesu.expressllama.core.model.ModelAsset
import io.github.tokumeiesu.expressllama.core.model.ModelLaunchOverrides
import io.github.tokumeiesu.expressllama.core.model.RamFitLevel
import io.github.tokumeiesu.expressllama.core.model.SidecarKind
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import io.github.tokumeiesu.expressllama.core.runtime.SdCompanionInventory
import io.github.tokumeiesu.expressllama.core.runtime.SdModelBundle
import io.github.tokumeiesu.expressllama.data.AppSettings
import io.github.tokumeiesu.expressllama.data.DownloadStatus
import io.github.tokumeiesu.expressllama.data.DownloadTaskState
import io.github.tokumeiesu.expressllama.ui.ExploreMode
import io.github.tokumeiesu.expressllama.ui.ExploreSheetState
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import io.github.tokumeiesu.expressllama.ui.formatBytes
import io.github.tokumeiesu.expressllama.ui.i18n.LocalStrings

@Composable
fun ExploreScreen(
    query: String,
    authorQuery: String,
    sortOption: HfSortOption,
    exploreMode: ExploreMode,
    activeFeatures: List<FeatureDefinition>,
    selectedFeatureFilterId: String?,
    results: List<HfModelSummary>,
    isSearching: Boolean,
    hardware: HardwareProfile,
    engineCapabilities: EngineCapabilities,
    modelsDir: String,
    localModels: List<ModelAsset>,
    sdModels: List<SdModelBundle>,
    sdCompanionInventory: SdCompanionInventory = SdCompanionInventory(),
    selectedSdModelPath: String?,
    settings: AppSettings,
    downloads: List<DownloadTaskState>,
    exploreSheet: ExploreSheetState?,
    showMenuButton: Boolean = false,
    onOpenSidebar: () -> Unit = {},
    viewModel: MainViewModel,
    onModelSelectedForChat: () -> Unit = {},
) {
    val strings = LocalStrings.current
    val filterChips = activeFeatures.filter { it.showAsFilterChip && !it.searchQueryToken.isNullOrBlank() }
    var editingModel by remember { mutableStateOf<ModelAsset?>(null) }
    var editingSdModel by remember { mutableStateOf<SdModelBundle?>(null) }
    var pendingDeleteLlm by remember { mutableStateOf<ModelAsset?>(null) }
    var pendingDeleteSd by remember { mutableStateOf<SdModelBundle?>(null) }
    var pendingDeleteSingleFile by remember { mutableStateOf<Triple<String, String, Long>?>(null) }
    var showSortMenu by remember { mutableStateOf(false) }
    val unattachedCompanions by viewModel.unattachedCompanions.collectAsState()

    LaunchedEffect(exploreMode) {
        if (exploreMode != ExploreMode.DOWNLOADED && results.isEmpty()) viewModel.searchHuggingFace()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (showMenuButton) {
                    FilledIconButton(
                        onClick = onOpenSidebar,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    ) {
                        Icon(Icons.Rounded.Menu, contentDescription = strings["nav.open_sidebar"])
                    }
                }
                Text(
                    strings["explore.title"],
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = exploreMode == ExploreMode.LLM,
                    onClick = { viewModel.setExploreMode(ExploreMode.LLM) },
                    label = { Text(strings["explore.tab_llm"]) },
                )
                FilterChip(
                    selected = exploreMode == ExploreMode.DIFFUSION,
                    onClick = { viewModel.setExploreMode(ExploreMode.DIFFUSION) },
                    label = { Text(strings["explore.tab_diffusion"]) },
                )
                FilterChip(
                    selected = exploreMode == ExploreMode.DOWNLOADED,
                    onClick = {
                        viewModel.setExploreMode(ExploreMode.DOWNLOADED)
                        viewModel.scanModels()
                        viewModel.refreshSdModels()
                    },
                    label = { Text("${strings["explore.tab_downloaded"]} (${localModels.size + sdModels.size})") },
                )
            }
            if (exploreMode != ExploreMode.DOWNLOADED) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { viewModel.updateHfQuery(it) },
                        placeholder = {
                            Text(
                                if (exploreMode == ExploreMode.DIFFUSION) strings["explore.search_placeholder_sd"]
                                else strings["explore.search_placeholder"],
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(24.dp),
                        trailingIcon = {
                            IconButton(onClick = { viewModel.searchHuggingFace() }) {
                                Icon(Icons.Rounded.Search, contentDescription = strings["common.search"])
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { viewModel.searchHuggingFace() }),
                        modifier = Modifier.weight(1f),
                    )
                    Box {
                        Surface(
                            onClick = { showSortMenu = true },
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.SwapVert, null, Modifier.size(17.dp))
                                Text(
                                    strings.format("explore.sort_prefix", sortOption.label),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            HfSortOption.entries.forEach { opt ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            opt.label,
                                            color = if (opt == sortOption) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    onClick = {
                                        viewModel.selectHfSortOption(opt)
                                        showSortMenu = false
                                    },
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (exploreMode == ExploreMode.LLM) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = selectedFeatureFilterId == null,
                            onClick = { viewModel.selectHfFeatureFilter(null) },
                            label = { Text(strings["common.all"]) },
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
        }

        if (downloads.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(strings.format("explore.downloads_title", downloads.size), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                        if (downloads.any { it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.FAILED }) {
                            Text(
                                strings["common.clear_done"],
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { viewModel.clearFinishedDownloads() },
                            )
                        }
                    }
                    downloads.forEach { dl ->
                        val pct = (dl.progress * 100f).toInt().coerceIn(0, 100)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        dl.fileName,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = when (dl.status) {
                                            DownloadStatus.QUEUED -> "${dl.label} · ${strings["explore.dl_queued"]}"
                                            DownloadStatus.DOWNLOADING -> "${dl.label} · ${formatBytes(dl.downloadedBytes)} / ${formatBytes(dl.totalBytes)} ($pct%)"
                                            DownloadStatus.PAUSED -> "${dl.label} · ${strings["explore.dl_paused"]} ($pct%)"
                                            DownloadStatus.COMPLETED -> "${dl.label} · ${strings["explore.dl_done"]} (${formatBytes(dl.totalBytes)})"
                                            DownloadStatus.FAILED -> "${dl.label} · ${strings.format("explore.dl_error", dl.error.orEmpty())}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (dl.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                when (dl.status) {
                                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                                        IconButton(onClick = { viewModel.pauseDownload(dl.id) }, modifier = Modifier.size(30.dp)) {
                                            Icon(Icons.Rounded.Pause, contentDescription = strings["common.pause"], modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    DownloadStatus.PAUSED, DownloadStatus.FAILED -> {
                                        IconButton(onClick = { viewModel.resumeOrRetryDownload(dl.id) }, modifier = Modifier.size(30.dp)) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = strings["common.resume"], modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    DownloadStatus.COMPLETED -> Unit
                                }
                                IconButton(onClick = { viewModel.removeDownload(dl.id) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = strings["common.delete"], modifier = Modifier.size(16.dp))
                                }
                            }
                            if (dl.status == DownloadStatus.DOWNLOADING || dl.status == DownloadStatus.QUEUED || dl.status == DownloadStatus.PAUSED) {
                                LinearWavyProgressIndicator(
                                    progress = { dl.progress },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (exploreMode == ExploreMode.DOWNLOADED) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val allFilesOk by viewModel.allFilesAccessGranted.collectAsState()
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!allFilesOk) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Rounded.Security, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                                    Text(
                                        strings["explore.all_files_title"],
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                                Text(
                                    strings["explore.all_files_desc"],
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Button(
                                    onClick = { ctx.startActivity(viewModel.createAllFilesAccessIntent()) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(strings["settings.grant_all_files"])
                                }
                            }
                        }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.FolderOpen, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            modelsDir,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            viewModel.scanModels()
                            viewModel.refreshSdModels()
                        }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = strings["common.rescan"])
                        }
                    }
                }
                item {
                    Text(strings.format("explore.llm_models", localModels.size), style = MaterialTheme.typography.titleMedium)
                }
                if (localModels.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                strings["explore.llm_empty"],
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                } else {
                    items(localModels, key = { "llm-${it.id}" }) { model ->
                        val preview = viewModel.previewConfigFor(model)
                        val isActive = model.id == settings.activeModelId
                        ElevatedCard(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        model.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (isActive) {
                                        Icon(Icons.Rounded.Check, contentDescription = strings["common.selected"], tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                    }
                                }
                                Text(
                                    buildString {
                                        append(formatBytes(model.totalSizeBytes))
                                        if (model.lazyDiskBytes > 0L) append(" (${strings.format("chat.lazy_ufs", formatBytes(model.lazyDiskBytes))})")
                                        if (model.quantLabel.isNotBlank()) append(" · ${model.quantLabel}")
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    model.primaryFilePath,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (model.hasMissingShards) {
                                    Text(
                                        "${strings["explore.missing_shards"]} (${model.shardPaths.size}/${model.expectedShardCount})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (preview != null) ModelTagChip(strings.format("chat.auto_prefix", preview.badgeLabel))
                                    if (model.isMoe) ModelTagChip("MoE")
                                    if (model.hasPerLayerEmbeddingsOrEngram) ModelTagChip("UFS")
                                    if (model.hasEmbeddedMtp) ModelTagChip("MTP")
                                    model.sidecars.groupBy { it.kind }.forEach { (kind, list) ->
                                        ModelTagChip(if (list.size > 1) "${kind.name} ×${list.size}" else kind.name)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Button(
                                        onClick = {
                                            viewModel.loadModel(model)
                                            onModelSelectedForChat()
                                        },
                                        shape = RoundedCornerShape(20.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(strings["explore.use_model"])
                                    }
                                    OutlinedButton(
                                        onClick = { editingModel = model },
                                        shape = RoundedCornerShape(20.dp),
                                    ) {
                                        Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(strings["common.settings"])
                                    }
                                    IconButton(onClick = { pendingDeleteLlm = model }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = strings["common.delete"], tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                if (model.sidecars.isNotEmpty()) {
                                    HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                                    Text(
                                        strings.format("explore.companion_files_label", model.sidecars.size),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    model.sidecars.forEach { sc ->
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainer,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        sc.fileName,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        "${sc.kind.name} · ${formatBytes(sc.sizeBytes)}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        pendingDeleteSingleFile = Triple(sc.filePath, sc.fileName, sc.sizeBytes)
                                                    },
                                                    modifier = Modifier.size(34.dp),
                                                ) {
                                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = strings["common.delete"], modifier = Modifier.size(18.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    Spacer(Modifier.height(6.dp))
                    Text(strings.format("explore.sd_models", sdModels.size), style = MaterialTheme.typography.titleMedium)
                }
                if (sdModels.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                strings.format("explore.sd_empty", StoragePaths.DEFAULT_SD_MODELS_DIR),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                } else {
                    items(sdModels, key = { "sd-${it.primaryPath}" }) { sd ->
                        val isSelected = sd.primaryPath == selectedSdModelPath
                        val sdCompanions = buildList {
                            sd.vaePath?.let { add("VAE" to it) }
                            sd.taesdPath?.let { add("TAESD" to it) }
                            sd.llmPath?.let { add("TextEncoder" to it) }
                            sd.clipLPath?.let { add("CLIP-L" to it) }
                            sd.t5xxlPath?.let { add("T5XXL" to it) }
                        }.distinctBy { it.second }
                        ElevatedCard(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Palette, null, tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(sd.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${strings["explore.main_model_label"]} · ${formatBytes(sd.sizeBytes)} · ${if (sd.isStandaloneDiffusion) "Standalone" else "Checkpoint"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.secondary,
                                        )
                                        Text(
                                            sd.primaryPath,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Button(onClick = {
                                        viewModel.selectSdModel(sd.primaryPath)
                                        viewModel.notify(sd.name)
                                    }) {
                                        Text(if (isSelected) strings["common.selected"] else strings["common.select"])
                                    }
                                    IconButton(onClick = { editingSdModel = sd }) {
                                        Icon(Icons.Rounded.Tune, contentDescription = strings["common.settings"], tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { pendingDeleteSd = sd }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = strings["common.delete"], tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                if (sdCompanions.isNotEmpty()) {
                                    HorizontalDivider(modifier = Modifier.padding(top = 2.dp))
                                    Text(
                                        strings.format("explore.companion_files_label", sdCompanions.size),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    sdCompanions.forEach { (kindLabel, cPath) ->
                                        val cFile = remember(cPath) { java.io.File(cPath) }
                                        val cSize = remember(cPath) { runCatching { cFile.length() }.getOrDefault(0L) }
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainer,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        cFile.name,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        "$kindLabel · ${formatBytes(cSize)}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        pendingDeleteSingleFile = Triple(cPath, cFile.name, cSize)
                                                    },
                                                    modifier = Modifier.size(34.dp),
                                                ) {
                                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = strings["common.delete"], modifier = Modifier.size(18.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (unattachedCompanions.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            strings.format("explore.unattached_companions", unattachedCompanions.size),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    items(unattachedCompanions, key = { "extra-${it.filePath}" }) { extra ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        extra.fileName,
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${extra.category} · ${formatBytes(extra.sizeBytes)}" +
                                            if (extra.folderName.isNotBlank()) " · ${extra.folderName}" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        pendingDeleteSingleFile = Triple(extra.filePath, extra.fileName, extra.sizeBytes)
                                    },
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = strings["common.delete"], tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        } else if (isSearching) {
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

    editingModel?.let { model ->
        ModelOptionsSheet(
            model = model,
            existing = settings.modelOverrides[model.id] ?: ModelLaunchOverrides(),
            engineCapabilities = engineCapabilities,
            onSave = { updated ->
                viewModel.saveModelOverride(model.id, updated)
                editingModel = null
                viewModel.notify(strings["common.save"])
            },
            onDismiss = { editingModel = null },
        )
    }

    pendingDeleteLlm?.let { model ->
        val mainFiles = (listOf(model.primaryFilePath) + model.shardPaths).distinct()
        AlertDialog(
            onDismissRequest = { pendingDeleteLlm = null },
            title = { Text(strings["explore.delete_main_only_title"]) },
            text = {
                Text(
                    buildString {
                        appendLine(strings.format("explore.delete_main_only_body", model.displayName, formatBytes(model.totalSizeBytes)))
                        appendLine()
                        mainFiles.take(6).forEach { appendLine("• ${it.substringAfterLast('/')}") }
                        if (mainFiles.size > 6) appendLine("…+${mainFiles.size - 6}")
                    }.trim(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteMainModelOnly(model)
                        pendingDeleteLlm = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(strings["explore.delete_confirm"])
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteLlm = null }) {
                    Text(strings["common.cancel"])
                }
            },
        )
    }

    pendingDeleteSd?.let { sd ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSd = null },
            title = { Text(strings["explore.delete_main_only_title"]) },
            text = {
                Text(
                    buildString {
                        appendLine(strings.format("explore.delete_main_only_body", sd.name, formatBytes(sd.sizeBytes)))
                        appendLine()
                        appendLine("• ${sd.primaryPath.substringAfterLast('/')}")
                    }.trim(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteSdMainModelOnly(sd)
                        pendingDeleteSd = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(strings["explore.delete_confirm"])
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSd = null }) {
                    Text(strings["common.cancel"])
                }
            },
        )
    }

    pendingDeleteSingleFile?.let { (filePath, fileName, sizeBytes) ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSingleFile = null },
            title = { Text(strings["explore.delete_single_title"]) },
            text = {
                Text(strings.format("explore.delete_single_body", fileName, formatBytes(sizeBytes)))
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteSingleAssetFile(filePath, fileName)
                        pendingDeleteSingleFile = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(strings["explore.delete_confirm"])
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSingleFile = null }) {
                    Text(strings["common.cancel"])
                }
            },
        )
    }

    if (exploreSheet != null) {
        var sheetTab by remember(exploreSheet.repoId) { mutableIntStateOf(0) }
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
                    strings.format("explore.dest_prefix", if (exploreSheet.isDiffusion) StoragePaths.DEFAULT_SD_MODELS_DIR else modelsDir),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                PrimaryTabRow(selectedTabIndex = sheetTab) {
                    Tab(selected = sheetTab == 0, onClick = { sheetTab = 0 }, text = { Text(strings["explore.tab_files"]) })
                    Tab(selected = sheetTab == 1, onClick = { sheetTab = 1 }, text = { Text(strings["explore.tab_readme"]) })
                }
                Spacer(Modifier.height(12.dp))

                if (sheetTab == 1) {
                    when {
                        exploreSheet.isLoadingReadme -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            LoadingIndicator(modifier = Modifier.size(32.dp))
                        }
                        exploreSheet.readmeMarkdown.isNullOrBlank() -> Text(
                            strings["explore.readme_failed"],
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> MarkdownText(
                            markdown = exploreSheet.readmeMarkdown.take(32_000),
                            textColor = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    return@Column
                }

                when {
                    exploreSheet.isLoading -> Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        LoadingIndicator(modifier = Modifier.size(36.dp))
                    }

                    exploreSheet.error != null -> Text(
                        strings.format("explore.fetch_error", exploreSheet.error.orEmpty()),
                        color = MaterialTheme.colorScheme.error,
                    )

                    exploreSheet.isDiffusion -> {
                        if (exploreSheet.allExtraFiles.isNotEmpty() && exploreSheet.diffusionBundles.isNotEmpty()) {
                            FilterChip(
                                selected = exploreSheet.individualOnlyMode,
                                onClick = { viewModel.toggleIndividualOnlyMode() },
                                label = { Text(strings["explore.individual_only_toggle"]) },
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        if (!exploreSheet.individualOnlyMode) {
                            Text(strings["explore.select_sd_quant"], style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(6.dp))
                            if (exploreSheet.diffusionBundles.isEmpty()) {
                                Text(strings["explore.no_files"], style = MaterialTheme.typography.bodyMedium)
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    exploreSheet.diffusionBundles.forEach { bundle ->
                                        val selected = exploreSheet.selectedDiffusionBundle?.primaryFile?.path == bundle.primaryFile.path
                                        Surface(
                                            onClick = { viewModel.selectExploreDiffusionBundle(bundle) },
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                            border = BorderStroke(
                                                1.dp,
                                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                            ),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        bundle.primaryFile.path.substringAfterLast('/'),
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                                    )
                                                    Text(
                                                        formatBytes(bundle.primaryFile.sizeBytes),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                                if (selected) {
                                                    Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                                exploreSheet.selectedDiffusionBundle?.let { bundle ->
                                    val fit = hardware.estimateRamFit(bundle.primaryFile.sizeBytes)
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = when (fit) {
                                            RamFitLevel.COMFORTABLE -> strings["explore.fit_comfortable"]
                                            RamFitLevel.RECOMMENDED -> strings["explore.fit_recommended"]
                                            RamFitLevel.TIGHT -> strings["explore.fit_tight"]
                                            RamFitLevel.EXCEEDS -> strings["explore.fit_exceeds"]
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (fit == RamFitLevel.EXCEEDS) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                                    )
                                }

                                Spacer(Modifier.height(14.dp))
                                HorizontalDivider()
                                Spacer(Modifier.height(10.dp))

                                Text(strings["explore.companions_title"], style = MaterialTheme.typography.labelLarge)
                                Spacer(Modifier.height(6.dp))

                                val dPlan = exploreSheet.diffusionPlan
                                if (dPlan == null || dPlan.companions.isEmpty()) {
                                    Text(
                                        strings["explore.sd_companions_empty"],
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
                            }
                        }

                        if (exploreSheet.allExtraFiles.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(10.dp))
                            Text(strings["explore.other_files_title"], style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(6.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                exploreSheet.allExtraFiles.forEach { f ->
                                    val checked = f.downloadUrl in exploreSheet.selectedExtraFileUrls
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { viewModel.toggleExploreExtraFile(f) }
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(checked = checked, onCheckedChange = { viewModel.toggleExploreExtraFile(f) })
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                f.path.substringAfterLast('/'),
                                                style = MaterialTheme.typography.bodyMedium,
                                            )
                                            Text(
                                                buildString {
                                                    append(formatBytes(f.sizeBytes))
                                                    if (f.path.contains('/')) append(" · ${f.path.substringBeforeLast('/')}")
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))
                        val extraFilesPicked = exploreSheet.allExtraFiles.filter { it.downloadUrl in exploreSheet.selectedExtraFileUrls }
                        if (exploreSheet.individualOnlyMode) {
                            val totalBytes = extraFilesPicked.sumOf { it.sizeBytes }
                            Button(
                                onClick = { viewModel.startSelectedDownload() },
                                enabled = extraFilesPicked.isNotEmpty(),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                            ) {
                                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(strings.format("explore.download_individual", extraFilesPicked.size, formatBytes(totalBytes)))
                            }
                        } else {
                            val totalBytes = (exploreSheet.selectedDiffusionBundle?.primaryFile?.sizeBytes ?: 0L) +
                                (exploreSheet.diffusionPlan?.companions
                                    ?.filter { it.file.downloadUrl in exploreSheet.selectedSidecarPaths }
                                    ?.sumOf { it.file.sizeBytes } ?: 0L) +
                                extraFilesPicked.sumOf { it.sizeBytes }
                            Button(
                                onClick = { viewModel.startSelectedDownload() },
                                enabled = exploreSheet.diffusionPlan != null,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                            ) {
                                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(strings.format("explore.download_bundle", formatBytes(totalBytes)))
                            }
                        }
                    }

                    exploreSheet.bundles.isEmpty() && exploreSheet.companionOnlyItems.isNotEmpty() -> {
                        Text(
                            strings["explore.companion_repo"],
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
                            Text(strings.format("explore.download_selected", formatBytes(totalBytes)))
                        }
                    }

                    else -> {
                        if (exploreSheet.allExtraFiles.isNotEmpty() && exploreSheet.bundles.isNotEmpty()) {
                            FilterChip(
                                selected = exploreSheet.individualOnlyMode,
                                onClick = { viewModel.toggleIndividualOnlyMode() },
                                label = { Text(strings["explore.individual_only_toggle"]) },
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        if (!exploreSheet.individualOnlyMode) {
                            Text(strings.format("explore.select_quant", exploreSheet.bundles.size), style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(6.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                exploreSheet.bundles.forEach { bundle ->
                                    val selected = exploreSheet.selectedBundle?.primaryFile?.path == bundle.primaryFile.path
                                    val shardSuffix = if (bundle.shardFiles.size > 1) " · ${bundle.shardFiles.size}p" else ""
                                    val fit = hardware.estimateRamFit(bundle.totalSizeBytes)
                                    Surface(
                                        onClick = { viewModel.selectExploreBundle(bundle) },
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                        ),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    bundle.primaryFile.path.substringAfterLast('/'),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                                )
                                                Text(
                                                    "${formatBytes(bundle.totalSizeBytes)}$shardSuffix",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (fit == RamFitLevel.EXCEEDS) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            if (selected) {
                                                Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }

                            exploreSheet.selectedBundle?.let { bundle ->
                                val fit = hardware.estimateRamFit(bundle.totalSizeBytes)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = when (fit) {
                                        RamFitLevel.COMFORTABLE -> strings["explore.fit_comfortable"]
                                        RamFitLevel.RECOMMENDED -> strings["explore.fit_recommended"]
                                        RamFitLevel.TIGHT -> strings["explore.fit_tight"]
                                        RamFitLevel.EXCEEDS -> strings["explore.fit_exceeds"]
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (fit == RamFitLevel.EXCEEDS) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                                )
                            }

                            Spacer(Modifier.height(14.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(10.dp))

                            Text(strings["explore.companions_title"], style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(6.dp))

                            if (exploreSheet.isResolvingSidecars) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    LoadingIndicator(modifier = Modifier.size(22.dp))
                                    Text(strings.format("explore.resolving_sidecars", engineCapabilities.displaySummary()), style = MaterialTheme.typography.bodyMedium)
                                }
                            } else {
                                val plan = exploreSheet.downloadPlan
                                if (plan?.hasEmbeddedMtp == true) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                                        Icon(Icons.Rounded.Bolt, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
                                        Spacer(Modifier.width(8.dp))
                                        Text(strings["explore.mtp_embedded"], style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                if (plan != null && plan.sidecars.isEmpty() && !plan.hasEmbeddedMtp) {
                                    Text(
                                        strings["explore.companions_empty"],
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
                        }

                        if (exploreSheet.allExtraFiles.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(10.dp))
                            Text(strings["explore.other_files_title"], style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(6.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                exploreSheet.allExtraFiles.forEach { f ->
                                    val checked = f.downloadUrl in exploreSheet.selectedExtraFileUrls
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { viewModel.toggleExploreExtraFile(f) }
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(checked = checked, onCheckedChange = { viewModel.toggleExploreExtraFile(f) })
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                f.path.substringAfterLast('/'),
                                                style = MaterialTheme.typography.bodyMedium,
                                            )
                                            Text(
                                                buildString {
                                                    append(formatBytes(f.sizeBytes))
                                                    if (f.path.contains('/')) append(" · ${f.path.substringBeforeLast('/')}")
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))
                        val extraFilesPicked = exploreSheet.allExtraFiles.filter { it.downloadUrl in exploreSheet.selectedExtraFileUrls }
                        if (exploreSheet.individualOnlyMode) {
                            val totalBytes = extraFilesPicked.sumOf { it.sizeBytes }
                            Button(
                                onClick = { viewModel.startSelectedDownload() },
                                enabled = extraFilesPicked.isNotEmpty(),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                            ) {
                                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(strings.format("explore.download_individual", extraFilesPicked.size, formatBytes(totalBytes)))
                            }
                        } else {
                            val totalBytes = (exploreSheet.selectedBundle?.totalSizeBytes ?: 0L) +
                                (exploreSheet.downloadPlan?.sidecars
                                    ?.filter { it.file.downloadUrl in exploreSheet.selectedSidecarPaths }
                                    ?.sumOf { it.file.sizeBytes } ?: 0L) +
                                extraFilesPicked.sumOf { it.sizeBytes }
                            Button(
                                onClick = { viewModel.startSelectedDownload() },
                                enabled = exploreSheet.downloadPlan != null,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                            ) {
                                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(strings.format("explore.download_bundle", formatBytes(totalBytes)))
                            }
                        }
                    }
                }
            }
        }
    }

    editingSdModel?.let { targetSd ->
        DiffusionModelOptionsSheet(
            model = targetSd,
            companionInventory = sdCompanionInventory,
            initial = settings.sdModelOverrides[targetSd.primaryPath]
                ?: io.github.tokumeiesu.expressllama.core.runtime.SdModelOverrides(),
            onSave = { ov -> viewModel.saveSdModelOverrides(targetSd.primaryPath, ov) },
            onDismiss = { editingSdModel = null },
        )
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
    val strings = LocalStrings.current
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
                    MiniBadge(strings["explore.cross_repo"])
                }
                if (!supported) {
                    MiniBadge(strings["explore.unsupported_flag"])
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
