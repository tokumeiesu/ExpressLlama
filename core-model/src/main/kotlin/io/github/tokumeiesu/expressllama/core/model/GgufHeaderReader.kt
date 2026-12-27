package io.github.tokumeiesu.expressllama.core.model

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class GgufMetadata(
    val version: Int,
    val tensorCount: Long,
    val architecture: String? = null,
    val modelName: String? = null,
    val generalType: String? = null,
    val adapterType: String? = null,
    val loraAlpha: Float? = null,
    val fileType: Int? = null,
    val nextnPredictLayers: Int = 0,
    val blockCount: Int = 0,
    val contextLength: Int = 0,
    val expertCount: Int = 0,
    val vocabSize: Int? = null,
    val tokenizerModel: String? = null,
    val hasDFlashKeys: Boolean = false,
    val hasDFlash2Selector: Boolean = false,
    val hasDSparkMarkovHead: Boolean = false,
    val hasControlVectorKeys: Boolean = false,
    val hasPerLayerEmbeddingOrEngram: Boolean = false,
    val truncated: Boolean = false,
    val rawScalarStrings: Map<String, String> = emptyMap(),
) {
    val hasEmbeddedMtp: Boolean get() = nextnPredictLayers > 0
    val isMoe: Boolean get() = expertCount > 0

    fun classifyCompanionFromMetadata(): SidecarKind? {
        val gType = generalType?.lowercase().orEmpty()
        val aType = adapterType?.lowercase().orEmpty()
        val arch = architecture?.lowercase().orEmpty()
        return when {
            gType == "adapter" && aType.contains("control") -> SidecarKind.CONTROL_VECTOR
            gType == "adapter" && (aType.contains("lora") || loraAlpha != null) -> SidecarKind.LORA_ADAPTER
            gType == "adapter" -> SidecarKind.LORA_ADAPTER
            aType.contains("lora") || loraAlpha != null -> SidecarKind.LORA_ADAPTER
            aType.contains("control") || hasControlVectorKeys || arch == "controlvector" -> SidecarKind.CONTROL_VECTOR
            gType == "mmproj" || arch == "clip" || arch == "mmproj" -> SidecarKind.MMPROJ
            gType == "vocoder" || arch.contains("vocoder") -> SidecarKind.VOCODER
            hasDFlash2Selector -> SidecarKind.DRAFT_DFLASH2
            hasDSparkMarkovHead -> SidecarKind.DRAFT_DSPARK
            hasDFlashKeys -> SidecarKind.DRAFT_DFLASH
            gType.isNotEmpty() && gType != "model" -> SidecarKind.OTHER_COMPANION
            else -> null
        }
    }
}

/**
 * Minimal, allocation-safe GGUF v2/v3 header parser supporting both local files
 * and partial byte buffers returned by Hugging Face HTTP Range requests.
 * Large arrays (e.g. tokenizer vocab lists) are skipped without allocating strings.
 */
object GgufHeaderReader {
    private const val GGUF_MAGIC = 0x46554747 // "GGUF" little-endian
    private const val MAX_LOCAL_HEADER_BYTES = 4 * 1024 * 1024

    // GGUF metadata value types
    private const val TYPE_UINT8 = 0
    private const val TYPE_INT8 = 1
    private const val TYPE_UINT16 = 2
    private const val TYPE_INT16 = 3
    private const val TYPE_UINT32 = 4
    private const val TYPE_INT32 = 5
    private const val TYPE_FLOAT32 = 6
    private const val TYPE_BOOL = 7
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9
    private const val TYPE_UINT64 = 10
    private const val TYPE_INT64 = 11
    private const val TYPE_FLOAT64 = 12

    fun readFile(file: File, maxBytes: Int = MAX_LOCAL_HEADER_BYTES): GgufMetadata? {
        if (!file.isFile || file.length() < 24L) return null
        val toRead = minOf(file.length(), maxBytes.toLong()).toInt()
        val bytes = ByteArray(toRead)
        RandomAccessFile(file, "r").use { raf ->
            raf.readFully(bytes)
        }
        return parseBytes(bytes)
    }

    fun parseBytes(bytes: ByteArray): GgufMetadata? {
        if (bytes.size < 24) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        if (magic != GGUF_MAGIC) return null
        val version = buf.int
        if (version !in 2..3) return null
        val tensorCount = buf.long
        val kvCount = buf.long

        var architecture: String? = null
        var modelName: String? = null
        var generalType: String? = null
        var adapterType: String? = null
        var loraAlpha: Float? = null
        var fileType: Int? = null
        var nextnPredictLayers = 0
        var blockCount = 0
        var contextLength = 0
        var expertCount = 0
        var vocabSize: Int? = null
        var tokenizerModel: String? = null
        var hasDFlashKeys = false
        var hasDFlash2Selector = false
        var hasDSparkMarkovHead = false
        var hasControlVectorKeys = false
        var hasPleOrEngram = false
        var truncated = false
        val scalars = mutableMapOf<String, String>()

        val safeKvCount = kvCount.coerceAtMost(4096L).toInt()
        for (i in 0 until safeKvCount) {
            val key = readString(buf) ?: run {
                truncated = true
                break
            }
            if (buf.remaining() < 4) {
                truncated = true
                break
            }
            val valueType = buf.int
            val lowerKey = key.lowercase()

            if (lowerKey.contains("dflash")) hasDFlashKeys = true
            if (lowerKey.contains("dflash2") || lowerKey.contains("candidate_selector")) hasDFlash2Selector = true
            if (lowerKey.contains("dspark") || lowerKey.contains("markov")) hasDSparkMarkovHead = true
            if (lowerKey.contains("control_vector") || lowerKey.contains("controlvector")) hasControlVectorKeys = true
            if (lowerKey.contains("per_layer") || lowerKey.contains("engram")) hasPleOrEngram = true

            when (valueType) {
                TYPE_STRING -> {
                    val value = readString(buf) ?: run {
                        truncated = true
                        break
                    }
                    when (key) {
                        "general.architecture" -> architecture = value
                        "general.name" -> modelName = value
                        "general.type" -> generalType = value
                        "adapter.type" -> adapterType = value
                        "tokenizer.ggml.model" -> tokenizerModel = value
                    }
                    if (scalars.size < 64 && value.length <= 256) {
                        scalars[key] = value
                    }
                    if (value.contains("dflash2", ignoreCase = true)) hasDFlash2Selector = true
                    if (value.contains("dflash", ignoreCase = true)) hasDFlashKeys = true
                    if (value.contains("dspark", ignoreCase = true)) hasDSparkMarkovHead = true
                }

                TYPE_FLOAT32 -> {
                    if (buf.remaining() < 4) {
                        truncated = true
                        break
                    }
                    val v = buf.float
                    if (lowerKey == "adapter.lora.alpha" || lowerKey == "adapter.lora_alpha") {
                        loraAlpha = v
                    }
                }

                TYPE_UINT32, TYPE_INT32 -> {
                    if (buf.remaining() < 4) {
                        truncated = true
                        break
                    }
                    val v = buf.int
                    when {
                        key == "general.file_type" -> fileType = v
                        lowerKey.endsWith(".nextn_predict_layers") || lowerKey.contains("mtp_num_hidden_layers") -> {
                            nextnPredictLayers = maxOf(nextnPredictLayers, v)
                        }
                        lowerKey.endsWith(".block_count") -> blockCount = v
                        lowerKey.endsWith(".context_length") && v > 0 -> contextLength = maxOf(contextLength, v)
                        lowerKey.endsWith(".expert_count") && v > 0 -> expertCount = maxOf(expertCount, v)
                        lowerKey.endsWith(".vocab_size") -> vocabSize = v
                    }
                }

                TYPE_UINT64, TYPE_INT64 -> {
                    if (buf.remaining() < 8) {
                        truncated = true
                        break
                    }
                    val v = buf.long
                    when {
                        lowerKey.endsWith(".nextn_predict_layers") -> nextnPredictLayers = maxOf(nextnPredictLayers, v.toInt())
                        lowerKey.endsWith(".context_length") && v in 1L..2_000_000L -> contextLength = maxOf(contextLength, v.toInt())
                        lowerKey.endsWith(".expert_count") && v in 1L..1_000_000L -> expertCount = maxOf(expertCount, v.toInt())
                        lowerKey.endsWith(".vocab_size") -> vocabSize = v.toInt()
                    }
                }

                TYPE_ARRAY -> {
                    if (buf.remaining() < 12) {
                        truncated = true
                        break
                    }
                    val elemType = buf.int
                    val count = buf.long
                    if (key == "tokenizer.ggml.tokens" && vocabSize == null && count in 1..2_000_000) {
                        vocabSize = count.toInt()
                    }
                    if (!skipArray(buf, elemType, count)) {
                        truncated = true
                        break
                    }
                }

                else -> {
                    val size = fixedTypeSize(valueType)
                    if (size < 0 || buf.remaining() < size) {
                        truncated = true
                        break
                    }
                    buf.position(buf.position() + size)
                }
            }
        }

        return GgufMetadata(
            version = version,
            tensorCount = tensorCount,
            architecture = architecture,
            modelName = modelName,
            generalType = generalType,
            adapterType = adapterType,
            loraAlpha = loraAlpha,
            fileType = fileType,
            nextnPredictLayers = nextnPredictLayers,
            blockCount = blockCount,
            contextLength = contextLength,
            expertCount = expertCount,
            vocabSize = vocabSize,
            tokenizerModel = tokenizerModel,
            hasDFlashKeys = hasDFlashKeys,
            hasDFlash2Selector = hasDFlash2Selector,
            hasDSparkMarkovHead = hasDSparkMarkovHead,
            hasControlVectorKeys = hasControlVectorKeys,
            hasPerLayerEmbeddingOrEngram = hasPleOrEngram,
            truncated = truncated,
            rawScalarStrings = scalars,
        )
    }

    private fun readString(buf: ByteBuffer): String? {
        if (buf.remaining() < 8) return null
        val len = buf.long
        if (len < 0 || len > buf.remaining()) return null
        val bytes = ByteArray(len.toInt())
        buf.get(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun skipArray(buf: ByteBuffer, elemType: Int, count: Long): Boolean {
        if (count < 0) return false
        if (elemType == TYPE_STRING) {
            for (i in 0 until count) {
                if (buf.remaining() < 8) return false
                val len = buf.long
                if (len < 0 || len > buf.remaining()) return false
                buf.position(buf.position() + len.toInt())
            }
            return true
        }
        val size = fixedTypeSize(elemType)
        if (size < 0) return false
        val total = count * size.toLong()
        if (total < 0 || total > buf.remaining()) return false
        buf.position(buf.position() + total.toInt())
        return true
    }

    private fun fixedTypeSize(type: Int): Int = when (type) {
        TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1
        TYPE_UINT16, TYPE_INT16 -> 2
        TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4
        TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8
        else -> -1
    }
}
