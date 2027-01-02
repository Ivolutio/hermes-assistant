package dk.foss.jarvis.assist

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.voice.VoiceInteractionSession
import android.util.Log
import dk.foss.jarvis.AssistantActivity
import dk.foss.jarvis.sharing.AssistantContentStore

class JarvisInteractionSession(context: Context) : VoiceInteractionSession(context) {
    private val main = Handler(Looper.getMainLooper())
    private var explicit = false
    private val lifecycle = object : ScreenshotLifecycle<Bitmap>() {
        override fun publish(token: Long, image: Bitmap?) {
            if (image == null) AssistantContentStore.unavailable(token)
            else AssistantContentStore.screenshot(token, image)
        }

        override fun launch(token: Long) {
            main.removeCallbacksAndMessages(null)
            if (AssistantContentStore.token != token) return
            val intent = Intent(context, AssistantActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(EXTRA_SCREEN_RESULT, explicit)
            }
            try {
                startAssistantActivity(intent)
            } catch (_: RuntimeException) {

                hide()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        setUiEnabled(false)
    }

    private var generation = JarvisInteractionService.requestGeneration

    private fun syncRequestBoundary() {
        val current = JarvisInteractionService.requestGeneration
        if (generation != current) {
            lifecycle.reset()
            main.removeCallbacksAndMessages(null)
            generation = current
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        syncRequestBoundary()
        main.removeCallbacksAndMessages(null)
        explicit = args?.getBoolean(JarvisInteractionService.EXTRA_SCREEN_REQUEST) == true
        Log.d("JarvisAssist", "showFlags=$showFlags explicit=$explicit userDisabledShowContext=$userDisabledShowContext")
        val requested = explicit || (showFlags and SHOW_WITH_SCREENSHOT != 0)
        val token = AssistantContentStore.begin(captureRequested = requested, explicit = explicit)
        if (requested) main.postDelayed({ lifecycle.timeout(token) }, 1500)
        lifecycle.show(token, requested, SystemClock.uptimeMillis())
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        super.onHandleScreenshot(screenshot)
        syncRequestBoundary()
        Log.d("JarvisAssist", "bitmapNull=${screenshot == null} width=${screenshot?.width} height=${screenshot?.height}")
        lifecycle.screenshot(screenshot, SystemClock.uptimeMillis())
        main.removeCallbacks(expireEarly)
        main.postDelayed(expireEarly, 1500)
    }

    private val expireEarly = Runnable { lifecycle.discardEarly() }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        lifecycle.reset()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SCREEN_RESULT = "dk.foss.jarvis.extra.SCREEN_RESULT"
    }
}
