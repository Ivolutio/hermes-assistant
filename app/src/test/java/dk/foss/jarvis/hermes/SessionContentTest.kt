package dk.foss.jarvis.hermes

import dk.foss.jarvis.sharing.selectionWithMargin
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SessionContentTest {
    @Test fun `current server nested assistant message and old string both decode`() {
        assertEquals("Current reply", decodeSessionTurnResult("""{"message":{"role":"assistant","content":"Current reply"},"runtime":{"model":"test"}}""").text)
        assertEquals("Old reply", decodeSessionTurnResult("""{"content":"Old reply"}""").text)
        assertEquals("Legacy reply", decodeSessionTurnResult("""{"message":"Legacy reply"}""").text)
    }
    @Test fun `plain requests stay compatible and image is a separate native part`() {
        assertEquals("""{"message":"hello"}""", sessionTurnBody("hello"))
        val data = "data:image/png;base64,AAAA"
        val parts = HermesJson.parseToJsonElement(sessionTurnBody("What is this?", data)).jsonObject.getValue("message").jsonArray
        assertEquals(2, parts.size)
        assertEquals("What is this?", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(data, parts[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
    }
    @Test fun `only bounded inline images can be attached`() {
        for (invalid in listOf("https://example.com/image.jpg", "file:///private", "data:text/html;base64,AAAA",
            "data:image/png;base64,not base64", "data:image/jpeg;base64," + "A".repeat(4_200_001))) {
            assertTrue(runCatching { sessionTurnBody("hello", invalid) }.isFailure)
        }
    }
    @Test fun `selection reverses drag directions adds margin and clamps to image`() {
        val b = selectionWithMargin(1000, 1000, .6f, .5f, .2f, .1f, .1f)
        assertEquals(160, b.left)
        assertEquals(60, b.top)
        assertEquals(640, b.right)
        assertEquals(540, b.bottom)
        val full = selectionWithMargin(300, 500, -1f, -1f, 2f, 2f, .25f)
        assertEquals(0, full.left); assertEquals(0, full.top)
        assertEquals(300, full.right); assertEquals(500, full.bottom)
    }
    @Test fun `single pixel selection is valid and nonfinite coordinates rejected`() {
        val b = selectionWithMargin(50, 50, 1f, 1f, 1f, 1f, 0f)
        assertEquals(1, b.width); assertEquals(1, b.height)
        assertTrue(runCatching { selectionWithMargin(50, 50, Float.NaN, 0f, 1f, 1f, 0f) }.isFailure)
        assertTrue(runCatching { selectionWithMargin(50, 50, 0f, 0f, 1f, 1f, 1f) }.isFailure)
    }
}
