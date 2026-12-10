package dev.ide.core.project

import kotlin.test.Test
import kotlin.test.assertEquals

/** Build variants come from the one-tap task ids, with picker labels. */
class BuildVariantsTest {

    @Test
    fun variantsFromTaskIds() {
        val ids = listOf(
            "androidRun:app:freeDebug",
            "assemble:app:freeDebug",
            "assemble:app:freeRelease",
            "assemble:app:paidDebug",
            "assemble:app:paidRelease",
            "bundle:app:freeRelease",
            "test:app:freeDebug",
            "build:app",
        )
        assertEquals(
            listOf("freeDebug", "freeRelease", "paidDebug", "paidRelease"),
            BuildVariants.fromTaskIds(ids),
        )
    }

    @Test
    fun singleVariantProjectHasOne() {
        assertEquals(
            listOf("debug"),
            BuildVariants.fromTaskIds(listOf("androidRun:app:debug", "assemble:app:debug")),
        )
        assertEquals(emptyList(), BuildVariants.fromTaskIds(listOf("build:app", "run:app")))
    }

    @Test
    fun labelsSplitFlavorAndBuildType() {
        assertEquals("free · Debug", BuildVariants.labelFor("freeDebug"))
        assertEquals("paid · Release", BuildVariants.labelFor("paidRelease"))
        assertEquals("Debug", BuildVariants.labelFor("debug"))
        assertEquals("Release", BuildVariants.labelFor("release"))
    }
}
