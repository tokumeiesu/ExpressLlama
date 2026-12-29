package io.github.tokumeiesu.expressllama.ui.screens

import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import io.github.tokumeiesu.expressllama.core.runtime.SdCompanionInventory
import io.github.tokumeiesu.expressllama.core.runtime.SdModelBundle
import io.github.tokumeiesu.expressllama.core.runtime.SdModelOverrides
import io.github.tokumeiesu.expressllama.ui.i18n.LocalStrings
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

private val SD_SAMPLERS = listOf("" to "AUTO", "euler" to "euler", "euler_a" to "euler_a", "dpm++2m" to "dpm++2m", "lcm" to "lcm")
private val SD_SIZES = listOf(0, 256, 384, 512, 640, 768, 1024)

@Composable
fun DiffusionModelOptionsSheet(
    model: SdModelBundle,
    companionInventory: SdCompanionInventory = SdCompanionInventory(),
    initial: SdModelOverrides,
    onSave: (SdModelOverrides) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val strings = LocalStrings.current

    var width by remember(model.primaryPath) { mutableIntStateOf(initial.width) }
    var height by remember(model.primaryPath) { mutableIntStateOf(initial.height) }
    var steps by remember(model.primaryPath) { mutableFloatStateOf(initial.steps.toFloat()) }
    var cfg by remember(model.primaryPath) { mutableFloatStateOf(initial.cfgScale) }
    var sampler by remember(model.primaryPath) { mutableStateOf(initial.sampler) }
    var seedText by remember(model.primaryPath) { mutableStateOf(if (initial.seed >= 0L) initial.seed.toString() else "") }
    var negativePrompt by remember(model.primaryPath) { mutableStateOf(initial.negativePrompt) }

    var vaePath by remember(model.primaryPath) { mutableStateOf(initial.vaePath.ifBlank { model.vaePath.orEmpty() }) }
    var llmPath by remember(model.primaryPath) { mutableStateOf(initial.llmPath.ifBlank { model.llmPath.orEmpty() }) }
    var clipLPath by remember(model.primaryPath) { mutableStateOf(initial.clipLPath.ifBlank { model.clipLPath.orEmpty() }) }
    var t5xxlPath by remember(model.primaryPath) { mutableStateOf(initial.t5xxlPath.ifBlank { model.t5xxlPath.orEmpty() }) }

    var customVaeExtras by remember(model.primaryPath) { mutableStateOf<List<String>>(emptyList()) }
    var customLlmExtras by remember(model.primaryPath) { mutableStateOf<List<String>>(emptyList()) }
    var customClipExtras by remember(model.primaryPath) { mutableStateOf<List<String>>(emptyList()) }
    var customT5Extras by remember(model.primaryPath) { mutableStateOf<List<String>>(emptyList()) }

    var vaeTiling by remember(model.primaryPath) { mutableStateOf(initial.vaeTiling == true) }
    var offloadToCpu by remember(model.primaryPath) { mutableStateOf(initial.offloadToCpu == true) }
    var flashAttn by remember(model.primaryPath) { mutableStateOf(initial.flashAttn != false) }
    var mmap by remember(model.primaryPath) { mutableStateOf(initial.mmap == true) }
    var forceCpu by remember(model.primaryPath) { mutableStateOf(initial.forceCpu) }

    fun resolvePickedCompanion(uri: Uri): String? {
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        val extRoot = Environment.getExternalStorageDirectory()?.absolutePath ?: "/storage/emulated/0"
        val resolved = StoragePaths.resolveTreeUriToPosixPath(docId, extRoot)
        if (resolved != null) return resolved
        return runCatching {
            val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: "companion.safetensors"
            val parent = File(model.primaryPath).parentFile ?: return@runCatching null
            val dest = File(parent, name)
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { out -> input.copyTo(out) }
            }
            dest.absolutePath
        }.getOrNull()
    }

    val vaePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::resolvePickedCompanion)?.let { picked ->
            customVaeExtras = (customVaeExtras + picked).distinct()
            vaePath = picked
        }
    }
    val llmPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::resolvePickedCompanion)?.let { picked ->
            customLlmExtras = (customLlmExtras + picked).distinct()
            llmPath = picked
        }
    }
    val clipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::resolvePickedCompanion)?.let { picked ->
            customClipExtras = (customClipExtras + picked).distinct()
            clipLPath = picked
        }
    }
    val t5Picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::resolvePickedCompanion)?.let { picked ->
            customT5Extras = (customT5Extras + picked).distinct()
            t5xxlPath = picked
        }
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(model.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                if (model.isStandaloneDiffusion) strings["sd.standalone"] else strings["sd.checkpoint"],
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )

            Text(
                strings.format("sd.width", if (width == 0) strings["common.auto"] else "${width}px"),
                style = MaterialTheme.typography.labelLarge,
            )
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SD_SIZES.forEach { sz ->
                    FilterChip(
                        selected = width == sz,
                        onClick = { width = sz },
                        label = { Text(if (sz == 0) strings["common.auto"] else "$sz") },
                    )
                }
            }

            Text(
                strings.format("sd.height", if (height == 0) strings["common.auto"] else "${height}px"),
                style = MaterialTheme.typography.labelLarge,
            )
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SD_SIZES.forEach { sz ->
                    FilterChip(
                        selected = height == sz,
                        onClick = { height = sz },
                        label = { Text(if (sz == 0) strings["common.auto"] else "$sz") },
                    )
                }
            }

            Text(
                strings.format("sd.steps", if (steps.roundToInt() == 0) strings["common.auto"] else "${steps.roundToInt()} steps"),
                style = MaterialTheme.typography.labelLarge,
            )
            Slider(value = steps, onValueChange = { steps = it }, valueRange = 0f..50f, steps = 49)

            Text(
                strings.format("sd.cfg", if (cfg <= 0.05f) strings["common.auto"] else "%.1f".format(Locale.US, cfg)),
                style = MaterialTheme.typography.labelLarge,
            )
            Slider(value = cfg, onValueChange = { cfg = it }, valueRange = 0f..15f)

            Text(strings["sd.sampler"], style = MaterialTheme.typography.labelLarge)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SD_SAMPLERS.forEach { (id, label) ->
                    FilterChip(
                        selected = sampler == id,
                        onClick = { sampler = id },
                        label = { Text(if (id.isEmpty()) strings["common.auto"] else label) },
                    )
                }
            }

            OutlinedTextField(
                value = seedText,
                onValueChange = { seedText = it.filter(Char::isDigit) },
                label = { Text(strings["sd.seed"]) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = negativePrompt,
                onValueChange = { negativePrompt = it },
                label = { Text(strings["sd.neg_prompt"]) },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider()
            Text(strings["sd.companions_title"], style = MaterialTheme.typography.titleSmall)

            CompanionSelectorGroup(
                title = strings["sd.vae_label"],
                selectedPath = vaePath,
                candidates = (listOfNotNull(model.vaePath) + companionInventory.vaes + customVaeExtras + listOfNotNull(vaePath.takeIf { it.isNotBlank() })).distinct(),
                autoLabel = strings["sd.auto_detect_none"],
                emptyHint = strings["sd.no_candidates"],
                pickLabel = strings["common.pick_file"],
                onSelect = { vaePath = it },
                onPickFile = { vaePicker.launch(arrayOf("*/*")) },
            )

            if (model.isStandaloneDiffusion) {
                CompanionSelectorGroup(
                    title = strings["sd.llm_label"],
                    selectedPath = llmPath,
                    candidates = (listOfNotNull(model.llmPath) + companionInventory.textEncoders + customLlmExtras + listOfNotNull(llmPath.takeIf { it.isNotBlank() })).distinct(),
                    autoLabel = strings["sd.auto_detect_none"],
                    emptyHint = strings["sd.no_candidates"],
                    pickLabel = strings["common.pick_file"],
                    onSelect = { llmPath = it },
                    onPickFile = { llmPicker.launch(arrayOf("*/*")) },
                )
                CompanionSelectorGroup(
                    title = strings["sd.clip_l_label"],
                    selectedPath = clipLPath,
                    candidates = (listOfNotNull(model.clipLPath) + companionInventory.clipLs + customClipExtras + listOfNotNull(clipLPath.takeIf { it.isNotBlank() })).distinct(),
                    autoLabel = strings["sd.auto_detect_none"],
                    emptyHint = strings["sd.no_candidates"],
                    pickLabel = strings["common.pick_file"],
                    onSelect = { clipLPath = it },
                    onPickFile = { clipPicker.launch(arrayOf("*/*")) },
                )
                CompanionSelectorGroup(
                    title = strings["sd.t5xxl_label"],
                    selectedPath = t5xxlPath,
                    candidates = (listOfNotNull(model.t5xxlPath) + companionInventory.t5xxls + customT5Extras + listOfNotNull(t5xxlPath.takeIf { it.isNotBlank() })).distinct(),
                    autoLabel = strings["sd.auto_detect_none"],
                    emptyHint = strings["sd.no_candidates"],
                    pickLabel = strings["common.pick_file"],
                    onSelect = { t5xxlPath = it },
                    onPickFile = { t5Picker.launch(arrayOf("*/*")) },
                )
            }

            HorizontalDivider()
            ToggleRow(strings["sd.flash_attn"], flashAttn) { flashAttn = it }
            ToggleRow(strings["sd.vae_tiling"], vaeTiling) { vaeTiling = it }
            ToggleRow(strings["sd.offload_cpu"], offloadToCpu) { offloadToCpu = it }
            ToggleRow(strings["sd.mmap"], mmap) { mmap = it }
            ToggleRow(strings["sd.force_cpu"], forceCpu) { forceCpu = it }

            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onSave(SdModelOverrides()); onDismiss() },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) { Text(strings["common.reset_auto"]) }
                Button(
                    onClick = {
                        onSave(
                            SdModelOverrides(
                                width = width,
                                height = height,
                                steps = steps.roundToInt(),
                                cfgScale = if (cfg <= 0.05f) 0f else (cfg * 10f).roundToInt() / 10f,
                                sampler = sampler,
                                seed = seedText.toLongOrNull() ?: -1L,
                                negativePrompt = negativePrompt.trim(),
                                vaePath = vaePath.trim(),
                                llmPath = llmPath.trim(),
                                clipLPath = clipLPath.trim(),
                                t5xxlPath = t5xxlPath.trim(),
                                vaeTiling = if (vaeTiling) true else null,
                                offloadToCpu = if (offloadToCpu) true else null,
                                flashAttn = flashAttn,
                                mmap = if (mmap) true else null,
                                forceCpu = forceCpu,
                            ),
                        )
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) { Text(strings["common.save"]) }
            }
        }
    }
}

@Composable
private fun CompanionSelectorGroup(
    title: String,
    selectedPath: String,
    candidates: List<String>,
    autoLabel: String,
    emptyHint: String,
    pickLabel: String,
    onSelect: (String) -> Unit,
    onPickFile: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                OutlinedButton(onClick = onPickFile) {
                    Icon(Icons.Rounded.AttachFile, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(pickLabel, style = MaterialTheme.typography.labelMedium)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onSelect("") }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selectedPath.isBlank(), onClick = { onSelect("") })
                Text(autoLabel, style = MaterialTheme.typography.bodyMedium)
            }
            if (candidates.isEmpty()) {
                Text(
                    emptyHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
                )
            } else {
                candidates.forEach { path ->
                    val fileName = File(path).name
                    val parentName = File(path).parentFile?.name.orEmpty()
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onSelect(path) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selectedPath == path, onClick = { onSelect(path) })
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                fileName,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (parentName.isNotBlank()) {
                                Text(
                                    parentName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
