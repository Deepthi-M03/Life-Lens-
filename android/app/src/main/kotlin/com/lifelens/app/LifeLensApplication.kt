package com.lifelens.app

import android.app.Application
import com.lifelens.app.data.PolicyRepository
import com.lifelens.app.di.ApplicationScope
import com.lifelens.core.common.log.LifeLensLog
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class LifeLensApplication : Application() {

    @Inject lateinit var policyRepository: PolicyRepository

    @Inject @ApplicationScope
    lateinit var appScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        LifeLensLog.minLevel = if (BuildConfig.DEBUG) LifeLensLog.Level.DEBUG else LifeLensLog.Level.INFO

        // The OS keeps suspensions across reboots; this re-applies any that were lost
        // (e.g. app data restored, or a suspension cleared outside LifeLens).
        appScope.launch { policyRepository.reconcile() }
    }
}
