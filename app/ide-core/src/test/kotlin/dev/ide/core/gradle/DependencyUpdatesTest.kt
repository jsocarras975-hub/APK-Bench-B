package dev.ide.core.gradle

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Dependency updates: version comparison, stable filtering, and the update list. */
class DependencyUpdatesTest {

    @Test
    fun compareVersionsOrdersReleasesAndPrereleases() {
        assertTrue(DependencyUpdates.compareVersions("1.0.1", "1.0.0") > 0)
        assertTrue(DependencyUpdates.compareVersions("1.10.0", "1.9.0") > 0)
        assertTrue(DependencyUpdates.compareVersions("2.0.0", "1.99.99") > 0)
        assertEquals(0, DependencyUpdates.compareVersions("1.0.0", "1.0.0"))
        assertTrue(DependencyUpdates.compareVersions("1.0.0", "1.0.0-rc1") > 0)
        assertTrue(DependencyUpdates.compareVersions("1.0.0-rc2", "1.0.0-rc1") > 0)
        assertTrue(DependencyUpdates.compareVersions("1.0.0-beta.2", "1.0.0-beta.1") > 0)
        assertTrue(DependencyUpdates.compareVersions("1.0", "1.0.0") < 0)
    }

    @Test
    fun isStableRejectsPrereleasesAndSnapshots() {
        assertTrue(DependencyUpdates.isStable("1.0.0"))
        assertTrue(DependencyUpdates.isStable("2.60.1"))
        assertFalse(DependencyUpdates.isStable("1.0.0-rc1"))
        assertFalse(DependencyUpdates.isStable("1.0.0-beta.2"))
        assertFalse(DependencyUpdates.isStable("1.0.0-alpha01"))
        assertFalse(DependencyUpdates.isStable("1.0.0-SNAPSHOT"))
        assertFalse(DependencyUpdates.isStable("1.0.0-dev1"))
    }

    @Test
    fun latestNewerOffersOnlyStableToStable() {
        val published = listOf("1.0.0", "1.1.0", "1.2.0-rc1", "1.2.0", "2.0.0-alpha1")
        assertEquals("1.2.0", DependencyUpdates.latestNewer(published, "1.0.0"))
        assertNull(DependencyUpdates.latestNewer(published, "1.2.0"))
        // A pre-release track offers its own newer pre-releases…
        assertEquals("1.0.0-rc2", DependencyUpdates.latestNewer(listOf("1.0.0-rc2"), "1.0.0-rc1"))
        // …but a stable install is never offered a pre-release.
        assertNull(DependencyUpdates.latestNewer(listOf("1.0.0-rc2", "1.1.0-alpha1"), "1.0.0"))
    }

    @Test
    fun findUpdatesListsOnlyOutdatedLibraries() {
        val declared = listOf(
            DependencyUpdates.DeclaredDependency("com.example:one:1.0.0", "com.example", "one", "1.0.0", "implementation"),
            DependencyUpdates.DeclaredDependency("com.example:two:2.0.0", "com.example", "two", "2.0.0", "implementation"),
            DependencyUpdates.DeclaredDependency("com.example:three:1.0.0", "com.example", "three", "1.0.0", "api"),
        )
        val published = mapOf(
            "com.example:one:1.0.0" to listOf("1.0.0", "1.1.0"),
            "com.example:two:2.0.0" to listOf("2.0.0"),
            // "three" has no published versions: offline, or an unknown artifact — not listed.
        )
        val updates = DependencyUpdates.findUpdates(declared, published)
        assertEquals(1, updates.size)
        assertEquals("com.example:one:1.0.0", updates[0].coordinate)
        assertEquals("1.0.0", updates[0].currentVersion)
        assertEquals("1.1.0", updates[0].latestVersion)
        assertEquals("implementation", updates[0].scope)
    }
}
