#!/usr/bin/env bash
set -euo pipefail

# Build-only tasks: retry one confirmed Maven Central dependency throttle.
# Never retry an assertion, compilation failure, or instrumented test execution.
if [[ "$#" != 1 ]]; then exit 2; fi
case "$1" in
  instrumentation) tasks=(assembleDebug assembleDebugAndroidTest) ;;
  benchmark) tasks=(:app:packageBenchmarkRelease :benchmark:packageBenchmarkRelease) ;;
  *) echo 'Expected instrumentation or benchmark prebuild.' >&2; exit 2 ;;
esac

log="$(mktemp)"
trap 'rm -f "$log"' EXIT
if ./gradlew "${tasks[@]}" --stacktrace 2>&1 | tee "$log"; then
  exit 0
else
  status=$?
fi
summary="$(sed -n '/^\* What went wrong:$/,/^\* Try:$/p' "$log")"
if [[ "$(grep -c '^\* What went wrong:$' "$log" || true)" != 1 ]] ||
   ! grep -Eq 'Could not resolve (all (files|artifacts|dependencies) for configuration|[^[:space:]]+:[^[:space:]]+)' <<< "$summary" ||
   ! grep -Eq "Could not (GET|HEAD) 'https://repo\.maven\.apache\.org/maven2/[^']+'\. Received status code 429 from server: Too Many Requests" <<< "$summary" ||
   grep -Eiq '(^e: |Compilation error|AssertionError|There were failing tests|[0-9]+ tests? (completed|failed)|INSTRUMENTATION_STATUS)' "$log"; then
  exit "$status"
fi
echo 'Transient Maven Central prebuild dependency throttling; retry once.'
sleep 30
./gradlew "${tasks[@]}" --stacktrace
