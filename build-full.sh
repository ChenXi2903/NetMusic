#!/usr/bin/env bash
# Full build (Linux port of build-full.ps1): same sources as the lean build, repackaged,
# plus the FFmpeg software decoder. No Gradle, no network.
# Usage: ./build-full.sh [--version-code 11] [--version-name 1.10] [--keystore-props <file>]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/opt/android-sdk}}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
BUILD="$ROOT/build-full"
KEYS="$ROOT/keys"
RES="$ROOT/app/src/main/res"
SRC_MAIN="$ROOT/app/src/main/java"
FULL_EXTRA="$ROOT/full-line/java"
FULL_LIBS="$ROOT/full-line/libs"
MIN_API=27

VERSION_CODE="11"
VERSION_NAME="1.10"
KEYSTORE_PROPS=""
while [ $# -gt 0 ]; do
    case "$1" in
        --version-code) VERSION_CODE="${2:-}"; shift 2 ;;
        --version-name) VERSION_NAME="${2:-}"; shift 2 ;;
        --keystore-props) KEYSTORE_PROPS="${2:-}"; shift 2 ;;
        *) echo "unknown argument: $1" >&2; exit 2 ;;
    esac
done

for p in "$JAVA_HOME" "$BT" "$ANDROID_JAR"; do
    [ -e "$p" ] || { echo "missing path: $p" >&2; exit 1; }
done
[ -d "$FULL_LIBS" ] || { echo "missing native libs: $FULL_LIBS (run full-line/tools/build-native.sh first)" >&2; exit 1; }
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$BT:$PATH"

STAGE="$BUILD/src"
GEN="$BUILD/gen"
CLASSES="$BUILD/classes"
DEX_DIR="$BUILD/dex"

rm -rf "$BUILD"
mkdir -p "$STAGE" "$GEN" "$CLASSES" "$DEX_DIR" "$KEYS"

# ---------- 1. sources ----------
# Package rename keeps R, BuildConfig and the exported authority names consistent with the new id.
RENAMED="$(python3 - "$SRC_MAIN" "$STAGE" "$FULL_EXTRA" <<'PY'
import os, sys
src_main, stage, full_extra = sys.argv[1], sys.argv[2], sys.argv[3]
renamed = 0
for dirpath, _dirs, files in os.walk(src_main):
    for name in files:
        if not name.endswith(".java"):
            continue
        if name == "Engines.java":
            continue  # the full build brings its own
        text = open(os.path.join(dirpath, name), encoding="utf-8").read()
        if "chenxi.netmusic.app" in text:
            text = text.replace("chenxi.netmusic.app", "chenxi.netmusic.full")
            renamed += 1
        with open(os.path.join(stage, name), "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
for name in sorted(os.listdir(full_extra)):
    if name.endswith(".java"):
        data = open(os.path.join(full_extra, name), "rb").read()
        with open(os.path.join(stage, name), "wb") as f:
            f.write(data)
print(renamed)
PY
)"
echo "[src] staged $(find "$STAGE" -maxdepth 1 -name '*.java' | wc -l) files, $RENAMED rewritten"

# ---------- 2. manifest ----------
MANIFEST_PATH="$BUILD/AndroidManifest.xml"
python3 - "$ROOT/app/src/main/AndroidManifest.xml" "$MANIFEST_PATH" "$VERSION_CODE" "$VERSION_NAME" <<'PY'
import sys
src, dst, code, name = sys.argv[1:5]
manifest = open(src, encoding="utf-8").read()
manifest = manifest.replace('package="chenxi.netmusic.app"', 'package="chenxi.netmusic.full"')
# Provider authorities must move with the package.
manifest = manifest.replace('chenxi.netmusic.app', 'chenxi.netmusic.full')
manifest = manifest.replace('android:versionCode="11"', f'android:versionCode="{code}"')
manifest = manifest.replace('android:versionName="1.10"', f'android:versionName="{name}"')
manifest = manifest.replace('android:label="NetMusic+"', 'android:label="NetMusic+ FULL"')
manifest = manifest.replace('android:allowBackup="false"',
                            'android:allowBackup="false"\n        android:extractNativeLibs="true"')
# The full build opens containers FFmpeg understands, so it advertises ape/wv/wma support.
manifest = manifest.replace('<uses-permission android:name="android.permission.INTERNET" />',
    '<uses-permission android:name="android.permission.INTERNET" />\n'
    '    <uses-feature android:name="android.hardware.audio.output" android:required="true" />')
open(dst, "w", encoding="utf-8", newline="\n").write(manifest)
PY

# ---------- 3. resources ----------
RES_ZIP="$BUILD/res.zip"
aapt2 compile --dir "$RES" -o "$RES_ZIP"

UNSIGNED="$BUILD/base-unsigned.apk"
aapt2 link -o "$UNSIGNED" -I "$ANDROID_JAR" --manifest "$MANIFEST_PATH" \
    --min-sdk-version "$MIN_API" --target-sdk-version 34 --java "$GEN" "$RES_ZIP"

# ---------- 4. java ----------
mapfile -t SOURCES < <(find "$STAGE" -maxdepth 1 -name '*.java' | sort)
mapfile -t GEN_SOURCES < <(find "$GEN" -type f -name '*.java' | sort)
SOURCES+=("${GEN_SOURCES[@]}")

javac -J-Xshare:off -encoding UTF-8 -source 11 -target 11 -classpath "$ANDROID_JAR" \
    -d "$CLASSES" "${SOURCES[@]}"

# ---------- 5. dex ----------
CLASSES_JAR="$BUILD/classes.jar"
jar cf "$CLASSES_JAR" -C "$CLASSES" .
d8 -JXshare:off --lib "$ANDROID_JAR" --min-api "$MIN_API" --release --output "$DEX_DIR" "$CLASSES_JAR"

# ---------- 6. package dex + native libs ----------
python3 - "$UNSIGNED" "$DEX_DIR/classes.dex" "$FULL_LIBS" "$ROOT/app/src/main/jniLibs" <<'PY'
import fnmatch, os, sys, zipfile
apk, dex, full_libs, state_libs = sys.argv[1:5]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
    for abi in ("arm64-v8a", "armeabi-v7a"):
        d = os.path.join(full_libs, abi)
        if not os.path.isdir(d):
            continue
        files = sorted(f for f in os.listdir(d) if fnmatch.fnmatch(f, "*.so*"))
        for name in files:
            z.write(os.path.join(d, name), f"lib/{abi}/{name}")
        print(f"[libs] {abi} <- {len(files)} files")
    # The play-state container is native too (same sources as the slim build).
    for abi in ("arm64-v8a", "armeabi-v7a"):
        d = os.path.join(state_libs, abi)
        if not os.path.isdir(d):
            continue
        for name in sorted(os.listdir(d)):
            if name.endswith(".so"):
                z.write(os.path.join(d, name), f"lib/{abi}/{name}")
        print(f"[libs] {abi} <- libnmstate.so")
PY

# ---------- 7. align + sign ----------
ALIGNED="$BUILD/base-aligned.apk"
zipalign -f -p 4 "$UNSIGNED" "$ALIGNED"

STORE=""
STORE_PASS=""
APK_ALIAS=""
KEY_PASS=""
if [ -n "$KEYSTORE_PROPS" ] && [ -f "$KEYSTORE_PROPS" ]; then
    props_get() {
        local key="$1" line k v
        while IFS= read -r line || [ -n "$line" ]; do
            line="${line#"${line%%[![:space:]]*}"}"
            line="${line%"${line##*[![:space:]]}"}"
            case "$line" in ''|'#'*) continue ;; esac
            k="${line%%=*}"; v="${line#*=}"
            k="${k%"${k##*[![:space:]]}"}"; k="${k#"${k%%[![:space:]]*}"}"
            v="${v#"${v%%[![:space:]]*}"}"; v="${v%"${v##*[![:space:]]}"}"
            if [ "$k" = "$key" ]; then printf '%s' "$v"; return 0; fi
        done < "$KEYSTORE_PROPS"
    }
    sf="$(props_get storeFile || true)"
    if [ -n "$sf" ]; then
        case "$sf" in
            /*) STORE="$sf" ;;
            *) STORE="$(dirname "$KEYSTORE_PROPS")/$sf" ;;
        esac
        [ -f "$STORE" ] || { echo "keystore not found: $STORE" >&2; exit 1; }
        STORE_PASS="$(props_get storePassword || true)"
        APK_ALIAS="$(props_get keyAlias || true)"
        KEY_PASS="$(props_get keyPassword || true)"
        [ -n "$KEY_PASS" ] || KEY_PASS="$STORE_PASS"
        echo "[keys] external keystore, alias=$APK_ALIAS"
    fi
fi
if [ -z "$STORE" ]; then
    STORE="$KEYS/netmusic.jks"
    STORE_PASS="netmusiclocal"
    APK_ALIAS="apk"
    KEY_PASS="$STORE_PASS"
    [ -f "$STORE" ] || { echo "keystore missing; run ./build.sh once to create it" >&2; exit 1; }
fi

FINAL="$BUILD/NetMusicFULL.apk"
rm -f "$FINAL"
apksigner sign --ks "$STORE" --ks-key-alias "$APK_ALIAS" \
    --ks-pass "pass:$STORE_PASS" --key-pass "pass:$KEY_PASS" \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out "$FINAL" "$ALIGNED"

apksigner verify --print-certs "$FINAL" | head -2

SIZE="$(stat -c %s "$FINAL")"
SHA="$(sha256sum "$FINAL" | awk '{print $1}')"
echo
echo "[ok] APK   : $FINAL"
printf '[ok] size   : %.1f MB\n' "$(awk "BEGIN {print $SIZE/1048576}")"
echo "[ok] sha256 : $SHA"
