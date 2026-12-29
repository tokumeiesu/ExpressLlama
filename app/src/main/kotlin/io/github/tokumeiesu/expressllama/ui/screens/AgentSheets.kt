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
import io.github.tokumeiesu.expressllama.ui.i18n.LocalStrings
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
    val strings = LocalStrings.current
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
            Text(strings["ctx.title"], style = MaterialTheme.typography.titleLarge)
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
                            strings.format("ctx.model_max", fmtNum(modelMaxContext)),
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
                strings.format(
                    "ctx.limit_label",
                    if (contextSettings.selectedContextSize == 0) "${strings["common.auto"]} (${fmtNum(currentLimit)})" else fmtNum(snappedCtx),
                    fmtNum(ctxMax),
                ),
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
                    label = { Text(strings["common.auto"]) },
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
                strings.format("ctx.max_output", fmtNum(snappedOutput), fmtNum(outputMax)),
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
                    Text(strings["ctx.auto_expand"], style = MaterialTheme.typography.titleSmall)
                    Text(strings["ctx.auto_expand_desc"], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = contextSettings.autoExpand, onCheckedChange = onToggleAutoExpand)
            }

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(strings["ctx.auto_compact"], style = MaterialTheme.typography.titleSmall)
                    Text(strings["ctx.auto_compact_desc"], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                Text(if (isCompacting) strings["ctx.compacting"] else strings["ctx.compact_now"])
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
    val strings = LocalStrings.current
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
                strings["tools.title"],
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(8.dp))
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(strings["tools.tab_tools"]) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(strings["tools.tab_skills"]) })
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
                                    Text(strings["tools.smart_title"], style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        strings["tools.smart_desc"],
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
                            Text(strings["enum.tool_cat.${cat.name.lowercase()}"], style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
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
                            Text(strings["tools.import_skill"])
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
                                            Icon(Icons.Rounded.DeleteOutline, strings["common.delete"], Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider()
                        Text(strings["tools.add_skill"], style = MaterialTheme.typography.labelLarge)
                        OutlinedTextField(value = newSkillName, onValueChange = { newSkillName = it }, label = { Text(strings["tools.skill_name"]) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(value = newSkillDesc, onValueChange = { newSkillDesc = it }, label = { Text(strings["tools.skill_desc"]) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(value = newSkillBody, onValueChange = { newSkillBody = it }, label = { Text(strings["tools.skill_body"]) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                        Button(
                            onClick = {
                                if (newSkillName.isNotBlank() && newSkillBody.isNotBlank()) {
                                    onSaveSkill(newSkillName, newSkillDesc, newSkillBody)
                                    newSkillName = ""; newSkillDesc = ""; newSkillBody = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(strings["tools.save_skill"]) }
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
    engineModeLabel: String = "",
    backendDetail: String = "",
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current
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
            Text(strings["monitor.title"], style = MaterialTheme.typography.titleLarge)

            if (engineModeLabel.isNotBlank() || backendDetail.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            strings.format("monitor.engine_mode", engineModeLabel.ifBlank { "—" }),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        if (backendDetail.isNotBlank()) {
                            Text(
                                backendDetail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
            }

            MonitorMetricRow(
                title = strings["monitor.ram_total"],
                valueLabel = if (metrics.ramTotalBytes > 0L) {
                    "${formatBytes(metrics.ramUsedBytes)} / ${formatBytes(metrics.ramTotalBytes)} (${metrics.ramPercent}%)"
                } else strings["monitor.measuring"],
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
                    Text(strings.format("monitor.mem_breakdown", metrics.processLabel), style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(strings["monitor.ram_resident"], style = MaterialTheme.typography.bodySmall)
                        Text(formatBytes(metrics.processRssBytes), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    val totalOverflow = metrics.processSwapBytes + activeModelLazyBytes
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(strings["monitor.ram_overflow_total"], style = MaterialTheme.typography.bodySmall)
                        Text(
                            formatBytes(totalOverflow),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (totalOverflow > 0L) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("  ├ ${strings["monitor.ufs_lazy"]}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(formatBytes(activeModelLazyBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("  └ ${strings["monitor.swap_proc"]}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(formatBytes(metrics.processSwapBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (metrics.swapTotalBytes > 0L) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(strings["monitor.swap_device"], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                title = strings["monitor.cpu"] + if (metrics.cpuSource.isNotBlank()) " (${metrics.cpuSource})" else "",
                valueLabel = metrics.cpuPercent?.let { "$it%" } ?: strings["monitor.unavailable"],
                ratio = (metrics.cpuPercent ?: 0) / 100f,
                isAlert = (metrics.cpuPercent ?: 0) >= 90,
            )

            val gpuClockSuffix = metrics.gpuClockMhz?.let { cur ->
                val max = metrics.gpuMaxClockMhz?.let { " / $it MHz" } ?: " MHz"
                " · $cur$max"
            }.orEmpty()
            val gpuTitle = buildString {
                append(strings["monitor.gpu"])
                if (metrics.gpuSource.isNotBlank()) append(" (${metrics.gpuSource})")
            }
            MonitorMetricRow(
                title = gpuTitle,
                valueLabel = (metrics.gpuPercent?.let { "$it%" } ?: if (metrics.gpuClockMhz != null) strings["monitor.running"] else strings["monitor.unavailable"]) + gpuClockSuffix,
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
                        Text(strings["monitor.temp"], style = MaterialTheme.typography.labelLarge)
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
                            if (liveTokensPerSecond != null) strings["monitor.speed_live"] else strings["monitor.speed"],
                            style = MaterialTheme.typography.labelLarge,
                        )
                        shownDecodeTps?.let {
                            Text(strings.format("monitor.decode", "%.1f".format(Locale.US, it)), style = MaterialTheme.typography.bodyMedium)
                        }
                        telemetry.promptTokensPerSecond?.let {
                            Text(strings.format("monitor.prefill", "%.1f".format(Locale.US, it)), style = MaterialTheme.typography.bodyMedium)
                        }
                        telemetry.draftAcceptancePercent?.let {
                            Text(strings.format("monitor.spec_accept", it.toInt()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
