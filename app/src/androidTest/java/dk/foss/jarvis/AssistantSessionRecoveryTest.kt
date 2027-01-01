package dk.foss.jarvis

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import dk.foss.jarvis.data.ConversationRepository
import dk.foss.jarvis.data.SettingsStore
import dk.foss.jarvis.hermes.ChatTransportKind
import dk.foss.jarvis.hermes.canonicalEndpointIdentity
import dk.foss.jarvis.hermes.originIdentity
import dk.foss.jarvis.ui.ConversationViewModel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Exercises actual assistant ViewModel callbacks and persistence on Android, with a local fake Hermes. */
class AssistantSessionRecoveryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer()
    private val viewModels = ViewModelStore()
    private val requests = CopyOnWriteArrayList<String>()
    private val chatBodies = CopyOnWriteArrayList<String>()
    private var streaming = true
    private var rejectReplacement = false
    private var toolBeforeError = false
    private var missingInFrame = false
    private lateinit var vm: ConversationViewModel
    private lateinit var repo: ConversationRepository
    private lateinit var base: String

    @Before fun setup() {
        val app = instrumentation.targetContext.applicationContext as Application
        app.getSharedPreferences("assistant_upgrades", android.content.Context.MODE_PRIVATE).edit().putInt("toolset_revision", 2).commit()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                requests.add(path)
                return when {
                    path == "/v1/capabilities" -> MockResponse().setBody(
                        """{"features":{"session_chat":true,"session_chat_streaming":$streaming}}""")
                    path == "/api/sessions" -> MockResponse().setResponseCode(201)
                        .setBody("""{"session":{"id":"replacement"}}""")
                    path.contains("/chat") -> {
                        chatBodies.add(request.body.readUtf8())
                        val missing = path.contains("expired") || rejectReplacement
                        if (missing && streaming && (missingInFrame || toolBeforeError)) {
                            val tool = if (toolBeforeError) "event: tool.started\ndata: {\"tool\":\"android_start_timer\"}\n\n" else ""
                            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                                tool + "event: error\ndata: {\"error\":{\"code\":\"session_not_found\"}}\n\n")
                        } else if (missing) MockResponse().setResponseCode(404)
                            .setBody("""{"error":{"code":"session_not_found"}}""")
                        else if (streaming) MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                            "event: assistant.delta\ndata: {\"delta\":\"Recovered successfully.\"}\n\nevent: run.completed\ndata: {}\n\n")
                        else MockResponse().setBody("""{"content":"Recovered successfully."}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        base = server.url("/").toString().trimEnd('/')
        runBlocking {
            val settings = SettingsStore(app)
            settings.approveHttpOrigin(canonicalEndpointIdentity(base))
            settings.updateConnection(base, "instrumentation-only-key")
        }
        instrumentation.runOnMainSync {
            repo = ConversationRepository.get(app)
            repo.startNew()
            repo.bindSession(originIdentity(base, "instrumentation-only-key"), "expired", ChatTransportKind.SESSIONS)
            repo.addMessage("assistant", "Earlier conversation")
            vm = ViewModelProvider(viewModels, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[ConversationViewModel::class.java]
        }
    }

    @After fun cleanup() {
        instrumentation.runOnMainSync { viewModels.clear() }
        server.shutdown()
    }

    private fun sendAndWait(success: Boolean, share: Boolean = false) {
        instrumentation.runOnMainSync {
            if (share) vm.shareContent("hello", "Shared details", "data:image/png;base64,AAAA", false)
            else vm.sendText("hello")
        }
        val deadline = SystemClock.uptimeMillis() + 15000
        var complete = false
        while (!complete && SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync {
                complete = if (success) vm.reply.value == "Recovered successfully." && !vm.working.value
                else vm.error.value != null
            }
            if (!complete) SystemClock.sleep(50)
        }
        instrumentation.runOnMainSync {
            assertTrue("Assistant did not finish: error=${vm.error.value}, requests=$requests", complete)
            if (success) {
                assertNull(vm.error.value)
                assertEquals("replacement", repo.sessionId)
                assertEquals(1, repo.messages.count { it.role == "user" })
            }
        }
    }

    @Test fun missingStreamingSessionRecoversWithoutUserIntervention() {
        sendAndWait(true)
        assertEquals(1, requests.count { it == "/api/sessions/expired/chat/stream" })
        assertEquals(1, requests.count { it == "/api/sessions" })
        assertEquals(1, requests.count { it == "/api/sessions/replacement/chat/stream" })
    }

    @Test fun missingNonStreamingSessionRecoversWithoutUserIntervention() {
        streaming = false
        sendAndWait(true)
        assertEquals(1, requests.count { it == "/api/sessions/expired/chat" })
        assertEquals(1, requests.count { it == "/api/sessions/replacement/chat" })
    }

    @Test fun missingSessionInSseFrameAlsoRecovers() {
        missingInFrame = true
        sendAndWait(true)
        assertEquals(1, requests.count { it == "/api/sessions" })
    }

    @Test fun repeatedMissingSessionStopsAfterOneReplacement() {
        rejectReplacement = true
        sendAndWait(false)
        SystemClock.sleep(300)
        assertEquals(1, requests.count { it == "/api/sessions" })
        assertEquals(2, requests.count { it.contains("/chat") })
    }

    @Test fun toolActivityPreventsReplayingPotentiallyExecutedAction() {
        toolBeforeError = true
        sendAndWait(false)
        assertEquals(0, requests.count { it == "/api/sessions" })
        assertEquals(1, requests.count { it.contains("/chat") })
    }

    @Test fun profileSwitchStartsCleanWithoutSendingOldSessionOrHistory() {
        instrumentation.runOnMainSync {
            repo.startNew()
            repo.bindSession("old-profile", "foreign-session", ChatTransportKind.SESSIONS)
            repo.addMessage("assistant", "Private earlier profile history")
        }
        sendAndWait(true)
        assertFalse(requests.any { it.contains("foreign-session") })
        assertEquals(1, requests.count { it.contains("/chat") })
        instrumentation.runOnMainSync { assertFalse(repo.messages.any { it.text.contains("Private earlier") }) }
    }

    @Test fun imageAndSharedTextSurviveSafeSessionRecoveryWithoutPersistingBase64() {
        sendAndWait(true, share = true)
        assertEquals(2, chatBodies.size)
        assertTrue(chatBodies.all { it.contains("data:image/png;base64,AAAA") && it.contains("Shared details") })
        instrumentation.runOnMainSync {
            assertFalse(repo.messages.any { it.text.contains("base64") })
            assertTrue(repo.messages.any { it.text.contains("Shared details") })
        }
    }
}
