package io.github.tokumeiesu.expressllama.core.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
enum class AgentPermissionMode(val id: String, val displayLabel: String, val shortLabel: String) {
    ASK("ask", "毎回確認・安全", "安全・確認"),
    PLAN("plan", "計画のみ（読取専用）", "計画のみ"),
    AUTO("auto", "ワークスペース自動", "自動"),
    FULL_COMPUTER_AUTO("full_auto", "コンピューター全体・自動", "コンピューター全体・自動");

    fun requiresApproval(tool: AgentToolDefinition): Boolean = when (this) {
        FULL_COMPUTER_AUTO -> false
        AUTO -> tool.risk == ToolRisk.HIGH || tool.category == ToolCategory.COMMAND && tool.id == "install_package"
        PLAN -> tool.risk != ToolRisk.READ_ONLY
        ASK -> tool.risk != ToolRisk.READ_ONLY
    }

    fun isBlockedInPlanMode(tool: AgentToolDefinition): Boolean =
        this == PLAN && tool.risk != ToolRisk.READ_ONLY && tool.category !in setOf(ToolCategory.PLANNING, ToolCategory.INTERACTION)
}

@Serializable
enum class ToolCategory(val displayName: String) {
    WEB("インターネット・検索"),
    FILES("ファイル操作"),
    COMMAND("コマンド・Linux"),
    SYSTEM("システム情報・日時"),
    PLANNING("タスク計画・目標"),
    MEMORY("メモリ"),
    SUBAGENT("サブエージェント"),
    SCHEDULE("スケジュール"),
    INTERACTION("ユーザー確認"),
    SKILLS("スキル・MCP"),
    MEDIA("画像生成 (diffusion.cpp)"),
}

@Serializable
enum class ToolRisk {
    READ_ONLY,
    SAFE_WRITE,
    HIGH,
}

@Serializable
data class AgentToolDefinition(
    val id: String,
    val displayName: String,
    val description: String,
    val category: ToolCategory,
    val risk: ToolRisk,
    val parametersSchemaJson: String,
    val defaultEnabled: Boolean = true,
)

@Serializable
data class AgentToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

@Serializable
data class AgentToolResult(
    val callId: String,
    val name: String,
    val ok: Boolean,
    val output: String,
    val imagePath: String? = null,
    val durationMs: Long = 0L,
)

@Serializable
data class AgentToolCallRecord(
    val id: String,
    val name: String,
    val displayName: String,
    val argumentsPreview: String,
    val outputPreview: String? = null,
    val status: ToolCallStatus = ToolCallStatus.RUNNING,
    val imagePath: String? = null,
    val durationMs: Long = 0L,
    val parentCallId: String? = null,
)

@Serializable
enum class ToolCallStatus {
    AWAITING_APPROVAL,
    RUNNING,
    DONE,
    FAILED,
    DENIED,
}

@Serializable
enum class PlanStepStatus {
    PENDING,
    IN_PROGRESS,
    DONE,
    FAILED,
    SKIPPED,
}

@Serializable
data class AgentPlanStep(
    val title: String,
    val status: PlanStepStatus = PlanStepStatus.PENDING,
)

@Serializable
data class AgentGoal(
    val id: String,
    val title: String,
    val criteria: String,
    val status: String = "active", // active | completed | paused | failed
    val progressNote: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class AgentScheduledTask(
    val id: String,
    val title: String,
    val prompt: String,
    val delaySeconds: Long? = null,
    val intervalMinutes: Long? = null,
    val enabled: Boolean = true,
    val nextRunAt: Long = 0L,
    val lastRunAt: Long? = null,
    val lastResult: String? = null,
)

@Serializable
data class AgentMemoryEntry(
    val id: String,
    val key: String,
    val value: String,
    val tags: List<String> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class AgentSkill(
    val name: String,
    val description: String,
    val body: String,
    val source: String = "user", // builtin | user | imported
    val enabled: Boolean = true,
)

@Serializable
data class AgentUserQuestion(
    val id: String,
    val question: String,
    val options: List<String> = emptyList(),
    val allowFreeText: Boolean = true,
)

@Serializable
data class AgentPendingApproval(
    val callId: String,
    val toolId: String,
    val displayName: String,
    val argumentsPreview: String,
    val risk: ToolRisk,
)

@Serializable
data class McpServerConfig(
    val id: String,
    val name: String,
    val url: String,
    val authHeader: String? = null,
    val enabled: Boolean = true,
)

data class ToolExecutionContext(
    val workspaceDir: java.io.File,
    val sharedStorageDir: java.io.File?,
    val allowFullComputer: Boolean,
    val webEnabled: Boolean,
    val linuxAvailable: Boolean,
    val sdAvailable: Boolean,
    val parsedArgs: JsonObject,
    val onProgress: (String) -> Unit = {},
)
