package de.feineflammen.mic.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class ExportFormat(val ext: String, val mime: String, val label: String) {
    WAV("wav", "audio/wav", "WAV"),
    M4A("m4a", "audio/mp4", "M4A"),
}

object Waveform {
    /** Maximalwerte (0..1) für [buckets] gleich große Abschnitte der Datei. */
    suspend fun peaks(file: File, info: WavInfo, buckets: Int): FloatArray = withContext(Dispatchers.IO) {
        val total = info.frames
        val out = FloatArray(buckets)
        if (total <= 0) return@withContext out
        val chunkFrames = 65536
        val fb = info.frameBytes
        val bytes = ByteArray(chunkFrames * fb)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(info.dataOffset)
            var frame = 0L
            while (frame < total) {
                coroutineContext.ensureActive()
                val n = min(chunkFrames.toLong(), total - frame).toInt()
                raf.readFully(bytes, 0, n * fb)
                var i = 0
                for (f in 0 until n) {
                    val b = ((frame + f) * buckets / total).toInt().coerceAtMost(buckets - 1)
                    var m = out[b]
                    for (c in 0 until info.channels) {
                        val v = (bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)
                        val a = abs(v) / 32768f
                        if (a > m) m = a
                        i += 2
                    }
                    out[b] = m
                }
                frame += n
            }
        }
        out
    }
}

object Exporter {

    suspend fun render(
        src: File,
        info: WavInfo,
        startFrame: Long,
        endFrame: Long,
        gainDb: Float,
        format: ExportFormat,
        out: File,
        onProgress: (Float) -> Unit,
    ) = withContext(Dispatchers.IO) {
        out.parentFile?.mkdirs()
        val s = startFrame.coerceIn(0, info.frames)
        val e = endFrame.coerceIn(s, info.frames)
        when (format) {
            ExportFormat.WAV -> wav(src, info, s, e, Pcm.dbToLin(gainDb), out, onProgress)
            ExportFormat.M4A -> m4a(src, info, s, e, Pcm.dbToLin(gainDb), out, onProgress)
        }
    }

    private suspend fun wav(
        src: File, info: WavInfo, s: Long, e: Long, gain: Float, out: File, onProgress: (Float) -> Unit,
    ) {
        val fb = info.frameBytes
        val total = e - s
        val chunk = 32768
        val bytes = ByteArray(chunk * fb)
        RandomAccessFile(src, "r").use { raf ->
            BufferedOutputStream(FileOutputStream(out), 128 * 1024).use { os ->
                os.write(Wav.header(info.sampleRate, info.channels, 16, total * fb))
                raf.seek(info.dataOffset + s * fb)
                var done = 0L
                while (done < total) {
                    coroutineContext.ensureActive()
                    val n = min(chunk.toLong(), total - done).toInt()
                    raf.readFully(bytes, 0, n * fb)
                    Pcm.applyGain(bytes, n * info.channels, gain)
                    os.write(bytes, 0, n * fb)
                    done += n
                    onProgress(done.toFloat() / max(1L, total))
                }
            }
        }
    }

    private suspend fun m4a(
        src: File, info: WavInfo, s: Long, e: Long, gain: Float, out: File, onProgress: (Float) -> Unit,
    ) {
        val mime = MediaFormat.MIMETYPE_AUDIO_AAC
        val fmt = MediaFormat.createAudioFormat(mime, info.sampleRate, info.channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, if (info.channels == 1) 160_000 else 256_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val codec = MediaCodec.createEncoderByType(mime)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var muxing = false
        val bi = MediaCodec.BufferInfo()
        val fb = info.frameBytes
        val total = e - s
        var fed = 0L
        var inputDone = false
        var outputDone = false
        val tmp = ByteArray(16384)
        try {
            RandomAccessFile(src, "r").use { raf ->
                raf.seek(info.dataOffset + s * fb)
                while (!outputDone) {
                    coroutineContext.ensureActive()
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)!!
                            buf.clear()
                            val pts = fed * 1_000_000L / info.sampleRate
                            val remain = total - fed
                            if (remain <= 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val maxFrames = min(buf.capacity(), tmp.size) / fb
                                val n = min(maxFrames.toLong(), remain).toInt()
                                val len = n * fb
                                raf.readFully(tmp, 0, len)
                                Pcm.applyGain(tmp, n * info.channels, gain)
                                buf.put(tmp, 0, len)
                                codec.queueInputBuffer(inIdx, 0, len, pts, 0)
                                fed += n
                                onProgress(fed.toFloat() / max(1L, total))
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(bi, 10_000)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxing = true
                    } else if (outIdx >= 0) {
                        val ob = codec.getOutputBuffer(outIdx)!!
                        if (bi.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) bi.size = 0
                        if (bi.size > 0 && muxing) {
                            ob.position(bi.offset)
                            ob.limit(bi.offset + bi.size)
                            muxer.writeSampleData(track, ob, bi)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
            try { if (muxing) muxer.stop() } catch (_: Exception) {}
            muxer.release()
        }
    }
}
