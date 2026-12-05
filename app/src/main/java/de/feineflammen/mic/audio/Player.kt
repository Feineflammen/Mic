package de.feineflammen.mic.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.RandomAccessFile
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/** Spielt einen Ausschnitt einer WAV-Datei mit einstellbarer Lautstärke ab. */
class Player {
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    /** Aktuelle Position in Frames. */
    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position.asStateFlow()

    @Volatile var gain: Float = 1f
    @Volatile var endFrame: Long = Long.MAX_VALUE
    @Volatile private var stopFlag = false
    private var worker: Thread? = null

    fun play(file: File, info: WavInfo, from: Long, to: Long) {
        pause()
        stopFlag = false
        endFrame = to
        _position.value = from
        _playing.value = true
        worker = thread(name = "mic-player") { run(file, info, from) }
    }

    /** Hält an, die Position bleibt stehen. */
    fun pause() {
        stopFlag = true
        worker?.join(1000)
        worker = null
    }

    fun release() = pause()

    private fun run(file: File, info: WavInfo, from: Long) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        val sr = info.sampleRate
        val chMask = if (info.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val min = AudioTrack.getMinBufferSize(sr, chMask, AudioFormat.ENCODING_PCM_16BIT)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sr)
                        .setChannelMask(chMask)
                        .build()
                )
                // großzügiger Puffer (~0,5 s), damit es nicht knackt
                .setBufferSizeInBytes(max(min * 4, sr / 2 * info.frameBytes))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            _playing.value = false
            return
        }

        val fb = info.frameBytes
        val chunkFrames = 4096
        val bytes = ByteArray(chunkFrames * fb)
        var frame = from
        var written = 0L
        var natural = false
        try {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(info.dataOffset + from * fb)
                track.play()
                while (!stopFlag) {
                    val end = min(endFrame, info.frames)
                    if (frame >= end) {
                        natural = true; break
                    }
                    val n = min(chunkFrames.toLong(), end - frame).toInt()
                    val len = n * fb
                    raf.readFully(bytes, 0, len)
                    Pcm.applyGain(bytes, n * info.channels, gain)
                    var off = 0
                    while (off < len && !stopFlag) {
                        val w = track.write(bytes, off, len - off)
                        if (w <= 0) break
                        off += w
                    }
                    frame += n
                    written += n
                    _position.value = from + track.playbackHeadPosition.toLong()
                }
                if (natural) {
                    // Puffer noch ausspielen lassen
                    var guard = 0
                    while (!stopFlag && track.playbackHeadPosition < written && guard < 300) {
                        Thread.sleep(10)
                        _position.value = from + track.playbackHeadPosition.toLong()
                        guard++
                    }
                }
            }
        } catch (_: Exception) {
        }
        try {
            if (natural) track.stop() else {
                track.pause(); track.flush()
            }
        } catch (_: Exception) {
        }
        track.release()
        if (natural) _position.value = from
        _playing.value = false
    }
}
