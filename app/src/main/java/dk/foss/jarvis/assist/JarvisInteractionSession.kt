package dk.foss.jarvis.assist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.util.Log
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import dk.foss.jarvis.sharing.AssistantContentStore
import dk.foss.jarvis.AssistantActivity

/**
 * Invoked when the user triggers the assistant (assist gesture / long-press
 * power). We don't render our own session window — we launch the private
 * conversation activity through the assistant API.
 */
class JarvisInteractionSession(context: Context) : VoiceInteractionSession(context) {
    private val main = Handler(Looper.getMainLooper())
    private var captureToken = 0L
    private var launchPending = false
    private val launch = Runnable { launchAssistant() }

    override fun onCreate() {
        super.onCreate()
        // No session window → no flashing overlay.
        runCatching { setUiEnabled(false) }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        main.removeCallbacks(launch)
        captureToken = AssistantContentStore.begin()
        launchPending = true
        // Let Android supply the ORIGINAL screen before opening our overlay.
        if (showFlags and SHOW_WITH_SCREENSHOT != 0) main.postDelayed(launch, 600)
        else launchAssistant()
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        super.onHandleScreenshot(screenshot)
        AssistantContentStore.screenshot(captureToken, screenshot)
        if (launchPending) { main.removeCallbacks(launch); launchAssistant() }
    }

    private fun launchAssistant() {
        if (!launchPending) return
        launchPending = false
        Log.d(TAG, "Launching AssistantActivity")
        val intent = Intent(context, AssistantActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        // startAssistantActivity() is the assistant-sanctioned launch; it is exempt
        // from background-activity-launch limits (plain context.startActivity is not,
        // which is why the app didn't come forward — only the overlay flashed).
        try {
            startAssistantActivity(intent)
            Log.d(TAG, "startAssistantActivity dispatched")
        } catch (e: Exception) {
            Log.e(TAG, "startAssistantActivity failed", e)
        }
        hide()
    }

    override fun onDestroy() {
        main.removeCallbacks(launch)
        launchPending = false
        super.onDestroy()
    }

    private companion object {
        const val TAG = "JarvisAssist"
    }
}
