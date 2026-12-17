package com.lifelens.app

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lifelens.device.policy.DpmDeviceOwnerController
import com.lifelens.device.policy.RejectionReason
import com.lifelens.device.policy.SuspensionOutcome
import com.lifelens.device.policy.SuspensionState
import com.lifelens.device.policy.SystemProtectedPackageProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs against the REAL DevicePolicyManager. Preconditions (see tools/run-device-owner-tests.ps1):
 *  1. LifeLens debug build installed and set as Device Owner.
 *  2. :testtarget installed.
 * This test fails, rather than skips, when a precondition is missing, so a green run always
 * means the OS actually suspended and unsuspended the package.
 */
@RunWith(AndroidJUnit4::class)
class DeviceOwnerSuspensionTest {

    private lateinit var context: Context
    private lateinit var controller: DpmDeviceOwnerController
    private var targetWasSuspended = false

    @Before
    fun preconditions() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        controller = DpmDeviceOwnerController(context, SystemProtectedPackageProvider(context))
        assertTrue("LifeLens is not Device Owner. Run tools/provision-emulator.ps1 first.", controller.isDeviceOwner())
        try {
            context.packageManager.getApplicationInfo(TARGET, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            fail("$TARGET is not installed. Install the :testtarget APK first.")
        }
        // Remember the device's real state so the test leaves it as it found it.
        targetWasSuspended = controller.suspensionState(TARGET) == SuspensionState.Suspended
    }

    @After
    fun restoreState() {
        if (controller.isDeviceOwner()) controller.setSuspended(listOf(TARGET), suspended = targetWasSuspended)
    }

    @Test
    fun suspendAndUnsuspend_changesRealPackageState() {
        val suspend = controller.setSuspended(listOf(TARGET), suspended = true)
        assertEquals(SuspensionOutcome.Completed(setOf(TARGET), emptyMap()), suspend)
        assertEquals(SuspensionState.Suspended, controller.suspensionState(TARGET))
        // Independent check through PackageManager, not through DevicePolicyManager.
        assertTrue("FLAG_SUSPENDED not set by the OS", isSuspendedPerPackageManager(TARGET))

        val unsuspend = controller.setSuspended(listOf(TARGET), suspended = false)
        assertEquals(SuspensionOutcome.Completed(setOf(TARGET), emptyMap()), unsuspend)
        assertEquals(SuspensionState.NotSuspended, controller.suspensionState(TARGET))
        assertFalse("FLAG_SUSPENDED still set", isSuspendedPerPackageManager(TARGET))
    }

    @Test
    fun defaultLauncher_isNeverSuspended() {
        val launcher = context.packageManager
            .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
        assertNotNull("No default launcher resolved", launcher)

        val outcome = controller.setSuspended(listOf(launcher!!), suspended = true)

        assertEquals(SuspensionOutcome.Completed(emptySet(), mapOf(launcher to RejectionReason.PROTECTED_PACKAGE)), outcome)
        assertFalse(isSuspendedPerPackageManager(launcher))
    }

    @Test
    fun lifeLensItself_isNeverSuspended() {
        val outcome = controller.setSuspended(listOf(context.packageName), suspended = true)

        assertEquals(
            SuspensionOutcome.Completed(emptySet(), mapOf(context.packageName to RejectionReason.PROTECTED_PACKAGE)),
            outcome,
        )
    }

    private fun isSuspendedPerPackageManager(pkg: String): Boolean =
        context.packageManager.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_SUSPENDED != 0

    private companion object {
        const val TARGET = "com.lifelens.testtarget"
    }
}
