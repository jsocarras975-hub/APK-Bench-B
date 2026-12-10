package dev.ide.core

import dev.ide.vcs.ForgeRelease
import dev.ide.vcs.ForgeReleaseAsset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Self-update: tag comparison and the check result for a release. */
class SelfUpdateTest {

    @Test
    fun isNewerComparesReleaseTags() {
        assertTrue(SelfUpdate.isNewer("v1.1.0", "v1.0.1"))
        assertTrue(SelfUpdate.isNewer("v1.0.2", "v1.0.1"))
        assertFalse(SelfUpdate.isNewer("v1.0.1", "v1.0.1"))
        assertFalse(SelfUpdate.isNewer("v1.0.0", "v1.0.1"))
        assertTrue(SelfUpdate.isNewer("1.1.0", "v1.0.1"))
    }

    @Test
    fun checkFindsTheApkAsset() {
        val release = ForgeRelease(
            tagName = "v1.1.0",
            assets = listOf(
                ForgeReleaseAsset(name = "checksums.txt", downloadUrl = "https://example.com/checksums.txt"),
                ForgeReleaseAsset(name = "apk-bench-b-v1.1.0.apk", downloadUrl = "https://example.com/app.apk"),
            ),
        )
        val check = SelfUpdate.check(release)
        assertEquals("v1.1.0", check.latestTag)
        assertEquals("https://example.com/app.apk", check.apkUrl)
        assertEquals("apk-bench-b-v1.1.0.apk", check.apkName)
        assertTrue(check.isNewer)
    }

    @Test
    fun checkIsNotNewerWithoutAnApkOrWithoutARelease() {
        val noApk = ForgeRelease(tagName = "v1.1.0", assets = listOf(ForgeReleaseAsset(name = "notes.txt")))
        val checkNoApk = SelfUpdate.check(noApk)
        assertEquals("v1.1.0", checkNoApk.latestTag)
        assertNull(checkNoApk.apkUrl)
        assertFalse(checkNoApk.isNewer)

        val noRelease = SelfUpdate.check(null)
        assertNull(noRelease.latestTag)
        assertNull(noRelease.apkUrl)
        assertFalse(noRelease.isNewer)

        val same = ForgeRelease(
            tagName = "v1.0.1",
            assets = listOf(ForgeReleaseAsset(name = "app.apk", downloadUrl = "https://example.com/app.apk")),
        )
        assertFalse(SelfUpdate.check(same).isNewer)
    }

    @Test
    fun downloadFileNameFallsBackToTag() {
        assertEquals("apk-bench-b-v1.1.0.apk", SelfUpdate.downloadFileName("v1.1.0", null))
        assertEquals("app.apk", SelfUpdate.downloadFileName("v1.1.0", "app.apk"))
    }
}
