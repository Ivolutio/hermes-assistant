package dk.foss.jarvis.androidtools

import android.content.Context
import android.content.Intent
import kotlinx.serialization.Serializable

@Serializable
data class LaunchableApp(val package_name: String, val label: String)

object AndroidLaunchableApps {
    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")
    fun validPackage(value: String) = value.length in 1..255 && packagePattern.matches(value)

    @Suppress("DEPRECATION")
    fun scan(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0).asSequence()
            .filter { it.activityInfo.exported }
            .sortedWith(compareBy({ it.activityInfo.packageName }, { it.activityInfo.name }))
            .distinctBy { it.activityInfo.packageName }
            .filter { validPackage(it.activityInfo.packageName) }
            .take(1000)
            .map {
                val pkg = it.activityInfo.packageName
                val label = it.loadLabel(pm).toString().filterNot { c ->
                    c.isISOControl() || c.category == CharCategory.FORMAT || c == '\u2028' || c == '\u2029'
                }.trim().ifBlank { pkg }.take(160).trimEnd { c -> c.isHighSurrogate() }
                LaunchableApp(pkg, label)
            }.toList()
    }
}

