#!/usr/bin/env bash
# Builds the Android app for publishing and keeps the symbols that its crash
# reports need.
#
#   scripts/android-release.sh
#
# Builds and checks the release APK (verifyReleaseHygiene) from a clean
# checkout, then writes:
#   target/package/<version>/android/verso-<version>-unsigned.apk
#   $VERSO_SYMBOLS_DIR/<versionCode>-<commit>-<start of the APK's SHA-256>/
#       the native libraries with symbols, R8's mapping.txt and the APK's SHA-256
# VERSO_SYMBOLS_DIR is ~/.local/share/verso/android-symbols by default: outside
# the checkout, so no clean or rebuild removes it. Nothing there is ever
# replaced. Back it up: without it, reports from that build can't be read.
# Read one with:
#   scripts/symbolicate-android.sh <report-dir> "$VERSO_SYMBOLS_DIR"
#
# It doesn't sign or publish. Publish only an APK this script made.
set -euo pipefail

cd "$(dirname "$0")/.."

die() {
    echo "android-release.sh: $*" >&2
    exit 1
}
usage() {
    sed -n '2,18p' scripts/android-release.sh | sed 's/^# \{0,1\}//'
}

case "${1:-}" in
    "") ;;
    -h | --help) usage; exit 0 ;;
    *) usage >&2; exit 2 ;;
esac

[ -z "$(git status --porcelain --ignore-submodules=none)" ] ||
    die "the checkout has uncommitted changes, and the build is named after its commit"
NDK="$(sed -n 's/^ANDROID_NDK_VERSION=//p' mobile/toolchain.env)"
READELF="$(echo "${ANDROID_HOME:-$HOME/Android/Sdk}/ndk/$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-readelf)"
[ -x "$READELF" ] || die "no NDK $NDK (set ANDROID_HOME)"
VERSION="$(cargo pkgid -p verso | sed 's/.*[#@]//')"
KEEP="${VERSO_SYMBOLS_DIR:-$HOME/.local/share/verso/android-symbols}"
BUILT=mobile/androidApp/build/outputs

# Explicit values, so that nothing in a gradle.properties changes a release.
mobile/gradlew -p mobile :androidApp:verifyReleaseHygiene -Pverso.rustProfile=mobile \
    -Pverso.abis=arm64-v8a,x86_64 -Pverso.minify=true -Pverso.checkApp=false

APK="$BUILT/apk/release/androidApp-release-unsigned.apk"
[ -f "$APK" ] || die "Gradle left no $APK"
CODE="$(sed -n 's/.*"versionCode": *\([0-9]*\).*/\1/p' "$BUILT/apk/release/output-metadata.json" | head -1)"
BUILD="${CODE:-0}-$(git rev-parse --short=12 HEAD)"
SYMBOLS="$BUILT/symbols/$BUILD/release"
[ -f "$SYMBOLS/mapping.txt" ] || die "Gradle left no symbols in $SYMBOLS"
SUM="$(sha256sum "$APK" | cut -d' ' -f1)"
TO="$KEEP/$BUILD-${SUM:0:12}"

mkdir -p "$KEEP"
TMP="$(mktemp -d "$KEEP/.new.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT
build_id() { "$READELF" --notes "$1" | sed -n 's/.*Build ID: //p'; }
for abi in arm64-v8a x86_64; do
    unzip -p "$APK" "lib/$abi/libverso_mobile.so" >"$TMP/packaged.so"
    id="$(build_id "$TMP/packaged.so")"
    [ -n "$id" ] && [ "$id" = "$(build_id "$SYMBOLS/$abi/libverso_mobile.so")" ] ||
        die "the symbols in $SYMBOLS/$abi aren't those of the APK"
done
rm "$TMP/packaged.so"

if [ ! -d "$TO" ]; then
    cp -R "$SYMBOLS/." "$TMP/"
    echo "$SUM  verso-$VERSION-unsigned.apk" >"$TMP/SHA256SUMS"
    chmod 755 "$TMP"
    mv -T "$TMP" "$TO"
fi
OUT="target/package/$VERSION/android"
mkdir -p "$OUT"
cp "$APK" "$OUT/verso-$VERSION-unsigned.apk"

echo "==> $OUT/verso-$VERSION-unsigned.apk"
echo "==> symbols kept in $TO (back this up)"
[ "${CODE:-0}" -gt 0 ] ||
    echo "android-release.sh: no versionCode is set in mobile/androidApp/build.gradle.kts; set one before publishing" >&2
