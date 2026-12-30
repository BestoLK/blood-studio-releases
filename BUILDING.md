# Building Blood Studio

This guide explains how to prepare, open, build and run Blood Studio from this source repository. The project is a standard Android Gradle project written in Kotlin, with a small C native PTY helper. It builds on Windows, macOS or Linux; the resulting APK targets **ARM64 (`arm64-v8a`) Android 9+** devices.

The source tree contains the Android app code, but the prebuilt compiler and toolchain binaries are distributed separately as release assets because GitHub blocks files larger than 100 MiB in regular Git. You must download them once and place them in the project before building.

## Source tree contents

| Path | Purpose |
|---|---|
| `app/src/main/java/` | Android app source (Kotlin) |
| `app/src/main/cpp/` | Native PTY helper (`bloodpty.c`) |
| `app/src/main/res/` | Layouts, themes, strings and drawables |
| `app/src/main/assets/terminal/` | Terminal web UI (xterm.js) |
| `gradlew`, `gradlew.bat`, `gradle/` | Gradle wrapper (Gradle 8.9) |
| `BUILDING.md` | This build guide |
| `CONTRIBUTING.md` | Contribution and bug-reporting guide |

The compiler and toolchains are **not** stored in Git. They are required at runtime and must be downloaded first.

## Step 1: Download the required binaries

Download all five files from the **[toolchain release](https://github.com/BestoLK/blood-studio-releases/releases/tag/toolchain-v0.0.26)** and put them in these exact locations:

| Download | Destination in the project |
|---|---|
| [`toolchain.zip`](https://github.com/BestoLK/blood-studio-releases/releases/download/toolchain-v0.0.26/toolchain.zip) | `app/src/main/assets/toolchain.zip` |
| [`clang-toolchain.zip`](https://github.com/BestoLK/blood-studio-releases/releases/download/toolchain-v0.0.26/clang-toolchain.zip) | `app/src/main/assets/clang-toolchain.zip` |
| [`git-toolchain.zip`](https://github.com/BestoLK/blood-studio-releases/releases/download/toolchain-v0.0.26/git-toolchain.zip) | `app/src/main/assets/git-toolchain.zip` |
| [`shell-toolchain.zip`](https://github.com/BestoLK/blood-studio-releases/releases/download/toolchain-v0.0.26/shell-toolchain.zip) | `app/src/main/assets/shell-toolchain.zip` |
| [`libblood.so`](https://github.com/BestoLK/blood-studio-releases/releases/download/toolchain-v0.0.26/libblood.so) | `app/src/main/jniLibs/arm64-v8a/libblood.so` |

Create the `app/src/main/jniLibs/arm64-v8a/` folder if it does not exist. Keep the exact file names; do not unzip or rename them. The repository's `.gitignore` excludes these files so they are not accidentally committed.

Verify the downloads (optional but recommended):

```text
582751b86f060ef1b8706d2b714cff43d3613e9e990050bcf1f707bd795e282c  toolchain.zip
e6a1f48c6136b0e3e8ef30fabe2c9dd8c5c87d83515a44d49477c0d14a70b4f0  clang-toolchain.zip
d4787081d50b6d5d15405ad4a54da826b828fbf38082790259a39ceed9fe0768  git-toolchain.zip
d1c4ecfb43f08059beea8d9f81a1017d5eb85ddd9ecbe08433257e103ec667b6  shell-toolchain.zip
dba021cf217353e94909b8d8481e8b36b1f6784bfdc59f59261574cbe16aef42  libblood.so
```

> **Important:** Blood Studio cannot compile, check or run projects without these files. Do not modify `libblood.so`; its exact bytes are bound to the bundled Blood standard library.

The downloaded binaries are prebuilt for ARM64. You do not need to rebuild them.

## Prerequisites

Install **Android Studio** (Ladybug 2024.2.1 or newer is recommended) with:

- **JDK 17** (Android Studio's bundled JDK is fine)
- **Android SDK Platform 35** (`compileSdk = 35`)
- **Android SDK Build-Tools** matching the SDK installation
- **Android NDK 29.0.14206865** (exact version pinned in `app/build.gradle.kts`)
- **CMake 3.22.1**

Android Studio can install the SDK, NDK and CMake components for you the first time you open the project, or you can install them from **Tools → SDK Manager → SDK Tools** (enable **Show Package Details** to pick the exact NDK and CMake versions).

You will need roughly 10 GB of free disk space for the downloaded binaries, Gradle caches, native build files and APK outputs.

## Build with Android Studio

1. Extract or clone this repository to a normal local drive.
2. Download the five binaries and place them at the locations listed in [Step 1](#step-1-download-the-required-binaries).
3. Open **Android Studio → File → Open** and select the folder that contains `settings.gradle.kts` and `gradlew`.
4. Wait for **Gradle Sync** to finish. If Android Studio asks to install the pinned SDK Platform, NDK or CMake version, accept the prompt.
5. Build a debug APK with **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
6. The APK is written to:
   `app/build/outputs/apk/debug/app-debug.apk`

Android Studio and Gradle automatically create a local debug signing key in your user profile (`~/.android/debug.keystore`) on the first debug build. No signing key is stored in this repository.

### Running the app

Blood Studio needs an **ARM64 Android 9+** device or an **ARM64 system image** emulator. The app extracts its bundled toolchains to app storage on first launch, so allow some free space on the device and wait for the setup overlay to finish.

If you use an emulator, create an ARM64 system image (API 28 or newer). On-device execution generally works better on a physical ARM64 phone.

## Build from the command line

After placing the downloaded binaries, set the Android SDK location either with the `ANDROID_HOME` environment variable or by creating a local `local.properties` file in this folder:

```properties
# Replace with your SDK path. Do not commit this file.
sdk.dir=/path/to/Android/Sdk
```

Then run from this folder:

```bash
# macOS / Linux
./gradlew assembleDebug

# Windows
gradlew.bat assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

Other useful commands:

```bash
# Run the JVM unit tests
./gradlew testDebugUnitTest

# Build a release APK (unsigned unless you configure signing, see below)
./gradlew assembleRelease

# Clean generated build output
./gradlew clean
```

If the build reports that the NDK or CMake is missing, install the exact versions listed under [Prerequisites](#prerequisites) in SDK Manager.

## Signing keys

This repository does not contain any private signing key, release keystore or debug keystore. Generate your own signing key before distributing a release build.

A release APK signed with your own key cannot be installed over an official Blood Studio release signed with a different key. Back up any projects you want to keep, uninstall the existing app first, then install your build. Debug builds use the `dev.bloodstudio.ide.debug` application ID, so they can be installed alongside a release build.

### Android Studio

Use **Build → Generate Signed App Bundle / APK → APK**, create a new keystore when prompted, and keep the keystore file and passwords private.

### Command line

Generate a release keystore once:

```bash
keytool -genkeypair -v \
  -keystore ~/blood-studio-release.jks \
  -alias bloodstudio \
  -keyalg RSA -keysize 4096 -validity 10000
```

Build the unsigned APK:

```bash
./gradlew assembleRelease
```

Then align and sign it with the Android SDK Build-Tools (`zipalign` and `apksigner`):

```bash
$ANDROID_HOME/build-tools/<version>/zipalign -p -f 4 \
  app/build/outputs/apk/release/app-release-unsigned.apk \
  app/build/outputs/apk/release/app-release-aligned.apk

$ANDROID_HOME/build-tools/<version>/apksigner sign \
  --ks ~/blood-studio-release.jks \
  --out app/build/outputs/apk/release/blood-studio-release.apk \
  app/build/outputs/apk/release/app-release-aligned.apk

$ANDROID_HOME/build-tools/<version>/apksigner verify --verbose \
  app/build/outputs/apk/release/blood-studio-release.apk
```

Never commit keystores, passwords, `keystore.properties`, `local.properties` or generated APKs. The included `.gitignore` excludes these files.

## Build configuration notes

- **`targetSdk = 28` is intentional.** Android 10+ blocks executing files from an app's writable data directory when `targetSdk >= 29`. Blood Studio runs the compiler, Clang and built programs from its app storage, so it keeps `targetSdk = 28`. The `ExpiredTargetSdkVersion` lint check is disabled for the same reason.
- **Only `arm64-v8a` is built.** The bundled compiler and toolchains are ARM64 binaries. The APK is not intended for x86/x86_64 emulators or 32-bit devices.
- **`libblood.so` must not be altered.** The Blood compiler is bound to the bundled standard library; changing its bytes can make the compiler reject the standard library. `keepDebugSymbols += "**/libblood.so"` preserves its exact bytes during packaging.
- **Version name.** `appVersionName` defaults to `0.5.0` and can be overridden for a build with `-PbloodStudioVersion=0.5.1`. `versionCode` is set in `app/build.gradle.kts`.
- **No signing block is hardcoded.** Debug builds use the standard Android debug key generated on your machine, and release builds require your own signing key as described above.

## Tests

Run the unit tests on the development machine:

```bash
./gradlew testDebugUnitTest
```

The tests cover syntax highlighting, diagnostics parsing, package manifest editing, project storage and updater version comparison.

## Troubleshooting

| Problem | Fix |
|---|---|
| Gradle sync asks for SDK 35 | Install **Android SDK Platform 35** in SDK Manager. |
| `NDK not configured` or CMake missing | Install **NDK 29.0.14206865** and **CMake 3.22.1** with **Show Package Details** enabled. |
| `SDK location not found` | Set `ANDROID_HOME` or create `local.properties` with `sdk.dir=...`. |
| App first launch fails or cannot run projects | Make sure all five binaries from [Step 1](#step-1-download-the-required-binaries) are at the exact paths and have not been renamed or modified. |
| App installs but cannot run projects | Make sure you are using an ARM64 device with Android 9+ and that first-launch toolchain extraction finished. |
| Build fails after changing toolchain files | Re-download the original files from the [toolchain release](https://github.com/BestoLK/blood-studio-releases/releases/tag/toolchain-v0.0.26); do not modify them. |
| Gradle build fails on Java version | Use JDK 17 (Android Studio's embedded JDK is recommended). |
