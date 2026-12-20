package com.lifelens.app.guard

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.lifelens.app.data.PolicyRepository
import com.lifelens.app.di.ApplicationScope
import com.lifelens.core.common.log.LifeLensLog
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Re-checks stored restrictions (suspension and uninstall block) outside of app start:
 * - on boot and after LifeLens itself is updated ([RestrictionGuardReceiver], manifest),
 * - when any app is installed or updated while LifeLens's process is alive (registered here;
 *   Android does not deliver these to manifest receivers),
 * - every [PERIOD_MINUTES] minutes ([RestrictionCheckJob], kept across reboots).
 *
 * Every trigger only calls [PolicyRepository.reconcile], which needs no parent session, can only
 * re-apply restrictions the parent already made, and does nothing during recovery or when
 * LifeLens is not Device Owner. Triggers that overlap are serialized by the policy lock.
 */
@Singleton
class RestrictionGuard @Inject constructor(
    private val policyRepository: PolicyRepository,
    @param:ApplicationScope private val appScope: CoroutineScope,
) {
    private var packageReceiver: BroadcastReceiver? = null

    /** Called once from Application.onCreate. */
    fun start(context: Context) {
        val app = context.applicationContext
        schedulePeriodicCheck(app)
        registerPackageReceiver(app)
    }

    suspend fun check(trigger: String) {
        LifeLensLog.i(TAG, "Restriction check: $trigger")
        policyRepository.reconcile()
    }

    fun checkAsync(trigger: String, onDone: () -> Unit = {}) {
        appScope.launch {
            try {
                check(trigger)
            } finally {
                onDone()
            }
        }
    }

    private fun schedulePeriodicCheck(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, RestrictionCheckJob::class.java))
            .setPeriodic(TimeUnit.MINUTES.toMillis(PERIOD_MINUTES))
            .setPersisted(true) // survives reboot; needs RECEIVE_BOOT_COMPLETED
            .build()
        val result = scheduler.schedule(job)
        LifeLensLog.i(TAG, "Periodic restriction check scheduled: ${result == JobScheduler.RESULT_SUCCESS}")
    }

    private fun registerPackageReceiver(context: Context) {
        if (packageReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val pkg = intent.data?.schemeSpecificPart ?: return
                val pending = goAsync()
                checkAsync("${intent.action?.substringAfterLast('.')} $pkg") { pending.finish() }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        // System broadcasts still arrive with NOT_EXPORTED; other apps can't send fake ones.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        packageReceiver = receiver
    }

    companion object {
        private const val TAG = "RestrictionGuard"
        const val JOB_ID = 4201
        /** JobScheduler's minimum period. */
        const val PERIOD_MINUTES = 15L

        fun from(context: Context): RestrictionGuard =
            EntryPointAccessors.fromApplication(context.applicationContext, GuardEntryPoint::class.java).restrictionGuard()
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface GuardEntryPoint {
    fun restrictionGuard(): RestrictionGuard
}
