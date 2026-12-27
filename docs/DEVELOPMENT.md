# Development

Use JDK 21, Android SDK Platform 34 and Build-Tools 34.0.0. Set `JAVA_HOME` to the JDK and create `local.properties` at the repository root with your SDK path.

```properties
sdk.dir=/path/to/Android/Sdk
```

## Build and test

```sh
./gradlew testDebugUnitTest lintRelease assembleDebug assembleRelease
```

[CI](../.github/workflows/android-ci.yml) runs the same checks. Open `app/build/reports/tests/testDebugUnitTest/index.html` for the local test report or `app/build/reports/lint-results-release.html` for lint findings.

Debug and Performance share the local debug key and the `com.pavlikeq.equalizer.debug` package. Both install alongside the signed release. Installing either local variant replaces the other and retains its settings.

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -s DynamicsProcessingEng EqualizerService AudioSessionTracker ShizukuDumpService
```

If a player is missing, run `adb shell dumpsys media.audio_flinger` while it plays. Remove package names, UIDs and device identifiers before sharing any output. Add a minimal example to `DumpParserTest` when fixing a new format.

## UI performance on a device

Performance uses the release build settings with debugging disabled. For a repeatable warm-code measurement, install it and ask ART to compile the package before opening it.

```sh
./gradlew :app:installPerformance
adb shell cmd package compile -m speed -f com.pavlikeq.equalizer.debug
adb shell am start -n com.pavlikeq.equalizer.debug/com.pavlikeq.equalizer.ui.MainActivity
```

For automated swipes, use `:app:installBenchmark` instead. It has a separate `.benchmark` package and its own profiles. See [measure_swipe.py](../tools/benchmarks/measure_swipe.py) for the commands. Test one build at a time to avoid competing audio services. Compare the same gesture, screen mode, band count and ART compilation state. SurfaceFlinger reports when frames appeared on the display. At 90 Hz, a gap around 22 ms indicates a missed refresh during continuous motion. A stationary control or a slider at its limit can also stop generating frames.

## Sign a release

Increment `versionCode` and update `versionName` in [app/build.gradle.kts](../app/build.gradle.kts) before building an update. The release task produces an unsigned APK. Use the original signing key for updates and keep it outside the checkout. With Build-Tools on your path and `KEYSTORE` pointing to the private keystore, run these commands from the repository root.

```sh
apksigner sign --ks "$KEYSTORE" --ks-key-alias pavlikeq \
  --out PavlikEQ.apk app/build/outputs/apk/release/app-release-unsigned.apk
apksigner verify --verbose --print-certs PavlikEQ.apk
zipalign -c 4 PavlikEQ.apk
sha256sum PavlikEQ.apk > PavlikEQ.apk.sha256
```

Compare the signing certificate fingerprint with the previous release before publishing the APK and its checksum.

## Rebuild the headphone catalogue

Run `python3 tools/autoeq.py` with Python 3.10 or later and internet access. The [script](../tools/autoeq.py) downloads a pinned AutoEq archive, verifies its SHA-256 digest and samples each curve at the 32 frequencies in `EqBand`. It checks for 6,033 unique models and rewrites `autoeq.tsv` and `AutoEq-LICENSE.txt` under `app/src/main/assets`.
