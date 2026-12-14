#!/usr/bin/env bash
# Synthetic profiling host only; never run against an installed owner device.
set -euo pipefail

if [[ "${GITHUB_ACTIONS:-}" != true || "${RUNNER_ENVIRONMENT:-}" != github-hosted ]]; then
  echo 'Run only in the isolated GitHub-hosted Android Performance workflow.' >&2
  exit 1
fi

api="$(timeout 15 adb shell getprop ro.build.version.sdk | tr -d '\r\n')"
qemu="$(timeout 15 adb shell getprop ro.kernel.qemu | tr -d '\r\n')"
if [[ "$api" != 35 || "$qemu" != 1 ]]; then
  echo "Unexpected benchmark host API/emulator: $api/$qemu" >&2
  exit 1
fi
echo "Representative emulator API $api; not physical-device acceptance."
mkdir -p benchmark/build/host-diagnostics
printf 'api=%s\nsource=%s\nprotocol=activity-search-v2+startup-home-v1\n' "$api" "$(git rev-parse HEAD)" > benchmark/build/host-diagnostics/host.txt

args=()
if [[ "${GITHUB_EVENT_NAME:-}" == pull_request ]]; then
  args+=('-Pandroid.testInstrumentationRunnerArguments.class=app.myfinhub.android.benchmark.CriticalJourneyBenchmark#smallLedgerSearch,app.myfinhub.android.benchmark.CriticalJourneyBenchmark#largeLedgerSearch,app.myfinhub.android.benchmark.StartupBenchmark#coldStartup,app.myfinhub.android.benchmark.StartupBenchmark#warmStartup,app.myfinhub.android.benchmark.CriticalJourneyBenchmark#home')
fi
if ./gradlew :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=Macrobenchmark "${args[@]}" --stacktrace; then
  python3 - <<'PY' | tee benchmark/build/host-diagnostics/search-summary.txt
import json
import math
from pathlib import Path

root = Path("benchmark/build/outputs/connected_android_test_additional_output")
reports = list(root.rglob("*benchmarkData.json"))
search_workloads = {"smallLedgerSearch", "largeLedgerSearch"}
startup_workloads = {"coldStartup", "warmStartup"}
required = search_workloads | startup_workloads | {"home"}
found = {}
for report in reports:
    for benchmark in json.loads(report.read_text())["benchmarks"]:
        name = benchmark["name"]
        if name in required:
            if name in found:
                raise SystemExit(f"Duplicate benchmark report: {name}")
            found[name] = benchmark
if set(found) != required:
    raise SystemExit(f"Missing search workloads: {required - set(found)}")
for name in sorted(startup_workloads):
    metric = found[name]["metrics"]["timeToInitialDisplayMs"]
    runs = metric["runs"]
    if len(runs) != 3 or not all(math.isfinite(x) and x >= 0 for x in runs):
        raise SystemExit(f"{name}: invalid startup samples")
    print(f"{name}: synthetic first display median={metric['median']:.3f} ms; runs={runs}")
print("home: synthetic scroll metrics=" + json.dumps(found["home"].get("metrics", {}), sort_keys=True))
for name in sorted(search_workloads):
    metrics = found[name]["metrics"]
    if metrics["activityReduceCallsCount"]["runs"] != [6.0] * 7:
        raise SystemExit(f"{name}: expected six reducer calls per iteration")
    print(name)
    for phase in ("First", "Repeat"):
        for operation in ("NoMatch", "Unique", "Clear"):
            label = f"activity{phase}{operation}"
            if metrics[label + "Count"]["runs"] != [1.0] * 7:
                raise SystemExit(f"{name}: incorrect {label} trace count")
            duration = metrics[label + "SumMs"]
            runs = duration["runs"]
            if len(runs) != 7 or not all(math.isfinite(x) and x >= 0 for x in runs):
                raise SystemExit(f"{name}: invalid {label} samples")
            print(f"  {label}: median={duration['median']:.3f} ms; runs={runs}")
    print(f"  total: {metrics['activityReduceTotalSumMs']['median']:.3f} ms (six actions)")
    print(f"  frames: {metrics['frameCount']['runs']}")
PY
  exit 0
else
  rc=$?
  # Only synthetic benchmark/OS diagnostics on the disposable host.
  timeout 20 adb logcat -d -t 400 > benchmark/build/host-diagnostics/logcat.txt 2>&1 || true
  exit "$rc"
fi
