package dev.ide.core.gradle

/**
 * Dependency updates: which declared libraries have a newer version, and which one to offer.
 *
 * Pure version comparison, no network: the caller supplies the published versions (from
 * `availableVersions`, which already reads the repository index), and this picks the newest stable one
 * newer than the declared version. A library on a pre-release stays on pre-releases of the same track;
 * a library on a stable release is never offered a pre-release.
 */
object DependencyUpdates {

    /** One declared library, in the shape the check needs. */
    data class DeclaredDependency(
        val coordinate: String,
        val group: String,
        val name: String,
        val version: String,
        val scope: String,
        val exclusions: List<String> = emptyList(),
    )

    /** One outdated library and the version one tap updates it to. */
    data class DependencyUpdate(
        val coordinate: String,
        val group: String,
        val name: String,
        val currentVersion: String,
        val latestVersion: String,
        val scope: String,
        val exclusions: List<String> = emptyList(),
    )

    /**
     * The updates among [declared], given the published versions of each coordinate in
     * [publishedByCoordinate] (newest-first, as `availableVersions` returns them). A library with no
     * published versions, or none newer than its declared one, is not listed.
     */
    fun findUpdates(
        declared: List<DeclaredDependency>,
        publishedByCoordinate: Map<String, List<String>>,
    ): List<DependencyUpdate> = declared.mapNotNull { dep ->
        val published = publishedByCoordinate[dep.coordinate].orEmpty()
        val latest = latestNewer(published, dep.version) ?: return@mapNotNull null
        DependencyUpdate(
            coordinate = dep.coordinate,
            group = dep.group,
            name = dep.name,
            currentVersion = dep.version,
            latestVersion = latest,
            scope = dep.scope,
            exclusions = dep.exclusions,
        )
    }

    /** The newest version in [versions] that is newer than [current], or null when there is none. */
    fun latestNewer(versions: List<String>, current: String): String? {
        val allowPrerelease = !isStable(current)
        return versions
            .filter { (allowPrerelease || isStable(it)) && compareVersions(it, current) > 0 }
            .maxWithOrNull(::compareVersions)
    }

    /** True when [version] is a stable release: no pre-release qualifier and no SNAPSHOT. */
    fun isStable(version: String): Boolean {
        val lower = version.lowercase()
        if ("snapshot" in lower) return false
        return splitPreRelease(version).second == null
    }

    /** -1 when [a] is older than [b], 0 when equal, 1 when newer. */
    fun compareVersions(a: String, b: String): Int {
        val (aCore, aPre) = splitPreRelease(a)
        val (bCore, bPre) = splitPreRelease(b)
        val core = compareSegments(aCore.split('.', '-'), bCore.split('.', '-'))
        if (core != 0) return core
        // A release outranks its own pre-releases: 1.0.0 > 1.0.0-rc1.
        return when {
            aPre == null && bPre == null -> 0
            aPre == null -> 1
            bPre == null -> -1
            else -> compareSegments(aPre.split('.', '-'), bPre.split('.', '-'))
        }
    }

    /** The core version and its pre-release qualifier (null for a stable release). */
    fun splitPreRelease(version: String): Pair<String, String?> {
        // The qualifier starts at the first `-` followed by a letter: 1.0.0-rc1, 2.1.0-beta.2.
        // A `-` followed by a digit is part of the core (rare, e.g. date-based versions).
        var i = 0
        while (i < version.length) {
            if (version[i] == '-' && i + 1 < version.length && version[i + 1].isLetter()) {
                return version.substring(0, i) to version.substring(i + 1)
            }
            i++
        }
        return version to null
    }

    /** Segment-wise comparison: numeric segments compare as numbers, the rest as text. A version that runs
     *  out of segments first is older (1.0 < 1.0.1). */
    private fun compareSegments(a: List<String>, b: List<String>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrNull(i) ?: return -1
            val y = b.getOrNull(i) ?: return 1
            val xn = x.toIntOrNull()
            val yn = y.toIntOrNull()
            val c = if (xn != null && yn != null) xn.compareTo(yn) else x.compareTo(y)
            if (c != 0) return c
        }
        return 0
    }
}
