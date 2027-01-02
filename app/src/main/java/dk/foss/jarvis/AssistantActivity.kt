package dk.foss.jarvis

import android.app.KeyguardManager
import android.os.Bundle
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.viewmodel.compose.viewModel
import dk.foss.jarvis.androidtools.AndroidToolsHost
import dk.foss.jarvis.androidtools.AndroidToolsViewModel
import dk.foss.jarvis.ui.ConversationScreen
import dk.foss.jarvis.ui.ConversationViewModel
import dk.foss.jarvis.ui.JarvisTheme
import dk.foss.jarvis.assist.JarvisInteractionService
import dk.foss.jarvis.assist.JarvisInteractionSession
import dk.foss.jarvis.sharing.AssistantContentStore
import dk.foss.jarvis.sharing.ScreenCaptureStatus

/** Private conversation entry point launched by the voice-interaction session. */
class AssistantActivity : ComponentActivity() {
    private val invocation = mutableStateOf(0)
    private val captureResult = mutableStateOf(false)
    private var ownedContentToken = 0L
    private val main = Handler(Looper.getMainLooper())
    private var captureInProgress = false
    private var fullScreenSelection = false
    private val captureWatchdog = Runnable {
        if (captureInProgress) {
            restoreCaptureWindow()
            if (AssistantContentStore.status.value == ScreenCaptureStatus.WAITING)
                AssistantContentStore.unavailable(AssistantContentStore.token)
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        restoreCaptureWindow()
        ownedContentToken = AssistantContentStore.token
        captureResult.value = intent.getBooleanExtra(JarvisInteractionSession.EXTRA_SCREEN_RESULT, false)
        invocation.value++
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ownedContentToken = AssistantContentStore.token
        captureResult.value = intent.getBooleanExtra(JarvisInteractionSession.EXTRA_SCREEN_RESULT, false)
        // This is a bottom-anchored floating window, not a full-screen transparent activity.
        // Its bounds track the bubble, so the app underneath remains visible.
        window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.addFlags(WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
        setFinishOnTouchOutside(true)
        setVoiceInteractionActive(true)
        showOverLockScreen()
        setContent {
            val tools: AndroidToolsViewModel = viewModel()
            val voice: ConversationViewModel = viewModel()
            JarvisTheme {
                AndroidToolsHost(this@AssistantActivity, tools)
                ConversationScreen(voice, onExit = { finish() }, invocationKey = invocation.value,
                    screenCaptureResult = captureResult.value, onCaptureScreen = ::captureScreen,
                    onSelectionModeChanged = ::setSelectionMode)
            }
        }
    }

    /** Drawing needs a full-screen input surface; answers return to the compact bubble. */
    internal fun setSelectionMode(enabled: Boolean) {
        if (fullScreenSelection == enabled) return
        fullScreenSelection = enabled
        setFinishOnTouchOutside(!enabled)
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
            if (enabled) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT)
    }

    /** Hide only our translucent bubble before asking Android for the underlying screen. */
    private fun captureScreen(): Boolean {
        if (captureInProgress || isFinishing || isDestroyed ||
            getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) return false
        ownedContentToken = AssistantContentStore.begin(captureRequested = true, explicit = true)
        captureInProgress = true
        window.decorView.alpha = 0f
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        main.postDelayed({
            if (captureInProgress && !JarvisInteractionService.requestScreenshot()) {
                restoreCaptureWindow()
                AssistantContentStore.unavailable(ownedContentToken)
            }
        }, 200)
        main.postDelayed(captureWatchdog, 5000)
        return true
    }

    private fun restoreCaptureWindow() {
        main.removeCallbacks(captureWatchdog)
        captureInProgress = false
        window.decorView.alpha = 1f
        window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
    }

    internal fun setVoiceInteractionActive(active: Boolean) {
        if (active) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (isFinishing) AssistantContentStore.clear(ownedContentToken)
        setVoiceInteractionActive(false)
        super.onDestroy()
    }

    /** Only the voice conversation flow is allowed to appear over keyguard. */
    private fun showOverLockScreen() {
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        val keyguard = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
        keyguard?.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {}
            override fun onDismissCancelled() {}
            override fun onDismissError() {}
        })
    }
}
