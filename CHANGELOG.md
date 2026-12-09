# Changelog

All notable changes to this unofficial Android port (`Zar-Manah/opencode-android-apk`) are documented in this file.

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
