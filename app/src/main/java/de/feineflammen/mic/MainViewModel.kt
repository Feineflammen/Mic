package de.feineflammen.mic

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import de.feineflammen.mic.audio.RecMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MicApp
    private val prefs = application.getSharedPreferences("mic", Context.MODE_PRIVATE)

    val rec = app.recorder.state
    val recordings = app.repo.items

    private val _inputGain = MutableStateFlow(prefs.getFloat("inputGain", 0f))
    val inputGain = _inputGain.asStateFlow()

    init {
        app.recorder.gainDb = _inputGain.value
        app.repo.refresh()
    }

    fun setMonitoring(on: Boolean) = app.recorder.setMonitoring(on)

    fun setInputGain(db: Float) {
        _inputGain.value = db
        app.recorder.gainDb = db
        prefs.edit().putFloat("inputGain", db).apply()
    }

    fun mainButton() {
        when (rec.value.mode) {
            RecMode.IDLE -> app.startRecording()
            RecMode.RECORDING -> app.recorder.pause()
            RecMode.PAUSED -> app.recorder.resume()
        }
    }

    fun stop() = app.stopRecording()
    fun discard() = app.discardRecording()
    fun resetClip() = app.recorder.resetClip()

    fun rename(r: Recording, name: String): File? = app.repo.rename(r, name)
    fun delete(file: File) = app.repo.delete(file)
}
