package io.github.tokumeiesu.expressllama.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AgentCoreTest {
    @Test
    fun toolRegistry_coversAllRequestedCategoriesAndFiltersByMode() {
        assertTrue(AgentToolRegistry.ALL_TOOLS.size >= 40)
        val noWeb = AgentToolRegistry.enabledTools(emptySet(), webEnabled = false, permissionMode = AgentPermissionMode.AUTO)
        assertTrue(noWeb.none { it.category == ToolCategory.WEB })
        val plan = AgentToolRegistry.enabledTools(emptySet(), webEnabled = true, permissionMode = AgentPermissionMode.PLAN)
        assertTrue(plan.none { it.id == "run_command" || it.id == "delete_file" })
        assertTrue(plan.any { it.id == "update_plan" && it.category == ToolCategory.PLANNING })
        assertTrue(plan.any { it.id == "ask_user" })
        assertTrue(plan.any { it.id == "web_search" })
        assertFalse(AgentPermissionMode.FULL_COMPUTER_AUTO.requiresApproval(AgentToolRegistry.byId("run_command")!!))
        assertTrue(AgentPermissionMode.ASK.requiresApproval(AgentToolRegistry.byId("run_command")!!))
    }

    @Test
    fun toolCallParser_extractsInlineToolCalls() {
        val raw = """
            調べます。
            <tool_call>{"name":"get_datetime","arguments":{"timezone":"Asia/Tokyo"}}</tool_call>
            少々お待ちください。
        """.trimIndent()
        val (cleaned, calls) = ToolCallParser.extractInlineToolCalls(raw)
        assertEquals(1, calls.size)
        assertEquals("get_datetime", calls[0].name)
        assertTrue(calls[0].argumentsJson.contains("Asia/Tokyo"))
        assertFalse(cleaned.contains("<tool_call>"))
    }

    @Test
    fun skillLoader_parsesRoundTripsAndPreventsTraversal() {
        val dir = Files.createTempDirectory("el-skills-test").toFile()
        try {
            val md = """
                ---
                name: my-custom-skill
                description: "テスト用スキル"
                ---
                手順1: 確認する
                手順2: 実行する
            """.trimIndent()
            val parsed = SkillLoader.parseSkillMarkdown(md, "fallback")
            assertEquals("my-custom-skill", parsed.name)
            assertEquals("テスト用スキル", parsed.description)
            SkillLoader.saveSkill(dir, parsed)
            val loaded = SkillLoader.loadAll(dir)
            assertTrue(loaded.any { it.name == "my-custom-skill" })
            assertTrue(loaded.any { it.name == "linux-ops" && it.source == "builtin" })
            assertFalse(SkillLoader.deleteSkill(dir, "../escape"))
            assertTrue(SkillLoader.deleteSkill(dir, "my-custom-skill"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fileTools_enforcesWorkspaceUnlessFullComputerAllowed() {
        val ws = Files.createTempDirectory("el-ws-test").toFile()
        val outside = Files.createTempFile("el-out", ".txt").toFile()
        try {
            outside.writeText("secret")
            val sandboxed = FileTools(ws, allowFullComputer = false)
            sandboxed.writeFile("note.txt", "hello\nworld")
            assertTrue(sandboxed.readFile("note.txt").contains("hello"))
            assertTrue(sandboxed.editFile("note.txt", "world", "expressllama").contains("1 replacement"))
            assertTrue(sandboxed.grepText(".", "expressllama").contains("note.txt"))
            val blocked = runCatching { sandboxed.readFile(outside.absolutePath) }.isFailure
            assertTrue(blocked)

            val full = FileTools(ws, allowFullComputer = true)
            assertTrue(full.readFile(outside.absolutePath).contains("secret"))
        } finally {
            ws.deleteRecursively()
            outside.delete()
        }
    }

    @Test
    fun webTools_parsesDuckDuckGoResultsAndStripsHtml() {
        val html = """
            <html><head><script>alert(1)</script></head><body>
            <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fdoc">Example Title</a>
            <a class="result__snippet">Sample <b>snippet</b> text.</a>
            </body></html>
        """.trimIndent()
        val wt = WebTools()
        val hits = wt.parseDuckDuckGoHtml(html, 5)
        assertEquals(1, hits.size)
        assertEquals("https://example.com/doc", hits[0].url)
        assertEquals("Example Title", hits[0].title)
        assertEquals("Sample snippet text.", hits[0].snippet)
        assertFalse(wt.htmlToReadableText(html).contains("alert(1)"))
    }

    @Test
    fun selectToolsForMessage_sendsZeroToolsForCasualChatAndRoutesByIntent() {
        val all = AgentToolRegistry.enabledTools(emptySet(), webEnabled = true, permissionMode = AgentPermissionMode.AUTO)
        assertTrue(AgentToolRegistry.selectToolsForMessage("こんにちは", all, smartAutoSelect = true).isEmpty())
        assertTrue(AgentToolRegistry.selectToolsForMessage("英語に翻訳して: Good morning", all, smartAutoSelect = true).isEmpty())

        val web = AgentToolRegistry.selectToolsForMessage("今日の天気を検索して", all, smartAutoSelect = true)
        assertTrue(web.any { it.id == "web_search" })
        assertTrue(web.none { it.id == "generate_image" })

        val linux = AgentToolRegistry.selectToolsForMessage("apt install htop を実行して", all, smartAutoSelect = true)
        assertTrue(linux.any { it.id == "run_linux_command" })

        val image = AgentToolRegistry.selectToolsForMessage("かわいい猫の画像を生成して", all, smartAutoSelect = true)
        assertTrue(image.any { it.id == "generate_image" })

        val forcedAll = AgentToolRegistry.selectToolsForMessage("こんにちは", all, smartAutoSelect = false)
        assertEquals(all.size, forcedAll.size)
    }
}
