# Security Policy

## Permissions Rationale

| Permission | Why It Is Needed |
| --- | --- |
| `MODIFY_AUDIO_SETTINGS` | Attach and configure `DynamicsProcessing` audio effects. |
| `RECORD_AUDIO` | Required by Android to read FFT/waveform data from `Visualizer(0)` for the optional live visualizer (microphone audio is never recorded or stored). |
| `DUMP` (protected, optional) | Allows reading `dumpsys media.audio_flinger` to detect non-broadcast audio sessions when granted via ADB/root. |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Keeps DSP processing alive in the background. |
| `POST_NOTIFICATIONS` | Displays the ongoing foreground service control notification on Android 13+. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Optional user-granted exemption to prevent aggressive OEM task killers from terminating DSP processing. |
| `RECEIVE_BOOT_COMPLETED` | Declared for service persistence support. |

## Shizuku Security Model

- `ShizukuProvider` is exported with `android.permission.INTERACT_ACROSS_USERS_FULL` as required by Shizuku.
- `ShizukuDumpService` runs in a non-daemon Shizuku-managed process solely to execute `dumpsys media.audio_flinger` with a strict output cap (512 KB) and timeout (3 s).
- The app never accepts arbitrary shell commands from intents or external callers.

## Release Hygiene

- Do not commit release signing keystores (`.jks`, `.keystore`), `keystore.properties`, `local.properties`, or personal device dumps.
- `app/proguard-rules.pro` includes keep rules for Shizuku AIDL stubs and annotations. Note that `app/build.gradle.kts` currently sets `isMinifyEnabled = false` for `release` builds; R8/ProGuard shrinking and verification on physical devices remain on the pre-`1.0` checklist.

## Reporting a Vulnerability

Please report security issues privately through GitHub Security Advisories (or directly to the repository maintainer) rather than opening a public issue with exploit details. Include the PavlikEQ version, Android version, and minimal reproduction steps.
