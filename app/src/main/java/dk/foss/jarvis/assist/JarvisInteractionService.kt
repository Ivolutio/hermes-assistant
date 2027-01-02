package dk.foss.jarvis.assist

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession

class JarvisInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        active = this
    }

    override fun onShutdown() {
        if (active === this) active = null
        super.onShutdown()
    }

    override fun onDestroy() {
        if (active === this) active = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SCREEN_REQUEST = "dk.foss.jarvis.extra.SCREEN_REQUEST"
        @Volatile private var active: JarvisInteractionService? = null

        internal var requestGeneration = 0L
            private set

        // Called by AssistantActivity on the main looper.
        fun requestScreenshot(): Boolean {
            val service = active ?: return false
            return try {
                requestGeneration++
                service.showSession(Bundle().apply { putBoolean(EXTRA_SCREEN_REQUEST, true) },
                    VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
                true
            } catch (_: RuntimeException) {
                false
            }
        }
    }
}

