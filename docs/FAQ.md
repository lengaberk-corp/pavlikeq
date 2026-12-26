# Frequently Asked Questions (FAQ)

## General

### Does PavlikEQ require root?
No. PavlikEQ attaches Android's built-in `DynamicsProcessing` audio effect directly to active audio sessions (or global session `0`). Optional [Shizuku](https://shizuku.rikka.app/) or an ADB-granted `DUMP` permission improves detection of players that do not send standard AudioEffect broadcasts, without requiring root.

### Why is the app UI in Russian while docs are in English?
The initial UI strings and presets were written in Russian for the project's first release. Project documentation is kept in English so external contributors and beta testers can collaborate easily.

### Is AutoEQ downloaded at runtime?
No. All **6,033** headphone profiles from `jaakkopasanen/AutoEq` are bundled offline in `app/src/main/assets/autoeq.tsv`. The app works completely offline for EQ and AutoEQ.

## Permissions & Shizuku

### Why does PavlikEQ ask for `RECORD_AUDIO`?
Android requires `RECORD_AUDIO` to attach `android.media.audiofx.Visualizer(0)` for reading live FFT and waveform data from the output mix. PavlikEQ **never records, saves, or transmits microphone audio**. The visualizer permission is optional — EQ processing works without it.

### Why might I need Shizuku or ADB `DUMP` permission?
Some media players do not broadcast `OPEN_AUDIO_EFFECT_CONTROL_SESSION` when starting playback. Without broadcasts, PavlikEQ falls back to global session `0`, which many OEM audio stacks handle inconsistently or ignore. Granting `DUMP` via ADB (`adb shell pm grant com.pavlikeq.equalizer android.permission.DUMP`) or connecting Shizuku lets PavlikEQ read `dumpsys media.audio_flinger` to find the exact active session ID.

### Does Shizuku run arbitrary commands?
No. `ShizukuDumpService` runs only `dumpsys media.audio_flinger` with a strict 3-second timeout and a 512 KB output cap. It does not accept commands from intents or external apps.

## Audio & DSP

### What is the difference between `CLASSIC` and `RBJ_COOKBOOK` response modes?
- **`CLASSIC` (default):** Raised-cosine interpolation across `log2(f)` with log-linear Bass/Treble tilt ramps. Preserves exact sound parity with earlier PavlikEQ versions.
- **`RBJ_COOKBOOK` (opt-in):** Evaluates analytical RBJ Audio EQ Cookbook peaking and Butterworth Low/High Shelf magnitude responses at a 96 kHz reference rate (reducing high-frequency cramping near 10–20 kHz) and preserves narrow high-Q peaks between bins.

Both modes project their target curve onto the 32 fixed pre-EQ bands of `DynamicsProcessing` — neither runs custom per-sample IIR biquads.

### How does Auto-Headroom prevent clipping?
PavlikEQ calculates a single unified peak over the **combined** curve (manual EQ + Bass/Treble + AutoEQ + Preamp) and attenuates the input gain stage by `max(0, combinedPeakDb)` when enabled. If you already lowered Preamp enough to cover the peak, no extra attenuation is added. Turning Auto-Headroom off passes Preamp directly and displays a clipping warning in the **Звук** (Sound) tab whenever `combinedPeakDb > 0 dB`.

### Why don't my Bluetooth AutoEQ settings leak onto wired headphones or the speaker?
`ConfigStore` stores independent profiles under `device/<profileKey>`. On Android 12+ (API 31+), `AudioDeviceManager` uses `getAudioDevicesForAttributes(USAGE_MEDIA)` to follow the real active output route. Upgrading from legacy v1 configs migrates settings once to the first active device while leaving other outputs independent.

### Why is the visualizer flat or showing zeros on some apps?
`Visualizer(0)` may return zeros or fail on DRM-protected media streams (depending on the streaming app and Android OEM HAL). This does not necessarily mean EQ processing is disabled.

### Does PavlikEQ support impulse responses (FIR convolver) or true-peak oversampled limiting?
Not inside `DynamicsProcessing`. Android's built-in effect does not expose a convolution stage or oversampling. See [DSP.md](../DSP.md) for the full feasibility analysis and potential future native DSP roadmap.
