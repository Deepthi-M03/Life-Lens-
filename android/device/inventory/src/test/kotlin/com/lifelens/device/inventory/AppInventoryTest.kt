package com.lifelens.device.inventory

import android.app.AppOpsManager
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AppInventoryTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `lists launchable apps once each, sorted by label, excluding LifeLens`() {
        addLauncherApp("com.example.zebra", "Zebra", activity = "Main")
        addLauncherApp("com.example.alpha", "alpha", activity = "Main")
        addLauncherApp("com.example.alpha", "alpha", activity = "Second") // second launcher activity
        addLauncherApp(app.packageName, "LifeLens", activity = "Main")

        val apps = AppInventory(app).launchableApps()

        assertEquals(listOf("com.example.alpha", "com.example.zebra"), apps.map { it.packageName })
        assertEquals("Zebra", apps.last().label)
    }

    @Test
    fun `usage access follows the app-op mode`() {
        val checker = UsageAccessChecker(app)
        val appOps = shadowOf(app.getSystemService(AppOpsManager::class.java))

        appOps.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_IGNORED)
        assertFalse(checker.hasUsageAccess())

        appOps.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_ALLOWED)
        assertTrue(checker.hasUsageAccess())
    }

    private fun addLauncherApp(packageName: String, label: String, activity: String) {
        val spm = shadowOf(app.packageManager)
        val component = ComponentName(packageName, "$packageName.$activity")
        if (runCatching { app.packageManager.getPackageInfo(packageName, 0) }.isFailure) {
            spm.installPackage(
                PackageInfo().apply {
                    this.packageName = packageName
                    applicationInfo = ApplicationInfo().apply {
                        this.packageName = packageName
                        nonLocalizedLabel = label
                    }
                },
            )
        }
        spm.addActivityIfNotPresent(component)
        spm.addIntentFilterForActivity(
            component,
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
        )
    }
}
