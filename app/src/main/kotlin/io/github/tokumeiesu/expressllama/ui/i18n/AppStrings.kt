package io.github.tokumeiesu.expressllama.ui.i18n

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

data class LanguageOption(
    val code: String,
    val displayName: String,
)

/**
 * Extensible single-file JSON i18n pack loader.
 *
 * Adding a new language is as simple as dropping ONE `<lang>.json` file into
 * `app/src/main/assets/i18n/` containing `"_meta.name"` and `"_meta.code"` — no Kotlin code
 * changes are required. Missing keys fall back cleanly: selected -> `en` -> `ja` -> raw key.
 */
class LocalizedStrings(
    val languageCode: String,
    private val primary: Map<String, String>,
    private val englishFallback: Map<String, String>,
    private val japaneseFallback: Map<String, String>,
) {
    operator fun get(key: String): String =
        primary[key] ?: englishFallback[key] ?: japaneseFallback[key] ?: key

    fun format(key: String, vararg args: Any): String = runCatching {
        get(key).format(Locale.forLanguageTag(languageCode), *args)
    }.getOrDefault(get(key))

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val cache = mutableMapOf<String, Map<String, String>>()

        val EMPTY = LocalizedStrings("ja", emptyMap(), emptyMap(), emptyMap())

        fun availableLanguages(context: Context): List<LanguageOption> {
            val files = runCatching { context.assets.list("i18n")?.filter { it.endsWith(".json") }.orEmpty() }.getOrDefault(emptyList())
            return files.sorted().map { file ->
                val code = file.removeSuffix(".json")
                val map = loadPack(context, code)
                LanguageOption(
                    code = map["_meta.code"] ?: code,
                    displayName = map["_meta.name"] ?: code,
                )
            }
        }

        fun resolveLanguageCode(preferred: String, deviceLocale: Locale = Locale.getDefault(), available: Set<String>): String {
            if (preferred.isNotBlank() && preferred != "auto" && preferred in available) return preferred
            val lang = deviceLocale.language.lowercase()
            if (lang in available) return lang
            return if ("en" in available) "en" else "ja"
        }

        fun load(context: Context, preferredLanguage: String): LocalizedStrings {
            val langs = availableLanguages(context).map { it.code }.toSet()
            val resolved = resolveLanguageCode(preferredLanguage, Locale.getDefault(), langs)
            val en = loadPack(context, "en")
            val ja = loadPack(context, "ja")
            val primary = when (resolved) {
                "en" -> en
                "ja" -> ja
                else -> loadPack(context, resolved)
            }
            return LocalizedStrings(
                languageCode = resolved,
                primary = primary,
                englishFallback = en,
                japaneseFallback = ja,
            )
        }

        private fun loadPack(context: Context, code: String): Map<String, String> {
            cache[code]?.let { return it }
            val parsed = runCatching {
                val raw = context.assets.open("i18n/$code.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
                json.parseToJsonElement(raw).jsonObject.mapValues { it.value.jsonPrimitive.content }
            }.getOrDefault(emptyMap())
            cache[code] = parsed
            return parsed
        }
    }
}

val LocalStrings = staticCompositionLocalOf { LocalizedStrings.EMPTY }
