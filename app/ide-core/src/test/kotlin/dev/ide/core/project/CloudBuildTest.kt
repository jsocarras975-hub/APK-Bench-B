package dev.ide.core.project

import dev.ide.testkit.withTempDir
import dev.ide.vcs.ForgeWorkflowRun
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.exists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Cloud-build helpers: repository slugs, run matching, artifact extraction. */
class CloudBuildTest {

    @Test
    fun parseRepoAcceptsSlugAndUrl() {
        assertEquals("octo" to "hello", CloudBuild.parseRepo("octo/hello"))
        assertEquals("octo" to "hello", CloudBuild.parseRepo("https://github.com/octo/hello.git"))
        assertEquals("octo" to "hello", CloudBuild.parseRepo("  octo/hello  "))
        assertNull(CloudBuild.parseRepo("octo"))
        assertNull(CloudBuild.parseRepo("octo/hello/extra"))
        assertNull(CloudBuild.parseRepo(""))
    }

    @Test
    fun runForDispatchPicksNewestRunFromThisDispatch() {
        val dispatchedAt = 1_000_000L
        val runs = listOf(
            ForgeWorkflowRun(id = 1, status = "completed", conclusion = "success", createdMs = 900_000L),
            ForgeWorkflowRun(id = 2, status = "in_progress", createdMs = 1_000_100L),
            ForgeWorkflowRun(id = 3, status = "queued", createdMs = 1_000_200L),
        )
        assertEquals(3L, CloudBuild.runForDispatch(runs, dispatchedAt)?.id)
        assertNull(CloudBuild.runForDispatch(runs, 2_000_000L))
        assertNull(CloudBuild.runForDispatch(emptyList(), dispatchedAt))
    }

    @Test
    fun extractApksWritesOnlyApksFlat() = withTempDir { root ->
        val zipBytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("app-debug.apk")); zip.write(byteArrayOf(1, 2, 3)); zip.closeEntry()
                zip.putNextEntry(ZipEntry("nested/app-release.apk")); zip.write(byteArrayOf(4, 5)); zip.closeEntry()
                zip.putNextEntry(ZipEntry("notes.txt")); zip.write(byteArrayOf(6)); zip.closeEntry()
                zip.putNextEntry(ZipEntry("../escape.apk")); zip.write(byteArrayOf(7)); zip.closeEntry()
            }
        }.toByteArray()
        val written = CloudBuild.extractApks(zipBytes, CloudBuild.cloudOutputDir(root))
        // The `../` entry is flattened to a plain file name inside the target directory — it never
        // escapes it — so it lands too; only the non-APK entry is ignored.
        assertEquals(3, written.size)
        assertTrue(written.all { it.exists() && it.startsWith(CloudBuild.cloudOutputDir(root)) })
        assertTrue(written.none { it.toString().contains("notes.txt") })
        assertEquals("cloud", written.first().parent.fileName.toString())
    }

    @Test
    fun extractEmptyZipWritesNothing() = withTempDir { root ->
        val zipBytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { }
        }.toByteArray()
        assertEquals(emptyList(), CloudBuild.extractApks(zipBytes, CloudBuild.cloudOutputDir(root)))
    }
}
