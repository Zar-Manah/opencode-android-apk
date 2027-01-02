<p align="center">
  <img src="opencode-icon.png" width="128" height="128" alt="OpenCode Android Unofficial Port Logo" />
</p>

# OpenCode APK for Android (Unofficial) 📱⚡

[![Unofficial Port](https://img.shields.io/badge/Status-Unofficial%20Android%20Port-orange?style=for-the-badge)](https://github.com/anomalyco/opencode)
[![OpenCode Release](https://img.shields.io/github/v/release/Zar-Manah/opencode-android-apk?style=for-the-badge&color=blue)](https://github.com/Zar-Manah/opencode-android-apk/releases/latest)
[![Total Downloads](https://img.shields.io/github/downloads/Zar-Manah/opencode-android-apk/total?style=for-the-badge&color=brightgreen)](https://github.com/Zar-Manah/opencode-android-apk/releases)
[![Archived Releases Downloads](https://img.shields.io/badge/Archived%20v2.1.2--v3.0.0-%2B691-lightgrey?style=for-the-badge)](CHANGELOG.md#archived-release-downloads-v212v300)
[![Android CI](https://github.com/Zar-Manah/opencode-android-apk/actions/workflows/ci.yml/badge.svg)](https://github.com/Zar-Manah/opencode-android-apk/actions/workflows/ci.yml)
[![Platform](https://img.shields.io/badge/Platform-Android%207.0%2B%20%7C%20arm64--v8a-brightgreen?style=for-the-badge)](https://github.com/Zar-Manah/opencode-android-apk/releases/latest)
[![No Root Required](https://img.shields.io/badge/Root-NO%20ROOT%20REQUIRED-success?style=for-the-badge)](#-security--permissions)
[![Crafted with Passion in Spain](https://img.shields.io/badge/Crafted%20with%20Passion%20in-Spain%20%F0%9F%87%AA%F0%9F%87%B8-FFD700?style=for-the-badge)](#-crafted-with-passion-in-spain)
[![License](https://img.shields.io/badge/License-GPL%20v3-yellow?style=for-the-badge)](LICENSE.md)

> **Unofficial Android APK Port & Native Toolchain Wrapper** for **[OpenCode (Rune)](https://github.com/anomalyco/opencode-rune)** — the current official wasm/WebGPU client actively developed by Anomaly / OpenCode — paired with the local `arm64-v8a` **[OpenCode v2.5.1](https://github.com/anomalyco/opencode)** engine ([opencode.ai](https://opencode.ai)). Runs natively on your phone (**NO ROOT REQUIRED**) with voice dictation, personal assistant capabilities, persistent cognitive memory, and pre-bundled **OpenJDK 21 + Gradle + Android SDK**. Crafted with passion in Spain 🇪🇸.

> [!IMPORTANT]
> **Unofficial Community Project / Non-Affiliation Notice:**
> This repository and APK (`com.zarmanah.opencode`) are an **unofficial, independent Android port and native wrapper** maintained by **Zar-Manah**. It is **not affiliated with, endorsed by, sponsored by, or maintained by Anomaly or the official OpenCode team**.
>
> All credit for the original OpenCode engine and current **Rune** client belongs to the upstream projects:
> - **Official OpenCode (Rune) Client:** [github.com/anomalyco/opencode-rune](https://github.com/anomalyco/opencode-rune) (MIT License)
> - **Official OpenCode Engine & CLI:** [github.com/anomalyco/opencode](https://github.com/anomalyco/opencode) (MIT License)
> - **Official OpenCode Website:** [opencode.ai](https://opencode.ai)

---

## 🎬 Live Demo on Android

On-device Android recording (`v5.0.5`, **no root**): APK installation → permission setup → **OpenCode (Rune)** UI → native voice dictation → local `v2.5.1` engine scaffolds, compiles & signs an Android APK on-device → `PackageInstaller` installs & launches the generated `Hi!` app.

https://github.com/user-attachments/assets/da604c9a-f8d1-4b27-89f9-4357764dd7c9

---

## 📑 Table of Contents

- [Live Demo on Android](#-live-demo-on-android)
- [Quick Install (Pre-Built APK)](#-the-zero-friction-magic-install--code)
- [Building from Source & Large Binaries](#-building-from-source-complete-reproducible-assets)
- [Key Innovations](#-why-opencode-for-android-solves-every-mobile-pain-point)
- [Architecture Overview](#%EF%B8%8F-architecture-overview)
- [Repository Layout](#-repository-structure)
- [Guided Initial Setup](#-guided-initial-setup)
- [Built-in Tooling & Bridge Commands](#%EF%B8%8F-built-in-tooling--bridge-commands)
- [Autonomous App Development Workflow](#-autonomous-app-development-workflow)
- [Security, Verification & Permissions](#-security--permissions)
- [Upstream References & Licenses](#-upstream-references--third-party-licenses)
- [Documentation & Contributing](#-documentation--community)

---

## ⚡ The Zero-Friction Magic: Install & Code

Transform your Android smartphone or tablet into a self-contained AI software engineering workstation:

```
[ Download opencode.apk ] ➔ [ Tap Install ] ➔ [ Allow Storage ] ➔ [ Code & Compile with AI ]
```

1. **Download `opencode.apk`** from [GitHub Releases](https://github.com/Zar-Manah/opencode-android-apk/releases/latest) (recommended for all users — standalone signed APK, currently `v5.0.8` / 621 MB — engine `2.5.1`, Rune `2f3114d`).
2. **Install** the APK on your Android device (**Android 7.0+ / API 24+**, **64-bit `arm64-v8a`** CPU and an up-to-date Android System WebView).
3. **Open the app** and grant **Storage access** (plus optional **Install built apps** and **Notifications**).
4. **You're ready!** OpenCode automatically extracts its offline runtime and **OpenCode (Rune)** client, opens directly into your last conversation (or creates an initial workspace on first launch), and adapts automatically to **English** or **Spanish**. Works out of the box with free OpenCode models as well as your own provider API keys.

---

## 📦 Building from Source (Complete Reproducible Assets)

GitHub enforces a strict **100 MB per-file hard limit** on Git repositories. Several pre-bundled offline binaries required for zero-network builds and on-device compilation exceed that limit (`toolchain-native.tar` 334 MB, `liboc_opencode.so` 263 MB, `gradle-cache.tar` 187 MB), so they (along with `rune-web.tar.gz`, `sdk-native.tar`, and `opencode-deps.tar.gz`) are excluded from Git tracking via [.gitignore](.gitignore) and published alongside the APK as a single checksummed archive (`opencode-build-assets-v5.0.6.tar.gz`) in [GitHub Releases](https://github.com/Zar-Manah/opencode-android-apk/releases/latest).

### Full Standalone APK Build (with All Native & Offline Assets)

```bash
# 1. Clone the repository
git clone https://github.com/Zar-Manah/opencode-android-apk.git
cd opencode-android-apk

# 2. Download, SHA-256 verify, and extract all large binaries (engine, JDK 21, SDK, Gradle cache)
./scripts/fetch-assets.sh

# 3. Build the complete APK
./scripts/build.sh
```

> Release builds automatically use `~/.config/opencode/secrets/opencode-release.properties` if present, or fall back cleanly to the standard Android debug keystore when built by contributors.

### Wrapper / CI Build (Source-Only Check)

Android Java sources and native C dispatchers (`oc_wrap.c`, `oc_preload.c`) compile cleanly directly from a raw `git clone` without downloading large assets:

```bash
./gradlew :app:compileReleaseJavaWithJavac :app:lintRelease
```

---

## 🌟 Why OpenCode for Android Solves Every Mobile Pain Point

Existing terminal/proot workflows on Android suffer from severe friction: soft keyboards drop keystrokes, voice dictation breaks terminal buffers, OS battery limits interrupt active work, PRoot emulation slows compilation and heats devices, and agents lack access to Android package installation or screen inspection.

**OpenCode APK for Android addresses these pain points natively:**

### 1. ⌨️ OpenCode (Rune) Client, Keyboard & Voice Dictation
- **Official OpenCode (Rune) Frontend**: Fullscreen Android WebView hosting the compiled **OpenCode (Rune)** client (`anomalyco/opencode-rune` `apps/web` served locally on `127.0.0.1:4097`) over the local `opencode v2.5.1` ARM64 engine (`127.0.0.1:4096`).
- **Native Voice Dictation & Single Native Send/Stop Bar**: [mobile-enhancer.js](app/src/main/assets/mobile-enhancer.js) pairs with `AndroidBridge` for native Android speech recognition and suppresses automatic soft-keyboard popups so Rune's own large bottom rectangular `Send` / `Stop` button appears directly after dictating.
- **New in v5.0.6 — Project Creation, Touch Keys & Unified Action Controls**: Native **New Project** creation from both the session project menu and **Home → All Projects → Add Project**; native flat dark **`+`**, **`Esc`**, **`Ctrl`** (one-shot toggle), and **`Tab`** keys while typing; unified `36×36` icon-only Mic / `↑` Send / `■` Stop slot (`Queue` + single `↑` while working) with instant keyboard-close mic swap and ghost-tap protection; multiline wrapping for unbroken strings; unobstructed user message bubbles; and automatic WebView cache refresh.
- **Persistent Session Resume**: Automatically reopens your last active conversation across app restarts (`last_session_id` + `/api/session` fallback).
- **Touch Ergonomics & Edge-to-Edge Polish**: Clean `WindowInsets.CONSUMED` handling for Android 15+ (no duplicate top/bottom padding), system clipboard support, and hardware back handling.

### 2. 🚀 Pure Native `arm64-v8a` W^X Execution (Zero PRoot Overhead)
- **Direct Userspace Dynamic Linker**: Executes the upstream `arm64-v8a` OpenCode musl binary natively via `ld-musl-aarch64` directly from Android's read-only `nativeLibraryDir` (`jniLibs/arm64-v8a/`), avoiding slow PRoot containers and `ptrace` syscall emulation.
- **W^X Compliant Dispatchers (`oc_wrap` + `oc_preload`)**: Lightweight C ELF helpers ([oc_wrap.c](app/src/main/jni/oc_wrap.c) and [oc_preload.c](app/src/main/jni/oc_preload.c)) aligned to 16 KB page boundaries resolve toolchain symlinks, OpenJDK paths (`dladdr`, `realpath`, `/proc/self/exe`), `adb`, `git`, `rg`, and scripts transparently on Android 7.0–17+.

### 3. 📱 Native App Launch, Screen Capture & Package Bridge (NO ROOT REQUIRED)
OpenCode ships a local loopback device bridge ([pc](app/src/main/assets/bin/pc)) running inside standard unrooted Android user space:
- **Screen Inspection (`pc shot`)**: Captures device screenshots on demand via official Android `MediaProjection` ([ScreenCaptureService.java](app/src/main/java/com/opencode/android/ScreenCaptureService.java)).
- **App Launch & Packages**: Launches apps (`pc open <package>`), queries installed packages (`pc list`), runs scoped shell commands (`pc shell`), and posts notifications (`pc notify`).
- **Native APK Installer**: Opens Android's system `PackageInstaller` prompt for built APKs (`pc install <path.apk>`).

> **Note on Device Control:** Earlier versions included Accessibility-based UI automation (automated taps, swipes, and view hierarchy dumps). Because distributing Accessibility services in sideloaded APKs conflicts with Google Play Protect and Android security policies on modern devices, it was removed in favor of standard `MediaProjection` capture and `PackageInstaller` workflows.

### 4. 🏭 Autonomous On-Device Android App Factory 🔥
Build, compile, sign, install, and visually inspect native Android apps without a PC:
- **Bundled Native Toolchain**: Pre-packaged **OpenJDK 21** (`java`, `javac`, `keytool`, `jar`), **Android SDK** (`android-35`, `build-tools` `35.0.0` / `34.0.0`, `d8`, `apksigner`, `aapt2`, `adb`), and **Gradle** ([gradle-oc](app/src/main/assets/bin/gradle-oc)) with offline AGP/Kotlin dependency cache.
- **Instant First-Boot Readiness**: Pre-bundled plugin runtime dependencies ensure the local server boots in under a second without stalling on live npm resolution.

### 5. 🧠 Persistent Cognitive Memory Architecture
- **Episodic Long-Term Memory**: Protected by [plugins/memory/index.js](app/src/main/assets/plugins/memory/index.js) (`~/.config/opencode/memory/memory.json` with automatic `.bak` backup recovery, append-only `journal.jsonl`, snapshots, and nightly deduplication consolidation), plus built-in `home_memory` and `sqlite_fts`.

### 6. 🔋 Foreground Notification Controls & Standard Battery Behavior
```
┌─────────────────────────────────────────────────────────┐
│ OpenCode                                                │
│ ┌─────────────────────────┐   ┌───────────────────────┐ │
│ │       24/7: OFF         │   │         Exit          │ │
│ └─────────────────────────┘   └───────────────────────┘ │
└─────────────────────────────────────────────────────────┘
```

- **`24/7: OFF / ON` (Optional WakeLock Toggle)**: Off by default (`24/7: OFF`) so Android applies normal background battery management and shuts down cleanly when closed; tap only when you intentionally need an uninterrupted background build.
- **`Exit`**: One-tap clean shutdown of the local server, device bridge, and notification.

---

## 🏗️ Architecture Overview

```
┌────────────────────────────────────────────────────────────────────┐
│                    Android System (Linux Kernel)                   │
├─────────────────────────────────┬──────────────────────────────────┤
│  OpenCode Host App (Java)       │  Device Bridge & Assistant       │
│  com.zarmanah.opencode          │  127.0.0.1:4399 (X-Bridge-Token) │
│  WebView (WindowInsets.CONSUMED)│  MediaProjection + PackageInst.  │
│  mobile-enhancer.js + Voice/TTS │  Reminders, Alarms, Calendar     │
├─────────────────────────────────┴──────────────────────────────────┤
│      Compiled OpenCode (Rune) Client + Native arm64 Engine         │
│  ┌──────────────────────────────────────────────────────────────┐  │
│  │ Frontend: anomalyco/opencode-rune (client on 127.0.0.1:4097)  │
│  │ Backend:  anomalyco/opencode v2.5.1 musl (127.0.0.1:4096)    │  │
│  │           --cors http://127.0.0.1:4097 · Basic Auth          │  │
│  │ Native Dispatchers (oc_wrap.c + oc_preload.c, 16 KB aligned) │  │
│  │ Toolchain (JDK 21 + Android SDK 35/34 + gradle-oc + git + rg)│  │
│  │ Dual Memory (plugins/memory/index.js + home_memory + FTS)    │  │
│  └──────────────────────────────────────────────────────────────┘  │
└────────────────────────────────────────────────────────────────────┘
```

---

## 📂 Repository Structure

```text
.
├── .github/
│   ├── ISSUE_TEMPLATE/             # Structured bug & feature templates + upstream links
│   └── workflows/ci.yml            # GitHub Actions CI (NDK C compile, Java build, Lint, hygiene)
├── app/src/main/
│   ├── AndroidManifest.xml         # Permissions, queries, specialUse & mediaProjection FGS
│   ├── java/com/opencode/android/  # Host app, SetupActivity, OpenCodeService, DeviceBridgeService
│   ├── jni/                        # Native C W^X dispatchers (oc_wrap.c, oc_preload.c)
│   ├── jniLibs/arm64-v8a/          # Prebuilt arm64 .so binaries (fetched via scripts/fetch-assets.sh)
│   ├── res/                        # EN/ES strings, adaptive launcher icons, network_security_config
│   └── assets/
│       ├── bin/                    # Device bridge CLI (pc), gradle-oc, iconos, setup wrappers
│       ├── config/                 # AGENTS.md, opencode.jsonc, memory seed, opencode-deps.tar.gz*
│       ├── gradle-cache/           # Offline Maven/AGP dependencies*
│       ├── plugins/memory/         # Persistent memory + native remind plugin (index.js, package.json)
│       ├── rune-web.tar.gz*        # Compiled OpenCode (Rune) client (apps/web)
│       ├── sdk/                    # Android SDK 35/34 offline package*
│       ├── server/                 # Root CA bundle & engine version marker
│       ├── skills/                 # android-app-factory & personal-assistant agent skills
│       └── toolchain/              # ELF/script wrapper maps + OpenJDK/Git/Gradle tarball*
├── scripts/
│   ├── fetch-assets.sh             # Downloads & SHA-256 verifies Release asset pack for builds
│   └── build.sh                    # Builds standalone release APK
├── CHANGELOG.md
├── CONTRIBUTING.md
├── LICENSE.md                      # GNU GPL v3.0
├── SECURITY.md                     # Signing keys, verification & vulnerability reporting
└── THIRD_PARTY_NOTICES.md          # Complete attribution & licenses for bundled upstream software
```

*\* Large binaries marked with `*` are hosted in [GitHub Releases](https://github.com/Zar-Manah/opencode-android-apk/releases/latest) (`opencode-build-assets-v5.0.6.tar.gz`) and restored automatically by `./scripts/fetch-assets.sh`.*

---

## 🚀 Guided Initial Setup

When launching OpenCode for the first time, a streamlined setup screen presents the app permissions:

```
┌─────────────────────────────────────────────────────────┐
│                       OpenCode                          │
│ Storage access (/OpenCode)                  [  Allow  ] │
│ Install built apps                          [  Allow  ] │
│ Notifications                               [  Allow  ] │
│                                                         │
│ Storage: OK  ·  Installs: optional                      │
└─────────────────────────────────────────────────────────┘
```

1. **`Storage access (/OpenCode)`** *(required)*:
   Tap **Allow** to manage your project workspace at `/storage/emulated/0/OpenCode`.
2. **`Install built apps`** *(optional, required for `pc install`)*:
   Tap **Allow** so OpenCode can trigger system installation for APKs you build on-device.
3. **`Notifications`** *(optional, recommended on Android 13+)*:
   Tap **Allow** to keep the background server status notification and `24/7` toggle visible.

Once **Storage access** is granted, the local server boots automatically and OpenCode creates your initial workspace (`initial-project` / `proyecto-inicial`) and opens straight into Chat.

---

## 🛠️ Built-in Tooling & Bridge Commands

OpenCode includes the `pc` local bridge CLI (authenticated per session with `X-Bridge-Token` via the bundled Bun runtime, zero `curl` dependency):

| Command | Description |
|---|---|
| `pc ping` | Check device bridge status and readiness |
| `pc shot [path.png]` | Capture screen to PNG via Android `MediaProjection` |
| `pc open <package\|url>` | Launch application package or URL |
| `pc install <path.apk>` | Launch system `PackageInstaller` session for compiled APK |
| `pc shell <command>` | Execute shell command within application sandbox |
| `pc list [filter]` | Query installed packages matching optional filter |
| `pc notify <message> [title]` | Post local notification banner |
| `pc remind <add\|at\|list\|done\|snooze\|del>` | Persistent `AlarmManager` reminders (also exposed as native `remind` tool) |
| `pc alarm` / `pc timer` / `pc calendar` | Native Clock alarms, timers, and pre-filled Calendar events |
| `pc dial` / `pc sms` / `pc mail` / `pc map` / `pc share` / `pc search` | Pre-filled human-in-the-loop Android intents |
| `pc speak` / `pc media` / `pc clip` / `pc status` | Android `TextToSpeech`, media controls, clipboard, and device telemetry |
| `gradle-oc <tasks>` | RAM-adaptive, mksh-safe on-device Gradle runner |

---

## 💻 Autonomous App Development Workflow

1. **Scaffold Project**: Create the Android project in `~/OpenCode/<ProjectName>/` (symlinked to `/storage/emulated/0/OpenCode/<ProjectName>/`).
2. **Build & Sign**: Compile natively on-device with `gradle-oc :app:clean assembleDebug`.
3. **Install**: Trigger Android's system `PackageInstaller` via `pc install app/build/outputs/apk/debug/*-debug.apk`.
4. **Launch & Inspect**: Open the app with `pc open <package>`, capture screenshots via `pc shot /storage/emulated/0/OpenCode/tmp/<name>.png`, and inspect `logcat` with `pc shell`.

---

## 🔒 Security & Permissions

- **No Root Required & No Telemetry**: Operates completely inside standard unrooted Android user space with zero analytics or tracking SDKs.
- **Local-Only Loopback Traffic**: `network_security_config.xml` permits cleartext HTTP strictly for `127.0.0.1` and `localhost`; all external API/model calls require HTTPS.
- **Verifiable Release Signatures**: Every official release APK in GitHub Releases is signed with RSA-4096 (APK Signature Scheme v2 + v3) and accompanied by `SHA256SUMS.txt`. Full certificate fingerprints and verification commands live in [SECURITY.md](SECURITY.md).

| Android Permission | Purpose |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Model/API calls and loopback WebView ↔ local engine communication |
| `MANAGE_EXTERNAL_STORAGE` *(API 30+)* / storage *(API ≤ 32)* | Reading and writing user code projects in `/storage/emulated/0/OpenCode` |
| `REQUEST_INSTALL_PACKAGES` | Optional, triggers system `PackageInstaller` for user-built APKs (`pc install`) |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Runs the local OpenCode coding server reliably in the foreground |
| `FOREGROUND_SERVICE_MEDIA_PROJECTION` | User-consented screen capture for `pc shot` visual app verification |
| `POST_NOTIFICATIONS` | Foreground status bar indicator with `24/7` & `Exit` controls |
| `WAKE_LOCK` | Used strictly when the user explicitly toggles `24/7: ON` |

---

## 🔗 Upstream References & Third-Party Licenses

| Component | Repository / Website | License |
|---|---|---|
| **OpenCode (Rune)** *(Current Official Client UI)* | [github.com/anomalyco/opencode-rune](https://github.com/anomalyco/opencode-rune) | MIT |
| **OpenCode** *(Upstream Engine & CLI `v2.5.1`)* | [github.com/anomalyco/opencode](https://github.com/anomalyco/opencode) · [opencode.ai](https://opencode.ai) | MIT |
| **Bun** *(Embedded Runtime)* | [github.com/oven-sh/bun](https://github.com/oven-sh/bun) | MIT |
| **musl libc** (`ld-musl-aarch64`) | [musl.libc.org](https://musl.libc.org/) | MIT |
| **OpenJDK 21 & Termux Packages** | [openjdk.org](https://openjdk.org/) · [github.com/termux/termux-packages](https://github.com/termux/termux-packages) | GPL-2.0 w/ CPE |
| **Android SDK & Build Tools** | [developer.android.com/tools](https://developer.android.com/tools) | Apache-2.0 |
| **Gradle** | [gradle.org](https://gradle.org/) | Apache-2.0 |
| **ripgrep** | [github.com/BurntSushi/ripgrep](https://github.com/BurntSushi/ripgrep) | Unlicense / MIT |

See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for complete component attributions.

---

## 📚 Documentation & Community

- [CHANGELOG.md](CHANGELOG.md) — Version history and release notes
- [SECURITY.md](SECURITY.md) — Signing certificate fingerprints, checksum verification, and vulnerability disclosure
- [CONTRIBUTING.md](CONTRIBUTING.md) — Source build guide, NDK toolchain setup, and PR guidelines
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) — Upstream open-source notices

---

## 🇪🇸 Crafted with Passion in Spain

**OpenCode APK for Android (Unofficial)** is packaged, engineered, and maintained from Madrid, Spain 🇪🇸 by **Zar-Manah**.

---

## 📄 License

The Android wrapper, JNI dispatchers, setup UI, and build scripts in this repository are licensed under the [GNU General Public License v3.0](LICENSE.md). Upstream bundled binaries remain under their respective open-source licenses.
