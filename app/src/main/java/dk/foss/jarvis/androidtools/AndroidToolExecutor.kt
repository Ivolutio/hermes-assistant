package dk.foss.jarvis.androidtools

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.provider.AlarmClock
import android.media.AudioManager
import android.view.KeyEvent
import kotlin.math.roundToInt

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
        is ClockCommand.Media, is ClockCommand.Volume, is ClockCommand.OpenApp -> error("Requires local resolution")
        ClockCommand.Open -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
    }

    fun dispatch(activity: Activity, command: ClockCommand): AndroidToolResult {
        if (activity.isFinishing || activity.isDestroyed ||
            activity.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) {
            return AndroidToolResult("denied", "Unlock the phone and keep Hermes open")
        }
        return try {
            when (command) {
                is ClockCommand.OpenApp -> {
                    val pkg = command.packageName
                    if (AndroidLaunchableApps.scan(activity).none { it.package_name == pkg })
                        return AndroidToolResult("denied", "App is outside the launcher catalog")
                    val launch = activity.packageManager.getLaunchIntentForPackage(pkg)
                    if (launch?.component?.packageName != pkg)
                        return AndroidToolResult("failed", "App is no longer available")
                    activity.startActivity(launch)
                    return AndroidToolResult("dispatched", "Requested app opening")
                }
                is ClockCommand.Media -> {
                    val audio = activity.getSystemService(AudioManager::class.java)
                    val key = when (command.action) {
                        MediaAction.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
                        MediaAction.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
                        MediaAction.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                        MediaAction.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                        MediaAction.STOP -> KeyEvent.KEYCODE_MEDIA_STOP
                    }
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                    return AndroidToolResult("dispatched", "Sent media command")
                }
                is ClockCommand.Volume -> {
                    val audio = activity.getSystemService(AudioManager::class.java)
                    val stream = AudioManager.STREAM_MUSIC
                    val level = (audio.getStreamMaxVolume(stream) * command.percent / 100.0).roundToInt()
                    audio.setStreamVolume(stream, level, 0)
                    return AndroidToolResult("dispatched", "Requested media volume change")
                }
                else -> activity.startActivity(intent(command))
            }
            AndroidToolResult("dispatched", "Request handed to the clock app; actual timer/alarm state is not verified")
        } catch (_: android.content.ActivityNotFoundException) {
            AndroidToolResult("failed", "No compatible app installed")
        } catch (_: SecurityException) {
            AndroidToolResult("failed", "Android refused the request")
        }
    }
}
