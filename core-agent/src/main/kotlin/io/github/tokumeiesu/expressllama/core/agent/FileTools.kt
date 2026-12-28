package io.github.tokumeiesu.expressllama.core.agent

import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FileTools(
    private val workspaceDir: File,
    private val allowFullComputer: Boolean,
) {
    fun resolve(rawPath: String?): File {
        val clean = rawPath?.trim().orEmpty()
        val candidate = when {
            clean.isEmpty() || clean == "." -> workspaceDir
            File(clean).isAbsolute -> File(clean)
            else -> File(workspaceDir, clean)
        }.canonicalFile

        if (!allowFullComputer) {
            val root = workspaceDir.canonicalFile
            if (candidate != root && !candidate.path.startsWith(root.path + File.separator)) {
                throw SecurityException("Path outside workspace (${root.path}): $clean. Switch permission mode to Full Computer to access external paths.")
            }
        }
        return candidate
    }

    fun listDir(rawPath: String?): String {
        val dir = resolve(rawPath)
        if (!dir.exists()) error("Not found: ${dir.path}")
        if (!dir.isDirectory) return "${dir.name} (${dir.length()} bytes, file)"
        val items = dir.listFiles().orEmpty()
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
        if (items.isEmpty()) return "(empty directory: ${dir.path})"
        return buildString {
            appendLine("Directory: ${dir.path} (${items.size} items)")
            items.take(200).forEach { f ->
                val kind = if (f.isDirectory) "DIR " else "FILE"
                appendLine("$kind ${if (f.isDirectory) "-" else "${f.length()}B"}  ${f.name}")
            }
            if (items.size > 200) appendLine("...(${items.size - 200} more)")
        }.trim()
    }

    fun readFile(rawPath: String, startLine: Int = 1, endLine: Int = 300): String {
        val f = resolve(rawPath)
        if (!f.isFile) error("File not found: ${f.path}")
        val start = startLine.coerceAtLeast(1)
        val end = endLine.coerceAtLeast(start).coerceAtMost(start + 600)
        val out = StringBuilder()
        var total = 0
        f.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEachIndexed { idx, line ->
                val num = idx + 1
                total = num
                if (num in start..end && out.length < 28_000) {
                    out.append(num).append(": ").appendLine(line)
                }
            }
        }
        return "File: ${f.path} (lines $start..${minOf(end, total)} of $total)\n$out".trimEnd()
    }

    fun writeFile(rawPath: String, content: String, append: Boolean = false): String {
        val f = resolve(rawPath)
        f.parentFile?.mkdirs()
        if (append) f.appendText(content, Charsets.UTF_8) else f.writeText(content, Charsets.UTF_8)
        return "${if (append) "Appended to" else "Wrote"} ${f.path} (${f.length()} bytes)"
    }

    fun editFile(rawPath: String, target: String, replacement: String): String {
        val f = resolve(rawPath)
        if (!f.isFile) error("File not found: ${f.path}")
        val text = f.readText(Charsets.UTF_8)
        val count = text.split(target).size - 1
        if (count == 0) error("Target snippet not found in ${f.path}")
        f.writeText(text.replace(target, replacement), Charsets.UTF_8)
        return "Edited ${f.path} ($count replacement(s))"
    }

    fun deleteFile(rawPath: String, recursive: Boolean = false): String {
        val f = resolve(rawPath)
        if (!f.exists()) return "Already absent: ${f.path}"
        val ok = if (f.isDirectory && recursive) f.deleteRecursively() else f.delete()
        if (!ok) error("Failed to delete ${f.path}")
        return "Deleted ${f.path}"
    }

    fun searchFiles(rawPath: String?, pattern: String, maxResults: Int = 50): String {
        val root = resolve(rawPath)
        val cap = maxResults.coerceIn(1, 200)
        val lower = pattern.lowercase()
        val matches = mutableListOf<String>()
        root.walkTopDown()
            .onEnter { it.name != ".git" && it.name != "node_modules" && matches.size < cap }
            .filter { it.name.lowercase().contains(lower) }
            .take(cap)
            .forEach { matches += it.path }
        return if (matches.isEmpty()) "No files matching '$pattern' under ${root.path}" else matches.joinToString("\n")
    }

    fun grepText(rawPath: String?, query: String, ignoreCase: Boolean = true, maxResults: Int = 50): String {
        val root = resolve(rawPath)
        val cap = maxResults.coerceIn(1, 200)
        val regex = runCatching {
            Regex(query, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
        }.getOrElse {
            Regex(Regex.escape(query), if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
        }
        val hits = mutableListOf<String>()
        for (f in root.walkTopDown().onEnter { it.name != ".git" && hits.size < cap }) {
            if (hits.size >= cap) break
            if (!f.isFile || f.length() > 2 * 1024 * 1024) continue
            runCatching {
                f.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEachIndexed { i, line ->
                        if (hits.size < cap && regex.containsMatchIn(line)) {
                            hits += "${f.path}:${i + 1}: ${line.take(200)}"
                        }
                    }
                }
            }
        }
        return if (hits.isEmpty()) "No matches for '$query' under ${root.path}" else hits.joinToString("\n")
    }

    fun fileInfo(rawPath: String, computeHash: Boolean = false): String {
        val f = resolve(rawPath)
        if (!f.exists()) error("Not found: ${f.path}")
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
        return buildString {
            appendLine("path: ${f.path}")
            appendLine("type: ${if (f.isDirectory) "directory" else "file"}")
            appendLine("size: ${f.length()} bytes")
            appendLine("modified: ${sdf.format(Date(f.lastModified()))}")
            appendLine("perms: r=${f.canRead()} w=${f.canWrite()} x=${f.canExecute()}")
            if (computeHash && f.isFile && f.length() <= 64L * 1024 * 1024) {
                val md = MessageDigest.getInstance("SHA-256")
                f.inputStream().use { inp ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        md.update(buf, 0, n)
                    }
                }
                appendLine("sha256: ${md.digest().joinToString("") { "%02x".format(it) }}")
            }
        }.trim()
    }

    fun moveFile(source: String, destination: String): String {
        val src = resolve(source)
        val dst = resolve(destination)
        if (!src.exists()) error("Source not found: ${src.path}")
        dst.parentFile?.mkdirs()
        if (!src.renameTo(dst)) {
            src.copyRecursively(dst, overwrite = true)
            src.deleteRecursively()
        }
        return "Moved ${src.path} -> ${dst.path}"
    }

    fun copyFile(source: String, destination: String): String {
        val src = resolve(source)
        val dst = resolve(destination)
        if (!src.exists()) error("Source not found: ${src.path}")
        dst.parentFile?.mkdirs()
        if (src.isDirectory) src.copyRecursively(dst, overwrite = true) else src.copyTo(dst, overwrite = true)
        return "Copied ${src.path} -> ${dst.path}"
    }
}
