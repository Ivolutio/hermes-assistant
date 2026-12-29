package dk.foss.jarvis.hermes

import dk.foss.jarvis.data.ConversationRepository
import dk.foss.jarvis.data.ConversationStore
import dk.foss.jarvis.data.PendingModelIntent
import dk.foss.jarvis.net.Http
import dk.foss.jarvis.net.InMemoryApprovedOriginsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AssistantSessionRecoveryTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private lateinit var base: String
    private lateinit var origin: String
    private lateinit var client: HermesClient
    private val missing = HermesHttpError(404, "session_not_found", null, "Missing")

    @Before fun setup() {
        server.start()
        base = server.url("/").toString().trimEnd('/')
        origin = originIdentity(base, "key")
        (Http.testingGate.approvedOrigins as InMemoryApprovedOriginsStore).addSync(canonicalEndpointIdentity(base))
        client = HermesClient(base, "key")
    }
    @After fun cleanup() { server.shutdown() }
    private fun repo() = ConversationRepository(ConversationStore(folder.newFolder()))

    @Test fun `only one replay allowed and only for explicit missing session`() {
        val recovery = AssistantSessionRecovery()
        for (error in listOf(IOException(), HermesHttpError(401, null, null, "Auth"),
            HermesHttpError(404, null, null, "Wrong endpoint"), HermesHttpError(503, null, null, "Unavailable"),
            StreamClosedBeforeTerminalError())) assertFalse(recovery.tryRecover(error))
        assertTrue(recovery.tryRecover(missing))
        assertFalse(recovery.tryRecover(missing))
    }

    @Test fun `response or tool activity prohibits automatic replay`() {
        val recovery = AssistantSessionRecovery()
        recovery.responseStarted()
        assertFalse(recovery.tryRecover(missing))
    }

    @Test fun `changed profile archives old history and never probes or sends it to new profile`() = runBlocking {
        val r = repo()
        val oldId = r.activeConversationId
        r.bindSession("old-profile-origin", "old-session", ChatTransportKind.SESSIONS)
        r.addMessage("user", "private old history")
        r.recordPendingModelIntent(PendingModelIntent.Set("old-model", "Old"))
        prepareAssistantConversation(r, origin)
        assertNotEquals(oldId, r.activeConversationId)
        assertNull(r.sessionId)
        assertNull(r.pendingModelIntent)
        assertEquals(origin, r.origin)
        assertTrue(r.messages.isEmpty())
        assertEquals(2, r.list().size)
        assertEquals(0, server.requestCount)
    }

    @Test fun `same profile retains a healthy session`() = runBlocking {
        val r = repo()
        r.bindSession(origin, "healthy", ChatTransportKind.SESSIONS)
        r.addMessage("user", "hello")
        prepareAssistantConversation(r, origin)
        assertEquals("healthy", r.sessionId)
        assertEquals("hello", r.messages.single().text)
        assertEquals(0, server.requestCount)
    }

    @Test fun `legacy or unscoped restored conversation is replaced automatically`() = runBlocking {
        val r = repo()
        r.addMessage("user", "old")
        prepareAssistantConversation(r, origin)
        assertTrue(r.messages.isEmpty())
        assertEquals(ChatTransportKind.SESSIONS, r.transport)
        r.setSessionId("unscoped")
        r.startNew()
        r.setSessionId("unknown-origin")
        prepareAssistantConversation(r, origin)
        assertNull(r.sessionId)
        assertEquals(origin, r.origin)
    }

    @Test fun `missing session is replaced durably and original request sent once to replacement`() = runBlocking {
        val store = ConversationStore(folder.newFolder())
        val r = ConversationRepository(store)
        r.bindSession(origin, "expired", ChatTransportKind.SESSIONS)
        r.queueFirstTurn("timer 3 minutes")
        r.persist()
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"code":"session_not_found"}}"""))
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"session":{"id":"replacement"}}"""))
        server.enqueue(MockResponse().setBody("""{"content":"Request received"}"""))
        val recovery = AssistantSessionRecovery()
        val error = client.sendSessionTurn("expired", "timer 3 minutes").exceptionOrNull()!!
        assertTrue(recovery.tryRecover(error))
        r.restartAssistantSession(r.activeConversationId, "expired", origin, origin)
        r.queueFirstTurn("timer 3 minutes")
        val start = startSessionTurn(r, client, origin, "Timer", r.activeConversationId, null)
        assertTrue(start is SessionTurnStartOutcome.Started)
        assertEquals("Request received", client.sendSessionTurn(r.sessionId!!, "timer 3 minutes").getOrThrow().text)
        r.persist()
        val restored = ConversationRepository(store)
        restored.restoreLatest()
        assertEquals("replacement", restored.sessionId)
        assertEquals(1, restored.messages.count { it.role == "user" })
        assertEquals(listOf("/api/sessions/expired/chat", "/api/sessions", "/api/sessions/replacement/chat"),
            List(3) { server.takeRequest().path })
        assertFalse(recovery.tryRecover(missing))
    }

    @Test fun `delayed recovery cannot replace a different conversation`() = runBlocking {
        val r = repo()
        r.bindSession(origin, "expired", ChatTransportKind.SESSIONS)
        val id = r.activeConversationId
        r.startNew()
        val newId = r.activeConversationId
        try {
            r.restartAssistantSession(id, "expired", origin, origin)
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
        assertEquals(newId, r.activeConversationId)
        assertNull(r.sessionId)
    }

    @Test fun `pending model choice survives same profile recovery`() = runBlocking {
        val r = repo()
        r.bindSession(origin, "expired", ChatTransportKind.SESSIONS)
        val intent = PendingModelIntent.Set("chosen-model", "Chosen")
        r.recordPendingModelIntent(intent)
        r.restartAssistantSession(r.activeConversationId, "expired", origin, origin)
        assertEquals(intent, r.pendingModelIntent)
    }

    @Test fun `unknown tool frame marks SSE activity before missing session error`() {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
            "event: tool.started\ndata: {\"new_schema\":true}\n\nevent: error\ndata: {\"error\":{\"code\":\"session_not_found\"}}\n\n"))
        val recovery = AssistantSessionRecovery()
        val done = CountDownLatch(1)
        var retried = true
        client.streamSessionTurn("expired", "timer", object : HermesClient.StreamCallbacks {
            override fun onDelta(textDelta: String) = Unit
            override fun onResponseActivity() { recovery.responseStarted() }
            override fun onError(error: Throwable) { retried = recovery.tryRecover(error); done.countDown() }
        })
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertFalse(retried)
        assertEquals(1, server.requestCount)
    }
}
