package de.feineflammen.mic.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

// ---- Formatierung ---------------------------------------------------------------------------

fun fmtTime(ms: Long, tenths: Boolean = true): String {
    val t = max(0L, ms)
    val totalS = t / 1000
    val h = totalS / 3600
    val m = (totalS / 60) % 60
    val s = totalS % 60
    val base = if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.ROOT, "%02d:%02d", m, s)
    return if (tenths) "$base.${(t % 1000) / 100}" else base
}

fun fmtSize(bytes: Long): String =
    if (bytes < 1024 * 1024) "${max(1L, bytes / 1024)} KB"
    else String.format(Locale.GERMANY, "%.1f MB", bytes / 1048576.0)

fun fmtDate(ms: Long): String = SimpleDateFormat("dd.MM.yy, HH:mm", Locale.GERMANY).format(Date(ms))

fun fmtDb(db: Float): String = String.format(Locale.GERMANY, "%+.1f", db)

fun fmtRate(rate: Int): String {
    val k = rate / 1000f
    return if (rate % 1000 == 0) "${rate / 1000}" else String.format(Locale.GERMANY, "%.1f", k)
}

// ---- System ---------------------------------------------------------------------------------

fun hasMicPermission(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

fun neededPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
    else arrayOf(Manifest.permission.RECORD_AUDIO)

fun shareFile(ctx: Context, file: File, mime: String) {
    try {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, file.name))
    } catch (e: Exception) {
        Toast.makeText(ctx, "Teilen nicht möglich", Toast.LENGTH_SHORT).show()
    }
}

// ---- Pegel ----------------------------------------------------------------------------------

fun dbFrac(db: Float) = ((db + 60f) / 60f).coerceIn(0f, 1f)

@Composable
fun LevelMeter(db: Float, holdDb: Float, modifier: Modifier = Modifier) {
    Column(modifier) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
        ) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(Panel2, cornerRadius = r)
            val f = dbFrac(db)
            if (f > 0f) {
                val brush = Brush.horizontalGradient(
                    0f to Mint, 0.72f to Mint, 0.86f to Amber, 0.97f to ClipRed,
                    startX = 0f, endX = size.width,
                )
                clipRect(right = size.width * f) {
                    drawRoundRect(brush, cornerRadius = r)
                }
            }
            if (holdDb > -59f) {
                val hx = (size.width * dbFrac(holdDb)).coerceIn(1f, size.width - 1f)
                drawLine(TextHi, Offset(hx, 0f), Offset(hx, size.height), 2.dp.toPx())
            }
        }
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(16.dp)
        ) {
            val w = maxWidth
            listOf(-48, -36, -24, -12, -6, 0).forEach { t ->
                Text(
                    "$t",
                    fontSize = 9.sp,
                    color = TextLo,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .offset(x = w * dbFrac(t.toFloat()) - 10.dp, y = 3.dp)
                        .width(20.dp),
                )
            }
        }
    }
}

@Composable
fun ClipLed(clip: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (clip) ClipRed else Panel2, label = "clip")
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            "CLIP",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            color = if (clip) Color.White else TextLo,
        )
    }
}

@Composable
fun LiveWave(wave: FloatArray, active: Boolean, recording: Boolean, modifier: Modifier = Modifier) {
    val color = when {
        recording -> Coral
        active -> WaveBlue.copy(alpha = 0.75f)
        else -> WaveBlue.copy(alpha = 0.2f)
    }
    Canvas(modifier) {
        val n = 160
        val step = size.width / n
        val bw = max(1f, step * 0.55f)
        val mid = size.height / 2
        drawLine(Line, Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx())
        val offset = n - wave.size
        for (i in wave.indices) {
            val v = wave[i]
            if (v <= 0.02f) continue
            val x = (i + offset) * step + step / 2
            val h = max(bw, v * size.height)
            drawLine(color, Offset(x, mid - h / 2), Offset(x, mid + h / 2), strokeWidth = bw, cap = StrokeCap.Round)
        }
    }
}

// ---- Dialoge --------------------------------------------------------------------------------

@Composable
fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val fr = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel2,
        title = { Text("Umbenennen") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(fr),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text.text) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
    LaunchedEffect(Unit) {
        delay(200)
        runCatching { fr.requestFocus() }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel2,
        title = { Text(title) },
        text = { Text(text, color = TextLo) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirm, color = Coral, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}
