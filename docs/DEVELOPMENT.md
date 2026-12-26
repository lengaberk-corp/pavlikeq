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

The debug APK and the signed release use the same application ID with different keys. Use a separate device or emulator for development if you want to keep your release settings.

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -s DynamicsProcessingEng EqualizerService AudioSessionTracker ShizukuDumpService
```

If a player is missing, run `adb shell dumpsys media.audio_flinger` while it plays. Remove package names, UIDs and device identifiers before sharing any output. Add a minimal example to `DumpParserTest` when fixing a new format.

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
