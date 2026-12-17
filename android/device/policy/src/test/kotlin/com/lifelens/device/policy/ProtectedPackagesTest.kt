package com.lifelens.device.policy

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ProtectedPackagesTest {

    @Test
    fun `own package and the always-protected list are included`() {
        val result = ProtectedPackages.compute("com.lifelens.app", emptyList())

        assertTrue("com.lifelens.app" in result)
        assertTrue(result.containsAll(ProtectedPackages.ALWAYS))
    }

    @Test
    fun `resolved defaults are added and null or blank entries ignored`() {
        val result = ProtectedPackages.compute(
            "com.lifelens.app",
            listOf("com.example.launcher", null, "", "com.example.dialer"),
        )

        assertTrue("com.example.launcher" in result)
        assertTrue("com.example.dialer" in result)
        assertFalse("" in result)
    }
}
