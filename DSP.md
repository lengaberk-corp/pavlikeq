# Audio processing

![Input gain, 32-band EQ, bypassed compressor and limiter](docs/assets/signal-chain.svg)

PavlikEQ sends gain values to Android’s stereo `DynamicsProcessing` effect. Android processes the audio; the app calculates and fits the curve whenever settings change.

## From 5–32 controls to 32 bands

Each slider controls a filter type, center frequency, gain (±15 dB), and Q (`EqConfig` v3). You can select 5, 8, 10, 12, 16, 20, or 32 bands, plus bipolar bass/treble shelves, stereo balance, and optional independent L/R EQ. [FilterResponse.kt](app/src/main/java/com/pavlikeq/equalizer/dsp/FilterResponse.kt) and [CurveFitter.kt](app/src/main/java/com/pavlikeq/equalizer/dsp/CurveFitter.kt) map the combined curve to Android's 32 bands between 20 Hz and 20 kHz.

- **Classic** uses raised cosine weights on a logarithmic frequency axis.
- **RBJ** evaluates analytical biquad responses (peaking, low/high shelf, low/high pass, notch, band pass) using the active output sample rate when known.
- **Weighted least squares** sums analytical stages before clamping combined stopbands and fits them onto the 32-band `DynamicsProcessing` magnitude grid.

Narrow peaks between adjacent bands remain subject to Android's fixed 32-band magnitude grid.

## Headroom

[EqConfig.response()](app/src/main/java/com/pavlikeq/equalizer/dsp/EqConfig.kt) adds active curves in decibels and accounts for positive limiter/compressor post-gain settings:

```text
gain[i]  = manual[i] + autoEq[i] × strength / 100
peak     = max(gain) + preamp + extraPostGain
headroom = max(0, peak) if enabled, otherwise 0
input    = clamp(preamp − headroom, −60, +20)
```

When you switch presets, the engine applies cuts before boosts to reduce temporary peaks. Turning off automatic headroom leaves the preamp unchanged and shows a warning under **Settings** if the peak exceeds 0 dB.

## Dynamics and latency

Both the peak limiter and multi-band compressor (MBC) are configurable and allocated lazily when enabled. The limiter is sample-domain only (no true-peak oversampling API in Android `DynamicsProcessing`). Latency mode switches between `VARIANT_FAVOR_FREQUENCY_RESOLUTION` and `VARIANT_FAVOR_TIME_RESOLUTION` (with automatic fallback if rejected by the device HAL).
