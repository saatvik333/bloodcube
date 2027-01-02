# Third-Party Notices

BloodCube incorporates or redistributes the following third-party components:

## wgpu-native
- Upstream: https://github.com/gfx-rs/wgpu-native (v29.0.1.1)
- License: Dual-licensed under MIT or Apache-2.0
- Linux binary release archives bundle `libwgpu_native.so` so BloodCube runs without a separate system installation.

## Blood `ui.android` Host Runtime
- Upstream: https://github.com/anomalyco/blood (v0.0.30)
- License: MIT License (Copyright (c) 2026 Anomaly)
- C23 host headers/sources and Java classes (`BloodView.java`, `BloodAccessibility.java`, `BloodEditor.java`) are vendored under `app/android/` for native Android Vulkan builds.

## Lucide Icons
- Upstream: https://lucide.dev
- License: ISC License
- SVG paths in `pkg/app/icons.blood` are derived from Lucide and rasterized locally via Blood's `svg` package.

## Bundled Fonts (Android APK build input)
These fonts are staged uncompressed from the builder's local font directory (`${BLOODCUBE_FONT_DIR:-/usr/share/fonts/TTF}`) when assembling the Android APK and are not committed to this repository:

- **JetBrains Mono Nerd Font** (`JetBrainsMonoNerdFont-Regular.ttf`, `JetBrainsMonoNerdFont-Medium.ttf`)
  - Upstream: https://github.com/JetBrains/JetBrainsMono and https://www.nerdfonts.com
  - License: SIL Open Font License, Version 1.1 (`https://scripts.sil.org/OFL`); Nerd Fonts patch glyphs under MIT.
- **Google Sans** (`GoogleSans-Regular.ttf`, `GoogleSans-Medium.ttf`, `GoogleSans-Bold.ttf`)
  - Copyright 2017 Google, Inc. All Rights Reserved.
  - License: Proprietary (`https://www.google.com/fonts/license/googlesans`). Do not redistribute without verifying Google's license terms; substitute an open-source sans-serif font when distributing public APKs.

## Voiceover Audio Clips
- Location: `assets/voice/mv_00.wav` through `mv_17.wav`, and `assets/voice/solved.wav`
- Synthesized with Gemini TTS (`gemini-3.8-flash-lite-tts`, voice `Sulafat`) and bundled for offline playback.
