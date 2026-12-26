![PavlikEQ — Equalizer for Android](docs/assets/banner.svg)

[Download the APK](https://github.com/lengaberk-corp/pavlikeq/releases/latest) · Android 9 or newer · English interface · No root required

PavlikEQ lets you tune music from other apps. Pick your headphones from 6,033 offline AutoEQ profiles, then fine-tune the sound with ten sliders. PavlikEQ maps the combined curve to 32 bands in Android’s built-in equalizer. When you switch back to the phone speaker, PavlikEQ restores its settings.

![The same EQ settings with the spectrum, waveform and orbit displays](screenshots/visualizers.png)

[Watch the visualizers](docs/assets/visualizers-demo.gif) · [Full recording](screenshots/visualizers.mp4)

## First listen

1. Start playback and check the output shown under **PavlikEQ**.
2. Open **AutoEQ**, search for your headphones and adjust the correction strength.
3. In **Equalizer**, drag a slider to change its gain. Tap the frequency below the sliders to adjust the center frequency and Q. Double-tap a slider to reset its gain.
4. Save a setup in **Saved** to recall it later. **Sound** shows how much the app lowered the input level to leave room for boosts.

If the sound stays the same, check **Sound → Audio sessions**. Some players need [extra session detection](COMPATIBILITY.md) through Shizuku or ADB. Effects can also depend on the phone and audio output.

## Build

Use JDK 21 and Android SDK 34. Set the SDK path in `local.properties` as described in the [development guide](docs/DEVELOPMENT.md).

```sh
./gradlew testDebugUnitTest lintRelease assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

[FAQ](docs/FAQ.md) · [Audio processing](DSP.md) · [Architecture](ARCHITECTURE.md) · [Permissions](SECURITY.md) · [Changes](CHANGELOG.md) · [Contributing](CONTRIBUTING.md)

PavlikEQ is [MIT licensed](LICENSE). Headphone profiles come from [Jaakko Pasanen’s AutoEq](https://github.com/jaakkopasanen/AutoEq) under its [MIT license](app/src/main/assets/AutoEq-LICENSE.txt) ([attribution and licensing notes](docs/AUTOEQ_ATTRIBUTION.md)). Optional session detection uses [Shizuku](https://github.com/RikkaApps/Shizuku).
