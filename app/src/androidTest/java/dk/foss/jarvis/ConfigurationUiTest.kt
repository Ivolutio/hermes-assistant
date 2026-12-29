package dk.foss.jarvis

import android.app.Activity
import android.app.Instrumentation
import android.provider.AlarmClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.Before

class ConfigurationUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Before fun resetToolOptIn() {
        ui.runOnUiThread {
            ui.activity.getSharedPreferences("android_tools", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("enabled", false).commit()
        }
        ui.waitForIdle()
    }

    @Test fun launcherIsConfigurationOnly() {
        ui.onNodeWithText("Hermes configuration").assertIsDisplayed()
        ui.onNodeWithText("Server URL").assertExists()
        ui.onNodeWithText("API key").assertExists()
        ui.onNodeWithText("Save and test connection").assertExists()
        ui.onNodeWithText("// HISTORY").assertDoesNotExist()
        ui.onNodeWithText("NOTIFICATIONS").assertDoesNotExist()
        ui.onNodeWithText("Test 30-second timer").assertDoesNotExist()
    }

    @Test fun timerIsConfirmedAndUsesActualAndroidIntentContract() {
        Intents.init()
        try {
            Intents.intending(hasAction(AlarmClock.ACTION_SET_TIMER))
                .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, null))
            ui.onNodeWithText("Android tools").performScrollTo()
            ui.onNode(isToggleable()).performClick()
            ui.onNodeWithText("Test 30-second timer").performScrollTo().performClick()
            ui.onNodeWithText("Allow Android action?").assertIsDisplayed()
            ui.onNodeWithText("Allow once").performClick()
            ui.waitUntil(5000) { Intents.getIntents().any { it.action == AlarmClock.ACTION_SET_TIMER } }
            val intent = Intents.getIntents().first { it.action == AlarmClock.ACTION_SET_TIMER }
            assertEquals(30, intent.getIntExtra(AlarmClock.EXTRA_LENGTH, -1))
            assertTrue(intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false))
        } finally { Intents.release() }
    }

    @Test fun alarmAndClockCommandsHaveNoArbitraryIntentTargets() {
        val timer = dk.foss.jarvis.androidtools.AndroidToolExecutor.intent(dk.foss.jarvis.androidtools.ClockCommand.Alarm(7, 15, "Test"))
        assertEquals(AlarmClock.ACTION_SET_ALARM, timer.action)
        assertEquals(7, timer.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
        assertEquals(15, timer.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
        assertNull(timer.data)
        assertNull(timer.component)
        val clock = dk.foss.jarvis.androidtools.AndroidToolExecutor.intent(dk.foss.jarvis.androidtools.ClockCommand.Open)
        assertEquals(AlarmClock.ACTION_SHOW_ALARMS, clock.action)
        assertNull(clock.data)
    }
}
