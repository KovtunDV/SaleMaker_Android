#!/usr/bin/env bash
# Сборка и подпись SaleMakerAPK.
# Использование: ./build_and_sign.sh 1.21.0
set -euo pipefail

VERSION="${1:?Укажите versionName, например: ./build_and_sign.sh 1.21.0}"
ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

: "${JAVA_HOME:?Задайте JAVA_HOME (JDK 17)}"
: "${ANDROID_HOME:?Задайте ANDROID_HOME (Android SDK)}"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_HOME/build-tools/34.0.0"
[ -x "$BT/zipalign" ] || { echo "Нет build-tools 34.0.0 в $ANDROID_HOME"; exit 1; }

GRADLE_BIN="$(command -v gradle || true)"
if [ -z "$GRADLE_BIN" ] && [ -x "$ROOT/gradle-8.9/bin/gradle" ]; then
  GRADLE_BIN="$ROOT/gradle-8.9/bin/gradle"
fi
[ -n "$GRADLE_BIN" ] || { echo "Gradle не найден. Нужен Gradle 8.9+"; exit 1; }

echo "== Сборка =="
"$GRADLE_BIN" -p "$ROOT/SaleMaker" assembleRelease --no-daemon --console=plain

UNSIGNED="$ROOT/SaleMaker/app/build/outputs/apk/release/app-release-unsigned.apk"
OUT="$ROOT/SaleMakerAPK-$VERSION.apk"
ALIGNED="$ROOT/.aligned.apk"

echo "== Подпись =="
"$BT/zipalign" -f 4 "$UNSIGNED" "$ALIGNED"
"$BT/apksigner" sign \
  --ks "$ROOT/keystore/release.jks" \
  --ks-pass pass:webhook123 --key-pass pass:webhook123 \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT" "$ALIGNED"
rm -f "$ALIGNED"

"$BT/apksigner" verify "$OUT"
echo "== Готово: $OUT =="
sha256sum "$OUT"
