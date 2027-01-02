#!/usr/bin/env sh
set -eu

# Package BloodCube into a portable Linux x86_64 release tarball with bundled libwgpu_native.so,
# voice clips, desktop entry, icon, licenses, and SHA256SUMS.

VERSION="${1:-}"
OUT_DIR="${2:-dist}"
WGPU_LIB="${WGPU_LIB_PATH:-/usr/local/lib/libwgpu_native.so}"
REQUIRE_PATCHELF="${REQUIRE_PATCHELF:-0}"

MANIFEST_FILE="app/desktop/package.blood"
if [ -z "$VERSION" ]; then
    VERSION="$(sed -n 's/^[[:space:]]*version:[[:space:]]*"\([^"]*\)".*/\1/p' "$MANIFEST_FILE" | head -n 1)"
fi
MANIFEST_VERSION="$(sed -n 's/^[[:space:]]*version:[[:space:]]*"\([^"]*\)".*/\1/p' "$MANIFEST_FILE" | head -n 1)"
if [ "$VERSION" != "$MANIFEST_VERSION" ]; then
    printf 'error: requested version (%s) does not match %s (%s)\n' "$VERSION" "$MANIFEST_FILE" "$MANIFEST_VERSION" >&2
    exit 1
fi
if [ ! -f "$WGPU_LIB" ]; then
    printf 'error: libwgpu_native.so not found at %s (set WGPU_LIB_PATH)\n' "$WGPU_LIB" >&2
    exit 1
fi

ARCH="x86_64"
PKG_STEM="bloodcube-${VERSION}-linux-${ARCH}"
STAGE_ROOT="$(mktemp -d)"
cleanup() { rm -rf "$STAGE_ROOT"; }
trap cleanup EXIT

STAGE="$STAGE_ROOT/$PKG_STEM"
mkdir -p \
    "$STAGE/bin" \
    "$STAGE/lib/bloodcube" \
    "$STAGE/share/bloodcube/voice" \
    "$STAGE/share/applications" \
    "$STAGE/share/icons/hicolor/scalable/apps"

BLOOD_CPU="${BLOOD_CPU:-generic}" blood build bloodcube.main --release -o "$STAGE/bin/bloodcube"
chmod 0755 "$STAGE/bin/bloodcube"

cp "$WGPU_LIB" "$STAGE/lib/bloodcube/libwgpu_native.so"
chmod 0755 "$STAGE/lib/bloodcube/libwgpu_native.so"

if command -v patchelf >/dev/null 2>&1; then
    patchelf --set-rpath "\$ORIGIN/../lib/bloodcube" "$STAGE/bin/bloodcube"
elif [ "$REQUIRE_PATCHELF" = "1" ]; then
    printf 'error: patchelf is required to embed %s/../lib/bloodcube RUNPATH\n' "\$ORIGIN" >&2
    exit 1
else
    printf 'warning: patchelf not installed; skipping RUNPATH embedding\n' >&2
fi

VOICE_COUNT="$(find assets/voice -maxdepth 1 -name '*.wav' | wc -l | tr -d ' ')"
if [ "$VOICE_COUNT" -ne 19 ]; then
    printf 'error: expected 19 voice WAV clips in assets/voice, found %s\n' "$VOICE_COUNT" >&2
    exit 1
fi
cp assets/voice/*.wav "$STAGE/share/bloodcube/voice/"
chmod 0644 "$STAGE/share/bloodcube/voice/"*.wav
cp packaging/linux/bloodcube.desktop "$STAGE/share/applications/bloodcube.desktop"
chmod 0644 "$STAGE/share/applications/bloodcube.desktop"
cp packaging/linux/bloodcube.svg "$STAGE/share/icons/hicolor/scalable/apps/bloodcube.svg"
chmod 0644 "$STAGE/share/icons/hicolor/scalable/apps/bloodcube.svg"
cp LICENSE "$STAGE/LICENSE"
cp THIRD-PARTY-NOTICES.md "$STAGE/THIRD-PARTY-NOTICES.md"
chmod 0644 "$STAGE/LICENSE" "$STAGE/THIRD-PARTY-NOTICES.md"

mkdir -p "$OUT_DIR"
ARCHIVE_NAME="${PKG_STEM}.tar.gz"
ARCHIVE_PATH="$OUT_DIR/$ARCHIVE_NAME"

if tar --version 2>/dev/null | grep -qi 'GNU tar'; then
    SOURCE_DATE="${SOURCE_DATE_EPOCH:-1798639200}"
    tar --sort=name --mtime="@${SOURCE_DATE}" --owner=0 --group=0 --numeric-owner \
        -C "$STAGE_ROOT" -czf "$ARCHIVE_PATH" "$PKG_STEM"
else
    tar -C "$STAGE_ROOT" -czf "$ARCHIVE_PATH" "$PKG_STEM"
fi

(
    cd "$OUT_DIR"
    sha256sum "$ARCHIVE_NAME" > SHA256SUMS
)

# Smoke-test the unpacked archive rather than the source tree.
VERIFY_DIR="$STAGE_ROOT/verify"
mkdir -p "$VERIFY_DIR"
tar -xzf "$ARCHIVE_PATH" -C "$VERIFY_DIR"
GOT_VER="$("$VERIFY_DIR/$PKG_STEM/bin/bloodcube" --version)"
if [ "$GOT_VER" != "bloodcube ${VERSION}" ]; then
    printf 'error: smoke test expected "bloodcube %s", got "%s"\n' "$VERSION" "$GOT_VER" >&2
    exit 1
fi
GOT_HELP="$("$VERIFY_DIR/$PKG_STEM/bin/bloodcube" --help)"
case "$GOT_HELP" in
    *"BloodCube ${VERSION}"*) ;;
    *)
        printf 'error: --help smoke test missing expected header for %s\n' "$VERSION" >&2
        exit 1
        ;;
esac
if command -v patchelf >/dev/null 2>&1; then
    RESOLVED_WGPU="$(ldd "$VERIFY_DIR/$PKG_STEM/bin/bloodcube" | awk '/libwgpu_native\.so/ {print $3}')"
    case "$RESOLVED_WGPU" in
        "$VERIFY_DIR/$PKG_STEM/bin/../lib/bloodcube/libwgpu_native.so"|"$VERIFY_DIR/$PKG_STEM/lib/bloodcube/libwgpu_native.so")
            ;;
        *)
            printf 'error: expected bundled libwgpu_native.so, got: %s\n' "$RESOLVED_WGPU" >&2
            exit 1
            ;;
    esac
fi

printf 'Packaged %s (%s)\n' "$ARCHIVE_PATH" "$(cut -d' ' -f1 "$OUT_DIR/SHA256SUMS")"
