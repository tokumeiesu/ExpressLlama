package io.github.tokumeiesu.expressllama.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.tokumeiesu.expressllama.BuildConfig
import io.github.tokumeiesu.expressllama.core.model.AccelerationFailureRecord
import io.github.tokumeiesu.expressllama.core.model.BackendType
import io.github.tokumeiesu.expressllama.core.model.ModelLaunchOverrides
import io.github.tokumeiesu.expressllama.core.model.SpeculativeMode
import io.github.tokumeiesu.expressllama.core.model.StoragePaths
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.expressPrefs by preferencesDataStore(name = "express_llama_prefs")

@Serializable
data class AppSettings(
    val modelsDir: String = StoragePaths.DEFAULT_SHARED_MODELS_DIR,
    val extraScanDirs: List<String> = emptyList(),
    val githubRepo: String = BuildConfig.DEFAULT_GITHUB_REPO,
    val hfToken: String = "",
    val dynamicColor: Boolean = true,
    val autoCheckUpdates: Boolean = true,
    val wifiOnlyDownloads: Boolean = false,
    val exposeLanApi: Boolean = false,
    val lanApiKey: String = "",
    val cachedSidecarIndexJson: String = "",
    val defaultBackend: BackendType = BackendType.AUTO,
    val defaultSpeculative: SpeculativeMode = SpeculativeMode.AUTO,
    val defaultSpeculativeTypeId: String = "auto",
    val modelOverrides: Map<String, ModelLaunchOverrides> = emptyMap(),
    val failureHistory: List<AccelerationFailureRecord> = emptyList(),
    val activeModelId: String? = null,
    val systemPrompt: String = "あなたは親切で正確なAIアシスタントです。日本語で分かりやすく回答してください。",
    val temperature: Float = 0.7f,
    val maxTokens: Int = 2048,
    val lastSeenEngineBuild: Int = 0,
    val lastSeenAppVersionCode: Int = 0,
)

@Singleton
class AppSettingsStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private object Keys {
        val MODELS_DIR = stringPreferencesKey("models_dir")
        val EXTRA_SCAN_DIRS = stringPreferencesKey("extra_scan_dirs")
        val GITHUB_REPO = stringPreferencesKey("github_repo")
        val HF_TOKEN = stringPreferencesKey("hf_token")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val WIFI_ONLY_DL = booleanPreferencesKey("wifi_only_downloads")
        val EXPOSE_LAN_API = booleanPreferencesKey("expose_lan_api")
        val LAN_API_KEY = stringPreferencesKey("lan_api_key")
        val CACHED_SIDECAR_INDEX = stringPreferencesKey("cached_sidecar_index_json")
        val DEFAULT_BACKEND = stringPreferencesKey("default_backend")
        val DEFAULT_SPEC = stringPreferencesKey("default_spec")
        val DEFAULT_SPEC_ID = stringPreferencesKey("default_spec_type_id")
        val MODEL_OVERRIDES = stringPreferencesKey("model_overrides")
        val FAILURE_HISTORY = stringPreferencesKey("failure_history")
        val ACTIVE_MODEL_ID = stringPreferencesKey("active_model_id")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val TEMPERATURE = androidx.datastore.preferences.core.floatPreferencesKey("temperature")
        val MAX_TOKENS = androidx.datastore.preferences.core.intPreferencesKey("max_tokens")
        val LAST_SEEN_ENGINE_BUILD = androidx.datastore.preferences.core.intPreferencesKey("last_seen_engine_build")
        val LAST_SEEN_APP_VERSION = androidx.datastore.preferences.core.intPreferencesKey("last_seen_app_version_code")
    }

    val settingsFlow: Flow<AppSettings> = context.expressPrefs.data.map { p -> readFrom(p) }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.expressPrefs.edit { prefs ->
            val current = readFrom(prefs)
            val rawNext = transform(current)
            val next = if (rawNext.exposeLanApi && rawNext.lanApiKey.isBlank()) {
                rawNext.copy(lanApiKey = "el-${UUID.randomUUID().toString().replace("-", "")}")
            } else {
                rawNext
            }
            prefs[Keys.MODELS_DIR] = next.modelsDir
            prefs[Keys.EXTRA_SCAN_DIRS] = json.encodeToString(next.extraScanDirs)
            prefs[Keys.GITHUB_REPO] = next.githubRepo
            prefs[Keys.HF_TOKEN] = next.hfToken
            prefs[Keys.DYNAMIC_COLOR] = next.dynamicColor
            prefs[Keys.AUTO_CHECK_UPDATES] = next.autoCheckUpdates
            prefs[Keys.WIFI_ONLY_DL] = next.wifiOnlyDownloads
            prefs[Keys.EXPOSE_LAN_API] = next.exposeLanApi
            prefs[Keys.LAN_API_KEY] = next.lanApiKey
            prefs[Keys.CACHED_SIDECAR_INDEX] = next.cachedSidecarIndexJson
            prefs[Keys.DEFAULT_BACKEND] = next.defaultBackend.name
            prefs[Keys.DEFAULT_SPEC] = next.defaultSpeculative.name
            prefs[Keys.DEFAULT_SPEC_ID] = next.defaultSpeculativeTypeId
            prefs[Keys.MODEL_OVERRIDES] = json.encodeToString(next.modelOverrides)
            prefs[Keys.FAILURE_HISTORY] = json.encodeToString(next.failureHistory.takeLast(64))
            if (next.activeModelId != null) prefs[Keys.ACTIVE_MODEL_ID] = next.activeModelId
            prefs[Keys.SYSTEM_PROMPT] = next.systemPrompt
            prefs[Keys.TEMPERATURE] = next.temperature.coerceIn(0f, 2f)
            prefs[Keys.MAX_TOKENS] = next.maxTokens.coerceIn(64, 2_000_000)
            prefs[Keys.LAST_SEEN_ENGINE_BUILD] = next.lastSeenEngineBuild
            prefs[Keys.LAST_SEEN_APP_VERSION] = next.lastSeenAppVersionCode
        }
    }

    private fun readFrom(p: androidx.datastore.preferences.core.Preferences): AppSettings = AppSettings(
        modelsDir = p[Keys.MODELS_DIR] ?: StoragePaths.DEFAULT_SHARED_MODELS_DIR,
        extraScanDirs = p[Keys.EXTRA_SCAN_DIRS]
            ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
            ?: emptyList(),
        githubRepo = p[Keys.GITHUB_REPO] ?: BuildConfig.DEFAULT_GITHUB_REPO,
        hfToken = p[Keys.HF_TOKEN].orEmpty(),
        dynamicColor = p[Keys.DYNAMIC_COLOR] ?: true,
        autoCheckUpdates = p[Keys.AUTO_CHECK_UPDATES] ?: true,
        wifiOnlyDownloads = p[Keys.WIFI_ONLY_DL] ?: false,
        exposeLanApi = p[Keys.EXPOSE_LAN_API] ?: false,
        lanApiKey = p[Keys.LAN_API_KEY].orEmpty(),
        cachedSidecarIndexJson = p[Keys.CACHED_SIDECAR_INDEX].orEmpty(),
        defaultBackend = p[Keys.DEFAULT_BACKEND]
            ?.let { runCatching { BackendType.valueOf(it) }.getOrNull() }
            ?: BackendType.AUTO,
        defaultSpeculative = p[Keys.DEFAULT_SPEC]
            ?.let { runCatching { SpeculativeMode.valueOf(it) }.getOrNull() }
            ?: SpeculativeMode.AUTO,
        defaultSpeculativeTypeId = p[Keys.DEFAULT_SPEC_ID] ?: "auto",
        modelOverrides = p[Keys.MODEL_OVERRIDES]
            ?.let { runCatching { json.decodeFromString<Map<String, ModelLaunchOverrides>>(it) }.getOrNull() }
            ?: emptyMap(),
        failureHistory = p[Keys.FAILURE_HISTORY]
            ?.let { runCatching { json.decodeFromString<List<AccelerationFailureRecord>>(it) }.getOrNull() }
            ?: emptyList(),
        activeModelId = p[Keys.ACTIVE_MODEL_ID],
        systemPrompt = p[Keys.SYSTEM_PROMPT]
            ?: "あなたは親切で正確なAIアシスタントです。日本語で分かりやすく回答してください。",
        temperature = p[Keys.TEMPERATURE] ?: 0.7f,
        maxTokens = p[Keys.MAX_TOKENS] ?: 2048,
        lastSeenEngineBuild = p[Keys.LAST_SEEN_ENGINE_BUILD] ?: 0,
        lastSeenAppVersionCode = p[Keys.LAST_SEEN_APP_VERSION] ?: 0,
    )
}
