package de.feineflammen.mic.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Process
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

enum class RecMode { IDLE, RECORDING, PAUSED }

class RecState(
    val mode: RecMode = RecMode.IDLE,
    val elapsedMs: Long = 0,
    val meterDb: Float = -90f,
    val holdDb: Float = -90f,
    val clip: Boolean = false,
    val wave: FloatArray = FloatArray(0),
    val inputName: String = "",
    val isUsb: Boolean = false,
    val sampleRate: Int = 0,
    val active: Boolean = false,
    val error: String? = null,
) {
    fun copy(
        mode: RecMode = this.mode,
        elapsedMs: Long = this.elapsedMs,
        meterDb: Float = this.meterDb,
        holdDb: Float = this.holdDb,
        clip: Boolean = this.clip,
        wave: FloatArray = this.wave,
        inputName: String = this.inputName,
        isUsb: Boolean = this.isUsb,
        sampleRate: Int = this.sampleRate,
        active: Boolean = this.active,
        error: String? = this.error,
    ) = RecState(mode, elapsedMs, meterDb, holdDb, clip, wave, inputName, isUsb, sampleRate, active, error)
}

/**
 * Liest dauerhaft vom Mikrofon (für Pegelanzeige) und schreibt nur während einer Aufnahme
 * in eine WAV-Datei. Ein USB-Mikrofon wird automatisch bevorzugt.
 */
class Recorder(private val ctx: Context) {

    private val am = ctx.getSystemService(AudioManager::class.java)
    private val _state = MutableStateFlow(RecState())
    val state: StateFlow<RecState> = _state.asStateFlow()

    private val lock = Any()
    @Volatile private var loopRunning = false
    @Volatile private var restartRequested = false
    @Volatile private var monitorWanted = false
    private var loopThread: Thread? = null

    @Volatile var gainDb: Float = 0f

    // Aufnahme (geschützt durch lock)
    private var out: OutputStream? = null
    private var file: File? = null
    private var dataBytes = 0L
    private var recFrames = 0L
    @Volatile private var paused = false
    @Volatile private var clipLatched = false
    @Volatile private var sampleRate = 48000

    val currentFile: File? get() = synchronized(lock) { file }
    val isRecording: Boolean get() = synchronized(lock) { out != null }

    private val waveLen = 160
    private val wave = FloatArray(waveLen)
    private var waveIdx = 0

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = onDevicesChanged()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = onDevicesChanged()
    }

    init {
        am.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
        updateInputName()
    }

    private fun onDevicesChanged() {
        updateInputName()
        // Ohne laufende Aufnahme den Stream neu öffnen, damit das neue Gerät genommen wird.
        if (loopRunning && !isRecording) restartRequested = true
    }

    private fun usbDevice(): AudioDeviceInfo? =
        am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }

    private fun updateInputName() {
        val usb = usbDevice()
        val name = usb?.productName?.toString()?.takeIf { it.isNotBlank() }
            ?: if (usb != null) "USB-Mikrofon" else "Internes Mikrofon"
        _state.update { it.copy(inputName = name, isUsb = usb != null) }
    }

    // ---- Steuerung -------------------------------------------------------------------------

    fun setMonitoring(on: Boolean) {
        monitorWanted = on
        if (on) ensureLoop() else maybeStopLoop()
    }

    fun startRecording(dir: File): Boolean {
        synchronized(lock) {
            if (out != null) return false
            dir.mkdirs()
            val name = "Aufnahme " + SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.GERMANY).format(Date())
            val f = File(dir, "$name.wav")
            try {
                val o = BufferedOutputStream(FileOutputStream(f), 64 * 1024)
                o.write(Wav.header(sampleRate, 1, 16, 0))
                out = o
            } catch (e: Exception) {
                _state.update { it.copy(error = "Datei konnte nicht angelegt werden") }
                return false
            }
            file = f
            dataBytes = 0
            recFrames = 0
            paused = false
            clipLatched = false
        }
        _state.update { it.copy(mode = RecMode.RECORDING, elapsedMs = 0, clip = false, error = null) }
        ensureLoop()
        return true
    }

    fun pause() {
        if (!isRecording) return
        paused = true
        _state.update { it.copy(mode = RecMode.PAUSED) }
    }

    fun resume() {
        if (!isRecording) return
        paused = false
        _state.update { it.copy(mode = RecMode.RECORDING) }
    }

    /** Beendet die Aufnahme und gibt die fertige Datei zurück (null, wenn nichts aufgenommen). */
    fun stopRecording(): File? {
        val o: OutputStream
        val f: File?
        synchronized(lock) {
            o = out ?: return null
            out = null
            f = file
            file = null
        }
        try {
            o.flush(); o.close()
        } catch (_: Exception) {
        }
        val result: File? = synchronized(lock) {
            if (f != null && dataBytes > 0) {
                try {
                    RandomAccessFile(f, "rw").use { raf ->
                        raf.seek(0)
                        raf.write(Wav.header(sampleRate, 1, 16, dataBytes))
                    }
                } catch (_: Exception) {
                }
                f
            } else {
                f?.delete()
                null
            }
        }
        _state.update { it.copy(mode = RecMode.IDLE, elapsedMs = 0) }
        maybeStopLoop()
        return result
    }

    fun discardRecording() {
        stopRecording()?.delete()
    }

    fun resetClip() {
        clipLatched = false
        _state.update { it.copy(clip = false) }
    }

    // ---- Leseschleife ----------------------------------------------------------------------

    /** Jede Leseschleife bekommt eine Nummer; nur die aktuelle darf lesen und schreiben. */
    @Volatile private var generation = 0

    private fun ensureLoop() {
        synchronized(this) {
            if (loopRunning) return
            val myGen = ++generation
            loopThread?.join(1000)
            loopRunning = true
            loopThread = thread(name = "mic-input") { loop(myGen) }
        }
    }

    private fun maybeStopLoop() {
        synchronized(this) {
            if (!monitorWanted && !isRecording) loopRunning = false
        }
    }

    @SuppressLint("MissingPermission")
    private fun createRecord(): AudioRecord? {
        val device = usbDevice()
        // USB: normale MIC-Quelle (UNPROCESSED ist mit USB auf manchen Geräten fehlerhaft).
        val unprocessed = device == null &&
            am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val source = if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC
        // Möglichst in der nativen Rate des Mikrofons aufnehmen, damit Android nicht umrechnen muss.
        val native = device?.sampleRates?.toList().orEmpty()
        val rates = buildList {
            if (isRecording) add(sampleRate)
            if (48000 in native) add(48000)
            if (44100 in native) add(44100)
            native.filter { it in 16000..96000 }.sortedDescending().forEach { add(it) }
            add(48000); add(44100)
        }.distinct()
        for (rate in rates) {
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            try {
                val r = AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(max(min * 4, rate / 5 * 2))
                    .build()
                if (r.state != AudioRecord.STATE_INITIALIZED) {
                    r.release(); continue
                }
                if (device != null) r.setPreferredDevice(device)
                // Tatsächliche Rate nehmen, nicht die angefragte.
                val actual = r.sampleRate
                // Während einer Aufnahme darf sich die Rate nicht ändern.
                if (isRecording && actual != sampleRate) {
                    r.release(); continue
                }
                sampleRate = actual
                return r
            } catch (e: Exception) {
                // nächste Rate probieren
            }
        }
        return null
    }

    private fun loop(myGen: Int) {
        fun alive() = loopRunning && generation == myGen
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var meter = -90f
        var hold = -90f
        var holdAt = 0L
        while (alive()) {
            val rec = createRecord()
            if (rec == null) {
                _state.update { it.copy(error = "Mikrofon nicht verfügbar", active = false) }
                if (generation == myGen) loopRunning = false
                break
            }
            restartRequested = false
            val frames = sampleRate / 50 // 20 ms
            val buf = ShortArray(frames)
            val bytes = ByteArray(frames * 2)
            try {
                rec.startRecording()
            } catch (e: Exception) {
                rec.release()
                _state.update { it.copy(error = "Mikrofon nicht verfügbar", active = false) }
                if (generation == myGen) loopRunning = false
                break
            }
            _state.update { it.copy(active = true, sampleRate = sampleRate, error = null) }

            while (alive() && !restartRequested) {
                val n = rec.read(buf, 0, frames)
                if (n < 0) break
                if (n == 0) continue
                val g = Pcm.dbToLin(gainDb)
                var peak = 0
                var clip = false
                for (i in 0 until n) {
                    val raw = buf[i].toInt()
                    if (raw >= 32600 || raw <= -32600) clip = true
                    var v = if (g == 1f) raw else (raw * g).roundToInt()
                    if (v > 32767) { v = 32767; clip = true } else if (v < -32768) { v = -32768; clip = true }
                    val a = abs(v)
                    if (a > peak) peak = a
                    bytes[2 * i] = (v and 0xFF).toByte()
                    bytes[2 * i + 1] = ((v shr 8) and 0xFF).toByte()
                }

                var mode: RecMode
                var elapsed: Long
                synchronized(lock) {
                    val o = out
                    if (o != null && !paused && generation == myGen) {
                        try {
                            o.write(bytes, 0, n * 2)
                            dataBytes += n * 2
                            recFrames += n
                        } catch (_: Exception) {
                        }
                    }
                    mode = if (o == null) RecMode.IDLE else if (paused) RecMode.PAUSED else RecMode.RECORDING
                    elapsed = recFrames * 1000 / sampleRate
                }

                val db = if (peak == 0) -90f else 20f * log10(peak / 32768f)
                meter = max(db, meter - 0.6f)
                val now = System.currentTimeMillis()
                if (db >= hold) {
                    hold = db; holdAt = now
                } else if (now - holdAt > 1500) {
                    hold = max(hold - 0.6f, meter)
                }
                if (clip) clipLatched = true

                wave[waveIdx] = ((db + 60f) / 60f).coerceIn(0f, 1f)
                waveIdx = (waveIdx + 1) % waveLen
                val w = FloatArray(waveLen) { wave[(waveIdx + it) % waveLen] }

                _state.update {
                    it.copy(
                        mode = mode,
                        elapsedMs = if (mode == RecMode.IDLE) 0 else elapsed,
                        meterDb = meter,
                        holdDb = hold,
                        clip = clipLatched,
                        wave = w,
                    )
                }
            }
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
        }
        if (generation == myGen) {
            wave.fill(0f)
            _state.update { it.copy(active = false, meterDb = -90f, holdDb = -90f, wave = FloatArray(0)) }
        }
    }
}
