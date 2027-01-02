package dk.foss.jarvis

import android.graphics.Bitmap
import android.graphics.Color
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import dk.foss.jarvis.sharing.*
import dk.foss.jarvis.ui.JarvisTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.graphics.asAndroidBitmap
import java.io.File

class ShareWorkspaceTest {
    @get:Rule val ui = createComposeRule()
    @Test fun imageIsPreviewedWithMarginAndSentOnlyAfterExplicitAsk() {
        val bitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        var image: String? = null
        var question = ""
        var sent = 0
        ui.setContent { JarvisTheme { ShareWorkspace(SharedContent(image = bitmap), {}) { q, _, data, voice ->
            assertFalse(voice); image = data; question = q; sent++
        } } }
        ui.onNodeWithTag("screen_selection").assertExists()
        ui.onNodeWithText("Preview crop").performClick()
        ui.onNodeWithText("This is the image Hermes will receive.").assertIsDisplayed()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        File(context.getExternalFilesDir(null), "share-workspace-preview.png").outputStream().use {
            ui.onNodeWithTag("share_workspace").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        assertEquals(0, sent)
        ui.onNodeWithTag("share_question").performTextInput("What color is this?")
        ui.onNodeWithText("Send to Hermes").performClick()
        ui.waitUntil(5000) { sent == 1 }
        assertEquals("What color is this?", question)
        assertTrue(image!!.startsWith("data:image/jpeg;base64,"))
    }
    @Test fun textShareSupportsVoiceWithoutSendingAutomatically() {
        var spoken = false
        ui.setContent { JarvisTheme { ShareWorkspace(SharedContent(text = "A shared link: https://example.com"), {}) { _, text, image, voice ->
            assertTrue(text.contains("example.com")); assertNull(image); spoken = voice
        } } }
        assertFalse(spoken)
        ui.onNodeWithTag("shared_text_preview").assertIsDisplayed()
        ui.onNodeWithText("Ask by voice").performClick()
        ui.waitUntil(3000) { spoken }
    }
    @Test fun unsupportedRemoteImageUrisAndOversizedTextAreRefused() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val remote = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, Uri.parse("https://example.com/image.png"))
        assertTrue(runCatching { readSharedContent(context, remote) }.isFailure)
        val huge = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "A".repeat(16001))
        assertTrue(runCatching { readSharedContent(context, huge) }.isFailure)
        assertTrue(runCatching { readSharedContent(context, Intent(Intent.ACTION_VIEW)) }.isFailure)
    }
    @Test fun screenshotsAreEphemeralAndLateCallbacksCannotRestoreDiscardedContent() {
        val bitmap = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        val token = AssistantContentStore.begin()
        AssistantContentStore.screenshot(token, bitmap)
        assertNotNull(AssistantContentStore.current()?.image)
        AssistantContentStore.clear()
        AssistantContentStore.screenshot(token, bitmap)
        assertNull(AssistantContentStore.current())
    }
    @Test fun oldActivityCannotDiscardNewlySharedContent() {
        val oldOwner = AssistantContentStore.begin()
        AssistantContentStore.incoming(SharedContent(text = "A new share"))
        AssistantContentStore.clear(oldOwner)
        assertEquals("A new share", AssistantContentStore.current()?.text)
        AssistantContentStore.clear()
    }
    @Test fun lateCaptureUpdatesTimedOutRequestAndOpensReview() {
        val bitmap = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        val token = AssistantContentStore.begin(captureRequested = true, explicit = true)
        assertEquals(ScreenCaptureStatus.WAITING, AssistantContentStore.status.value)
        AssistantContentStore.unavailable(token)
        assertEquals(ScreenCaptureStatus.UNAVAILABLE, AssistantContentStore.status.value)
        AssistantContentStore.screenshot(token, bitmap)
        assertEquals(ScreenCaptureStatus.READY, AssistantContentStore.status.value)
        assertTrue(AssistantContentStore.current()!!.incoming)
        AssistantContentStore.clear(token)
    }
    @Test fun olderCaptureCannotReplaceASeparateImageShare() {
        val token = AssistantContentStore.begin(captureRequested = true, explicit = true)
        AssistantContentStore.incoming(SharedContent(text = "Keep this share"))
        AssistantContentStore.screenshot(token, Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888))
        AssistantContentStore.unavailable(token)
        assertEquals("Keep this share", AssistantContentStore.current()?.text)
        AssistantContentStore.clear()
    }
}
