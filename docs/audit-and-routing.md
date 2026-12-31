# Ka-10 DevSecOps Audit, Multi-Model Routing & Mobile Dispatch Runbook

- **Target Repository**: `pengawasencengsuherman-glitch/Ka-10` (branch: `main`)
- **Distribution Mode**: `PRIVATE_PERSONAL_USE_ONLY` (sideload APK; zero Play Store review overhead)
- **Setup Policy**: `ZERO_USER_INPUT_SETUP` (no broker login, no API keys required in-app)
- **Reference Scope Note**: Patterns below adapt general engineering principles inspired by `cloudflare/security-audit-skill`, `yetone/magpie`, `pingdotgg/t3code`, and `milind-soni/OpenMausBot`. Those external repositories were **not** imported, copied, or remotely audited here, and no external agent server or relay plugin is embedded inside the APK.

---

## 1. Scan-and-Reverify Security Audit Gate

Adapted from scan-and-reverify audit discipline:

1. **Automated Gate (fail-closed)**:
   ```bash
   bash scripts/pre-release-security-audit.sh --strict
   ```
   Checks performed locally and in `.github/workflows/build-personal-release.yml` (`unit-tests` and `build-release`):
   - `.env.example` exists (required by Secrets Gradle Plugin).
   - No hardcoded `AIza…`, `ghp_…`, `github_pat_…`, `sk-…`, or `PRIVATE KEY` blocks in `app/src/`, `app/build.gradle.kts`, `.github/`, `scripts/`, or `metadata.json`.
   - No `allowBackup="true"`, `cleartextTrafficPermitted="true"`, `fallbackToDestructiveMigration`, `WebView`, `DexClassLoader`, `PathClassLoader`, or `ProcessBuilder` in `app/src/main/`.
   - No non-namespace `http://` URLs in `app/src/main/`.
   - `FreeMarketClient.kt` enforces `require(url.startsWith("https://"))`.
   - Only `MainActivity` is `android:exported="true"` in `app/src/main/AndroidManifest.xml`.
   - `app/src/main/res/xml/file_paths.xml` stays tightly scoped to `cache-path` `exports/`.
   - Zero `!!` force-unwraps in `app/src/main/java/`.
   - Zero stale `percobaan-9` references in `.github/` or `scripts/`.
   - Release workflow preserves `contents: write`, explicit `-R "${REPO}"` fallback to `pengawasencengsuherman-glitch/Ka-10`, and artifact verification for `app-release.apk`, `release-sha256.txt`, and `apksigner-report.txt`.

2. **Re-Verification Against False Positives**:
   - `http://schemas.android.com/apk/res/android`: XML namespace identifier, **not** network traffic.
   - `debug.keystore.base64`: Template debug keystore used only for `debug` builds; never used by `buildTypes.release` (which reads `KEYSTORE_PATH` / GitHub Secrets).
   - `.env.example` (`GEMINI_API_KEY=your_api_key_here`): Inert placeholder for Secrets Gradle Plugin; `BuildConfig.GEMINI_API_KEY` has zero references in `app/src/main/java/`.
   - `FOREGROUND_SERVICE_SPECIAL_USE` and `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`: Intentional for private sideloaded 24/5 XAU/USD monitoring (non-Play distribution).

---

## 2. Multi-Model Audit Routing & Secret Boundary

Adapted from primary + second-pass model routing discipline:

| Pass | Role | Allowed Input | Expected Output |
|---|---|---|---|
| Primary | Feature / fix implementation | Repo code & non-secret specs | Minimal diff + unit tests |
| Second-Pass Auditor | Independent diff & security review | `git diff` + `scripts/pre-release-security-audit.sh` output + file excerpts | Evidence-bound `[VERIFIED]` / `[MODIFIED]` / `[BLOCKED/UNVERIFIED]` findings |

### Hard Secret Boundary (Non-Negotiable)
- **Never** send `GH_TOKEN`, `KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD`, `*.jks`, `*.pass`, or private repo archives to free, no-login, no-key, or unverified third-party relay/proxy endpoints.
- Keep signing key generation and secret uploads strictly inside a trusted local terminal or GitHub Codespace via:
  ```bash
  bash scripts/setup-ka10-secrets.sh
  ```
- Keystore files live outside git under `~/.goldnote-xau-signing/` (`chmod 700` dir, `chmod 600` files) and are ignored by `.gitignore` (`*.jks`, `*.keystore`, `*.pass`).

---

## 3. Mobile-Friendly Remote Control Flow

Adapted from lightweight remote agent dispatch ergonomics — **zero agent server inside the APK**:

1. **One-time signing secrets setup** (local terminal or GitHub Codespace):
   ```bash
   bash scripts/setup-ka10-secrets.sh
   ```
2. **Trigger release from mobile browser or GitHub Mobile app**:
   - Open **Actions → Build Personal Release APK → Run workflow**.
   - Inputs:
     - `run_tests`: `true` (mandatory fail-fast unit test gate).
     - `allow_ephemeral_keystore`: `false` (use persistent GitHub Secrets for in-place upgrades).
     - `publish_release`: `true` to publish a private prerelease with APK, SHA-256, and `apksigner` report.
   - Alternative: push a semantic tag matching `v*`.
3. **Preserved Ka-10 App Contracts** (do not break during refactors):
   - Exact 11-engine (7-family) parity.
   - Signal Recap (`Sinyal` tab), Best Engine (`Engine` tab), read-only `control_regime_badge`, 4 primary tabs + 1-tap `Hitung` (`nav_calc`).
   - Obsidian Minimalist palette (`#0B0C0E`, `#14161A`, `1.dp #262930`, `#D4AF37`, `#2ECC71`, `#E74C3C`, `#8E95A2`, tabular numerals `tnum`).

---

## 4. Optional Isolated VM Verification

For running audit/unit tests inside a disposable sandbox with **no signing secrets mounted**:

```bash
docker run --rm -it \
  -v "$(pwd):/workspace:ro" \
  -w /workspace \
  eclipse-temurin:21-jdk \
  bash scripts/pre-release-security-audit.sh --strict
```

Notes:
- Mount read-only (`:ro`) for static audit checks; copy into a writable tmpfs/working dir inside the container before running `./gradlew :app:testDebugUnitTest --console=plain --no-daemon`.
- Never pass `KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD`, or `GH_TOKEN` into an untrusted container or VM.

---

## 5. Pre-Install Sideload Verification

After downloading artifacts from the GitHub Release:

```bash
sha256sum -c release-sha256.txt
apksigner verify --verbose --print-certs app-release.apk
```

Confirm:
- `sha256sum -c` reports `OK`.
- `apksigner` confirms valid v2/v3 signatures and matching certificate SHA-256 digest before upgrading in-place (otherwise export JSON backup inside the app first).
