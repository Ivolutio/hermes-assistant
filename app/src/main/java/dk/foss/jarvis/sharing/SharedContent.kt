package dk.foss.jarvis.sharing

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.roundToInt

data class SharedContent(val text: String = "", val image: Bitmap? = null, val incoming: Boolean = false)
enum class ScreenCaptureStatus { IDLE, WAITING, READY, UNAVAILABLE }
data class SharedTurn(val text: String, val imageDataUrl: String?, val origin: String) {
    fun message(question: String): String = buildString {
        append(question.ifBlank { if (imageDataUrl != null) "Explain this image." else "Help me with this shared content." })
        if (text.isNotBlank()) { append("\n\nShared content:\n"); append(text) }
    }
}

/** Ephemeral only: no screenshots, content URIs or image data are written to conversation history. */
object AssistantContentStore {
    private val mutable = MutableStateFlow<SharedContent?>(null)
    val content = mutable.asStateFlow()
    private val capture = MutableStateFlow(ScreenCaptureStatus.IDLE)
    val status = capture.asStateFlow()
    private var generation = 0L
    val token get() = generation
    private var explicitCapture = false
    private var openedAt = 0L
    fun begin(captureRequested: Boolean = false, explicit: Boolean = false): Long {
        generation++
        explicitCapture = explicit
        openedAt = SystemClock.elapsedRealtime()
        mutable.value = null
        capture.value = if (captureRequested) ScreenCaptureStatus.WAITING else ScreenCaptureStatus.IDLE
        return generation
    }
    fun screenshot(token: Long, bitmap: Bitmap?) {
        if (token != generation || SystemClock.elapsedRealtime() - openedAt > 10000) return
        if (bitmap == null) { unavailable(token); return }
        mutable.value = SharedContent(image = boundedBitmap(bitmap), incoming = explicitCapture)
        capture.value = ScreenCaptureStatus.READY
    }
    fun unavailable(token: Long) {
        if (token == generation && capture.value != ScreenCaptureStatus.READY) capture.value = ScreenCaptureStatus.UNAVAILABLE
    }
    fun incoming(content: SharedContent) {
        begin()
        mutable.value = content.copy(incoming = true)
        capture.value = if (content.image != null) ScreenCaptureStatus.READY else ScreenCaptureStatus.IDLE
    }
    fun current(): SharedContent? {
        if (SystemClock.elapsedRealtime() - openedAt > 120_000) clear()
        return mutable.value
    }
    fun clear(expectedToken: Long? = null) {
        if (expectedToken != null && expectedToken != generation) return
        generation++
        mutable.value = null
        capture.value = ScreenCaptureStatus.IDLE
    }
}

fun boundedBitmap(bitmap: Bitmap, edge: Int = 1800): Bitmap {
    val scale = (edge.toFloat() / maxOf(bitmap.width, bitmap.height)).coerceAtMost(1f)
    return if (scale < 1f) Bitmap.createScaledBitmap(bitmap,
        (bitmap.width * scale).roundToInt().coerceAtLeast(1), (bitmap.height * scale).roundToInt().coerceAtLeast(1), true)
    else bitmap.copy(Bitmap.Config.ARGB_8888, false)
}

suspend fun imageDataUrl(bitmap: Bitmap?): String? = withContext(Dispatchers.IO) {
    bitmap ?: return@withContext null
    val image = boundedBitmap(bitmap, 1600)
    try {
        val bytes = ByteArrayOutputStream()
        check(image.compress(Bitmap.CompressFormat.JPEG, 85, bytes))
        require(bytes.size() <= 3 * 1024 * 1024) { "Image is too large" }
        "data:image/jpeg;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
    } finally { image.recycle() }
}

suspend fun readSharedContent(context: Context, intent: Intent): SharedContent = withContext(Dispatchers.IO) {
    require(intent.action == Intent.ACTION_SEND) { "Unsupported share" }
    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
    require(text.length <= 16000) { "Shared text is too long" }
    var bitmap: Bitmap? = null
    if (intent.type?.startsWith("image/") == true) {
        @Suppress("DEPRECATION") val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            ?: intent.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri
            ?: error("No shared image")
        require(uri.scheme == "content") { "Share an image using Android's share menu" }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(out.size() + count <= 12 * 1024 * 1024) { "Shared image is too large" }
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        } ?: error("Unable to read shared image")
        bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val size = info.size
            require(size.width.toLong() * size.height <= 64_000_000L) { "Image dimensions are too large" }
            val scale = (1800f / maxOf(size.width, size.height)).coerceAtMost(1f)
            decoder.setTargetSize((size.width * scale).roundToInt().coerceAtLeast(1), (size.height * scale).roundToInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
    require(text.isNotBlank() || bitmap != null) { "Nothing to share" }
    SharedContent(text, bitmap, incoming = true)
}
