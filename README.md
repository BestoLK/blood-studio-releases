<p align="center">
  <img src="assets/logo.png" width="132" alt="Blood Studio logo">
</p>

<h1 align="center">Blood Studio</h1>

<p align="center">
  <b>A native Android IDE for the Blood programming language.</b><br>
  Write, check, test, build, run and package Blood projects directly on your phone — no PC or Termux required.
</p>

<p align="center">
  <a href="https://github.com/BestoLK/blood-studio-releases/releases/latest">
    <img alt="Latest release" src="https://img.shields.io/github/v/release/BestoLK/blood-studio-releases?style=for-the-badge&color=D7263D&label=release">
  </a>
  <img alt="Android 9+" src="https://img.shields.io/badge/Android-9%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white">
  <img alt="ARM64" src="https://img.shields.io/badge/ABI-arm64--v8a-D7263D?style=for-the-badge">
  <img alt="Downloads" src="https://img.shields.io/github/downloads/BestoLK/blood-studio-releases/total?style=for-the-badge&color=D7263D&label=downloads">
</p>

<p align="center">
  <a href="https://github.com/BestoLK/blood-studio-releases/releases/latest"><b>⬇ Download the latest release</b></a>
  &nbsp;·&nbsp;
  <a href="https://github.com/BestoLK/blood-studio-releases/releases">All releases &amp; betas</a>
</p>

> [!WARNING]
> **Blood Studio is still in development.** It may have bugs and incomplete features. If you find a problem, please use **Report a bug** in the app.

---

## What is Blood Studio?

**Blood Studio** is an integrated development environment (IDE) that turns an Android phone or tablet into a complete workstation for the [Blood programming language](https://blood-lang.org). It is more than a code viewer or a remote client: the toolchain ships inside the app, including the Blood compiler and standard library, clang/lld, git and bash. Your code is checked, compiled and executed **on the device itself**.

With it you can:

- **Learn Blood** from your phone, starting from a sample project.
- **Develop real projects** with multiple files, diagnostics, tests and native `android-arm64` builds.
- **Work offline.** A connection is only needed for package downloads and update checks.
- **Use the command line** through a built-in terminal, without installing Termux.

A typical workflow: create a project → write code with live diagnostics → **Check** and **Test** → **Build & run** → export the project as a ZIP.

## About the Blood language

[Blood](https://github.com/anomalyco/blood) is a systems programming language created by **[Anomaly](https://github.com/anomalyco)**, the team behind OpenCode. It compiles to native code and WebAssembly, and offers compile-time ownership checking without a garbage collector or lifetime annotations, typed effects, structured concurrency and a self-hosting compiler.

> **Note:** Blood is pre-alpha software. Expect breaking changes before 1.0.

---

## Screenshots

<table>
  <tr>
    <td align="center" width="33%">
      <img src="assets/screenshots/code-editor.jpg" width="280" alt="Blood Studio code editor">
      <br><b>Code editor</b>
      <br><sub>Blood syntax highlighting, tabs, auto-indent and diagnostics.</sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/screenshots/file-manager.jpg" width="280" alt="Blood Studio project files drawer">
      <br><b>Projects &amp; files</b>
      <br><sub>Project drawer with compiler status, file tree and quick actions.</sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/screenshots/terminal.jpg" width="280" alt="Blood Studio terminal">
      <br><b>Integrated terminal</b>
      <br><sub>Real PTY shell with bash, Blood CLI, git and extra keys.</sub>
    </td>
  </tr>
</table>

## Features

### Editor
- Blood syntax highlighting with line numbers and a status bar (file, Ln/Col, lines, characters, dirty state).
- Multiple file tabs with close buttons.
- Autocomplete suggestions for document identifiers and Blood keywords.
- Auto-indent on new lines, bracket/quote auto-close, undo/redo.
- Find & replace with next/previous, replace one/replace all and match counter.
- Go to line, symbol outline, hover information and go-to-definition via LSP.
- Live diagnostics with error markers in the editor and a Problems panel that jumps to the exact line/column.
- Theme support: system default, dark and light. Adjustable editor and terminal font size.

### Build, test and run
- **Bundled Blood compiler and standard library** — compiles and runs offline on-device.
- **Check**, **Test (VM)**, **Lint**, **Build for `android-arm64`** and **Build & run**.
- Live streaming output while building and running.
- **Stop** button that cancels a running build or program.
- Parsed compiler diagnostics with severity, line/column and highlighted ranges.
- Native `android-arm64` output executed directly from the project directory.

### Terminal
- Full-screen terminal built on xterm.js and a native PTY (`forkpty`) running bundled bash, with an LK-TEAM ASCII startup banner.
- Full toolchain environment on `PATH`: `blood`, clang/lld, git and the stdlib store.
- Extra key row: Esc, Ctrl, Alt, Tab, arrows, Home/End, PgUp/PgDn and symbols.
- Sticky Ctrl/Alt modifiers and full hardware keyboard passthrough when open.
- Restart shell button and configurable terminal font size.
- No Termux installation or Termux paths needed at runtime.

### Projects and packages
- Create, open and switch between Blood projects, with a **blank project** option or the sample scaffold (`package.blood`, `main.blood`, `.gitignore`, `.gitattributes`, `AGENTS.md`).
- Create, rename and delete files; **delete projects** with confirmation and a safe fallback to another project.
- Import and export projects as ZIP using the system file picker.
- Package manager: search the Blood package catalog (`blood pkg search`), install packages (`blood pkg add`) and automatically update manifest grants/capabilities.

### Bug reports
- **Report a bug** in the overflow menu or Settings explains what to include (steps, expected vs actual behavior, logs).
- App version, Android version/API, device manufacturer/model and ABI are attached automatically, then a prefilled issue opens on this repository's GitHub Issues.
- Uncaught crashes are saved with a stack trace and device info, and offered for reporting on the next launch.

### Built-in updates
- Checks the public GitHub Releases API for this repository.
- **Release** channel: stable versions only.
- **Pre-release** channel: optional beta versions, toggleable in **Settings → Receive beta (pre-release) updates**.
- In-app update dialog with **rendered Markdown release notes** (headings, lists, bold, code and links), channel, publish date and release page link.
- **Download and Install** button with live download progress: downloads the APK in-app and opens the system installer, including the Android “Allow from this source” permission flow.
- Manual **Check for updates** from the overflow menu or Settings, plus automatic check on launch.
- Installing a newer APK over an older version keeps your data and **does not require uninstalling**. Changed bundled toolchains are refreshed automatically using a build-time SHA-256 fingerprint.

## Requirements

| | |
|---|---|
| **OS** | Android 9 or later (API 28+) |
| **Architecture** | ARM64 (`arm64-v8a`) |
| **Storage** | Approx. 600 MB free for install + toolchains |
| **Network** | Only needed for package downloads and update checks |

## Installation

1. Open the **[Releases](https://github.com/BestoLK/blood-studio-releases/releases)** page.
2. Download the latest **stable** APK (or a **Pre-release** beta if you want early builds).
3. Allow installation from unknown sources for your browser/file manager when prompted.
4. Install the APK and open **Blood Studio**.
5. On first launch the bundled compiler, stdlib, clang/lld, git and bash are unpacked once — wait for the progress overlay to finish.

> **Updating:** install the new APK directly over the old version. Do not uninstall first; your projects and settings are preserved, and bundled toolchains are re-extracted automatically when they change.

## Building from source

The source code is in this repository. The prebuilt compiler and toolchain binaries are distributed in the **[toolchain release](https://github.com/BestoLK/blood-studio-releases/releases/tag/toolchain-v0.0.26)** because GitHub blocks files larger than 100 MiB in regular Git. Download them first and place them in the project before building:

| Download | Destination |
|---|---|
| [`toolchain.zip`](https://github.com/BestoLK/blood-studio-releases/releases/download/toolchain-v0.0.26/toolchain.zip) | `app/src/main/assets/toolchain.zip` |
| [`clang-toolchain.zip`](https://github.com/BestoLK/blood-studio-releases/releases/download/toolchain-v0.0.26/clang-toolchain.zip) | `app/src/main/assets/clang-toolchain.zip` |
| [`git-toolchain.zip`](https://github.com/BestoLK/blood-studio-releases/releases/download/toolchain-v0.0.26/git-toolchain.zip) | `app/src/main/assets/git-toolchain.zip` |
| [`shell-toolchain.zip`](https://github.com/BestoLK/blood-studio-releases/releases/download/toolchain-v0.0.26/shell-toolchain.zip) | `app/src/main/assets/shell-toolchain.zip` |
| [`libblood.so`](https://github.com/BestoLK/blood-studio-releases/releases/download/toolchain-v0.0.26/libblood.so) | `app/src/main/jniLibs/arm64-v8a/libblood.so` |

Create the `jniLibs/arm64-v8a` folder if it does not exist. Do not rename or modify the files. After placing them, open the project in Android Studio or run `./gradlew assembleDebug`. See [`BUILDING.md`](BUILDING.md) for requirements, checksums and signing instructions.

## Keyboard shortcuts

| Shortcut | Action |
|---|---|
| `Ctrl + S` | Save current file |
| `Ctrl + F` | Find & replace |
| `Ctrl + R` / `F5` | Build & run |
| `Ctrl + B` | Build for `android-arm64` |
| `Ctrl + T` | Run tests (VM) |
| `Ctrl + G` | Go to line |
| `Ctrl + Z` | Undo |
| `Ctrl + Shift + Z` / `Ctrl + Y` | Redo |
| `Esc` | Close find bar / panel / terminal overlay |

When the terminal overlay is open, all keys (including `Ctrl+C`, `Ctrl+Z`, `Esc` and arrows) go to the shell.

## Release channels

| Channel | What you get | How to enable |
|---|---|---|
| **Release** | Tested stable versions | Default |
| **Pre-release** | Beta builds with upcoming features | Settings → Receive beta (pre-release) updates |

Release notes shown in the update dialog come directly from each GitHub Release description.

## Credits

### Blood Studio
Created by **LK-TEAM**.

### Blood programming language
The Blood language, its compiler, standard library and packages are the work of **[Anomaly](https://github.com/anomalyco)** and the Blood contributors. The language was introduced by **Kit Langton**.

- Repository: [github.com/anomalyco/blood](https://github.com/anomalyco/blood)
- Website: [blood-lang.org](https://blood-lang.org)
- License: MIT, Copyright © 2026 Anomaly

Blood Studio is an independent project and is not an official Anomaly product.

### Bundled tools
Blood Studio also relies on [LLVM (clang/lld)](https://llvm.org), [Git](https://git-scm.com), [GNU Bash](https://www.gnu.org/software/bash/) and [xterm.js](https://xtermjs.org). Each belongs to its respective authors and is distributed under its own license.

## License

Blood Studio's own source code and documentation are licensed under the MIT License — Copyright © 2026 LK-TEAM. See [`LICENSE`](LICENSE).

This license covers Blood Studio itself and is separate from the license of the Blood programming language, its compiler and its standard library, which are by Anomaly under the MIT License (Copyright © 2026 Anomaly).

Blood Studio bundles third-party tools and libraries. License notices are included with the application assets, and the corresponding source code and license texts for bundled GPL/LGPL components are available in [`LICENSES.zip`](LICENSES.zip).
