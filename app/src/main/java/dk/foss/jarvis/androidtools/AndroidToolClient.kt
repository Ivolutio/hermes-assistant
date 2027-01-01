package dk.foss.jarvis.androidtools

import dk.foss.jarvis.hermes.HermesJson
import dk.foss.jarvis.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class AndroidToolRpcException(val code: String) : IOException(code)

class AndroidToolClient(private val baseUrl: String, private val apiKey: String) {
    private val transport = Http.base.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
    suspend fun register(label: String): JsonObject = call("device.register", buildJsonObject { put("label", label) })

    suspend fun syncApps(device: AndroidToolRegistration, apps: List<LaunchableApp>) {
        call("device.apps", credentials(device) {
            put("apps", buildJsonArray {
                apps.forEach { add(buildJsonObject { put("package_name", it.package_name); put("label", it.label) }) }
            })
        })
    }

    suspend fun poll(device: AndroidToolRegistration, sessionId: String): AndroidToolRequest? {
        val result = call("device.poll", credentials(device) { put("session_id", sessionId) })
        return result["request"]?.takeUnless { it is JsonNull }?.let {
            HermesJson.decodeFromJsonElement(AndroidToolRequest.serializer(), it)
        }
    }

    suspend fun claim(device: AndroidToolRegistration, requestId: String) {
        val result = call("tool.claim", credentials(device) { put("request_id", requestId) })
        if (result["claimed"]?.jsonPrimitive?.booleanOrNull != true) throw AndroidToolRpcException("request_unavailable")
    }

    suspend fun result(device: AndroidToolRegistration, requestId: String, result: AndroidToolResult) {
        call("tool.result", credentials(device) {
            put("request_id", requestId)
            put("result", HermesJson.encodeToJsonElement(AndroidToolResult.serializer(), result))
        })
    }

    suspend fun revoke(device: AndroidToolRegistration) { call("device.revoke", credentials(device) {}) }

    private fun credentials(device: AndroidToolRegistration, extra: JsonObjectBuilder.() -> Unit) = buildJsonObject {
        put("device_id", device.device_id); put("device_secret", device.device_secret); extra()
    }

    private suspend fun call(type: String, fields: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        (if (Http.applicationContext != null) Http.gate() else Http.testingGate).validate(baseUrl)
        val body = buildJsonObject { put("protocol_version", 1); put("type", type); fields.forEach { (k, v) -> put(k, v) } }
        // Native ingress is profile-aware on deployed Hermes. Older single-profile
        // installs can retain the original SDK route. Never retry auth/network failures.
        try {
            request("api/platforms/android_tools/events", body, allowUnavailable = true)
        } catch (missing: MissingAndroidToolIngress) {
            request("plugins/android-tools/rpc", body, allowUnavailable = false)
        }
    }

    private class MissingAndroidToolIngress : IOException()

    private fun request(path: String, body: JsonObject, allowUnavailable: Boolean): JsonObject {
        val request = Request.Builder().url("${baseUrl.trimEnd('/')}/$path")
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        return transport.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                if (allowUnavailable && response.code in setOf(404, 503)) throw MissingAndroidToolIngress()
                if (response.code == 404) throw AndroidToolRpcException("plugin_missing")
                // Parse only our bounded error code; never display server HTML or credentials.
                val error = runCatching { HermesJson.parseToJsonElement(response.body?.string().orEmpty()).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
                throw AndroidToolRpcException(error?.takeIf { it.matches(Regex("[a-z_]{1,60}")) } ?: "HTTP_${response.code}")
            }
            val envelope = HermesJson.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
            if (envelope["protocol_version"]?.jsonPrimitive?.intOrNull != 1 || envelope["ok"]?.jsonPrimitive?.booleanOrNull != true) {
                val code = (envelope["error"] as? JsonPrimitive)?.content
                throw AndroidToolRpcException(code?.takeIf { it.matches(Regex("[a-z_]{1,60}")) } ?: "invalid_response")
            }
            envelope["result"]?.jsonObject ?: throw AndroidToolRpcException("invalid_response")
        }
    }
}
