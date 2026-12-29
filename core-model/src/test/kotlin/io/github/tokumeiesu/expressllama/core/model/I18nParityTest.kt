package io.github.tokumeiesu.expressllama.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class I18nParityTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun allLanguagePacksHaveIdenticalKeysAndNonBlankValues() {
        val i18nDir = listOf(
            File("../app/src/main/assets/i18n"),
            File("app/src/main/assets/i18n"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/assets/i18n")

        val files = i18nDir.listFiles { _, name -> name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()
        assertTrue("Expected at least ja.json and en.json", files.size >= 2)

        val packs = files.associate { f ->
            val map = json.parseToJsonElement(f.readText(Charsets.UTF_8)).jsonObject
                .mapValues { it.value.jsonPrimitive.content }
            f.name to map
        }

        val jaKeys = packs["ja.json"]?.keys ?: error("Missing ja.json")
        assertTrue("Expected comprehensive translations (>200 keys), got ${jaKeys.size}", jaKeys.size >= 200)

        packs.forEach { (name, map) ->
            val missing = jaKeys - map.keys
            val extra = map.keys - jaKeys
            assertEquals("$name missing keys: $missing", emptySet<String>(), missing)
            assertEquals("$name extra keys: $extra", emptySet<String>(), extra)
            val blanks = map.filterValues { it.isBlank() }.keys
            assertEquals("$name blank values: $blanks", emptySet<String>(), blanks)
        }
    }
}
