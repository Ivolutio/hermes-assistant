package dk.foss.jarvis.sharing

import org.junit.Assert.*
import org.junit.Test

class StrokeBoundsTest {
    @Test fun closedLoopKeepsAllFourExtrema() {
        val stroke = StrokeBounds.start(100, 100, 50f, 25f)!!
        stroke.include(75f, 50f)
        stroke.include(50f, 75f)
        stroke.include(25f, 50f)
        stroke.include(50f, 25f)
        assertEquals(CropBounds(38, 38, 162, 162), stroke.selection(200, 200, 8f))
    }

    @Test fun reverseHorizontalPathUsesViewportScaleAndMargin() {
        val stroke = StrokeBounds.start(100, 50, 75f, 25f)!!
        stroke.include(25f, 25f)
        assertEquals(CropBounds(38, 38, 162, 63), stroke.selection(200, 100, 8f))
    }

    @Test fun rejectsOutsideStartAndClipsExcursions() {
        assertNull(StrokeBounds.start(100, 50, 50f, -1f))
        val stroke = StrokeBounds.start(100, 50, 50f, 25f)!!
        stroke.include(-100f, 200f)
        assertEquals(CropBounds(0, 38, 112, 100), stroke.selection(200, 100, 8f))
    }

    @Test fun tinyGestureIsIgnoredEvenOnLargeScreenshot() {
        val stroke = StrokeBounds.start(100, 50, 50f, 25f)!!
        stroke.include(53f, 28f)
        assertNull(stroke.selection(2000, 1000, 8f))
    }
}
