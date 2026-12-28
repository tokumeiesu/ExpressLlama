package io.github.tokumeiesu.expressllama.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Terminal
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.core.agent.AgentGoal
import io.github.tokumeiesu.expressllama.core.agent.AgentMemoryEntry
import io.github.tokumeiesu.expressllama.core.agent.AgentPlanStep
import io.github.tokumeiesu.expressllama.core.agent.AgentScheduledTask
import io.github.tokumeiesu.expressllama.core.agent.AgentSkill
import io.github.tokumeiesu.expressllama.core.agent.AgentToolRegistry
import io.github.tokumeiesu.expressllama.core.agent.McpServerConfig
import io.github.tokumeiesu.expressllama.core.agent.PlanStepStatus
import io.github.tokumeiesu.expressllama.core.agent.ToolCategory
import io.github.tokumeiesu.expressllama.core.model.ContextManager
import io.github.tokumeiesu.expressllama.core.model.ContextSettings
import io.github.tokumeiesu.expressllama.core.runtime.InstalledSdEngine
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeStatus
import io.github.tokumeiesu.expressllama.core.runtime.SdModelBundle
import io.github.tokumeiesu.expressllama.ui.formatBytes
import java.text.NumberFormat
import java.util.Locale

private fun fmtNum(n: Int): String = NumberFormat.getNumberInstance(Locale.US).format(n)

private fun fmtCtx(n: Int): String = when {
    n >= 1024 && n % 1024 == 0 -> "${n / 1024}K"
    n >= 1000 -> "${n / 1000}K"
    else -> n.toString()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContextControlSheet(
    usedTokens: Int,
    currentLimit: Int,
    modelMaxContext: Int,
    contextSettings: ContextSettings,
    isCompacting: Boolean,
    onSelectContextSize: (Int) -> Unit,
    onToggleAutoExpand: (Boolean) -> Unit,
    onToggleAutoCompact: (Boolean) -> Unit,
    onCompactNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ratio = ContextManager.usageRatio(usedTokens, currentLimit).coerceIn(0f, 1f)
    val presets = ContextManager.availablePresets(modelMaxContext)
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
            Text("コンテキスト上限・自動管理", style = MaterialTheme.typography.titleLarge)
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
                            "モデル上限: ${fmtNum(modelMaxContext)} tokens",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Text("コンテキスト上限を選択（会話開始前・途中いつでも変更可）", style = MaterialTheme.typography.labelLarge)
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

@Composable
fun ToolsAndSkillsSheet(
    disabledToolIds: Set<String>,
    skills: List<AgentSkill>,
    mcpServers: List<McpServerConfig>,
    linuxStatus: LinuxRuntimeStatus,
    sdEngine: InstalledSdEngine?,
    sdModels: List<SdModelBundle>,
    planSteps: List<AgentPlanStep>,
    goals: List<AgentGoal>,
    scheduledTasks: List<AgentScheduledTask>,
    memories: List<AgentMemoryEntry>,
    onToggleTool: (String, Boolean) -> Unit,
    onToggleSkill: (String, Boolean) -> Unit,
    onSaveSkill: (String, String, String) -> Unit,
    onDeleteSkill: (String) -> Unit,
    onImportSkillFile: () -> Unit,
    onAddMcpServer: (String, String) -> Unit,
    onRemoveMcpServer: (String) -> Unit,
    onCancelScheduledTask: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    var newSkillName by remember { mutableStateOf("") }
    var newSkillDesc by remember { mutableStateOf("") }
    var newSkillBody by remember { mutableStateOf("") }
    var newMcpName by remember { mutableStateOf("") }
    var newMcpUrl by remember { mutableStateOf("") }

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
                "ツール・スキル・エージェント",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(8.dp))
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("ツール") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("スキル") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("環境/MCP") })
                Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text("計画/記憶") })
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

                    1 -> {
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

                    2 -> {
                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Terminal, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("DroidDeck Linux 環境 (GPL-3.0 別APK)", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Plugin: ${if (linuxStatus.pluginInstalled) "導入済み" else "未導入"} / PRoot: ${if (linuxStatus.prootReady) "OK" else "-"} / Ubuntu: ${if (linuxStatus.rootfsInstalled) "OK" else "-"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                    Text(linuxStatus.statusDetail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("diffusion.cpp 画像生成プラグイン (MIT 別APK)", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Engine: ${sdEngine?.versionTag ?: "未導入"} / 検出モデル: ${sdModels.size}件",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                    sdModels.take(3).forEach { m ->
                                        Text("・${m.name} (${formatBytes(m.sizeBytes)})", style = MaterialTheme.typography.labelSmall)
                                    }
                                    Text("呼出時に LLM の KV スロット保存 → スリープ/停止 → 生成 → 自動再ロードを実行します。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        HorizontalDivider()
                        Text("HTTP MCP サーバー", style = MaterialTheme.typography.labelLarge)
                        mcpServers.forEach { s ->
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Extension, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(s.name, style = MaterialTheme.typography.bodyMedium)
                                    Text(s.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { onRemoveMcpServer(s.id) }) {
                                    Icon(Icons.Rounded.DeleteOutline, "削除", Modifier.size(18.dp))
                                }
                            }
                        }
                        OutlinedTextField(value = newMcpName, onValueChange = { newMcpName = it }, label = { Text("サーバー名") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(value = newMcpUrl, onValueChange = { newMcpUrl = it }, label = { Text("HTTP JSON-RPC URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Button(
                            onClick = {
                                if (newMcpName.isNotBlank() && newMcpUrl.isNotBlank()) {
                                    onAddMcpServer(newMcpName, newMcpUrl)
                                    newMcpName = ""; newMcpUrl = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("MCP サーバーを追加") }
                    }

                    else -> {
                        Text("タスク計画", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        if (planSteps.isEmpty()) Text("現在の計画はありません。", style = MaterialTheme.typography.bodySmall)
                        planSteps.forEach { st ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    null,
                                    Modifier.size(16.dp),
                                    tint = if (st.status == PlanStepStatus.DONE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                )
                                Text("[${st.status.name.lowercase()}] ${st.title}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        HorizontalDivider()
                        Text("目標 (${goals.size})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        goals.forEach { g ->
                            Text("・[${g.status}] ${g.title}: ${g.criteria}", style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider()
                        Text("スケジュール (${scheduledTasks.size})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        scheduledTasks.forEach { t ->
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Schedule, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(t.title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                IconButton(onClick = { onCancelScheduledTask(t.id) }) {
                                    Icon(Icons.Rounded.DeleteOutline, "削除", Modifier.size(16.dp))
                                }
                            }
                        }
                        HorizontalDivider()
                        Text("永続メモリ (${memories.size})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        memories.takeLast(15).forEach { m ->
                            Text("・${m.key}: ${m.value}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
