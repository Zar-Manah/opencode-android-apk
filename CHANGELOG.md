# Changelog

All notable changes to this unofficial Android port (`Zar-Manah/opencode-android-apk`) are documented in this file.

## [5.0.8] - 2027-01-02

### Fixed
- **Eliminated Upgrade/Restart Hang While Keeping Fast Cache**: Marked the unversioned JS glue (`app.js`, `snippets/`, `sw.js`) alongside `index.html`, `boot*`, and `android-boot.js` as `no-store` in `OpenCodeService` while keeping `public, max-age=86400` on the versioned `app_bg.wasm?v=...`, fonts, i18n catalogs, icons, and other heavy static assets. Prevents stale `app.js` / new `app_bg.wasm` mismatches (`TypeError: wasm.wasm_bindgen_... is not a function`) that caused the app to stick on `"Loading…"` without slowing down restarts.

## [5.0.7] - 2027-01-02

### Fixed
- **Fast Startup Cache Restored**: Restored `Cache-Control: public, max-age=86400` for static Rune assets (`.wasm`, `.js`, fonts, i18n, icons) in `OpenCodeService` while keeping `no-store` only on `index.html`, `boot*`, and `android-boot.js` (upgrade invalidation remains handled once per version by `RUNE_WEB_TAG`).

## [5.0.6] - 2027-01-02

### Added
- **Native New Project Creation**: Added a native **New Project** entry inside the session project menu and fixed **Home → All Projects → Add Project** on Web/Android (`POST /api/experimental/fs/write` + project open flow), with improved directory validation and `last_session_id` persistence in `MainActivity.createProject()`.
- **Touch Keyboard Control Keys**: Replaced the `/`, `@`, and `!` touch bar symbols with native flat dark **`+`**, **`Esc`**, **`Ctrl`** (one-shot sticky toggle), and **`Tab`** keys shown strictly while the composer/keyboard is focused.

### Changed
- **Unified Action Button Aesthetics & Ergonomics**: Aligned the Mic, **`↑`** (Send), and **`■`** (Stop) buttons to the exact same `36×36` rounded-square (`10 px` radius) dark bordered slot and icon-only style, swapping cleanly with zero overlap. While working and typing with the keyboard open, shows **`Queue`** alongside a single **`↑`** button.
- **Instant Mic Reappearance & Ghost-Tap Protection**: Switched keyboard visibility detection to `WindowInsetsAnimation.Callback` (`onStart`/`onEnd`), fixed localized prompt `textarea` blur/`focusout` handling in `mobile-enhancer.js`, added `requestAnimationFrame` slot position tracking, and blocked accidental ghost clicks from `Stop` taps from launching voice dictation.
- **Composer Wrapping & User Bubble Readability**: Added `wrap_anywhere()` on the prompt editor so unbroken long strings wrap onto multiple lines cleanly, kept the effort picker intact alongside `clip_x()` on the model badge so it never overlaps its chevron, and reserved gutter space beside the user message options chevron so messages are never clipped or faded.

### Fixed
- **Stale WebView Cache Hangs**: Switched Rune local asset responses to `Cache-Control: no-store` and tied WebView cache clearing to `RUNE_WEB_TAG` in `MainActivity` / `OpenCodeService`, and removed the `/api/fs/list` interception hijack so project browsing works natively.

## [5.0.5] - 2026-12-15

### Added
- **Official OpenCode (Rune) Client Integration**: Replaced the legacy web client with the compiled **OpenCode (Rune)** Rust/WASM frontend (`anomalyco/opencode-rune`, `apps/web` `2f3114d433a`), unpacked into private app storage (`rune-web`) and served over loopback `http://127.0.0.1:4097` inside a fullscreen Android `WebView` with CSP-safe pre-boot configuration (`android-boot.js`).
- **Upgraded Local Engine (`v2.5.1`)**: Updated bundled native `arm64-v8a` OpenCode server (`127.0.0.1:4096`) with `--cors http://127.0.0.1:4097`, `home_memory`, and `sqlite_fts` session search.
- **Native Personal Assistant Capabilities**: Added local `ReminderReceiver` + `AlarmManager` persistent reminders (`remind` tool and `pc remind`), Clock alarms/timers (`pc alarm`, `pc timer`), Calendar intents (`pc calendar`), HITL dial/SMS/email/map/share/search intents, native Android `TextToSpeech` (`pc speak`), media playback (`pc media`), clipboard (`pc clip`), and live telemetry (`pc status`) plus `personal-assistant` skill.
- **Last-Session Resume**: Persists `last_session_id` across restarts via `SharedPreferences` and `AndroidBridge.saveLastSession` (falling back to the latest `/api/session` entry or creating a fresh session on first launch).
- **Updated Dual Memory Plugin**: Migrated memory plugin to `plugins/memory/index.js` + `package.json` paired with `home_memory` (`android-architecture.md` seed doc auto-migrated for `v5.0.5`).
- **Reproducible Asset Bundle**: Updated `scripts/fetch-assets.sh` and `scripts/build.sh` for `opencode-build-assets-v5.0.5.tar.gz` (including `rune-web.tar.gz`).

### Changed
- **Single Native Big Send/Stop Button**: Removed the duplicate mini floating send button; after Android voice dictation finishes, the soft keyboard stays suppressed (`suppressKeyboard`) while Rune displays its native bottom rectangular `Send`/`Stop` bar directly.
- **Clean Edge-to-Edge WindowInsets**: Consumed `WindowInsets` (`WindowInsets.CONSUMED` / `consumeSystemWindowInsets()`) in `MainActivity` and `SetupActivity` to prevent duplicate top/bottom padding in Android 15+ WebViews (`viewport-fit=cover`), matching `#080808` across `outer`, status bar, and navigation bar.
- **Robust TAR/GZIP Asset Extraction**: Updated `ensureAndStartRuneWeb()` to load `assets/rune-web.tar` (AGP-decompressed from `rune-web.tar.gz`), repacked the archive in clean GNU tar format, and added extension + `0x1F 0x8B` magic-byte detection in `extractTarAsset()` / `extractTar()`.

### Removed
- Removed 30+ unused legacy UI strings (including obsolete native assistant dialog placeholders), dead `MainActivity` helpers (`buildRuneHudBar()`, `buildAuthToken()`, `encodeUrlSafeBase64()`), and orphaned `ic_hud_menu.xml`.
- Removed legacy `plugins/memory.js` (replaced by `plugins/memory/`).

## [3.0.0] - 2026-12-03

### Added
- Native W^X trampoline & preload C helpers ([oc_wrap.c](app/src/main/jni/oc_wrap.c), [oc_preload.c](app/src/main/jni/oc_preload.c)) compiled cleanly with `-Wall -Wextra -Werror` and 16 KB ELF page alignment (`-Wl,-z,max-page-size=16384`).
- Declarative native dispatch mappings (`assets/toolchain/elf-symlinks.txt`, `assets/toolchain/script-wraps.txt`) linking 215 native `arm64-v8a` binaries cleanly from read-only `nativeLibraryDir`.
- Pre-bundled plugin runtime dependencies (`config/opencode-deps.tar.gz`, strict USTAR format, zero ELFs) so first-boot `/session` starts without blocking on npm package resolution.
- Loopback-restricted [network_security_config.xml](app/src/main/res/xml/network_security_config.xml) (`127.0.0.1` and `localhost` only) and `android:foregroundServiceType="specialUse"` metadata.
- Notification permission row in initial Setup ([SetupActivity.java](app/src/main/java/com/opencode/android/SetupActivity.java)) for Android 13+.
- Source-build asset fetcher (`scripts/fetch-assets.sh`), `opencode-build-assets-v3.0.0.tar.gz`, `SHA256SUMS.txt`, GitHub Actions CI, and upstream references.

### Changed
- Migrated application ID to `com.zarmanah.opencode` (`targetSdkVersion 35`, `minSdkVersion 24`).
- Signed release APKs with RSA-4096 v2 + v3 signing schemes (`v1` disabled).
- Made `Install built apps` optional in Setup so Storage access alone lets users enter Chat directly (`pc install` requests permission on demand if not yet granted).
- Fixed OpenJDK 21 launch infinite re-exec loop (`mustsetenv: TRUE`) by matching `LD_LIBRARY_PATH` prefix order in `oc_wrap`, switching executable path lookup to kernel `SYS_readlinkat`, and adding `realpath` / `dladdr` interposition for `libjli`/`libjvm`/`libjava`/`libawt` in `oc_preload`.
- Updated splash progression labels (`boot_starting`, `boot_preparing_engine`, `boot_configuring_wrappers`, `boot_starting_server`, `boot_active`) in English and Spanish.

### Removed
- Removed all ELF binaries from `assets/` (`assets/server/*` ELFs, `assets/bin/rg`, legacy `assets/bin/wrap/{java,javac,keytool,git,aapt2,adb}`, and ELFs inside `toolchain-native.tar`).
- Removed `BootReceiver`, `EngineFetcher`, `RECEIVE_BOOT_COMPLETED`, `ACCESS_WIFI_STATE`, global `usesCleartextTraffic`, and `app/dev_keystore.jks`.
- Removed `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` and the Setup battery exemption option so standard Android Doze/battery optimization applies when idle.

## [2.2.15] - 2026-11-27

- Extracted `CompatUtils` for Android 7.0+ (`minSdkVersion 24`) API compatibility and zero-error `:app:lintRelease`.
- Removed obsolete wireless ADB components and locked `InstallResultReceiver` (`exported="false"`).
- Added bundled-runtime HTTP health fallback in `opencode-maintenance` and localized error strings (EN/ES).

## [2.2.14] - 2026-11-26

- Clarified Security & Privacy documentation and full GNU GPLv3 license text.

## [2.1.2] - 2026-11-01

- Initial public release featuring native `ld-musl-aarch64` OpenCode execution, `MediaProjection` capture (`pc shot`), `PackageInstaller` (`pc install`), on-device Android App Factory (JDK 21, SDK, Gradle), and persistent memory plugin.

## Archived Release Downloads (v2.1.2–v3.0.0)

Historical download counts recorded from the GitHub API prior to removing earlier releases (not counted by GitHub's live `releases` API for active `v5.0.5+` assets):

| Release | APK (`opencode.apk`) | Build Assets | `SHA256SUMS.txt` | Total |
| :--- | ---: | ---: | ---: | ---: |
| `v2.1.2` | 573 | — | — | 573 |
| `v2.2.14` | 4 | — | — | 4 |
| `v2.2.15` | 52 | — | — | 52 |
| `v3.0.0` | 53 | 7 | 2 | 62 |
| **Subtotal (archived)** | **682** | **7** | **2** | **691** |

Active releases (`v5.0.5` and `v5.0.6+`) continue accumulating automatically in the live **Total Downloads** badge at the top of `README.md`.
