package dk.foss.jarvis.androidtools

import dk.foss.jarvis.hermes.canonicalEndpointIdentity
import dk.foss.jarvis.net.Http
import dk.foss.jarvis.net.InMemoryApprovedOriginsStore
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class AndroidToolClientTest {
    private val server = MockWebServer()
    private lateinit var client: AndroidToolClient
    private val device = AndroidToolRegistration("test-origin", "phone-id", "phone-secret")
    @Before fun setup() {
        server.start()
        val url = server.url("/").newBuilder().host("localhost").build().toString().trimEnd('/')
        (Http.testingGate.approvedOrigins as InMemoryApprovedOriginsStore).addSync(canonicalEndpointIdentity(url))
        client = AndroidToolClient(url, "test-key")
    }
    @After fun cleanup() { server.shutdown() }

    @Test fun `poll uses authenticated plugin route and current session`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"protocol_version":1,"result":{"request":null}}"""))
        assertNull(client.poll(device, "chat-id"))
        val req = server.takeRequest()
        assertEquals("/api/platforms/android_tools/events", req.path)
        assertEquals("Bearer test-key", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"session_id\":\"chat-id\""))
        assertTrue(body.contains("\"device_secret\":\"phone-secret\""))
    }
    @Test fun `claim requires explicit true acknowledgement`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"protocol_version":1,"result":{"claimed":false}}"""))
        val result = runCatching { client.claim(device, "request-id") }
        assertEquals("request_unavailable", (result.exceptionOrNull() as AndroidToolRpcException).code)
    }
    @Test fun `missing plugin is reported without exposing response body`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("sensitive server error"))
        server.enqueue(MockResponse().setResponseCode(404).setBody("sensitive server error"))
        val error = runCatching { client.register("phone") }.exceptionOrNull() as AndroidToolRpcException
        assertEquals("plugin_missing", error.code)
        assertFalse(error.message!!.contains("sensitive"))
    }
    @Test fun `result includes precise dispatched outcome`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"protocol_version":1,"result":{"accepted":true}}"""))
        client.result(device, "request-id", AndroidToolResult("dispatched", "Clock intent sent"))
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"type\":\"tool.result\""))
        assertTrue(body.contains("\"status\":\"dispatched\""))
    }
    @Test fun `unavailable native ingress falls back to SDK route only`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody("""{"ok":true,"protocol_version":1,"result":{"request":null}}"""))
        assertNull(client.poll(device, "chat-id"))
        assertEquals("/api/platforms/android_tools/events", server.takeRequest().path)
        assertEquals("/plugins/android-tools/rpc", server.takeRequest().path)
    }
    @Test fun `authentication failure never retries another route`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        assertTrue(runCatching { client.poll(device, "chat-id") }.isFailure)
        assertEquals(1, server.requestCount)
    }
}
