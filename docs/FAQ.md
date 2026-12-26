# Frequently asked questions

## Can I use the EQ offline?

Yes. The APK includes the [AutoEq catalogue](../app/src/main/assets/autoeq.tsv). Select a model in **AutoEQ** and adjust the strength. At 50%, a +4 dB correction becomes +2 dB. Your manual settings still apply.

## Why did the music get quieter?

A boost can push the signal above full scale. **Звук → Авто-headroom** reduces the input level to compensate. For example, if the highest point on the curve is +6 dB and the preamp is already at −4 dB, the app takes off another 2 dB. The [signal chain](../DSP.md) explains how the limiter fits in.

## What does the RBJ switch do?

It changes the shape of the manual EQ curve, especially around narrow peaks and the bass and treble shelves. Toggle **Аналитическая кривая RBJ** under **Звук** and compare the two curves in **АЧХ**.

## Why does the app ask for microphone access?

Android requires the audio recording permission for live visualization of the output mix. You can decline and still use the EQ. Some protected streams return a flat display even with permission. Check the sound by switching the EQ off and on.

## Do I need root or Shizuku?

No. Try playing music first. If you hear no difference, follow the [player detection steps](../COMPATIBILITY.md).

## Can I reuse a setup on another output?

Save the current settings in **Конфиги**, switch outputs, then tap **Применить** on the saved setup. The copy includes the AutoEQ curve. You can keep editing it without changing the saved setup until you choose **Перезаписать**.
