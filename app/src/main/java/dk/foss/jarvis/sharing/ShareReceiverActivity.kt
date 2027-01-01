package dk.foss.jarvis.sharing

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import android.widget.Toast
import dk.foss.jarvis.AssistantActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Android-granted content is copied to bounded memory while the grant is valid. */
class ShareReceiverActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            try {
                AssistantContentStore.incoming(readSharedContent(this@ShareReceiverActivity, intent))
                startActivity(Intent(this@ShareReceiverActivity, AssistantActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { Toast.makeText(this@ShareReceiverActivity, "Unable to share this content. Try a smaller image or text selection.", Toast.LENGTH_LONG).show() }
            finally { finish() }
        }
    }
}
