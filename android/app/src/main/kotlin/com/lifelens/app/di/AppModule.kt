package com.lifelens.app.di

import android.content.Context
import com.lifelens.app.BuildConfig
import com.lifelens.core.common.time.Clock
import com.lifelens.core.common.time.ElapsedClock
import com.lifelens.core.database.AppPolicyDao
import com.lifelens.core.database.AuditLogDao
import com.lifelens.core.database.HardeningLedgerDao
import com.lifelens.core.database.LifeLensDatabase
import com.lifelens.core.database.RecoveryStateDao
import com.lifelens.core.database.SuspensionLedgerDao
import com.lifelens.core.security.auth.ParentAuthenticator
import com.lifelens.core.security.auth.ParentSecurity
import com.lifelens.core.security.session.ParentSessionGate
import com.lifelens.core.security.session.ParentSessionManager
import com.lifelens.device.inventory.AppInventory
import com.lifelens.device.inventory.UsageAccessChecker
import com.lifelens.device.inventory.UsageStatsReader
import com.lifelens.device.policy.DeviceOwnerController
import com.lifelens.device.policy.DeviceOwnerStatus
import com.lifelens.device.policy.DpmDeviceOwnerController
import com.lifelens.device.policy.SystemProtectedPackageProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import com.lifelens.core.common.log.LifeLensLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/** True only in release builds: device hardening may be turned on (BuildConfig.HARDENING_AVAILABLE). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class HardeningAllowed

/**
 * All wiring lives here. Library modules (:device:*, :core:*) are plain Kotlin with no DI
 * framework dependency, which keeps them testable and reusable.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides @Singleton
    fun database(@ApplicationContext context: Context): LifeLensDatabase = LifeLensDatabase.create(context)

    @Provides
    fun appPolicyDao(db: LifeLensDatabase): AppPolicyDao = db.appPolicyDao()

    @Provides
    fun auditLogDao(db: LifeLensDatabase): AuditLogDao = db.auditLogDao()

    @Provides
    fun suspensionLedgerDao(db: LifeLensDatabase): SuspensionLedgerDao = db.suspensionLedgerDao()

    @Provides
    fun recoveryStateDao(db: LifeLensDatabase): RecoveryStateDao = db.recoveryStateDao()

    @Provides
    fun hardeningLedgerDao(db: LifeLensDatabase): HardeningLedgerDao = db.hardeningLedgerDao()

    @Provides @HardeningAllowed
    fun hardeningAllowed(): Boolean = BuildConfig.HARDENING_AVAILABLE

    /** Write access to Device Owner APIs. Only the policy layer may inject this (see ArchitectureTest). */
    @Provides @Singleton
    fun deviceOwnerController(@ApplicationContext context: Context): DeviceOwnerController =
        DpmDeviceOwnerController(context, SystemProtectedPackageProvider(context))

    /** Read-only view for screens: the same instance, typed so it cannot change anything. */
    @Provides
    fun deviceOwnerStatus(controller: DeviceOwnerController): DeviceOwnerStatus = controller

    @Provides @Singleton
    fun parentSecurity(@ApplicationContext context: Context): ParentSecurity = ParentSecurity.create(context)

    @Provides
    fun parentAuthenticator(security: ParentSecurity): ParentAuthenticator = security.authenticator

    @Provides
    fun parentSessionManager(security: ParentSecurity): ParentSessionManager = security.sessions

    @Provides
    fun parentSessionGate(security: ParentSecurity): ParentSessionGate = security.sessions

    @Provides @Singleton
    fun appInventory(@ApplicationContext context: Context): AppInventory = AppInventory(context)

    @Provides @Singleton
    fun usageAccessChecker(@ApplicationContext context: Context): UsageAccessChecker = UsageAccessChecker(context)

    @Provides @Singleton
    fun usageStatsReader(@ApplicationContext context: Context, checker: UsageAccessChecker, clock: Clock): UsageStatsReader =
        UsageStatsReader(context, checker, clock)

    @Provides
    fun clock(): Clock = Clock.SYSTEM

    @Provides
    fun elapsedClock(): ElapsedClock = ElapsedClock.SYSTEM

    @Provides @IoDispatcher
    fun ioDispatcher(): CoroutineDispatcher = Dispatchers.IO

    /**
     * Long-lived work (e.g. startup reconcile). An uncaught exception is logged instead of
     * crashing the process, which would otherwise repeat on every launch.
     */
    @Provides @Singleton @ApplicationScope
    fun applicationScope(@IoDispatcher io: CoroutineDispatcher): CoroutineScope =
        CoroutineScope(
            SupervisorJob() + io + CoroutineExceptionHandler { _, e ->
                LifeLensLog.e("AppScope", "Uncaught exception in application scope", e)
            },
        )
}
