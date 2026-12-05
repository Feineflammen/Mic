package de.feineflammen.mic.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.feineflammen.mic.MainViewModel
import de.feineflammen.mic.audio.ExportFormat
import de.feineflammen.mic.audio.Exporter
import de.feineflammen.mic.audio.Pcm
import de.feineflammen.mic.audio.Player
import de.feineflammen.mic.audio.Wav
import de.feineflammen.mic.audio.WavInfo
import de.feineflammen.mic.audio.Waveform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private val Tnum = TextStyle(fontFeatureSettings = "tnum")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: MainViewModel, file: File, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val info = remember(file) { Wav.readInfo(file) }
    if (info == null || info.frames <= 0L) {
        Scaffold(containerColor = Ink, topBar = { EditorTopBar(file.nameWithoutExtension, onBack, null) }) { pad ->
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(pad),
                contentAlignment = Alignment.Center,
            ) { Text("Datei kann nicht gelesen werden", color = TextLo) }
        }
        return
    }
    val total = info.frames

    val player = remember(file) { Player() }
    DisposableEffect(player) { onDispose { player.release() } }
    val playing by player.playing.collectAsStateWithLifecycle()
    val pos by player.position.collectAsStateWithLifecycle()

    var peaks by remember(file) { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(file) { peaks = Waveform.peaks(file, info, 1200) }

    var start by remember(file) { mutableFloatStateOf(0f) }
    var end by remember(file) { mutableFloatStateOf(1f) }
    var head by remember(file) { mutableFloatStateOf(0f) }
    var gainDb by remember(file) { mutableFloatStateOf(0f) }
    var showExport by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var resumeAfterScrub by remember { mutableStateOf(false) }

    val minGap = (0.05f * info.sampleRate / total).coerceIn(0.0005f, 0.5f)
    val step = (0.1f * info.sampleRate / total).coerceAtMost(0.1f)

    LaunchedEffect(gainDb) { player.gain = Pcm.dbToLin(gainDb) }
    LaunchedEffect(end) { player.endFrame = (end.toDouble() * total).toLong() }
    LaunchedEffect(pos, playing) { if (playing) head = (pos.toDouble() / total).toFloat().coerceIn(0f, 1f) }

    fun frameOf(f: Float) = (f.toDouble() * total).toLong().coerceIn(0L, total)
    fun msOf(f: Float) = (f.toDouble() * info.durationMs).toLong()
    fun play() {
        val from = if (head < start || head >= end - minGap / 2) start else head
        head = from
        player.play(file, info, frameOf(from), frameOf(end))
    }
    fun togglePlay() = if (playing) player.pause() else play()
    fun seek(f: Float) {
        head = f.coerceIn(0f, 1f)
        if (playing) player.play(file, info, frameOf(head.coerceIn(start, end)), frameOf(end))
    }

    val selPeak = remember(peaks, start, end) {
        val p = peaks ?: return@remember 0f
        val a = (start * p.size).toInt().coerceIn(0, p.size - 1)
        val b = (end * p.size).roundToInt().coerceIn(a + 1, p.size)
        var m = 0f
        for (i in a until b) if (p[i] > m) m = p[i]
        m
    }
    val peakAfter = Pcm.linToDb(selPeak) + gainDb
    val over = selPeak > 0f && peakAfter > 0.05f

    Scaffold(
        containerColor = Ink,
        topBar = { EditorTopBar(file.nameWithoutExtension, onBack) { confirmDelete = true } },
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Text(
                "${fmtTime(info.durationMs)} · ${fmtRate(info.sampleRate)} kHz · ${if (info.channels == 1) "Mono" else "Stereo"} · 16 bit",
                style = MaterialTheme.typography.labelMedium,
                color = TextLo,
            )
            Spacer(Modifier.height(12.dp))

            // Wellenform + Zuschneiden
            Surface(shape = RoundedCornerShape(24.dp), color = Panel, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Zuschneiden", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text("Auswahl ", style = MaterialTheme.typography.labelMedium, color = TextLo)
                        Text(fmtTime(msOf(end) - msOf(start)), style = MaterialTheme.typography.labelLarge.merge(Tnum), color = Amber)
                    }
                    Spacer(Modifier.height(12.dp))
                    TrimWaveform(
                        peaks = peaks,
                        start = start,
                        end = end,
                        head = head,
                        gain = Pcm.dbToLin(gainDb),
                        onStart = { start = it.coerceIn(0f, end - minGap) },
                        onEnd = { end = it.coerceIn(start + minGap, 1f) },
                        onSeek = { seek(it) },
                        onScrubStart = { if (playing) { player.pause(); resumeAfterScrub = true } },
                        onScrubEnd = { if (resumeAfterScrub) { resumeAfterScrub = false; play() } },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TrimField(
                            "Anfang", fmtTime(msOf(start)),
                            onMinus = { start = (start - step).coerceIn(0f, end - minGap) },
                            onPlus = { start = (start + step).coerceIn(0f, end - minGap) },
                        )
                        Spacer(Modifier.weight(1f))
                        TrimField(
                            "Ende", fmtTime(msOf(end)),
                            onMinus = { end = (end - step).coerceIn(start + minGap, 1f) },
                            onPlus = { end = (end + step).coerceIn(start + minGap, 1f) },
                        )
                    }
                }
            }

            // Transport
            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundIcon(Icons.Rounded.SkipPrevious, "Zum Anfang") { seek(start) }
                Box(
                    Modifier
                        .size(76.dp)
                        .clip(CircleShape)
                        .background(WaveBlue)
                        .clickable { togglePlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (playing) "Pause" else "Abspielen",
                        tint = Ink,
                        modifier = Modifier.size(40.dp),
                    )
                }
                RoundIcon(Icons.Rounded.Refresh, "Auswahl zurücksetzen") { start = 0f; end = 1f }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                fmtTime(msOf(head)),
                style = MaterialTheme.typography.titleMedium.merge(Tnum),
                color = TextLo,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )

            // Lautstärke
            Spacer(Modifier.height(20.dp))
            Surface(shape = RoundedCornerShape(24.dp), color = Panel, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Lautstärke", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text("${fmtDb(gainDb)} dB", style = MaterialTheme.typography.labelLarge.merge(Tnum))
                    }
                    Slider(
                        value = gainDb,
                        onValueChange = { gainDb = (it * 2).roundToInt() / 2f },
                        valueRange = -12f..24f,
                        colors = SliderDefaults.colors(
                            thumbColor = TextHi,
                            activeTrackColor = WaveBlue,
                            inactiveTrackColor = Panel2,
                        ),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                peaks == null -> "Wellenform wird berechnet …"
                                selPeak <= 0f -> "Stille"
                                over -> "Spitze ${fmtDb(peakAfter)} dB · übersteuert"
                                else -> "Spitze ${fmtDb(peakAfter)} dB"
                            },
                            color = if (over) ClipRed else TextLo,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { gainDb = ((-1f - Pcm.linToDb(selPeak)) * 2).roundToInt().div(2f).coerceIn(-12f, 24f) },
                            enabled = peaks != null && selPeak > 0f,
                        ) { Text("Normalisieren") }
                        TextButton(onClick = { gainDb = 0f }, enabled = gainDb != 0f) { Text("0 dB") }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = { player.pause(); showExport = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                Icon(Icons.Rounded.Download, null)
                Spacer(Modifier.width(8.dp))
                Text("Exportieren", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(28.dp))
        }
    }

    if (showExport) {
        ExportSheet(
            name = file.nameWithoutExtension,
            src = file,
            info = info,
            s = frameOf(start),
            e = frameOf(end),
            gainDb = gainDb,
            onDismiss = { showExport = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Löschen?",
            text = "„${file.nameWithoutExtension}“ wird endgültig gelöscht.",
            confirm = "Löschen",
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                player.pause()
                vm.delete(file)
                onBack()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorTopBar(title: String, onBack: () -> Unit, onDelete: (() -> Unit)?) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Zurück") }
        },
        actions = {
            if (onDelete != null) IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, "Löschen", tint = TextLo) }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Ink),
    )
}

@Composable
private fun RoundIcon(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(Panel)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = TextHi) }
}

@Composable
private fun TrimField(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextLo)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            StepButton(Icons.Rounded.Remove, "$label früher", onMinus)
            Text(
                value,
                style = MaterialTheme.typography.labelLarge.merge(Tnum),
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            StepButton(Icons.Rounded.Add, "$label später", onPlus)
        }
    }
}

@Composable
private fun StepButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Panel2)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = TextHi, modifier = Modifier.size(16.dp)) }
}

@Composable
private fun TrimWaveform(
    peaks: FloatArray?,
    start: Float,
    end: Float,
    head: Float,
    gain: Float,
    onStart: (Float) -> Unit,
    onEnd: (Float) -> Unit,
    onSeek: (Float) -> Unit,
    onScrubStart: () -> Unit,
    onScrubEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s by rememberUpdatedState(start)
    val e by rememberUpdatedState(end)
    val cbStart by rememberUpdatedState(onStart)
    val cbEnd by rememberUpdatedState(onEnd)
    val cbSeek by rememberUpdatedState(onSeek)
    val cbScrubStart by rememberUpdatedState(onScrubStart)
    val cbScrubEnd by rememberUpdatedState(onScrubEnd)

    if (peaks == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = WaveBlue, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
        }
        return
    }

    Canvas(
        modifier
            .pointerInput(Unit) {
                detectTapGestures { o -> cbSeek((o.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                var target = 0
                detectHorizontalDragGestures(
                    onDragStart = { o ->
                        val thr = 36.dp.toPx()
                        val ds = abs(o.x - s * size.width)
                        val de = abs(o.x - e * size.width)
                        target = when {
                            ds <= de && ds < thr -> 1
                            de < thr -> 2
                            else -> 3
                        }
                        if (target == 3) {
                            cbScrubStart()
                            cbSeek((o.x / size.width).coerceIn(0f, 1f))
                        }
                    },
                    onDragEnd = { if (target == 3) cbScrubEnd() },
                    onDragCancel = { if (target == 3) cbScrubEnd() },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val f = (change.position.x / size.width).coerceIn(0f, 1f)
                        when (target) {
                            1 -> cbStart(f)
                            2 -> cbEnd(f)
                            else -> cbSeek(f)
                        }
                    },
                )
            }
    ) {
        val w = size.width
        val h = size.height
        val mid = h / 2
        val sx = start * w
        val ex = end * w
        val barW = 2.dp.toPx()
        val gap = 1.5.dp.toPx()
        val cols = max(1, (w / (barW + gap)).toInt())
        val n = peaks.size
        val usable = h - 10.dp.toPx()
        for (c in 0 until cols) {
            val a = (c.toLong() * n / cols).toInt()
            val b = max(a + 1, ((c + 1).toLong() * n / cols).toInt()).coerceAtMost(n)
            var m = 0f
            for (i in a until b) if (peaks[i] > m) m = peaks[i]
            val boosted = m * gain
            val v = boosted.coerceAtMost(1f)
            val x = c * (barW + gap) + barW / 2
            val inside = x in sx..ex
            val col = when {
                !inside -> WaveBlue.copy(alpha = 0.22f)
                boosted >= 1f -> ClipRed
                else -> WaveBlue
            }
            val bh = max(barW, v * usable)
            drawLine(col, Offset(x, mid - bh / 2), Offset(x, mid + bh / 2), barW, StrokeCap.Round)
        }
        // außerhalb der Auswahl abdunkeln
        drawRect(Ink.copy(alpha = 0.35f), topLeft = Offset.Zero, size = Size(sx, h))
        drawRect(Ink.copy(alpha = 0.35f), topLeft = Offset(ex, 0f), size = Size(w - ex, h))
        // Griffe
        val kw = 14.dp.toPx()
        val kh = 30.dp.toPx()
        for (x in floatArrayOf(sx, ex)) {
            drawLine(Amber, Offset(x, 0f), Offset(x, h), 2.dp.toPx())
            drawRoundRect(Amber, topLeft = Offset(x - kw / 2, mid - kh / 2), size = Size(kw, kh), cornerRadius = CornerRadius(kw / 2))
            val gx = 2.dp.toPx()
            drawLine(Ink, Offset(x - gx, mid - 6.dp.toPx()), Offset(x - gx, mid + 6.dp.toPx()), 1.5.dp.toPx())
            drawLine(Ink, Offset(x + gx, mid - 6.dp.toPx()), Offset(x + gx, mid + 6.dp.toPx()), 1.5.dp.toPx())
        }
        // Abspielposition
        val hx = head * w
        drawLine(TextHi, Offset(hx, 0f), Offset(hx, h), 2.dp.toPx())
        drawCircle(TextHi, 4.dp.toPx(), Offset(hx, 0f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(
    name: String,
    src: File,
    info: WavInfo,
    s: Long,
    e: Long,
    gainDb: Float,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var format by rememberSaveable { mutableStateOf(ExportFormat.M4A) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val seconds = (e - s).toDouble() / info.sampleRate

    suspend fun renderTo(fmt: ExportFormat): File? {
        val out = File(File(ctx.cacheDir, "export"), "$name.${fmt.ext}")
        busy = true
        progress = 0f
        return try {
            Exporter.render(src, info, s, e, gainDb, fmt, out) { p -> progress = p }
            out
        } catch (ex: Exception) {
            Toast.makeText(ctx, "Export fehlgeschlagen", Toast.LENGTH_SHORT).show()
            null
        } finally {
            busy = false
        }
    }

    suspend fun saveTo(uri: Uri, fmt: ExportFormat) {
        val f = renderTo(fmt) ?: return
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { os -> f.inputStream().use { it.copyTo(os) } }
                f.delete()
            }.isSuccess
        }
        Toast.makeText(ctx, if (ok) "Gespeichert" else "Speichern fehlgeschlagen", Toast.LENGTH_SHORT).show()
        if (ok) onDismiss()
    }

    val saveWav = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.WAV.mime)) { uri ->
        if (uri != null) scope.launch { saveTo(uri, ExportFormat.WAV) }
    }
    val saveM4a = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.M4A.mime)) { uri ->
        if (uri != null) scope.launch { saveTo(uri, ExportFormat.M4A) }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
        containerColor = Panel,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text("Exportieren", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Auswahl ${fmtTime((seconds * 1000).toLong())} · Lautstärke ${fmtDb(gainDb)} dB",
                style = MaterialTheme.typography.bodyMedium,
                color = TextLo,
            )
            Spacer(Modifier.height(18.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ExportFormat.entries.forEachIndexed { i, f ->
                    SegmentedButton(
                        selected = format == f,
                        onClick = { format = f },
                        shape = SegmentedButtonDefaults.itemShape(i, ExportFormat.entries.size),
                    ) { Text(f.label) }
                }
            }
            Spacer(Modifier.height(10.dp))
            val sizeBytes = when (format) {
                ExportFormat.WAV -> (e - s) * info.frameBytes + 44
                ExportFormat.M4A -> (seconds * 160_000 / 8).toLong()
            }
            Text(
                when (format) {
                    ExportFormat.WAV -> "Verlustfrei, volle Qualität · ca. ${fmtSize(sizeBytes)}"
                    ExportFormat.M4A -> "AAC 160 kbit/s · klein, spielt fast überall · ca. ${fmtSize(sizeBytes)}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextLo,
            )
            Spacer(Modifier.height(20.dp))
            if (busy) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = WaveBlue,
                    trackColor = Panel2,
                )
                Spacer(Modifier.height(20.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = {
                        val fmt = format
                        scope.launch { renderTo(fmt)?.let { shareFile(ctx, it, fmt.mime) } }
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                ) {
                    Icon(Icons.Rounded.Share, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Teilen")
                }
                Button(
                    onClick = {
                        when (format) {
                            ExportFormat.WAV -> saveWav.launch("$name.wav")
                            ExportFormat.M4A -> saveM4a.launch("$name.m4a")
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                ) {
                    Icon(Icons.Rounded.Save, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Speichern")
                }
            }
        }
    }
}
