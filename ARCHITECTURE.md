# How PavlikEQ applies a profile

![Player sessions and output settings feed the foreground service, which updates DynamicsProcessing](docs/assets/architecture.svg)

The app has one Android module. [EqualizerService](app/src/main/java/com/pavlikeq/equalizer/service/EqualizerService.kt) runs in the foreground and tracks audio sessions and output routes independently. A change of player determines which sessions get an effect; a change of output (and resolved sample rate) determines which profile and curve fit to apply.

## Finding sessions

`AudioSessionReceiver` forwards open and close broadcasts, and `AudioPlaybackCallback` wakes the tracker on media/game playback changes. With permission, the tracker reads `dumpsys media.audio_flinger` via the Shizuku user service (`DumpIpc` with in-process parsing and strict payload/timeout caps), the legacy Shizuku process API, or direct `DUMP` execution.

[DumpParser](app/src/main/java/com/pavlikeq/equalizer/interception/DumpParser.kt) ignores recording/spatializer/MMAP capture threads and tracks playback usage and bypass-risk flags (`OFFLOAD`/`DIRECT`/`MMAP`). [SessionPolicy](app/src/main/java/com/pavlikeq/equalizer/interception/SessionPolicy.kt) applies per-app rules and keeps session `0` attached when only bypass-flagged sessions exist.

[DynamicsProcessingBackend](app/src/main/java/com/pavlikeq/equalizer/dsp/DynamicsProcessingBackend.kt) and [DynamicsProcessingEngine](app/src/main/java/com/pavlikeq/equalizer/dsp/DynamicsProcessingEngine.kt) manage one effect per player session or fall back to session `0`. If another app steals control, [DspRecoveryPolicy](app/src/main/java/com/pavlikeq/equalizer/dsp/DspRecoveryPolicy.kt) applies exponential backoff (`0.5 → 1 → 2 → 4 → 8 s`) and keeps the backoff until a `10 s` stability window completes to prevent recreation storms.

## Changing outputs or settings

[AudioRouteResolver](app/src/main/java/com/pavlikeq/equalizer/routing/AudioRouteResolver.kt) and [DeviceProfileManager](app/src/main/java/com/pavlikeq/equalizer/routing/DeviceProfileModels.kt) map the active output to a stable profile key. [ConfigStore](app/src/main/java/com/pavlikeq/equalizer/data/ConfigStore.kt) stores `EqConfig` v3 JSON (lossless migration from v1/v2) under `device/<profileKey>` and persists atomically through a coalescing single-threaded write queue.

Interactive gestures use transient preview state (`BandDrag`) so the UI remains responsive while coalescing live DSP updates (`33 ms` intervals + exact commit on release). [PavlikEqTileService](app/src/main/java/com/pavlikeq/equalizer/service/PavlikEqTileService.kt) reflects the live state in Quick Settings without polling.
