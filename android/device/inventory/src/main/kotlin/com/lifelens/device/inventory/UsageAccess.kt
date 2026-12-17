package com.lifelens.device.inventory

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.provider.Settings
import com.lifelens.core.common.time.Clock
import java.util.concurrent.TimeUnit

/** Checks whether the user has granted LifeLens "Usage access" (an app-op, not a runtime permission). */
class UsageAccessChecker(context: Context) {

    private val appContext = context.applicationContext

    fun hasUsageAccess(): Boolean {
        val appOps = appContext.getSystemService(AppOpsManager::class.java)
        // unsafeCheckOpNoThrow is the correct call for minSdk 29; it is marked deprecated in the
        // API 36 SDK. Revisit when minSdk is raised.
        @Suppress("DEPRECATION")
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            appContext.packageName,
        )
        return when (mode) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_DEFAULT ->
                appContext.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) ==
                    PackageManager.PERMISSION_GRANTED
            else -> false
        }
    }

    /** Opens the system screen where the user grants Usage access. */
    fun settingsIntent(): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Reads foreground time per package. Informational only; never used for enforcement. */
class UsageStatsReader(
    context: Context,
    private val accessChecker: UsageAccessChecker,
    private val clock: Clock = Clock.SYSTEM,
) {
    private val usm = context.applicationContext.getSystemService(UsageStatsManager::class.java)

    /** Foreground milliseconds per package over the last 24 hours; empty without usage access. */
    fun foregroundTimeLast24h(): Map<String, Long> {
        if (!accessChecker.hasUsageAccess()) return emptyMap()
        val end = clock.nowMillis()
        val start = end - TimeUnit.DAYS.toMillis(1)
        return usm.queryAndAggregateUsageStats(start, end)
            .mapValues { (_, stats) -> stats.totalTimeInForeground }
            .filterValues { it > 0 }
    }
}
