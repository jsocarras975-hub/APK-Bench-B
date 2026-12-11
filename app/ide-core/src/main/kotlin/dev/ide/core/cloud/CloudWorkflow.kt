package dev.ide.core.cloud

import dev.ide.core.cloud.CloudBuildAdvisor.Framework

/**
 * The GitHub Actions workflow a cloud build pushes next to the project: the project's own Gradle (or a stock
 * one when it has no wrapper) on a full Linux machine with the Android SDK, so anything Gradle can build
 * builds — native code, Gradle plugins, custom tasks, Flutter and React Native included. AGP downloads the
 * platform, build-tools, NDK and CMake versions the project names by itself once the SDK licenses are
 * accepted, which `setup-android` does.
 *
 * Every action is pinned to a major version; the file is regenerated on every cloud build, so a newer app
 * release updates it.
 */
object CloudWorkflow {

    const val PATH = ".github/workflows/apk-bench-cloud.yml"
    const val BRANCH = "apk-bench-cloud"
    const val ARTIFACT = "apk-bench-outputs"

    fun render(plan: CloudBuildPlan): String = buildString {
        val dir = plan.gradleDir.ifEmpty { "." }
        appendLine("# Written by APK Bench-B for a cloud build. It is replaced on every cloud build — edit the project, not this.")
        appendLine("name: APK Bench-B cloud build")
        appendLine("on:")
        appendLine("  push:")
        appendLine("    branches: [$BRANCH]")
        appendLine("  workflow_dispatch:")
        appendLine("concurrency:")
        appendLine("  group: apk-bench-cloud")
        appendLine("  cancel-in-progress: true")
        appendLine("jobs:")
        appendLine("  build:")
        appendLine("    runs-on: ubuntu-latest")
        appendLine("    timeout-minutes: 90")
        appendLine("    env:")
        appendLine("      GRADLE_OPTS: -Dorg.gradle.daemon=false -Dorg.gradle.jvmargs=-Xmx4g")
        appendLine("    steps:")
        appendLine("      - uses: actions/checkout@v4")
        appendLine("        with:")
        appendLine("          submodules: recursive")
        appendLine("      - uses: actions/setup-java@v4")
        appendLine("        with:")
        appendLine("          distribution: temurin")
        appendLine("          java-version: '${plan.javaVersion}'")
        appendLine("      - uses: android-actions/setup-android@v3")
        appendLine("      - uses: gradle/actions/setup-gradle@v4")
        if (!plan.hasWrapper) {
            appendLine("        with:")
            appendLine("          gradle-version: '${plan.gradleVersion}'")
        }
        when (plan.framework) {
            Framework.FLUTTER -> {
                appendLine("      - uses: subosito/flutter-action@v2")
                appendLine("        with:")
                appendLine("          channel: stable")
                appendLine("          cache: true")
                appendLine("      - run: flutter pub get")
                val cmd = when (plan.kind) {
                    CloudBuildKind.DEBUG_APK -> "flutter build apk --debug"
                    CloudBuildKind.RELEASE_APK -> "flutter build apk --release"
                    CloudBuildKind.RELEASE_BUNDLE -> "flutter build appbundle --release"
                }
                appendLine("      - name: Build")
                appendLine("        run: $cmd")
            }
            Framework.REACT_NATIVE -> {
                appendLine("      - uses: actions/setup-node@v4")
                appendLine("        with:")
                appendLine("          node-version: 20")
                val install = when (plan.nodePackageManager) {
                    "yarn" -> "corepack enable && yarn install --frozen-lockfile || yarn install"
                    "pnpm" -> "corepack enable && pnpm install --frozen-lockfile || pnpm install"
                    else -> "npm ci || npm install"
                }
                appendLine("      - run: $install")
                gradleStep(plan, dir)
            }
            Framework.GRADLE -> gradleStep(plan, dir)
        }
        appendLine("      - uses: actions/upload-artifact@v4")
        appendLine("        with:")
        appendLine("          name: $ARTIFACT")
        appendLine("          if-no-files-found: error")
        appendLine("          retention-days: 7")
        appendLine("          path: |")
        appendLine("            **/outputs/**/*.apk")
        appendLine("            **/outputs/**/*.aab")
        appendLine("            **/outputs/mapping/**/mapping.txt")
        appendLine("            !**/node_modules/**")
    }

    private fun StringBuilder.gradleStep(plan: CloudBuildPlan, dir: String) {
        appendLine("      - name: Build")
        appendLine("        working-directory: $dir")
        appendLine("        run: |")
        if (plan.hasWrapper) {
            appendLine("          chmod +x ./gradlew")
            appendLine("          ./gradlew ${plan.gradleTask} --stacktrace")
        } else {
            appendLine("          gradle ${plan.gradleTask} --stacktrace")
        }
    }
}
