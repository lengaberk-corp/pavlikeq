# Security Policy

## Permissions Rationale

| Permission | Why It Is Needed |
| --- | --- |
| `MODIFY_AUDIO_SETTINGS` | Attach and configure `DynamicsProcessing` audio effects. |
| `RECORD_AUDIO` | Required by Android to read FFT/waveform data from `Visualizer(0)` for the optional live visualizer (microphone audio is never recorded or stored). |
| `BLUETOOTH_CONNECT` (optional, API 31+) | Strictly opt-in for optional Bluetooth device profile disambiguation. |
| `DUMP` (protected, optional) | Allows reading `dumpsys media.audio_flinger` to detect non-broadcast audio sessions when granted via ADB/root. |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Keeps DSP processing alive in the background. |
| `POST_NOTIFICATIONS` | Displays the ongoing foreground service control notification on Android 13+. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (optional) | Lets users exempt PavlikEQ from Doze via the system dialog so background audio processing is not killed. |

`RECEIVE_BOOT_COMPLETED` is not requested because PavlikEQ does not register a boot receiver. Package visibility uses targeted `<queries>` intents rather than `QUERY_ALL_PACKAGES`.

## Shizuku Security Model

- `ShizukuProvider` is exported with `android.permission.INTERACT_ACROSS_USERS_FULL` as required by Shizuku.
- `ShizukuDumpService` runs in a non-daemon Shizuku-managed process solely to execute `dumpsys media.audio_flinger`, parses output in-process with strict timeout/stdout/stderr caps, and returns compact Binder payloads.
- The app never accepts arbitrary shell commands from intents or external callers.

## Release signing

- Do not commit release signing keystores (`.p12`, `.jks`, `.keystore`), passwords, `keystore.properties`, `local.properties`, or personal device dumps.
- `app/proguard-rules.pro` includes keep rules for Shizuku AIDL stubs and annotations. Release builds currently ship without minification. See the [signing instructions](docs/DEVELOPMENT.md#sign-a-release).

## Reporting a Vulnerability

Please report security issues privately through GitHub Security Advisories (or directly to the repository maintainer) rather than opening a public issue with exploit details. Include the PavlikEQ version, Android version, and minimal reproduction steps.
