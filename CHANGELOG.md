# Changelog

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
