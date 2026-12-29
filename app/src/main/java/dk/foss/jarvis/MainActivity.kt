package dk.foss.jarvis

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import dk.foss.jarvis.androidtools.AndroidToolsHost
import dk.foss.jarvis.androidtools.AndroidToolsViewModel
import dk.foss.jarvis.ui.JarvisTheme
import dk.foss.jarvis.ui.SettingsScreen

/** Launcher entry point: configuration and explicit local tool tests only. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            val tools: AndroidToolsViewModel = viewModel()
            JarvisTheme {
                AndroidToolsHost(this@MainActivity, tools)
                SettingsScreen(this@MainActivity, tools)
            }
        }
    }
}
