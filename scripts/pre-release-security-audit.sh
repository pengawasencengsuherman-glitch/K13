#!/usr/bin/env bash
# Fail-closed pre-release security & workflow audit gate for Ka-10 (GoldNote XAU).
# Adapted conceptually from scan-and-reverify audit principles; zero external network calls.
# Usage:
#   bash scripts/pre-release-security-audit.sh           # advisory + summary
#   bash scripts/pre-release-security-audit.sh --strict  # exit 1 on any critical failure

set -euo pipefail

STRICT=0
if [[ "${1:-}" == "--strict" ]]; then
  STRICT=1
fi

CRITICAL_FAILURES=0
ADVISORY_WARNINGS=0

pass() { printf '[PASS] %s\n' "$1"; }
warn() { printf '[WARN] %s\n' "$1"; ADVISORY_WARNINGS=$((ADVISORY_WARNINGS + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; CRITICAL_FAILURES=$((CRITICAL_FAILURES + 1)); }

echo "=== Ka-10 Pre-Release Security Audit Gate ==="

# 1. Secrets Gradle Plugin guard
if [[ -f ".env.example" ]]; then
  pass ".env.example present (Secrets Gradle Plugin guard)"
else
  fail ".env.example missing (breaks Secrets Gradle Plugin builds)"
fi

# 2. High-confidence secret token scan (excludes this script & docs to avoid self-matching patterns)
SECRET_PATTERN='AIza[0-9A-Za-z_-]{35}|ghp_[0-9A-Za-z]{20,}|github_pat_[0-9A-Za-z_]{20,}|sk-[0-9A-Za-z]{20,}|BEGIN (RSA |EC |OPENSSH |DSA )?PRIVATE KEY'
SECRET_HITS="$(grep -rnIE "${SECRET_PATTERN}" \
  app/src/ app/build.gradle.kts .github/ scripts/ metadata.json \
  --exclude="pre-release-security-audit.sh" 2>/dev/null || true)"
if [[ -z "${SECRET_HITS}" ]]; then
  pass "No hardcoded cloud/GitHub/AI/private-key tokens found"
else
  fail "Potential hardcoded secret(s) detected:"
  printf '%s\n' "${SECRET_HITS}"
fi

# 3. Dangerous Android config / dynamic code / WebView checks
DANGEROUS_PATTERN='allowBackup="true"|cleartextTrafficPermitted="true"|fallbackToDestructiveMigration|WebView|DexClassLoader|PathClassLoader|ProcessBuilder'
DANGEROUS_HITS="$(grep -rnIE "${DANGEROUS_PATTERN}" app/src/main/ 2>/dev/null || true)"
if [[ -z "${DANGEROUS_HITS}" ]]; then
  pass "No allowBackup=true, cleartext=true, destructive migration, WebView, DCL, or ProcessBuilder"
else
  fail "Dangerous Android pattern(s) detected in app/src/main/:"
  printf '%s\n' "${DANGEROUS_HITS}"
fi

# 4. Non-namespace http:// URLs in app/src/main/
HTTP_HITS="$(grep -rnIE 'http://' app/src/main/ 2>/dev/null | grep -v 'http://schemas.android.com/' || true)"
if [[ -z "${HTTP_HITS}" ]]; then
  pass "No non-namespace cleartext http:// URLs in app/src/main/"
else
  fail "Cleartext http:// URL(s) detected in app/src/main/:"
  printf '%s\n' "${HTTP_HITS}"
fi

# 5. HTTPS enforcement guard in FreeMarketClient.kt
if grep -qF 'require(url.startsWith("https://"))' app/src/main/java/com/example/data/FreeMarketClient.kt; then
  pass "FreeMarketClient.kt enforces HTTPS-only runtime guard"
else
  fail "FreeMarketClient.kt missing HTTPS-only runtime guard"
fi

# 6. Exported components check: only MainActivity may be android:exported="true"
EXPORTED_TRUE="$(grep -n 'android:exported="true"' app/src/main/AndroidManifest.xml || true)"
EXPORTED_COUNT="$(printf '%s\n' "${EXPORTED_TRUE}" | sed '/^$/d' | wc -l | tr -d ' ')"
if [[ "${EXPORTED_COUNT}" -eq 1 ]] && grep -B2 -A1 'android:exported="true"' app/src/main/AndroidManifest.xml | grep -q 'MainActivity'; then
  pass "Only MainActivity is exported=\"true\" in AndroidManifest.xml"
else
  fail "Unexpected exported=\"true\" component(s) in AndroidManifest.xml (count=${EXPORTED_COUNT})"
  printf '%s\n' "${EXPORTED_TRUE}"
fi

# 7. FileProvider scoping check
if grep -qF 'path="exports/"' app/src/main/res/xml/file_paths.xml && \
   ! grep -qE 'external-path|root-path|path="\."|path=""' app/src/main/res/xml/file_paths.xml; then
  pass "FileProvider file_paths.xml is tightly scoped to cache exports/"
else
  fail "FileProvider file_paths.xml is missing exports/ scope or allows overly broad path"
fi

# 8. Force-unwrap (!!) check in main Kotlin sources
BANG_HITS="$(grep -rnIE '!!' app/src/main/java/ 2>/dev/null || true)"
if [[ -z "${BANG_HITS}" ]]; then
  pass "Zero Kotlin force-unwrap (!!) operators in app/src/main/java/"
else
  warn "Found Kotlin force-unwrap (!!) operator(s) in app/src/main/java/:"
  printf '%s\n' "${BANG_HITS}"
fi

# 9. Stale repo slug check in workflows/scripts
STALE_SLUG_HITS="$(grep -rnIE 'percobaan-9' .github/ scripts/ --exclude="pre-release-security-audit.sh" 2>/dev/null || true)"
if [[ -z "${STALE_SLUG_HITS}" ]]; then
  pass "No stale 'percobaan-9' repository references in .github/ or scripts/"
else
  fail "Stale repository reference found:"
  printf '%s\n' "${STALE_SLUG_HITS}"
fi

# 10. Release workflow integrity checks
WF=".github/workflows/build-personal-release.yml"
if [[ -f "${WF}" ]]; then
  if grep -qF 'contents: write' "${WF}" && \
     grep -qF 'REPO="${GITHUB_REPOSITORY:-pengawasencengsuherman-glitch/K11}"' "${WF}" && \
     grep -qF 'gh release view "${TAG}" -R "${REPO}"' "${WF}" && \
     grep -qF 'gh release upload "${TAG}"' "${WF}" && \
     grep -qF 'gh release create "${TAG}"' "${WF}" && \
     grep -qF 'app-release.apk' "${WF}" && \
     grep -qF 'release-sha256.txt' "${WF}" && \
     grep -qF 'apksigner-report.txt' "${WF}"; then
    pass "Release workflow keeps contents: write, explicit -R repo target, and 3-file upload verification"
  else
    fail "Release workflow is missing one or more required hardening guards (contents: write / -R repo / artifact checks)"
  fi
else
  fail "Missing workflow file: ${WF}"
fi

# 11. Advisory checks (non-blocking)
if [[ -f "app/schemas/com.example.data.local.VaultDatabase/1.json" ]]; then
  pass "VaultDatabase Room schema 1.json committed"
else
  warn "VaultDatabase Room schema 1.json not found in app/schemas/"
fi

if [[ -f "app/schemas/com.example.aurum.data.local.AurumDatabase/1.json" ]]; then
  pass "AurumDatabase Room schema 1.json committed"
else
  warn "AurumDatabase Room schema 1.json not committed under app/schemas/ (exportSchema=true)"
fi

if [[ -f "debug.keystore.base64" ]]; then
  warn "Template debug.keystore.base64 present (public debug key only; NEVER used for release signing)"
fi

if grep -qF 'BuildConfig.GEMINI_API_KEY' app/src/main/java/ 2>/dev/null; then
  warn "BuildConfig.GEMINI_API_KEY is referenced in app/src/main/java/"
else
  pass "No BuildConfig.GEMINI_API_KEY references in app/src/main/java/ (.env.example placeholder is inert)"
fi

echo "=== Summary: critical_failures=${CRITICAL_FAILURES} advisory_warnings=${ADVISORY_WARNINGS} ==="

if [[ "${CRITICAL_FAILURES}" -gt 0 && "${STRICT}" -eq 1 ]]; then
  exit 1
fi
exit 0
