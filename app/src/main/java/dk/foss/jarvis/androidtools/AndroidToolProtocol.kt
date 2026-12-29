package dk.foss.jarvis.androidtools

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class AndroidToolRequest(
    val id: String,
    val session_id: String,
    val tool: String,
    val arguments: JsonObject,
    val expires_at: Long,
)

@Serializable
data class AndroidToolResult(val status: String, val message: String)

@Serializable
data class AndroidToolRegistration(val origin: String, val device_id: String, val device_secret: String)

sealed interface ClockCommand {
    data class Timer(val seconds: Int, val label: String) : ClockCommand
    data class Alarm(val hour: Int, val minute: Int, val label: String) : ClockCommand
    data object Open : ClockCommand
}

/** Closed allowlist: never deserialize model text as an Intent, URI, package or component. */
object AndroidToolPolicy {
    fun command(request: AndroidToolRequest, sessionId: String, now: Long): ClockCommand {
        require(request.id.matches(Regex("[a-zA-Z0-9-]{1,80}"))) { "Invalid request identity" }
        require(sessionId.isNotBlank() && request.session_id == sessionId) { "Conversation changed" }
        require(request.expires_at > now && request.expires_at - now <= 60_000) { "Request expired or clock differs" }
        val args = request.arguments
        fun number(key: String, range: IntRange): Int {
            val primitive = args[key]?.jsonPrimitive
            require(primitive != null && !primitive.isString) { "Invalid $key" }
            val value = primitive.intOrNull
            require(value != null && value in range) { "Invalid $key" }
            return value
        }
        fun label(): String {
            val value = args["label"]?.jsonPrimitive?.also { require(it.isString) }?.content.orEmpty()
            require(value.length <= 80 && value.none { it.code < 32 }) { "Invalid label" }
            return value
        }
        return when (request.tool) {
            "android_start_timer" -> {
                require(args.keys.all { it in setOf("seconds", "label") }) { "Unexpected arguments" }
                ClockCommand.Timer(number("seconds", 1..86400), label())
            }
            "android_set_alarm" -> {
                require(args.keys.all { it in setOf("hour", "minute", "label") }) { "Unexpected arguments" }
                ClockCommand.Alarm(number("hour", 0..23), number("minute", 0..59), label())
            }
            "android_open_clock" -> { require(args.isEmpty()); ClockCommand.Open }
            else -> error("Unsupported Android tool")
        }
    }

    fun description(command: ClockCommand): String = when (command) {
        is ClockCommand.Timer -> "Start a ${command.seconds}-second timer" + command.label.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
        is ClockCommand.Alarm -> "Set an alarm for %02d:%02d (phone time)".format(command.hour, command.minute) + command.label.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
        ClockCommand.Open -> "Open the clock / alarms screen"
    }
}
