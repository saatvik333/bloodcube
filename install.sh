#!/usr/bin/env sh
# BloodCube installer (Linux x86_64)
# Usage:
#   curl -fsSL https://raw.githubusercontent.com/saatvik333/bloodcube/main/install.sh | sh
#   curl -fsSL https://raw.githubusercontent.com/saatvik333/bloodcube/main/install.sh | sh -s -- --version v0.1.0
#   curl -fsSL https://raw.githubusercontent.com/saatvik333/bloodcube/main/install.sh | sh -s -- --uninstall

set -eu

main() {
    REPO="saatvik333/bloodcube"
    PREFIX="${BLOODCUBE_PREFIX:-${HOME}/.local}"
    VERSION="${BLOODCUBE_VERSION:-}"
    BASE_URL="${BLOODCUBE_BASE_URL:-}"
    UNINSTALL=0

    while [ "$#" -gt 0 ]; do
        case "$1" in
            --version)
                [ "$#" -ge 2 ] || die "--version requires a tag (e.g. v0.1.0)"
                VERSION="$2"
                shift 2
                ;;
            --prefix)
                [ "$#" -ge 2 ] || die "--prefix requires a directory path"
                PREFIX="$2"
                shift 2
                ;;
            --base-url)
                [ "$#" -ge 2 ] || die "--base-url requires a URL"
                BASE_URL="$2"
                shift 2
                ;;
            --uninstall)
                UNINSTALL=1
                shift
                ;;
            -h|--help)
                cat <<'EOF'
BloodCube installer

Options:
  --version TAG     Install a specific release tag (default: latest)
  --prefix DIR      Install prefix without sudo (default: ~/.local)
  --uninstall       Remove BloodCube files from --prefix
  -h, --help        Show this help
EOF
                return 0
                ;;
            *)
                die "unknown option: $1 (try --help)"
                ;;
        esac
    done

    if [ "$UNINSTALL" -eq 1 ]; then
        rm -f \
            "$PREFIX/bin/bloodcube" \
            "$PREFIX/share/applications/bloodcube.desktop" \
            "$PREFIX/share/icons/hicolor/scalable/apps/bloodcube.svg"
        rm -rf \
            "$PREFIX/lib/bloodcube" \
            "$PREFIX/share/bloodcube"
        printf 'Removed BloodCube from %s\n' "$PREFIX"
        return 0
    fi

    OS="$(uname -s)"
    ARCH="$(uname -m)"
    if [ "$OS" != "Linux" ]; then
        die "prebuilt binaries currently support Linux x86_64 only (detected $OS $ARCH). Build from source: https://github.com/$REPO#build-from-source"
    fi
    case "$ARCH" in
        x86_64|amd64) ARCH="x86_64" ;;
        *) die "unsupported architecture: $ARCH (prebuilt binaries target Linux x86_64). Build from source: https://github.com/$REPO#build-from-source" ;;
    esac

    need_cmd curl
    need_cmd tar

    if [ -z "$VERSION" ]; then
        LATEST_URL="$(curl -fsSLI --proto '=https' --tlsv1.2 -o /dev/null -w '%{url_effective}' "https://github.com/${REPO}/releases/latest")"
        VERSION="${LATEST_URL##*/}"
        case "$VERSION" in
            v*) ;;
            *) die "failed to resolve latest release tag from GitHub (pass --version v0.1.0)" ;;
        esac
    fi

    case "$VERSION" in
        v*) TAG="$VERSION"; VER="${VERSION#v}" ;;
        *)  TAG="v${VERSION}"; VER="$VERSION" ;;
    esac

    ARCHIVE="bloodcube-${VER}-linux-${ARCH}.tar.gz"
    if [ -z "$BASE_URL" ]; then
        BASE_URL="https://github.com/${REPO}/releases/download/${TAG}"
    fi

    TMPDIR_WORK="$(mktemp -d)"
    trap 'rm -rf "$TMPDIR_WORK"' EXIT HUP INT TERM

    printf 'Downloading BloodCube %s (%s)...\n' "$VER" "$ARCH"
    fetch_file "${BASE_URL}/${ARCHIVE}" "$TMPDIR_WORK/$ARCHIVE"
    fetch_file "${BASE_URL}/SHA256SUMS" "$TMPDIR_WORK/SHA256SUMS"

    verify_sha256 "$TMPDIR_WORK/SHA256SUMS" "$TMPDIR_WORK/$ARCHIVE" "$ARCHIVE"

    tar -xzf "$TMPDIR_WORK/$ARCHIVE" -C "$TMPDIR_WORK"
    UNPACKED="$TMPDIR_WORK/bloodcube-${VER}-linux-${ARCH}"
    [ -x "$UNPACKED/bin/bloodcube" ] || die "archive is missing bin/bloodcube"

    mkdir -p \
        "$PREFIX/bin" \
        "$PREFIX/lib/bloodcube" \
        "$PREFIX/share/bloodcube/voice" \
        "$PREFIX/share/applications" \
        "$PREFIX/share/icons/hicolor/scalable/apps"

    cp "$UNPACKED/lib/bloodcube/libwgpu_native.so" "$PREFIX/lib/bloodcube/libwgpu_native.so.tmp"
    chmod 0755 "$PREFIX/lib/bloodcube/libwgpu_native.so.tmp"
    mv "$PREFIX/lib/bloodcube/libwgpu_native.so.tmp" "$PREFIX/lib/bloodcube/libwgpu_native.so"

    cp "$UNPACKED/share/bloodcube/voice/"*.wav "$PREFIX/share/bloodcube/voice/"
    chmod 0644 "$PREFIX/share/bloodcube/voice/"*.wav

    cp "$UNPACKED/share/applications/bloodcube.desktop" "$PREFIX/share/applications/bloodcube.desktop"
    cp "$UNPACKED/share/icons/hicolor/scalable/apps/bloodcube.svg" "$PREFIX/share/icons/hicolor/scalable/apps/bloodcube.svg"
    cp "$UNPACKED/LICENSE" "$PREFIX/share/bloodcube/LICENSE"
    cp "$UNPACKED/THIRD-PARTY-NOTICES.md" "$PREFIX/share/bloodcube/THIRD-PARTY-NOTICES.md"

    cp "$UNPACKED/bin/bloodcube" "$PREFIX/bin/bloodcube.tmp"
    chmod 0755 "$PREFIX/bin/bloodcube.tmp"
    mv "$PREFIX/bin/bloodcube.tmp" "$PREFIX/bin/bloodcube"

    INSTALLED_VER="$("$PREFIX/bin/bloodcube" --version)"
    printf 'Installed %s to %s\n' "$INSTALLED_VER" "$PREFIX/bin/bloodcube"

    case ":${PATH}:" in
        *":${PREFIX}/bin:"*) ;;
        *)
            printf 'Add %s/bin to your PATH to run "bloodcube" directly:\n' "$PREFIX"
            printf '  export PATH="%s/bin:%s"\n' "$PREFIX" "\$PATH"
            ;;
    esac
}

die() {
    printf 'error: %s\n' "$1" >&2
    exit 1
}

need_cmd() {
    command -v "$1" >/dev/null 2>&1 || die "required command not found: $1"
}

fetch_file() {
    URL="$1"
    DEST="$2"
    case "$URL" in
        https://*)
            curl -fsSL --proto '=https' --tlsv1.2 "$URL" -o "$DEST"
            ;;
        file://*)
            cp "${URL#file://}" "$DEST"
            ;;
        *)
            die "refusing non-HTTPS download URL: $URL"
            ;;
    esac
}

verify_sha256() {
    SUMS_FILE="$1"
    TARGET_FILE="$2"
    ARCHIVE_NAME="$3"

    EXPECTED="$(awk -v name="$ARCHIVE_NAME" '$2 == name || $2 == ("*" name) { print $1; exit }' "$SUMS_FILE")"
    [ -n "$EXPECTED" ] || die "no SHA-256 entry for $ARCHIVE_NAME in SHA256SUMS"

    if command -v sha256sum >/dev/null 2>&1; then
        ACTUAL="$(sha256sum "$TARGET_FILE" | awk '{print $1}')"
    elif command -v shasum >/dev/null 2>&1; then
        ACTUAL="$(shasum -a 256 "$TARGET_FILE" | awk '{print $1}')"
    else
        die "neither sha256sum nor shasum found; cannot verify download integrity"
    fi

    if [ "$ACTUAL" != "$EXPECTED" ]; then
        die "SHA-256 checksum mismatch for $ARCHIVE_NAME (expected $EXPECTED, got $ACTUAL)"
    fi
    printf 'Verified SHA-256: %s\n' "$ACTUAL"
}

main "$@"
