package io.github.tokumeiesu.expressllama.core.model

import kotlinx.serialization.Serializable

@Serializable
data class ContextSettings(
    val selectedContextSize: Int = 0, // 0 = auto
    val autoExpand: Boolean = true,
    val autoCompact: Boolean = true,
    val expandThresholdRatio: Float = 0.82f,
    val compactThresholdRatio: Float = 0.90f,
)

/**
 * Estimates context token usage (Japanese/CJK-aware heuristic + live llama-server usage sync),
 * computes step-up expansion targets up to model max context length, and formats compaction prompts.
 */
object ContextManager {
    val STANDARD_PRESETS = listOf(2048, 4096, 8192, 16384, 32768, 65536, 98304, 131072, 262144)

    fun availablePresets(modelMaxContext: Int): List<Int> {
        val cap = modelMaxContext.takeIf { it > 0 } ?: 131072
        val filtered = STANDARD_PRESETS.filter { it <= cap }.toMutableList()
        if (cap !in filtered && cap >= 2048) filtered += cap
        return filtered.distinct().sorted()
    }

    /**
     * CJK-aware approximate token counter used when llama-server hasn't returned exact prompt token usage yet.
     * Japanese/Chinese/Korean characters average ~0.9-1.2 tokens each; ASCII words average ~0.25-0.3 tokens/char.
     */
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (ch.code in 0x3000..0x9FFF || ch.code in 0xAC00..0xD7AF || ch.code in 0xFF00..0xFFEF) {
                cjk++
            } else {
                other++
            }
        }
        return (cjk * 1.05 + other / 3.8).toInt().coerceAtLeast(1)
    }

    fun usageRatio(usedTokens: Int, limitTokens: Int): Float {
        if (limitTokens <= 0) return 0f
        return (usedTokens.toFloat() / limitTokens.toFloat()).coerceIn(0f, 1.5f)
    }

    /**
     * Computes the next context window size when approaching the current limit, capped at modelMaxContext
     * and constrained by a conservative KV-cache RAM guard.
     */
    fun nextExpandedContext(
        currentLimit: Int,
        modelMaxContext: Int,
        usableRamBytes: Long,
        residentModelBytes: Long,
    ): Int? {
        val cap = modelMaxContext.takeIf { it > 0 } ?: return null
        if (currentLimit >= cap) return null
        // Allow at most ~35% of remaining free RAM for KV cache growth (approx 48 KiB/token safety envelope).
        val ramHeadroom = (usableRamBytes - residentModelBytes).coerceAtLeast(0L)
        val estimatedSafeCap = if (ramHeadroom > 0L) {
            ((ramHeadroom * 0.45) / (48 * 1024)).toInt().coerceAtLeast(4096)
        } else {
            maxOf(currentLimit * 2, 8192)
        }
        val effectiveCap = minOf(cap, maxOf(estimatedSafeCap, currentLimit))
        if (effectiveCap <= currentLimit) return null

        val nextPreset = availablePresets(effectiveCap).firstOrNull { it > currentLimit }
        return nextPreset ?: minOf(effectiveCap, (currentLimit * 2))
            .takeIf { it > currentLimit }
    }

    fun shouldAutoExpand(
        usedTokens: Int,
        currentLimit: Int,
        settings: ContextSettings,
        modelMaxContext: Int,
        usableRamBytes: Long,
        residentModelBytes: Long,
    ): Int? {
        if (!settings.autoExpand) return null
        if (usageRatio(usedTokens, currentLimit) < settings.expandThresholdRatio) return null
        return nextExpandedContext(currentLimit, modelMaxContext, usableRamBytes, residentModelBytes)
    }

    fun shouldAutoCompact(
        usedTokens: Int,
        currentLimit: Int,
        settings: ContextSettings,
        canExpandFurther: Boolean,
    ): Boolean {
        if (!settings.autoCompact) return false
        val ratio = usageRatio(usedTokens, currentLimit)
        return ratio >= settings.compactThresholdRatio && !canExpandFurther
    }

    fun buildCompactionPrompt(transcript: String): String = """
        以下のこれまでの会話履歴を、次のターン以降の作業・回答を正確に続けられるよう構造化して圧縮要約してください。
        必ず保持するもの:
        - ユーザーの最終目的・制約・好み
        - 確定した技術的決定・変更済みファイル・設定値・URL
        - 未完了のタスク計画・目標・次にすべきこと
        - 重要なツール実行結果の要点（長大な生ログは省略）
        簡潔な箇条書きで日本語出力してください。

        --- 会話履歴 ---
        $transcript
    """.trimIndent()
}
