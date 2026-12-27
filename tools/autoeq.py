"""Rebuild offline AutoEQ catalogues (legacy v1 TSV and metadata-rich v2 TSV + manifest).

Preserves backward compatibility with legacy `autoeq.tsv` while emitting the versioned
`autoeq_v2.tsv` (127-band GraphicEQ curves, brand, model, source, rig, form factor,
explicit peak gain, derived recommended preamp, alternate-source flags, optional
ParametricEQ filters) and `autoeq_v2_manifest.json` (pinned commit, SHA-256 digests,
counts, duplicates, and per-source licensing/attribution metadata).
"""
from __future__ import annotations

import argparse
from bisect import bisect_left
from collections import Counter, defaultdict
from datetime import datetime, timezone
from hashlib import sha256
from io import BytesIO
import json
from math import isfinite, log
from pathlib import Path
import re
import sys
import unicodedata
from urllib.parse import unquote
from urllib.request import urlopen
from zipfile import ZipFile

REVISION = "7ae0f56d53074872b028649617a22bbb4232feb7"
BASE = f"https://raw.githubusercontent.com/jaakkopasanen/AutoEq/{REVISION}/"
ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets"
SOURCES_REGISTRY = Path(__file__).resolve().parent / "autoeq_sources.json"

ARTIFACT_SPECS = {
    "hesuvi.zip": (
        "results/hesuvi.zip",
        "96cc6df6cad65523c120cfd263f2c42a32eeb8a14a82dbfda25f23699c50c00b",
    ),
    "results_README.md": (
        "results/README.md",
        "3efd4a0876bc9422eea633970ca08cfd3eb222c5f7d85ca1706826b593455ffd",
    ),
    "results_INDEX.md": (
        "results/INDEX.md",
        "d19e2f0369111975309d0a776642f5151b2c3ede4642a1cd80c7b1ed19dcb3c6",
    ),
    "LICENSE": (
        "LICENSE",
        "a6e96e96a51b5bd7df0b926c325f7cef267064bc4b3c013a61a7565521a6a77a",
    ),
}

# EqBand.FREQUENCIES_32_HZ, in the same order as the DSP.
CENTRES = (
    20, 25, 31.5, 40, 50, 63, 80, 100, 125, 160, 200, 250, 315, 400,
    500, 630, 800, 1000, 1250, 1600, 2000, 2500, 3150, 4000, 5000,
    6300, 8000, 10000, 12500, 16000, 18000, 20000,
)

CATALOG_V2_SCHEMA = 2
EXPECTED_RECOMMENDED_COUNT = 6033
MIN_VALID_FREQ_HZ = 10.0
MAX_VALID_FREQ_HZ = 25000.0
MIN_VALID_GAIN_DB = -60.0
MAX_VALID_GAIN_DB = 60.0

_README_ENTRY_RE = re.compile(r"^- \[(.*)\]\(\./(.*)\)$")
_INDEX_ENTRY_RE = re.compile(r"^- \[(.*)\]\(\./(.*)\)\s+by\s+(.+)$")
_INVISIBLE_CHARS = {"\u200b", "\u200c", "\u200d", "\ufeff"}
_EXTRA_FOLDS = str.maketrans({
    "ø": "o", "Ø": "o",
    "ł": "l", "Ł": "l",
    "đ": "d", "Đ": "d",
    "ß": "ss", "ẞ": "ss",
    "æ": "ae", "Æ": "ae",
    "œ": "oe", "Œ": "oe",
})


def fold_search_key(text: str) -> str:
    cleaned = "".join(ch for ch in text if ch not in _INVISIBLE_CHARS).translate(_EXTRA_FOLDS)
    decomposed = unicodedata.normalize("NFD", cleaned)
    stripped = "".join(ch for ch in decomposed if unicodedata.category(ch) != "Mn")
    return "".join(ch for ch in stripped.casefold() if ch.isalnum() or ch == "+")


def sample(points: list[tuple[float, float]], hz: float) -> float:
    i = bisect_left(points, (hz,))
    if i == 0 or i == len(points):
        return points[0 if i == 0 else -1][1]
    lo, a = points[i - 1]
    hi, b = points[i]
    if hi <= lo or lo <= 0:
        raise ValueError(f"Invalid frequency bracket: ({lo}, {hi})")
    return a + (b - a) * log(hz / lo) / log(hi / lo)


def parse_graphic_eq(raw_text: str) -> list[tuple[float, float]]:
    if not raw_text.startswith("GraphicEQ:"):
        raise ValueError("Missing 'GraphicEQ:' prefix")
    body = raw_text.removeprefix("GraphicEQ:").strip("; \r\n")
    if not body:
        raise ValueError("Empty GraphicEQ payload")
    points: list[tuple[float, float]] = []
    prev_freq = -1.0
    for token in body.split(";"):
        parts = token.strip().split()
        if len(parts) != 2:
            raise ValueError(f"Malformed GraphicEQ pair: {token!r}")
        freq = float(parts[0])
        gain = float(parts[1])
        if not (isfinite(freq) and isfinite(gain)):
            raise ValueError(f"Non-finite GraphicEQ value: {token!r}")
        if not (MIN_VALID_FREQ_HZ <= freq <= MAX_VALID_FREQ_HZ):
            raise ValueError(f"Frequency out of range ({freq} Hz)")
        if not (MIN_VALID_GAIN_DB <= gain <= MAX_VALID_GAIN_DB):
            raise ValueError(f"Gain out of range ({gain} dB)")
        if freq <= prev_freq:
            raise ValueError(f"Non-ascending or duplicate frequency: {freq} <= {prev_freq}")
        prev_freq = freq
        points.append((freq, gain))
    return points


def normalize_form_factor(rig: str) -> str:
    low = rig.lower()
    if "in-ear" in low:
        return "in-ear"
    if "over-ear" in low:
        return "over-ear"
    if "on-ear" in low:
        return "on-ear"
    if "earbud" in low:
        return "earbud"
    return "unknown"


def stable_profile_id(source: str, rig: str, name: str) -> str:
    digest = sha256(f"{source}|{rig}|{name}".encode("utf-8")).hexdigest()
    return f"aeq2_{digest[:12]}"


def parse_readme_entries(readme_text: str) -> list[dict]:
    entries = []
    for line in readme_text.splitlines():
        m = _README_ENTRY_RE.match(line)
        if not m:
            continue
        name = m.group(1)
        rel_encoded = m.group(2)
        rel = unquote(rel_encoded)
        parts = rel.split("/")
        if len(parts) < 3:
            raise ValueError(f"Unexpected README path structure: {rel}")
        source = parts[0]
        rig = parts[1]
        model_from_readme = "/".join(parts[2:])
        entries.append({
            "name": name,
            "source": source,
            "rig": rig,
            "form_factor": normalize_form_factor(rig),
            "readme_model": model_from_readme,
            "rel_path": rel,
            "upstream_url": f"https://github.com/jaakkopasanen/AutoEq/tree/{REVISION}/results/{rel_encoded}",
        })
    return entries


def parse_index_sources(index_text: str) -> dict[str, set[str]]:
    """Map model name -> set of all measurement sources listed in results/INDEX.md."""
    by_name: dict[str, set[str]] = defaultdict(set)
    for line in index_text.splitlines():
        m = _INDEX_ENTRY_RE.match(line)
        if not m:
            continue
        name = m.group(1)
        rel = unquote(m.group(2))
        src = rel.split("/")[0]
        by_name[name].add(src)
    return by_name


def load_artifact(cache_dir: Path | None, local_name: str, verify_hash: bool = True) -> tuple[bytes, str]:
    remote_path, expected_sha = ARTIFACT_SPECS[local_name]
    data: bytes
    if cache_dir is not None and (cache_dir / local_name).exists():
        data = (cache_dir / local_name).read_bytes()
    else:
        data = urlopen(BASE + remote_path, timeout=90).read()
        if cache_dir is not None:
            cache_dir.mkdir(parents=True, exist_ok=True)
            (cache_dir / local_name).write_bytes(data)
    actual_sha = sha256(data).hexdigest()
    if verify_hash and actual_sha != expected_sha:
        raise ValueError(f"SHA-256 mismatch for {local_name}: got {actual_sha}, expected {expected_sha}")
    return data, actual_sha


def load_sources_registry() -> dict:
    return json.loads(SOURCES_REGISTRY.read_text(encoding="utf-8"))


def catalogue(data: bytes, readme_text: str | None = None) -> list[str]:
    """Legacy v1 generator producing `<name>\\t<32 comma-separated tenths>` rows."""
    if readme_text is None:
        readme_text = urlopen(BASE + "results/README.md", timeout=30).read().decode("utf-8")
    names = sorted(line.split("](./")[0][3:] for line in readme_text.splitlines() if line.startswith("- ["))
    rows = []
    with ZipFile(BytesIO(data)) as archive:
        for name, entry in zip(names, archive.infolist(), strict=True):
            path = entry.filename
            _, brand, model = path.removesuffix(".txt").split("/")
            if not name.casefold().endswith(model.casefold()):
                raise AssertionError(f"Zip pairing mismatch: {name!r} vs {model!r}")
            text = archive.read(entry).decode("utf-8")
            points = parse_graphic_eq(text)
            gains = [str(round(10 * sample(points, hz))) for hz in CENTRES]
            rows.append(f"{name}\t{','.join(gains)}\n")
    return rows


def build_v2_catalog(
    hesuvi_bytes: bytes,
    readme_text: str,
    index_text: str,
    artifact_hashes: dict[str, str],
    sources_registry: dict,
    excluded_sources: set[str],
    strict_spdx: bool = False,
    acquisition_date: str = "2026-12-27",
) -> tuple[str, dict]:
    readme_entries = parse_readme_entries(readme_text)
    if len(readme_entries) != EXPECTED_RECOMMENDED_COUNT:
        raise AssertionError(f"Expected {EXPECTED_RECOMMENDED_COUNT} README entries, got {len(readme_entries)}")

    index_sources = parse_index_sources(index_text)
    registry_sources = sources_registry.get("sources", {})

    effective_excluded = set(excluded_sources)
    if strict_spdx:
        for src_name, meta in registry_sources.items():
            if not meta.get("spdx_license"):
                effective_excluded.add(src_name)

    # Sort in codepoint order to match hesuvi.zip infolist order, validating every entry.
    readme_sorted = sorted(readme_entries, key=lambda e: e["name"])
    canonical_grid: tuple[float, ...] | None = None
    records = []
    skipped_sources: Counter[str] = Counter()

    with ZipFile(BytesIO(hesuvi_bytes)) as archive:
        for meta, entry in zip(readme_sorted, archive.infolist(), strict=True):
            path = entry.filename
            parts = path.removesuffix(".txt").split("/")
            if len(parts) != 3:
                raise AssertionError(f"Unexpected zip path: {path}")
            _, zip_brand, zip_model = parts
            name = meta["name"]
            if not name.casefold().endswith(zip_model.casefold()):
                raise AssertionError(f"Zip pairing mismatch: {name!r} vs {zip_model!r}")

            for field in (name, zip_brand, zip_model, meta["source"], meta["rig"]):
                if any(ch in field for ch in ("\t", "\n", "\r")):
                    raise ValueError(f"Forbidden control character in field: {field!r}")

            source = meta["source"]
            if source in effective_excluded:
                skipped_sources[source] += 1
                continue

            text = archive.read(entry).decode("utf-8")
            points = parse_graphic_eq(text)
            grid = tuple(p[0] for p in points)
            if canonical_grid is None:
                canonical_grid = grid
            elif grid != canonical_grid:
                raise ValueError(f"Inconsistent frequency grid for {name}")

            gains_tenths = [round(10 * p[1]) for p in points]
            peak_tenths = max(gains_tenths)
            min_tenths = min(gains_tenths)
            # Conservative preamp recommendation derived strictly from the GraphicEQ peak.
            # Never fabricated as an upstream ParametricEQ.txt Preamp line.
            preamp_tenths = -max(0, peak_tenths)

            alt_sources = sorted(index_sources.get(name, set()) - {source})
            flags = ["preamp=derived_peak"]
            if alt_sources:
                flags.append("alt_sources=" + ";".join(alt_sources))
            if any(ord(ch) > 127 for ch in name):
                flags.append("has_unicode")
            if "(" in name and ")" in name:
                flags.append("has_variant")
            if min_tenths < -150:
                flags.append("extreme_dip")

            profile_id = stable_profile_id(source, meta["rig"], name)
            records.append({
                "id": profile_id,
                "name": name,
                "brand": zip_brand,
                "model": zip_model,
                "source": source,
                "rig": meta["rig"],
                "form_factor": meta["form_factor"],
                "peak_tenths": peak_tenths,
                "preamp_tenths": preamp_tenths,
                "min_tenths": min_tenths,
                "flags": flags,
                "alt_sources": alt_sources,
                "curve_127": gains_tenths,
                "parametric": "",
            })

    # Deterministic output ordering (matches legacy autoeq.tsv ordering by name.casefold(), tie-broken by id).
    records.sort(key=lambda r: (r["name"].casefold(), r["id"]))

    # Ensure unique IDs and unique exact names.
    if len({r["id"] for r in records}) != len(records):
        raise AssertionError("Duplicate stable profile ID detected")
    if len({r["name"] for r in records}) != len(records):
        raise AssertionError("Duplicate exact profile name detected")

    grid_list = list(canonical_grid) if canonical_grid is not None else []
    header = (
        f"#autoeq-catalog-v2\tschema={CATALOG_V2_SCHEMA}\tcommit={REVISION}"
        f"\tcount={len(records)}\tfreqGrid={len(grid_list)}\n"
    )
    lines = [header]
    for r in records:
        curve_str = ",".join(str(v) for v in r["curve_127"])
        flags_str = ",".join(r["flags"])
        row = "\t".join([
            r["id"],
            r["name"],
            r["brand"],
            r["model"],
            r["source"],
            r["rig"],
            r["form_factor"],
            str(r["peak_tenths"]),
            str(r["preamp_tenths"]),
            flags_str,
            curve_str,
            r["parametric"],
        ])
        lines.append(row + "\n")

    tsv_content = "".join(lines)
    tsv_sha = sha256(tsv_content.encode("utf-8")).hexdigest()

    # Analytics for manifest & DATASET_REPORT.
    source_counts = Counter(r["source"] for r in records)
    brand_counts = Counter(r["brand"] for r in records)
    rig_counts = Counter(r["rig"] for r in records)
    ff_counts = Counter(r["form_factor"] for r in records)

    case_groups: dict[str, list[str]] = defaultdict(list)
    key_groups: dict[str, list[str]] = defaultdict(list)
    curve_groups: dict[str, list[str]] = defaultdict(list)
    for r in records:
        case_groups[r["name"].casefold()].append(r["name"])
        key_groups[fold_search_key(r["name"])].append(r["name"])
        curve_groups[",".join(str(v) for v in r["curve_127"])].append(r["name"])

    dup_case = [sorted(v) for v in case_groups.values() if len(v) > 1]
    dup_key = [sorted(v) for v in key_groups.values() if len(v) > 1]
    dup_curve = [sorted(v) for v in curve_groups.values() if len(v) > 1]

    peaks = sorted(r["peak_tenths"] / 10.0 for r in records)
    mins = sorted(r["min_tenths"] / 10.0 for r in records)

    manifest_sources = {}
    for src_name in sorted(set(registry_sources.keys()) | set(source_counts.keys()) | set(skipped_sources.keys())):
        reg = registry_sources.get(src_name, {})
        manifest_sources[src_name] = {
            "included_count": source_counts.get(src_name, 0),
            "excluded_count": skipped_sources.get(src_name, 0),
            "excluded": src_name in effective_excluded,
            "reference_url": reg.get("reference_url"),
            "url_verified_in_autoeq_readme": bool(reg.get("url_verified_in_autoeq_readme", False)),
            "spdx_license": reg.get("spdx_license"),
            "license_status": reg.get("license_status", "UNSPECIFIED_THIRD_PARTY"),
            "redistribution_note": reg.get("redistribution_note", "No per-source SPDX license in upstream AutoEq."),
            "attribution": reg.get("attribution", f"{src_name} (via jaakkopasanen/AutoEq, MIT)"),
        }

    manifest = {
        "schema": CATALOG_V2_SCHEMA,
        "format": "autoeq-v2-tsv",
        "catalog_file": "autoeq_v2.tsv",
        "catalog_sha256": tsv_sha,
        "catalog_bytes": len(tsv_content.encode("utf-8")),
        "upstream_repo": "https://github.com/jaakkopasanen/AutoEq",
        "pinned_commit": REVISION,
        "acquisition_date": acquisition_date,
        "wrapper_license": "MIT",
        "wrapper_license_file": "AutoEq-LICENSE.txt",
        "artifacts": {
            name: {
                "path": ARTIFACT_SPECS[name][0],
                "url": BASE + ARTIFACT_SPECS[name][0],
                "sha256": artifact_hashes[name],
            }
            for name in sorted(artifact_hashes.keys())
        },
        "strict_spdx_mode": strict_spdx,
        "excluded_sources": sorted(effective_excluded),
        "profile_count": len(records),
        "expected_upstream_recommended_count": EXPECTED_RECOMMENDED_COUNT,
        "freq_grid_127_hz": [int(f) if f.is_integer() else f for f in grid_list],
        "profile_types": {
            "graphic_127": len(records),
            "parametric_bundled": 0,
            "hybrid_bundled": 0,
        },
        "metadata_coverage": {
            "id": len(records),
            "name": len(records),
            "brand": len(records),
            "model": len(records),
            "source": len(records),
            "rig": len(records),
            "form_factor_known": sum(1 for r in records if r["form_factor"] != "unknown"),
            "peak_gain_db": len(records),
            "recommended_preamp_derived_from_peak": len(records),
            "upstream_parametric_preamp": 0,
            "alternate_sources_listed_in_index": sum(1 for r in records if r["alt_sources"]),
            "unicode_names": sum(1 for r in records if "has_unicode" in r["flags"]),
            "parenthetical_variants": sum(1 for r in records if "has_variant" in r["flags"]),
            "extreme_dips_below_minus_15db": sum(1 for r in records if "extreme_dip" in r["flags"]),
        },
        "gain_stats_db": {
            "peak_min": peaks[0] if peaks else None,
            "peak_p50": peaks[len(peaks) // 2] if peaks else None,
            "peak_p99": peaks[int(len(peaks) * 0.99)] if peaks else None,
            "peak_max": peaks[-1] if peaks else None,
            "min_min": mins[0] if mins else None,
            "min_p10": mins[int(len(mins) * 0.10)] if mins else None,
            "min_p50": mins[len(mins) // 2] if mins else None,
        },
        "brand_count": len(brand_counts),
        "top_brands": dict(brand_counts.most_common(25)),
        "form_factors": dict(sorted(ff_counts.items())),
        "rigs": dict(sorted(rig_counts.items())),
        "duplicates": {
            "exact_name_groups": 0,
            "case_insensitive_name_groups": len(dup_case),
            "search_key_collision_groups": len(dup_key),
            "identical_curve_groups": len(dup_curve),
        },
        "sources": manifest_sources,
    }
    return tsv_content, manifest


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Rebuild AutoEQ v1/v2 offline catalogues.")
    parser.add_argument("--mode", choices=("v2", "legacy", "both"), default="both")
    parser.add_argument("--cache-dir", type=Path, default=None)
    parser.add_argument("--out-dir", type=Path, default=ASSETS)
    parser.add_argument("--exclude-source", action="append", default=[])
    parser.add_argument("--strict-spdx", action="store_true",
                        help="Exclude sources without an explicit per-source SPDX license.")
    parser.add_argument("--acquisition-date", default=datetime.now(timezone.utc).strftime("%Y-%m-%d"))
    parser.add_argument("--verify", action="store_true",
                        help="Verify generation and hashes without modifying output files.")
    args = parser.parse_args(argv)

    hesuvi_bytes, hesuvi_sha = load_artifact(args.cache_dir, "hesuvi.zip")
    readme_bytes, readme_sha = load_artifact(args.cache_dir, "results_README.md")
    index_bytes, index_sha = load_artifact(args.cache_dir, "results_INDEX.md")
    license_bytes, license_sha = load_artifact(args.cache_dir, "LICENSE")
    readme_text = readme_bytes.decode("utf-8")
    index_text = index_bytes.decode("utf-8")

    artifact_hashes = {
        "hesuvi.zip": hesuvi_sha,
        "results_README.md": readme_sha,
        "results_INDEX.md": index_sha,
        "LICENSE": license_sha,
    }

    if args.mode in ("legacy", "both"):
        legacy_rows = sorted(catalogue(hesuvi_bytes, readme_text), key=str.casefold)
        legacy_content = "".join(legacy_rows)
        if len({row.split("\t")[0] for row in legacy_rows}) != len(legacy_rows) or len(legacy_rows) != EXPECTED_RECOMMENDED_COUNT:
            raise AssertionError(f"Legacy catalogue count mismatch: {len(legacy_rows)}")
        legacy_sha = sha256(legacy_content.encode("utf-8")).hexdigest()
        existing_legacy = args.out_dir / "autoeq.tsv"
        if args.verify:
            if existing_legacy.exists():
                cur_sha = sha256(existing_legacy.read_bytes()).hexdigest()
                if cur_sha != legacy_sha:
                    raise AssertionError(f"Legacy autoeq.tsv mismatch: {cur_sha} != {legacy_sha}")
                print(f"[verify] legacy autoeq.tsv matches bit-for-bit ({legacy_sha})")
        else:
            args.out_dir.mkdir(parents=True, exist_ok=True)
            if args.mode == "legacy" or not existing_legacy.exists():
                existing_legacy.write_text(legacy_content, encoding="utf-8")
            (args.out_dir / "AutoEq-LICENSE.txt").write_bytes(license_bytes)
            print(f"[legacy] count={len(legacy_rows)} sha256={legacy_sha}")

    if args.mode in ("v2", "both"):
        registry = load_sources_registry()
        tsv_content, manifest = build_v2_catalog(
            hesuvi_bytes=hesuvi_bytes,
            readme_text=readme_text,
            index_text=index_text,
            artifact_hashes=artifact_hashes,
            sources_registry=registry,
            excluded_sources=set(args.exclude_source),
            strict_spdx=args.strict_spdx,
            acquisition_date=args.acquisition_date,
        )
        manifest_text = json.dumps(manifest, indent=2, sort_keys=False, ensure_ascii=False) + "\n"
        if args.verify:
            tsv_path = args.out_dir / "autoeq_v2.tsv"
            if tsv_path.exists():
                cur_sha = sha256(tsv_path.read_bytes()).hexdigest()
                if cur_sha != manifest["catalog_sha256"]:
                    raise AssertionError(f"autoeq_v2.tsv mismatch: {cur_sha} != {manifest['catalog_sha256']}")
                print(f"[verify] autoeq_v2.tsv matches bit-for-bit ({cur_sha})")
            print(f"[verify] v2 count={manifest['profile_count']} excluded={manifest['excluded_sources']}")
        else:
            args.out_dir.mkdir(parents=True, exist_ok=True)
            (args.out_dir / "autoeq_v2.tsv").write_text(tsv_content, encoding="utf-8")
            (args.out_dir / "autoeq_v2_manifest.json").write_text(manifest_text, encoding="utf-8")
            print(
                f"[v2] count={manifest['profile_count']} bytes={manifest['catalog_bytes']} "
                f"sha256={manifest['catalog_sha256']} excluded={manifest['excluded_sources']}"
            )
    return 0


if __name__ == "__main__":
    sys.exit(main())
