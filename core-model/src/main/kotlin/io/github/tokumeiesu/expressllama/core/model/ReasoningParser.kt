package io.github.tokumeiesu.expressllama.core.model

data class SplitReasoning(
    val visibleText: String,
    val reasoningText: String,
    val isThinkingInProgress: Boolean = false,
)

/**
 * Separates inline `<think>...</think>` blocks (common in Qwen3.x, DeepSeek, and Gemma reasoning GGUFs)
 * from visible assistant text, handling incomplete tags cleanly during token-by-token streaming.
 */
object ReasoningParser {
    private const val OPEN_TAG = "<think>"
    private const val CLOSE_TAG = "</think>"

    fun split(rawContent: String, externalReasoning: String = ""): SplitReasoning {
        val visible = StringBuilder()
        val reasoning = StringBuilder()
        if (externalReasoning.isNotEmpty()) {
            reasoning.append(externalReasoning)
        }

        var cursor = 0
        var thinkingOpen = false
        while (cursor < rawContent.length) {
            if (!thinkingOpen) {
                val openIdx = rawContent.indexOf(OPEN_TAG, startIndex = cursor, ignoreCase = true)
                if (openIdx < 0) {
                    // Check if the tail is a partial prefix of "<think>" during streaming.
                    val tail = rawContent.substring(cursor)
                    val partialLen = partialTagSuffixLength(tail, OPEN_TAG)
                    if (partialLen > 0) {
                        visible.append(tail, 0, tail.length - partialLen)
                    } else {
                        visible.append(tail)
                    }
                    break
                }
                visible.append(rawContent, cursor, openIdx)
                cursor = openIdx + OPEN_TAG.length
                thinkingOpen = true
            } else {
                val closeIdx = rawContent.indexOf(CLOSE_TAG, startIndex = cursor, ignoreCase = true)
                if (closeIdx < 0) {
                    val tail = rawContent.substring(cursor)
                    val partialLen = partialTagSuffixLength(tail, CLOSE_TAG)
                    val slice = if (partialLen > 0) tail.substring(0, tail.length - partialLen) else tail
                    appendReasoning(reasoning, slice)
                    break
                }
                appendReasoning(reasoning, rawContent.substring(cursor, closeIdx))
                cursor = closeIdx + CLOSE_TAG.length
                thinkingOpen = false
            }
        }

        return SplitReasoning(
            visibleText = visible.toString().trimStart('\n'),
            reasoningText = reasoning.toString().trim(),
            isThinkingInProgress = thinkingOpen,
        )
    }

    private fun appendReasoning(sb: StringBuilder, text: String) {
        if (text.isEmpty()) return
        if (sb.isNotEmpty() && !sb.endsWith('\n') && !text.startsWith('\n')) {
            sb.append('\n')
        }
        sb.append(text)
    }

    private fun partialTagSuffixLength(text: String, tag: String): Int {
        val maxCheck = minOf(text.length, tag.length - 1)
        for (len in maxCheck downTo 1) {
            if (text.regionMatches(text.length - len, tag, 0, len, ignoreCase = true)) {
                return len
            }
        }
        return 0
    }
}
