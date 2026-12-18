package com.lifelens.core.common.time

import android.content.Context
import android.provider.Settings

/**
 * Number of times the device has booted, used to tell whether an [ElapsedClock] reading came
 * from the current boot. Returns null when the platform does not report it.
 */
fun interface BootCounter {
    fun bootCount(): Int?
}

/** Reads `Settings.Global.BOOT_COUNT` (API 24+). */
class SystemBootCounter(context: Context) : BootCounter {
    private val resolver = context.applicationContext.contentResolver

    override fun bootCount(): Int? =
        try {
            Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT)
        } catch (e: Settings.SettingNotFoundException) {
            null
        }
}
