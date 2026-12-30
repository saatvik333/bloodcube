# Changelog

All notable changes to BloodCube are documented in this file.
Format follows [Keep a Changelog 1.1.0](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning 2.0.0](https://semver.org/).

## [0.1.0] - 2026-12-30

### Added
- Native Rubik's cube desktop application written in Blood (`0.0.27`).
- Continuous 6-face webcam AR scanner with zero-allocation 3x3 lattice detection, CIELAB color calibration, and Rubik's cube group validation.
- Three verified solvers on canonical WCA orientation: Beginner Layer-by-Layer (7 stages), CFOP (Cross, F2L, 2-Look OLL, PLL), and Two-Phase Kociemba (<= 25 moves).
- Watertight 26-chunk beveled 3D renderer with curved turn arrows, continuous `0.15x` to `2.00x` speed slider, and 19 offline spoken WAV voice cues.
- Interactive 27-lesson Academy (Basics, CFOP, PLL, Pro) and free Sandbox mode.
- CLI flags `--version` (`-V`) and `--help` (`-h`), plus FHS/XDG voice asset resolution (`BLOODCUBE_VOICE_DIR`, `<prefix>/share/bloodcube/voice`, `$XDG_DATA_HOME/bloodcube/voice`).
- Portable Linux `x86_64` release packaging (`scripts/package-linux.sh`), SHA-256 verified `install.sh`, Freedesktop `.desktop` entry and SVG icon, AUR `bloodcube-bin` packaging template, and GitHub Actions CI, release, and AUR publish workflows.
