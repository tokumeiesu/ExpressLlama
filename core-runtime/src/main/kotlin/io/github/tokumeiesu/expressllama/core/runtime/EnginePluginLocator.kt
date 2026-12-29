package io.github.tokumeiesu.expressllama.core.runtime

import android.content.Context
import android.content.pm.PackageManager
import io.github.tokumeiesu.expressllama.core.model.EngineVariant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    val isInApp: Boolean = false,
)

class EnginePluginLocator(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun enginesRootDir(): File = File(context.filesDir, "engines")

    fun findAll(): List<InstalledEngine> =
        EngineVariant.entries.mapNotNull { find(it) }

    fun find(variant: EngineVariant): InstalledEngine? {
        val inApp = findInApp(variant)
        val apkPlugin = findLegacyApkPlugin(variant)
        return when {
            inApp != null && apkPlugin != null ->
                if (inApp.llamaBuild >= apkPlugin.llamaBuild) inApp else apkPlugin
            inApp != null -> inApp
            else -> apkPlugin
        }
    }

    private fun findInApp(variant: EngineVariant): InstalledEngine? = runCatching {
        val variantDir = File(enginesRootDir(), variant.id)
        if (!variantDir.isDirectory) return@runCatching null
        val activeName = File(variantDir, "active.txt").takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
        val candidates = listOfNotNull(activeName?.let { File(variantDir, it) }) +
            variantDir.listFiles { f -> f.isDirectory && !f.name.endsWith(".tmp") }.orEmpty().sortedByDescending { it.lastModified() }
        val dir = candidates.firstOrNull { File(it, "libllama_server.so").isFile } ?: return@runCatching null
        val server = File(dir, "libllama_server.so")
        val metaObj = File(dir, "engine-meta.json").takeIf { it.isFile }?.readText()?.let {
            runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull()
        }
        val llamaTag = metaObj?.get("llamaTag")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: dir.name
        val llamaBuild = metaObj?.get("llamaBuild")?.jsonPrimitive?.intOrNull
            ?: Regex("""b(\d+)""").find(llamaTag)?.groupValues?.get(1)?.toIntOrNull()
            ?: 0
        val backends = metaObj?.get("backends")?.jsonPrimitive?.content
            ?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }?.toSet()
            ?: if (variant == EngineVariant.SNAPDRAGON) setOf("hexagon", "opencl", "cpu") else setOf("vulkan", "cpu")
        val htpArches = dir.listFiles()
            ?.mapNotNull { f -> Regex("""^libggml-htp-(v\d+)\.so$""").matchEntire(f.name)?.groupValues?.get(1) }
            ?.sorted()
            ?: emptyList()
        val capsJson = File(dir, "capabilities.json").takeIf { it.isFile }?.readText()
        InstalledEngine(
            variant = variant,
            packageName = variant.packageName,
            llamaTag = llamaTag,
            llamaBuild = llamaBuild,
            backends = backends,
            nativeLibDir = dir.absolutePath,
            serverBinary = server,
            availableHtpArches = htpArches,
            capabilitiesJson = capsJson,
            isInApp = true,
        )
    }.getOrNull()

    private fun findLegacyApkPlugin(variant: EngineVariant): InstalledEngine? = runCatching {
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
            isInApp = false,
        )
    }.getOrNull()

    fun pickPreferred(preferred: EngineVariant): InstalledEngine? =
        find(preferred) ?: findAll().firstOrNull()
}
