#!/usr/bin/env bash
# Build standalone release APK for OpenCode Android (arm64-v8a).
# Usage: ./scripts/build.sh [--fetch]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [ -z "${JAVA_HOME:-}" ] && [ -d "/opt/homebrew/opt/openjdk@17" ]; then
  export JAVA_HOME="/opt/homebrew/opt/openjdk@17"
fi
if [ -z "${ANDROID_HOME:-}" ] && [ -d "$HOME/Library/Android/sdk" ]; then
  export ANDROID_HOME="$HOME/Library/Android/sdk"
fi
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$PATH"

cd "$ROOT"

REQUIRED_ASSETS=(
  "app/src/main/jniLibs/arm64-v8a/liboc_opencode.so"
  "app/src/main/jniLibs/arm64-v8a/liboc_musl.so"
  "app/src/main/assets/toolchain/toolchain-native.tar"
  "app/src/main/assets/sdk/sdk-native.tar"
  "app/src/main/assets/gradle-cache/gradle-cache.tar"
  "app/src/main/assets/config/opencode-deps.tar.gz"
  "app/src/main/assets/rune-web.tar.gz"
)

missing=0
for f in "${REQUIRED_ASSETS[@]}"; do
  if [ ! -f "$f" ]; then
    missing=1
    break
  fi
done

if [ "$missing" -eq 1 ]; then
  if [ "${1:-}" = "--fetch" ]; then
    ./scripts/fetch-assets.sh
  else
    echo "Missing large pre-bundled binary assets (excluded from Git due to GitHub's 100 MB file limit)." >&2
    echo "Run './scripts/fetch-assets.sh' (or './scripts/build.sh --fetch') to download and verify them from GitHub Releases." >&2
    exit 1
  fi
fi

./gradlew :app:assembleRelease
APK=$(ls app/build/outputs/apk/release/*-release-arm64-v8a.apk | head -n 1)
ls -lh "$APK"
if command -v shasum >/dev/null 2>&1; then
  shasum -a 256 "$APK"
elif command -v sha256sum >/dev/null 2>&1; then
  sha256sum "$APK"
fi
