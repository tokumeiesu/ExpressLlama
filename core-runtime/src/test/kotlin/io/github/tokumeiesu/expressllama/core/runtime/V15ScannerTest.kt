package io.github.tokumeiesu.expressllama.core.runtime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class V15ScannerTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun scansTernaryBonsaiFolderWithMmprojSidecar() = runBlocking {
        val root = temp.newFolder("models")
        val sub = root.resolve("prism-ml__Ternary-Bonsai-2.5-27B-GGUF").apply { mkdirs() }
        val main = sub.resolve("Ternary-Bonsai-2.5-27B-Q2_0.gguf").apply { writeBytes(ByteArray(1024)) }
        val mmproj = sub.resolve("Ternary-Bonsai-2.5-27B-mmproj-Q8_0.gguf").apply { writeBytes(ByteArray(512)) }

        val found = SharedModelScanner().scanDirectories(listOf(root.absolutePath))
        assertEquals(1, found.size)
        assertEquals(main.absolutePath, found.first().primaryFilePath)
        assertEquals(1, found.first().sidecars.size)
        assertEquals(mmproj.absolutePath, found.first().sidecars.first().filePath)
        assertTrue(found.first().quantLabel.contains("Q2", ignoreCase = true))
    }
}
