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
printf 'api=%s\nsource=%s\n' "$api" "$(git rev-parse HEAD)" > benchmark/build/host-diagnostics/host.txt

args=()
if [[ "${GITHUB_EVENT_NAME:-}" == pull_request ]]; then
  args+=('-Pandroid.testInstrumentationRunnerArguments.class=app.myfinhub.android.benchmark.CriticalJourneyBenchmark#smallLedgerSearch,app.myfinhub.android.benchmark.CriticalJourneyBenchmark#largeLedgerSearch')
fi
if ./gradlew :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=Macrobenchmark "${args[@]}" --stacktrace; then
  exit 0
else
  rc=$?
  # Only synthetic benchmark/OS diagnostics on the disposable host.
  timeout 20 adb logcat -d -t 400 > benchmark/build/host-diagnostics/logcat.txt 2>&1 || true
  exit "$rc"
fi
