#!/usr/bin/env bash
# fetch-assets.sh: download and verify pre-bundled large binary assets from GitHub Releases.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REPO="${OPENCODE_ASSETS_REPO:-Zar-Manah/opencode-android-apk}"
TAG="${1:-${OPENCODE_ASSETS_TAG:-v3.0.0}}"
BUNDLE="opencode-build-assets-${TAG}.tar.gz"
SUMS="SHA256SUMS.txt"
BASE_URL="https://github.com/${REPO}/releases/download/${TAG}"

TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/opencode-assets.XXXXXX")"
trap 'rm -rf "$TMP_DIR"' EXIT

download_file() {
  local name="$1"
  local dest="$2"
  echo "Downloading ${name} from ${REPO} (${TAG})..."
  if command -v curl >/dev/null 2>&1; then
    curl -fL --retry 3 --progress-bar "${BASE_URL}/${name}" -o "$dest"
  elif command -v wget >/dev/null 2>&1; then
    wget -q --show-progress -O "$dest" "${BASE_URL}/${name}"
  elif command -v gh >/dev/null 2>&1; then
    gh release download "$TAG" --repo "$REPO" --pattern "$name" --dir "$(dirname "$dest")"
  else
    echo "Error: curl, wget, or gh CLI is required." >&2
    exit 1
  fi
}

sha256_file() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | awk '{print $1}'
  else
    echo "Error: sha256sum or shasum is required for checksum verification." >&2
    exit 1
  fi
}

download_file "$SUMS" "${TMP_DIR}/${SUMS}"
download_file "$BUNDLE" "${TMP_DIR}/${BUNDLE}"

EXPECTED="$(awk -v f="$BUNDLE" '$2 == f || $2 == ("*" f) {print $1; exit}' "${TMP_DIR}/${SUMS}")"
ACTUAL="$(sha256_file "${TMP_DIR}/${BUNDLE}")"
if [ -n "$EXPECTED" ]; then
  if [ "$EXPECTED" != "$ACTUAL" ]; then
    echo "Checksum mismatch for ${BUNDLE}!" >&2
    echo "  Expected: $EXPECTED" >&2
    echo "  Actual:   $ACTUAL" >&2
    exit 1
  fi
  echo "Verified SHA-256: $ACTUAL"
else
  echo "Warning: ${BUNDLE} entry not found in ${SUMS}, continuing."
fi

echo "Extracting assets into app/src/main/..."
mkdir -p "${ROOT}/app/src/main"
tar -xzf "${TMP_DIR}/${BUNDLE}" -C "${ROOT}/app/src/main"

# Recompile native W^X C helpers if Android NDK is available locally
ANDROID_SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -n "$ANDROID_SDK" ] && [ -d "${ANDROID_SDK}/ndk" ]; then
  NDK_BIN=$(ls -d "${ANDROID_SDK}"/ndk/*/toolchains/llvm/prebuilt/*/bin 2>/dev/null | sort -V | tail -n 1 || true)
  if [ -n "$NDK_BIN" ] && [ -x "${NDK_BIN}/aarch64-linux-android24-clang" ]; then
    echo "Rebuilding native helpers (oc_wrap.c, oc_preload.c)..."
    mkdir -p "${ROOT}/app/src/main/jniLibs/arm64-v8a"
    "${NDK_BIN}/aarch64-linux-android24-clang" -O2 -Wall -Wextra -Werror -fPIE -pie -Wl,-z,max-page-size=16384 \
      "${ROOT}/app/src/main/jni/oc_wrap.c" \
      -o "${ROOT}/app/src/main/jniLibs/arm64-v8a/liboc_wrap.so"
    "${NDK_BIN}/aarch64-linux-android24-clang" -O2 -Wall -Wextra -Werror -shared -fPIC -Wl,-z,max-page-size=16384 \
      "${ROOT}/app/src/main/jni/oc_preload.c" -ldl \
      -o "${ROOT}/app/src/main/jniLibs/arm64-v8a/liboc_preload.so"
  fi
fi

echo "All build assets installed cleanly."
