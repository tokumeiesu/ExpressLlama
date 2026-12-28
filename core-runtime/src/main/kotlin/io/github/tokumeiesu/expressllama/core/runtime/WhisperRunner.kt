package io.github.tokumeiesu.expressllama.core.runtime

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

data class InstalledWhisperEngine(
    val versionTag: String,
    val backends: Set<String>,
    val nativeLibDir: String,
    val cliBinary: File,
)

data class WhisperModelInfo(
    val name: String,
    val filePath: String,
    val sizeBytes: Long,
)

data class WhisperResult(
    val ok: Boolean,
    val text: String = "",
    val durationMs: Long = 0L,
    val error: String? = null,
)

object WhisperDefaults {
    const val DEFAULT_MODEL_FILE_NAME = "ggml-base.bin"
    const val DEFAULT_MODEL_URL =
        "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin"
    const val DEFAULT_MODEL_SIZE_BYTES = 147_951_465L
}

object WhisperEngineLocator {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun find(context: Context): InstalledWhisperEngine? = runCatching {
        val libDir = context.applicationInfo.nativeLibraryDir ?: return@runCatching null
        val cli = File(libDir, "libwhisper_cli.so")
        if (!cli.exists()) return@runCatching null
        var tag = "embedded"
        var backends = setOf("cpu")
        runCatching {
            val raw = context.assets.open("whisper-engine-meta.json").bufferedReader().use { it.readText() }
            val obj = json.parseToJsonElement(raw).jsonObject
            obj["versionTag"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { tag = it }
            obj["backends"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content.trim().lowercase().takeIf(String::isNotEmpty) }
                ?.toSet()?.takeIf { it.isNotEmpty() }?.let { backends = it }
        }
        InstalledWhisperEngine(
            versionTag = tag,
            backends = backends,
            nativeLibDir = libDir,
            cliBinary = cli,
        )
    }.getOrNull()
}

object WhisperModelScanner {
    fun scan(dirs: List<String>): List<WhisperModelInfo> {
        val found = mutableListOf<File>()
        for (dirPath in dirs) {
            val dir = File(dirPath)
            if (!dir.isDirectory) continue
            dir.listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                val lower = f.name.lowercase()
                if (lower.startsWith("ggml-") && lower.endsWith(".bin") && f.length() > 30L * 1024 * 1024) {
                    found += f
                }
            }
        }
        return found.distinctBy { it.canonicalPath }
            .sortedBy { it.length() }
            .map { WhisperModelInfo(name = it.nameWithoutExtension, filePath = it.absolutePath, sizeBytes = it.length()) }
    }
}

object WhisperCliArgs {
    private val TIMESTAMP_REGEX = Regex("""^\[\d{2}:\d{2}:\d{2}\.\d{3}\s*-->\s*\d{2}:\d{2}:\d{2}\.\d{3}\]\s*""")

    fun build(
        modelPath: String,
        wavPath: String,
        outputPrefix: String,
        language: String = "ja",
        threads: Int = 4,
    ): List<String> = listOf(
        "-m", modelPath,
        "-f", wavPath,
        "-l", language.ifBlank { "auto" },
        "-t", threads.coerceIn(1, 8).toString(),
        "-nt",
        "-otxt",
        "-of", outputPrefix,
    )

    fun cleanTranscript(raw: String): String =
        raw.lineSequence()
            .map { it.trim().replace(TIMESTAMP_REGEX, "").trim() }
            .filter {
                it.isNotEmpty() &&
                    !it.startsWith("whisper_") &&
                    !it.startsWith("main:") &&
                    !it.startsWith("system_info:") &&
                    !it.startsWith("output_txt:") &&
                    !it.startsWith("ggml_")
            }
            .joinToString(" ")
            .replace(Regex("""\s+"""), " ")
            .trim()
}

class WhisperRunner {
    suspend fun transcribe(
        engine: InstalledWhisperEngine,
        modelPath: String,
        wavFile: File,
        language: String = "ja",
        threads: Int = 4,
    ): WhisperResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        if (!wavFile.isFile || wavFile.length() <= 44L) {
            return@withContext WhisperResult(ok = false, error = "録音データが空です")
        }
        val outPrefix = File(wavFile.parentFile, "${wavFile.nameWithoutExtension}-out").absolutePath
        val txtFile = File("$outPrefix.txt")
        txtFile.delete()
        val args = WhisperCliArgs.build(
            modelPath = modelPath,
            wavPath = wavFile.absolutePath,
            outputPrefix = outPrefix,
            language = language,
            threads = threads,
        )
        runCatching {
            val pb = ProcessBuilder(listOf(engine.cliBinary.absolutePath) + args).apply {
                redirectErrorStream(true)
                environment()["LD_LIBRARY_PATH"] = engine.nativeLibDir
            }
            val proc = pb.start()
            val outBuf = StringBuilder()
            val reader = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                        lines.forEach { if (outBuf.length < 64_000) outBuf.appendLine(it) }
                    }
                }
            }.apply { isDaemon = true; start() }
            val finished = proc.waitFor(90, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@withContext WhisperResult(
                    ok = false,
                    durationMs = System.currentTimeMillis() - startMs,
                    error = "音声認識がタイムアウトしました (90秒)",
                )
            }
            reader.join(1000)
            val transcript = if (txtFile.isFile && txtFile.length() > 0L) {
                txtFile.readText(Charsets.UTF_8).trim().also { txtFile.delete() }
            } else {
                WhisperCliArgs.cleanTranscript(outBuf.toString())
            }
            if (proc.exitValue() == 0) {
                WhisperResult(
                    ok = true,
                    text = WhisperCliArgs.cleanTranscript(transcript),
                    durationMs = System.currentTimeMillis() - startMs,
                )
            } else {
                WhisperResult(
                    ok = false,
                    durationMs = System.currentTimeMillis() - startMs,
                    error = outBuf.toString().takeLast(300).ifBlank { "whisper-cli exit ${proc.exitValue()}" },
                )
            }
        }.getOrElse { e ->
            WhisperResult(
                ok = false,
                durationMs = System.currentTimeMillis() - startMs,
                error = e.message ?: "whisper-cli 起動失敗",
            )
        }
    }
}
