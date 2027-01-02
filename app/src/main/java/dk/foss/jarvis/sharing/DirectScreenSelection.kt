package dk.foss.jarvis.sharing

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
    var submitted by remember(image) { mutableStateOf(false) }
    var highlight by remember(image) { mutableStateOf<CropBounds?>(null) }
    val ink = remember(image) { mutableStateListOf<Offset>() }
    var drawing by remember(image) { mutableStateOf(false) }
    val conversion = remember(image) { Animatable(0f) }
    var wasBusy by remember(image) { mutableStateOf(false) }
    val select by rememberUpdatedState(onSelection)
    val accent = MaterialTheme.colorScheme.primary

    // The ink stays freehand until release. Show its conversion before the automatic send.
    LaunchedEffect(highlight, image) {
        val bounds = highlight ?: return@LaunchedEffect
        conversion.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
        withFrameNanos { }
        select(bounds)
    }
    LaunchedEffect(busy, image) {
        if (busy) wasBusy = true
        else if (wasBusy) {
            // Retry only after a failed preparation. Do not clear the rectangle on busy=true.
            wasBusy = false
            submitted = false
            highlight = null
            ink.clear()
            drawing = false
            conversion.snapTo(0f)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.align(Alignment.Center).aspectRatio(image.width.toFloat() / image.height)) {
            Image(remember(image) { image.asImageBitmap() }, null, Modifier.matchParentSize(),
                contentScale = ContentScale.Fit)
            Canvas(Modifier.matchParentSize().testTag("direct_selection_canvas")
                .semantics {
                    stateDescription = when {
                        drawing -> "Drawing freehand"
                        highlight != null -> "Converting to rectangle"
                        else -> "Ready to draw"
                    }
                }
                .pointerInput(image, busy) {
                    if (busy) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (submitted) return@awaitEachGesture
                        val stroke = StrokeBounds.start(size.width, size.height,
                            down.position.x, down.position.y) ?: return@awaitEachGesture
                        ink.clear()
                        ink.add(down.position)
                        drawing = true
                        down.consume()
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val point = event.changes.singleOrNull() ?: break
                                if (point.id != down.id || point.isConsumed || submitted) break
                                fun addPoint(position: Offset) {
                                    stroke.include(position.x, position.y)
                                    val clipped = Offset(position.x.coerceIn(0f, size.width.toFloat()),
                                        position.y.coerceIn(0f, size.height.toFloat()))
                                    if (ink.lastOrNull()?.let { (it - clipped).getDistance() >= 1f } != false) ink.add(clipped)
                                }
                                point.historical.forEach { addPoint(it.position) }
                                addPoint(point.position)
                                val bounds = stroke.selection(image.width, image.height, viewConfiguration.touchSlop)
                                point.consume()
                                if (!point.pressed) {
                                    drawing = false
                                    if (bounds != null) {
                                        submitted = true
                                        highlight = bounds
                                    }
                                    break
                                }
                            }
                        } finally {
                            drawing = false
                            if (!submitted) { highlight = null; ink.clear() }
                        }
                    }
                }) {
                if (ink.isNotEmpty()) {
                    val opacity = 1f - conversion.value
                    val path = Path().apply {
                        moveTo(ink.first().x, ink.first().y)
                        ink.drop(1).forEach { lineTo(it.x, it.y) }
                    }
                    if (ink.size == 1) drawCircle(Color.White, 2.dp.toPx(), ink.first())
                    else {
                        drawPath(path, Color.Black.copy(alpha = .35f * opacity),
                            style = Stroke(8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        drawPath(path, Color.White.copy(alpha = opacity),
                            style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        drawPath(path, accent.copy(alpha = opacity),
                            style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                highlight?.let { bounds ->
                    val sx = size.width / image.width
                    val sy = size.height / image.height
                    val origin = Offset(bounds.left * sx, bounds.top * sy)
                    val extent = Size(bounds.width * sx, bounds.height * sy)
                    val opacity = conversion.value
                    val corners = CornerRadius(10.dp.toPx())
                    drawRoundRect(accent.copy(alpha = .16f * opacity), origin, extent, corners)
                    drawRoundRect(Color.White.copy(alpha = opacity), origin, extent, corners, style = Stroke(4.dp.toPx()))
                    drawRoundRect(accent.copy(alpha = opacity), origin, extent, corners, style = Stroke(2.dp.toPx()))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                if (!busy && !submitted) {
                    submitted = true
                    onWholeScreen()
                }
            }, enabled = !busy && !submitted,
                modifier = Modifier.background(Color.Black.copy(alpha = .55f), CircleShape)
                    .semantics { contentDescription = "Send whole screen" }) {
                Canvas(Modifier.size(22.dp, 16.dp)) {
                    drawRect(Color.White, style = Stroke(2.dp.toPx()))
                }
            }
            IconButton(onClick = onCancel,
                modifier = Modifier.background(Color.Black.copy(alpha = .55f), CircleShape)
                    .semantics { contentDescription = "Close screen selection" }) {
                Canvas(Modifier.size(16.dp)) {
                    drawLine(Color.White, Offset.Zero, Offset(size.width, size.height), 2.dp.toPx())
                    drawLine(Color.White, Offset(size.width, 0f), Offset(0f, size.height), 2.dp.toPx())
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter)) { content() }
    }
}
