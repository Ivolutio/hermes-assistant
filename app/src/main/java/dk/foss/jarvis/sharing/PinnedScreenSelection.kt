package dk.foss.jarvis.sharing

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Keep the same frozen screen and selected rectangle behind the conversation. No new send surface. */
@Composable
fun PinnedScreenSelection(image: Bitmap, bounds: CropBounds) {
    val accent = MaterialTheme.colorScheme.primary
    var shown by remember(image, bounds) { mutableStateOf(false) }
    val dim by animateFloatAsState(if (shown) .58f else 0f, tween(180), label = "selection context")
    LaunchedEffect(image, bounds) { shown = true }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("selected_screen_context")) {
        Box(Modifier.align(Alignment.Center).aspectRatio(image.width.toFloat() / image.height)) {
            Image(image.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Fit)
            Canvas(Modifier.matchParentSize()) {
                val sx = size.width / image.width
                val sy = size.height / image.height
                val l = bounds.left * sx; val t = bounds.top * sy
                val r = bounds.right * sx; val b = bounds.bottom * sy
                val shade = Color.Black.copy(alpha = dim)
                drawRect(shade, Offset.Zero, Size(size.width, t))
                drawRect(shade, Offset(0f, b), Size(size.width, (size.height - b).coerceAtLeast(0f)))
                drawRect(shade, Offset(0f, t), Size(l, b - t))
                drawRect(shade, Offset(r, t), Size((size.width - r).coerceAtLeast(0f), b - t))
                val corners = CornerRadius(10.dp.toPx())
                drawRoundRect(Color.White, Offset(l, t), Size(r - l, b - t), corners, style = Stroke(4.dp.toPx()))
                drawRoundRect(accent, Offset(l, t), Size(r - l, b - t), corners, style = Stroke(2.dp.toPx()))
            }
        }
    }
}
