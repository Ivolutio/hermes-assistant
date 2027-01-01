package dk.foss.jarvis.voice

import org.junit.Assert.*
import org.junit.Test

class RecognitionRequestsTest {
    @Test fun idleStopsAndCompletedTurnsNeverInterrupt() {
        val requests = RecognitionRequests()
        val unexpected = { error("Interrupted idle recognizer") }
        requests.stop(unexpected)
        repeat(2) {
            val token = requests.begin(unexpected)
            assertTrue(requests.finish(token))
            assertFalse(requests.finish(token))
            requests.stop(unexpected)
        }
    }

    @Test fun replacementInvalidatesOldCallbacksBeforeInterrupting() {
        val requests = RecognitionRequests()
        val old = requests.begin { error("Unexpected interruption") }
        var interruptions = 0
        val replacement = requests.begin {
            interruptions++
            assertFalse(requests.owns(old))
        }
        assertFalse(requests.finish(old))
        assertTrue(requests.owns(replacement))
        requests.stop { interruptions++ }
        requests.stop { interruptions++ }
        assertFalse(requests.finish(replacement))
        assertEquals(2, interruptions)
    }
}
