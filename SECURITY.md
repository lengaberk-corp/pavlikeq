# Security Policy

## Permissions Rationale

| Permission | Why It Is Needed |
| --- | --- |
| `MODIFY_AUDIO_SETTINGS` | Attach and configure `DynamicsProcessing` audio effects. |
| `RECORD_AUDIO` | Required by Android to read FFT/waveform data from `Visualizer(0)` for the optional live visualizer (microphone audio is never recorded or stored). |
| `DUMP` (protected, optional) | Allows reading `dumpsys media.audio_flinger` to detect non-broadcast audio sessions when granted via ADB/root. |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Keeps DSP processing alive in the background. |
| `POST_NOTIFICATIONS` | Displays the ongoing foreground service control notification on Android 13+. |

Unused permissions (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` and `RECEIVE_BOOT_COMPLETED`) were removed from the manifest because PavlikEQ does not register a boot receiver or request a battery optimization exemption intent.

## Shizuku Security Model

- `ShizukuProvider` is exported with `android.permission.INTERACT_ACROSS_USERS_FULL` as required by Shizuku.
- `ShizukuDumpService` runs in a non-daemon Shizuku-managed process solely to execute `dumpsys media.audio_flinger` and reads up to 524,288 characters of output.
- The app never accepts arbitrary shell commands from intents or external callers.

## Release signing

- Do not commit release signing keystores (`.p12`, `.jks`, `.keystore`), passwords, `keystore.properties`, `local.properties`, or personal device dumps.
- `app/proguard-rules.pro` includes keep rules for Shizuku AIDL stubs and annotations. Release builds currently ship without minification. See the [signing instructions](docs/DEVELOPMENT.md#sign-a-release).

## Reporting a Vulnerability

Please report security issues privately through GitHub Security Advisories (or directly to the repository maintainer) rather than opening a public issue with exploit details. Include the PavlikEQ version, Android version, and minimal reproduction steps.
