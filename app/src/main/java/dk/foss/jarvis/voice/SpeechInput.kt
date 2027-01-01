package dk.foss.jarvis.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Speech recognition via Android's [SpeechRecognizer]. On API 31+ the
 * on-device recognizer is preferred when the device provides one
 * ([SpeechRecognizer.isOnDeviceRecognitionAvailable]); audio then never
 * leaves the phone while that recognizer is in use. Unsupported/unavailable
 * local languages fall back to the system recognizer. Otherwise this falls back to the normal system
 * recognizer, which MAY route audio through the platform provider's network
 * service (typically Google) and is not guaranteed to be local.
 *
 * A single recognizer instance is reused across turns (create/destroy churn
 * makes the recognition service drop its binding → ERROR_SERVER_DISCONNECTED).
 * Main thread only.
 */
class SpeechInput(private val context: Context) : VoiceRecognizer {

    private var recognizer: SpeechRecognizer? = null
    private val requests = RecognitionRequests()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var useSystemRecognizer = false
    private var usingOnDevice = false

    override fun isAvailable(): Boolean = runCatching {
        SpeechRecognizer.isRecognitionAvailable(context)
    }.getOrDefault(false)

    /** Bind the recognition service ahead of time so the first listen isn't cold. */
    override fun prewarm() {
        if (recognizer == null) runCatching { createRecognizer() }
    }

    private fun recognitionListener(token: Any, languageTag: String?, listener: VoiceRecognizer.Listener) = object : RecognitionListener {
        private val active: VoiceRecognizer.Listener?
            get() = listener.takeIf { requests.owns(token) }
        override fun onReadyForSpeech(params: Bundle?) { active?.onReady() }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() { active?.onEnd() }

        override fun onError(error: Int) {
            if (!requests.finish(token)) return
            if (usingOnDevice && (error == 12 || error == 13)) {
                // Availability of the engine does not imply support for its current language.
                // Invalidate this engine before destroying it: late callbacks must be ignored.
                useSystemRecognizer = true
                discardRecognizer()
                val retry = requests.begin(::discardRecognizer)
                mainHandler.post {
                    if (requests.finish(retry)) start(languageTag, listener)
                }
                return
            }
            if (error == ERROR_SERVER_DISCONNECTED) {
                discardRecognizer()
            }
            val transient = error == SpeechRecognizer.ERROR_AUDIO ||
                error == SpeechRecognizer.ERROR_CLIENT ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                error == ERROR_SERVER_DISCONNECTED
            listener.onError(errorText(error), transient)
        }

        override fun onResults(results: Bundle?) {
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
            if (requests.finish(token)) listener.onFinal(text)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
            if (text.isNotEmpty()) active?.onPartial(text)
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    override fun start(languageTag: String?, listener: VoiceRecognizer.Listener) {
        val token = requests.begin(::discardRecognizer)
        val sr = recognizer ?: createRecognizer() ?: run {
            requests.finish(token)
            listener.onError("Speech recognition unavailable", transient = false)
            return
        }
        runCatching {
            sr.setRecognitionListener(recognitionListener(token, languageTag, listener))
            sr.startListening(buildIntent(languageTag))
        }.onFailure {
            if (requests.finish(token)) {
                discardRecognizer()
                listener.onError(it.message ?: "Could not start recognition", transient = true)
            }
        }
    }

    override fun stop() = requests.stop(::discardRecognizer)

    override fun release() {
        stop()
        discardRecognizer()
    }

    // Destroy interrupts recognition and isolates late provider callbacks from the next engine.
    private fun discardRecognizer() {
        val old = recognizer
        recognizer = null
        runCatching { old?.destroy() }
    }

    private fun createRecognizer(): SpeechRecognizer? {
        return runCatching {
            if (!isAvailable()) return@runCatching null
            usingOnDevice = false
            val sr = (if (!useSystemRecognizer && Build.VERSION.SDK_INT >= 31 &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            ) {
                runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }
                    .getOrNull()?.also { usingOnDevice = true }
            } else null) ?: SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = sr
            sr
        }.getOrElse { throwable ->
            // OEM recognition providers can throw SecurityException,
            // IllegalStateException, or a Binder exception during creation.
            // Voice input is optional: report it through the normal listener
            // path instead of allowing a coroutine/UI crash.
            recognizer = null
            null
        }
    }

    private fun buildIntent(languageTag: String?): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (!languageTag.isNullOrEmpty()) putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
        }

    private fun errorText(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio error"
        SpeechRecognizer.ERROR_CLIENT -> "Recognition client error"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission needed"
        SpeechRecognizer.ERROR_NETWORK -> "Network error"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer is busy"
        SpeechRecognizer.ERROR_SERVER -> "Recognition server error"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard"
        10 -> "Too many requests — try again"
        11 -> "Speech service disconnected"
        12 -> "Voice language not available — enable a language for voice typing in system settings"
        13 -> "Speech language model unavailable � download it in system settings"
        14 -> "Can't verify voice-language support"
        else -> "Recognition error ($code)"
    }

    private companion object {
        const val ERROR_SERVER_DISCONNECTED = 11
    }
}
