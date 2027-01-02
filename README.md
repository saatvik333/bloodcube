<div align="center">

# BloodCube

Native Rubik's cube camera scanner, three-method solver, and 3D voice coach written in [Blood](https://blood-lang.org).

<p>
  <a href="CHANGELOG.md"><img src="https://img.shields.io/badge/Version-0.2.0-1F1F1F?style=flat-square" alt="Version 0.2.0" /></a>
  <a href="#build-from-source"><img src="https://img.shields.io/badge/Blood-0.0.30-DC1F3A?style=flat-square" alt="Built with Blood 0.0.30" /></a>
  <a href="#platform-support"><img src="https://img.shields.io/badge/Platforms-Linux%20%7C%20Android%20arm64-15803D?style=flat-square" alt="Linux and Android arm64" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-525252?style=flat-square" alt="MIT License" /></a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/solve-dark.png" />
  <source media="(prefers-color-scheme: light)" srcset="docs/images/solve-light.png" />
  <img src="docs/images/solve-dark.png" alt="BloodCube solve screen with a 3D Rubik's cube, floating turn arrow, stage progress bar, playback speed slider, and voice toggle" width="100%" />
</picture>

</div>

## Install

### Linux x86_64 (one-line installer)

Downloads the release tarball from GitHub, verifies its SHA-256 checksum against `SHA256SUMS`, and installs to `~/.local` without `sudo` (binary, bundled `libwgpu_native.so`, 19 voice clips, desktop entry, and icon):

```sh
curl -fsSL https://raw.githubusercontent.com/saatvik333/bloodcube/main/install.sh | sh
```

Pin a specific release or remove the installation:

```sh
curl -fsSL https://raw.githubusercontent.com/saatvik333/bloodcube/main/install.sh | sh -s -- --version v0.2.0
curl -fsSL https://raw.githubusercontent.com/saatvik333/bloodcube/main/install.sh | sh -s -- --uninstall
```

Manual verification:

```sh
curl -fsSLO https://github.com/saatvik333/bloodcube/releases/download/v0.2.0/bloodcube-0.2.0-linux-x86_64.tar.gz
curl -fsSLO https://github.com/saatvik333/bloodcube/releases/download/v0.2.0/SHA256SUMS
sha256sum -c SHA256SUMS
gh attestation verify bloodcube-0.2.0-linux-x86_64.tar.gz --repo saatvik333/bloodcube
```

### Android (`arm64-v8a` APK, Vulkan)

Download the 16 KiB page-aligned APK directly from [GitHub Releases](https://github.com/saatvik333/bloodcube/releases/tag/v0.2.0) (API 28–36, requires Vulkan 1.1):

```sh
curl -fsSLO https://github.com/saatvik333/bloodcube/releases/download/v0.2.0/bloodcube-0.2.0-arm64-v8a.apk
curl -fsSLO https://github.com/saatvik333/bloodcube/releases/download/v0.2.0/bloodcube-0.2.0-arm64-v8a.apk.sha256
sha256sum -c bloodcube-0.2.0-arm64-v8a.apk.sha256
adb install -r bloodcube-0.2.0-arm64-v8a.apk
```

Or copy `bloodcube-0.2.0-arm64-v8a.apk` onto your phone and install it directly.

### Arch Linux (AUR)

`bloodcube-bin` installs `/usr/bin/bloodcube`, private `/usr/lib/bloodcube/libwgpu_native.so`, `/usr/share/bloodcube/voice/`, and the desktop entry from the verified GitHub release archive (recipe in [packaging/aur/PKGBUILD.in](packaging/aur/PKGBUILD.in)):

```sh
yay -S bloodcube-bin
```

### Build from source (Desktop)

Requires the [Blood toolchain](https://blood-lang.org) (`0.0.30`), Clang 19+ or GCC 15+ (for C23 `#embed` in `pkg/ui`), and on Linux the system Wayland/X11/FreeType/Fontconfig/HarfBuzz libraries plus `libwgpu_native.so` (`v29.0.1.1`).

```sh
curl -fsSL https://blood-lang.org/install.sh | sh
git clone https://github.com/saatvik333/bloodcube.git
cd bloodcube

blood check --all-errors
blood lint
blood lint --dead
blood test --release
BLOOD_CPU=generic blood build bloodcube.main --release -o bloodcube
./bloodcube
```

No webcam is required to try the solver or lessons: click Try Scramble (or the shuffle button in the top-right corner) to load a random 18-move scramble.

### Build and install (Android `arm64-v8a`, Vulkan)

Builds a Gradle-free, 16 KiB page-aligned APK (`me.saatvik.bloodcube`, API 28–36) sharing the same `pkg/app` UI and `pkg/cube`/`pkg/vision`/`pkg/render` core over Blood's native Vulkan `BloodView` host, Camera2 `YUV_420_888`, offline WAV voice, haptics, adaptive 120 Hz refresh, and edge-to-edge safe areas.

Requires `ANDROID_HOME` (SDK platform `android-36`, build-tools `36.0.0`, NDK `28.2.13676358`), JDK 17+, Blood `0.0.30`, and local `Google Sans` + `JetBrainsMono Nerd Font` TTFs in `${BLOODCUBE_FONT_DIR:-/usr/share/fonts/TTF}`:

```sh
./scripts/build-android.sh
adb install -r dist/bloodcube-0.2.0-arm64-v8a.apk
```

## Capabilities

- **Continuous AR camera scanning**: Hold the cube at arm's length and show each face in any order. The detector refines each tilted 3x3 face with an 8-DOF planar homography, samples glare-trimmed sticker cores, applies Bradford white-balance adaptation with CIEDE2000 color distance, and solves global `48 -> 6x8` sticker assignment with confidence-weighted SPFA inside a drift-free temporal lock pool.
- **Three solvers on the same scramble**: Switch between Beginner Layer-by-Layer, CFOP, and Two-Phase Kociemba without re-scanning.
- **Speedcube 3D motion and learning-paced voice coach**: Monotonic `dt_s` spring/magnetic-detent slice turns (`1.35x` duration for 180° double turns), plane-separated painter's sort, orbit inertia, floating turn arrows, reduced-motion support, and `System -> Dark -> Light` theme cycling. Nineteen bundled WAV clips call out each move offline from `0.15x` to `2.00x`.
- **27-lesson academy and sandbox**: Four tiers (Basics 9, CFOP 8, PLL 7, Pro 3) animate each trigger on the 3D cube alongside recognition notes, fingertrick cues, and a free-play sandbox.

| Method | Target audience | Stages | Typical move count |
| --- | --- | --- | --- |
| Beginner (LBL) | First-time solvers | 7 stages (White Cross to Orient Final Corners) | 90 to 140 |
| CFOP | Intermediate speedcubers | Cross, 4 F2L pairs, 2-Look OLL, PLL | 55 to 80 |
| Optimal (Two-Phase) | Shortest recovery and study | Kociemba Phase 1 (`G0 -> G1`) and Phase 2 (`G1 -> Solved`) | <= 25 |

All three solvers use canonical WCA orientation (Yellow U, White D, Green F) and verify the generated sequence against `CubieCube.is_solved()` before rendering.

## Views

### Solve stages drawer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/drawer-dark.png" />
  <source media="(prefers-color-scheme: light)" srcset="docs/images/drawer-light.png" />
  <img src="docs/images/drawer-dark.png" alt="BloodCube solve screen with the stages drawer open showing Beginner Layer-by-Layer stages and interactive move chips" width="100%" />
</picture>

### Interactive academy

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/learn-dark.png" />
  <source media="(prefers-color-scheme: light)" srcset="docs/images/learn-light.png" />
  <img src="docs/images/learn-dark.png" alt="BloodCube learn tab showing the Sexy Move lesson with synchronized R U R' U' move chips and a 3D demonstration cube" width="100%" />
</picture>

### AR scanner

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/scan-dark.png" />
  <source media="(prefers-color-scheme: light)" srcset="docs/images/scan-light.png" />
  <img src="docs/images/scan-dark.png" alt="BloodCube scan screen showing the live 3D reconstruction mini-cube, six side indicators, camera viewfinder, and dock" width="100%" />
</picture>

## Workspace architecture

BloodCube is organized as a least-privilege Blood `0.0.30` workspace (`workspace.blood`). All domain, vision, rendering, and UI packages declare `caps: []`; host I/O is isolated in `app/desktop` and `app/android`.

| Member | Caps | Responsibility |
| --- | --- | --- |
| [pkg/cube](pkg/cube) | `[]` | `FaceletCube` / `CubieCube` group validation, parity checks, and Beginner LBL, CFOP, and Two-Phase Optimal solvers |
| [pkg/vision](pkg/vision) | `[]` | 8-DOF homography AR 3x3 detector, glare-trimmed core sampling, CIEDE2000 + Bradford WB, confidence-weighted SPFA, and `FaceEvidencePool` reconstruction |
| [pkg/learn](pkg/learn) | `[]` | 27-lesson curriculum and demo sequence generator |
| [pkg/render](pkg/render) | `[]` | Closed 26-chunk beveled cubie mesh, plane-separated painter's sort, floating turn arrows, and spring/orbit physics |
| [pkg/app](pkg/app) | `[]` | Shared responsive BBlack / BWhite UI (desktop + mobile portrait/landscape), `AppState`, `HostCmd` queue, and Lucide GPU icon atlas |
| [app/desktop](app/desktop) | `[.Env, .Fs, .Process]` | Desktop host, BT.601 limited/full-range V4L2 MMAP capture (plus macOS/Windows `ffmpeg` pipes), non-blocking WAV voice playback, and headless `--shot` renderer |
| [app/android](app/android) | `[]` | Native `arm64-v8a` Vulkan `BloodView` host, Camera2 `YUV_420_888` JNI bridge, offline voice, haptics, and edge-to-edge system bars |

### Benchmarks (`blood 0.0.30`, `-O3`)

Measured on Linux x86_64 (Intel Core Ultra 7 155H) with `blood 0.0.30` (`--samples 7`, `-O3` release build):

| Workload | Measured (`0.0.30`) | Command |
| --- | --- | --- |
| Full `640x480` AR detection (8-DOF homography, PCA, glare trim, clutter rejection) | 3.55 ms median (3.56 ms p95, 0 steady-state allocs) | `blood bench --samples 7 pkg/vision/` |
| 6-face shuffled/rotated reconstruction (CIEDE2000 + Bradford WB + SPFA) | 0.183 ms median | `blood bench --samples 7 pkg/vision/` |
| 3D beveled cubie mesh build (resting / animated slice, 480x480) | 0.257 ms / 0.260 ms median (2.8 MiB RSS, 0 steady-state allocs) | `blood bench --samples 7 pkg/render/` |
| Verification suite (cube, vision, learn, render, `ui.inspect`, gestures, haptics) | 87 / 87 passed, 0 dead definitions | `blood check --all-errors && blood lint && blood lint --dead && blood test --release` |
| Native executable (`bloodcube`, Linux x86_64, `BLOOD_CPU=generic`) | 2.7 MiB | `BLOOD_CPU=generic blood build bloodcube.main --release -o bloodcube` |
| Native Android APK (`dist/bloodcube-0.2.0-arm64-v8a.apk`, 16 KiB aligned) | 9.0 MiB (includes 5 TTF fonts + 19 uncompressed WAV clips) | `./scripts/build-android.sh` |

## Keyboard shortcuts

| Key | Action |
| --- | --- |
| `1` / `2` / `3` | Switch between Scan, Solve, and Learn |
| `Space` | Play or pause solution or lesson playback |
| `Left` / `Right` | Step backward or forward one move |
| `-` / `=` | Decrease or increase playback speed (`0.05x` steps) |
| `V` | Toggle spoken voice instructions |
| `D` | Toggle Stages drawer (Solve) |
| `I` | Toggle algorithm and fingertrick hints |
| `R` | Reset 3D cube camera orbit |
| `M` | Toggle webcam mirror (Scan) |
| `T` | Cycle theme (`System -> Dark -> Light`) |
| `Esc` | Close overlay sheet or return to camera from manual sticker net |

## Platform support

| Platform | UI and GPU | Camera backend | Voice playback | Verification status |
| --- | --- | --- | --- | --- |
| Linux (x86_64) | Wayland / X11 + Vulkan (`wgpu`) | Direct V4L2 MMAP | `pw-play` / `paplay` / `aplay` | Hardware-tested end to end; prebuilt release tarball ships with `libwgpu_native.so` (`glibc >= 2.39` on CI build) |
| Android (`arm64-v8a`, API 28–36) | Native `BloodView` + Vulkan | Camera2 `YUV_420_888` JNI bridge | Offline bundled WAV clips | Built via Gradle-free `scripts/build-android.sh` (16 KiB aligned APK); device-verified target `arm64-v8a` |
| macOS | AppKit + Metal (`pkg/ui`) | AVFoundation (`ffmpeg`) | `afplay` | Implemented and statically checked on Linux; not yet run on macOS hardware |
| Windows | Win32 / DComp + D3D12 (`pkg/ui`) | DirectShow (`ffmpeg`) | PowerShell `Media.SoundPlayer` | Implemented and statically checked on Linux; not yet run on Windows hardware |

## License and notices

Released under the [MIT License](LICENSE). Third-party notices for bundled `wgpu-native`, Blood `ui.android` host code, Lucide icon paths, bundled Android fonts, and Gemini TTS voiceover clips are in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
