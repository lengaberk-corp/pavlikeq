#!/usr/bin/env python3
"""Measure a swipe in the foreground PavlikEQ benchmark build using SurfaceFlinger.

Example for the default 10-band chart at 720x1600 and density 320:
  ./gradlew :app:installBenchmark
  adb shell cmd package compile -m speed -f com.pavlikeq.equalizer.benchmark
  adb shell am start -n com.pavlikeq.equalizer.benchmark/com.pavlikeq.equalizer.ui.MainActivity
  python3 tools/benchmarks/measure_swipe.py 412 461 550 389 1150

Choose coordinates for the current layout. A swipe can edit the benchmark profile.
The sample includes 150 ms of settling by default and any idle intervals within the
presentation timestamps. It describes the app surface, not individual UI layers.
"""
import argparse
import shlex
import statistics
import subprocess
import time

PACKAGE = "com.pavlikeq.equalizer.benchmark"
ACTIVITY = PACKAGE + "/com.pavlikeq.equalizer.ui.MainActivity"


def shell(*args):
    return subprocess.check_output(["adb", "shell", shlex.join(args)], text=True)


def measure(swipe, settle_ms):
    focus = shell("dumpsys", "window")
    if not any("mCurrentFocus" in line and ACTIVITY in line for line in focus.splitlines()):
        raise SystemExit("Open the benchmark activity and dismiss any dialogs first.")
    layers = shell("dumpsys", "SurfaceFlinger", "--list").splitlines()
    matches = [line for line in layers if line.startswith(ACTIVITY + "#")]
    if len(matches) != 1:
        raise SystemExit(f"Expected one benchmark surface, found {len(matches)}")
    layer = matches[0]
    shell("dumpsys", "SurfaceFlinger", "--latency-clear", layer)
    shell("input", "swipe", *map(str, swipe))
    time.sleep(settle_ms / 1000)
    period, *rows = shell("dumpsys", "SurfaceFlinger", "--latency", layer).splitlines()
    period = int(period)
    times = [int(row.split()[1]) for row in rows if len(row.split()) == 3]
    times = [t for t in times if 0 < t < 2**63 - 1]
    if len(times) < 2 or period <= 0:
        raise SystemExit("No usable presentation data. Check the gesture and surface.")
    if len(times) >= 127:
        raise SystemExit("SurfaceFlinger buffer full. Use a shorter gesture.")
    gaps = [b - a for a, b in zip(times, times[1:])]
    if min(gaps) <= 0:
        raise SystemExit("Non-monotonic timestamps. Retry with a shorter gesture.")
    gaps.sort()
    print(f"{1e9/period:.1f} Hz, {len(times)} frames in {sum(gaps)/1e6:.0f} ms, "
          f"{1e9/statistics.mean(gaps):.1f} FPS, "
          f"p95 {gaps[round(.95*(len(gaps)-1))]/1e6:.2f} ms, "
          f"max {max(gaps)/1e6:.2f} ms, "
          f"{sum(gap > 1.5*period for gap in gaps)} long intervals")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    for name in ("x1", "y1", "x2", "y2", "duration_ms"):
        parser.add_argument(name, type=int)
    parser.add_argument("--settle-ms", type=int, default=150,
                        help="additional recording time after release (try 950 for a short fling)")
    args = parser.parse_args()
    if args.settle_ms < 0 or args.duration_ms <= 0:
        parser.error("Use a positive gesture duration and a nonnegative settling time.")
    measure((args.x1, args.y1, args.x2, args.y2, args.duration_ms), args.settle_ms)
