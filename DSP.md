# Audio processing

![Input gain, 32-band EQ, bypassed compressor and limiter](docs/assets/signal-chain.svg)

PavlikEQ sends gain values to Android’s stereo `DynamicsProcessing` effect using `VARIANT_FAVOR_FREQUENCY_RESOLUTION`. Android processes the audio. The app calculates the curve when a setting changes.

## From ten controls to 32 bands

Each slider controls a frequency, gain (±15 dB) and Q. [FilterResponse.kt](app/src/main/java/com/pavlikeq/equalizer/dsp/FilterResponse.kt) evaluates the resulting curve at 32 frequencies between 20 Hz and 20 kHz.

- **Classic** uses raised cosine weights on a logarithmic frequency axis. Bass ramps up from 200 to 100 Hz and treble from 5 to 10 kHz.
- **RBJ** calculates the magnitude response of peaking filters and two shelves at 110 Hz and 8 kHz. The 96 kHz reference rate is only used for the calculation. Playback keeps its original sample rate.

Both modes approximate narrow peaks that fall between adjacent bands. Android expects an upper cutoff for each band, so the app uses the geometric mean of neighboring center frequencies. The last cutoff is 20 kHz.

## Headroom

[EqConfig.response()](app/src/main/java/com/pavlikeq/equalizer/dsp/EqConfig.kt) adds the active curves in decibels. The manual curve includes bass and treble. Disabled curves contribute zero.

```text
gain[i]  = manual[i] + autoEq[i] × strength / 100
peak     = max(gain) + preamp
headroom = max(0, peak) if enabled, otherwise 0
input    = clamp(preamp − headroom, −60, +20)
```

For example, a +5 dB manual boost and a −3 dB headphone correction at the same frequency leave +2 dB. If that is the highest point, a −2 dB preamp already covers it. The app leaves the preamp alone.

When you switch presets, the engine applies cuts before boosts to reduce temporary peaks. Turning off automatic headroom leaves the preamp unchanged and shows a warning under **Sound** if the calculated peak exceeds 0 dB.

## Dynamics

The compressor has one band and is disabled by default. The optional limiter uses a −1 dBFS threshold, a 10:1 ratio, 1 ms attack and 60 ms release. This setting does not guarantee a true-peak ceiling. The app has no oversampling or impulse response convolution stage.
