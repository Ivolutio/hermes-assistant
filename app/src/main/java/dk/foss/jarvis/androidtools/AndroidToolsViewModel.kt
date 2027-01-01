package dk.foss.jarvis.androidtools

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewModelScope
import dk.foss.jarvis.data.ConversationRepository
import dk.foss.jarvis.data.SecureStore
import dk.foss.jarvis.data.SettingsStore
import dk.foss.jarvis.hermes.HermesJson
import dk.foss.jarvis.hermes.originIdentity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import java.util.Calendar
import java.util.UUID

data class ToolConfirmation(val request: AndroidToolRequest, val command: ClockCommand)

class AndroidToolsViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("android_tools", Context.MODE_PRIVATE)
    private val secure = SecureStore.get(app)
    private val settings = SettingsStore(app)
    private val repo = ConversationRepository.get(app)
    private val ledger = ledger(app)
    private var decision: CompletableDeferred<Boolean>? = null
    var enabled by mutableStateOf(prefs.getBoolean("enabled", false))
        private set
    var status by mutableStateOf("Android tools disabled")
        private set
    var pending by mutableStateOf<ToolConfirmation?>(null)
        private set
    var lastResult by mutableStateOf<String?>(null)
        private set
    private fun readApprovals() = ActionCategory.values().filter { prefs.getBoolean("allow_${it.name}", false) }.toSet()
    var approvals by mutableStateOf(readApprovals())
        private set

    fun setApproval(category: ActionCategory, allow: Boolean) {
        if (enabled) prefs.edit().putBoolean("allow_${category.name}", allow).apply()
    }

    fun countApps() {
        viewModelScope.launch {
            val count = withContext(Dispatchers.IO) { AndroidLaunchableApps.scan(getApplication()).size }
            lastResult = "$count launchable apps"
        }
    }

    private val preferenceListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key?.startsWith("allow_") == true) approvals = readApprovals()
        if (key == "enabled") {
            enabled = prefs.getBoolean("enabled", false)
            if (!enabled) answer(false)
        }
    }

    init { prefs.registerOnSharedPreferenceChangeListener(preferenceListener) }

    override fun onCleared() {
        answer(false)
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        super.onCleared()
    }

    fun setToolsEnabled(value: Boolean) {
        enabled = value
        prefs.edit().putBoolean("enabled", value).apply()
        if (!value) {
            answer(false)
            status = "Android tools disabled"
            viewModelScope.launch {
                val s = settings.settings.first()
                val registration = registration()
                if (registration != null && registration.origin == originIdentity(s.baseUrl, s.apiKey)) {
                    runCatching { AndroidToolClient(s.baseUrl, s.apiKey).revoke(registration) }
                }
                // Do not discard another Activity's newly enabled registration.
                if (!enabled) withContext(Dispatchers.IO) { secure.clearAndroidToolRegistration() }
            }
        }
    }

    fun answer(allow: Boolean) { decision?.complete(allow) }

    private suspend fun registration(): AndroidToolRegistration? = withContext(Dispatchers.IO) {
        secure.loadAndroidToolRegistration()?.let {
            runCatching { HermesJson.decodeFromString(AndroidToolRegistration.serializer(), it) }.getOrNull()
        }
    }

    /** Called only by repeatOnLifecycle(RESUMED); no worker, service or background polling. */
    suspend fun runForeground(activity: ComponentActivity) {
        var catalogScope: Pair<AndroidToolRegistration, String>? = null
        var nextScan = 0L
        try {
            while (currentCoroutineContext().isActive) {
                if (!enabled || pending != null) { delay(1000); continue }
                try {
                    val s = settings.settings.first()
                    if (!s.isConfigured) { status = "Configure Hermes first"; delay(2000); continue }
                    val origin = originIdentity(s.baseUrl, s.apiKey)
                    val client = AndroidToolClient(s.baseUrl, s.apiKey)
                    var device = registration()?.takeIf { it.origin == origin }
                    if (device == null) {
                        val response = client.register("${Build.MANUFACTURER} ${Build.MODEL}".take(80))
                        device = AndroidToolRegistration(origin, response.getValue("device_id").jsonPrimitive.content,
                            response.getValue("device_secret").jsonPrimitive.content)
                        withContext(Dispatchers.IO) {
                            secure.saveAndroidToolRegistration(HermesJson.encodeToString(AndroidToolRegistration.serializer(), device))
                        }
                    }
                    val session = repo.sessionId.orEmpty()
                    val scope = device to session
                    if (scope != catalogScope || android.os.SystemClock.elapsedRealtime() >= nextScan) {
                        val apps = withContext(Dispatchers.IO) { AndroidLaunchableApps.scan(activity) }
                        if (!enabled) continue
                        client.syncApps(device, apps)
                        catalogScope = scope
                        nextScan = android.os.SystemClock.elapsedRealtime() + 60_000
                    }
                    val request = client.poll(device, session)
                    status = if (repo.sessionId == null) "Connected — start a chat to use Hermes tools" else "Connected — Android tools ready"
                    if (request != null) {
                        val receipt = execute(activity, request, origin, client, device)
                        // Persisted locally before this ACK. A failed ACK is retried by re-polling,
                        // which returns the same receipt without executing the Intent again.
                        withContext(NonCancellable) {
                            runCatching { client.result(device, request.id, receipt) }
                        }
                        status = receipt.message
                        lastResult = receipt.message
                    }
                    delay(1000)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    status = when ((error as? AndroidToolRpcException)?.code) {
                        "plugin_missing" -> "Install the android-tools plugin on Hermes, then reopen this screen"
                        "device_auth_failed" -> {
                            withContext(Dispatchers.IO) { secure.clearAndroidToolRegistration() }
                            "Reconnecting Android tools"
                        }
                        else -> "Android tools unavailable — check the Hermes connection"
                    }
                    delay(5000)
                }
            }
        } finally {
            answer(false)
            pending = null
        }
    }

    private suspend fun execute(
        activity: ComponentActivity, request: AndroidToolRequest, origin: String,
        client: AndroidToolClient? = null, device: AndroidToolRegistration? = null,
    ): AndroidToolResult {
        ledger.cached(origin, request.id)?.let { return it }
        val local = client == null
        val sessionId = if (local) "local-test" else repo.sessionId.orEmpty()
        val command = try { AndroidToolPolicy.command(request, sessionId, System.currentTimeMillis()) }
        catch (_: Exception) { return AndroidToolResult("denied", "Invalid, expired or stale Android tool request") }
        // A second source (e.g. a local test) must not replace a waiting remote prompt.
        if (pending != null) return AndroidToolResult("denied", "Another request is waiting for confirmation")
        val bypass = enabled && !local && command.category in approvals
        val allowed = bypass || confirm(request, command)
        val result: AndroidToolResult
        if (!allowed) {
            result = AndroidToolResult("denied", "Request declined or confirmation expired")
        } else {
            // Revalidate after the user's decision AND after the asynchronous server claim.
            suspend fun stillAllowed(): Boolean {
                if (bypass && command.category !in approvals) return false
                if (!enabled || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
                if (!local) {
                    val current = settings.settings.first()
                    if (repo.sessionId != request.session_id || originIdentity(current.baseUrl, current.apiKey) != origin) return false
                }
                return request.expires_at > System.currentTimeMillis()
            }
            if (!stillAllowed()) return AndroidToolResult("denied", "Connection, conversation or foreground state changed")
            if (!ledger.reserve(origin, request.id)) return ledger.cached(origin, request.id)!!
            // A lost claim response is uncertain. Keep the durable unknown receipt and do not execute.
            if (client != null && device != null) {
                try { client.claim(device, request.id) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { return ledger.cached(origin, request.id)!! }
            }
            result = if (stillAllowed()) AndroidToolExecutor.dispatch(activity, command)
                else AndroidToolResult("denied", "Connection, conversation or foreground state changed")
        }
        ledger.finish(origin, request.id, result)
        return result
    }

    private suspend fun confirm(request: AndroidToolRequest, command: ClockCommand): Boolean {
        val reply = CompletableDeferred<Boolean>()
        decision = reply
        pending = ToolConfirmation(request, command)
        return try {
            withTimeoutOrNull((request.expires_at - System.currentTimeMillis()).coerceAtLeast(1)) { reply.await() } == true
        } finally {
            if (decision === reply) { decision = null; pending = null }
        }
    }

    fun test(activity: ComponentActivity, tool: String) {
        if (!enabled || pending != null) return
        val args = buildJsonObject {
            when (tool) {
                "android_media_control" -> put("action", "pause")
                "android_start_timer" -> { put("seconds", 30); put("label", "Hermes test") }
                "android_set_alarm" -> {
                    val next = Calendar.getInstance().apply { add(Calendar.MINUTE, 2) }
                    put("hour", next.get(Calendar.HOUR_OF_DAY)); put("minute", next.get(Calendar.MINUTE)); put("label", "Hermes test")
                }
            }
        }
        viewModelScope.launch {
            try {
                lastResult = execute(activity, AndroidToolRequest("local-${UUID.randomUUID()}", "local-test", tool, args,
                    System.currentTimeMillis() + 45000), "local-test").message
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "Unable to save execution receipt; request was not retried" }
        }
    }

    companion object {
        @Volatile private var sharedLedger: ExecutionLedger? = null
        private fun ledger(context: Context): ExecutionLedger = sharedLedger ?: synchronized(this) {
            sharedLedger ?: run {
                val store = context.getSharedPreferences("android_tool_receipts", Context.MODE_PRIVATE)
                ExecutionLedger(object : ReceiptStore {
                    override fun read(key: String) = store.getString(key, null)?.let {
                        // A corrupt receipt must fail closed, never become a permission to replay.
                        runCatching { HermesJson.decodeFromString(AndroidToolResult.serializer(), it) }
                            .getOrElse { AndroidToolResult("unknown", "Receipt unreadable; check the phone before retrying") }
                    }
                    override fun write(key: String, result: AndroidToolResult) {
                        check(store.edit().putString(key, HermesJson.encodeToString(AndroidToolResult.serializer(), result)).commit())
                    }
                }).also { sharedLedger = it }
            }
        }
    }
}
