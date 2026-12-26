# DSP Design & P2 Roadmap

## Current Signal Chain (`DynamicsProcessing`)

PavlikEQ configures Android's `DynamicsProcessing` with `VARIANT_FAVOR_FREQUENCY_RESOLUTION` and 2 stereo channels:

<div align="center">
  <img src="docs/assets/signal-chain.svg" alt="PavlikEQ DynamicsProcessing signal chain" width="100%" />
</div>

## Unified Headroom & Clipping Protection

All gain components are summed in decibels across the 32 fixed center frequencies:

```text
G_total[i] = G_manual[i] + G_tone[i] + G_autoEq[i] * (strength / 100)
peakDb     = max(G_total[0..31])
combined   = peakDb + preamp
headroomDb = autoHeadroom ? max(0, combined) : 0
inputDb    = clamp(preamp - headroomDb, -60, +20)
```

Properties:
- Prevents double compensation between AutoEQ and manual EQ.
- Covers Bass (+12 dB), Treble (+12 dB), overlapping manual bands, AutoEQ positive/negative curves, and positive Preamp (+10 dB).
- Predictable negative Preamp: if negative Preamp already covers `peakDb`, `headroomDb = 0` so no unnecessary extra attenuation is applied.
- When `autoHeadroom` is disabled, `inputDb = preamp` and the UI displays a clipping warning whenever `combined > 0 dB`.
- During in-place updates, `inputDb` reductions and negative band deltas are sent **before** boosts to avoid transient clipping during preset switches.

## Target Response Projection (`CLASSIC` vs `RBJ_COOKBOOK`)

> **Important:** Both modes project a target magnitude curve onto the 32 fixed bands of Android's `DynamicsProcessing` pre-EQ stage. Neither mode runs real per-sample IIR biquad filters.

### `CLASSIC` (default)
- Preserves exact subjective sound parity with earlier PavlikEQ versions.
- Raised-cosine weighting per control band on `log2(f)` with linear fallback for narrow peaks falling between bins.
- Log-linear Bass (`200 Hz → 100 Hz`) and Treble (`5 kHz → 10 kHz`) ramps.

### `RBJ_COOKBOOK` (opt-in)
- Evaluates analytical second-order biquad magnitude responses `|H(e^{jω})|` from the RBJ Audio EQ Cookbook at reference sample rate `96 kHz` (reducing bilinear frequency cramping near `10–20 kHz`).
- Maps Bass to a Butterworth Low Shelf (`fc = 110 Hz, Q = 0.707`) and Treble to a Butterworth High Shelf (`fc = 8 kHz, Q = 0.707`).
- Uses narrow-peak redistribution when a high-Q peaking filter falls strictly between two of the 32 discrete bins (preserving >55% of target energy instead of dropping it).

---

## P2 DSP Feature Research & Feasibility

Because PavlikEQ is a **system-wide equalizer** operating through `AudioEffect`/`DynamicsProcessing`, any feature requiring raw PCM sample access cannot run inside the app process without a different interception model (e.g., internal player engine, `AudioPlaybackCapture` with latency/DRM limits, root/Magisk/AudioFlinger plugin, or LSPosed).

| Feature | Feasible on `DynamicsProcessing`? | CPU / Latency Impact | Recommendation & Notes |
| --- | --- | --- | --- |
| **Compressor (single-band / multiband)** | **Yes** — MBC stage is already allocated (`mbcInUse = true`, currently 1 wideband band). | Very low (runs inside HAL/AudioFlinger native DSP, no extra latency). | Expand UI/config for existing `CompressorConfig` (threshold, ratio, knee, attack, release, makeup). Optionally allow 3–5 MBC bands once validated on devices. |
| **Dynamic EQ** | **Partially** (approximable via MBC bands, not true per-band sidechain dynamic bell). | Low if using MBC; medium-high in custom DSP. | True Dynamic EQ requires per-sample sidechain envelope detectors + time-varying biquads. Expose MBC as a safe starting point; keep true Dynamic EQ in the future custom-DSP plan. |
| **True Peak Limiter (oversampling)** | **No** — Android `Limiter` is sample-peak only, no oversampling (4x/8x FIR). | High in custom DSP (4x oversampling + lookahead adds 1–5 ms latency + measurable CPU). | Keep `DynamicsProcessing.Limiter` with `-1.0 dBFS` threshold and auto-headroom as the zero-latency baseline. True-peak limiting belongs in a future C++/Rust DSP engine. |
| **FIR Convolver** | **No** — no impulse-response convolution stage exists in `DynamicsProcessing`. | Medium-high (partitioned FFT convolution; ~1–15% of one core depending on tap count and block size). | Requires custom native DSP (C++/Rust with FFTW/PFFFT/KissFFT + Oboe/AudioTrack) or root-level AudioFlinger effect library (e.g., JamesDSP/Viper4Android architecture). |
| **Headphone Impulse Responses (IR)** | **No** — depends on FIR Convolver above. | Same as FIR Convolver. | Do not attempt via `AudioPlaybackCapture` (blocked by DRM, adds high latency, does not replace original stream). |
| **Extended AutoEQ Filters (Parametric EQ import)** | **Yes (as 32-band projection)** | Negligible (computed once on config change). | Parse AutoEQ `ParametricEQ.txt` (`LS`/`PK`/`HS` filters with `Fc`, `Gain`, `Q`) and evaluate directly through `RbjFilterMath` onto 32 `DynamicsProcessing` bands. Zero custom DSP required. |

### Proposed Plan If a Custom Native DSP Is Ever Introduced
1. Create an optional `:dsp-native` module (C++ or Rust via NDK/JNI) with SIMD-accelerated biquads, partitioned FFT convolver, and 4x oversampled true-peak limiter.
2. Provide it strictly for **in-app playback** or an **opt-in root/system effect module** — never break or replace the non-root `DynamicsProcessing` default path.
3. Gate behind automated null/THD+N/impulse-response tests and on-device CPU/battery benchmarks before shipping.
