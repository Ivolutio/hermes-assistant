package dk.foss.jarvis

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import dk.foss.jarvis.ui.AssistantBubble
import dk.foss.jarvis.ui.ConvState
import dk.foss.jarvis.ui.JarvisTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AssistantOverlayUiTest {
    @get:Rule val ui = createComposeRule()

    @Test fun idleBubbleLeavesMostOfTheScreenVisibleAndCanClose() {
        var closed = false
        ui.setContent {
            JarvisTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    AssistantBubble(ConvState.Idle, onMic = {}, onStop = {}, onSend = {}, onExit = { closed = true })
                }
            }
        }
        ui.onNodeWithText("Ask Hermes").assertIsDisplayed()
        ui.onNodeWithText("Screen").assertDoesNotExist()
        ui.onNodeWithContentDescription("Capture screen").assertIsDisplayed()
        val bubble = ui.onNodeWithTag("assistant_bubble").getUnclippedBoundsInRoot()
        assertTrue("Idle bubble must stay compact", (bubble.bottom - bubble.top).value < 140f)
        ui.onNodeWithTag("assistant_response").assertDoesNotExist()
        ui.onNodeWithContentDescription("Close assistant").performClick()
        assertTrue(closed)
    }

    @Test fun longAnswersStayBoundedAndScrollable() {
        var height = 0
        ui.setContent {
            height = LocalConfiguration.current.screenHeightDp
            JarvisTheme {
                AssistantBubble(ConvState.Speaking, transcript = "Explain it", reply = "A long answer.\n".repeat(150),
                    onMic = {}, onStop = {}, onSend = {}, onExit = {})
            }
        }
        val response = ui.onNodeWithTag("assistant_response").getUnclippedBoundsInRoot()
        assertTrue("Answers may occupy at most 38% of the screen", (response.bottom - response.top).value <= height * .38f + 1)
        ui.onNodeWithTag("assistant_response").assert(hasScrollAction())
        ui.onNodeWithContentDescription("Stop response").assertIsDisplayed()
    }

    @Test fun typingStopsVoiceAndSendsExactlyOneTrimmedMessage() {
        var stops = 0
        val sent = mutableListOf<String>()
        ui.setContent {
            JarvisTheme { AssistantBubble(ConvState.Idle, onMic = {}, onStop = { stops++ }, onSend = { sent.add(it) }, onExit = {}) }
        }
        ui.onNodeWithContentDescription("Type a message").performClick()
        assertEquals(1, stops)
        ui.onNodeWithContentDescription("Send message").assertIsNotEnabled()
        ui.onNodeWithTag("assistant_input").performTextInput("  Hello Hermes  ")
        ui.onNodeWithContentDescription("Send message").performClick()
        assertEquals(listOf("Hello Hermes"), sent)
        ui.onNodeWithTag("assistant_input").assertDoesNotExist()
    }

    @Test fun microphoneAndErrorsRemainAccessible() {
        var taps = 0
        ui.setContent {
            JarvisTheme { AssistantBubble(ConvState.Listening, error = "Connection failed", onMic = { taps++ }, onStop = {}, onSend = {}, onExit = {}) }
        }
        ui.onNodeWithText("Connection failed").assertIsDisplayed()
        ui.onNodeWithContentDescription("Stop listening").performClick()
        assertEquals(1, taps)
    }
}
