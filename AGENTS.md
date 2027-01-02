# BloodCube Workspace Guide

This is a Blood `0.0.30` workspace (`workspace.blood` + member `package.blood` manifests + `.blood` files under `pkg/*` and `app/*`).
Run `blood guide` for syntax/laws, `blood guide std` for typed stdlib signatures, and `blood guide list` for all topics.

## Least-Privilege Workspace Layout

| Member | Package Name | Caps | Dependencies | Role |
| --- | --- | --- | --- | --- |
| `pkg/cube` | `bloodcube.cube` | `[]` | `test_deps: [verify]` | `FaceletCube` / `CubieCube`, group/parity validation, Beginner LBL / CFOP / Two-Phase Optimal solvers |
| `pkg/vision` | `bloodcube.vision` | `[]` | `bloodcube.cube`, `test_deps: [verify]` | 8-DOF homography AR lattice detector, CIEDE2000 + Bradford WB color pipeline, glare-trimmed sampling, temporal `FaceEvidencePool` |
| `pkg/learn` | `bloodcube.learn` | `[]` | `bloodcube.cube` | 27-lesson curriculum and demo sequence generator |
| `pkg/render` | `bloodcube.render` | `[]` | `bloodcube.cube`, `ui`, `motion` | 3D beveled cubie renderer, plane-separated painter's sort, floating turn arrows, spring/orbit physics |
| `pkg/app` | `bloodcube.app` | `[]` | `bloodcube.{cube,vision,learn,render}`, `ui`, `ui.tokens`, `svg`, `motion` | Shared responsive UI, `AppState`, `HostCmd` queue, Lucide GPU icon atlas (desktop + Android) |
| `app/desktop` | `bloodcube` | `[.Env, .Fs, .Process]` | `bloodcube.*`, `ui`, `ui.app`, `ui.tokens`, `svg`, `motion` | Linux/macOS/Windows host, V4L2/AVFoundation/DirectShow camera, non-blocking WAV voice playback, `--shot` renderer |
| `app/android` | `bloodcube.android` | `[]` | `bloodcube.*`, `ui`, `ui.tokens`, `svg`, `motion` | Native `arm64-v8a` Vulkan `BloodView` host, Camera2 JNI bridge, offline voice, haptics, adaptive 120 Hz |

## Verification Commands

Run after edits (checks auto-sync disk):

```sh
blood check --all-errors
blood lint
blood lint --dead
blood test --release
blood bench --samples 7 pkg/vision/
./scripts/build-android.sh        # Android arm64-v8a APK (requires ANDROID_HOME + NDK)
```

For desktop packaging and shell linting:

```sh
shellcheck install.sh scripts/*.sh
desktop-file-validate packaging/linux/bloodcube.desktop
BLOOD_CPU=generic blood build bloodcube.main --release -o bloodcube
```

## Invariants

- Keep unit tests in `pkg/*` and `app/desktop/` (never inside `app/android/`, whose `common: Link` targets Android NDK).
- Keep `pkg/*` and `app/android` strictly `caps: []`; desktop host effects stay isolated in `app/desktop`.
- Do not edit vendored `ui.android` headers/Java under `app/android/` without matching Blood toolchain updates.
- Android `libbloodcube.so` must remain 16 KiB `PT_LOAD` aligned (`zipalign -f -p -P 16 4`) with uncompressed `ttf`/`wav`/`so` entries.
