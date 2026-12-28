package io.github.tokumeiesu.expressllama.data

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Records 16 kHz mono 16-bit PCM directly into a RIFF WAV file ready for `whisper.cpp` (`libwhisper_cli.so`).
 */
class WhisperVoiceRecorder(private val context: Context) {
    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var recordingThread: Thread? = null
    @Volatile private var isRecording: Boolean = false
    @Volatile private var outputFile: File? = null

    @SuppressLint("MissingPermission")
    fun start(): Result<File> = runCatching {
        if (isRecording) stop().getOrNull()
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        require(minBuf > 0) { "マイクの初期化に失敗しました (buffer=$minBuf)" }
        val bufSize = maxOf(minBuf * 2, SAMPLE_RATE) // >= 0.5s buffer
        val dir = File(context.cacheDir, "whisper-input").apply { mkdirs() }
        val wav = File(dir, "rec-${UUID.randomUUID().toString().take(8)}.wav")
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufSize,
        )
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord を初期化できませんでした" }
        audioRecord = rec
        outputFile = wav
        isRecording = true
        rec.startRecording()

        recordingThread = Thread {
            var pcmBytes = 0L
            runCatching {
                FileOutputStream(wav).use { out ->
                    out.write(buildWavHeader(0L))
                    val buf = ByteArray(bufSize)
                    while (isRecording) {
                        val n = rec.read(buf, 0, buf.size)
                        if (n > 0) {
                            out.write(buf, 0, n)
                            pcmBytes += n
                        }
                    }
                }
                RandomAccessFile(wav, "rw").use { raf ->
                    raf.seek(0)
                    raf.write(buildWavHeader(pcmBytes))
                }
            }
        }.apply {
            name = "whisper-recorder"
            isDaemon = true
            start()
        }
        wav
    }

    fun stop(): Result<File> = runCatching {
        isRecording = false
        val rec = audioRecord
        audioRecord = null
        runCatching { rec?.stop() }
        runCatching { recordingThread?.join(2000) }
        recordingThread = null
        runCatching { rec?.release() }
        val file = outputFile ?: error("録音ファイルが見つかりません")
        outputFile = null
        check(file.isFile && file.length() > WAV_HEADER_SIZE) { "音声が録音されませんでした" }
        file
    }

    fun cancel() {
        isRecording = false
        val rec = audioRecord
        audioRecord = null
        runCatching { rec?.stop() }
        runCatching { recordingThread?.join(1000) }
        recordingThread = null
        runCatching { rec?.release() }
        outputFile?.delete()
        outputFile = null
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHANNELS = 1
        const val BITS_PER_SAMPLE = 16
        const val WAV_HEADER_SIZE = 44

        fun buildWavHeader(
            pcmDataSize: Long,
            sampleRate: Int = SAMPLE_RATE,
            channels: Int = CHANNELS,
            bitsPerSample: Int = BITS_PER_SAMPLE,
        ): ByteArray {
            val byteRate = sampleRate * channels * bitsPerSample / 8
            val blockAlign = (channels * bitsPerSample / 8).toShort()
            val totalDataLen = (pcmDataSize + 36L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            return ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(totalDataLen)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16) // PCM chunk size
                putShort(1) // PCM format
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign)
                putShort(bitsPerSample.toShort())
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(pcmDataSize.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }.array()
        }
    }
}
