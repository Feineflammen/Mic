package de.feineflammen.mic

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Environment
import androidx.core.content.ContextCompat
import de.feineflammen.mic.audio.Recorder
import de.feineflammen.mic.audio.Wav
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

data class Recording(
    val file: File,
    val name: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val modified: Long,
)

class RecordingsRepo(ctx: Context, private val scope: CoroutineScope, private val exclude: () -> File?) {
    val dir: File = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: ctx.filesDir, "Aufnahmen").apply { mkdirs() }

    private val _items = MutableStateFlow<List<Recording>>(emptyList())
    val items: StateFlow<List<Recording>> = _items.asStateFlow()

    fun refresh() {
        scope.launch(Dispatchers.IO) {
            val skip = exclude()
            _items.value = (dir.listFiles() ?: emptyArray())
                .filter { it.isFile && it.extension.equals("wav", true) && it != skip }
                .mapNotNull { f ->
                    val info = Wav.readInfo(f) ?: return@mapNotNull null
                    Recording(f, f.nameWithoutExtension, info.durationMs, f.length(), f.lastModified())
                }
                .sortedByDescending { it.modified }
        }
    }

    /** Gibt die umbenannte Datei zurück oder null, wenn der Name ungültig/vergeben ist. */
    fun rename(rec: Recording, newName: String): File? {
        val clean = newName.trim().replace(Regex("[\\\\/:*?\"<>|]"), "-").take(120)
        if (clean.isEmpty()) return null
        val target = File(dir, "$clean.wav")
        if (target == rec.file) return target
        if (target.exists()) return null
        val ok = rec.file.renameTo(target)
        refresh()
        return if (ok) target else null
    }

    fun delete(file: File) {
        file.delete()
        refresh()
    }
}

class MicApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var recorder: Recorder
        private set
    lateinit var repo: RecordingsRepo
        private set

    override fun onCreate() {
        super.onCreate()
        recorder = Recorder(this)
        repo = RecordingsRepo(this, appScope) { recorder.currentFile }
        repo.refresh()
    }

    fun startRecording(): Boolean {
        val ok = recorder.startRecording(repo.dir)
        if (ok) {
            ContextCompat.startForegroundService(this, Intent(this, RecordingService::class.java))
            repo.refresh()
        }
        return ok
    }

    fun stopRecording() {
        recorder.stopRecording()
        stopService(Intent(this, RecordingService::class.java))
        repo.refresh()
    }

    fun discardRecording() {
        recorder.discardRecording()
        stopService(Intent(this, RecordingService::class.java))
        repo.refresh()
    }
}
