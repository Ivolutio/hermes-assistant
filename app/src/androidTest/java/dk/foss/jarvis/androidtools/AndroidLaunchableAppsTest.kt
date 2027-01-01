package dk.foss.jarvis.androidtools

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class AndroidLaunchableAppsTest {
    @Test fun catalogIncludesAllVisibleLauncherAppsIncludingHermes() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val apps = AndroidLaunchableApps.scan(ctx)
        assertTrue(apps.size <= 1000)
        assertEquals(apps.size, apps.distinctBy { it.package_name }.size)
        assertTrue(apps.all { it.label.length in 1..160 })
        assertTrue(apps.any { it.package_name == ctx.packageName })
        assertThrows(IllegalStateException::class.java) {
            AndroidToolExecutor.intent(ClockCommand.OpenApp(ctx.packageName))
        }
    }
}
