package de.feineflammen.mic.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

data class WavInfo(
    val sampleRate: Int,
    val channels: Int,
    val bits: Int,
    val dataOffset: Long,
    val dataBytes: Long,
) {
    val frameBytes: Int get() = channels * bits / 8
    val frames: Long get() = if (frameBytes == 0) 0 else dataBytes / frameBytes
    val durationMs: Long get() = if (sampleRate == 0) 0 else frames * 1000 / sampleRate
}

object Wav {
    const val HEADER_BYTES = 44

    fun header(sampleRate: Int, channels: Int, bits: Int, dataBytes: Long): ByteArray {
        val b = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        val blockAlign = channels * bits / 8
        b.put("RIFF".toByteArray(Charsets.US_ASCII))
        b.putInt((36 + dataBytes).coerceAtMost(0xFFFFFFFFL).toInt())
        b.put("WAVE".toByteArray(Charsets.US_ASCII))
        b.put("fmt ".toByteArray(Charsets.US_ASCII))
        b.putInt(16)
        b.putShort(1)
        b.putShort(channels.toShort())
        b.putInt(sampleRate)
        b.putInt(sampleRate * blockAlign)
        b.putShort(blockAlign.toShort())
        b.putShort(bits.toShort())
        b.put("data".toByteArray(Charsets.US_ASCII))
        b.putInt(dataBytes.coerceAtMost(0xFFFFFFFFL).toInt())
        return b.array()
    }

    /** Liest das Format. Ist die Größe im Header 0 (z. B. nach Absturz), wird die Dateigröße genommen. */
    fun readInfo(file: File): WavInfo? = try {
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            if (len < 12) return null
            val head = ByteArray(12)
            raf.readFully(head)
            if (String(head, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(head, 8, 4, Charsets.US_ASCII) != "WAVE"
            ) return null
            var rate = 0
            var ch = 0
            var bits = 0
            var pos = 12L
            val ch8 = ByteArray(8)
            while (pos + 8 <= len) {
                raf.seek(pos)
                raf.readFully(ch8)
                val id = String(ch8, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(ch8, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val body = pos + 8
                if (id == "fmt ") {
                    val f = ByteArray(16)
                    raf.readFully(f)
                    val bb = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
                    bb.short // format
                    ch = bb.short.toInt()
                    rate = bb.int
                    bb.int
                    bb.short
                    bits = bb.short.toInt()
                } else if (id == "data") {
                    if (rate == 0 || ch == 0 || bits != 16) return null
                    val avail = len - body
                    val dataBytes = if (size == 0L || size > avail) avail else size
                    return WavInfo(rate, ch, bits, body, dataBytes - dataBytes % (ch * 2))
                }
                pos = body + size + (size and 1)
            }
            null
        }
    } catch (e: Exception) {
        null
    }
}

object Pcm {
    fun dbToLin(db: Float): Float = 10f.pow(db / 20f)
    fun linToDb(lin: Float): Float = if (lin <= 1e-5f) -100f else 20f * log10(lin)

    /** Verstärkt 16-bit little-endian PCM in-place, mit harter Begrenzung. */
    fun applyGain(bytes: ByteArray, samples: Int, gain: Float) {
        if (gain == 1f) return
        var i = 0
        for (s in 0 until samples) {
            val v = ((bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8))
            val g = (v * gain).roundToInt().coerceIn(-32768, 32767)
            bytes[i] = (g and 0xFF).toByte()
            bytes[i + 1] = ((g shr 8) and 0xFF).toByte()
            i += 2
        }
    }
}
