package dk.foss.jarvis.sharing

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/** Local preview only. Nothing leaves the phone before either explicit ask action. */
@Composable
fun ShareWorkspace(content: SharedContent, onDismiss: () -> Unit, onAsk: (String, String, String?, Boolean) -> Unit) {
    var question by remember { mutableStateOf("") }
    var start by remember { mutableStateOf(Offset.Zero) }
    var end by remember { mutableStateOf(Offset(1f, 1f)) }
    var margin by remember { mutableStateOf(.12f) }
    var preview by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val image = content.image
    val bounds = image?.let { selectionWithMargin(it.width, it.height, start.x, start.y, end.x, end.y, margin) }
    val cropped = remember(preview, bounds) {
        if (preview && image != null && bounds != null) Bitmap.createBitmap(image, bounds.left, bounds.top, bounds.width, bounds.height) else null
    }
    // createBitmap may return the input for a full-image crop. The source remains owned by the draft.
    DisposableEffect(cropped) { onDispose { if (cropped !== image) cropped?.recycle() } }
    fun ask(voice: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val selection = if (image != null && bounds != null)
                    Bitmap.createBitmap(image, bounds.left, bounds.top, bounds.width, bounds.height) else null
                val encoded = try { imageDataUrl(selection) } finally { if (selection !== image) selection?.recycle() }
                onAsk(question.trim(), content.text, encoded, voice)
            } catch (_: Exception) { error = "Unable to prepare the image. Try a smaller selection."; busy = false }
        }
    }
    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("share_workspace"), color = Color(0xFF131518), contentColor = Color.White) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Share with Hermes", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") }
                }
                if (image != null) {
                    Text(if (preview) "This is the image Hermes will receive." else "Drag around anything. The highlighted area includes extra context.",
                        style = MaterialTheme.typography.bodyMedium)
                    Box(Modifier.fillMaxWidth().weight(1f).testTag("screen_selection")) {
                        val display = if (preview) cropped ?: image else image
                        Image(display.asImageBitmap(), "Shared image preview", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        if (!preview) {
                            Canvas(Modifier.fillMaxSize().pointerInput(image, preview) {
                                val scale = minOf(size.width.toFloat() / image.width, size.height.toFloat() / image.height)
                                val w = image.width * scale; val h = image.height * scale
                                val left = (size.width - w) / 2f; val top = (size.height - h) / 2f
                                fun point(p: Offset) = Offset(((p.x - left) / w).coerceIn(0f, 1f), ((p.y - top) / h).coerceIn(0f, 1f))
                                detectDragGestures(onDragStart = { start = point(it); end = start }, onDrag = { change, _ ->
                                    change.consume(); end = point(change.position)
                                })
                            }) {
                                val scale = minOf(size.width / image.width, size.height / image.height)
                                val w = image.width * scale; val h = image.height * scale
                                val x = (size.width - w) / 2f; val y = (size.height - h) / 2f
                                val b = selectionWithMargin(image.width, image.height, start.x, start.y, end.x, end.y, margin)
                                val l = x + b.left * scale; val t = y + b.top * scale
                                val r = x + b.right * scale; val bottom = y + b.bottom * scale
                                drawRect(Color.Black.copy(alpha = .55f), Offset(x, y), androidx.compose.ui.geometry.Size(w, (t - y).coerceAtLeast(0f)))
                                drawRect(Color.Black.copy(alpha = .55f), Offset(x, bottom), androidx.compose.ui.geometry.Size(w, (y + h - bottom).coerceAtLeast(0f)))
                                drawRect(Color.Black.copy(alpha = .55f), Offset(x, t), androidx.compose.ui.geometry.Size((l - x).coerceAtLeast(0f), bottom - t))
                                drawRect(Color.Black.copy(alpha = .55f), Offset(r, t), androidx.compose.ui.geometry.Size((x + w - r).coerceAtLeast(0f), bottom - t))
                                drawRect(Color(0xFF99B5FF), Offset(l, t), androidx.compose.ui.geometry.Size(r - l, bottom - t), style = Stroke(2.dp.toPx()))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Context margin: ${(margin * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
                        TextButton(onClick = { preview = !preview }, enabled = !busy) { Text(if (preview) "Edit selection" else "Preview crop") }
                    }
                    if (!preview) Slider(value = margin, onValueChange = { margin = it }, valueRange = 0f..0.25f, enabled = !busy)
                } else {
                    Text(content.text, Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).testTag("shared_text_preview"))
                }
                if (content.text.isNotBlank() && image != null) Text(content.text.take(160), maxLines = 2, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(question, { question = it.take(2000) }, Modifier.fillMaxWidth().testTag("share_question"),
                    label = { Text("What would you like to know?") }, placeholder = { Text("Explain this, translate it, or ask a question") }, maxLines = 3, enabled = !busy)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { ask(true) }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Ask by voice") }
                    Button(onClick = { ask(false) }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Send to Hermes") }
                }
            }
        }
    }
}
