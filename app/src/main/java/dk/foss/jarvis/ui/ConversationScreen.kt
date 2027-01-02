package dk.foss.jarvis.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dk.foss.jarvis.R
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import dk.foss.jarvis.sharing.*
import android.content.Intent
import android.provider.Settings
import kotlinx.coroutines.launch

private data class PinnedSelection(val screen: android.graphics.Bitmap, val bounds: CropBounds, val preview: android.graphics.Bitmap)

/** Transient assistant window; the launcher remains the configuration entry point. */
@Composable
fun ConversationScreen(
    vm: ConversationViewModel, onExit: () -> Unit, invocationKey: Int = 0,
    screenCaptureResult: Boolean = false, onCaptureScreen: () -> Boolean = { false },
    onSelectionModeChanged: (Boolean) -> Unit = {},
    autoListen: Boolean = true,
) {
    val state by vm.state
    val transcript by vm.transcript
    val reply by vm.reply
    val error by vm.error
    val hint by vm.hint
    val toolLabel by vm.toolLabel
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    var selection by remember { mutableStateOf<SharedContent?>(null) }
    var pinnedSelection by remember { mutableStateOf<PinnedSelection?>(null) }
    var textWorkspace by remember { mutableStateOf<SharedContent?>(null) }
    var pendingVoice by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showScreenHelp by remember { mutableStateOf(false) }
    var waitingForScreen by remember { mutableStateOf(false) }
    var preparingImage by remember { mutableStateOf(false) }
    var hasImageContext by remember { mutableStateOf(false) }
    var selectionAttempt by remember { mutableStateOf(0) }
    var submitJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val capturedContent by AssistantContentStore.content.collectAsState()
    val captureStatus by AssistantContentStore.status.collectAsState()
    val scope = rememberCoroutineScope()
    val screenVisible = selection?.image != null || pinnedSelection != null
    SideEffect { onSelectionModeChanged(screenVisible) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val image = readSharedContent(context, Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, uri))
                AssistantContentStore.incoming(image)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { vm.hint.value = "Unable to read that image. Choose a smaller screenshot or share it from Gallery." }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val action = pendingVoice; pendingVoice = null
        if (allowed) (action ?: vm::startListening).invoke() else vm.hint.value = "Microphone permission is required for voice input."
    }
    fun requestVoice(action: () -> Unit = vm::startListening) {
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
        else { pendingVoice = action; permission.launch(android.Manifest.permission.RECORD_AUDIO) }
    }
    fun acceptContent(content: SharedContent) {
        waitingForScreen = false
        showScreenHelp = false
        vm.hint.value = null
        if (content.image != null) {
            selection = content
        } else textWorkspace = content
    }
    fun captureScreen() {
        vm.stopAll()
        val enabled = runCatching { Settings.Secure.getInt(context.contentResolver, "assist_screenshot_enabled", 1) != 0 }.getOrDefault(true)
        if (!enabled) { showScreenHelp = true; return }
        waitingForScreen = true
        vm.hint.value = "Capturing screen…"
        if (!onCaptureScreen()) {
            waitingForScreen = false
            vm.hint.value = null
            showScreenHelp = true
        }
    }
    fun sendSelection(bounds: CropBounds?) {
        val draft = selection ?: return
        val source = draft.image ?: return
        if (preparingImage) return
        val owner = AssistantContentStore.token
        preparingImage = true
        vm.stopAll()
        vm.hint.value = "Sending selection…"
        submitJob = scope.launch {
            try {
                val rectangle = bounds ?: CropBounds(0, 0, source.width, source.height)
                val prepared = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val crop = android.graphics.Bitmap.createBitmap(source, rectangle.left, rectangle.top, rectangle.width, rectangle.height)
                    imageDataUrl(crop) to crop
                }
                if (AssistantContentStore.token != owner) return@launch
                pinnedSelection = PinnedSelection(source, rectangle, prepared.second)
                selection = null
                AssistantContentStore.clear(owner)
                hasImageContext = true
                vm.shareContent("Explain this image. Use image analysis tools if needed.", draft.text, prepared.first, false,
                    displayQuestion = "", autoListenAfterResponse = autoListen)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (AssistantContentStore.token == owner) {
                    selectionAttempt++
                    vm.hint.value = "Unable to send the selection. Draw a smaller area or try again."
                }
            } finally { preparingImage = false }
        }
    }
    LaunchedEffect(invocationKey) {
        submitJob?.cancel()
        preparingImage = false
        selection = null
        pinnedSelection = null
        textWorkspace = null
        showScreenHelp = false
        waitingForScreen = false
        hasImageContext = false
        vm.resetView()
        val content = AssistantContentStore.current()
        when {
            content != null -> acceptContent(content)
            screenCaptureResult && captureStatus == ScreenCaptureStatus.WAITING -> {
                waitingForScreen = true
                vm.hint.value = "Capturing screen…"
            }
            screenCaptureResult -> showScreenHelp = true
            else -> Unit
        }
        if (autoListen) requestVoice()
    }
    LaunchedEffect(capturedContent, captureStatus) {
        val content = AssistantContentStore.current()
        if (content != null) {
            acceptContent(content)
        } else if (waitingForScreen && captureStatus == ScreenCaptureStatus.UNAVAILABLE) {
            waitingForScreen = false
            vm.hint.value = null
            showScreenHelp = true
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) vm.stopAll() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); vm.stopAll(); onSelectionModeChanged(false) }
    }
    val bubble: @Composable () -> Unit = {
        AssistantBubble(
            state = state, transcript = transcript, reply = reply,
            error = error, hint = hint, toolLabel = toolLabel,
            followUp = hasImageContext,
            selectedPreview = pinnedSelection?.preview,
            onMic = { if (state == ConvState.Idle) requestVoice() else vm.onMicTap() },
            onStop = vm::stopAll, onSend = { vm.sendText(it, autoListenAfterResponse = autoListen) }, onExit = onExit,
            onScreen = {
                vm.stopAll()
                val content = AssistantContentStore.current()
                if (content != null) acceptContent(content) else if (!waitingForScreen) captureScreen()
            },
        )
    }
    // Keep one bubble composition and one window size through drawing, sending and follow-up.
    Box(Modifier.fillMaxWidth().then(if (screenVisible) Modifier.fillMaxHeight() else Modifier.wrapContentHeight()).testTag("assistant_surface")) {
        val image = selection?.image
        if (image != null) key(image, selectionAttempt) {
            DirectScreenSelection(image = image, busy = preparingImage,
                onSelection = { sendSelection(it) }, onWholeScreen = { sendSelection(null) },
                onCancel = {
                    submitJob?.cancel()
                    selection = null
                    preparingImage = false
                    AssistantContentStore.clear()
                    vm.hint.value = null
                }, content = {})
        } else pinnedSelection?.let { PinnedScreenSelection(it.screen, it.bounds) }
        Box(Modifier.align(Alignment.BottomCenter)) { bubble() }
    }
    if (showScreenHelp) AlertDialog(
        onDismissRequest = { showScreenHelp = false },
        title = { Text("Screen image unavailable") },
        text = { Text("Allow screenshots in Android's default assistant settings, then try again from the app you want to share. Some apps block screenshots. You can also choose an image from Gallery.") },
        confirmButton = {
            Column {
                TextButton(onClick = { showScreenHelp = false; captureScreen() }) { Text("Try again") }
                TextButton(onClick = { showScreenHelp = false; imagePicker.launch("image/*") }) { Text("Choose image") }
                TextButton(onClick = {
                    showScreenHelp = false
                    runCatching { context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                        .onFailure { vm.hint.value = "Open Android Settings → Default apps → Digital assistant app to allow screenshots." }
                }) { Text("Android settings") }
            }
        },
        dismissButton = { TextButton(onClick = { showScreenHelp = false }) { Text("Cancel") } },
    )
    textWorkspace?.let { content ->
        ShareWorkspace(content, onDismiss = { textWorkspace = null; AssistantContentStore.clear() }) { question, text, image, voice ->
            textWorkspace = null
            AssistantContentStore.clear()
            if (voice) requestVoice { vm.shareContent(question, text, image, true) }
            else vm.shareContent(question, text, image, false, autoListenAfterResponse = autoListen)
        }
    }
}

/** Presentation separated from the microphone and server for previewing and UI tests. */
@Composable
fun AssistantBubble(
    state: ConvState,
    transcript: String = "",
    reply: String = "",
    error: String? = null,
    hint: String? = null,
    toolLabel: String? = null,
    onMic: () -> Unit,
    onStop: () -> Unit,
    onSend: (String) -> Unit,
    onExit: () -> Unit,
    onScreen: () -> Unit = {},
    followUp: Boolean = false,
    selectedPreview: android.graphics.Bitmap? = null,
) {
    var typing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val responseScroll = rememberScrollState()
    var entered by remember { mutableStateOf(false) }
    val entrance by animateFloatAsState(if (entered) 1f else 0f, tween(220), label = "bubble entrance")
    val micColor by animateColorAsState(
        if (state == ConvState.Listening) JarvisColors.Blue else Color(0xFF29344F),
        tween(180), label = "microphone state",
    )
    val hasContent = transcript.isNotBlank() || reply.isNotBlank() || error != null || hint != null || toolLabel != null
    LaunchedEffect(Unit) { entered = true }
    LaunchedEffect(typing) { if (typing) focus.requestFocus() }
    LaunchedEffect(reply, transcript) { responseScroll.animateScrollTo(responseScroll.maxValue) }
    val send = {
        val text = draft.trim()
        if (text.isNotEmpty()) {
            draft = ""
            keyboard?.hide()
            typing = false
            onSend(text)
        }
    }
    Box(
        Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            color = Color(0xFF1B1D20), contentColor = Color.White,
            shape = RoundedCornerShape(32.dp), shadowElevation = 12.dp,
            modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
                .graphicsLayer { alpha = entrance; translationY = (1f - entrance) * 24.dp.toPx() }
                .testTag("assistant_bubble"),
        ) {
            Column(Modifier.wrapContentHeight(unbounded = true)) {
                selectedPreview?.let { image ->
                    Image(image.asImageBitmap(), "Selected image",
                        Modifier.fillMaxWidth().height(116.dp).padding(horizontal = 18.dp, vertical = 10.dp)
                            .clip(RoundedCornerShape(12.dp)).testTag("selected_image_preview"), contentScale = ContentScale.Fit)
                }
                if (hasContent) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = screenHeight * .38f)
                            .verticalScroll(responseScroll).padding(start = 22.dp, end = 22.dp, top = 20.dp, bottom = 8.dp)
                            .testTag("assistant_response"),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (transcript.isNotBlank()) Text(transcript, color = Color(0xFFB7BAC2), style = MaterialTheme.typography.bodyMedium)
                        if (reply.isNotBlank()) Text(reply, style = MaterialTheme.typography.bodyLarge)
                        toolLabel?.let { Text(it, color = JarvisColors.AccentText, style = MaterialTheme.typography.bodySmall) }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                        hint?.let { Text(it, color = Color(0xFFB7BAC2), style = MaterialTheme.typography.bodyMedium) }
                    }
                }
                if (state == ConvState.Thinking) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(2.dp),
                        color = JarvisColors.AccentText, trackColor = Color.Transparent,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(horizontal = 10.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = {
                        if (typing) { typing = false; keyboard?.hide(); onMic() }
                        else { onStop(); typing = true }
                    }) {
                        Icon(painterResource(if (typing) R.drawable.ic_assistant_mic else R.drawable.ic_assistant_keyboard),
                            contentDescription = if (typing) "Switch to voice" else "Type a message", tint = Color(0xFFB7BAC2))
                    }
                    if (typing) {
                        BasicTextField(
                            value = draft, onValueChange = { draft = it }, singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                            cursorBrush = SolidColor(JarvisColors.AccentText),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { send() }),
                            modifier = Modifier.weight(1f).focusRequester(focus).testTag("assistant_input"),
                            decorationBox = { input ->
                                Box { if (draft.isEmpty()) Text(if (followUp) "Ask a follow-up" else "Ask Hermes", color = Color(0xFFB7BAC2)); input() }
                            },
                        )
                    } else {
                        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                            Text(when (state) {
                                ConvState.Idle -> if (followUp) "Ask a follow-up" else "Ask Hermes"
                                ConvState.Listening -> "Listening..."
                                ConvState.Thinking -> "Working..."
                                ConvState.Speaking -> "Speaking..."
                            }, style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    if (!typing) IconButton(onClick = onScreen, modifier = Modifier.testTag("share_screen")) {
                        Icon(painterResource(R.drawable.ic_assistant_screen), "Capture screen", tint = Color(0xFFB7BAC2))
                    }
                    FilledIconButton(
                        onClick = {
                            if (typing) send()
                            else if (state == ConvState.Thinking || state == ConvState.Speaking) onStop()
                            else onMic()
                        },
                        enabled = !typing || draft.isNotBlank(),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = micColor, contentColor = Color.White),
                        modifier = Modifier.size(52.dp),
                    ) {
                        val busy = state == ConvState.Thinking || state == ConvState.Speaking
                        Icon(painterResource(when {
                            typing -> R.drawable.ic_assistant_send
                            busy -> R.drawable.ic_assistant_stop
                            else -> R.drawable.ic_assistant_mic
                        }), contentDescription = when {
                            typing -> "Send message"
                            busy -> "Stop response"
                            state == ConvState.Listening -> "Stop listening"
                            else -> "Start listening"
                        }, modifier = Modifier.size(26.dp))
                    }
                    IconButton(onClick = onExit) {
                        Icon(painterResource(R.drawable.ic_assistant_close), contentDescription = "Close assistant",
                            tint = Color(0xFFB7BAC2), modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}
