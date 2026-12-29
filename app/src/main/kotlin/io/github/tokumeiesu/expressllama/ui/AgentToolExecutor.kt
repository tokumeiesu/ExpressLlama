package io.github.tokumeiesu.expressllama.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import io.github.tokumeiesu.expressllama.BuildConfig
import io.github.tokumeiesu.expressllama.core.agent.AgentGoal
import io.github.tokumeiesu.expressllama.core.agent.AgentMemoryEntry
import io.github.tokumeiesu.expressllama.core.agent.AgentPlanStep
import io.github.tokumeiesu.expressllama.core.agent.AgentScheduledTask
import io.github.tokumeiesu.expressllama.core.agent.AgentSkill
import io.github.tokumeiesu.expressllama.core.agent.AgentToolCall
import io.github.tokumeiesu.expressllama.core.agent.AgentToolResult
import io.github.tokumeiesu.expressllama.core.agent.AgentUserQuestion
import io.github.tokumeiesu.expressllama.core.agent.FileTools
import io.github.tokumeiesu.expressllama.core.agent.McpClient
import io.github.tokumeiesu.expressllama.core.agent.McpServerConfig
import io.github.tokumeiesu.expressllama.core.agent.PlanStepStatus
import io.github.tokumeiesu.expressllama.core.agent.SkillLoader
import io.github.tokumeiesu.expressllama.core.agent.WebTools
import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import io.github.tokumeiesu.expressllama.core.model.ModelAsset
import io.github.tokumeiesu.expressllama.core.runtime.AndroidControlBridge
import io.github.tokumeiesu.expressllama.core.runtime.InstalledEngine
import io.github.tokumeiesu.expressllama.core.runtime.InstalledSdEngine
import io.github.tokumeiesu.expressllama.core.runtime.LinuxRuntimeBridge
import io.github.tokumeiesu.expressllama.core.runtime.SdGenerationParams
import io.github.tokumeiesu.expressllama.core.runtime.SdGenerationResult
import io.github.tokumeiesu.expressllama.core.runtime.SdModelBundle
import io.github.tokumeiesu.expressllama.data.AgentScheduleWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class BackgroundJob(
    val id: String,
    val command: String,
    val process: Process,
    val logBuffer: StringBuilder = StringBuilder(),
    val startedAt: Long = System.currentTimeMillis(),
)

data class SubagentRunSummary(
    val id: String,
    val role: String,
    val task: String,
    val resultSummary: String,
    val createdAt: Long = System.currentTimeMillis(),
)

interface AgentHostCallbacks {
    val hardware: HardwareProfile
    val installedEngines: List<InstalledEngine>
    val activeModel: ModelAsset?
    val contextUsed: Int
    val contextLimit: Int
    val lastTokensPerSecond: Double?
    val sdEngine: InstalledSdEngine?
    val sdModels: List<SdModelBundle>
    val mcpServers: List<McpServerConfig>
    val skillsDir: File
    val disabledSkills: Set<String>
    val currentPlan: List<AgentPlanStep>
    val memories: List<AgentMemoryEntry>
    val goals: List<AgentGoal>
    val scheduledTasks: List<AgentScheduledTask>
    val subagentHistory: List<SubagentRunSummary>
    val allowFullComputer: Boolean
    val webEnabled: Boolean
    val adbTarget: String get() = ""

    fun onUpdatePlan(steps: List<AgentPlanStep>)
    suspend fun onSaveGoal(goal: AgentGoal)
    suspend fun onSaveMemory(entry: AgentMemoryEntry)
    suspend fun onSaveScheduledTask(task: AgentScheduledTask)
    suspend fun onCancelScheduledTask(id: String)
    suspend fun onSaveSkill(skill: AgentSkill): AgentSkill
    suspend fun onAskUser(question: AgentUserQuestion): String
    suspend fun onInvokeSubagent(role: String, task: String, allowWeb: Boolean): String
    suspend fun onGenerateImageWithRamSwap(params: SdGenerationParams, onProgress: (String) -> Unit): SdGenerationResult
    suspend fun onEnsureLinuxEnabled(reason: String) {}
}

class AgentToolExecutor(
    private val context: Context,
    private val linuxBridge: LinuxRuntimeBridge,
    private val workspaceDirProvider: () -> File,
    private val webTools: WebTools = WebTools(),
    private val mcpClient: McpClient = McpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val backgroundJobs = ConcurrentHashMap<String, BackgroundJob>()
    private val androidControl by lazy { AndroidControlBridge(context) }

    suspend fun execute(
        call: AgentToolCall,
        host: AgentHostCallbacks,
        onProgress: (String) -> Unit = {},
    ): AgentToolResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val workspaceDir = workspaceDirProvider().apply { runCatching { mkdirs() } }
        val args = runCatching { json.parseToJsonElement(call.argumentsJson.ifBlank { "{}" }).jsonObject }
            .getOrElse { JsonObject(emptyMap()) }
        val files = FileTools(workspaceDir = workspaceDir, allowFullComputer = host.allowFullComputer)

        fun str(key: String): String = args[key]?.jsonPrimitive?.contentOrNull.orEmpty()
        fun int(key: String, def: Int): Int = args[key]?.jsonPrimitive?.intOrNull ?: def
        fun long(key: String, def: Long): Long = args[key]?.jsonPrimitive?.longOrNull ?: def
        fun bool(key: String, def: Boolean): Boolean = args[key]?.jsonPrimitive?.booleanOrNull ?: def
        fun float(key: String, def: Float): Float = args[key]?.jsonPrimitive?.floatOrNull ?: args[key]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: def

        runCatching {
            var generatedImagePath: String? = null
            val out: String = when (call.name) {
                // --- Web ---
                "web_search" -> {
                    if (!host.webEnabled) error("Webアクセスが無効です。入力欄の地球儀ボタンを有効にしてください。")
                    val q = str("query").ifBlank { error("query is required") }
                    val hits = webTools.search(q, int("max_results", 5))
                    if (hits.isEmpty()) "検索結果が見つかりませんでした: $q"
                    else hits.mapIndexed { i, h -> "${i + 1}. ${h.title}\n   URL: ${h.url}\n   ${h.snippet}" }.joinToString("\n\n")
                }
                "read_webpage" -> {
                    if (!host.webEnabled) error("Webアクセスが無効です。")
                    webTools.readPage(str("url"), int("max_chars", 16_000))
                }
                "http_request" -> {
                    if (!host.webEnabled) error("Webアクセスが無効です。")
                    val hdrs = args["headers"]?.jsonObject?.entries?.associate { (k, v) -> k to (v.jsonPrimitive.contentOrNull.orEmpty()) }.orEmpty()
                    webTools.httpRequest(str("url"), str("method").ifBlank { "GET" }, hdrs, args["body"]?.jsonPrimitive?.contentOrNull, int("max_chars", 12_000))
                }
                "download_file" -> {
                    if (!host.webEnabled) error("Webアクセスが無効です。")
                    val dest = files.resolve(str("path"))
                    val bytes = webTools.downloadFile(str("url"), dest)
                    "Downloaded $bytes bytes -> ${dest.path}"
                }

                // --- Files ---
                "list_dir" -> files.listDir(args["path"]?.jsonPrimitive?.contentOrNull)
                "read_file" -> files.readFile(str("path"), int("start_line", 1), int("end_line", 300))
                "write_file" -> files.writeFile(str("path"), str("content"), bool("append", false))
                "edit_file" -> files.editFile(str("path"), str("target"), str("replacement"))
                "delete_file" -> files.deleteFile(str("path"), bool("recursive", false))
                "search_files" -> files.searchFiles(args["path"]?.jsonPrimitive?.contentOrNull, str("pattern"), int("max_results", 50))
                "grep_text" -> files.grepText(args["path"]?.jsonPrimitive?.contentOrNull, str("query"), bool("ignore_case", true), int("max_results", 50))
                "file_info" -> files.fileInfo(str("path"), bool("hash", false))
                "move_file" -> files.moveFile(str("source"), str("destination"))
                "copy_file" -> files.copyFile(str("source"), str("destination"))

                // --- Commands & Linux ---
                "run_command" -> {
                    val hasLinux = linuxBridge.queryStatus().rootfsInstalled
                    if (hasLinux) host.onEnsureLinuxEnabled("Linux コマンド実行")
                    val cwd = args["cwd"]?.jsonPrimitive?.contentOrNull ?: workspaceDir.absolutePath
                    val res = linuxBridge.runLinuxCommand(
                        command = str("command"),
                        cwd = if (hasLinux) "/root" else cwd,
                        timeoutSeconds = int("timeout_seconds", 60),
                        allowHostFallback = true,
                        fallbackCwd = files.resolve(cwd),
                    )
                    "[${res.backend} exit=${res.exitCode}]\n${res.output.ifBlank { "(no output)" }}"
                }
                "run_linux_command" -> {
                    host.onEnsureLinuxEnabled("Linux コマンド実行")
                    val res = linuxBridge.runLinuxCommand(
                        command = str("command"),
                        cwd = str("cwd").ifBlank { "/root" },
                        timeoutSeconds = int("timeout_seconds", 90),
                        allowHostFallback = false,
                        fallbackCwd = workspaceDir,
                    )
                    "[${res.backend} exit=${res.exitCode}]\n${res.output.ifBlank { "(no output)" }}"
                }
                "background_command" -> startBackgroundJob(str("command"), files.resolve(args["cwd"]?.jsonPrimitive?.contentOrNull))
                "check_process" -> checkBackgroundJobs(args["job_id"]?.jsonPrimitive?.contentOrNull)
                "kill_process" -> killBackgroundJob(str("job_id"))
                "install_package" -> {
                    host.onEnsureLinuxEnabled("Linux パッケージ導入")
                    val mgr = str("manager").ifBlank { "apt" }.lowercase()
                    val pkg = str("package").trim()
                    if (!pkg.matches(Regex("""[a-zA-Z0-9._+:=-]+"""))) error("Invalid package name: $pkg")
                    val cmd = if (mgr == "pip") "pip install --break-system-packages $pkg" else "apt-get update && apt-get install -y $pkg"
                    val res = linuxBridge.runLinuxCommand(cmd, allowHostFallback = false, timeoutSeconds = 240)
                    "[${res.backend} exit=${res.exitCode}]\n${res.output}"
                }

                // --- System Info & Date/Time ---
                "get_system_info" -> buildSystemInfo(host)
                "get_datetime" -> buildDateTime(args["timezone"]?.jsonPrimitive?.contentOrNull)
                "list_installed_engines" -> buildEnginesInfo(host)
                "get_model_info" -> buildModelInfo(host)

                // --- Task Plan & Goals ---
                "update_plan" -> {
                    val arr = args["steps"]?.jsonArray ?: error("steps array required")
                    val steps = arr.mapNotNull { el ->
                        val o = el.jsonObject
                        val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
                        val statusStr = o["status"]?.jsonPrimitive?.contentOrNull?.uppercase() ?: "PENDING"
                        val st = runCatching { PlanStepStatus.valueOf(statusStr) }.getOrDefault(PlanStepStatus.PENDING)
                        AgentPlanStep(title = title, status = st)
                    }
                    host.onUpdatePlan(steps)
                    "タスク計画を更新しました (${steps.size}件):\n" + steps.joinToString("\n") { "- [${it.status.name.lowercase()}] ${it.title}" }
                }
                "get_plan" -> {
                    if (host.currentPlan.isEmpty()) "現在アクティブな計画はありません。"
                    else host.currentPlan.joinToString("\n") { "- [${it.status.name.lowercase()}] ${it.title}" }
                }
                "create_goal" -> {
                    val goal = AgentGoal(
                        id = "goal_${UUID.randomUUID().toString().take(8)}",
                        title = str("title"),
                        criteria = str("criteria"),
                    )
                    host.onSaveGoal(goal)
                    "目標を作成しました: ${goal.id} (${goal.title})"
                }
                "update_goal" -> {
                    val id = str("id")
                    val existing = host.goals.firstOrNull { it.id == id } ?: error("Goal not found: $id")
                    val updated = existing.copy(
                        status = str("status").ifBlank { existing.status },
                        progressNote = str("progress_note").ifBlank { existing.progressNote },
                        updatedAt = System.currentTimeMillis(),
                    )
                    host.onSaveGoal(updated)
                    "目標を更新しました: ${updated.id} [${updated.status}]"
                }
                "list_goals" -> {
                    if (host.goals.isEmpty()) "目標はまだありません。"
                    else host.goals.joinToString("\n") { "${it.id} [${it.status}] ${it.title} — ${it.criteria} (${it.progressNote})" }
                }

                // --- Memory ---
                "memory_save" -> {
                    val key = str("key").ifBlank { error("key required") }
                    val tags = args["tags"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                    val existing = host.memories.firstOrNull { it.key == key }
                    val entry = AgentMemoryEntry(
                        id = existing?.id ?: "mem_${UUID.randomUUID().toString().take(8)}",
                        key = key,
                        value = str("value"),
                        tags = tags,
                        updatedAt = System.currentTimeMillis(),
                    )
                    host.onSaveMemory(entry)
                    "メモリに保存しました: $key"
                }
                "memory_read" -> {
                    val key = str("key")
                    host.memories.firstOrNull { it.key == key }?.let { "${it.key}: ${it.value} (tags=${it.tags.joinToString(",")})" }
                        ?: "該当するメモリがありません: $key"
                }
                "memory_search" -> {
                    val q = str("query").lowercase()
                    val hits = host.memories.filter {
                        it.key.lowercase().contains(q) || it.value.lowercase().contains(q) || it.tags.any { t -> t.lowercase().contains(q) }
                    }
                    if (hits.isEmpty()) "該当するメモリが見つかりません: $q"
                    else hits.joinToString("\n") { "- ${it.key}: ${it.value}" }
                }

                // --- Subagents ---
                "invoke_subagent" -> host.onInvokeSubagent(
                    role = str("role").ifBlank { "Researcher" },
                    task = str("task").ifBlank { error("task required") },
                    allowWeb = bool("allow_web", false),
                )
                "list_subagents" -> {
                    if (host.subagentHistory.isEmpty()) "サブエージェントの実行履歴はありません。"
                    else host.subagentHistory.takeLast(10).joinToString("\n\n") { "[${it.role}] ${it.task}\n=> ${it.resultSummary.take(400)}" }
                }

                // --- Schedule ---
                "schedule_task" -> {
                    val id = "task_${UUID.randomUUID().toString().take(8)}"
                    val title = str("title").ifBlank { "予定タスク" }
                    val prompt = str("prompt")
                    val delay = args["delay_seconds"]?.jsonPrimitive?.longOrNull
                    val interval = args["interval_minutes"]?.jsonPrimitive?.longOrNull
                    val nextAt = when {
                        delay != null -> System.currentTimeMillis() + delay.coerceAtLeast(10L) * 1000L
                        interval != null -> System.currentTimeMillis() + interval.coerceAtLeast(15L) * 60_000L
                        else -> System.currentTimeMillis() + 60_000L
                    }
                    if (interval != null) {
                        AgentScheduleWorker.schedulePeriodic(context, id, title, prompt, interval)
                    } else {
                        AgentScheduleWorker.scheduleOneShot(context, id, title, prompt, delay ?: 60L)
                    }
                    val task = AgentScheduledTask(id = id, title = title, prompt = prompt, delaySeconds = delay, intervalMinutes = interval, nextRunAt = nextAt)
                    host.onSaveScheduledTask(task)
                    "タスクをスケジュールしました: $id ($title)"
                }
                "list_scheduled_tasks" -> {
                    if (host.scheduledTasks.isEmpty()) "スケジュール済みタスクはありません。"
                    else host.scheduledTasks.joinToString("\n") {
                        val next = SimpleDateFormat("MM/dd HH:mm", Locale.JAPAN).format(Date(it.nextRunAt))
                        "- ${it.id}: ${it.title} (次回: $next, 定期: ${it.intervalMinutes ?: "-"}分)"
                    }
                }
                "cancel_scheduled_task" -> {
                    val id = str("id")
                    AgentScheduleWorker.cancel(context, id)
                    host.onCancelScheduledTask(id)
                    "スケジュールを削除しました: $id"
                }

                // --- User interaction ---
                "ask_user" -> {
                    val options = args["options"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                    val q = AgentUserQuestion(
                        id = "q_${UUID.randomUUID().toString().take(8)}",
                        question = str("question").ifBlank { error("question required") },
                        options = options,
                        allowFreeText = bool("allow_free_text", true),
                    )
                    "ユーザーの回答: ${host.onAskUser(q)}"
                }

                // --- Skills & MCP ---
                "list_skills" -> {
                    val skills = SkillLoader.loadAll(host.skillsDir, host.disabledSkills)
                    skills.joinToString("\n") { "- ${it.name} [${it.source}/${if (it.enabled) "on" else "off"}]: ${it.description}" }
                }
                "read_skill" -> {
                    val name = str("name")
                    val skill = SkillLoader.loadAll(host.skillsDir, host.disabledSkills).firstOrNull { it.name.equals(name, ignoreCase = true) }
                        ?: error("Skill not found: $name")
                    "# ${skill.name}\n${skill.description}\n\n${skill.body}"
                }
                "save_skill" -> {
                    val saved = host.onSaveSkill(
                        AgentSkill(
                            name = str("name"),
                            description = str("description"),
                            body = str("body"),
                            source = "user",
                        ),
                    )
                    "スキルを保存しました: ${saved.name}"
                }
                "call_mcp_tool" -> {
                    val serverName = str("server")
                    val server = host.mcpServers.firstOrNull { it.enabled && it.name.equals(serverName, ignoreCase = true) }
                        ?: error("有効な MCP サーバーが見つかりません: $serverName")
                    val toolArgs = args["arguments"]?.jsonObject ?: JsonObject(emptyMap())
                    mcpClient.callTool(server, str("tool"), toolArgs)
                }

                // --- diffusion.cpp Image Generation with RAM Swap ---
                "generate_image" -> {
                    val params = SdGenerationParams(
                        prompt = str("prompt").ifBlank { error("prompt required") },
                        negativePrompt = str("negative_prompt"),
                        width = int("width", 512),
                        height = int("height", 512),
                        steps = int("steps", 0),
                        cfgScale = float("cfg_scale", 0f),
                        seed = long("seed", -1L),
                    )
                    val res = host.onGenerateImageWithRamSwap(params, onProgress)
                    if (!res.ok) {
                        error("画像生成に失敗しました: ${res.error ?: "unknown error"}")
                    }
                    generatedImagePath = res.outputPath
                    "画像を生成し会話へ埋め込みました（LLM RAM退避・自動復帰完了）。\npath: ${res.outputPath}\nmodel: ${res.modelName}\nsize: ${res.width}x${res.height}, steps=${res.steps}, cfg=${res.cfgScale}, seed=${res.seed}, time=${res.durationMs}ms"
                }

                // --- ARTEMIS / Shizuku / Standalone Wireless ADB Android Control ---
                "android_device_state" -> {
                    val st = androidControl.probeStatus(host.adbTarget)
                    val res = androidControl.deviceState(host.adbTarget)
                    "Backend: ${st.activeBackend.name} (${st.detail})\nRoot=${st.rootAvailable} Shizuku=${st.shizukuReady}(installed=${st.shizukuInstalled}) ADB=${st.adbConnected}(bin=${st.adbBinaryAvailable})\n${res.output}"
                }
                "android_ui_dump" -> {
                    val res = androidControl.dumpUiHierarchy(host.adbTarget)
                    "[${res.backend} exit=${res.exitCode}]\n${res.output}"
                }
                "android_tap" -> {
                    val res = androidControl.tap(int("x", 0), int("y", 0), host.adbTarget)
                    "[${res.backend} exit=${res.exitCode}] ${res.output.ifBlank { "tapped (${int("x", 0)}, ${int("y", 0)})" }}"
                }
                "android_swipe" -> {
                    val res = androidControl.swipe(int("x1", 0), int("y1", 0), int("x2", 0), int("y2", 0), int("duration_ms", 300), host.adbTarget)
                    "[${res.backend} exit=${res.exitCode}] ${res.output.ifBlank { "swiped" }}"
                }
                "android_type" -> {
                    val res = androidControl.typeText(str("text"), host.adbTarget)
                    "[${res.backend} exit=${res.exitCode}] ${res.output.ifBlank { "typed" }}"
                }
                "android_keyevent" -> {
                    val res = androidControl.keyevent(str("code"), host.adbTarget)
                    "[${res.backend} exit=${res.exitCode}] ${res.output.ifBlank { "sent key ${str("code")}" }}"
                }
                "android_screenshot" -> {
                    val path = str("path").ifBlank { "/storage/emulated/0/Download/ExpressLlama/screen.png" }
                    val res = androidControl.screenshot(path, host.adbTarget)
                    "[${res.backend} exit=${res.exitCode}]\n${res.output}"
                }
                "android_launch_app" -> {
                    val res = androidControl.launchApp(str("package"), host.adbTarget)
                    "[${res.backend} exit=${res.exitCode}]\n${res.output}"
                }
                "android_list_apps" -> {
                    val res = androidControl.listApps(str("filter"), host.adbTarget)
                    "[${res.backend} exit=${res.exitCode}]\n${res.output}"
                }
                "android_adb_shell" -> {
                    val res = androidControl.runShell(str("command"), host.adbTarget, int("timeout_seconds", 25))
                    "[${res.backend} exit=${res.exitCode}]\n${res.output}"
                }

                else -> error("Unknown tool: ${call.name}")
            }
            AgentToolResult(
                callId = call.id,
                name = call.name,
                ok = true,
                output = out,
                imagePath = generatedImagePath,
                durationMs = System.currentTimeMillis() - startMs,
            )
        }.getOrElse { e ->
            AgentToolResult(
                callId = call.id,
                name = call.name,
                ok = false,
                output = "Error: ${e.message}",
                durationMs = System.currentTimeMillis() - startMs,
            )
        }
    }

    private fun startBackgroundJob(command: String, cwd: File): String {
        cwd.mkdirs()
        val id = "job_${UUID.randomUUID().toString().take(6)}"
        val proc = ProcessBuilder("/system/bin/sh", "-c", command).directory(cwd).redirectErrorStream(true).start()
        val job = BackgroundJob(id = id, command = command, process = proc)
        backgroundJobs[id] = job
        Thread {
            runCatching {
                BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                    lines.forEach { line ->
                        synchronized(job.logBuffer) {
                            if (job.logBuffer.length < 32_000) job.logBuffer.appendLine(line)
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        return "Started background job $id: $command"
    }

    private fun checkBackgroundJobs(jobId: String?): String {
        val jobs = if (jobId.isNullOrBlank()) backgroundJobs.values.toList()
        else listOfNotNull(backgroundJobs[jobId])
        if (jobs.isEmpty()) return "該当するバックグラウンドジョブはありません。"
        return jobs.joinToString("\n\n") { j ->
            val alive = j.process.isAlive
            val log = synchronized(j.logBuffer) { j.logBuffer.toString().takeLast(2000) }
            "[${j.id}] alive=$alive ${if (!alive) "exit=${j.process.exitValue()}" else ""} cmd=${j.command}\n$log".trim()
        }
    }

    private fun killBackgroundJob(jobId: String): String {
        val job = backgroundJobs[jobId] ?: error("Job not found: $jobId")
        job.process.destroyForcibly()
        return "Stopped job $jobId"
    }

    private fun buildSystemInfo(host: AgentHostCallbacks): String {
        val hw = host.hardware
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val stat = StatFs(Environment.getDataDirectory().path)
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val tempC = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val linux = linuxBridge.queryStatus()
        return buildString {
            appendLine("App: ExpressLlama v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("SoC: ${hw.socManufacturer} ${hw.socModel} / GPU: ${hw.gpuName} / Cores: ${hw.cpuCores}")
            appendLine("RAM: avail=${formatBytes(mi.availMem)} / total=${formatBytes(mi.totalMem)}")
            appendLine("Storage Free: ${formatBytes(stat.availableBytes)} / ${formatBytes(stat.totalBytes)}")
            appendLine("Battery: ${level}% / Temp: ${tempC}°C")
            appendLine("Accelerators: HTP=${hw.hexagonProbeOk}(${hw.htpArch ?: "-"}) OpenCL=${hw.openClProbeOk} Vulkan=${hw.vulkanProbeOk}")
            appendLine("Linux Runtime: plugin=${linux.pluginInstalled} proot=${linux.prootReady} rootfs=${linux.rootfsInstalled} (${linux.statusDetail})")
            appendLine("SD Engine: installed=${host.sdEngine != null} models=${host.sdModels.size}")
            appendLine("Workspace: ${workspaceDirProvider().absolutePath}")
        }.trim()
    }

    private fun buildDateTime(tzId: String?): String {
        val tz = tzId?.takeIf { it.isNotBlank() }?.let { runCatching { TimeZone.getTimeZone(it) }.getOrNull() } ?: TimeZone.getDefault()
        val now = Date()
        val fmt = SimpleDateFormat("yyyy-MM-dd (E) HH:mm:ss Z", Locale.JAPAN).apply { timeZone = tz }
        return "Local: ${fmt.format(now)}\nTimeZone: ${tz.id}\nUnixEpoch: ${now.time / 1000L}"
    }

    private fun buildEnginesInfo(host: AgentHostCallbacks): String = buildString {
        appendLine("LLM Engines (${host.installedEngines.size}):")
        host.installedEngines.forEach { e ->
            appendLine("- ${e.variant.id}: ${e.llamaTag} (build=${e.llamaBuild}, backends=${e.backends.joinToString(",")}, htp=${e.availableHtpArches.joinToString(",")})")
        }
        val linux = linuxBridge.queryStatus()
        appendLine("Embedded Linux (DroidDeck GPL-3.0): proot=${linux.prootReady} wayland=${linux.waylandReady} rootfs=${linux.rootfsInstalled} desktop=${linux.desktopInstalled}")
        appendLine("Embedded Diffusion (stable-diffusion.cpp MIT): ${host.sdEngine?.versionTag ?: "未内蔵"} (models=${host.sdModels.size})")
    }.trim()

    private fun buildModelInfo(host: AgentHostCallbacks): String {
        val m = host.activeModel ?: return "モデルは未選択です。"
        return buildString {
            appendLine("Model: ${m.displayName}")
            appendLine("Arch: ${m.architecture ?: "?"} / Quant: ${m.quantLabel} / MoE=${m.isMoe}(${m.expertCount})")
            appendLine("Size: ${formatBytes(m.totalSizeBytes)} (lazyUFS=${formatBytes(m.lazyDiskBytes)})")
            appendLine("Context: ${host.contextUsed} / ${host.contextLimit} (modelMax=${m.maxContextLength})")
            appendLine("Last Speed: ${host.lastTokensPerSecond?.let { "%.1f tok/s".format(it) } ?: "未計測"}")
        }.trim()
    }
}
