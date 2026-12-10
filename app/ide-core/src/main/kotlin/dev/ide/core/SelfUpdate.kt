package dev.ide.core

import dev.ide.core.gradle.DependencyUpdates
import dev.ide.vcs.ForgeRelease

/**
 * Self-update: check the repository's GitHub releases for a newer APK Bench-B, and — only when the
 * user taps it — download and install it.
 *
 * Check-only until the user taps: nothing is downloaded by checking, and nothing is ever installed
 * without a tap. The release must carry an `.apk` asset; a release with no APK is reported as having
 * nothing to install.
 *
 * Honest limit: the repository has no GitHub releases yet (the release workflow uploads an artifact,
 * it does not publish a release), so the check reports "no release published yet" until the first
 * release is published with an APK attached.
 */
object SelfUpdate {

    /** The repository the app updates itself from — its own repository. */
    const val REPO_OWNER: String = "jsocarras975-hub"

    /** The repository the app updates itself from — its own repository. */
    const val REPO_NAME: String = "APK-Bench-B"

    /** The release tag this build came from. */
    const val CURRENT_TAG: String = "v1.0.1"

    /** What the last check found. */
    data class UpdateCheck(
        /** The newest release tag, or null when no release is published yet. */
        val latestTag: String?,
        /** The APK asset's download URL, or null when the release carries no APK. */
        val apkUrl: String?,
        /** The APK asset's file name, for the download and the install prompt. */
        val apkName: String?,
        /** True when [latestTag] is newer than [CURRENT_TAG] and there is an APK to install. */
        val isNewer: Boolean = false,
    )

    /** The check result for [release] (null when no release is published yet). */
    fun check(release: ForgeRelease?): UpdateCheck {
        if (release == null) return UpdateCheck(latestTag = null, apkUrl = null, apkName = null)
        val apk = release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
        return UpdateCheck(
            latestTag = release.tagName,
            apkUrl = apk?.downloadUrl?.takeIf { it.isNotBlank() },
            apkName = apk?.name,
            isNewer = isNewer(release.tagName, CURRENT_TAG) && apk != null,
        )
    }

    /** True when [latestTag] names a newer release than [currentTag] (`v1.1.0` vs `v1.0.1`). */
    fun isNewer(latestTag: String, currentTag: String): Boolean =
        DependencyUpdates.compareVersions(latestTag.trimStart('v', 'V'), currentTag.trimStart('v', 'V')) > 0

    /** The file name the downloaded APK is saved under. */
    fun downloadFileName(tag: String, apkName: String?): String =
        apkName?.takeIf { it.isNotBlank() } ?: "apk-bench-b-$tag.apk"
}
