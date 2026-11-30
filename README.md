# APK Bench-B

**Emerald on indigo. Build Android apps on your phone — no computer, no remote build server.**

[![APK build](https://img.shields.io/github/actions/workflow/status/jsocarras975-hub/APK-Bench-B/apk.yml?branch=main&label=APK%20build)](https://github.com/jsocarras975-hub/APK-Bench-B/actions/workflows/apk.yml)
[![Release build](https://img.shields.io/github/actions/workflow/status/jsocarras975-hub/APK-Bench-B/release.yml?branch=main&label=Release%20build)](https://github.com/jsocarras975-hub/APK-Bench-B/actions/workflows/release.yml)
[![Latest release](https://img.shields.io/github/v/release/jsocarras975-hub/APK-Bench-B?display_name=tag&sort=semver)](https://github.com/jsocarras975-hub/APK-Bench-B/releases)
[![License](https://img.shields.io/github/license/jsocarras975-hub/APK-Bench-B)](LICENSE)

APK Bench-B is an Android IDE that runs on Android. Write Kotlin and Java, preview Compose and XML
layouts, and build, sign and install real APKs on the phone itself. It is a fork of
[CodeAssist](https://github.com/tyron12233/CodeAssist) by Tyron, rebranded under the N3xUs Konc3pt'z
studio, with the ads removed and a set of Bench-B features added on top (below).

Bench-B has its own name, icon and application id (`com.n3xus.apkbenchb`), so it installs alongside
CodeAssist — neither app overwrites the other.

## What's new in Bench-B

### Build

- **One-tap zip → APK.** Pick a project `.zip` and Bench-B imports it, builds it and offers the APK —
  no manual setup. A **preflight check** runs before the build and says in plain words if the zip is
  not a Gradle project or has no app module; warnings can be overridden with "Build anyway".
- **Build from a folder or a GitHub clone.** The same one-tap build works on an imported folder, and
  the clone screen offers "Build an APK from this project" right after a successful clone.
- **Release APKs and Play Store bundles.** Build a signed release APK, or an app bundle (`.aab`) for
  Google Play, from the same one-tap screen.
- **Offline dependency cache.** A "Dependency cache" panel in Settings shows the shared cache size
  and can download a project's dependencies ahead of time, so later builds need less internet.
  Libraries that were never cached still need a connection.
- **Low-memory build mode.** On phones with little RAM, build heaps are capped, tasks run one at a
  time and the warm-up compiler is skipped, so builds fit in less memory.

### Signing

- **Keystore manager.** Create signing keys in the app; the one-tap release flow checks for a key
  first and sends you to create one if there is none.
- **Export and backup.** Keystores can be exported through the share sheet, with a plain warning
  that whoever holds the file and its password can sign as you — keep it somewhere safe.

### Help, in plain language

- **Plain-language build errors.** Common build failures are explained in everyday words above the
  full raw log, which is still there untouched when you need it.
- **AI "Suggest a fix".** Under a build error, one tap asks the app's built-in AI assistant to
  suggest a fix. It never applies anything by itself — you read it and decide. (Needs the free AI
  signed in, or your own AI key configured, in Settings → AI.)
- **Crash cards in Logcat.** Known crashes get a plain-language explanation card, with a "Crashes"
  filter chip alongside the usual level and tag filters.

### Library

- **My APKs.** Every one-tap build is recorded with its name and version. Reinstall, share, inspect
  or delete each entry. App bundles are listed too, labelled as bundles.
- **APK inspector.** Open any `.apk` and see its package, version and SDK levels, its permissions
  with plain explanations of what each one means, a size breakdown, and its native libraries and
  Kotlin modules. Share any build with a QR code — the code only opens on the phone that built it;
  use Share to send a file to another phone.

### Backup

- **Full encrypted backup & restore.** One `.benchb` file holds your projects, your My APKs library
  and built files, your signing keystores and your settings, encrypted with a passphrase you type
  (PBKDF2 + AES-256-GCM). The passphrase is never stored. Restoring never overwrites existing
  projects or keystores, and anything skipped is listed in plain words.

### Personal

- **Ready-made templates** in the project gallery: **File Encrypter** (AES-256-GCM file encryption
  with a passphrase), **Password Manager** (one encrypted vault file, tap to copy) and **File Tools**
  (browse, open and delete files in a folder you pick).
- **App icons:** Default (the circuit-B mark), **Circuit** and **Leaf**, in Settings → Appearance.
- **Accents:** Default, **Bench-B** (emerald on dark indigo), **Circuit**, **Leaf**,
  **Midnight Indigo** and **Emerald Pop**, plus editor color schemes to match.
- **GitHub in the app.** Clone repositories, and commit and push from the Git panel with your stored
  credentials.

## The IDE underneath

Everything CodeAssist does is still here:

- Kotlin and Java editing: completion, auto-import, errors as you type with quick fixes, go to
  definition/implementation, reformat and optimize imports.
- Android XML completion and validation for layouts, manifests and resource files.
- Compose `@Preview` functions render next to the code and update as you edit. XML layouts preview
  too, including your own custom views.
- Builds run on the device: aapt2, kotlinc, ecj, D8/R8 and apksigner. Builds are incremental.
- Multi-module projects, build variants, ViewBinding, AIDL, KSP (Room, Hilt) and Firebase's
  `google-services.json`.
- Dependencies from Maven Central, Google's Maven repository, and local JAR and AAR files.
- Import an existing Gradle project, or export a project as a Gradle project to open in Android
  Studio.
- Git: clone, commit, branch, merge, stash and push. With a GitHub sign-in you can clone private
  repositories and open pull requests.
- An optional AI coding agent that uses your own API key (Anthropic, Gemini, OpenAI or OpenRouter).
- A desktop version for Windows and Linux is built from the same code.

## Limitations

- Bench-B does not run Gradle. Build scripts are read when a project is imported (dependencies,
  version catalogs, the common `android {}` options), but Gradle plugins and custom build logic are
  not executed. The importer names every plugin it skips, in plain words.
- Only the bundled Kotlin compiler plugins can run: Compose, kotlinx.serialization, Parcelize,
  All-open, No-arg and Lombok.
- Kotlin support is newer than Java support and has more rough edges.
- Large projects are slow to index and build on phones with little RAM. Low-memory mode helps; it
  does not remove the limit.

## Install

- **[GitHub Releases](https://github.com/jsocarras975-hub/APK-Bench-B/releases):** download the APK
  and install it. Debug builds are also attached to finished
  [Actions runs](https://github.com/jsocarras975-hub/APK-Bench-B/actions/workflows/apk.yml) as the
  `apk-bench-b-debug-apk` artifact.
- Bench-B installs alongside CodeAssist and the Play Store build of CodeAssist — its package name
  (`com.n3xus.apkbenchb`) is different, and its signing key is its own, so updates come from here.

## Build it yourself

GitHub Actions builds the debug APK on every push to `main` (the `apk.yml` workflow), and the signed
release APK from the manually-run `release.yml` workflow (signing keys come from repository secrets,
never from committed files).

Locally you need JDK 17 or newer (CI uses JDK 25). The Android SDK is only needed for the full build.

```sh
# Core modules only: plain JVM, no Android SDK needed
CI_CORE_ONLY=true ./gradlew check

# Everything, including the Compose UI and the Android app
./gradlew build

# Build the Android app (debug)
./gradlew :ide-android:assembleDebug
```

## How it works

Gradle is too heavy to run on a phone, so Bench-B keeps the project model it inherited from
CodeAssist. Each module's build is a graph of tasks with up-to-date checks, much like Gradle's, and
the tasks call the Android tools directly instead of going through the Android Gradle Plugin.
Changing one file only re-runs the tasks that depend on it.

Java analysis uses Eclipse JDT. Kotlin uses the Kotlin compiler's parser with an analysis layer on
top, so completion doesn't have to start a full compiler session on every keystroke. Symbol indexes
for libraries and the Android SDK are stored on disk and read in place, which keeps memory use flat
as projects grow.

More detail is in [docs/architecture.md](docs/architecture.md), and the full list of documents is in
[docs/README.md](docs/README.md).

## Tests and benchmarks

Completion quality, editor latency, indexing and build performance are checked against committed
baselines by the `regressionTest` tasks. The numbers below are inherited from upstream and are
regenerated on each release.

<!-- AUTOGEN:benchmarks:START -->
| Area | Metric | Result |
|---|---|---|
| Java completion **quality** | recall / top-1 / MRR | **100%** / 75% / 0.88 |
| Java completion **latency** (per keystroke) | member access / type ref | **4.3 ms** / 2.8 ms |
| Symbol **index** quality | recall / top-1 / MRR | **100%** / 90% / 0.95 |
| Symbol **index** query | prefix / fuzzy | ~4.4 µs / ~56 ns |
<!-- AUTOGEN:benchmarks:END -->

Recall is how often the expected item appears in the completion list at all, top-1 how often it is
first, and MRR the average of 1/rank. Latency is measured on the maintainer's machine, so treat it as a
rough figure.

<!-- AUTOGEN:tests:START -->
**2628** tests passing across **443** suites · 0 failing · 6 skipped (framework / `CI_CORE_ONLY`).
<!-- AUTOGEN:tests:END -->

## Credits

APK Bench-B is a fork of **[CodeAssist](https://github.com/tyron12233/CodeAssist)** by Tyron and its
contributors. The IDE, the on-device build engine and most of what you see are their work; Bench-B
adds the rebrand, the one-tap build flow and the features listed above. Thank you to the upstream
project.

## License

APK Bench-B is licensed under the GNU General Public License v3.0 or later. See [LICENSE](LICENSE).

The plugin SPI modules (`plugin-api`, `plugin-ui-api`, `platform-core`, `vfs-api`,
`project-model-api`, `language-api`, `index-api`, `analysis-api` and `build-api`, published under
`io.github.tyron12233`) also carry the Classpath exception (see [LICENSE-EXCEPTION](LICENSE-EXCEPTION)),
so a plugin compiled against them can use any license.

The license covers the code, not the name. A modified build needs its own name, icon and application
id: see [TRADEMARKS.md](TRADEMARKS.md). Bench-B complies — its name, icon and application id are
its own.
