# Development Guide

This guide covers setting up a local build environment, running tests, debugging session interception on a device, and regenerating the bundled AutoEQ catalogue.

## Prerequisites

- **JDK 21** — `app/build.gradle.kts` targets `JavaVersion.VERSION_21` and `jvmTarget = "21"`. Make sure `JAVA_HOME` points to JDK 21.
- **Android SDK** — Platform `android-34` and corresponding Build-Tools (`compileSdk = 34`, `targetSdk = 34`, `minSdk = 28`).
- **Gradle Wrapper** — included (`./gradlew`, Gradle `8.7`, Android Gradle Plugin `8.4.1`, Kotlin `1.9.24`). Do not install a separate system Gradle version unless needed.
- **Python 3** (optional) — only required to rebuild `app/src/main/assets/autoeq.tsv`.

## Local Configuration

Create `local.properties` in the repository root pointing to your Android SDK:

```properties
sdk.dir=/path/to/Android/Sdk
```

Never commit `local.properties`, signing keystores (`*.jks`, `*.keystore`), or `keystore.properties`. All of these patterns are listed in `.gitignore`.

## Common Commands

```bash
# Run all 59 JVM unit tests (10 test suites)
./gradlew testDebugUnitTest --stacktrace

# Build debug APK
./gradlew assembleDebug

# Build unsigned release APK
./gradlew assembleRelease

# Clean build outputs
./gradlew clean
```

HTML test reports are generated at `app/build/reports/tests/testDebugUnitTest/index.html`.

## Test Suites Overview

| Test File | `@Test` Count | Focus |
| --- | ---: | --- |
| `DeviceRoutingAndMigrationTest.kt` | 4 | `AudioRouteResolver` active-route priority & `DeviceProfileState` v1 → v2 migration |
| `EqConfigTest.kt` | 5 | Preset application, AutoEQ strength, immutable config edits |
| `FilterResponseTest.kt` | 7 | `CLASSIC` vs `RBJ_COOKBOOK` projection & narrow-peak preservation |
| `HeadroomAndConfigTest.kt` | 10 | Unified headroom math, clipping bounds, `ConfigCodec` JSON round-trip |
| `PlaybackAnalyzerTest.kt` | 7 | FFT magnitude binning, waveform trigger, visualizer ballistics |
| `dsp/DspRecoveryPolicyTest.kt` | 2 | Exponential backoff, exhaustion, and cooldown reset |
| `interception/DumpParserTest.kt` | 8 | Android 11–14 table/key-value `dumpsys media.audio_flinger` parsing |
| `interception/SessionRegistryTest.kt` | 6 | Broadcast lifetime & dump session hysteresis (3 misses + 6 s TTL) |
| `ui/EqBandTest.kt` | 4 | Frequency formatting, band creation, clamping |
| `ui/PowerampControlsTest.kt` | 6 | Band control bounds and helper assertions |

## Debugging on a Physical Device

```bash
# Install the debug APK
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Optional: grant protected DUMP permission without Shizuku
adb shell pm grant com.pavlikeq.equalizer android.permission.DUMP

# Inspect live DSP, service, and session tracker logs
adb logcat -s DynamicsProcessingEng EqualizerService AudioSessionTracker ShizukuDumpService
```

To inspect what `DumpParser` receives from your device's `AudioFlinger`:

```bash
adb shell dumpsys media.audio_flinger > audio_flinger.txt
```

Review and anonymize any personal app names or UIDs before attaching excerpts to an issue.

## Rebuilding the Offline AutoEQ Catalogue

`tools/autoeq.py` downloads a pinned revision of [jaakkopasanen/AutoEq](https://github.com/jaakkopasanen/AutoEq), verifies its SHA-256 digest, samples all 6,033 recommended GraphicEQ curves at `EqBand.FREQUENCIES_32_HZ`, and writes `app/src/main/assets/autoeq.tsv` alongside `AutoEq-LICENSE.txt`:

```bash
python3 tools/autoeq.py
```

The script requires internet access and uses only the Python standard library. Verify the exact row count (`6033`) and run `./gradlew testDebugUnitTest` afterward.

## Continuous Integration

`.github/workflows/android-ci.yml` runs on pushes and pull requests to `main` and `master`:

1. Sets up JDK 21 (Temurin) and Gradle caching.
2. Runs `./gradlew testDebugUnitTest --stacktrace`.
3. Builds `./gradlew assembleDebug --stacktrace` and `./gradlew assembleRelease --stacktrace`.
4. Uploads `app/build/reports/tests/testDebugUnitTest/` as the `unit-test-reports` artifact.
