# How PavlikEQ applies a profile

![Player sessions and output settings feed the foreground service, which updates DynamicsProcessing](docs/assets/architecture.svg)

The app has one Android module. [EqualizerService](app/src/main/java/com/pavlikeq/equalizer/service/EqualizerService.kt) runs in the foreground and tracks two things independently. A change of player determines which sessions get an effect. A change of output determines which settings to use.

## Finding sessions

`AudioSessionReceiver` forwards open and close broadcasts. `AudioPlaybackCallback` wakes the tracker when playback changes. With permission, the tracker can also read `dumpsys media.audio_flinger`. It tries the Shizuku user service first, then the legacy Shizuku process API, then direct execution with `DUMP`.

[DumpParser](app/src/main/java/com/pavlikeq/equalizer/interception/DumpParser.kt) ignores recording threads. It distinguishes active playback from sessions that still exist but are paused. [SessionRegistry](app/src/main/java/com/pavlikeq/equalizer/interception/SessionRegistry.kt) combines these observations with broadcasts. A session discovered through dumps must be missing from three consecutive successful polls for at least six seconds before removal. This keeps short buffering pauses from switching the EQ to the global mix.

[DynamicsProcessingEngine](app/src/main/java/com/pavlikeq/equalizer/dsp/DynamicsProcessingEngine.kt) attaches one effect per player session. When there are no player IDs, it falls back to session 0. Switching between these modes avoids applying EQ twice. If Android revokes control, the engine retries after 0.5, 1, 2, 4 and 8 seconds, then waits a minute before allowing another round.

## Changing outputs or settings

[AudioRouteResolver](app/src/main/java/com/pavlikeq/equalizer/routing/AudioRouteResolver.kt) converts the [current output](COMPATIBILITY.md) into a profile key. [ConfigStore](app/src/main/java/com/pavlikeq/equalizer/data/ConfigStore.kt) stores JSON under `device/<profileKey>`. It migrates the old `current` setting to the first output only. Each saved setup includes the AutoEQ gains so the service can restore it while the catalogue loads.

Moving a slider updates the in-memory configuration immediately. The service leaves 20 ms between [effect updates](DSP.md) and takes the newest value from `StateFlow`. The store waits 120 ms for edits to settle before writing to preferences on a background thread.
