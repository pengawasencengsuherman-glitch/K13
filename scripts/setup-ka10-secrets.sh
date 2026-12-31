#!/usr/bin/env bash
# One-command automatic keystore & GitHub Secrets setup for private sideload releases.
# Never commits keys or passwords into the repository.
# Usage (local terminal or free GitHub Codespace on Ka-10):
#   bash scripts/setup-ka10-secrets.sh
# Optional env overrides:
#   REPO="pengawasencengsuherman-glitch/Ka-10"
#   KEYSTORE_DIR="$HOME/.goldnote-xau-signing"
#   ALIAS_NAME="upload"

set -euo pipefail

REPO="${REPO:-${GITHUB_REPOSITORY:-pengawasencengsuherman-glitch/Ka-10}}"
KEYSTORE_DIR="${KEYSTORE_DIR:-$HOME/.goldnote-xau-signing}"
KEYSTORE_FILE="${KEYSTORE_DIR}/ka10-upload.jks"
PASS_FILE="${KEYSTORE_DIR}/ka10-upload.pass"
ALIAS_NAME="${ALIAS_NAME:-upload}"

for bin in keytool openssl base64 gh; do
  if ! command -v "${bin}" >/dev/null 2>&1; then
    echo "ERROR: '${bin}' belum terinstal. Jalankan skrip ini di terminal lokal yang sudah memasang JDK + GitHub CLI, atau di GitHub Codespaces." >&2
    exit 1
  fi
done

if ! gh auth status >/dev/null 2>&1; then
  echo "Belum login GitHub CLI. Menjalankan 'gh auth login'..."
  gh auth login
fi

mkdir -p "${KEYSTORE_DIR}"
chmod 700 "${KEYSTORE_DIR}"

if [[ -f "${KEYSTORE_FILE}" && -f "${PASS_FILE}" ]]; then
  echo "Keystore persisten ditemukan di ${KEYSTORE_FILE} (menjaga update APK in-place)."
  PASSWORD="$(<"${PASS_FILE}")"
elif [[ -f "${KEYSTORE_FILE}" && ! -f "${PASS_FILE}" ]]; then
  if [[ -n "${KEYSTORE_PASSWORD:-}" ]]; then
    PASSWORD="${KEYSTORE_PASSWORD}"
  else
    read -r -s -p "Masukkan password untuk keystore yang sudah ada (${KEYSTORE_FILE}): " PASSWORD
    echo
  fi
else
  if [[ -n "${KEYSTORE_PASSWORD:-}" ]]; then
    PASSWORD="${KEYSTORE_PASSWORD}"
  else
    PASSWORD="$(openssl rand -hex 24)"
  fi
  echo "Membuat keystore PKCS12 RSA-4096 baru di ${KEYSTORE_FILE}..."
  keytool -genkeypair \
    -keystore "${KEYSTORE_FILE}" \
    -storetype PKCS12 \
    -alias "${ALIAS_NAME}" \
    -keyalg RSA \
    -keysize 4096 \
    -validity 3650 \
    -storepass "${PASSWORD}" \
    -keypass "${PASSWORD}" \
    -dname "CN=GoldNote XAU Personal, OU=Personal, O=Personal, L=Jakarta, S=JK, C=ID"
  chmod 600 "${KEYSTORE_FILE}"
  umask 077
  printf '%s' "${PASSWORD}" > "${PASS_FILE}"
  chmod 600 "${PASS_FILE}"
  echo "Keystore & password backup tersimpan aman (chmod 600) di ${KEYSTORE_DIR} (DI LUAR repo git)."
fi

KEYSTORE_B64="$(base64 < "${KEYSTORE_FILE}" | tr -d '\n')"

echo "Mengisi GitHub Secrets ke ${REPO}..."
printf '%s' "${KEYSTORE_B64}" | gh secret set KEYSTORE_BASE64 -R "${REPO}"
printf '%s' "${PASSWORD}" | gh secret set STORE_PASSWORD -R "${REPO}"
printf '%s' "${PASSWORD}" | gh secret set KEY_PASSWORD -R "${REPO}"

echo "Selesai! Verifikasi daftar secrets (hanya nama, tanpa nilai):"
gh secret list -R "${REPO}"
echo "Sekarang jalankan workflow 'Build Personal Release APK' di Actions tab GitHub (atau tag v*)."
echo "PENTING: Simpan cadangan folder ${KEYSTORE_DIR} di tempat pribadi agar update APK selalu in-place."
