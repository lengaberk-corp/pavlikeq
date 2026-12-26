# Compatibility

## Supported Android Versions

- **Minimum SDK:** Android 9.0 (API 28) — required for `android.media.audiofx.DynamicsProcessing`.
- **Target / Compile SDK:** Android 14 (API 34).
- **Per-device active route detection:** Uses `AudioManager.getAudioDevicesForAttributes` on Android 12+ (API 31+). On API 28–30, falls back to inspecting connected output sink devices.

## Session Interception Modes

| Mode | Required Permission / Setup | Typical Coverage |
| --- | --- | --- |
| **Standard Broadcasts** | None | Players emitting `OPEN_AUDIO_EFFECT_CONTROL_SESSION` (e.g., Spotify, Deezer). |
| **Shizuku (`UserService` primary + reflection fallback)** | Shizuku running & authorized | Players that omit broadcasts (detected via `dumpsys media.audio_flinger`). |
| **Direct `DUMP` Permission** | `adb shell pm grant com.pavlikeq.equalizer android.permission.DUMP` | Same as Shizuku without running Shizuku manager. |
| **Global Mix Fallback (session `0`)** | None | Used automatically when no specific session is active; behavior varies significantly across OEM HALs. |

## Hardware Testing Status

> **Important Beta Notice:** This hardening pass was developed and validated **without a connected physical Android device** (`adb devices` was empty in the build environment).

The following items have **NOT** been verified on real hardware yet and require community beta testing before a stable `1.0` release (please submit findings using the [Device compatibility report](.github/ISSUE_TEMPLATE/device_compatibility.yml) template):

- `Shizuku.UserService` binding, stability, and `dumpsys media.audio_flinger` throughput on Android 11–15 devices (including MagicOS / EMUI, One UI, MIUI/HyperOS, Pixel OS).
- `DynamicsProcessing` `setControlStatusListener` / `setEnableStatusListener` recovery behavior after real `audioserver` crashes or OEM battery killers.
- Real-world CPU, RAM, and battery consumption during idle and continuous 15+ minute playback.
- Audible smoothness during per-device profile switching (Bluetooth ↔ Wired ↔ USB DAC ↔ Speaker) and preset changes.
- Subjective A/B listening comparison of `CLASSIC` vs `RBJ_COOKBOOK` response curve modes.
- OEM-specific `AudioFlinger` dump formats beyond the fixtures in `DumpParserTest.kt`.

## Known Limitations

- Some OEM audio stacks ignore or limit global session `0` effects, or bypass `DynamicsProcessing` on direct/offload/spatializer tracks.
- `Visualizer(0)` requires `RECORD_AUDIO` permission and may fail or return zeros on DRM-protected playback.
- `Shizuku.newProcess` reflection fallback is still retained alongside `Shizuku.UserService` until `UserService` is confirmed across target devices.
