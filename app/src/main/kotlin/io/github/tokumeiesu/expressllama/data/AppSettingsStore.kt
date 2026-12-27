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
    val defaultBackend: BackendType = BackendType.AUTO,
    val defaultSpeculative: SpeculativeMode = SpeculativeMode.AUTO,
    val modelOverrides: Map<String, ModelLaunchOverrides> = emptyMap(),
    val failureHistory: List<AccelerationFailureRecord> = emptyList(),
    val activeModelId: String? = null,
    val systemPrompt: String = "あなたは親切で正確なAIアシスタントです。日本語で分かりやすく回答してください。",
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
        val DEFAULT_BACKEND = stringPreferencesKey("default_backend")
        val DEFAULT_SPEC = stringPreferencesKey("default_spec")
        val MODEL_OVERRIDES = stringPreferencesKey("model_overrides")
        val FAILURE_HISTORY = stringPreferencesKey("failure_history")
        val ACTIVE_MODEL_ID = stringPreferencesKey("active_model_id")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
    }

    val settingsFlow: Flow<AppSettings> = context.expressPrefs.data.map { p ->
        AppSettings(
            modelsDir = p[Keys.MODELS_DIR] ?: StoragePaths.DEFAULT_SHARED_MODELS_DIR,
            extraScanDirs = p[Keys.EXTRA_SCAN_DIRS]
                ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
                ?: emptyList(),
            githubRepo = p[Keys.GITHUB_REPO] ?: BuildConfig.DEFAULT_GITHUB_REPO,
            hfToken = p[Keys.HF_TOKEN].orEmpty(),
            dynamicColor = p[Keys.DYNAMIC_COLOR] ?: true,
            autoCheckUpdates = p[Keys.AUTO_CHECK_UPDATES] ?: true,
            defaultBackend = p[Keys.DEFAULT_BACKEND]
                ?.let { runCatching { BackendType.valueOf(it) }.getOrNull() }
                ?: BackendType.AUTO,
            defaultSpeculative = p[Keys.DEFAULT_SPEC]
                ?.let { runCatching { SpeculativeMode.valueOf(it) }.getOrNull() }
                ?: SpeculativeMode.AUTO,
            modelOverrides = p[Keys.MODEL_OVERRIDES]
                ?.let { runCatching { json.decodeFromString<Map<String, ModelLaunchOverrides>>(it) }.getOrNull() }
                ?: emptyMap(),
            failureHistory = p[Keys.FAILURE_HISTORY]
                ?.let { runCatching { json.decodeFromString<List<AccelerationFailureRecord>>(it) }.getOrNull() }
                ?: emptyList(),
            activeModelId = p[Keys.ACTIVE_MODEL_ID],
            systemPrompt = p[Keys.SYSTEM_PROMPT]
                ?: "あなたは親切で正確なAIアシスタントです。日本語で分かりやすく回答してください。",
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.expressPrefs.edit { prefs ->
            val current = AppSettings(
                modelsDir = prefs[Keys.MODELS_DIR] ?: StoragePaths.DEFAULT_SHARED_MODELS_DIR,
                extraScanDirs = prefs[Keys.EXTRA_SCAN_DIRS]
                    ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
                    ?: emptyList(),
                githubRepo = prefs[Keys.GITHUB_REPO] ?: BuildConfig.DEFAULT_GITHUB_REPO,
                hfToken = prefs[Keys.HF_TOKEN].orEmpty(),
                dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
                autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
                defaultBackend = prefs[Keys.DEFAULT_BACKEND]
                    ?.let { runCatching { BackendType.valueOf(it) }.getOrNull() }
                    ?: BackendType.AUTO,
                defaultSpeculative = prefs[Keys.DEFAULT_SPEC]
                    ?.let { runCatching { SpeculativeMode.valueOf(it) }.getOrNull() }
                    ?: SpeculativeMode.AUTO,
                modelOverrides = prefs[Keys.MODEL_OVERRIDES]
                    ?.let { runCatching { json.decodeFromString<Map<String, ModelLaunchOverrides>>(it) }.getOrNull() }
                    ?: emptyMap(),
                failureHistory = prefs[Keys.FAILURE_HISTORY]
                    ?.let { runCatching { json.decodeFromString<List<AccelerationFailureRecord>>(it) }.getOrNull() }
                    ?: emptyList(),
                activeModelId = prefs[Keys.ACTIVE_MODEL_ID],
                systemPrompt = prefs[Keys.SYSTEM_PROMPT]
                    ?: "あなたは親切で正確なAIアシスタントです。日本語で分かりやすく回答してください。",
            )
            val next = transform(current)
            prefs[Keys.MODELS_DIR] = next.modelsDir
            prefs[Keys.EXTRA_SCAN_DIRS] = json.encodeToString(next.extraScanDirs)
            prefs[Keys.GITHUB_REPO] = next.githubRepo
            prefs[Keys.HF_TOKEN] = next.hfToken
            prefs[Keys.DYNAMIC_COLOR] = next.dynamicColor
            prefs[Keys.AUTO_CHECK_UPDATES] = next.autoCheckUpdates
            prefs[Keys.DEFAULT_BACKEND] = next.defaultBackend.name
            prefs[Keys.DEFAULT_SPEC] = next.defaultSpeculative.name
            prefs[Keys.MODEL_OVERRIDES] = json.encodeToString(next.modelOverrides)
            prefs[Keys.FAILURE_HISTORY] = json.encodeToString(next.failureHistory.takeLast(64))
            if (next.activeModelId != null) prefs[Keys.ACTIVE_MODEL_ID] = next.activeModelId
            prefs[Keys.SYSTEM_PROMPT] = next.systemPrompt
        }
    }
}
