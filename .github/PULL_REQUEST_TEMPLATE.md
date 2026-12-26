## Summary

<!-- Briefly describe what this PR changes and why. -->

## Type of Change

- [ ] Bug fix
- [ ] New feature / enhancement
- [ ] DSP / audio math change (please describe parity impact)
- [ ] Session tracking / Shizuku / routing
- [ ] Documentation / CI / repository hygiene

## Verification

- [ ] Ran `./gradlew testDebugUnitTest` (attach summary or note failures)
- [ ] Ran `./gradlew assembleDebug`
- [ ] No secrets, keystores, tokens, or `local.properties` committed
- [ ] Updated relevant docs if behavior or architecture changed

### Hardware Testing Status

<!-- Be explicit and honest: list exact device(s), Android/OEM version, and audio route — or state clearly that only JVM unit tests were run. -->

- **Tested on hardware:** Yes / No (JVM unit tests only)
- **Device & Android version:**
- **Audio route & player:**
- **Session discovery mode:** Broadcasts / Shizuku / Direct `DUMP` / Session `0`

## Checklist

- [ ] Default `CLASSIC` response curve parity is preserved (or rationale and tests are included)
- [ ] New DSP, parser, session, routing, or config migration logic includes JVM unit tests under `app/src/test/`
- [ ] Avoided introducing new hidden/private Android API reflection
