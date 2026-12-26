# AutoEQ Attribution and Licensing Notes

PavlikEQ bundles an offline catalogue of 6,033 headphone equalization profiles in [`app/src/main/assets/autoeq.tsv`](../app/src/main/assets/autoeq.tsv). This document records the exact upstream source, generation method, license boundaries, and known legal uncertainties.

## Upstream Source

- **Project:** [jaakkopasanen/AutoEq](https://github.com/jaakkopasanen/AutoEq) (by Jaakko Pasanen)
- **Pinned commit:** `7ae0f56d53074872b028649617a22bbb4232feb7`
- **Source archive:** `results/hesuvi.zip` (SHA-256: `96cc6df6cad65523c120cfd263f2c42a32eeb8a14a82dbfda25f23699c50c00b`)
- **Index used for model names:** `results/README.md` at the same commit
- **Local generator script:** [`tools/autoeq.py`](../tools/autoeq.py)
- **Bundled license file:** [`app/src/main/assets/AutoEq-LICENSE.txt`](../app/src/main/assets/AutoEq-LICENSE.txt)

## How `autoeq.tsv` Is Derived

`tools/autoeq.py` downloads `results/hesuvi.zip` from the pinned AutoEq commit, verifies its SHA-256 digest, parses each `GraphicEQ` text entry, and samples it with log-frequency interpolation at PavlikEQ's 32 fixed center frequencies (`20 Hz` to `20 kHz`, matching `EqBand.FREQUENCIES_32_HZ`). Gains are stored as integer tenths of a decibel (`round(10 * gain_db)`), one model per line. No raw frequency-response graphs, images, or AutoEq Python source code are bundled in the APK.

## Separation of Licenses

It is important to distinguish between two separate layers:

### 1. AutoEq Software, Target/Result Packaging, and Derived Catalogue Structure

The `jaakkopasanen/AutoEq` repository is distributed under the **MIT License** (`Copyright (c) 2018-2022 Jaakko Pasanen`). The full text is bundled in [`app/src/main/assets/AutoEq-LICENSE.txt`](../app/src/main/assets/AutoEq-LICENSE.txt). This covers the AutoEq software, tooling, and repository contents authored by Jaakko Pasanen.

### 2. Third-Party Headphone Measurement Databases

AutoEq does not originate the underlying headphone frequency-response measurements; it aggregates measurements collected from third-party databases and reviewers. The `results/README.md` index at commit `7ae0f56d53074872b028649617a22bbb4232feb7` lists **23 sources** across the 6,033 recommended entries bundled in `autoeq.tsv`:

| Source (as named in AutoEq) | Entries | Reference in AutoEq `README.md` |
| --- | ---: | --- |
| crinacle | 1,513 | <https://crinacle.com> |
| Innerfidelity | 765 | <https://www.stereophile.com/content/innerfidelity-headphone-measurements> |
| oratory1990 | 733 | <https://www.reddit.com/r/oratory1990/wiki/index/list_of_presets/> |
| Super Review | 579 | Not separately linked in AutoEq `README.md` |
| Rtings | 562 | <https://www.rtings.com/headphones/1-5/graph> |
| ToneDeafMonk | 256 | Not separately linked in AutoEq `README.md` |
| Kuulokenurkka | 196 | Not separately linked in AutoEq `README.md` |
| Hi End Portable | 169 | Not separately linked in AutoEq `README.md` |
| HypetheSonics | 157 | Not separately linked in AutoEq `README.md` |
| Regan Cipher | 153 | Not separately linked in AutoEq `README.md` |
| Jaytiss | 145 | Not separately linked in AutoEq `README.md` |
| Headphone.com Legacy | 135 | Noted as legacy headphone.com measurements in AutoEq `README.md` |
| Filk | 121 | Not separately linked in AutoEq `README.md` |
| Harpo | 105 | Not separately linked in AutoEq `README.md` |
| kr0mka | 93 | Not separately linked in AutoEq `README.md` |
| Fahryst | 86 | Not separately linked in AutoEq `README.md` |
| RikudouGoku | 84 | Not separately linked in AutoEq `README.md` |
| DHRME | 81 | Not separately linked in AutoEq `README.md` |
| Kazi | 49 | Not separately linked in AutoEq `README.md` |
| freeryder05 | 23 | Not separately linked in AutoEq `README.md` |
| Auriculares Argentina | 19 | Not separately linked in AutoEq `README.md` |
| Bakkwatan | 5 | Not separately linked in AutoEq `README.md` |
| Ted's Squig Hoard | 4 | Not separately linked in AutoEq `README.md` |
| **Total** | **6,033** | |

## Legal Uncertainty

- The pinned AutoEq repository includes a single top-level MIT `LICENSE` file and does **not** include separate per-source license files for each of the 23 measurement databases listed above.
- **No claim is made here that each individual third-party measurement source is independently licensed under MIT, Creative Commons, or another open-source license.** Their individual terms of use may differ or may not specify a standard SPDX license.
- What *is* verified:
  - PavlikEQ redistributes only compact, derived 32-band EQ gain adjustments computed from AutoEq's published `results/hesuvi.zip` (not raw measurement CSVs, images, or copyrighted editorial content).
  - The AutoEq MIT copyright and license notice is preserved in the APK (`assets/AutoEq-LICENSE.txt`) and credited in `README.md`.
  - If any measurement author or F-Droid maintainer requests removal or exclusion of specific source entries, `tools/autoeq.py` can filter by source directory name from `results/README.md` and regenerate `autoeq.tsv` deterministically.
