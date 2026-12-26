<div align="center">

<img src="docs/assets/banner.svg" alt="PavlikEQ — System-wide Android equalizer powered by DynamicsProcessing" width="100%" />

<br />

<p>
  <strong>System-wide Android equalizer with 32-band DSP, unified auto-headroom, 6,033 offline AutoEQ profiles, and per-device routing.</strong>
</p>

<p>
  <img alt="Version 1.0.0" src="https://img.shields.io/badge/version-1.0.0-FF864B?style=flat-square&labelColor=232421" />
  <img alt="Android API 28–34" src="https://img.shields.io/badge/Android-API%2028%E2%80%9334-F5F2E9?style=flat-square&labelColor=232421" />
  <img alt="Kotlin 1.9.24" src="https://img.shields.io/badge/Kotlin-1.9.24-F5F2E9?style=flat-square&labelColor=232421" />
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/UI-Jetpack%20Compose-F5F2E9?style=flat-square&labelColor=232421" />
  <img alt="AutoEQ 6,033 profiles" src="https://img.shields.io/badge/AutoEQ-6%2C033%20profiles-FF864B?style=flat-square&labelColor=232421" />
  <a href="LICENSE"><img alt="License MIT" src="https://img.shields.io/badge/license-MIT-B4B5AB?style=flat-square&labelColor=232421" /></a>
</p>

<p>
  <a href="#features">Features</a> &nbsp;·&nbsp;
  <a href="#screenshots">Screenshots</a> &nbsp;·&nbsp;
  <a href="#quick-start">Quick Start</a> &nbsp;·&nbsp;
  <a href="#architecture">Architecture</a> &nbsp;·&nbsp;
  <a href="#documentation">Docs</a> &nbsp;·&nbsp;
  <a href="COMPATIBILITY.md">Compatibility</a>
</p>

</div>

---

> **Open Beta Status** — Core DSP math, unified headroom reservation, session tracking, fault recovery, and per-device profile migration are covered by 59 JVM unit tests across 10 test suites. Broad validation on physical Android devices and OEM skins is still in progress — see [COMPATIBILITY.md](COMPATIBILITY.md) to help test or report device behavior.

## Overview

**PavlikEQ** is a non-root, single-module Android equalizer built on Android's native `DynamicsProcessing` audio effect (`VARIANT_FAVOR_FREQUENCY_RESOLUTION`). Instead of capturing raw PCM or shipping a custom native DSP stack, it attaches directly to active player sessions inside `AudioFlinger` — keeping battery usage low while preserving system compatibility.

It is designed for listeners who want accurate headphone correction, clipping-safe gain staging, and independent settings per output device without leaving the open-source ecosystem.

> **Note:** The application UI is currently localized in Russian. Project documentation is maintained in English.

## Features

| Capability | Details |
| --- | --- |
| **32-band `DynamicsProcessing` EQ** | 10-band parametric-style controls (frequency, gain in `[-15, +15]` dB, Q-factor) projected onto 32 fixed DSP bands from 20 Hz to 20 kHz, with 8 built-in presets. |
| **Dual Curve Projection** | `CLASSIC` (default raised-cosine interpolation + log-linear Bass/Treble ramps) and opt-in `RBJ_COOKBOOK` (analytical second-order biquad magnitude projection with Butterworth shelves). |
| **Unified Auto-Headroom & Limiter** | Single headroom pass over the final combined response (manual EQ + Bass/Treble + AutoEQ + Preamp) to prevent double compensation. Cuts are applied before boosts; toggleable brickwall limiter at `-1.0 dBFS` (10:1). |
| **Offline AutoEQ Catalogue** | 6,033 headphone profiles from [jaakkopasanen/AutoEq](https://github.com/jaakkopasanen/AutoEq) bundled in `app/src/main/assets/autoeq.tsv` with instant search and 0–100% correction strength. |
| **Hybrid Session Tracking** | Combines `OPEN/CLOSE_AUDIO_EFFECT_CONTROL_SESSION` broadcasts, `AudioPlaybackCallback` wake-ups, and `dumpsys media.audio_flinger` parsing via Shizuku or direct `DUMP` permission with hysteresis to stop session ID ↔ `0` flapping. |
| **DSP Fault Recovery** | Monitors control/enable status listeners, recreates lost effects with full state, and guards retries with `DspRecoveryPolicy` exponential backoff (`500 ms → 8 s`, 5 attempts, 60 s cooldown). |
| **Per-Device Profiles** | Independent EQ and AutoEQ settings for Speaker, Wired Headphones, USB DAC/Headset, Bluetooth A2DP, and other outputs using API 31+ `getAudioDevicesForAttributes`. |
| **Saved Snapshots** | Save, overwrite, apply, and delete named configs with embedded AutoEQ gain curves so restoration never blocks on the catalogue. |
| **Live Audio Visualizer** | Real-time Spectrum, Waveform, and Orbit views alongside the interactive frequency response (`АЧХ`) panel via `Visualizer(0)`. |

## Screenshots

<div align="center">
  <img src="screenshots/visualizers.png" alt="PavlikEQ live visualizer modes: Spectrum, Waveform, and Orbit" width="100%" />
  <br />
  <sub><em>Spectrum, Waveform, and Orbit visualization modes running over the 10-band parametric EQ editor.</em></sub>
</div>

<br />

<details>
<summary><strong>Animated demo &amp; individual screens</strong></summary>
<br />
<table>
  <tr>
    <th align="center">Live Demo</th>
    <th align="center">Spectrum</th>
    <th align="center">Waveform</th>
    <th align="center">Orbit</th>
  </tr>
  <tr>
    <td align="center"><img src="docs/assets/visualizers-demo.gif" alt="PavlikEQ visualizer animation" width="210" /></td>
    <td align="center"><img src="screenshots/spectrum.png" alt="Spectrum visualizer screenshot" width="210" /></td>
    <td align="center"><img src="screenshots/wave.png" alt="Waveform visualizer screenshot" width="210" /></td>
    <td align="center"><img src="screenshots/orbit.png" alt="Orbit visualizer screenshot" width="210" /></td>
  </tr>
</table>
<p><sub>Full recording available at <a href="screenshots/visualizers.mp4"><code>screenshots/visualizers.mp4</code></a>.</sub></p>
</details>

## Quick Start

### Requirements

- **Device:** Android 9.0 (API 28) or higher (`targetSdk = 34`, API 31+ recommended for active route tracking).
- **Build environment:** JDK 21, Android SDK Platform 34, and Gradle Wrapper (included).
- **Optional:** [Shizuku](https://shizuku.rikka.app/) or ADB `DUMP` permission to detect players that do not emit standard AudioEffect broadcasts.

### Build from Source

```bash
git clone https://github.com/lengaberk-corp/pavlikeq.git
cd pavlikeq

# Configure SDK path (never commit local.properties)
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

# Run JVM unit tests
./gradlew testDebugUnitTest

# Build APKs
./gradlew assembleDebug
./gradlew assembleRelease
```

### Install & Optional Extended Session Discovery

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Optional (no Shizuku needed): allow reading dumpsys media.audio_flinger
adb shell pm grant com.pavlikeq.equalizer android.permission.DUMP
```

Alternatively, install and start **Shizuku**, then tap **Подключить Shizuku** on the **Звук** (Sound) tab inside PavlikEQ.

## Usage Highlights

| Tab | What You Can Do |
| --- | --- |
| **Эквалайзер** (Equalizer) | Switch between `АЧХ`, `Спектр`, `Волна`, and `Орбита` (with fullscreen expand); pick a preset or adjust 10 parametric bands (`31 Hz–16 kHz`, frequency, gain, Q-factor); jump straight to AutoEQ. |
| **AutoEQ** | Search 6,033 offline headphone profiles by brand or model, toggle correction on/off, and blend strength (`0–100%`) on top of your manual EQ. |
| **Конфиги** (Configs) | Snapshot the active setup under a custom name, compare metadata (`AutoEQ`, preset/manual, preamp), apply, overwrite, or delete anytime. |
| **Звук** (Sound) | Toggle the brickwall limiter (`-1 dBFS`), adjust Preamp (`-10..+10 dB`), inspect live peak/headroom readout, switch `CLASSIC` vs `RBJ_COOKBOOK`, tune Bass/Treble (`0–100%`), view attached audio sessions, and connect Shizuku. |

<details>
<summary><strong>Built-in presets (10-band gains in dB)</strong></summary>
<br />

| Preset (`EqPreset`) | UI Label | 31 | 62 | 125 | 250 | 500 | 1k | 2k | 4k | 8k | 16k |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `FLAT` | Ровный | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `BASS_BOOST` | Больше баса | +6.0 | +5.0 | +4.0 | +2.5 | +1.0 | 0 | 0 | 0 | 0 | 0 |
| `BASS_REDUCE` | Меньше баса | -6.0 | -5.0 | -4.0 | -2.5 | -1.0 | 0 | 0 | 0 | 0 | 0 |
| `VOCAL_BOOST` | Вокал | -1.0 | -0.5 | 0 | +2.0 | +4.0 | +4.5 | +3.0 | +1.0 | 0 | -1.0 |
| `TREBLE_BOOST` | Больше верхов | 0 | 0 | 0 | 0 | 0 | +1.0 | +2.5 | +4.5 | +6.0 | +6.5 |
| `ROCK` | Рок | +4.5 | +3.5 | +2.0 | +0.5 | -1.0 | -0.5 | +1.5 | +3.0 | +4.0 | +4.5 |
| `ELECTRONIC` | Электроника | +5.0 | +4.0 | +1.5 | 0 | -1.5 | +1.5 | +2.0 | +3.5 | +4.5 | +5.0 |
| `ACOUSTIC` | Акустика | +3.5 | +2.5 | +1.5 | +1.0 | +1.0 | +1.5 | +2.5 | +3.0 | +2.5 | +2.0 |

</details>

## Architecture

<div align="center">
  <img src="docs/assets/architecture.svg" alt="PavlikEQ architecture and data flow diagram" width="100%" />
</div>

See [ARCHITECTURE.md](ARCHITECTURE.md) for lifecycle details, concurrency guarantees, and config migration, and [DSP.md](DSP.md) for the full signal chain and math.

<details>
<summary><strong>Session interception fallback order</strong></summary>
<br />

1. **Standard broadcasts** (`OPEN/CLOSE_AUDIO_EFFECT_CONTROL_SESSION`) via `AudioSessionReceiver`.
2. **Shizuku `UserService`** (`IShizukuDumpService.aidl`) running `dumpsys media.audio_flinger` with a 3 s timeout and 512 KB cap.
3. **Shizuku `newProcess` reflection fallback** (kept until `UserService` is validated across target hardware).
4. **Direct `Runtime.exec`** when `android.permission.DUMP` is granted via ADB or root.
5. **Global mix fallback (session `0`)** when no specific session is active.

</details>

<details>
<summary><strong>Project layout</strong></summary>
<br />

```text
pavlikeq/
├── app/src/main/
│   ├── aidl/com/pavlikeq/equalizer/interception/  # IShizukuDumpService.aidl
│   ├── assets/                                     # autoeq.tsv (6,033 profiles) + license
│   ├── java/com/pavlikeq/equalizer/
│   │   ├── data/          # AutoEqCatalog, ConfigStore, ConfigCodec, DeviceProfileState
│   │   ├── dsp/           # DynamicsProcessingEngine, EqConfig, EqBand, FilterResponse, DspRecoveryPolicy, PlaybackAnalyzer
│   │   ├── interception/  # AudioSessionTracker, DumpParser, SessionRegistry, ShizukuHelper, ShizukuDumpService
│   │   ├── receiver/      # AudioSessionReceiver
│   │   ├── routing/       # AudioDeviceManager, AudioRouteResolver
│   │   ├── service/       # EqualizerService (foreground mediaPlayback)
│   │   └── ui/            # Compose screens, controls, charts, visualizers, theme
│   └── res/               # Adaptive icon, vector mark, colors, strings
├── app/src/test/          # 10 JVM unit test suites (59 @Test methods)
├── docs/                  # DEVELOPMENT.md, FAQ.md, visual assets
├── screenshots/           # App screenshots and screen recording
├── tools/autoeq.py        # Reproducible AutoEQ catalogue generator
└── .github/               # Android CI workflow, issue/PR templates, Dependabot
```

</details>

<details>
<summary><strong>Permissions rationale</strong></summary>
<br />

| Permission | Purpose |
| --- | --- |
| `MODIFY_AUDIO_SETTINGS` | Attach and configure `DynamicsProcessing` audio effects. |
| `RECORD_AUDIO` | Required by Android to read FFT/waveform data from `Visualizer(0)`. Microphone audio is never recorded or stored. |
| `DUMP` (optional, protected) | Enables `dumpsys media.audio_flinger` inspection when granted via ADB/root. |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Keeps DSP processing alive in the background. |
| `POST_NOTIFICATIONS` | Displays the ongoing service notification on Android 13+. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Optional user-granted exemption from OEM task killers. |
| `RECEIVE_BOOT_COMPLETED` | Declared for service persistence support. |

See [SECURITY.md](SECURITY.md) for the Shizuku security model and release hygiene notes.

</details>

## Tech Stack

| Layer | Technology |
| --- | --- |
| **Language** | Kotlin `1.9.24` (JVM target `21`) |
| **Build System** | Gradle `8.7` · Android Gradle Plugin `8.4.1` |
| **UI** | Jetpack Compose (BOM `2024.05.00`) · Material 3 · Material Icons Extended |
| **Concurrency** | Kotlinx Coroutines `1.8.1` (`StateFlow`, conflated channels, IO dispatcher) |
| **Audio DSP** | Android `DynamicsProcessing` & `Visualizer` APIs (API 28+) |
| **Privileged IPC** | Shizuku API & Provider `13.1.5` (`UserService` via AIDL) |
| **Testing** | JUnit `4.13.2` · `org.json:json:20240303` |
| **CI** | GitHub Actions (`.github/workflows/android-ci.yml`) |

## Documentation

| Document | Description |
| --- | --- |
| [ARCHITECTURE.md](ARCHITECTURE.md) | Module layout, data flow, session state machine, Shizuku transport, and persistence. |
| [DSP.md](DSP.md) | Signal chain diagram, headroom math, `CLASSIC` vs `RBJ_COOKBOOK`, and P2 DSP feasibility. |
| [COMPATIBILITY.md](COMPATIBILITY.md) | Android version requirements, interception modes, beta test checklist, and limitations. |
| [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) | Local setup, build/test commands, debugging tips, and rebuilding the AutoEQ catalogue. |
| [docs/FAQ.md](docs/FAQ.md) | Answers to common questions about permissions, Shizuku, routing, and headroom. |
| [CHANGELOG.md](CHANGELOG.md) | Notable changes and repository milestones. |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Contribution rules, test expectations, and PR guidelines. |
| [SECURITY.md](SECURITY.md) | Permissions rationale, Shizuku security model, and vulnerability reporting. |

## Roadmap

### Near-Term (Before Stable `1.0`)
- Hardware validation of `Shizuku.UserService`, recovery listeners, and `AudioFlinger` dump formats across Android 11–15 OEM skins (MagicOS, One UI, MIUI/HyperOS, Pixel OS).
- Idle and active playback CPU/RAM/battery profiling across 15+ minute sessions.
- Subjective A/B listening evaluation of `CLASSIC` vs `RBJ_COOKBOOK` response projection and per-device switching smoothness.
- Enable and verify R8/ProGuard minification (`isMinifyEnabled = true`) for release builds.

### Planned / Explored DSP (see [DSP.md](DSP.md))
- Expose UI/config controls for the already allocated wideband **MBC Compressor** stage.
- Import **AutoEQ `ParametricEQ.txt`** (`LS`/`PK`/`HS`) filters projected through `RbjFilterMath` onto 32 bands.
- Evaluate optional native `:dsp-native` module (C++/Rust) for true **Dynamic EQ**, oversampled **True Peak Limiter**, and **FIR Convolver** without altering the non-root `DynamicsProcessing` path.

## Contributing

Contributions are welcome — especially physical-device compatibility reports via the [device compatibility issue template](.github/ISSUE_TEMPLATE/device_compatibility.yml). Please read [CONTRIBUTING.md](CONTRIBUTING.md) and our [Code of Conduct](CODE_OF_CONDUCT.md) before opening a pull request.

## License

Licensed under the [MIT License](LICENSE) — Copyright © 2026 PavlikEQ Contributors.

## Credits & Acknowledgements

- **[AutoEq](https://github.com/jaakkopasanen/AutoEq)** by Jaakko Pasanen (MIT License) — source of the 6,033 bundled headphone profiles (`app/src/main/assets/AutoEq-LICENSE.txt`).
- **[Shizuku](https://github.com/RikkaApps/Shizuku)** by RikkaApps (Apache License 2.0) — non-root privileged IPC for reading `dumpsys media.audio_flinger`.
- **AndroidX, Jetpack Compose, Material 3 & Kotlinx Coroutines** (Apache License 2.0).
- **JUnit 4** (Eclipse Public License 1.0) & **`org.json:json`** (JSON License) for JVM unit testing.
