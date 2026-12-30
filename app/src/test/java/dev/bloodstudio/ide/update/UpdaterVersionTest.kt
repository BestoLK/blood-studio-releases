package dev.bloodstudio.ide.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterVersionTest {
    private fun v(s: String): Version = Updater.parseVersion(s)!!

    @Test fun parsesVersionsAndStripsDebugSuffix() {
        assertEquals(Version(listOf(0, 3, 0), null), v("0.3.0-debug"))
        assertEquals(Version(listOf(1, 2, 3), null), v("v1.2.3"))
        assertEquals(Version(listOf(0, 4, 0), listOf("beta", "1")), v("v0.4.0-beta.1"))
        assertNull(Updater.parseVersion("not-a-version"))
    }

    @Test fun ordersStableAndPrereleases() {
        assertTrue(v("0.4.0") > v("0.3.0"))
        assertTrue(v("0.4.0") > v("0.4.0-beta.2"))
        assertTrue(v("0.4.0-beta.2") > v("0.4.0-beta.1"))
        assertTrue(v("0.4.0-beta.10") > v("0.4.0-beta.2"))
        assertTrue(v("0.4.0-rc.1") > v("0.4.0-beta.9"))
        assertFalse(v("0.3.0") > v("0.3.0-debug"))
    }

    @Test fun updateComparisonChannels() {
        // Stable current, beta available: only offered when prereleases are enabled.
        val stableCurrent = Updater.parseVersion("0.3.0")!!
        val beta = Updater.parseVersion("v0.4.0-beta.1")!!
        assertTrue(beta > stableCurrent)
        // Current beta with the same stable version is considered older than the final release.
        val currentBeta = Updater.parseVersion("0.4.0-beta.1")!!
        val finalRelease = Updater.parseVersion("v0.4.0")!!
        assertTrue(finalRelease > currentBeta)
        assertNotNull(Updater.parseVersion("0.3.0"))
    }
}
