package dk.foss.jarvis

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dk.foss.jarvis.sharing.CropBounds
import dk.foss.jarvis.sharing.DirectScreenSelection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DirectScreenSelectionTest {
    @get:Rule val ui = createComposeRule()
    private val image = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
    private val busy = mutableStateOf(false)
    private val selections = mutableListOf<CropBounds>()
    private var whole = 0

    private fun show() {
        ui.setContent {
            Box(Modifier.size(240.dp)) {
                DirectScreenSelection(image, busy.value, { selections.add(it) }, { whole++ }, {}) {}
            }
        }
    }

    @Test fun releaseSubmitsClosedStrokeOnceWithoutPreview() {
        show()
        val canvas = ui.onNodeWithTag("direct_selection_canvas")
        canvas.performTouchInput { click(center) }
        ui.runOnIdle { assertEquals(0, selections.size) }
        canvas.performTouchInput {
            down(center)
            moveTo(Offset(width * 0.75f, height * 0.25f))
            moveTo(Offset(width * 0.25f, height * 0.75f))
            moveTo(center)
            up()
        }
        canvas.performTouchInput { swipeLeft() }
        ui.onNodeWithContentDescription("Send whole screen").assertIsNotEnabled()
        ui.onAllNodes(isDialog()).assertCountEquals(0)
        ui.onNodeWithText("Preview crop").assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(listOf(CropBounds(38, 13, 162, 87)), selections)
            assertEquals(0, whole)
        }
    }

    @Test fun wholeScreenButtonLatchesUntilBusyClears() {
        show()
        val button = ui.onNodeWithContentDescription("Send whole screen")
        button.performTouchInput { click(); click() }
        ui.runOnIdle {
            assertEquals(1, whole)
            assertEquals(0, selections.size)
            busy.value = true
        }
        button.assertIsNotEnabled()
        ui.runOnIdle { busy.value = false }
        button.performClick()
        ui.runOnIdle { assertEquals(2, whole) }
    }
}
