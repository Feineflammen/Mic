package de.feineflammen.mic.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.feineflammen.mic.MainViewModel
import de.feineflammen.mic.Recording
import de.feineflammen.mic.audio.RecMode
import de.feineflammen.mic.audio.RecState
import kotlin.math.roundToInt

@Composable
fun HomeScreen(vm: MainViewModel, onOpen: (Recording) -> Unit) {
    val ctx = LocalContext.current
    val rec by vm.rec.collectAsStateWithLifecycle()
    val items by vm.recordings.collectAsStateWithLifecycle()
    val gain by vm.inputGain.collectAsStateWithLifecycle()

    var hasPerm by remember { mutableStateOf(hasMicPermission(ctx)) }
    var startAfterGrant by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasPerm = hasMicPermission(ctx)
        if (hasPerm) {
            vm.setMonitoring(true)
            if (startAfterGrant) vm.mainButton()
        } else {
            Toast.makeText(ctx, "Ohne Mikrofonzugriff geht's leider nicht", Toast.LENGTH_SHORT).show()
        }
        startAfterGrant = false
    }
    fun askPermission(thenStart: Boolean) {
        startAfterGrant = thenStart
        permLauncher.launch(neededPermissions())
    }

    // Pegelanzeige läuft nur, solange die App sichtbar ist.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, hasPerm) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME && hasPerm) vm.setMonitoring(true)
            if (e == Lifecycle.Event.ON_PAUSE) vm.setMonitoring(false)
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            vm.setMonitoring(false)
        }
    }

    var confirmDiscard by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Recording?>(null) }
    var deleteTarget by remember { mutableStateOf<Recording?>(null) }

    Scaffold(containerColor = Ink) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Mic", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                SourceBadge(rec.inputName, rec.isUsb)
            }
            Spacer(Modifier.height(16.dp))

            RecorderPanel(
                rec = rec,
                hasPerm = hasPerm,
                gain = gain,
                onGain = vm::setInputGain,
                onMain = { if (hasPerm) vm.mainButton() else askPermission(true) },
                onStop = vm::stop,
                onDiscard = { confirmDiscard = true },
                onClip = vm::resetClip,
                onPerm = { askPermission(false) },
            )

            Spacer(Modifier.height(24.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Aufnahmen", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                if (items.isNotEmpty()) Text("${items.size}", color = TextLo, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(8.dp))

            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (items.isEmpty()) item { EmptyHint() }
                items(items, key = { it.file.absolutePath }) { r ->
                    RecordingRow(
                        r = r,
                        enabled = rec.mode == RecMode.IDLE,
                        onOpen = { onOpen(r) },
                        onShare = { shareFile(ctx, r.file, "audio/wav") },
                        onRename = { renameTarget = r },
                        onDelete = { deleteTarget = r },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }

    if (confirmDiscard) {
        ConfirmDialog(
            title = "Aufnahme verwerfen?",
            text = "Die laufende Aufnahme wird gelöscht.",
            confirm = "Verwerfen",
            onDismiss = { confirmDiscard = false },
            onConfirm = { confirmDiscard = false; vm.discard() },
        )
    }
    renameTarget?.let { r ->
        RenameDialog(
            initial = r.name,
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                if (vm.rename(r, name) == null) {
                    Toast.makeText(ctx, "Name ungültig oder schon vergeben", Toast.LENGTH_SHORT).show()
                } else {
                    renameTarget = null
                }
            },
        )
    }
    deleteTarget?.let { r ->
        ConfirmDialog(
            title = "Löschen?",
            text = "„${r.name}“ wird endgültig gelöscht.",
            confirm = "Löschen",
            onDismiss = { deleteTarget = null },
            onConfirm = { deleteTarget = null; vm.delete(r.file) },
        )
    }
}

@Composable
private fun SourceBadge(name: String, usb: Boolean) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (usb) WaveBlue.copy(alpha = 0.12f) else Panel)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (usb) Icons.Rounded.Usb else Icons.Rounded.Mic,
            contentDescription = null,
            tint = if (usb) WaveBlue else TextLo,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            name,
            style = MaterialTheme.typography.labelLarge,
            color = if (usb) WaveBlue else TextLo,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 200.dp),
        )
    }
}

@Composable
private fun RecorderPanel(
    rec: RecState,
    hasPerm: Boolean,
    gain: Float,
    onGain: (Float) -> Unit,
    onMain: () -> Unit,
    onStop: () -> Unit,
    onDiscard: () -> Unit,
    onClip: () -> Unit,
    onPerm: () -> Unit,
) {
    val recording = rec.mode == RecMode.RECORDING
    val paused = rec.mode == RecMode.PAUSED
    val blink = rememberInfiniteTransition(label = "blink")
    val blinkAlpha by blink.animateFloat(
        initialValue = 1f, targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "blinkAlpha",
    )

    Surface(shape = RoundedCornerShape(28.dp), color = Panel, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(rec.mode)
                Spacer(Modifier.weight(1f))
                if (rec.sampleRate > 0) {
                    Text(
                        "${fmtRate(rec.sampleRate)} kHz · Mono · 16 bit",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextLo,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                fmtTime(rec.elapsedMs),
                fontSize = 54.sp,
                fontWeight = FontWeight.Light,
                style = TextStyle(fontFeatureSettings = "tnum"),
                color = when {
                    recording -> TextHi
                    paused -> TextHi.copy(alpha = blinkAlpha)
                    else -> TextLo
                },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(8.dp))

            if (!hasPerm) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Panel2)
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Für Aufnahme und Pegelanzeige braucht die App Zugriff aufs Mikrofon.", color = TextLo, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = onPerm) { Text("Mikrofon erlauben") }
                }
            } else {
                LiveWave(
                    rec.wave, rec.active, recording,
                    Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                )
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.Top) {
                    LevelMeter(rec.meterDb, rec.holdDb, Modifier.weight(1f))
                    Spacer(Modifier.width(10.dp))
                    ClipLed(rec.clip, onClip)
                }
                rec.error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = ClipRed, style = MaterialTheme.typography.bodySmall)
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Eingang", style = MaterialTheme.typography.labelLarge, color = TextLo, modifier = Modifier.width(64.dp))
                Slider(
                    value = gain,
                    onValueChange = { onGain(it.roundToInt().toFloat()) },
                    valueRange = 0f..24f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = TextHi,
                        activeTrackColor = WaveBlue,
                        inactiveTrackColor = Panel2,
                    ),
                )
                Text(
                    "+${gain.roundToInt()} dB",
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(56.dp),
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SideButton(Icons.Rounded.Delete, "Verwerfen", rec.mode != RecMode.IDLE, onDiscard)
                MainRecButton(rec.mode, onMain)
                SideButton(Icons.Rounded.Check, "Speichern", rec.mode != RecMode.IDLE, onStop)
            }
        }
    }
}

@Composable
private fun StatusPill(mode: RecMode) {
    val (label, color) = when (mode) {
        RecMode.IDLE -> "Bereit" to Mint
        RecMode.RECORDING -> "Aufnahme" to Coral
        RecMode.PAUSED -> "Pausiert" to Amber
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun MainRecButton(mode: RecMode, onClick: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val ring by pulse.animateFloat(
        initialValue = 1f, targetValue = 1.22f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "ring",
    )
    val inner by animateDpAsState(if (mode == RecMode.IDLE) 66.dp else 74.dp, label = "inner")
    Box(Modifier.size(108.dp), contentAlignment = Alignment.Center) {
        if (mode == RecMode.RECORDING) {
            Box(
                Modifier
                    .size(86.dp)
                    .graphicsLayer { scaleX = ring; scaleY = ring }
                    .clip(CircleShape)
                    .background(Coral.copy(alpha = 0.18f))
            )
        }
        Box(
            Modifier
                .size(86.dp)
                .border(3.dp, if (mode == RecMode.IDLE) TextHi else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(inner)
                    .clip(CircleShape)
                    .background(Coral)
                    .clickable(onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                when (mode) {
                    RecMode.IDLE -> {}
                    RecMode.RECORDING -> Icon(Icons.Rounded.Pause, "Pause", tint = Color.White, modifier = Modifier.size(38.dp))
                    RecMode.PAUSED -> Icon(Icons.Rounded.FiberManualRecord, "Weiter", tint = Color.White, modifier = Modifier.size(30.dp))
                }
            }
        }
    }
}

@Composable
private fun SideButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val a by animateFloatAsState(if (enabled) 1f else 0.3f, label = "side")
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.alpha(a)) {
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Panel2)
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = TextHi)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = TextLo)
    }
}

@Composable
private fun RecordingRow(
    r: Recording,
    enabled: Boolean,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Panel)
            .clickable(enabled = enabled, onClick = onOpen)
            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Panel2),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.GraphicEq, null, tint = WaveBlue)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                r.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${fmtDate(r.modified)} · ${fmtTime(r.durationMs, false)} · ${fmtSize(r.sizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = TextLo,
                maxLines = 1,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Mehr", tint = TextLo) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Teilen (WAV)") },
                    leadingIcon = { Icon(Icons.Rounded.Share, null) },
                    onClick = { menu = false; onShare() },
                )
                DropdownMenuItem(
                    text = { Text("Umbenennen") },
                    leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                    onClick = { menu = false; onRename() },
                )
                DropdownMenuItem(
                    text = { Text("Löschen", color = Coral) },
                    leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = Coral) },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}

@Composable
private fun EmptyHint() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.GraphicEq, null, tint = Line, modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(10.dp))
        Text("Noch keine Aufnahmen", style = MaterialTheme.typography.titleSmall)
        Text("Tippe auf den roten Knopf.", color = TextLo, style = MaterialTheme.typography.bodyMedium)
    }
}
