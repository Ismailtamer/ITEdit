# Releases, signing and Obtainium

## Pipeline (`.github/workflows/android-build.yml`)
- **Pull request:** `./gradlew test assembleDebug`, debug APK uploaded as a 7-day artifact.
- **Push to `main`:** the same, then `assembleRelease` signed with the release key, published as GitHub Release
  `v0.1.<run_number>` with asset `ITEdit-0.1.<run_number>.apk`. `versionCode` = workflow run number, so every
  release is an upgrade.
- If signing secrets are missing, the release job only prints a warning; the build job still runs.

## Signing secrets (repository settings, Secrets and variables, Actions)
| Secret | Value |
|---|---|
| `ITEDIT_KEYSTORE_BASE64` | `base64 -w0 release.jks` |
| `ITEDIT_KEYSTORE_PASSWORD` | keystore password |
| `ITEDIT_KEY_ALIAS` | key alias, e.g. `itedit` |
| `ITEDIT_KEY_PASSWORD` | key password (PKCS12: same as keystore password) |

Create the keystore once (any machine with a JDK):
```bash
keytool -genkeypair -v -storetype PKCS12 -keystore release.jks -alias itedit \
  -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=ITEdit"
```
Keep `release.jks` and its password in a password manager or offline backup. Never commit it.

## Obtainium setup (phone)
1. Add app, source URL `https://github.com/Ismailtamer/ITEdit`.
2. Leave "Include prereleases" off. If later releases carry several APKs (per-ABI), set the APK filter regex to
   `arm64-v8a|ITEdit-[0-9.]+\.apk$`.
3. Enable background update checks. Updates install silently on Android 12+ when Obtainium was the installer.

## Claude Code GitHub Action
Add secret `CLAUDE_CODE_OAUTH_TOKEN` (from `claude setup-token`, uses the Claude Pro subscription, no API
credits). Then comment `@claude <task>` on an issue or PR.

## Jules
Jules reads `AGENTS.md`. In Jules' repo settings, use this setup script:
```bash
./gradlew :core:timeline:test :core:subtitle:test --console=plain -q
```
