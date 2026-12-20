package com.lifelens.app

import android.app.Application
import com.lifelens.app.data.PolicyRepository
import com.lifelens.app.data.RecoveryCoordinator
import com.lifelens.app.di.ApplicationScope
import com.lifelens.app.guard.RestrictionGuard
import com.lifelens.core.common.log.LifeLensLog
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class LifeLensApplication : Application() {

    @Inject lateinit var policyRepository: PolicyRepository

    @Inject lateinit var recoveryCoordinator: RecoveryCoordinator
    @Inject lateinit var restrictionGuard: RestrictionGuard

    @Inject @ApplicationScope
    lateinit var appScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        LifeLensLog.minLevel = if (BuildConfig.DEBUG) LifeLensLog.Level.DEBUG else LifeLensLog.Level.INFO

        appScope.launch {
            // An interrupted recovery is continued first (lifting restrictions only; it never
            // removes Device Owner without the PIN or recovery code).
            recoveryCoordinator.resumeAfterRestart()
            // The OS keeps suspensions across reboots; this re-applies any that were lost
            // (e.g. app data restored, or a suspension cleared outside LifeLens).
            // It does nothing while a recovery is in progress.
            policyRepository.reconcile()
        }
        // Later re-checks: boot, app installs/updates, and every 15 minutes.
        restrictionGuard.start(this)
    }
}
