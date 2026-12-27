package io.github.tokumeiesu.expressllama.core.runtime

import android.content.Context
import android.content.pm.PackageManager
import io.github.tokumeiesu.expressllama.core.model.EngineVariant
import java.io.File

data class InstalledEngine(
    val variant: EngineVariant,
    val packageName: String,
    val llamaTag: String,
    val llamaBuild: Int,
    val backends: Set<String>,
    val nativeLibDir: String,
    val serverBinary: File,
    val availableHtpArches: List<String>,
    val capabilitiesJson: String? = null,
)

class EnginePluginLocator(private val context: Context) {
    fun findAll(): List<InstalledEngine> =
        EngineVariant.entries.mapNotNull { find(it) }

    fun find(variant: EngineVariant): InstalledEngine? = runCatching {
        val pm = context.packageManager
        val info = pm.getApplicationInfo(variant.packageName, PackageManager.GET_META_DATA)
        val pkgInfo = pm.getPackageInfo(variant.packageName, 0)
        val meta = info.metaData
        val libDir = info.nativeLibraryDir ?: return@runCatching null
        val server = File(libDir, "libllama_server.so")
        if (!server.exists()) return@runCatching null

        val llamaTag = meta?.getString("io.github.tokumeiesu.expressllama.engine.llama_tag")
            ?: pkgInfo.versionName ?: "unknown"
        val llamaBuild = meta?.getString("io.github.tokumeiesu.expressllama.engine.llama_build")?.toIntOrNull()
            ?: pkgInfo.longVersionCode.toInt()
        val backends = meta?.getString("io.github.tokumeiesu.expressllama.engine.backends")
            ?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }?.toSet()
            ?: emptySet()

        val htpArches = File(libDir).listFiles()
            ?.mapNotNull { f ->
                Regex("""^libggml-htp-(v\d+)\.so$""").matchEntire(f.name)?.groupValues?.get(1)
            }
            ?.sorted()
            ?: emptyList()

        val capsJson = runCatching {
            pm.getResourcesForApplication(variant.packageName).assets.open("capabilities.json")
                .bufferedReader().use { it.readText() }
        }.getOrNull()

        InstalledEngine(
            variant = variant,
            packageName = variant.packageName,
            llamaTag = llamaTag,
            llamaBuild = llamaBuild,
            backends = backends,
            nativeLibDir = libDir,
            serverBinary = server,
            availableHtpArches = htpArches,
            capabilitiesJson = capsJson,
        )
    }.getOrNull()

    fun pickPreferred(preferred: EngineVariant): InstalledEngine? =
        find(preferred) ?: findAll().firstOrNull()
}
