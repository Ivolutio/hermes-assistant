package dk.foss.jarvis.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner

/** Small transient assistant surface, not a chat/history application. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(vm: ConversationViewModel, onExit: () -> Unit) {
    val state by vm.state
    val transcript by vm.transcript
    val reply by vm.reply
    val error by vm.error
    val hint by vm.hint
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) vm.startListening() else vm.hint.value = "Microphone permission is required for voice input."
    }
    LaunchedEffect(Unit) { vm.resetView(); permission.launch(android.Manifest.permission.RECORD_AUDIO) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) vm.stopAll() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); vm.stopAll() }
    }
    Scaffold(topBar = { TopAppBar(title = { Text("Hermes assistant") },
        actions = { TextButton(onClick = onExit) { Text("Close") } }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(when (state) {
                ConvState.Idle -> "Ready"
                ConvState.Listening -> "Listening..."
                ConvState.Thinking -> "Working..."
                ConvState.Speaking -> "Speaking..."
            }, style = MaterialTheme.typography.headlineSmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            hint?.let { Text(it) }
            if (transcript.isNotBlank()) Text(transcript, style = MaterialTheme.typography.bodyLarge)
            if (reply.isNotBlank()) Text(reply, style = MaterialTheme.typography.bodyLarge)
            Button(onClick = {
                if (state == ConvState.Idle) permission.launch(android.Manifest.permission.RECORD_AUDIO)
                else vm.onMicTap()
            }) { Text(if (state == ConvState.Idle) "Talk" else "Interrupt") }
        }
    }
}
