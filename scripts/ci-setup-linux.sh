#!/usr/bin/env sh
set -eu

# Install pinned Blood 0.0.27 and wgpu-native v29.0.1.1 on Linux x86_64 with SHA-256 verification.

BLOOD_VERSION="0.0.27"
BLOOD_SHA256="cf8ed8424b7a6bf28425c3464ba9f4d4c005bd0a3c424a14df612ece0e28878a"
BLOOD_URL="https://github.com/anomalyco/blood/releases/download/v${BLOOD_VERSION}/blood-${BLOOD_VERSION}-linux-x86_64.tar.gz"
BLOOD_DIR="${BLOOD_INSTALL_DIR:-${HOME}/.local/share/blood/${BLOOD_VERSION}}"

WGPU_VERSION="v29.0.1.1"
WGPU_SHA256="95a4d90c071005a98d03eab348beaa6b07e16eb00d1dcdb9f8348f75eb97ec5a"
WGPU_URL="https://github.com/gfx-rs/wgpu-native/releases/download/${WGPU_VERSION}/wgpu-linux-x86_64-release.zip"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

curl -fsSL --proto '=https' --tlsv1.2 "$BLOOD_URL" -o "$WORK/blood.tar.gz"
printf '%s  %s\n' "$BLOOD_SHA256" "$WORK/blood.tar.gz" | sha256sum -c -
mkdir -p "$BLOOD_DIR"
tar -xzf "$WORK/blood.tar.gz" -C "$BLOOD_DIR"
chmod 0755 "$BLOOD_DIR/blood"

curl -fsSL --proto '=https' --tlsv1.2 "$WGPU_URL" -o "$WORK/wgpu.zip"
printf '%s  %s\n' "$WGPU_SHA256" "$WORK/wgpu.zip" | sha256sum -c -
mkdir -p "$WORK/wgpu"
unzip -q "$WORK/wgpu.zip" -d "$WORK/wgpu"
sudo install -Dm755 "$WORK/wgpu/lib/libwgpu_native.so" /usr/local/lib/libwgpu_native.so
sudo mkdir -p /usr/local/include/webgpu
sudo cp "$WORK/wgpu/include/webgpu/"*.h /usr/local/include/webgpu/
sudo ldconfig

if [ -n "${GITHUB_PATH:-}" ]; then
    printf '%s\n' "$BLOOD_DIR" >> "$GITHUB_PATH"
fi
"$BLOOD_DIR/blood" --version
