package io.github.tokumeiesu.expressllama.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.core.agent.AgentSkill
import io.github.tokumeiesu.expressllama.core.agent.AgentToolRegistry
import io.github.tokumeiesu.expressllama.core.agent.ToolCategory
import io.github.tokumeiesu.expressllama.core.model.ContextManager
import io.github.tokumeiesu.expressllama.core.model.ContextSettings
import io.github.tokumeiesu.expressllama.core.runtime.RuntimeTelemetry
import io.github.tokumeiesu.expressllama.data.SystemMetrics
import io.github.tokumeiesu.expressllama.ui.formatBytes
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

private fun fmtNum(n: Int): String = NumberFormat.getNumberInstance(Locale.US).format(n)

private fun fmtCtx(n: Int): String = when {
    n >= 1024 && n % 1024 == 0 -> "${n / 1024}K"
    n >= 1000 -> "${n / 1000}K"
    else -> n.toString()
}

private fun snapOutputTokens(raw: Float, maxCap: Int): Int {
    val step = when {
        maxCap >= 65536 -> 256
        maxCap >= 16384 -> 128
        else -> 64
    }
    val rounded = ((raw / step).roundToInt() * step).coerceIn(64, maxCap)
    return if (raw >= maxCap - step / 2f) maxCap else rounded
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContextControlSheet(
    usedTokens: Int,
    currentLimit: Int,
    modelMaxContext: Int,
    maxOutputTokens: Int,
    contextSettings: ContextSettings,
    isCompacting: Boolean,
    onSelectContextSize: (Int) -> Unit,
    onChangeMaxOutputTokens: (Int) -> Unit,
    onToggleAutoExpand: (Boolean) -> Unit,
    onToggleAutoCompact: (Boolean) -> Unit,
    onCompactNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ratio = ContextManager.usageRatio(usedTokens, currentLimit).coerceIn(0f, 1f)
    val presets = ContextManager.availablePresets(modelMaxContext)
    val outputMax = maxOf(currentLimit, modelMaxContext.takeIf { it > 0 } ?: 16384).coerceAtLeast(128)
    var outputSlider by remember(maxOutputTokens, outputMax) {
        mutableFloatStateOf(maxOutputTokens.coerceIn(64, outputMax).toFloat())
    }
    LaunchedEffect(outputMax) {
        if (outputSlider > outputMax.toFloat()) outputSlider = outputMax.toFloat()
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("コンテキスト・出力上限", style = MaterialTheme.typography.titleLarge)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            "${fmtNum(usedTokens)} / ${fmtNum(currentLimit)}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "${"%.1f".format(ratio * 100f)} %",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (ratio >= 0.85f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                    }
                    LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth())
                    if (modelMaxContext > 0) {
                        Text(
                            "モデル上限: ${fmtNum(modelMaxContext)} tokens（ツール定義込みで計測）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            val ctxMax = maxOf(currentLimit, modelMaxContext.takeIf { it > 0 } ?: 131072).coerceAtLeast(2048)
            var ctxSlider by remember(contextSettings.selectedContextSize, currentLimit, ctxMax) {
                mutableFloatStateOf(
                    (if (contextSettings.selectedContextSize > 0) contextSettings.selectedContextSize else currentLimit)
                        .coerceIn(2048, ctxMax)
                        .toFloat(),
                )
            }
            val snappedCtx = ((ctxSlider / 1024f).roundToInt() * 1024).coerceIn(2048, ctxMax)

            Text(
                "コンテキスト上限: ${if (contextSettings.selectedContextSize == 0) "自動 (${fmtNum(currentLimit)})" else fmtNum(snappedCtx)} / ${fmtNum(ctxMax)}",
                style = MaterialTheme.typography.labelLarge,
            )
            Slider(
                value = ctxSlider.coerceIn(2048f, ctxMax.toFloat()),
                onValueChange = { ctxSlider = it },
                onValueChangeFinished = {
                    val target = ((ctxSlider / 1024f).roundToInt() * 1024).coerceIn(2048, ctxMax)
                    onSelectContextSize(target)
                },
                valueRange = 2048f..ctxMax.toFloat(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = contextSettings.selectedContextSize == 0,
                    onClick = { onSelectContextSize(0) },
                    label = { Text("自動") },
                )
                presets.forEach { preset ->
                    FilterChip(
                        selected = contextSettings.selectedContextSize == preset,
                        onClick = { onSelectContextSize(preset) },
                        label = { Text(fmtCtx(preset)) },
                    )
                }
            }

            HorizontalDivider()

            val snappedOutput = snapOutputTokens(outputSlider, outputMax)
            Text(
                "最大出力トークン数: ${fmtNum(snappedOutput)} / ${fmtNum(outputMax)}",
                style = MaterialTheme.typography.labelLarge,
            )
            Slider(
                value = outputSlider.coerceIn(64f, outputMax.toFloat()),
                onValueChange = { outputSlider = it },
                onValueChangeFinished = { onChangeMaxOutputTokens(snapOutputTokens(outputSlider, outputMax)) },
                valueRange = 64f..outputMax.toFloat(),
            )

            HorizontalDivider()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("上限付近で自動拡張", style = MaterialTheme.typography.titleSmall)
                    Text("82% 到達時にモデル上限・RAM余裕の範囲内で自動増設", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = contextSettings.autoExpand, onCheckedChange = onToggleAutoExpand)
            }

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("上限到達時に自動圧縮", style = MaterialTheme.typography.titleSmall)
                    Text("これ以上拡張できない時、古い会話を自動要約して枠を確保", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = contextSettings.autoCompact, onCheckedChange = onToggleAutoCompact)
            }

            Button(
                onClick = onCompactNow,
                enabled = !isCompacting && usedTokens > 0,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Compress, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (isCompacting) "圧縮中…" else "今すぐ会話を圧縮要約")
            }
        }
    }
}

/**
 * Clean 2-tab sheet containing ONLY Tools and Skills (as requested).
 * MCP servers live in Settings; planning, memory, Linux runtime & SD orchestration run fully automatically.
 */
@Composable
fun ToolsAndSkillsSheet(
    disabledToolIds: Set<String>,
    smartToolSelection: Boolean,
    skills: List<AgentSkill>,
    onToggleSmartToolSelection: (Boolean) -> Unit,
    onToggleTool: (String, Boolean) -> Unit,
    onToggleSkill: (String, Boolean) -> Unit,
    onSaveSkill: (String, String, String) -> Unit,
    onDeleteSkill: (String) -> Unit,
    onImportSkillFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    var newSkillName by remember { mutableStateOf("") }
    var newSkillDesc by remember { mutableStateOf("") }
    var newSkillBody by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Text(
                "ツール・スキル",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(8.dp))
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("ツール") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("スキル") })
            }
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (tab) {
                    0 -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("必要に応じてツールを自動選択（高速）", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "通常会話で不要な4,000トークン超のツール定義送信を省き、応答開始を大幅に高速化します。",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = smartToolSelection,
                                    onCheckedChange = onToggleSmartToolSelection,
                                )
                            }
                        }
                        ToolCategory.entries.forEach { cat ->
                            val tools = AgentToolRegistry.ALL_TOOLS.filter { it.category == cat }
                            if (tools.isEmpty()) return@forEach
                            Text(cat.displayName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            tools.forEach { tool ->
                                val enabled = tool.id !in disabledToolIds
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${tool.displayName} (${tool.id})", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(tool.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(checked = enabled, onCheckedChange = { onToggleTool(tool.id, it) })
                                }
                            }
                            HorizontalDivider()
                        }
                    }

                    else -> {
                        OutlinedButton(onClick = onImportSkillFile, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("SKILL.md ファイルを取り込む")
                        }
                        skills.forEach { sk ->
                            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.AutoFixHigh, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${sk.name} (${sk.source})", style = MaterialTheme.typography.titleSmall)
                                        Text(sk.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(checked = sk.enabled, onCheckedChange = { onToggleSkill(sk.name, it) })
                                    if (sk.source != "builtin") {
                                        IconButton(onClick = { onDeleteSkill(sk.name) }) {
                                            Icon(Icons.Rounded.DeleteOutline, "削除", Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider()
                        Text("新しいスキルを追加", style = MaterialTheme.typography.labelLarge)
                        OutlinedTextField(value = newSkillName, onValueChange = { newSkillName = it }, label = { Text("スキル名（英数字）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(value = newSkillDesc, onValueChange = { newSkillDesc = it }, label = { Text("説明") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(value = newSkillBody, onValueChange = { newSkillBody = it }, label = { Text("手順本文 (Markdown)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                        Button(
                            onClick = {
                                if (newSkillName.isNotBlank() && newSkillBody.isNotBlank()) {
                                    onSaveSkill(newSkillName, newSkillDesc, newSkillBody)
                                    newSkillName = ""; newSkillDesc = ""; newSkillBody = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("スキルを保存") }
                    }
                }
            }
        }
    }
}

@Composable
fun SystemMonitorSheet(
    metrics: SystemMetrics,
    telemetry: RuntimeTelemetry,
    liveTokensPerSecond: Double? = null,
    activeModelLazyBytes: Long = 0L,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("システムリソースモニター", style = MaterialTheme.typography.titleLarge)

            MonitorMetricRow(
                title = "RAM 使用量（全体）",
                valueLabel = if (metrics.ramTotalBytes > 0L) {
                    "${formatBytes(metrics.ramUsedBytes)} / ${formatBytes(metrics.ramTotalBytes)} (${metrics.ramPercent}%)"
                } else "計測中…",
                ratio = metrics.ramPercent / 100f,
                isAlert = metrics.ramPercent >= 88,
            )

            // Explicit RAM-resident vs spilled/overflowed (Swap/ZRAM + UFS lazy experts) breakdown.
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("メモリ配置内訳 (${metrics.processLabel})", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("RAM に載っている量 (RSS)", style = MaterialTheme.typography.bodySmall)
                        Text(formatBytes(metrics.processRssBytes), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    val totalOverflow = metrics.processSwapBytes + activeModelLazyBytes
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("RAM からはみ出ている量 (合計)", style = MaterialTheme.typography.bodySmall)
                        Text(
                            formatBytes(totalOverflow),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (totalOverflow > 0L) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("  ├ UFS 遅延読込モデル (mmap)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(formatBytes(activeModelLazyBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("  └ Swap/ZRAM 退避 (プロセス)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(formatBytes(metrics.processSwapBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (metrics.swapTotalBytes > 0L) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("端末全体 Swap/ZRAM", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "${formatBytes(metrics.swapUsedBytes)} / ${formatBytes(metrics.swapTotalBytes)} (${metrics.swapPercent}%)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (metrics.swapPercent >= 60) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            MonitorMetricRow(
                title = "CPU 使用率" + if (metrics.cpuSource.isNotBlank()) " (${metrics.cpuSource})" else "",
                valueLabel = metrics.cpuPercent?.let { "$it%" } ?: "取得不可",
                ratio = (metrics.cpuPercent ?: 0) / 100f,
                isAlert = (metrics.cpuPercent ?: 0) >= 90,
            )

            val gpuClockSuffix = metrics.gpuClockMhz?.let { cur ->
                val max = metrics.gpuMaxClockMhz?.let { " / $it MHz" } ?: " MHz"
                " · $cur$max"
            }.orEmpty()
            val gpuTitle = buildString {
                append("GPU 使用率 (Adreno)")
                if (metrics.gpuSource.isNotBlank()) append(" (${metrics.gpuSource})")
            }
            MonitorMetricRow(
                title = gpuTitle,
                valueLabel = (metrics.gpuPercent?.let { "$it%" } ?: if (metrics.gpuClockMhz != null) "動作中" else "取得不可") + gpuClockSuffix,
                ratio = (metrics.gpuPercent ?: 0) / 100f,
                isAlert = (metrics.gpuPercent ?: 0) >= 95,
            )

            metrics.temperatureCelsius?.let { temp ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("端末温度", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "${"%.1f".format(Locale.US, temp)} °C",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (temp >= 45f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            val shownDecodeTps = liveTokensPerSecond ?: telemetry.tokensPerSecond
            if (shownDecodeTps != null || telemetry.promptTokensPerSecond != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (liveTokensPerSecond != null) "LLM 推論速度 (リアルタイム)" else "LLM 推論速度",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        shownDecodeTps?.let {
                            Text("生成: ${"%.1f".format(Locale.US, it)} tok/s", style = MaterialTheme.typography.bodyMedium)
                        }
                        telemetry.promptTokensPerSecond?.let {
                            Text("プロンプト処理: ${"%.1f".format(Locale.US, it)} tok/s", style = MaterialTheme.typography.bodyMedium)
                        }
                        telemetry.draftAcceptancePercent?.let {
                            Text("投機採用率: ${it.toInt()}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonitorMetricRow(
    title: String,
    valueLabel: String,
    ratio: Float,
    isAlert: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(
                valueLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (isAlert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LinearProgressIndicator(
            progress = { ratio.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = if (isAlert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
    }
}
