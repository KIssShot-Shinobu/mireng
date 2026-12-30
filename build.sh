#!/usr/bin/env bash
# Build Mireng tanpa Gradle: javac + d8 + aapt2 + zipalign + apksigner.
#
# Kebutuhan: JDK 17+, zip, dan Android SDK (build-tools 34+ dan platform
# android-34+; yang terbaru yang terpasang yang dipakai).
#   export ANDROID_HOME="$HOME/Android/Sdk"   # atau ANDROID_SDK_ROOT
#   bash build.sh
#
# Hasil: build/mireng.apk
#
# Penandatanganan:
# - Bawaan: debug keystore dibuat otomatis di build/ (cukup untuk sideload
#   dan tes; jangan jadikan rilis publik untuk pengguna lain). Password
#   debug "android" di bawah adalah konvensi publik Android, bukan secret.
# - Rilis: buat keystore sendiri, simpan baik-baik (update APK wajib
#   keystore yang sama), lalu:
#     KEYSTORE=release.keystore KEYSTORE_PASS=... KEY_ALIAS=mireng KEY_PASS=... bash build.sh
#   Keystore dan password-nya jangan pernah di-commit.
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$SDK" ] || { echo "Set ANDROID_HOME ke folder Android SDK dulu." >&2; exit 1; }
BT="$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1 || true)"
ANDROID_JAR="$(ls "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1 || true)"
[ -n "$BT" ] && [ -n "$ANDROID_JAR" ] || {
  echo "Butuh build-tools dan platform android di $SDK" >&2
  echo "Contoh: sdkmanager \"build-tools;34.0.0\" \"platforms;android-34\"" >&2
  exit 1
}

rm -rf build/classes build/dex build/res.zip
mkdir -p build/classes build/dex

echo "==> javac"
JAVA_SOURCES=()
while IFS= read -r -d '' f; do JAVA_SOURCES+=("$f"); done \
  < <(find src -name '*.java' -print0)
javac -encoding UTF-8 -source 8 -target 8 -cp "$ANDROID_JAR" -d build/classes \
  "${JAVA_SOURCES[@]}"

echo "==> d8"
CLASS_FILES=()
while IFS= read -r -d '' f; do CLASS_FILES+=("$f"); done \
  < <(find build/classes -name '*.class' -print0)
"$BT/d8" --lib "$ANDROID_JAR" --min-api 21 --output build/dex \
  "${CLASS_FILES[@]}"

echo "==> aapt2 compile res"
"$BT/aapt2" compile --dir res -o build/res.zip

echo "==> aapt2 link"
"$BT/aapt2" link -I "$ANDROID_JAR" --manifest AndroidManifest.xml build/res.zip \
  --min-sdk-version 21 --target-sdk-version 25 \
  --version-code 5 --version-name 1.3.0-beta \
  -o build/unsigned.apk

echo "==> masukkan classes.dex"
(cd build/dex && zip -q ../unsigned.apk classes.dex)

echo "==> zipalign"
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk

if [ -n "${KEYSTORE:-}" ]; then
  echo "==> apksigner (keystore rilis: $KEYSTORE)"
  : "${KEYSTORE_PASS:?KEYSTORE_PASS belum diisi}"
  export KEY_PASS="${KEY_PASS:-$KEYSTORE_PASS}"
  # Password lewat env:, bukan argv, supaya tidak terlihat di daftar proses.
  "$BT/apksigner" sign --ks "$KEYSTORE" \
    --ks-pass env:KEYSTORE_PASS \
    --ks-key-alias "${KEY_ALIAS:-mireng}" \
    --key-pass env:KEY_PASS \
    --out build/mireng.apk build/aligned.apk
else
  if [ ! -f build/debug.keystore ]; then
    echo "==> buat debug keystore"
    keytool -genkeypair -keystore build/debug.keystore -storepass android \
      -keypass android -alias mireng-debug -keyalg RSA -keysize 2048 \
      -validity 10000 -dname "CN=Mireng Debug"
  fi
  echo "==> apksigner (debug)"
  "$BT/apksigner" sign --ks build/debug.keystore --ks-pass pass:android \
    --ks-key-alias mireng-debug --key-pass pass:android \
    --out build/mireng.apk build/aligned.apk
fi

"$BT/apksigner" verify build/mireng.apk
sha256sum build/mireng.apk > build/mireng.apk.sha256 2>/dev/null || shasum -a 256 build/mireng.apk > build/mireng.apk.sha256
echo "Selesai: build/mireng.apk ($(du -h build/mireng.apk | cut -f1))"
cat build/mireng.apk.sha256
