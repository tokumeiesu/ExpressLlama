package io.github.tokumeiesu.expressllama.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.tokumeiesu.expressllama.BuildConfig
import io.github.tokumeiesu.expressllama.core.agent.AgentGoal
import io.github.tokumeiesu.expressllama.core.agent.AgentMemoryEntry
import io.github.tokumeiesu.expressllama.core.agent.AgentPermissionMode
import io.github.tokumeiesu.expressllama.core.agent.AgentScheduledTask
import io.github.tokumeiesu.expressllama.core.agent.McpServerConfig
import io.github.tokumeiesu.expressllama.core.model.AccelerationFailureRecord
import io.github.tokumeiesu.expressllama.core.model.BackendType
import io.github.tokumeiesu.expressllama.core.model.ContextSettings
import io.github.tokumeiesu.expressllama.core.model.ModelLaunchOverrides
import io.github.tokumeiesu.expressllama.core.model.SpeculativeMode
import io.github.tokumeiesu.expressllama.core.model.SpeedBenchmarkRecord
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import io.github.tokumeiesu.expressllama.core.runtime.SdModelOverrides
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.expressPrefs by preferencesDataStore(name = "express_llama_prefs")

enum class LinuxInputMode(val label: String) {
    DIRECT_TOUCH("ダイレクトタッチ（標準）"),
    TRACKPAD("トラックパッドモード"),
}

enum class AppColorTheme(val label: String) {
    DYNAMIC("ダイナミック"),
    INDIGO("インディゴ"),
    EMERALD("エメラルド"),
    SUNSET("サンセット"),
    ROSE("ローズ"),
    SLATE("スレート"),
}

enum class AppThemeMode(val label: String) {
    SYSTEM("システム"),
    LIGHT("ライト"),
    DARK("ダーク"),
}

enum class EnginePreference {
    AUTO,
    MOBIINFER_EMBEDDED,
    LLAMA_CPP_PLUGIN,
}

@Serializable
data class AppSettings(
    val modelsDir: String = StoragePaths.DEFAULT_SHARED_MODELS_DIR,
    val extraScanDirs: List<String> = emptyList(),
    val activeProjectDir: String? = StoragePaths.DEFAULT_PROJECTS_DIR,
    val recentProjectDirs: List<String> = listOf(StoragePaths.DEFAULT_PROJECTS_DIR),
    val enginePreference: EnginePreference = EnginePreference.AUTO,
    val githubRepo: String = BuildConfig.DEFAULT_GITHUB_REPO,
    val hfToken: String = "",
    val dynamicColor: Boolean = true,
    val colorTheme: AppColorTheme = AppColorTheme.DYNAMIC,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val appLanguage: String = "auto",
    val adbTarget: String = "",
    val autoCheckUpdates: Boolean = true,
    val wifiOnlyDownloads: Boolean = false,
    val exposeLanApi: Boolean = false,
    val lanApiKey: String = "",
    val localApiKey: String = "",
    val linuxInputMode: LinuxInputMode = LinuxInputMode.DIRECT_TOUCH,
    val linuxEnabled: Boolean = false,
    val cachedSidecarIndexJson: String = "",
    val defaultBackend: BackendType = BackendType.AUTO,
    val defaultSpeculative: SpeculativeMode = SpeculativeMode.AUTO,
    val defaultSpeculativeTypeId: String = "auto",
    val modelOverrides: Map<String, ModelLaunchOverrides> = emptyMap(),
    val sdModelOverrides: Map<String, SdModelOverrides> = emptyMap(),
    val failureHistory: List<AccelerationFailureRecord> = emptyList(),
    val speedHistory: List<SpeedBenchmarkRecord> = emptyList(),
    val activeModelId: String? = null,
    val systemPrompt: String = "",
    val temperature: Float = 0.7f,
    val maxTokens: Int = 2048,
    val lastSeenEngineBuild: Int = 0,
    val lastSeenAppVersionCode: Int = 0,
    val contextSettings: ContextSettings = ContextSettings(),
    val sleepIdleSeconds: Int = 0,
    val webSearchEnabled: Boolean = true,
    val smartToolSelection: Boolean = true,
    val agentPermissionMode: AgentPermissionMode = AgentPermissionMode.AUTO,
    val disabledToolIds: Set<String> = emptySet(),
    val disabledSkillNames: Set<String> = emptySet(),
    val mcpServers: List<McpServerConfig> = emptyList(),
    val agentMemories: List<AgentMemoryEntry> = emptyList(),
    val agentGoals: List<AgentGoal> = emptyList(),
    val scheduledTasks: List<AgentScheduledTask> = emptyList(),
)

@Singleton
class AppSettingsStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private object Keys {
        val MODELS_DIR = stringPreferencesKey("models_dir")
        val EXTRA_SCAN_DIRS = stringPreferencesKey("extra_scan_dirs")
        val ACTIVE_PROJECT_DIR = stringPreferencesKey("active_project_dir")
        val ACTIVE_PROJECT_NONE = booleanPreferencesKey("active_project_none")
        val RECENT_PROJECT_DIRS = stringPreferencesKey("recent_project_dirs")
        val ENGINE_PREFERENCE = stringPreferencesKey("engine_preference")
        val GITHUB_REPO = stringPreferencesKey("github_repo")
        val HF_TOKEN = stringPreferencesKey("hf_token")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val COLOR_THEME = stringPreferencesKey("color_theme")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val ADB_TARGET = stringPreferencesKey("adb_target")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val WIFI_ONLY_DL = booleanPreferencesKey("wifi_only_downloads")
        val EXPOSE_LAN_API = booleanPreferencesKey("expose_lan_api")
        val LAN_API_KEY = stringPreferencesKey("lan_api_key")
        val LOCAL_API_KEY = stringPreferencesKey("local_api_key")
        val LINUX_INPUT_MODE = stringPreferencesKey("linux_input_mode")
        val LINUX_ENABLED = booleanPreferencesKey("linux_enabled")
        val CACHED_SIDECAR_INDEX = stringPreferencesKey("cached_sidecar_index_json")
        val DEFAULT_BACKEND = stringPreferencesKey("default_backend")
        val DEFAULT_SPEC = stringPreferencesKey("default_spec")
        val DEFAULT_SPEC_ID = stringPreferencesKey("default_spec_type_id")
        val MODEL_OVERRIDES = stringPreferencesKey("model_overrides")
        val SD_MODEL_OVERRIDES = stringPreferencesKey("sd_model_overrides")
        val FAILURE_HISTORY = stringPreferencesKey("failure_history")
        val SPEED_HISTORY = stringPreferencesKey("speed_history")
        val ACTIVE_MODEL_ID = stringPreferencesKey("active_model_id")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
        val LAST_SEEN_ENGINE_BUILD = intPreferencesKey("last_seen_engine_build")
        val LAST_SEEN_APP_VERSION = intPreferencesKey("last_seen_app_version_code")
        val CONTEXT_SETTINGS = stringPreferencesKey("context_settings")
        val SLEEP_IDLE_SECONDS = intPreferencesKey("sleep_idle_seconds")
        val WEB_SEARCH_ENABLED = booleanPreferencesKey("web_search_enabled")
        val SMART_TOOL_SELECTION = booleanPreferencesKey("smart_tool_selection")
        val AGENT_PERMISSION_MODE = stringPreferencesKey("agent_permission_mode")
        val DISABLED_TOOL_IDS = stringPreferencesKey("disabled_tool_ids")
        val DISABLED_SKILL_NAMES = stringPreferencesKey("disabled_skill_names")
        val MCP_SERVERS = stringPreferencesKey("mcp_servers")
        val AGENT_MEMORIES = stringPreferencesKey("agent_memories")
        val AGENT_GOALS = stringPreferencesKey("agent_goals")
        val SCHEDULED_TASKS = stringPreferencesKey("scheduled_tasks")
    }

    val settingsFlow: Flow<AppSettings> = context.expressPrefs.data.map { p -> readFrom(p) }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.expressPrefs.edit { prefs ->
            val current = readFrom(prefs)
            val rawNext = transform(current)
            val withLan = if (rawNext.exposeLanApi && rawNext.lanApiKey.isBlank()) {
                rawNext.copy(lanApiKey = "el-${UUID.randomUUID().toString().replace("-", "")}")
            } else {
                rawNext
            }
            val next = if (withLan.localApiKey.isBlank()) {
                withLan.copy(localApiKey = "el-local-${UUID.randomUUID().toString().replace("-", "")}")
            } else {
                withLan
            }
            prefs[Keys.MODELS_DIR] = next.modelsDir
            prefs[Keys.EXTRA_SCAN_DIRS] = json.encodeToString(next.extraScanDirs)
            if (next.activeProjectDir == null) {
                prefs[Keys.ACTIVE_PROJECT_NONE] = true
                prefs.remove(Keys.ACTIVE_PROJECT_DIR)
            } else {
                prefs[Keys.ACTIVE_PROJECT_NONE] = false
                prefs[Keys.ACTIVE_PROJECT_DIR] = next.activeProjectDir
            }
            prefs[Keys.RECENT_PROJECT_DIRS] = json.encodeToString(next.recentProjectDirs.distinct().take(12))
            prefs[Keys.ENGINE_PREFERENCE] = next.enginePreference.name
            prefs[Keys.GITHUB_REPO] = next.githubRepo
            prefs[Keys.HF_TOKEN] = next.hfToken
            prefs[Keys.DYNAMIC_COLOR] = next.colorTheme == AppColorTheme.DYNAMIC
            prefs[Keys.COLOR_THEME] = next.colorTheme.name
            prefs[Keys.THEME_MODE] = next.themeMode.name
            prefs[Keys.APP_LANGUAGE] = next.appLanguage
            prefs[Keys.ADB_TARGET] = next.adbTarget
            prefs[Keys.AUTO_CHECK_UPDATES] = next.autoCheckUpdates
            prefs[Keys.WIFI_ONLY_DL] = next.wifiOnlyDownloads
            prefs[Keys.EXPOSE_LAN_API] = next.exposeLanApi
            prefs[Keys.LAN_API_KEY] = next.lanApiKey
            prefs[Keys.LOCAL_API_KEY] = next.localApiKey
            prefs[Keys.LINUX_INPUT_MODE] = next.linuxInputMode.name
            prefs[Keys.LINUX_ENABLED] = next.linuxEnabled
            prefs[Keys.CACHED_SIDECAR_INDEX] = next.cachedSidecarIndexJson
            prefs[Keys.DEFAULT_BACKEND] = next.defaultBackend.name
            prefs[Keys.DEFAULT_SPEC] = next.defaultSpeculative.name
            prefs[Keys.DEFAULT_SPEC_ID] = next.defaultSpeculativeTypeId
            prefs[Keys.MODEL_OVERRIDES] = json.encodeToString(next.modelOverrides)
            prefs[Keys.SD_MODEL_OVERRIDES] = json.encodeToString(next.sdModelOverrides)
            prefs[Keys.FAILURE_HISTORY] = json.encodeToString(next.failureHistory.takeLast(64))
            prefs[Keys.SPEED_HISTORY] = json.encodeToString(next.speedHistory.takeLast(64))
            if (next.activeModelId != null) {
                prefs[Keys.ACTIVE_MODEL_ID] = next.activeModelId
            } else {
                prefs.remove(Keys.ACTIVE_MODEL_ID)
            }
            prefs[Keys.SYSTEM_PROMPT] = next.systemPrompt
            prefs[Keys.TEMPERATURE] = next.temperature.coerceIn(0f, 2f)
            prefs[Keys.MAX_TOKENS] = next.maxTokens.coerceIn(64, 2_000_000)
            prefs[Keys.LAST_SEEN_ENGINE_BUILD] = next.lastSeenEngineBuild
            prefs[Keys.LAST_SEEN_APP_VERSION] = next.lastSeenAppVersionCode
            prefs[Keys.CONTEXT_SETTINGS] = json.encodeToString(next.contextSettings)
            prefs[Keys.SLEEP_IDLE_SECONDS] = next.sleepIdleSeconds.coerceIn(0, 3600)
            prefs[Keys.WEB_SEARCH_ENABLED] = next.webSearchEnabled
            prefs[Keys.SMART_TOOL_SELECTION] = next.smartToolSelection
            prefs[Keys.AGENT_PERMISSION_MODE] = next.agentPermissionMode.name
            prefs[Keys.DISABLED_TOOL_IDS] = json.encodeToString(next.disabledToolIds)
            prefs[Keys.DISABLED_SKILL_NAMES] = json.encodeToString(next.disabledSkillNames)
            prefs[Keys.MCP_SERVERS] = json.encodeToString(next.mcpServers)
            prefs[Keys.AGENT_MEMORIES] = json.encodeToString(next.agentMemories.takeLast(200))
            prefs[Keys.AGENT_GOALS] = json.encodeToString(next.agentGoals.takeLast(100))
            prefs[Keys.SCHEDULED_TASKS] = json.encodeToString(next.scheduledTasks.takeLast(100))
        }
    }

    private inline fun <reified T> decode(raw: String?, default: T): T =
        raw?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() } ?: default

    private fun readFrom(p: Preferences): AppSettings = AppSettings(
        modelsDir = p[Keys.MODELS_DIR] ?: StoragePaths.DEFAULT_SHARED_MODELS_DIR,
        extraScanDirs = decode(p[Keys.EXTRA_SCAN_DIRS], emptyList()),
        activeProjectDir = if (p[Keys.ACTIVE_PROJECT_NONE] == true) null
        else (p[Keys.ACTIVE_PROJECT_DIR] ?: StoragePaths.DEFAULT_PROJECTS_DIR),
        recentProjectDirs = decode(p[Keys.RECENT_PROJECT_DIRS], listOf(StoragePaths.DEFAULT_PROJECTS_DIR))
            .ifEmpty { listOf(StoragePaths.DEFAULT_PROJECTS_DIR) },
        enginePreference = p[Keys.ENGINE_PREFERENCE]
            ?.let { runCatching { EnginePreference.valueOf(it) }.getOrNull() }
            ?: EnginePreference.AUTO,
        githubRepo = p[Keys.GITHUB_REPO] ?: BuildConfig.DEFAULT_GITHUB_REPO,
        hfToken = p[Keys.HF_TOKEN].orEmpty(),
        dynamicColor = p[Keys.DYNAMIC_COLOR] ?: true,
        colorTheme = p[Keys.COLOR_THEME]
            ?.let { runCatching { AppColorTheme.valueOf(it) }.getOrNull() }
            ?: if (p[Keys.DYNAMIC_COLOR] == false) AppColorTheme.INDIGO else AppColorTheme.DYNAMIC,
        themeMode = p[Keys.THEME_MODE]
            ?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
            ?: AppThemeMode.SYSTEM,
        appLanguage = p[Keys.APP_LANGUAGE] ?: "auto",
        adbTarget = p[Keys.ADB_TARGET].orEmpty(),
        autoCheckUpdates = p[Keys.AUTO_CHECK_UPDATES] ?: true,
        wifiOnlyDownloads = p[Keys.WIFI_ONLY_DL] ?: false,
        exposeLanApi = p[Keys.EXPOSE_LAN_API] ?: false,
        lanApiKey = p[Keys.LAN_API_KEY].orEmpty(),
        localApiKey = p[Keys.LOCAL_API_KEY].orEmpty(),
        linuxInputMode = p[Keys.LINUX_INPUT_MODE]
            ?.let { runCatching { LinuxInputMode.valueOf(it) }.getOrNull() }
            ?: LinuxInputMode.DIRECT_TOUCH,
        linuxEnabled = p[Keys.LINUX_ENABLED] ?: false,
        cachedSidecarIndexJson = p[Keys.CACHED_SIDECAR_INDEX].orEmpty(),
        defaultBackend = p[Keys.DEFAULT_BACKEND]
            ?.let { runCatching { BackendType.valueOf(it) }.getOrNull() }
            ?: BackendType.AUTO,
        defaultSpeculative = p[Keys.DEFAULT_SPEC]
            ?.let { runCatching { SpeculativeMode.valueOf(it) }.getOrNull() }
            ?: SpeculativeMode.AUTO,
        defaultSpeculativeTypeId = p[Keys.DEFAULT_SPEC_ID] ?: "auto",
        modelOverrides = decode(p[Keys.MODEL_OVERRIDES], emptyMap()),
        sdModelOverrides = decode(p[Keys.SD_MODEL_OVERRIDES], emptyMap()),
        failureHistory = decode(p[Keys.FAILURE_HISTORY], emptyList()),
        speedHistory = decode(p[Keys.SPEED_HISTORY], emptyList()),
        activeModelId = p[Keys.ACTIVE_MODEL_ID],
        systemPrompt = p[Keys.SYSTEM_PROMPT] ?: "",
        temperature = p[Keys.TEMPERATURE] ?: 0.7f,
        maxTokens = p[Keys.MAX_TOKENS] ?: 2048,
        lastSeenEngineBuild = p[Keys.LAST_SEEN_ENGINE_BUILD] ?: 0,
        lastSeenAppVersionCode = p[Keys.LAST_SEEN_APP_VERSION] ?: 0,
        contextSettings = decode(p[Keys.CONTEXT_SETTINGS], ContextSettings()),
        sleepIdleSeconds = p[Keys.SLEEP_IDLE_SECONDS] ?: 0,
        webSearchEnabled = p[Keys.WEB_SEARCH_ENABLED] ?: true,
        smartToolSelection = p[Keys.SMART_TOOL_SELECTION] ?: true,
        agentPermissionMode = p[Keys.AGENT_PERMISSION_MODE]
            ?.let { runCatching { AgentPermissionMode.valueOf(it) }.getOrNull() }
            ?: AgentPermissionMode.AUTO,
        disabledToolIds = decode(p[Keys.DISABLED_TOOL_IDS], emptySet()),
        disabledSkillNames = decode(p[Keys.DISABLED_SKILL_NAMES], emptySet()),
        mcpServers = decode(p[Keys.MCP_SERVERS], emptyList()),
        agentMemories = decode(p[Keys.AGENT_MEMORIES], emptyList()),
        agentGoals = decode(p[Keys.AGENT_GOALS], emptyList()),
        scheduledTasks = decode(p[Keys.SCHEDULED_TASKS], emptyList()),
    )
}
