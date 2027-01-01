#!/usr/bin/env bash
# Offline build (Linux port of build.ps1): aapt2 + javac + d8 + zipalign + apksigner.
# No Gradle, no network, no third-party libs.
# Usage: ./build.sh [--keystore-props <file.properties>]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/opt/android-sdk}}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
BUILD="$ROOT/build"
KEYS="$ROOT/keys"
RES="$ROOT/app/src/main/res"
MIN_API=27

for p in "$JAVA_HOME" "$BT" "$ANDROID_JAR"; do
    [ -e "$p" ] || { echo "missing path: $p" >&2; exit 1; }
done
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$BT:$PATH"

KEYSTORE_PROPS=""
while [ $# -gt 0 ]; do
    case "$1" in
        --keystore-props) KEYSTORE_PROPS="${2:-}"; shift 2 ;;
        *) echo "unknown argument: $1" >&2; exit 2 ;;
    esac
done

mkdir -p "$BUILD" "$KEYS" "$BUILD/classes" "$BUILD/dex"

# ---------- 1. signing key ----------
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
    if [ ! -f "$STORE" ]; then
        keytool -genkeypair -keystore "$STORE" -storetype PKCS12 -storepass "$STORE_PASS" \
            -alias apk -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=NetMusic" >/dev/null 2>&1
        echo "[keys] generated local $STORE"
    fi
fi

# ---------- 2. resources ----------
rm -rf "$BUILD/res.zip" "$BUILD/classes" "$BUILD/dex" "$BUILD/gen"
mkdir -p "$BUILD/classes" "$BUILD/dex" "$BUILD/gen"

RES_ZIP="$BUILD/res.zip"
HAS_RES=0
if [ -d "$RES" ] && [ -n "$(find "$RES" -type f -print -quit)" ]; then
    HAS_RES=1
    aapt2 compile --dir "$RES" -o "$RES_ZIP"
fi

UNSIGNED="$BUILD/base-unsigned.apk"
rm -f "$UNSIGNED"

# The native play-state container needs its .so extracted at install time.
MANIFEST_SRC="$ROOT/app/src/main/AndroidManifest.xml"
MANIFEST_BUILD="$BUILD/AndroidManifest.xml"
python3 - "$MANIFEST_SRC" "$MANIFEST_BUILD" <<'PY'
import sys
src, dst = sys.argv[1], sys.argv[2]
text = open(src, encoding="utf-8").read()
text = text.replace('android:allowBackup="false"',
                    'android:allowBackup="false"\n        android:extractNativeLibs="true"')
open(dst, "w", encoding="utf-8", newline="\n").write(text)
PY

LINK_ARGS=(link -o "$UNSIGNED" -I "$ANDROID_JAR" --manifest "$MANIFEST_BUILD"
    --min-sdk-version "$MIN_API" --target-sdk-version 34 --java "$BUILD/gen")
if [ "$HAS_RES" -eq 1 ]; then LINK_ARGS+=("$RES_ZIP"); fi
aapt2 "${LINK_ARGS[@]}"

# ---------- 3. java ----------
mapfile -t SOURCES < <(find "$ROOT/app/src/main/java" -type f -name '*.java' | sort)
mapfile -t GEN_SOURCES < <(find "$BUILD/gen" -type f -name '*.java' | sort)
SOURCES+=("${GEN_SOURCES[@]}")
[ "${#SOURCES[@]}" -gt 0 ] || { echo "no java sources" >&2; exit 1; }

javac -J-Xshare:off -encoding UTF-8 -source 11 -target 11 -classpath "$ANDROID_JAR" \
    -d "$BUILD/classes" "${SOURCES[@]}"

# ---------- 4. dex ----------
CLASSES_JAR="$BUILD/classes.jar"
rm -f "$CLASSES_JAR"
jar cf "$CLASSES_JAR" -C "$BUILD/classes" .
d8 -JXshare:off --lib "$ANDROID_JAR" --min-api "$MIN_API" --release --output "$BUILD/dex" "$CLASSES_JAR"

[ -f "$BUILD/dex/classes.dex" ] || { echo "classes.dex not produced" >&2; exit 1; }

# ---------- 5. package dex + native libs ----------
python3 - "$UNSIGNED" "$BUILD/dex/classes.dex" "$ROOT/app/src/main/jniLibs" <<'PY'
import os, sys, zipfile
apk, dex, jni = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
    if os.path.isdir(jni):
        for abi in sorted(os.listdir(jni)):
            d = os.path.join(jni, abi)
            if not os.path.isdir(d):
                continue
            for name in sorted(os.listdir(d)):
                if name.endswith(".so"):
                    z.write(os.path.join(d, name), f"lib/{abi}/{name}")
                    print(f"[libs] lib/{abi}/{name}")
PY

# ---------- 6. align + sign ----------
ALIGNED="$BUILD/base-aligned.apk"
rm -f "$ALIGNED"
zipalign -f -p 4 "$UNSIGNED" "$ALIGNED"

APK_NAME="NetMusic.apk"
FINAL="$BUILD/$APK_NAME"
rm -f "$FINAL"
apksigner sign --ks "$STORE" --ks-key-alias "$APK_ALIAS" \
    --ks-pass "pass:$STORE_PASS" --key-pass "pass:$KEY_PASS" \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out "$FINAL" "$ALIGNED"

apksigner verify --print-certs "$FINAL" | head -3

SIZE="$(stat -c %s "$FINAL")"
SHA="$(sha256sum "$FINAL" | awk '{print $1}')"
echo
echo "[ok] APK   : $FINAL"
printf '[ok] size   : %.1f KB\n' "$(awk "BEGIN {print $SIZE/1024}")"
echo "[ok] sha256 : $SHA"
echo "[ok] keystore: $STORE (alias $APK_ALIAS)"
