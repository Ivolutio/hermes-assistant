package dk.foss.jarvis.sharing

/** Tracks the visible extent of a single stroke in fitted-image viewport pixels. */
internal class StrokeBounds private constructor(
    private val width: Int,
    private val height: Int,
    x: Float,
    y: Float
) {
    private var left = x
    private var right = x
    private var top = y
    private var bottom = y

    fun include(x: Float, y: Float) {
        if (!x.isFinite() || !y.isFinite()) return
        val cx = x.coerceIn(0f, width.toFloat())
        val cy = y.coerceIn(0f, height.toFloat())
        left = minOf(left, cx)
        right = maxOf(right, cx)
        top = minOf(top, cy)
        bottom = maxOf(bottom, cy)
    }

    fun selection(imageWidth: Int, imageHeight: Int, touchSlop: Float): CropBounds? {
        if (maxOf(right - left, bottom - top) <= touchSlop) return null
        return selectionWithMargin(imageWidth, imageHeight, left / width, top / height,
            right / width, bottom / height, 0.12f)
    }

    companion object {
        fun start(width: Int, height: Int, x: Float, y: Float): StrokeBounds? {
            if (width <= 0 || height <= 0 || !x.isFinite() || !y.isFinite()) return null
            if (x < 0f || x >= width || y < 0f || y >= height) return null
            return StrokeBounds(width, height, x, y)
        }
    }
}
