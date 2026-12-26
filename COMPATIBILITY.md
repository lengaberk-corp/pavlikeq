# Device and player compatibility

PavlikEQ requires Android 9 (API 28) or newer. It uses Android’s `DynamicsProcessing` effect. The phone, player and output route all affect whether the EQ is audible.

## If you hear no change

1. Start a track, select **Bass boost** and toggle the power button. Check that the output under the app name matches what you are listening to.
2. Open **Sound → Audio sessions**. PavlikEQ listens for player broadcasts by default. If no session is available, it tries the global mix (session 0), which some devices ignore.
3. If the player is missing, start [Shizuku](https://shizuku.rikka.app/) and tap **Connect Shizuku**. You can also grant `DUMP` from a computer with ADB.

```sh
adb shell pm grant com.pavlikeq.equalizer android.permission.DUMP
```

Both methods let the app look up session IDs in AudioFlinger. To remove the ADB grant, run `adb shell pm revoke com.pavlikeq.equalizer android.permission.DUMP`.

Direct or offloaded playback may bypass effects even when the session appears. If the player has an audio offload setting, try turning it off and restarting playback.

## Which settings load?

On Android 13 and newer, PavlikEQ asks Android for the active media output. On Android 9 through 12L, or when Android returns no route, it picks the first available category in this order.

1. Bluetooth
2. USB
3. Wired headphones
4. Other outputs
5. Built-in speaker

If several devices are connected, the fallback can pick the wrong one. Disconnect unused outputs and check the name again. Wired headphones share a profile. Bluetooth and USB profiles use the device name, so two devices with the same name can share settings.

## Device reports

Hardware coverage is still limited. [Report a device](https://github.com/lengaberk-corp/pavlikeq/issues/new?template=device_compatibility.yml) with the model, Android version, player, output and session detection method. It helps to know whether the sound changes after pausing, switching outputs or locking the phone.
