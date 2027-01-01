package dk.foss.jarvis

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AssistantWindowTest {
    @Test fun assistantWindowFloatsAtTheBottomWithoutCoveringTheScreen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.RECORD_AUDIO").close()
        instrumentation.uiAutomation.executeShellCommand("am start -a android.intent.action.MAIN -c android.intent.category.HOME").use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
        }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(500)
        ActivityScenario.launch(AssistantActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            var ready = false
            val deadline = SystemClock.uptimeMillis() + 8000
            while (!ready && SystemClock.uptimeMillis() < deadline) {
                scenario.onActivity { ready = it.window.decorView.hasWindowFocus() && it.window.decorView.height > 100 }
                SystemClock.sleep(100)
            }
            assertTrue("Overlay must be visible and focused", ready)
            SystemClock.sleep(500)
            scenario.onActivity { activity ->
                val window = activity.window
                assertEquals(Gravity.BOTTOM, window.attributes.gravity and Gravity.VERTICAL_GRAVITY_MASK)
                assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, window.attributes.height)
                assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                assertTrue("Window must stay below 65% of the display", window.decorView.height < activity.resources.displayMetrics.heightPixels * .65f)
                val values = activity.obtainStyledAttributes(intArrayOf(android.R.attr.windowIsFloating, android.R.attr.windowIsTranslucent))
                try { assertTrue(values.getBoolean(0, false)); assertTrue(values.getBoolean(1, false)) } finally { values.recycle() }
            }
            // Exercise the real floating window growing after its first compact measurement.
            var compactHeight = 0
            scenario.onActivity { activity ->
                val vm = androidx.lifecycle.ViewModelProvider(activity)[dk.foss.jarvis.ui.ConversationViewModel::class.java]
                vm.error.value = null
                vm.hint.value = null
                compactHeight = activity.window.decorView.height
                vm.reply.value = "A sample assistant answer.\n".repeat(60)
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(300)
            scenario.onActivity { activity ->
                assertTrue("Window grows for answers", activity.window.decorView.height > compactHeight)
                assertTrue("Expanded window stays bounded", activity.window.decorView.height < activity.resources.displayMetrics.heightPixels * .65f)
                val vm = androidx.lifecycle.ViewModelProvider(activity)[dk.foss.jarvis.ui.ConversationViewModel::class.java]
                vm.reply.value = ""
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(300)
            val screenshot = instrumentation.uiAutomation.takeScreenshot()
            File(context.getExternalFilesDir(null), "assistant-overlay.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
            screenshot.recycle()
        }
    }
}
