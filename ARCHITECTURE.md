# Architecture

PavlikEQ is a single-module Android application written in Kotlin with Jetpack Compose. It intentionally uses Android's built-in `DynamicsProcessing` audio effect rather than a custom native C++/Rust DSP engine, minimizing compatibility risk and battery usage while preserving the target sound.

## High-Level Data Flow

<div align="center">
  <img src="docs/assets/architecture.svg" alt="PavlikEQ architecture and data flow diagram" width="100%" />
</div>

## Key Components

### 1. DSP Engine (`com.pavlikeq.equalizer.dsp`)
- `EqConfig.kt` & `EqBand.kt`: immutable configuration model, presets, unified headroom computation, and 32-band native cutoff mapping (`sqrt(f[i] * f[i+1])` upper-edge frequencies).
- `FilterResponse.kt`: two target-curve projection modes:
  - `CLASSIC` (default): raised-cosine interpolation + log-linear bass/treble tilt.
  - `RBJ_COOKBOOK`: analytical RBJ Audio EQ Cookbook peaking/low-shelf/high-shelf magnitude evaluation projected onto 32 fixed bands, with narrow-peak preservation between bins.
- `DynamicsProcessingEngine.kt`: manages one `DynamicsProcessing` instance per attached audio session ID.
  - Atomic `reconcileSessions(targetPositiveIds)` prevents double equalization between global session `0` and individual player sessions.
  - Attaches `setControlStatusListener` and `setEnableStatusListener` with stale-callback guards.
  - Applies cuts and gain reductions before boosts to prevent transient clipping.
- `DspRecoveryPolicy.kt`: pure-Kotlin exponential backoff guard (5 attempts: `500 ms → 1 s → 2 s → 4 s → 8 s`, `15 s` delay cap, `60 s` cooldown) preventing infinite reconnect loops when `audioserver` rejects or revokes control.
- `PlaybackAnalyzer.kt`: FFT magnitude binning, waveform zero-crossing trigger/filter, and time-constant-based ballistics for the visualizer.

### 2. Session Interception (`com.pavlikeq.equalizer.interception`)
- `AudioSessionReceiver.kt`: listens for `OPEN/CLOSE_AUDIO_EFFECT_CONTROL_SESSION`.
- `SessionRegistry.kt`: pure-Kotlin state machine with injectable clock:
  - Broadcast sessions stay alive while active or paused in AudioFlinger (`knownOutputSessionIds`), or indefinitely when dumpsys is unavailable until explicit `CLOSE`.
  - Dump sessions require both `DUMP_MISS_THRESHOLD` (3) consecutive misses and `DUMP_SESSION_TTL_MS` (6,000 ms) elapsed before removal.
- `DumpParser.kt`: precompiled regex parser supporting Android 11–14 table and key-value `dumpsys media.audio_flinger` formats while ignoring input/record threads.
- `AudioSessionTracker.kt`: adaptive coroutine poller woken immediately by `AudioPlaybackCallback`, broadcasts, or manual refresh. Backs off to 8 s when idle and 15 s when dump permission is unavailable.
- `ShizukuHelper.kt` & `ShizukuDumpService.kt` (`IShizukuDumpService.aidl`):
  1. Primary: official persistent `Shizuku.UserService` (avoids spawning processes or using private reflection per poll).
  2. Fallback 1: cached reflective `Shizuku.newProcess` (retained until UserService is verified across physical devices).
  3. Fallback 2: direct `Runtime.exec("dumpsys media.audio_flinger")` when `android.permission.DUMP` is granted via ADB/root.
  4. Fallback 3: graceful `null` (relies on broadcasts + session `0`).

### 3. Device Routing & Persistence (`com.pavlikeq.equalizer.routing`, `com.pavlikeq.equalizer.data`)
- `AudioRouteResolver.kt`: pure-Kotlin resolver that prioritizes `activeRoutedDevices` (API 31+ `getAudioDevicesForAttributes(USAGE_MEDIA)`) over the raw connected device list.
- `AudioDeviceManager.kt`: monitors `AudioDeviceCallback` and publishes `DeviceRoute` (`SPEAKER`, `WIRED_HEADPHONES`, `USB_HEADSET`, `BLUETOOTH_A2DP`, `OTHER`).
- `ConfigStore.kt` & `ConfigCodec`:
  - Independent profiles stored under `device/<profileKey>`.
  - Migrates legacy v1 `"current"` config once to the first active device while leaving subsequent devices independent (so Bluetooth AutoEQ never leaks to wired headphones).
  - Performs JSON encoding and `SharedPreferences.apply()` on a dedicated single-threaded IO dispatcher with 120 ms debouncing so slider drags never block the UI thread.
  - Embeds selected AutoEQ gain arrays directly in each snapshot so DSP restoration never waits on the catalogue.

### 4. Foreground Service & UI (`com.pavlikeq.equalizer.service`, `com.pavlikeq.equalizer.ui`)
- `EqualizerService.kt`: `foregroundServiceType="mediaPlayback"` service tying together `ConfigStore`, `AudioDeviceManager`, `AudioSessionTracker`, and `DynamicsProcessingEngine`. Coalesces rapid config updates (`conflate` + 20 ms gap on `Dispatchers.Default`).
- Jetpack Compose UI (`EqualizerScreen`, `ManualControls`, `LibraryPages`, `ResponseChart`, `PlaybackPanel`, `SpectrumVisualizer`, `PlaybackDrawing`).

## Related Documentation

- [DSP.md](DSP.md) — signal chain, headroom math, response modes, and P2 feasibility.
- [COMPATIBILITY.md](COMPATIBILITY.md) — Android API requirements, hardware validation status, and known limitations.
- [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) — build environment, testing, debugging, and AutoEQ rebuild workflow.
