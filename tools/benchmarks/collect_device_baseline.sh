#!/usr/bin/env bash
set -euo pipefail

# Collects framework-reported audio capabilities and runtime overhead metrics
# from a connected Android device via ADB.
#
# IMPORTANT: Outputs from dumpsys/getprop are framework-reported or runtime
# profiling data. Acoustic/electrical FR, THD+N, noise floor, and true latency
# require an external loopback audio interface.
#
# Usage: ./tools/benchmarks/collect_device_baseline.sh [adb_serial] [out_dir]

SERIAL="${1:-}"
OUT_DIR="${2:-build/device-baseline/$(date +%Y%m%d-%H%M%S)}"
PKG="com.pavlikeq.equalizer"

if [[ -n "${SERIAL}" ]]; then
    ADB=(adb -s "${SERIAL}")
else
    ADB=(adb)
fi

mkdir -p "${OUT_DIR}"

echo "Collecting baseline into ${OUT_DIR} ..."

{
    echo "timestamp_utc=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    for p in ro.product.manufacturer ro.product.brand ro.product.model \
             ro.build.version.release ro.build.version.sdk ro.build.version.security_patch \
             ro.product.cpu.abi ro.build.display.id \
             ro.audio.flinger_standbytime_ms aaudio.mmap_policy aaudio.mmap_exclusive_policy \
             vendor.audio.offload.enable ro.vendor.audio.soundfx.type; do
        printf "%s=%s\n" "$p" "$("${ADB[@]}" shell getprop "$p" | tr -d '\r')"
    done
} > "${OUT_DIR}/device_props.txt"

"${ADB[@]}" shell dumpsys media.audio_flinger > "${OUT_DIR}/audio_flinger.txt" 2>&1 || true
"${ADB[@]}" shell dumpsys media.audio_policy > "${OUT_DIR}/audio_policy.txt" 2>&1 || true
"${ADB[@]}" shell dumpsys audio > "${OUT_DIR}/audio_service.txt" 2>&1 || true
"${ADB[@]}" shell dumpsys meminfo "${PKG}" > "${OUT_DIR}/meminfo.txt" 2>&1 || true
"${ADB[@]}" shell dumpsys cpuinfo | grep -iE "pavlikeq|audioserver|media" > "${OUT_DIR}/cpuinfo.txt" 2>&1 || true
"${ADB[@]}" shell dumpsys gfxinfo "${PKG}" framestats > "${OUT_DIR}/gfxinfo_framestats.txt" 2>&1 || true
"${ADB[@]}" shell dumpsys batterystats --charged "${PKG}" > "${OUT_DIR}/batterystats.txt" 2>&1 || true

echo "Done. Review ${OUT_DIR} (redact any MAC addresses/serials before committing)."
