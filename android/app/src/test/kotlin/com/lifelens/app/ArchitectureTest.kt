package com.lifelens.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Keeps the authentication boundary real: only the policy layer (PolicyRepository and
 * RecoveryCoordinator) can change OS state, and only recovery can give up Device Owner.
 *
 * Screens and other code get the read-only DeviceOwnerStatus. If a new class injects
 * DeviceOwnerController or calls setSuspended directly, it would bypass the parent-session
 * check in PolicyRepository, so this test fails the build. Adding a file to an allow-list here
 * is a security decision and should be reviewed as one.
 */
class ArchitectureTest {

    private val mainSources = File("src/main/kotlin").also {
        check(it.isDirectory) { "run from the :app module directory; not found: ${it.absolutePath}" }
    }

    private val sources: Map<String, String> =
        mainSources.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .associate { it.relativeTo(mainSources).invariantSeparatorsPath to it.readText() }

    private fun filesMatching(regex: Regex): Set<String> =
        sources.filter { (_, text) -> regex.containsMatchIn(stripComments(text)) }.keys

    @Test
    fun `sources were found`() {
        assertTrue("expected Kotlin sources under ${mainSources.absolutePath}", sources.size >= 10)
    }

    @Test
    fun `only the policy layer and DI wiring know the write interface`() {
        assertEquals(
            setOf(POLICY_REPOSITORY, RECOVERY_COORDINATOR, APP_MODULE),
            filesMatching(Regex("""\bDeviceOwnerController\b""")),
        )
    }

    @Test
    fun `only the policy layer changes suspension state`() {
        assertEquals(setOf(POLICY_REPOSITORY, RECOVERY_COORDINATOR), filesMatching(Regex("""\bsetSuspended\s*\(""")))
    }

    @Test
    fun `only the policy layer changes uninstall blocks`() {
        assertEquals(setOf(POLICY_REPOSITORY, RECOVERY_COORDINATOR), filesMatching(Regex("""\bsetUninstallBlocked\s*\(""")))
    }

    @Test
    fun `only the policy layer changes device hardening`() {
        assertEquals(setOf(POLICY_REPOSITORY, RECOVERY_COORDINATOR), filesMatching(Regex("""\bsetHardening\s*\(""")))
        assertEquals(emptySet<String>(), filesMatching(Regex("""\baddUserRestriction\b|\bsetPermittedInputMethods\b|\bsetPermittedAccessibilityServices\b""")))
    }

    @Test
    fun `factory reset is never blocked, so it stays the last-resort recovery`() {
        // Checked in every module's main sources, comments included: there is no legitimate use.
        val root = mainSources.absoluteFile.parentFile.parentFile.parentFile.parentFile // android/
        val hits = root.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".gradle" }
            .filter { it.isFile && it.extension == "kt" && "${File.separator}src${File.separator}main${File.separator}" in it.path }
            .filter { "DISALLOW_FACTORY_RESET" in it.readText() || "no_factory_reset" in it.readText() }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .toSet()
        assertEquals(emptySet<String>(), hits)
    }

    @Test
    fun `PINs are never typed on a keyboard app`() {
        // Number keyboards are what a PIN text field would use; PINs go through PinEntry instead.
        assertEquals(emptySet<String>(), filesMatching(Regex("""\bKeyboardType\.(NumberPassword|Number|Phone)\b""")))
        // The only text field for a secret is the recovery-code field.
        assertEquals(setOf(SECRET_UI), filesMatching(Regex("""\bPasswordVisualTransformation\b""")))
    }

    @Test
    fun `only the recovery flow can give up Device Owner`() {
        assertEquals(setOf(RECOVERY_COORDINATOR), filesMatching(Regex("""\bclearDeviceOwner\s*\(|\bclearDeviceOwnerApp\b|\bremoveActiveAdmin\b""")))
    }

    @Test
    fun `only DI wiring constructs the real controller`() {
        assertEquals(setOf(APP_MODULE), filesMatching(Regex("""\bDpmDeviceOwnerController\b""")))
    }

    @Test
    fun `the app never talks to DevicePolicyManager directly`() {
        assertEquals(emptySet<String>(), filesMatching(Regex("""\bDevicePolicyManager\b|\bsetPackagesSuspended\b""")))
    }

    @Test
    fun `view models only receive the read-only status`() {
        val viewModels = sources.filterKeys { it.endsWith("ViewModel.kt") }
        assertTrue("no view models found", viewModels.isNotEmpty())
        viewModels.forEach { (path, text) ->
            assertTrue("$path must not reference DeviceOwnerController", "DeviceOwnerController" !in stripComments(text))
        }
    }

    /** Ignore mentions in comments and KDoc, so documentation cannot trip or hide a violation. */
    private fun stripComments(text: String): String =
        text.replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""//[^\n]*"""), "")

    private companion object {
        const val POLICY_REPOSITORY = "com/lifelens/app/data/PolicyRepository.kt"
        const val RECOVERY_COORDINATOR = "com/lifelens/app/data/RecoveryCoordinator.kt"
        const val SECRET_UI = "com/lifelens/app/ui/parent/SecretUi.kt"
        const val APP_MODULE = "com/lifelens/app/di/AppModule.kt"
    }
}
