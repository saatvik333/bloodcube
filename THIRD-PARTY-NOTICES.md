# Third-Party Notices

BloodCube incorporates or redistributes the following third-party components:

## wgpu-native
- Upstream: https://github.com/gfx-rs/wgpu-native (v29.0.1.1)
- License: Dual-licensed under MIT or Apache-2.0
- Linux binary release archives bundle `libwgpu_native.so` so BloodCube runs without a separate system installation.

## Lucide Icons
- Upstream: https://lucide.dev
- License: ISC License
- SVG paths in `ui/icons.blood` are derived from Lucide and rasterized locally via Blood's `svg` package.

## Voiceover Audio Clips
- Location: `assets/voice/mv_00.wav` through `mv_17.wav`, and `assets/voice/solved.wav`
- Synthesized with Gemini TTS (`gemini-3.8-flash-lite-tts`, voice `Sulafat`) and bundled for offline playback.
