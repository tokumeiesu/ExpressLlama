package io.github.tokumeiesu.expressllama.ui.screens

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import io.github.tokumeiesu.expressllama.core.model.BackendType
import io.github.tokumeiesu.expressllama.core.model.EngineCapabilities
import io.github.tokumeiesu.expressllama.core.model.LoadMode
import io.github.tokumeiesu.expressllama.core.model.ModelAsset
import io.github.tokumeiesu.expressllama.core.model.ModelLaunchOverrides
import io.github.tokumeiesu.expressllama.core.model.SidecarAsset
import io.github.tokumeiesu.expressllama.core.model.SidecarKind
import io.github.tokumeiesu.expressllama.core.model.SpeculativeMode
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import io.github.tokumeiesu.expressllama.ui.formatBytes
import io.github.tokumeiesu.expressllama.ui.i18n.LocalStrings
import java.util.Locale

/**
 * Reusable per-model launch options sheet extracted from the retired LibraryScreen.
 * Shared by ChatScreen's model picker gear button and ExploreScreen's Downloaded tab.
 */
@Composable
fun ModelOptionsSheet(
    model: ModelAsset,
    existing: ModelLaunchOverrides,
    engineCapabilities: EngineCapabilities,
    onSave: (ModelLaunchOverrides) -> Unit,
    onDismiss: () -> Unit,
) {
    var backend by remember(model.id, existing) { mutableStateOf(existing.backend) }
    var spec by remember(model.id, existing) { mutableStateOf(existing.speculative) }
    var loadMode by remember(model.id, existing) { mutableStateOf(existing.loadMode) }
    var customArgs by remember(model.id, existing) { mutableStateOf(existing.customArgs) }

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
    var enabledPaths by remember(model.id, existing) { mutableStateOf(initialEnabled) }
    var extraSidecarPaths by remember(model.id, existing) { mutableStateOf(existing.extraSidecarPaths) }
    var extraSidecarDirs by remember(model.id, existing) { mutableStateOf(existing.extraSidecarDirs) }
    val scalesMap = remember(model.id, existing) {
        mutableStateMapOf<String, Float>().apply { putAll(existing.sidecarScales) }
    }
    val ctx = LocalContext.current
    val strings = LocalStrings.current
    val extraFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            val resolved = StoragePaths.resolveTreeUriToPosixPath(docId)
            if (resolved != null && resolved !in extraSidecarPaths) {
                extraSidecarPaths = extraSidecarPaths + resolved
                enabledPaths = enabledPaths + resolved
            } else if (resolved == null) {
                // Fallback: copy chosen companion file next to model folder? Leave safe if raw path unavailable.
                runCatching {
                    val name = ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: "companion.gguf"
                    val parent = File(model.primaryFilePath).parentFile ?: return@runCatching
                    val dest = File(parent, name)
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { out -> input.copyTo(out) }
                    }
                    if (dest.absolutePath !in extraSidecarPaths) {
                        extraSidecarPaths = extraSidecarPaths + dest.absolutePath
                        enabledPaths = enabledPaths + dest.absolutePath
                    }
                }
            }
        }
    }
    val extraDirPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            val resolved = StoragePaths.resolveTreeUriToPosixPath(docId)
            if (resolved != null && resolved !in extraSidecarDirs) {
                extraSidecarDirs = extraSidecarDirs + resolved
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
            Text(strings["model.options_title"], style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(2.dp))
            Text(
                model.displayName,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                strings["model.options_desc"],
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(14.dp))
            HorizontalDivider()
            Spacer(Modifier.height(10.dp))
            Text(strings["model.sidecars_title"], style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(4.dp))
            if (model.sidecars.isNotEmpty()) {
                model.sidecars.forEach { sc ->
                    CompanionToggleRow(
                        sc = sc,
                        checked = sc.filePath in enabledPaths,
                        supported = engineCapabilities.supportsSidecar(sc.kind, sc.cliFlag),
                        scale = scalesMap[sc.filePath] ?: 1.0f,
                        unsupportedLabel = strings["explore.unsupported_flag"],
                        scaleLabel = strings.format("model.scale", "%.2f".format(Locale.US, scalesMap[sc.filePath] ?: 1.0f)),
                        onCheckedChange = { on ->
                            enabledPaths = if (on) enabledPaths + sc.filePath else enabledPaths - sc.filePath
                        },
                        onScaleChange = { scalesMap[sc.filePath] = it },
                    )
                }
            } else {
                Text(
                    strings["model.sidecars_empty"],
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (extraSidecarPaths.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(strings["model.extra_files"], style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                extraSidecarPaths.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            File(p).name,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { extraSidecarPaths = extraSidecarPaths - p; enabledPaths = enabledPaths - p }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = strings["common.delete"], modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
            if (extraSidecarDirs.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(strings["model.extra_dirs"], style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                extraSidecarDirs.forEach { d ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            d,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { extraSidecarDirs = extraSidecarDirs - d }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = strings["common.delete"], modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { extraFilePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.AttachFile, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(strings["common.add_file"])
                }
                OutlinedButton(
                    onClick = { extraDirPicker.launch(null) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(strings["common.add_folder"])
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider()
            Spacer(Modifier.height(10.dp))
            Text(strings["model.backend"], style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BackendType.entries.forEach { b ->
                    FilterChip(selected = backend == b, onClick = { backend = b }, label = { Text(b.name) })
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(strings["model.speculative"], style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SpeculativeMode.entries.forEach { sm ->
                    FilterChip(selected = spec == sm, onClick = { spec = sm }, label = { Text(sm.name) })
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(strings["model.load_mode"], style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LoadMode.entries.forEach { lm ->
                    FilterChip(selected = loadMode == lm, onClick = { loadMode = lm }, label = { Text(lm.cliValue) })
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = customArgs,
                onValueChange = { customArgs = it },
                label = { Text(strings["model.custom_args"]) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    onSave(
                        existing.copy(
                            backend = backend,
                            speculative = spec,
                            loadMode = loadMode,
                            customArgs = customArgs,
                            enabledSidecarPaths = enabledPaths.toList(),
                            sidecarScales = scalesMap.toMap(),
                            extraSidecarPaths = extraSidecarPaths,
                            extraSidecarDirs = extraSidecarDirs,
                        ),
                    )
                },
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(strings["common.save"])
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
    unsupportedLabel: String,
    scaleLabel: String,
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
                        if (!supported) append(" ($unsupportedLabel)")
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
                    text = scaleLabel,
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
fun ModelTagChip(label: String) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
