<div align="center">

# BloodCube

Native Rubik's cube webcam scanner, three-method solver, and 3D voice coach written in [Blood](https://blood-lang.org).

<p>
  <a href="CHANGELOG.md"><img src="https://img.shields.io/badge/Version-0.1.0-1F1F1F?style=flat-square" alt="Version 0.1.0" /></a>
  <a href="#build-from-source"><img src="https://img.shields.io/badge/Blood-0.0.27-DC1F3A?style=flat-square" alt="Built with Blood 0.0.27" /></a>
  <a href="#architecture-and-benchmarks"><img src="https://img.shields.io/badge/Tests-35%2F35%20passing-15803D?style=flat-square" alt="35 of 35 release tests passing" /></a>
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
curl -fsSL https://raw.githubusercontent.com/saatvik333/bloodcube/main/install.sh | sh -s -- --version v0.1.0
curl -fsSL https://raw.githubusercontent.com/saatvik333/bloodcube/main/install.sh | sh -s -- --uninstall
```

Manual verification:

```sh
curl -fsSLO https://github.com/saatvik333/bloodcube/releases/download/v0.1.0/bloodcube-0.1.0-linux-x86_64.tar.gz
curl -fsSLO https://github.com/saatvik333/bloodcube/releases/download/v0.1.0/SHA256SUMS
sha256sum -c SHA256SUMS
gh attestation verify bloodcube-0.1.0-linux-x86_64.tar.gz --repo saatvik333/bloodcube
```

### Arch Linux (AUR)

`bloodcube-bin` installs `/usr/bin/bloodcube`, private `/usr/lib/bloodcube/libwgpu_native.so`, `/usr/share/bloodcube/voice/`, and the desktop entry from the verified GitHub release archive (recipe in [packaging/aur/PKGBUILD.in](packaging/aur/PKGBUILD.in)):

```sh
yay -S bloodcube-bin
```

### Build from source

Requires the [Blood toolchain](https://blood-lang.org) (`0.0.27`), Clang 19+ or GCC 15+ (for C23 `#embed` in `pkg/ui`), and on Linux the system Wayland/X11/FreeType/Fontconfig/HarfBuzz libraries plus `libwgpu_native.so` (`v29.0.1.1`).

```sh
curl -fsSL https://blood-lang.org/install.sh | sh
git clone https://github.com/saatvik333/bloodcube.git
cd bloodcube

blood check --all-errors
blood lint
blood test --release
BLOOD_CPU=generic blood build bloodcube.main --release -o bloodcube
./bloodcube
```

No webcam is required to try the solver or lessons: click Try Scramble (or the shuffle button in the top-right corner) to load a random 18-move scramble.

## Capabilities

- **Continuous AR webcam scanning**: Hold the cube at arm's length and show each face in any order. The detector tracks the 3x3 grid at native camera resolution, averages steady frames in CIELAB color space, and stays live until all 54 stickers pass full Rubik's cube group validation.
- **Three solvers on the same scramble**: Switch between Beginner Layer-by-Layer, CFOP, and Two-Phase Kociemba without re-scanning.
- **Learning-paced 3D playback and voice coaching**: Drag the playback slider from `0.15x` (~5 seconds per move) to `2.00x`. Nineteen bundled WAV clips call out each move offline and finish speaking before the next move starts at learning speeds.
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

## Architecture and benchmarks

BloodCube is 10,238 lines of Blood (`0.0.27`) with zero lint findings and 35 release tests.

| Module | Responsibility |
| --- | --- |
| [vision/detector.blood](vision/detector.blood) | Zero-allocation native-res 3x3 lattice detector, generation-stamped LIFO flood fill, bar splitting, frontalness scoring, and deadband smoothing |
| [vision/reconstructor.blood](vision/reconstructor.blood) | Continuous 6-face `FaceEvidencePool`, CIELAB frame averaging, `6!` center matching, `4^6` orientation search, chirality fallback, and corrupt-face pinpointing |
| [vision/colors.blood](vision/colors.blood) | D65 sRGB to CIELAB conversion, glare-trimmed 5x5 quad sampling, and SPFA Min-Cost Max-Flow `48 -> 6x8` sticker assignment |
| [cube/](cube) | `FaceletCube` / `CubieCube` group validation, parity checks, and [Beginner LBL](cube/solver_lbl.blood), [CFOP](cube/solver_cfop.blood), and [Two-Phase Optimal](cube/solver_optimal.blood) solvers |
| [render/cube3d.blood](render/cube3d.blood) | Closed 26-chunk beveled cubie mesh, perspective painter's sort, 2D convex-hull GPU AA, and floating curved turn arrows |
| [camera/v4l2.blood](camera/v4l2.blood) | Direct Linux V4L2 MMAP YUYV capture with macOS AVFoundation and Windows DirectShow `ffmpeg` backends |
| [audio/voice.blood](audio/voice.blood) | Non-blocking cross-platform WAV playback with linear `IoChild` ownership and FHS/XDG asset lookup (`BLOODCUBE_VOICE_DIR`, `<prefix>/share/bloodcube/voice`) |
| [ui/](ui) | BBlack / BWhite desktop UI, Lucide GPU icon atlas ([ui/icons.blood](ui/icons.blood)), and 27-lesson curriculum ([learn/curriculum.blood](learn/curriculum.blood)) |

Measured on Linux x86_64 (Intel Core Ultra 7 155H) with `blood 0.0.27` (`-O3` release build):

| Workload | Measured result | Command |
| --- | --- | --- |
| Full `640x480` AR detection (bright wall, clutter, arm's-length cube) | 3.51 ms/frame idle (8.6 ms under live camera load), 0 steady-state heap allocs | `blood bench --samples 7 vision/` |
| 6-face shuffled and rotated reconstruction plus group validation | 0.16 to 0.18 ms | `blood bench --samples 7 vision/` |
| Verification suite (solvers, CV stress tests, camera, voice paths) | 35 / 35 passed, 0 lint findings | `blood lint && blood test --release` |
| Native executable (`bloodcube`, Linux x86_64, `BLOOD_CPU=generic`) | 2.5 MiB | `BLOOD_CPU=generic blood build bloodcube.main --release -o bloodcube` |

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
| `T` | Toggle BBlack (Dark) / BWhite (Light) theme |
| `Esc` | Return to camera from manual sticker net |

## Platform support

| Platform | UI and GPU | Camera backend | Voice playback | Verification status |
| --- | --- | --- | --- | --- |
| Linux (x86_64) | Wayland / X11 + Vulkan (`wgpu`) | Direct V4L2 MMAP | `pw-play` / `paplay` / `aplay` | Hardware-tested end to end; prebuilt release tarball ships with `libwgpu_native.so` (`glibc >= 2.39` on CI build) |
| macOS | AppKit + Metal (`pkg/ui`) | AVFoundation (`ffmpeg`) | `afplay` | Implemented and statically checked on Linux; not yet run on macOS hardware |
| Windows | Win32 / DComp + D3D12 (`pkg/ui`) | DirectShow (`ffmpeg`) | PowerShell `Media.SoundPlayer` | Implemented and statically checked on Linux; not yet run on Windows hardware |

## License and notices

Released under the [MIT License](LICENSE). Third-party notices for bundled `wgpu-native`, Lucide icon paths, and Gemini TTS voiceover clips are in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
