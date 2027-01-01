package dk.foss.jarvis.voice

/** Main-thread ownership of the current recognition attempt and its callbacks. */
internal class RecognitionRequests {
    private var current: Any? = null

    fun begin(onInterrupted: () -> Unit): Any {
        stop(onInterrupted)
        return Any().also { current = it }
    }

    fun owns(token: Any) = current === token

    fun finish(token: Any): Boolean {
        if (!owns(token)) return false
        current = null
        return true
    }

    fun stop(onInterrupted: () -> Unit) {
        if (current == null) return
        current = null
        onInterrupted()
    }
}
