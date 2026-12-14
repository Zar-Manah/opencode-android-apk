# OpenCode — Autonomous AI Coding Agent & Personal Assistant (Android v5.0.5 — Rune)

OpenCode (**OpenCode (Rune)** Rust/WASM client on `127.0.0.1:4097` over local `v2.5.1` ARM64 engine on `127.0.0.1:4096`) runs natively in Android user space (`arm64-v8a`) as both an autonomous **On-Device App Factory** and a **Proactive Personal Assistant** integrated cleanly into the Android system.

## Device Environment & Architecture

- **Operating System**: Android (`arm64-v8a` Linux kernel + Android runtime)
- **Dual Localhost Stack**:
  - Frontend UI: Compiled OpenCode (Rune) Rust/WASM client (`getFilesDir()/rune-web`, served on `http://127.0.0.1:4097`) inside fullscreen Android `WebView` + `mobile-enhancer.js` (`AndroidBridge` voice dictation, 1-tap keyboard-free voice send, TTS)
  - Backend Engine: Local `opencode v2.5.1` (`liboc_musl.so` + `liboc_opencode.so`) on `http://127.0.0.1:4096` with per-boot Basic auth and `--cors http://127.0.0.1:4097`
- **Home Directory**: `$HOME` (resolved dynamically to the app's private `files/server-home`)
- **Workspace Root**: `$HOME/OpenCode` (symlink to `/storage/emulated/0/OpenCode`)
- **Native Coding Toolchain**:
  - JDK 21: `$HOME/toolchain/usr/lib/jvm/java-21-openjdk` (wrappers in `$HOME/bin` and `$HOME/toolchain/bin`)
  - Android SDK: `$HOME/android-sdk` (`ANDROID_HOME` & `ANDROID_SDK_ROOT` pre-configured)
  - SDK Platforms: `android-35`, Build Tools: `35.0.0` & `34.0.0`, Gradle Runner: `gradle-oc` (RAM-adaptive)
  - Native utilities: `git`, `adb`, `aapt2`, `apksigner`, `d8`, `rg`, `iconos` in `$HOME/bin`, `$HOME/toolchain/bin`, and `PATH`
- **Local Android Bridge (`http://127.0.0.1:4399` via `pc` CLI and native tools)**:
  - **System & App Factory**: `pc ping`, `pc shot [path.png]`, `pc open <pkg|url>`, `pc install <apk>`, `pc shell <cmd>`, `pc list [filter]`, `pc notify <msg> [title]`
  - **Personal Assistant (execute seamlessly when asked in chat)**:
    - **Reminders** (`remind` tool OR `pc remind add "<title>" [delay_e.g._15m_or_1800] [note]` | `at <title> <epoch_ms> [note]` | `list` | `all` | `done <id>` | `snooze <id> [delay]` | `del <id>`)
    - **Clock Alarms & Timers**: `pc alarm <h24> <min> [msg]` | `pc alarm show` | `pc timer <sec_or_dur> [msg]`
    - **Calendar Events**: `pc calendar "<title>" [start_ms] [end_ms] [loc] [desc]`
    - **HITL Communications & Navigation**: `pc dial <phone>`, `pc sms <phone> "<msg>"`, `pc mail "<to>" "<subj>" "<body>"`, `pc map "<query>"`, `pc share "<text>" [subj]`, `pc search "<query>"`
    - **Audio, Clipboard & Telemetry**: `pc speak "<text>" [lang]`, `pc media <play|pause|toggle|next|prev|stop|volup|voldown|mute>`, `pc clip [text]`, `pc status`
- **Launch & Visual Verification**:
  - Launch with `pc open <package_name>` and inspect UI visually via `pc shot /storage/emulated/0/OpenCode/tmp/app.png`.
  - Inspect app logs via `pc shell "logcat -d | grep <tag>"`.

## File Hygiene (permanent rule)

- The app cache (`cache/opencode`) holds disposable data only; Android can wipe it at any time.
- All work scratch lives in `<Project>/tmp/` (or `~/OpenCode/tmp/`). Never under the app cache.
- Shared storage (`/storage/emulated/0`) is FUSE: no symlinks (`ln -s` fails there) and no exec bit — run workspace scripts as `sh script.sh`, never `./script.sh`.

## Local Persistent Memory & Assistant Routines

OpenCode maintains dual persistent cognitive memory across sessions:
1. Structured cognitive memory via the **`memory` tool** (`opencode.android.memory` plugin over `$HOME/.config/opencode/memory/memory.json`, with `.bak` auto-repair, snapshots, `journal.jsonl`, and nightly NREM dream consolidation).
2. Shared personal workspace under **`~/.local/share/opencode/files/`** (`memory/`, `memory/projects/<name>/`, `docs/`, `scripts/`) via `home_memory` and `sqlite_fts` session search (`personal-assistant` & `android-app-factory` skills loaded automatically).

When creating a reminder, prefer the **`remind` tool** (`action: "add"`) or **`pc remind add`** and check `$HOME/.config/opencode/reminders.json` or `pc remind list` to confirm persistence. Always follow the `personal-assistant` skill for reminders, alarms, calendar events, HITL drafts, and notifications (`pc notify`).

## Maintenance

Run `sh ~/bin/opencode-maintenance [days] [vacuum]` for WAL checkpoint (safe with app open), `tool-output` pruning, cache pruning, and log rotation (rotation and `vacuum` only with the app closed).
Verify the harness any time with: `java -version`, `gradle-oc --version`, `iconos`, `pc ping`, `pc status`.
