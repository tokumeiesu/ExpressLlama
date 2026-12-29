package io.github.tokumeiesu.expressllama.ui.screens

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.core.runtime.SdModelBundle
import io.github.tokumeiesu.expressllama.core.runtime.SdModelOverrides
import java.util.Locale
import kotlin.math.roundToInt

private val SD_SAMPLERS = listOf("" to "自動", "euler" to "euler", "euler_a" to "euler_a", "dpm++2m" to "dpm++2m", "lcm" to "lcm")
private val SD_SIZES = listOf(0, 256, 384, 512, 640, 768, 1024)

@Composable
fun DiffusionModelOptionsSheet(
    model: SdModelBundle,
    initial: SdModelOverrides,
    onSave: (SdModelOverrides) -> Unit,
    onDismiss: () -> Unit,
) {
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
    var vaeTiling by remember(model.primaryPath) { mutableStateOf(initial.vaeTiling == true) }
    var offloadToCpu by remember(model.primaryPath) { mutableStateOf(initial.offloadToCpu == true) }
    var flashAttn by remember(model.primaryPath) { mutableStateOf(initial.flashAttn != false) }
    var mmap by remember(model.primaryPath) { mutableStateOf(initial.mmap == true) }
    var forceCpu by remember(model.primaryPath) { mutableStateOf(initial.forceCpu) }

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
                if (model.isStandaloneDiffusion) "Standalone Diffusion (FLUX / Qwen-Image / SD3)" else "Checkpoint (SD1.5 / SDXL)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )

            Text("幅 (Width): ${if (width == 0) "自動" else "${width}px"}", style = MaterialTheme.typography.labelLarge)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SD_SIZES.forEach { sz ->
                    FilterChip(
                        selected = width == sz,
                        onClick = { width = sz },
                        label = { Text(if (sz == 0) "自動" else "$sz") },
                    )
                }
            }

            Text("高さ (Height): ${if (height == 0) "自動" else "${height}px"}", style = MaterialTheme.typography.labelLarge)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SD_SIZES.forEach { sz ->
                    FilterChip(
                        selected = height == sz,
                        onClick = { height = sz },
                        label = { Text(if (sz == 0) "自動" else "$sz") },
                    )
                }
            }

            Text("ステップ数: ${if (steps.roundToInt() == 0) "自動" else "${steps.roundToInt()} steps"}", style = MaterialTheme.typography.labelLarge)
            Slider(value = steps, onValueChange = { steps = it }, valueRange = 0f..50f, steps = 49)

            Text("CFG スケール: ${if (cfg <= 0.05f) "自動" else "%.1f".format(Locale.US, cfg)}", style = MaterialTheme.typography.labelLarge)
            Slider(value = cfg, onValueChange = { cfg = it }, valueRange = 0f..15f)

            Text("サンプラー", style = MaterialTheme.typography.labelLarge)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SD_SAMPLERS.forEach { (id, label) ->
                    FilterChip(selected = sampler == id, onClick = { sampler = id }, label = { Text(label) })
                }
            }

            OutlinedTextField(
                value = seedText,
                onValueChange = { seedText = it.filter(Char::isDigit) },
                label = { Text("Seed（空欄 = ランダム）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = negativePrompt,
                onValueChange = { negativePrompt = it },
                label = { Text("デフォルト ネガティブプロンプト") },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider()
            Text("同時読込コンポーネント（空欄 = 自動検出）", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(value = vaePath, onValueChange = { vaePath = it }, label = { Text("VAE パス") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (model.isStandaloneDiffusion) {
                OutlinedTextField(value = llmPath, onValueChange = { llmPath = it }, label = { Text("Text Encoder / LLM パス") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = clipLPath, onValueChange = { clipLPath = it }, label = { Text("CLIP-L パス") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = t5xxlPath, onValueChange = { t5xxlPath = it }, label = { Text("T5XXL パス") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }

            HorizontalDivider()
            ToggleRow("Flash Attention を使用", flashAttn) { flashAttn = it }
            ToggleRow("VAE タイル処理（省メモリ）", vaeTiling) { vaeTiling = it }
            ToggleRow("CPU オフロード（省メモリ）", offloadToCpu) { offloadToCpu = it }
            ToggleRow("mmap 読込", mmap) { mmap = it }
            ToggleRow("CPU 強制実行（Vulkan 回避）", forceCpu) { forceCpu = it }

            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onSave(SdModelOverrides()); onDismiss() },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) { Text("自動に戻す") }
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
                ) { Text("保存") }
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
