package com.lifelens.device.policy

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.telecom.TelecomManager
import com.lifelens.core.common.log.LifeLensLog

fun interface ProtectedPackageProvider {
    fun protectedPackages(): Set<String>
}

/**
 * The never-suspend list. Suspending any of these risks making the device unusable or
 * unrecoverable (no launcher, no Settings, no emergency dialer, no way back into LifeLens).
 */
object ProtectedPackages {

    /** Always protected, whether or not they resolve as a default handler on this device. */
    val ALWAYS: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
    )

    fun compute(ownPackage: String, resolvedDefaults: Collection<String?>): Set<String> =
        buildSet {
            add(ownPackage)
            addAll(ALWAYS)
            resolvedDefaults.filterNotNull().filter { it.isNotBlank() }.forEach(::add)
        }
}

/** Resolves the device's current default launcher, Settings app and dialer at call time. */
class SystemProtectedPackageProvider(private val context: Context) : ProtectedPackageProvider {

    override fun protectedPackages(): Set<String> {
        val pm = context.packageManager
        val defaults = listOf(
            resolve(pm, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)),
            resolve(pm, Intent(Settings.ACTION_SETTINGS)),
            resolve(pm, Intent(Intent.ACTION_DIAL)),
            defaultDialer(),
        )
        return ProtectedPackages.compute(context.packageName, defaults)
    }

    private fun resolve(pm: PackageManager, intent: Intent): String? =
        pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo
            ?.packageName
            // "android" means the system chooser; it is already on the ALWAYS list.
            ?.takeUnless { it == "android" }

    private fun defaultDialer(): String? = try {
        context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
    } catch (e: SecurityException) {
        LifeLensLog.w(TAG, "Could not read the default dialer", e)
        null
    }

    private companion object {
        const val TAG = "ProtectedPackages"
    }
}
