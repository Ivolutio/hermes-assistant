package dk.foss.jarvis.hermes

import kotlinx.serialization.json.*

/** Keep plain turns wire-compatible; images use Hermes' native multimodal session message. */
fun sessionTurnBody(message: String, imageDataUrl: String? = null): String = buildJsonObject {
    if (imageDataUrl == null) put("message", message)
    else {
        require(imageDataUrl.length <= 4_200_000 &&
            imageDataUrl.matches(Regex("data:image/(jpeg|png|webp);base64,[A-Za-z0-9+/=]+"))) { "Invalid image attachment" }
        put("message", buildJsonArray {
            add(buildJsonObject { put("type", "text"); put("text", message) })
            add(buildJsonObject { put("type", "image_url"); put("image_url", buildJsonObject { put("url", imageDataUrl) }) })
        })
    }
}.toString()

/** Current Hermes returns message:{role,content}; older versions returned a plain content/message. */
fun decodeSessionTurnResult(body: String): SessionTurnResult {
    val obj = HermesJson.parseToJsonElement(body).jsonObject
    fun text(value: JsonElement?): String? = when (value) {
        is JsonPrimitive -> value.takeIf { it.isString }?.content
        is JsonObject -> (value["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        is JsonArray -> value.mapNotNull { (it as? JsonObject)?.get("text") as? JsonPrimitive }
            .filter { it.isString }.joinToString("") { it.content }.takeIf { it.isNotBlank() }
        else -> null
    }
    val content = text(obj["content"]) ?: text(obj["message"]) ?: text(obj["assistant"])
    val runtime = obj["runtime"]?.takeUnless { it is JsonNull }?.let {
        HermesJson.decodeFromJsonElement(RuntimeInfo.serializer(), it)
    }
    return SessionTurnResult(content = content, runtime = runtime)
}
