package dk.foss.jarvis.androidtools

import dk.foss.jarvis.hermes.HermesJson
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class AndroidToolPolicyTest {
    private fun request(tool: String = "android_start_timer", args: String = """{"seconds":180}""") =
        AndroidToolRequest("abc-123", "session", tool, HermesJson.parseToJsonElement(args).jsonObject, 46000)

    @Test fun `timer has validated exact seconds`() {
        assertEquals(ClockCommand.Timer(180, ""), AndroidToolPolicy.command(request(), "session", 1000))
    }
    @Test fun `alarm uses local 24 hour time and label`() {
        val r = request("android_set_alarm", """{"hour":23,"minute":59,"label":"Sleep"}""")
        assertEquals(ClockCommand.Alarm(23, 59, "Sleep"), AndroidToolPolicy.command(r, "session", 1000))
    }
    @Test fun `clock has no arbitrary intent inputs`() {
        assertEquals(ClockCommand.Open, AndroidToolPolicy.command(request("android_open_clock", "{}"), "session", 1000))
        assertThrows(IllegalArgumentException::class.java) {
            AndroidToolPolicy.command(request("android_open_clock", """{"uri":"intent://other"}"""), "session", 1000)
        }
    }
    @Test fun `wrong conversation expired and excessive lifetime rejected`() {
        assertThrows(IllegalArgumentException::class.java) { AndroidToolPolicy.command(request(), "other", 1000) }
        assertThrows(IllegalArgumentException::class.java) { AndroidToolPolicy.command(request(), "session", 46000) }
        assertThrows(IllegalArgumentException::class.java) { AndroidToolPolicy.command(request().copy(expires_at = 100000), "session", 1000) }
    }
    @Test fun `malformed timer arguments rejected`() {
        listOf("""{"seconds":0}""", """{"seconds":86401}""", """{"seconds":"180"}""",
            """{"seconds":1.5}""", """{"seconds":true}""", """{"seconds":180,"package":"other"}""",
            """{"seconds":180,"label":"a\nb"}""").forEach { args ->
            assertThrows(RuntimeException::class.java) { AndroidToolPolicy.command(request(args = args), "session", 1000) }
        }
    }
    @Test fun `invalid alarm and unsupported tool rejected`() {
        assertThrows(IllegalArgumentException::class.java) { AndroidToolPolicy.command(request("android_set_alarm", """{"hour":24,"minute":0}"""), "session", 1000) }
        assertThrows(IllegalStateException::class.java) { AndroidToolPolicy.command(request("shell", "{}"), "session", 1000) }
    }
}
