# Changelog

All notable changes to PavlikEQ are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project intends to follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html) starting with its first tagged release.

## [Unreleased]

### Added
- **DSP & Configuration**
  - Unified auto-headroom calculation over the combined response (manual EQ + Bass/Treble + AutoEQ + Preamp) with UI peak/compensation readout and clipping warning when disabled.
  - Dual response projection modes: `CLASSIC` (default raised-cosine interpolation) and opt-in `RBJ_COOKBOOK` (analytical RBJ biquad magnitude projection with Butterworth shelves and narrow-peak preservation).
  - `DspRecoveryPolicy` exponential backoff circuit breaker (5 attempts, `500 ms → 8 s`, `15 s` cap, `60 s` cooldown) with `setControlStatusListener` / `setEnableStatusListener` monitoring.
  - Independent per-device EQ and AutoEQ profiles (`device/<profileKey>`) with v1 → v2 migration and background IO persistence (`120 ms` debounce).
  - Named config snapshots with embedded AutoEQ gain curves.
- **AutoEQ & Visualizers**
  - Bundled offline catalogue of 6,033 AutoEQ headphone profiles (`app/src/main/assets/autoeq.tsv`) and reproducible builder script (`tools/autoeq.py`).
  - Live Spectrum, Waveform, and Orbit visualizers via `Visualizer(0)` (`PlaybackAnalyzer`, `PlaybackPanel`, `ResponseChart`).
- **Session Tracking & Routing**
  - `Shizuku.UserService` (`IShizukuDumpService.aidl`) primary transport with 3 s timeout and 512 KB cap, keeping `newProcess` reflection and direct `DUMP` as fallbacks.
  - `SessionRegistry` hysteresis state machine (3 consecutive misses + 6 s TTL) and adaptive `AudioPlaybackCallback`-driven polling.
  - `AudioRouteResolver` prioritizing API 31+ `AudioManager.getAudioDevicesForAttributes(USAGE_MEDIA)`.
- **Tests, CI & Documentation**
  - 10 JVM unit test suites (59 `@Test` methods) covering DSP math, headroom, config migration, device routing, dump parsing, session hysteresis, recovery backoff, and playback analysis.
  - GitHub Actions workflow (`.github/workflows/android-ci.yml`), issue/PR templates, Dependabot config, `CODE_OF_CONDUCT.md`, `docs/DEVELOPMENT.md`, `docs/FAQ.md`, `ARCHITECTURE.md`, `DSP.md`, `COMPATIBILITY.md`, and `SECURITY.md`.
  - Brand SVG assets (`docs/assets/banner.svg`, `architecture.svg`, `signal-chain.svg`), visualizer demo GIF, and app screenshots.

### Changed
- Replaced earlier Poweramp-inspired UI components with the unified dark/terracotta Jetpack Compose interface (`EqualizerScreen`, `ManualControls`, `LibraryPages`, `ResponseChart`, `PlaybackPanel`).
- Untracked generated Gradle build caches (`app/build` and `.gradle`) from git index.

## Earlier Milestones (Git History)

- `1f2ec6f` — Initial equalizer UI components, tone controls, and screen layout.
- `2a6e991` — Compose UI, `DynamicsProcessing` DSP engine, `DUMP` tracking, and Shizuku integration.
- `311342b` — App module skeleton and `AndroidManifest.xml`.
- `f24953a` — Gradle wrapper and root project configuration.
- `dbed6e8` — Initial repository commit.
