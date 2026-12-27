![PavlikEQ — Equalizer for Android](docs/assets/banner.svg)

[Download the APK](https://github.com/lengaberk-corp/pavlikeq/releases/latest) · Android 9 or newer · English / Русский · No root required

PavlikEQ lets you tune music from other apps. Pick your headphones from 6,033 offline AutoEQ profiles, then fine-tune the sound with 5 to 32 parametric bands. PavlikEQ fits the combined curve onto 32 bands in Android’s built-in `DynamicsProcessing` effect and restores saved settings per audio output.

![Curve (Orange), Spectrum (Purple), Wave (Pink), and Orbit (Green) displays with matching accent colors](screenshots/visualizers-1.1.0.png)

## First listen

1. Start playback and check the output shown under **PavlikEQ**.
2. Open **AutoEQ**, search for your headphones, preview the curve, and adjust the correction strength.
3. In **Equalizer**, pick a band count (5–32) and drag sliders or the curve directly. Tap a frequency or the gear button to edit filter type, center frequency, and Q. Double-tap a slider to reset its gain.
4. Save setups or export/import backups (`ParametricEQ.txt`, `GraphicEQ.txt`, or full JSON) in **Saved**.
5. In **Settings**, switch between **System / Light / Dark** themes, pick an **Accent Color** (10 presets or custom HEX/HSV), change the language (**English / Русский**), and configure device profiles, per-app rules, headroom, limiter, or background permissions.

If the sound stays the same, check **Settings → Audio sessions**. Some players need [extra session detection](COMPATIBILITY.md) through Shizuku or ADB. Effects can also depend on the phone and audio output.

## Build

Use JDK 21 and Android SDK 34. Set the SDK path in `local.properties` as described in the [development guide](docs/DEVELOPMENT.md).

```sh
./gradlew testDebugUnitTest lintRelease assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

[FAQ](docs/FAQ.md) · [Audio processing](DSP.md) · [Architecture](ARCHITECTURE.md) · [Permissions](SECURITY.md) · [Changes](CHANGELOG.md) · [Contributing](CONTRIBUTING.md)

PavlikEQ is [MIT licensed](LICENSE). Headphone profiles come from [Jaakko Pasanen’s AutoEq](https://github.com/jaakkopasanen/AutoEq) under its [MIT license](app/src/main/assets/AutoEq-LICENSE.txt) ([attribution and licensing notes](docs/AUTOEQ_ATTRIBUTION.md)). Optional session detection uses [Shizuku](https://github.com/RikkaApps/Shizuku).
