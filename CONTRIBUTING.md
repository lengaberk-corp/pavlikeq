# Contributing

For playback problems, include the phone model, Android version, player and audio output. Say whether you used Shizuku or an ADB grant. A [device report](https://github.com/lengaberk-corp/pavlikeq/issues/new?template=device_compatibility.yml) is useful even if everything worked.

For code changes, follow the [build and test guide](docs/DEVELOPMENT.md). Add a JVM test for changes to DSP math, session tracking, routing or saved settings. If a change affects the default curve, describe the audible difference and include a before-and-after example. Prefer public Android APIs.

In your pull request, list the checks you ran and any devices you tried. Keep signing keys, local SDK paths and personal logs out of commits.

Please follow the [code of conduct](CODE_OF_CONDUCT.md) and [report security issues privately](SECURITY.md).
