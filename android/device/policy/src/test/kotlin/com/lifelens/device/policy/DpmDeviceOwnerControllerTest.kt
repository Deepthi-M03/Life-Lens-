package com.lifelens.device.policy

import android.app.Application
import android.app.admin.DevicePolicyManager
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Exercises the controller's decision logic against Robolectric's DevicePolicyManager shadow.
 * This does NOT prove real OS behaviour; that is covered by the instrumented test in :app
 * running on a Device Owner emulator.
 */
@RunWith(RobolectricTestRunner::class)
class DpmDeviceOwnerControllerTest {

    private lateinit var app: Application
    private lateinit var controller: DpmDeviceOwnerController

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        install(TARGET)
        install(PROTECTED)
        controller = DpmDeviceOwnerController(app) { setOf(PROTECTED) }
    }

    @Test
    fun `not device owner - nothing is attempted`() {
        assertFalse(controller.isDeviceOwner())

        val outcome = controller.setSuspended(listOf(TARGET), suspended = true)

        assertEquals(SuspensionOutcome.NotDeviceOwner, outcome)
        assertTrue(controller.suspensionState(TARGET) is SuspensionState.Unknown)
    }

    @Test
    fun `device owner - suspend then unsuspend round trip`() {
        makeDeviceOwner()

        val suspend = controller.setSuspended(listOf(TARGET), suspended = true)
        assertEquals(SuspensionOutcome.Completed(setOf(TARGET), emptyMap()), suspend)
        assertEquals(SuspensionState.Suspended, controller.suspensionState(TARGET))

        val unsuspend = controller.setSuspended(listOf(TARGET), suspended = false)
        assertEquals(SuspensionOutcome.Completed(setOf(TARGET), emptyMap()), unsuspend)
        assertEquals(SuspensionState.NotSuspended, controller.suspensionState(TARGET))
    }

    @Test
    fun `uninstall block - round trip, read back from the OS`() {
        makeDeviceOwner()

        assertEquals(UninstallBlockOutcome.Applied, controller.setUninstallBlocked(TARGET, blocked = true))
        assertEquals(UninstallBlockState.Blocked, controller.uninstallBlockState(TARGET))

        assertEquals(UninstallBlockOutcome.Applied, controller.setUninstallBlocked(TARGET, blocked = false))
        assertEquals(UninstallBlockState.NotBlocked, controller.uninstallBlockState(TARGET))
    }

    @Test
    fun `uninstall block - refused when not device owner, not attempted when not installed`() {
        assertEquals(UninstallBlockOutcome.NotDeviceOwner, controller.setUninstallBlocked(TARGET, blocked = true))
        assertTrue(controller.uninstallBlockState(TARGET) is UninstallBlockState.Unknown)

        makeDeviceOwner()
        assertEquals(UninstallBlockOutcome.NotInstalled, controller.setUninstallBlocked("com.example.absent", blocked = true))
    }

    @Test
    fun `protected packages are refused when suspending`() {
        makeDeviceOwner()

        val outcome = controller.setSuspended(listOf(PROTECTED, TARGET), suspended = true)

        assertEquals(
            SuspensionOutcome.Completed(
                applied = setOf(TARGET),
                rejected = mapOf(PROTECTED to RejectionReason.PROTECTED_PACKAGE),
            ),
            outcome,
        )
        assertEquals(SuspensionState.NotSuspended, controller.suspensionState(PROTECTED))
    }

    @Test
    fun `missing packages are reported as not installed`() {
        makeDeviceOwner()

        val outcome = controller.setSuspended(listOf("com.example.missing"), suspended = true)

        assertEquals(
            SuspensionOutcome.Completed(emptySet(), mapOf("com.example.missing" to RejectionReason.NOT_INSTALLED)),
            outcome,
        )
    }

    @Test
    fun `clearing device owner when not device owner does nothing`() {
        assertEquals(OwnerRemoval.NotDeviceOwner, controller.clearDeviceOwner())
    }

    /**
     * Robolectric's clearDeviceOwnerApp is a no-op, which is exactly the case to guard: the call
     * returns normally but Android still reports Device Owner. That must be reported as a failure,
     * never as success. (The success path needs a real device.)
     */
    @Test
    fun `a removal that Android did not apply is reported as failed`() {
        makeDeviceOwner()

        val result = controller.clearDeviceOwner()

        assertEquals(OwnerRemoval.Failed("still Device Owner after clearDeviceOwnerApp"), result)
        assertTrue(controller.isDeviceOwner())
    }

    @Test
    fun `hardening - each item turns on and off, read back from Android`() {
        makeDeviceOwner()
        // No "starts off" check: Robolectric's shadow starts the permitted-keyboard list as empty,
        // where real Android starts with null (= every keyboard allowed).
        Hardening.entries.forEach { h ->
            assertEquals(h.name, HardeningOutcome.Applied, controller.setHardening(h, on = true))
            assertEquals(h.name, HardeningState.On, controller.hardeningState(h))
            assertEquals(h.name, HardeningOutcome.Applied, controller.setHardening(h, on = false))
            assertEquals(h.name, HardeningState.Off, controller.hardeningState(h))
        }
    }

    @Test
    fun `hardening - nothing is attempted when not device owner`() {
        Hardening.entries.forEach { h ->
            assertEquals(HardeningOutcome.NotDeviceOwner, controller.setHardening(h, on = true))
            assertTrue(controller.hardeningState(h) is HardeningState.Unknown)
        }
    }

    @Test
    fun `hardening never blocks factory reset`() {
        makeDeviceOwner()
        val users = app.getSystemService(UserManager::class.java)
        Hardening.entries.forEach { controller.setHardening(it, on = true) }

        assertFalse(users.hasUserRestriction(UserManager.DISALLOW_FACTORY_RESET))
        assertTrue(users.hasUserRestriction(UserManager.DISALLOW_ADD_USER))
        assertTrue(users.hasUserRestriction(UserManager.DISALLOW_SAFE_BOOT))
        assertTrue(users.hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES))
        // Source check: the factory-reset restriction is never named in the policy module.
        val sources = java.io.File("src/main/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(sources.isNotEmpty())
        sources.forEach { assertFalse(it.name, it.readText().contains("DISALLOW_FACTORY_RESET")) }
    }

    private fun makeDeviceOwner() {
        val dpm = app.getSystemService(DevicePolicyManager::class.java)
        shadowOf(dpm).setDeviceOwner(LifeLensDeviceAdminReceiver.componentName(app))
    }

    private fun install(packageName: String) {
        val info = PackageInfo().apply {
            this.packageName = packageName
            applicationInfo = ApplicationInfo().apply { this.packageName = packageName }
        }
        shadowOf(app.packageManager).installPackage(info)
    }

    private companion object {
        const val TARGET = "com.example.target"
        const val PROTECTED = "com.example.launcher"
    }
}
