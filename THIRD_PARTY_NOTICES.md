# Third-Party Notices & Upstream References

**OpenCode APK for Android (`Zar-Manah/opencode-android-apk`)** is an unofficial, independent Android packaging and runtime wrapper licensed under the **GNU General Public License v3.0** ([LICENSE.md](LICENSE.md)). It bundles and integrates the following upstream open-source projects without claiming official affiliation:

| Component | Upstream Project | Role in This Port | License |
|---|---|---|---|
| **OpenCode** | [anomalyco/opencode](https://github.com/anomalyco/opencode) · [opencode.ai](https://opencode.ai) | Core AI coding agent CLI/server engine (`v2.5.1`) | MIT |
| **OpenCode (Rune)** | [anomalyco/opencode-rune](https://github.com/anomalyco/opencode-rune) | Official Rust/WASM client UI (`apps/web`, served locally on `127.0.0.1:4097`) | MIT |
| **Bun** | [oven-sh/bun](https://github.com/oven-sh/bun) | Embedded JavaScript/TypeScript runtime powering OpenCode & `pc` scripts | MIT |
| **musl libc** | [musl.libc.org](https://musl.libc.org/) | Userspace dynamic linker (`ld-musl-aarch64`) for native arm64 execution | MIT |
| **OpenJDK 21** | [openjdk.org](https://openjdk.org/) · [termux-packages](https://github.com/termux/termux-packages) | On-device `java`, `javac`, `keytool`, and JVM runtime (`java-21-openjdk`) | GPL-2.0 w/ Classpath Exception |
| **Android SDK & Build Tools** | [developer.android.com/tools](https://developer.android.com/tools) | `android-35` platform JAR, `d8`, `apksigner`, `aapt2`, `adb` | Apache-2.0 |
| **Gradle** | [gradle.org](https://gradle.org/) | On-device build system (`gradle-oc`, offline AGP cache) | Apache-2.0 |
| **ripgrep** | [BurntSushi/ripgrep](https://github.com/BurntSushi/ripgrep) | Fast recursive workspace search (`rg`) | Unlicense / MIT |
| **Git** | [git-scm.com](https://git-scm.com/) · [termux-packages](https://github.com/termux/termux-packages) | On-device version control toolchain | GPL-2.0 |
