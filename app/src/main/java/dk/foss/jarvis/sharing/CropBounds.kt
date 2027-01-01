package dk.foss.jarvis.sharing

import kotlin.math.*

data class CropBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

/** Image coordinates, independent of display density and letterboxing. */
fun selectionWithMargin(width: Int, height: Int, x1: Float, y1: Float, x2: Float, y2: Float, margin: Float): CropBounds {
    require(width > 0 && height > 0)
    require(listOf(x1, y1, x2, y2, margin).all { it.isFinite() })
    require(margin in 0f..0.25f)
    val l = (min(x1, x2).coerceIn(0f, 1f) * width).toInt().coerceIn(0, width - 1)
    val t = (min(y1, y2).coerceIn(0f, 1f) * height).toInt().coerceIn(0, height - 1)
    val r = ceil(max(x1, x2).coerceIn(0f, 1f) * width).toInt().coerceIn(l + 1, width)
    val b = ceil(max(y1, y2).coerceIn(0f, 1f) * height).toInt().coerceIn(t + 1, height)
    val padding = ceil(max(r - l, b - t) * margin).toInt()
    return CropBounds((l - padding).coerceAtLeast(0), (t - padding).coerceAtLeast(0),
        (r + padding).coerceAtMost(width), (b + padding).coerceAtMost(height))
}
