package dk.foss.jarvis.androidtools

import dk.foss.jarvis.hermes.HermesJson
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class AppsMediaPolicyTest {
    private fun command(tool: String, args: String) = AndroidToolPolicy.command(
        AndroidToolRequest("id", "session", tool, HermesJson.parseToJsonElement(args).jsonObject, 5000),
        "session", 1000
    )

    @Test fun packageOnly() {
        assertEquals(ClockCommand.OpenApp("org.example.app"), command("android_open_app", """{"package_name":"org.example.app"}"""))
        for (pkg in listOf("intent://x", "org.example/.Main", ".app", "com..app", "example", " org.example")) {
            assertThrows(RuntimeException::class.java) { command("android_open_app", """{"package_name":"$pkg"}""") }
        }
        assertThrows(RuntimeException::class.java) {
            command("android_open_app", """{"package_name":"org.example","extras":{}}""")
        }
    }

    @Test fun closedMediaActions() {
        for (action in MediaAction.values()) {
            assertEquals(ClockCommand.Media(action), command("android_media_control", """{"action":"${action.name.lowercase()}"}"""))
        }
        for (args in listOf("""{"action":"toggle"}""", """{"action":"PLAY"}""", """{"action":"pause","uri":"x"}""")) {
            assertThrows(RuntimeException::class.java) { command("android_media_control", args) }
        }
    }

    @Test fun volumeRequiresIntegerPercentage() {
        for (p in listOf(0, 50, 100)) {
            assertEquals(ClockCommand.Volume(p), command("android_set_media_volume", """{"percent":$p}"""))
        }
        for (p in listOf("-1", "101", "1.5", "\"50\"", "false", "null")) {
            assertThrows(RuntimeException::class.java) { command("android_set_media_volume", """{"percent":$p}""") }
        }
    }
}
