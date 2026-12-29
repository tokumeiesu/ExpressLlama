package io.github.tokumeiesu.expressllama.core.agent

import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Loads, saves, parses, and deletes SKILL.md skills with YAML frontmatter.
 * Frontmatter description extraction follows the same convention as DroidDeck's AgentTools.kt.
 */
object SkillLoader {
    val BUILTIN_SKILLS: List<AgentSkill> = listOf(
        AgentSkill(
            name = "web-research",
            description = "最新情報をWeb検索・ページ読取・事実確認して根拠付きで回答する",
            body = """
                1. `get_datetime` で現在日時を確認し、最新性が必要な話題かを判断する。
                2. `web_search` で複数クエリを投げ、信頼できる一次情報URLを選ぶ。
                3. `read_webpage` で本文を確認してから要点と出典URLを日本語で簡潔にまとめる。
            """.trimIndent(),
            source = "builtin",
        ),
        AgentSkill(
            name = "linux-ops",
            description = "Ubuntu Linux (DroidDeck proot) 環境で調査・スクリプト実行・パッケージ導入を安全に行う",
            body = """
                1. まず `get_system_info` と `list_installed_engines` で Linux ランタイム有無と空き容量を確認する。
                2. 変更前に `read_file` / `list_dir` / `run_command` で現状を把握する。
                3. 破壊的操作は `ask_user` で確認し、実行後は結果を検証して簡潔に報告する。
            """.trimIndent(),
            source = "builtin",
        ),
        AgentSkill(
            name = "image-gen",
            description = "diffusion.cpp (stable-diffusion.cpp) を用いて RAM 自動退避付きで画像を生成し会話に埋め込む",
            body = """
                1. ユーザーの要望を英語の詳細なプロンプト（被写体・構図・光・質感・スタイル）に翻訳・拡張する。
                2. 必要なら `generate_image` の `width`/`height`/`steps`/`cfg_scale` は自動最適値(0)を優先する。
                3. 生成完了後、画像パス・使用パラメータ・仕上がりの要点を簡潔に案内する。
            """.trimIndent(),
            source = "builtin",
        ),
        AgentSkill(
            name = "task-planner",
            description = "複雑な依頼を段階的な計画・目標・サブエージェントへ分解して確実に完了させる",
            body = """
                1. 3ステップ以上の作業では最初に `update_plan` で順序付きチェックリストを作る。
                2. 独立した調査は `invoke_subagent` に委譲し、完了ごとに `update_plan` を更新する。
                3. 最後に検証コマンドや再読込で確認してから完了報告する。
            """.trimIndent(),
            source = "builtin",
        ),
        AgentSkill(
            name = "android-control",
            description = "ARTEMIS+Shizuku 相当の単体 ADB / Shizuku / Root 経由で Android 端末画面の取得・タップ・スワイプ・入力・アプリ操作を行う",
            body = """
                1. まず `android_device_state` と `android_ui_dump` で現在の画面・フォーカス・権限経路（Root / Shizuku / Wireless Debugging ADB）を確認する。
                2. 未接続の場合は設定画面の「Android 操作セットアップ」でワイヤレスデバッグまたは Shizuku/Root を有効化するようユーザーに案内する。
                3. 操作時は `android_tap` / `android_swipe` / `android_type` / `android_keyevent` / `android_launch_app` を使い、重要・破壊的な操作の前には `ask_user` で確認を取る。
            """.trimIndent(),
            source = "builtin",
        ),
    )

    fun sanitizeName(raw: String): String =
        raw.trim().lowercase()
            .replace(Regex("""[^a-z0-9_-]+"""), "-")
            .trim('-')
            .take(48)
            .ifEmpty { "custom-skill" }

    fun parseSkillMarkdown(raw: String, fallbackName: String, source: String = "user"): AgentSkill {
        val lines = raw.lines()
        var name = fallbackName
        var description = ""
        var body = raw.trim()

        if (lines.firstOrNull()?.trim() == "---") {
            val endIdx = lines.drop(1).indexOfFirst { it.trim() == "---" }
            if (endIdx >= 0) {
                val frontmatter = lines.subList(1, endIdx + 1)
                for (line in frontmatter) {
                    val idx = line.indexOf(':')
                    if (idx <= 0) continue
                    val key = line.substring(0, idx).trim().lowercase()
                    val value = line.substring(idx + 1).trim().trim('"', '\'')
                    when (key) {
                        "name" -> if (value.isNotEmpty()) name = value
                        "description" -> description = value
                    }
                }
                body = lines.drop(endIdx + 2).joinToString("\n").trim()
            }
        }
        return AgentSkill(
            name = sanitizeName(name),
            description = description.ifBlank { body.lineSequence().firstOrNull()?.take(100).orEmpty() },
            body = body,
            source = source,
        )
    }

    fun formatSkillMarkdown(skill: AgentSkill): String = buildString {
        appendLine("---")
        appendLine("name: ${sanitizeName(skill.name)}")
        appendLine("description: \"${skill.description.replace("\"", "'")}\"")
        appendLine("---")
        appendLine()
        append(skill.body.trim())
        appendLine()
    }

    fun loadAll(skillsDir: File, disabledSkills: Set<String> = emptySet()): List<AgentSkill> {
        val map = linkedMapOf<String, AgentSkill>()
        BUILTIN_SKILLS.forEach { map[it.name] = it.copy(enabled = it.name !in disabledSkills) }
        skillsDir.listFiles { f -> f.isDirectory }.orEmpty()
            .sortedBy { it.name.lowercase() }
            .forEach { dir ->
                val md = File(dir, "SKILL.md")
                if (md.isFile) {
                    val parsed = runCatching {
                        parseSkillMarkdown(md.readText(Charsets.UTF_8), dir.name, source = "user")
                    }.getOrNull() ?: return@forEach
                    map[parsed.name] = parsed.copy(enabled = parsed.name !in disabledSkills)
                }
            }
        return map.values.toList()
    }

    fun saveSkill(skillsDir: File, skill: AgentSkill): AgentSkill {
        val clean = skill.copy(name = sanitizeName(skill.name))
        val dir = File(skillsDir, clean.name).apply { mkdirs() }
        File(dir, "SKILL.md").writeText(formatSkillMarkdown(clean), Charsets.UTF_8)
        return clean
    }

    fun deleteSkill(skillsDir: File, name: String): Boolean {
        if (name.isEmpty() || name.contains('/') || name.contains('\\') || name.startsWith(".")) return false
        val root = skillsDir.canonicalFile
        val dir = File(root, name).canonicalFile
        if (dir.parentFile != root) return false
        return deleteTree(dir.toPath())
    }

    private fun deleteTree(path: Path): Boolean = runCatching {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return@runCatching true
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: java.io.IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
        true
    }.getOrDefault(false)
}
