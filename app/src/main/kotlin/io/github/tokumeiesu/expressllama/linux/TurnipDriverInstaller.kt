package io.github.tokumeiesu.expressllama.linux

import android.content.Context
import android.os.Build
import com.github.luben.zstd.ZstdInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream

data class TurnipDriverInfo(
    val id: String,
    val driverPath: String,
    val libraryName: String,
)

/**
 * Unpacks DroidDeck's bundled AdrenoTools Turnip Vulkan driver (`adrenotools-turnip-sdk36.tzst`
 * for Adreno 8xx / Android 16+, or `adrenotools-turnip25.1.0.tzst` for Adreno 7xx) so the
 * embedded Wayland compositor renders hardware-accelerated frames instead of a black screen.
 *
 * Ported from DroidDeck's `TurnipDriver.java` (GPL-3.0-or-later).
 */
object TurnipDriverInstaller {
    private const val DRIVER_A8XX = "turnip-sdk36"
    private const val DRIVER_A7XX = "turnip25.1.0"
    private const val KGSL_NODE = "/dev/kgsl-3d0"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun ensureInstalled(context: Context): TurnipDriverInfo? {
        // Turnip AdrenoTools drivers require /dev/kgsl-3d0 (Qualcomm Adreno).
        if (!File(KGSL_NODE).exists()) return null

        val id = if (Build.VERSION.SDK_INT >= 36) DRIVER_A8XX else DRIVER_A7XX
        val baseDir = File(context.filesDir, "graphics_driver")
        val driverDir = File(baseDir, id)
        val metaFile = File(driverDir, "meta.json")
        if (!metaFile.isFile) {
            runCatching {
                driverDir.deleteRecursively()
                driverDir.mkdirs()
                val assetPath = "graphics_driver/adrenotools-$id.tzst"
                context.assets.open(assetPath).use { raw ->
                    BufferedInputStream(raw, 64 * 1024).use { buffered ->
                        ZstdInputStream(buffered).apply { setContinuous(true) }.use { zstd ->
                            TarArchiveInputStream(zstd).use { tar ->
                                val buf = ByteArray(64 * 1024)
                                val canonicalRoot = driverDir.canonicalPath
                                while (true) {
                                    val entry = tar.nextEntry ?: break
                                    val clean = entry.name.removePrefix("./").trimStart('/')
                                    if (clean.isEmpty() || clean.contains("..")) continue
                                    val outFile = File(driverDir, clean)
                                    if (!outFile.canonicalPath.startsWith(canonicalRoot)) continue
                                    if (entry.isDirectory) {
                                        outFile.mkdirs()
                                    } else if (entry.isFile) {
                                        outFile.parentFile?.mkdirs()
                                        FileOutputStream(outFile).use { out ->
                                            while (true) {
                                                val n = tar.read(buf)
                                                if (n <= 0) break
                                                out.write(buf, 0, n)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }.onFailure {
                driverDir.deleteRecursively()
                return null
            }
        }
        val library = runCatching {
            val obj = json.parseToJsonElement(metaFile.readText()).jsonObject
            obj["libraryName"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: return null
        if (!File(driverDir, library).isFile) return null
        return TurnipDriverInfo(
            id = id,
            driverPath = driverDir.absolutePath + "/",
            libraryName = library,
        )
    }
}
