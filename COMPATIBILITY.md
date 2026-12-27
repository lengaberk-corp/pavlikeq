# Device and player compatibility

PavlikEQ requires Android 9 (API 28) or newer. It uses Android’s `DynamicsProcessing` effect. The phone, player, and output route all affect whether the EQ is audible.

## If you hear no change

1. Start a track, select **Bass boost**, and toggle the power button. Check that the output under the app name matches what you are listening to.
2. Open **Settings → Audio sessions**. PavlikEQ listens for player broadcasts by default. If no session is available, it tries the global mix (session 0), which some devices ignore.
3. If the player is missing, start [Shizuku](https://shizuku.rikka.app/) and tap **Connect Shizuku**. You can also grant `DUMP` from a computer with ADB:

```sh
adb shell pm grant com.pavlikeq.equalizer android.permission.DUMP
```

Both methods let the app look up session IDs in AudioFlinger. To remove the ADB grant, run `adb shell pm revoke com.pavlikeq.equalizer android.permission.DUMP`.

Direct, offloaded, or MMAP playback may bypass effects even when the session appears. If the player has an audio offload setting, try turning it off and restarting playback.

## Device profiles and per-app rules

On Android 13 and newer, PavlikEQ queries the active media output. On Android 9 through 12L, or when Android returns no route, it falls back through Bluetooth, USB, wired headphones, other outputs, and the built-in speaker.

- You can assign custom aliases to wired outputs in **Settings → Device profiles**.
- Optional `BLUETOOTH_CONNECT` permission (API 31+, opt-in) enables additional Bluetooth/USB disambiguation when multiple devices share a name.
- **Per-app rules** control allow/bypass behavior for discovered players where session IDs are exposed (note that global session 0 affects the shared mix).

## Background reliability

Some OEM skins aggressively stop foreground audio services. Open **Settings → Background & permissions** to configure battery optimization exemption, notification permission, and OEM launch settings.

## Device reports

Hardware coverage is still limited. [Report a device](https://github.com/lengaberk-corp/pavlikeq/issues/new?template=device_compatibility.yml) with the model, Android version, player, output, session detection method, and anonymized report from **Settings → Diagnostics**.
