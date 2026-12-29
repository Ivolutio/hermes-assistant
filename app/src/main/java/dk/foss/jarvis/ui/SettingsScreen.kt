package dk.foss.jarvis.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dk.foss.jarvis.BuildConfig
import dk.foss.jarvis.androidtools.AndroidToolsSection
import dk.foss.jarvis.androidtools.AndroidToolsViewModel
import dk.foss.jarvis.data.ConnectionErrorMapper
import dk.foss.jarvis.data.ConversationRepository
import dk.foss.jarvis.data.SettingsStore
import dk.foss.jarvis.hermes.HermesClient
import dk.foss.jarvis.hermes.canonicalEndpointIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** English-only configuration. Voice is launched by the assistant session. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(activity: ComponentActivity, tools: AndroidToolsViewModel) {
    val store = remember { SettingsStore(activity) }
    val scope = rememberCoroutineScope()
    var baseUrl by remember { mutableStateOf("") }
    var savedUrl by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var approved by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmHttp by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val settings = store.settings.first()
        baseUrl = settings.baseUrl; savedUrl = settings.baseUrl
        hasKey = settings.apiKey.isNotEmpty()
        approved = store.approvedHttpOrigins.first()
        loaded = true
    }

    fun saveAndTest(approveHttp: Boolean = false) {
        if (busy) return
        busy = true
        status = null
        scope.launch {
            try {
                if (approveHttp) store.approveHttpOrigin(canonicalEndpointIdentity(baseUrl))
                if (baseUrl != savedUrl || apiKey.isNotBlank()) tools.setToolsEnabled(false)
                store.updateConnection(baseUrl.trim(), apiKey.takeIf { it.isNotBlank() })
                val saved = store.settings.first()
                savedUrl = saved.baseUrl; baseUrl = saved.baseUrl
                hasKey = saved.apiKey.isNotEmpty(); apiKey = ""
                approved = store.approvedHttpOrigins.first()
                status = if (!saved.isConfigured) "Saved. Enter an API key to connect."
                else HermesClient(saved.baseUrl, saved.apiKey).testConnection().fold(
                    onSuccess = { "Connected. ${it.size} model(s) available." },
                    onFailure = ConnectionErrorMapper::mapTestConnectionError,
                )
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { status = ConnectionErrorMapper.mapSaveError(error) }
            finally { busy = false }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Hermes configuration") }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Text("Connect your assistant to your Hermes server. Use your device's assistant gesture to talk.",
                style = MaterialTheme.typography.bodyLarge)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Connection", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it; status = null },
                    label = { Text("Server URL") }, placeholder = { Text("https://hermes.example.com") },
                    singleLine = true, enabled = loaded && !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = apiKey, onValueChange = { apiKey = it; status = null },
                    label = { Text("API key") }, singleLine = true, enabled = loaded && !busy,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text(if (hasKey) "A key is saved securely. Leave blank to keep it." else "Enter your Hermes API server key.") })
                Button(onClick = {
                    val isHttp = runCatching { java.net.URI(baseUrl.trim()).scheme.equals("http", ignoreCase = true) }.getOrDefault(false)
                    val origin = runCatching { canonicalEndpointIdentity(baseUrl) }.getOrNull()
                    if (isHttp && origin !in approved) confirmHttp = true else saveAndTest()
                }, enabled = loaded && !busy && baseUrl.isNotBlank()) {
                    Text(if (busy) "Connecting..." else "Save and test connection")
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (hasKey) TextButton(onClick = {
                    if (!busy) {
                        busy = true
                        tools.setToolsEnabled(false)
                        scope.launch {
                            try { store.updateConnection(savedUrl, ""); hasKey = false; apiKey = ""; status = "Saved API key cleared." }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (error: Exception) { status = ConnectionErrorMapper.mapSaveError(error) }
                            finally { busy = false }
                        }
                    }
                }, enabled = !busy) { Text("Clear saved API key") }
                if (approved.isNotEmpty()) {
                    Text("HTTP is allowed for these endpoints:", style = MaterialTheme.typography.labelLarge)
                    approved.forEach { origin ->
                        Text(origin, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            scope.launch {
                                try { store.revokeHttpOrigin(origin); approved = store.approvedHttpOrigins.first() }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (error: Exception) { status = ConnectionErrorMapper.mapSaveError(error) }
                            }
                        }) { Text("Revoke HTTP permission") }
                    }
                }
            }
            HorizontalDivider()
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Default assistant", style = MaterialTheme.typography.titleLarge)
                Text("Choose Hermes as your digital assistant in Android settings. Your assistant gesture opens voice input; the app icon opens this configuration screen.")
                OutlinedButton(onClick = {
                    runCatching { activity.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                        .onFailure { status = "Open Android settings and choose Hermes under Default apps > Digital assistant app." }
                }) { Text("Choose default assistant") }
                Text("Speech recognition and speech output use your Android speech services. Offline availability depends on your installed provider.",
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    scope.launch {
                        try {
                            ConversationRepository.get(activity).startNewAtomically()
                            status = "The next assistant request will start a new conversation."
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { status = "Unable to reset the conversation. Try again." }
                    }
                }) { Text("Reset assistant conversation") }
            }
            HorizontalDivider()
            AndroidToolsSection(activity, tools)
            Text("Hermes ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall)
        }
    }
    if (confirmHttp) AlertDialog(
        onDismissRequest = { confirmHttp = false },
        title = { Text("Allow an unencrypted connection?") },
        text = { Text("HTTP does not protect your API key, messages or transcripts from interception or modification. Prefer HTTPS. Only allow HTTP on a network you control. Permission applies to this endpoint only.") },
        confirmButton = { TextButton(onClick = { confirmHttp = false; saveAndTest(approveHttp = true) }) { Text("Allow HTTP for this endpoint") } },
        dismissButton = { TextButton(onClick = { confirmHttp = false }) { Text("Cancel") } },
    )
}
