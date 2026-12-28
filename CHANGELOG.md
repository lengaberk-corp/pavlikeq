# Changelog

## [1.1.1](https://github.com/lengaberk-corp/pavlikeq/releases/tag/v1.1.1) — 2026-12-28

Quality-of-life and visualizer performance update.

### Added
- Undo and Redo buttons next to the preset selector for manual EQ band changes (fader drags, curve drags/pinches/wheel, band parameter edits, preset switches, band count changes, and AutoEQ manual loads), tracked per device without reverting unrelated settings.

### Improved
- Reworked Spectrum, Wave, and Orbit rendering with a cached static background bitmap, zero steady-state allocations, and GPU-friendly `drawRoundRect` / batched `drawLines` calls.
- Separated capture, smoothing, and render pacing (`60 FPS` default) with lifecycle/screen-off/idle gating via `AudioPlaybackCallback` and `isMusicActive`.
- Removed forced 90 Hz display refresh rate override so the system manages refresh rate normally.

## [1.1.0](https://github.com/lengaberk-corp/pavlikeq/releases/tag/v1.1.0) — 2026-12-27

Major DSP, AutoEQ, routing and UI update.

### Added
- Configurable 5–32 band EQ (`EqConfig` v3) with 7 filter types, stereo balance, optional L/R EQ, configurable limiter/compressor (MBC), and latency mode selector.
- AutoEQ v2 catalog (6,033 profiles, 127-band curve, licensing registry) with ranked fuzzy search, filters, and curve preview.
- Zero-permission SAF full backup/restore (SHA-256 verified, v1/v2 compatible) and `ParametricEQ.txt` / `GraphicEQ.txt` import/export.
- Device Profile Manager (custom wired aliases, opt-in BT/USB disambiguation), per-app compatibility rules, and Quick Settings tile.
- Light/Dark/System themes, accent color picker (10 presets + custom HEX/HSV), English & Russian UI localization, adaptive tablet/landscape layouts, and TalkBack actions.
- Interactive response chart (drag, pinch, zoom, optional labels), diagnostics export, and background-protection permissions screen.

### Fixed & Improved
- Fixed session-0 effect flapping loop when another equalizer takes control (exponential backoff with 10 s stability window).
- Improved curve fitting with regularized weighted least squares, sum-before-clamp stopbands, and sample-rate-aware routing.
- Unified auto headroom across positive limiter/compressor post-gain settings.
- Hardened Shizuku IPC (in-process parsing, payload/timeout caps), audio session tracking, atomic config persistence, and service restarts.
- Smoother slider/chart gestures and double-buffered visualizer rendering.

## [1.0.1](https://github.com/lengaberk-corp/pavlikeq/releases/tag/v1.0.1) — 2026-12-26

F-Droid packaging and compliance release.

- Remove unused `RECEIVE_BOOT_COMPLETED` and `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` permissions.
- Disable encrypted Google dependency metadata (`dependenciesInfo`) in release builds.
- Remove the unused JitPack Maven repository from Gradle settings.
- Add Fastlane store metadata, changelog entries, and AutoEQ attribution documentation.

## [1.0.0](https://github.com/lengaberk-corp/pavlikeq/releases/tag/v1.0.0) — 2026-12-26

First Android release.

- Adjust gain, frequency and Q for ten bands or start from one of eight presets.
- Blend an offline AutoEQ headphone profile with the manual EQ.
- Save named setups and switch settings automatically when the audio output changes.
- Use automatic headroom and an optional limiter to reduce clipping.
- View the EQ curve, live spectrum, waveform or orbit display.
- Find additional player sessions with Shizuku or an ADB permission.
