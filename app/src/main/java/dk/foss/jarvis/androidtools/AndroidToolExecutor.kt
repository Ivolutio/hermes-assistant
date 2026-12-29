package dk.foss.jarvis.androidtools

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.provider.AlarmClock

object AndroidToolExecutor {
    fun intent(command: ClockCommand): Intent = when (command) {
        is ClockCommand.Timer -> Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, command.seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, command.label)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        is ClockCommand.Alarm -> Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, command.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, command.minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, command.label)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        ClockCommand.Open -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
    }

    fun dispatch(activity: Activity, command: ClockCommand): AndroidToolResult {
        if (activity.isFinishing || activity.isDestroyed ||
            activity.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) {
            return AndroidToolResult("denied", "Unlock the phone and keep Hermes open")
        }
        return try {
            activity.startActivity(intent(command))
            AndroidToolResult("dispatched", "Request handed to the clock app; actual timer/alarm state is not verified")
        } catch (_: android.content.ActivityNotFoundException) {
            AndroidToolResult("failed", "No compatible clock app installed")
        } catch (_: SecurityException) {
            AndroidToolResult("failed", "Android refused the clock request")
        }
    }
}
