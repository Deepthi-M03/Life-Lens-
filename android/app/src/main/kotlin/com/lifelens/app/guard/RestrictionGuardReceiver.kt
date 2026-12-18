package com.lifelens.app.guard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Boot and "LifeLens was updated": both may reach a manifest receiver. Receiving one starts the
 * process, so Application.onCreate also runs its startup check; the extra check here is harmless
 * (serialized by the policy lock) and keeps the trigger explicit.
 */
class RestrictionGuardReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        RestrictionGuard.from(context).checkAsync(action.substringAfterLast('.')) { pending.finish() }
    }
}
