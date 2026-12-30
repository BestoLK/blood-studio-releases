# Contributing to Blood Studio

Thanks for helping improve Blood Studio. This document explains how to report problems, prepare a change and build the project locally.

Blood Studio is maintained by **LK-TEAM**.

## Reporting bugs

The easiest way is to use **Report a bug** inside the app (overflow menu or Settings). It attaches useful device and version information automatically and opens a prefilled GitHub issue.

When reporting a bug, include:

- What you were doing and the exact steps to reproduce it.
- What you expected to happen and what happened instead.
- Any compiler, build or terminal output that is relevant.
- App version, Android version and device model.
- Whether the device is ARM64 and how much free storage is available.

You can also open an issue directly at:

<https://github.com/BestoLK/blood-studio-releases/issues/new>

Do not include passwords, tokens, private signing keys or personal project data in an issue. If you need to share a project, reduce it to the smallest example that reproduces the problem.

## Development setup

Read [`BUILDING.md`](BUILDING.md) for prerequisites, Android Studio steps and command-line build commands.

Quick checklist:

- Use **JDK 17** and **Android Studio Ladybug 2024.2.1 or newer** (or the Gradle wrapper with SDK/NDK installed).
- Install **Android SDK Platform 35**, **NDK 29.0.14206865** and **CMake 3.22.1**.
- Download the required compiler and toolchain binaries from the [toolchain release](https://github.com/BestoLK/blood-studio-releases/releases/tag/toolchain-v0.0.26) and place them at the paths listed in [`BUILDING.md`](BUILDING.md#step-1-download-the-required-binaries).
- Build and test against an **ARM64 Android 9+** device or ARM64 emulator.
- Run the unit tests before opening a pull request:

```bash
./gradlew testDebugUnitTest
```

## What not to commit

Never commit:

- Keystores or signing keys (`*.jks`, `*.keystore`, `*.p12`)
- Passwords, tokens, keystore properties or environment secrets
- `local.properties`
- APKs, AABs, build outputs, logs or exported projects
- IDE-specific files such as `.idea/` or `*.iml`

## Required binaries (downloaded, not tracked)

The prebuilt compiler and toolchain binaries are **not tracked in Git** because GitHub blocks files larger than 100 MiB in regular Git. They are distributed as assets of the [toolchain release](https://github.com/BestoLK/blood-studio-releases/releases/tag/toolchain-v0.0.26):

- `toolchain.zip` → `app/src/main/assets/toolchain.zip`
- `clang-toolchain.zip` → `app/src/main/assets/clang-toolchain.zip`
- `git-toolchain.zip` → `app/src/main/assets/git-toolchain.zip`
- `shell-toolchain.zip` → `app/src/main/assets/shell-toolchain.zip`
- `libblood.so` → `app/src/main/jniLibs/arm64-v8a/libblood.so`

Download them locally to build. They are excluded by `.gitignore`, so do not force-add or commit them. Do not replace, alter or recompress them; replacing `libblood.so` with a different build can break compatibility with the bundled standard library.

## Making a change

1. Keep each change focused on one bug or feature.
2. Match the existing Kotlin, XML and Gradle style in the surrounding files. Avoid unrelated reformatting.
3. Add or update unit tests when changing parsing, project storage, updater logic, manifest editing or syntax highlighting behavior.
4. Test on a real ARM64 Android 9+ device when changing terminal, compiler, toolchain extraction, file picker or update-install behavior. JVM tests cannot cover those Android-only paths.
5. Update documentation when you change user-visible setup, build requirements or behavior.

### Important build constraints

- **Keep `targetSdk = 28`.** Blood Studio runs compilers and built programs from its app data directory. Android 10+ blocks executing app-data binaries when `targetSdk >= 29`. Keep the `ExpiredTargetSdkVersion` lint suppression as well.
- **Keep `useLegacyPackaging = true`** for `jniLibs`, because the compiler and toolchains are extracted as executables.
- **Do not strip or alter `libblood.so`.** Its exact bytes are tied to the bundled Blood standard library, and the packaging configuration is set to preserve them.
- **Keep the app ARM64-only** unless you are deliberately adding support for another ABI and bundling matching toolchains.
- **Do not hardcode signing keys or CI secrets** in Gradle files. Local debug keys are generated automatically by Android Studio/Gradle; release keys belong to the person building the app.

## Pull requests

A good pull request:

- Explains the problem and the approach in a few sentences.
- Links the related issue when there is one.
- States what was tested (unit tests, device model/Android version, manual flows).
- Contains no unrelated changes, generated build files, APKs or secrets.
- Keeps existing credits and the `Creado por LK-TEAM` attribution intact.

If a change affects release notes or versioning, leave version bumps to the maintainers unless asked otherwise.

## Code of conduct

Be respectful and constructive. Focus on the technical problem, keep discussions on topic, and avoid posting other people's private information.
