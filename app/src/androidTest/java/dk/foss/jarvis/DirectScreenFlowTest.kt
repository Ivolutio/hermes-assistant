package dk.foss.jarvis

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import dk.foss.jarvis.data.ConversationRepository
import dk.foss.jarvis.data.SettingsStore
import dk.foss.jarvis.hermes.HermesJson
import dk.foss.jarvis.hermes.canonicalEndpointIdentity
import dk.foss.jarvis.sharing.AssistantContentStore
import dk.foss.jarvis.sharing.SharedContent
import dk.foss.jarvis.ui.ConversationScreen
import dk.foss.jarvis.ui.ConversationViewModel
import dk.foss.jarvis.ui.JarvisTheme
import dk.foss.jarvis.ui.ConvState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** No real phone image or external endpoint: actual drawing -> assistant -> session wire -> follow-up. */
class DirectScreenFlowTest {
    @get:Rule val ui = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer()
    private val models = ViewModelStore()
    private val chats = CopyOnWriteArrayList<Pair<String, String>>()
    private lateinit var vm: ConversationViewModel
    private var fullScreen = false

    @Before fun setup() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/v1/capabilities" -> MockResponse().setBody("""{"features":{"session_chat":true,"session_chat_streaming":true}}""")
                request.path == "/api/sessions" -> MockResponse().setResponseCode(201).setBody("""{"session":{"id":"image-session"}}""")
                request.path == "/api/sessions/image-session/chat/stream" -> {
                    chats.add(request.path!! to request.body.readUtf8())
                    MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                        "event: assistant.delta\ndata: {\"delta\":\"A blue test image.\"}\n\nevent: run.completed\ndata: {}\n\n")
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val app = instrumentation.targetContext.applicationContext as Application
        app.getSharedPreferences("assistant_upgrades", android.content.Context.MODE_PRIVATE).edit().putInt("toolset_revision", 2).commit()
        val base = server.url("/").toString().trimEnd('/')
        runBlocking {
            SettingsStore(app).apply { approveHttpOrigin(canonicalEndpointIdentity(base)); updateConnection(base, "local-test-key") }
        }
        instrumentation.runOnMainSync {
            ConversationRepository.get(app).startNew()
            AssistantContentStore.incoming(SharedContent(image = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }))
            vm = ViewModelProvider(models, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[ConversationViewModel::class.java]
        }
        ui.setContent { JarvisTheme { ConversationScreen(vm, {}, onSelectionModeChanged = { fullScreen = it }) } }
    }
    @After fun cleanup() {
        instrumentation.runOnMainSync { models.clear(); AssistantContentStore.clear() }
        server.shutdown()
    }

    @Test fun drawingAutomaticallySendsOneImageAndFollowUpReusesItsSession() {
        val canvas = ui.onNodeWithTag("direct_selection_canvas")
        canvas.assertExists()
        ui.runOnIdle { assertTrue(fullScreen); assertEquals(0, chats.size) }
        canvas.performTouchInput {
            down(Offset(width * .3f, height * .35f))
            moveTo(Offset(width * .65f, height * .35f))
            moveTo(Offset(width * .65f, height * .65f))
            moveTo(Offset(width * .3f, height * .65f))
            moveTo(Offset(width * .3f, height * .35f))
            up()
        }
        ui.waitUntil(15000) { chats.size == 1 && !vm.working.value && vm.reply.value.isNotBlank() && vm.state.value == ConvState.Idle }
        ui.onNodeWithTag("direct_selection_canvas").assertDoesNotExist()
        ui.onNodeWithText("Preview crop").assertDoesNotExist()
        ui.onAllNodes(isDialog()).assertCountEquals(0)
        ui.onNodeWithText("Ask a follow-up").assertExists()
        ui.runOnIdle { assertFalse(fullScreen) }
        val first = HermesJson.parseToJsonElement(chats[0].second).jsonObject["message"]!!.jsonArray
        assertEquals("image_url", first[1].jsonObject["type"]!!.jsonPrimitive.content)
        ui.onNodeWithContentDescription("Type a message").performClick()
        ui.onNodeWithTag("assistant_input").performTextInput("Tell me more about it")
        ui.onNodeWithContentDescription("Send message").performClick()
        ui.waitUntil(10000) { chats.size == 2 && !vm.working.value }
        assertEquals(chats[0].first, chats[1].first)
        assertEquals("Tell me more about it", HermesJson.parseToJsonElement(chats[1].second).jsonObject["message"]!!.jsonPrimitive.content)
    }

    @Test fun wholeScreenIconSendsWithoutAnEditor() {
        ui.onNodeWithContentDescription("Send whole screen").performClick()
        ui.waitUntil(10000) { chats.size == 1 && !vm.working.value && vm.reply.value.isNotBlank() }
        ui.onNodeWithText("Preview crop").assertDoesNotExist()
        ui.onAllNodes(isDialog()).assertCountEquals(0)
        ui.onNodeWithTag("direct_selection_canvas").assertDoesNotExist()
    }
}
