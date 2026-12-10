package dev.ide.core.project

/**
 * Build variants (debug/release + product flavors) for the one-tap build screen's picker.
 *
 * The variants come from the one-tap task ids the engine already lists (`assemble:<module>:<variant>`,
 * `bundle:<module>:<variant>`): a variant is the last segment, and it always ends in Debug or Release.
 * Pure string logic, so it is tested without a project.
 */
object BuildVariants {

    /** The variant names (`freeDebug`, `paidRelease`, …) in [taskIds], each once, in order. */
    fun fromTaskIds(taskIds: List<String>): List<String> =
        taskIds.mapNotNull { id ->
            val parts = id.split(":")
            if (parts.size != 3) return@mapNotNull null
            if (parts[0] != "assemble" && parts[0] != "bundle") return@mapNotNull null
            val variant = parts[2]
            if (!variant.endsWith("Debug", ignoreCase = true) && !variant.endsWith("Release", ignoreCase = true)) {
                return@mapNotNull null
            }
            variant
        }.distinct()

    /** The label the picker shows for [variant]: `freeDebug` → "free · Debug", `debug` → "Debug". */
    fun labelFor(variant: String): String {
        val buildType = when {
            variant.endsWith("Debug", ignoreCase = true) -> "Debug"
            variant.endsWith("Release", ignoreCase = true) -> "Release"
            else -> ""
        }
        val flavor = variant.dropLast(buildType.length)
        return when {
            flavor.isEmpty() && buildType.isEmpty() -> variant.replaceFirstChar { it.uppercase() }
            flavor.isEmpty() -> buildType
            buildType.isEmpty() -> flavor
            else -> "$flavor · $buildType"
        }
    }
}
