# Contributing to OpenCode APK for Android

Thank you for helping improve this **unofficial Android wrapper** for **[OpenCode (Rune)](https://github.com/anomalyco/opencode-rune)** and **[OpenCode](https://github.com/anomalyco/opencode)**!

## Scope of Contributions

- **Android host app & bridge**: `app/src/main/java/com/opencode/android/` (Java 8 compatibility targeting Android 7.0+ / API 24 to API 35+)
- **Native W^X dispatchers**: `app/src/main/jni/{oc_wrap.c,oc_preload.c}` (must compile cleanly with `-Wall -Wextra -Werror` and `-Wl,-z,max-page-size=16384`)
- **WebView bridge, CLI wrappers, cognitive memory & docs**: `app/src/main/assets/{mobile-enhancer.js,bin,config,plugins,skills}/`, `README.md`, translations (`res/values*`)

> Upstream AI agent/server logic belongs in [anomalyco/opencode](https://github.com/anomalyco/opencode), and upstream Rune Rust/WASM client UI belongs in [anomalyco/opencode-rune](https://github.com/anomalyco/opencode-rune).

## Building Locally

1. Clone the repository:
   ```bash
   git clone https://github.com/Zar-Manah/opencode-android-apk.git
   cd opencode-android-apk
   ```
2. Fetch the large pre-bundled toolchain, Android SDK, Gradle cache, compiled Rune web UI (`rune-web.tar.gz`), and native runtime binaries from GitHub Releases (excluded from Git due to GitHub's 100 MB per-file limit):
   ```bash
   ./scripts/fetch-assets.sh
   ```
3. Compile the release APK (falls back automatically to debug signing if private release keystore properties are not configured):
   ```bash
   ./scripts/build.sh
   ```
4. Verify Android Lint before opening a PR:
   ```bash
   ./gradlew :app:lintRelease
   ```

## Coding & Hygiene Standards

- Follow [.editorconfig](.editorconfig) (4 spaces, LF line endings, UTF-8).
- Keep all repository code, comments, commit messages, and documentation in English (user-facing Android UI strings support both English and Spanish under `values/` and `values-es/`).
- Preserve `minSdkVersion 24` compatibility cleanly via `CompatUtils` — never ship device-specific or chipset-specific hacks.
- Do not commit personal file paths, hardware fingerprints, `.apk` files, or `.jks` keystores.
