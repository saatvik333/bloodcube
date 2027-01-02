#!/usr/bin/env bash
set -euo pipefail

# Gradle-free deterministic Android arm64-v8a Vulkan APK builder for BloodCube (me.saatvik.bloodcube).
# Pipeline:
#   1. Stage uncompressed fonts (Google Sans + JetBrainsMono Nerd Font) & 19 voice WAV clips
#   2. Compile Blood + C23 Vulkan/Camera2/JNI host -> lib/arm64-v8a/libbloodcube.so (16 KiB aligned)
#   3. Compile resources & link manifest + uncompressed assets (aapt2 -0 ttf -0 wav -0 so)
#   4. Compile Java (javac --release 17) & dex (d8 --release --min-api 28)
#   5. Deterministically inject classes.dex + uncompressed libbloodcube.so
#   6. 16 KiB page-align (zipalign -f -P 16 4) & sign v2+v3 (apksigner)
#   7. Verify ELF exports, 16 KiB alignment, APK signature, and uncompressed asset storage

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
cd "$REPO_ROOT"

ANDROID_HOME="${ANDROID_HOME:-$HOME/.local/share/android-sdk}"
ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"
BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-$ANDROID_HOME/build-tools/36.0.0}"
ANDROID_JAR="${ANDROID_PLATFORM_JAR:-$ANDROID_HOME/platforms/android-36/android.jar}"
FONT_DIR="${BLOODCUBE_FONT_DIR:-/usr/share/fonts/TTF}"
KEYSTORE="${ANDROID_KEYSTORE:-$HOME/.android/debug.keystore}"
KEY_ALIAS="${ANDROID_KEY_ALIAS:-androiddebugkey}"
VERSION_CODE="${ANDROID_VERSION_CODE:-1}"

VERSION="$(sed -n 's/^[[:space:]]*version:[[:space:]]*"\([^"]*\)".*/\1/p' app/android/package.blood | head -n 1)"
if [ -z "$VERSION" ]; then
    printf 'error: could not parse version from app/android/package.blood\n' >&2
    exit 1
fi

OUT_APK="${1:-$REPO_ROOT/dist/bloodcube-${VERSION}-arm64-v8a.apk}"
OUT_DIR="$(dirname -- "$OUT_APK")"

AAPT2="$BUILD_TOOLS/aapt2"
D8="$BUILD_TOOLS/d8"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"
NDK_BIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
LLVM_NM="$NDK_BIN/llvm-nm"
LLVM_READELF="$NDK_BIN/llvm-readelf"

require_file() {
    if [ ! -e "$1" ]; then
        printf 'error: required file not found: %s\n' "$1" >&2
        exit 1
    fi
}

require_cmd() {
    if ! command -v "$1" >/dev/null 2>&1; then
        printf 'error: required command not found on PATH: %s\n' "$1" >&2
        exit 1
    fi
}

require_cmd blood
require_cmd javac
require_cmd keytool
require_cmd python3
require_cmd sha256sum
require_file "$AAPT2"
require_file "$D8"
require_file "$ZIPALIGN"
require_file "$APKSIGNER"
require_file "$ANDROID_JAR"
require_file "$LLVM_NM"
require_file "$LLVM_READELF"

REQUIRED_FONTS=(
    "GoogleSans-Regular.ttf"
    "GoogleSans-Medium.ttf"
    "GoogleSans-Bold.ttf"
    "JetBrainsMonoNerdFont-Regular.ttf"
    "JetBrainsMonoNerdFont-Medium.ttf"
)

for font in "${REQUIRED_FONTS[@]}"; do
    require_file "$FONT_DIR/$font"
done

VOICE_FILES=(assets/voice/*.wav)
if [ "${#VOICE_FILES[@]}" -ne 19 ]; then
    printf 'error: expected 19 voice WAV clips in assets/voice/, found %d\n' "${#VOICE_FILES[@]}" >&2
    exit 1
fi

BUILD_DIR="$(mktemp -d)"
cleanup() { rm -rf "$BUILD_DIR"; }
trap cleanup EXIT

mkdir -p \
    "$BUILD_DIR/assets/fonts" \
    "$BUILD_DIR/assets/voice" \
    "$BUILD_DIR/lib/arm64-v8a" \
    "$BUILD_DIR/gen" \
    "$BUILD_DIR/classes" \
    "$BUILD_DIR/dex" \
    "$OUT_DIR"

printf '[1/7] Staging fonts (5 TTF) and offline voice clips (19 WAV)...\n'
for font in "${REQUIRED_FONTS[@]}"; do
    cp "$FONT_DIR/$font" "$BUILD_DIR/assets/fonts/$font"
done
cp "${VOICE_FILES[@]}" "$BUILD_DIR/assets/voice/"

printf '[2/7] Building libbloodcube.so (android-arm64 release cdylib)...\n'
SO_PATH="$BUILD_DIR/lib/arm64-v8a/libbloodcube.so"
ANDROID_NDK_HOME="$ANDROID_NDK_HOME" \
    blood build bloodcube.android.main \
    --target android-arm64 \
    --emit cdylib \
    --release \
    -o "$SO_PATH"

DYNSYMS="$("$LLVM_NM" -D --defined-only "$SO_PATH")"
for sym in JNI_OnLoad blood_android_open blood_android_close blood_android_event blood_android_snapshot blood_android_reader; do
    if ! grep -qE "[[:space:]]${sym}$" <<< "$DYNSYMS"; then
        printf 'error: missing required exported symbol %s in %s\n' "$sym" "$SO_PATH" >&2
        exit 1
    fi
done

if ! "$LLVM_READELF" -lW "$SO_PATH" | awk '$1 == "LOAD" && $NF != "0x4000" { bad=1 } END { exit bad }'; then
    printf 'error: %s PT_LOAD segments are not all 16 KiB (0x4000) aligned\n' "$SO_PATH" >&2
    exit 1
fi

printf '[3/7] Compiling & linking Android resources (aapt2)...\n'
"$AAPT2" compile --dir app/android/res -o "$BUILD_DIR/res.zip"
"$AAPT2" link \
    -o "$BUILD_DIR/unaligned.apk" \
    -I "$ANDROID_JAR" \
    --manifest app/android/AndroidManifest.xml \
    --min-sdk-version 28 \
    --target-sdk-version 36 \
    --version-code "$VERSION_CODE" \
    --version-name "$VERSION" \
    --java "$BUILD_DIR/gen" \
    -A "$BUILD_DIR/assets" \
    -0 ttf \
    -0 wav \
    -0 so \
    "$BUILD_DIR/res.zip"

printf '[4/7] Compiling Java (--release 17) & dexing (d8 --min-api 28)...\n'
JAVA_SOURCES=()
while IFS= read -r src; do
    JAVA_SOURCES+=("$src")
done < <(find "$BUILD_DIR/gen" app/android/java -name '*.java' | sort)

javac --release 17 -cp "$ANDROID_JAR" -d "$BUILD_DIR/classes" "${JAVA_SOURCES[@]}"

CLASS_FILES=()
while IFS= read -r cls; do
    CLASS_FILES+=("$cls")
done < <(find "$BUILD_DIR/classes" -name '*.class' | sort)

"$D8" --release --min-api 28 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" "${CLASS_FILES[@]}"

printf '[5/7] Injecting classes.dex & uncompressed libbloodcube.so deterministically...\n'
python3 - "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/dex/classes.dex" "$SO_PATH" <<'PY'
import sys, zipfile

apk_path, dex_path, so_path = sys.argv[1], sys.argv[2], sys.argv[3]
FIXED_TIME = (2026, 1, 1, 0, 0, 0)

with zipfile.ZipFile(apk_path, "a") as zf:
    dex_info = zipfile.ZipInfo("classes.dex", date_time=FIXED_TIME)
    dex_info.compress_type = zipfile.ZIP_DEFLATED
    with open(dex_path, "rb") as f:
        zf.writestr(dex_info, f.read())

    so_info = zipfile.ZipInfo("lib/arm64-v8a/libbloodcube.so", date_time=FIXED_TIME)
    so_info.compress_type = zipfile.ZIP_STORED
    with open(so_path, "rb") as f:
        zf.writestr(so_info, f.read())
PY

printf '[6/7] Aligning (16 KiB page-size) & signing APK (v2 + v3)...\n'
"$ZIPALIGN" -f -P 16 4 "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned.apk"

# Manage debug keystore safely outside the repository; release callers pass ANDROID_KEYSTORE + ANDROID_KS_PASS_ENV.
if [ ! -f "$KEYSTORE" ]; then
    if [ "$KEYSTORE" != "$HOME/.android/debug.keystore" ]; then
        printf 'error: configured keystore does not exist: %s\n' "$KEYSTORE" >&2
        exit 1
    fi
    mkdir -p "$(dirname -- "$KEYSTORE")"
    keytool -genkeypair -noprompt \
        -keystore "$KEYSTORE" \
        -storepass android \
        -keypass android \
        -alias "$KEY_ALIAS" \
        -dname "CN=Android Debug,O=Android,C=US" \
        -keyalg RSA \
        -keysize 2048 \
        -validity 10000
    chmod 600 "$KEYSTORE"
fi

if [ -n "${ANDROID_KS_PASS_ENV:-}" ]; then
    KS_PASS_ARG="env:${ANDROID_KS_PASS_ENV}"
    KEY_PASS_ARG="env:${ANDROID_KEY_PASS_ENV:-$ANDROID_KS_PASS_ENV}"
else
    export BLOODCUBE_DEBUG_KS_PASS="android"
    KS_PASS_ARG="env:BLOODCUBE_DEBUG_KS_PASS"
    KEY_PASS_ARG="env:BLOODCUBE_DEBUG_KS_PASS"
fi

"$APKSIGNER" sign \
    --ks "$KEYSTORE" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "$KS_PASS_ARG" \
    --key-pass "$KEY_PASS_ARG" \
    --v2-signing-enabled true \
    --v3-signing-enabled true \
    --out "$OUT_APK" \
    "$BUILD_DIR/aligned.apk"

printf '[7/7] Verifying 16 KiB alignment, APK signature, and uncompressed assets...\n'
"$ZIPALIGN" -c -P 16 4 "$OUT_APK"
"$APKSIGNER" verify --verbose "$OUT_APK" >/dev/null

python3 - "$OUT_APK" <<'PY'
import sys, zipfile

apk_path = sys.argv[1]
with zipfile.ZipFile(apk_path, "r") as zf:
    infos = {i.filename: i for i in zf.infolist()}

    so_name = "lib/arm64-v8a/libbloodcube.so"
    assert so_name in infos, f"missing {so_name}"
    assert infos[so_name].compress_type == zipfile.ZIP_STORED, f"{so_name} must be Stored (uncompressed)"

    ttfs = [k for k in infos if k.startswith("assets/fonts/") and k.endswith(".ttf")]
    assert len(ttfs) == 5, f"expected 5 TTF fonts, got {len(ttfs)}"
    for k in ttfs:
        assert infos[k].compress_type == zipfile.ZIP_STORED, f"{k} must be Stored"

    wavs = [k for k in infos if k.startswith("assets/voice/") and k.endswith(".wav")]
    assert len(wavs) == 19, f"expected 19 WAV clips, got {len(wavs)}"
    for k in wavs:
        assert infos[k].compress_type == zipfile.ZIP_STORED, f"{k} must be Stored"
PY

APK_SHA="$(sha256sum "$OUT_APK" | awk '{print $1}')"
APK_BYTES="$(wc -c < "$OUT_APK" | tr -d ' ')"
printf 'Built %s (%s bytes, sha256=%s)\n' "$OUT_APK" "$APK_BYTES" "$APK_SHA"
