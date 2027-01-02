# Changelog

All notable changes to BloodCube are documented in this file.
Format follows [Keep a Changelog 1.1.0](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning 2.0.0](https://semver.org/).

## [0.2.0] - 2027-01-02

### Added
- Migrated workspace to Blood `0.0.30` with strict least-privilege capability isolation (`caps: []` across all `pkg/*` and `app/android`).
- Native `arm64-v8a` Android Vulkan APK (`me.saatvik.bloodcube`, API 28-36, 16 KiB `PT_LOAD` aligned, Gradle-free build) sharing `pkg/app`, `pkg/cube`, `pkg/vision`, `pkg/learn`, and `pkg/render` with desktop, plus Camera2 `YUV_420_888`, offline WAV voice, edge-to-edge safe areas, and adaptive 120 Hz refresh.
- Slide-in navigation drawer, live swipe gestures (open/close drawer, sheet pull, horizontal move cues, ReviewFix swipe-back), predictive back support, and a Settings sheet with GitHub and developer links.
- `HapticEvent.Release` bi-directional threshold detents, `VibrationEffect.Composition` primitive support (with calibrated prebaked ROM fallback), and priority-tiered anti-collision coalescing.

### Changed
- Rebuilt the AR cube scanner for merged stickerless blocks, UV glare filtering, auto-exposure drift immunity, confidence-weighted EM prototype refinement, and background clutter rejection (`3.55 ms` median detection on 640x480 frames).
- Upgraded 3D cube motion with 120 Hz orbit inertia, interruptible queued slice turns, smooth velocity-preserving drawer close glides, and zero-jitter idle wakeup.
- Fixed haptic collisions: eliminated auto-play double-buzzes and 6th-face scan cancellation, quantized speed slider haptics to 5% detents with `100%`/endpoint notches, and added Sandbox solve celebration.
- Redesigned phone layouts with contextual top bar, flat voice toggle, taller viewfinder, and symmetric 48 dp docks.

## [0.1.0] - 2026-12-30

### Added
- Native Rubik's cube desktop application written in Blood (`0.0.27`).
- Continuous 6-face webcam AR scanner with zero-allocation 3x3 lattice detection, CIELAB color calibration, and Rubik's cube group validation.
- Three verified solvers on canonical WCA orientation: Beginner Layer-by-Layer (7 stages), CFOP (Cross, F2L, 2-Look OLL, PLL), and Two-Phase Kociemba (<= 25 moves).
- Watertight 26-chunk beveled 3D renderer with curved turn arrows, continuous `0.15x` to `2.00x` speed slider, and 19 offline spoken WAV voice cues.
- Interactive 27-lesson Academy (Basics, CFOP, PLL, Pro) and free Sandbox mode.
- CLI flags `--version` (`-V`) and `--help` (`-h`), plus FHS/XDG voice asset resolution (`BLOODCUBE_VOICE_DIR`, `<prefix>/share/bloodcube/voice`, `$XDG_DATA_HOME/bloodcube/voice`).
- Portable Linux `x86_64` release packaging (`scripts/package-linux.sh`), SHA-256 verified `install.sh`, Freedesktop `.desktop` entry and SVG icon, AUR `bloodcube-bin` packaging template, and GitHub Actions CI, release, and AUR publish workflows.
