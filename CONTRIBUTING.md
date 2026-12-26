# Contributing

Thank you for helping improve PavlikEQ. Contributions of code, bug reports, documentation, and real-hardware compatibility tests are all welcome.

By participating in this project, you agree to follow our [Code of Conduct](CODE_OF_CONDUCT.md).

## Development Setup

See [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) for full environment setup, SDK configuration, debugging commands, and how to rebuild the bundled AutoEQ catalogue.

Quick summary:
- JDK 21 (`JAVA_HOME` configured).
- Android SDK Platform 34 and Build-Tools installed.
- Set `sdk.dir` in your local `local.properties` (**never commit it**).

## Build & Test Commands

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew assembleRelease
```

## Guidelines

1. **Preserve DSP sound parity:** Do not silently alter the default `CLASSIC` curve or AutoEQ projection without tests and objective listening rationale.
2. **Test your changes:** New DSP math, parser rules, session tracking logic, routing rules, and config migrations must include JVM unit tests under `app/src/test/`.
3. **Prefer public Android APIs:** Avoid adding new private or hidden API reflection.
4. **No secrets or local paths:** Never commit signing keystores, tokens, personal data, or hardcoded machine paths in `gradle.properties`, source files, or `local.properties`.
5. **Document hardware verification honestly:** Use the [Pull Request template](.github/PULL_REQUEST_TEMPLATE.md) and list the exact Android version, device model, and audio route tested — or explicitly note if only JVM unit tests were run.
6. **Device testing reports:** If you are testing PavlikEQ on physical hardware, please submit results using the [Device compatibility report](.github/ISSUE_TEMPLATE/device_compatibility.yml) template.
