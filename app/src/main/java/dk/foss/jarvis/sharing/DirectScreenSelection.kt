package dk.foss.jarvis.sharing

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DirectScreenSelection(
    image: Bitmap,
    busy: Boolean,
    onSelection: (CropBounds) -> Unit,
    onWholeScreen: () -> Unit,
    onCancel: () -> Unit,
    content: @Composable () -> Unit
) {
    var submitted by remember(image, busy) { mutableStateOf(false) }
    var highlight by remember(image, busy) { mutableStateOf<CropBounds?>(null) }
    val select by rememberUpdatedState(onSelection)
    val accent = MaterialTheme.colorScheme.primary

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.align(Alignment.Center).aspectRatio(image.width.toFloat() / image.height)) {
            Image(remember(image) { image.asImageBitmap() }, null, Modifier.matchParentSize(),
                contentScale = ContentScale.Fit)
            Canvas(Modifier.matchParentSize().testTag("direct_selection_canvas")
                .pointerInput(image, busy) {
                    if (busy) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (submitted) return@awaitEachGesture
                        val stroke = StrokeBounds.start(size.width, size.height,
                            down.position.x, down.position.y) ?: return@awaitEachGesture
                        down.consume()
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val point = event.changes.singleOrNull() ?: break
                                if (point.id != down.id || point.isConsumed || submitted) break
                                point.historical.forEach { stroke.include(it.position.x, it.position.y) }
                                stroke.include(point.position.x, point.position.y)
                                val bounds = stroke.selection(image.width, image.height, viewConfiguration.touchSlop)
                                highlight = bounds
                                point.consume()
                                if (!point.pressed) {
                                    if (bounds != null) {
                                        submitted = true
                                        select(bounds)
                                    }
                                    break
                                }
                            }
                        } finally {
                            if (!submitted) highlight = null
                        }
                    }
                }) {
                highlight?.let { bounds ->
                    val sx = size.width / image.width
                    val sy = size.height / image.height
                    val origin = Offset(bounds.left * sx, bounds.top * sy)
                    val extent = Size(bounds.width * sx, bounds.height * sy)
                    drawRect(accent.copy(alpha = 0.20f), origin, extent)
                    drawRect(accent, origin, extent, style = Stroke(2.dp.toPx()))
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.80f)).padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Draw to send a selection", Modifier.weight(1f), color = Color.White)
            IconButton(onClick = {
                if (!busy && !submitted) {
                    submitted = true
                    onWholeScreen()
                }
            }, enabled = !busy && !submitted,
                modifier = Modifier.semantics { contentDescription = "Send whole screen" }) {
                Canvas(Modifier.size(22.dp, 16.dp)) {
                    drawRect(Color.White, style = Stroke(2.dp.toPx()))
                }
            }
            IconButton(onClick = onCancel,
                modifier = Modifier.semantics { contentDescription = "Close screen selection" }) {
                Canvas(Modifier.size(16.dp)) {
                    drawLine(Color.White, Offset.Zero, Offset(size.width, size.height), 2.dp.toPx())
                    drawLine(Color.White, Offset(size.width, 0f), Offset(0f, size.height), 2.dp.toPx())
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter)) { content() }
    }
}
