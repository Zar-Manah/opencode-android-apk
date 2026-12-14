# Security Policy

> **Unofficial Port Notice:** `Zar-Manah/opencode-android-apk` is an **unofficial, independent Android packaging and runtime wrapper** around the upstream [anomalyco/opencode](https://github.com/anomalyco/opencode) project ([opencode.ai](https://opencode.ai)). It is not affiliated with or maintained by Anomaly / OpenCode.

## Verifying Official Release Binaries

Always download release builds exclusively from [GitHub Releases](https://github.com/Zar-Manah/opencode-android-apk/releases) and verify both the SHA-256 checksum (`SHA256SUMS.txt`) and the APK signing certificate:

```bash
# Check SHA-256 digest against SHA256SUMS.txt
sha256sum -c SHA256SUMS.txt --ignore-missing

# Verify v2/v3 APK signature with Android SDK apksigner
apksigner verify -v --print-certs opencode.apk
```

Expected release signer (`v3.0.0+`):
- **Signer DN**: `CN=Zar-Manah, OU=OpenCode Android, O=Zar-Manah, L=Madrid, ST=Madrid, C=ES`
- **Certificate SHA-256**: `40e808c4c3b07620866ddcf46820e3580849a93b95f9434cb35986d9156af643`
- **Public Key SHA-256**: `def29a8f7f7cfd9ed21645f6c0b3f3451252ae75c5029ea4adb83ca548c5e4f8`
- **Algorithm**: RSA 4096-bit (APK Signature Scheme v2 + v3)

## Local Runtime Isolation & Hardening

- **Loopback Binding Only**: The OpenCode `v2.5.1` engine (`127.0.0.1:4096`, per-boot Basic auth + explicit `--cors http://127.0.0.1:4097`), the compiled **OpenCode (Rune)** static Web UI server (`127.0.0.1:4097`), and the Android device bridge (`127.0.0.1:4399`) bind strictly to loopback.
- **Per-Session Bridge Auth**: Requests to `127.0.0.1:4399` require a cryptographically random `X-Bridge-Token` generated at runtime.
- **Cleartext Policy**: [network_security_config.xml](app/src/main/res/xml/network_security_config.xml) restricts cleartext HTTP strictly to `127.0.0.1` and `localhost`; all external traffic enforces TLS.
- **W^X Compliance**: All executable binaries ship in `lib/arm64-v8a/*.so` (`nativeLibraryDir`) rather than unpacking executables to writable app storage.
- **Permissions**: No root, Accessibility services, device-admin APIs, or telemetry SDKs are included.

## Reporting a Vulnerability

If you discover a security issue in the **Android wrapper, JNI dispatchers, or local bridge**:
- Please open a GitHub Security Advisory via the repository's **Security** tab (or file a sanitized report without secrets/tokens in Issues).
- For vulnerabilities in the **upstream OpenCode agent/server itself**, please report them directly to [anomalyco/opencode](https://github.com/anomalyco/opencode/security).
