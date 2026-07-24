package ai.deskpara.waterbar.conversation.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

object Pcm16Wav {
    const val HEADER_BYTES: Int = 44
    private const val BYTE_RATE = AUDIO_SAMPLE_RATE_HZ * AUDIO_CHANNEL_COUNT * AUDIO_BITS_PER_SAMPLE / 8
    private const val BLOCK_ALIGN = AUDIO_CHANNEL_COUNT * AUDIO_BITS_PER_SAMPLE / 8

    fun write(file: File, maxSamples: Int, read: (ShortArray) -> Int): Int {
        require(maxSamples in 1..((MAX_WAV_BYTES - HEADER_BYTES) / 2))
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { output ->
            output.setLength(0)
            output.write(ByteArray(HEADER_BYTES))
            val samples = ShortArray(800)
            val bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            var writtenSamples = 0
            while (writtenSamples < maxSamples) {
                val count = read(samples).coerceAtMost(maxSamples - writtenSamples)
                if (count <= 0) break
                bytes.clear()
                repeat(count) { index -> bytes.putShort(samples[index]) }
                output.write(bytes.array(), 0, count * 2)
                writtenSamples += count
            }
            writeHeader(output, writtenSamples * 2)
            return writtenSamples
        }
    }

    fun isValid(file: File): Boolean {
        if (!file.isFile || file.length() !in HEADER_BYTES.toLong()..MAX_WAV_BYTES.toLong()) return false
        return runCatching {
            RandomAccessFile(file, "r").use { input ->
                val header = ByteArray(HEADER_BYTES)
                input.readFully(header)
                val view = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                header.copyOfRange(0, 4).decodeToString() == "RIFF" &&
                    header.copyOfRange(8, 12).decodeToString() == "WAVE" &&
                    header.copyOfRange(12, 16).decodeToString() == "fmt " &&
                    view.getShort(20).toInt() == 1 &&
                    view.getShort(22).toInt() == AUDIO_CHANNEL_COUNT &&
                    view.getInt(24) == AUDIO_SAMPLE_RATE_HZ &&
                    view.getShort(34).toInt() == AUDIO_BITS_PER_SAMPLE &&
                    header.copyOfRange(36, 40).decodeToString() == "data" &&
                    view.getInt(40).toLong() + HEADER_BYTES == file.length()
            }
        }.getOrDefault(false)
    }

    private fun writeHeader(output: RandomAccessFile, pcmBytes: Int) {
        val header = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".encodeToByteArray())
        header.putInt(pcmBytes + HEADER_BYTES - 8)
        header.put("WAVE".encodeToByteArray())
        header.put("fmt ".encodeToByteArray())
        header.putInt(16)
        header.putShort(1)
        header.putShort(AUDIO_CHANNEL_COUNT.toShort())
        header.putInt(AUDIO_SAMPLE_RATE_HZ)
        header.putInt(BYTE_RATE)
        header.putShort(BLOCK_ALIGN.toShort())
        header.putShort(AUDIO_BITS_PER_SAMPLE.toShort())
        header.put("data".encodeToByteArray())
        header.putInt(pcmBytes)
        output.seek(0)
        output.write(header.array())
    }
}
