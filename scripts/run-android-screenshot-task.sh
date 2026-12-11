#!/usr/bin/env bash
set -euo pipefail

# One bounded retry only for the observed pre-execution dependency failure.
# Never retry screenshot comparison/renderer assertions or arbitrary build errors.
task="${1:-}"
case "$task" in
  validateDebugScreenshotTest|updateDebugScreenshotTest) ;;
  *) echo 'Expected a screenshot task name.' >&2; exit 2 ;;
esac
if [[ "$#" != 1 ]]; then exit 2; fi

log="$(mktemp)"
trap 'rm -f "$log"' EXIT
if ./gradlew "$task" --no-configuration-cache --stacktrace 2>&1 | tee "$log"; then
  exit 0
fi

# Use the actual Gradle failure summary, not a 429 mentioned elsewhere in logs.
# The JUnit engine configuration cannot be resolved, so its screenshot task has
# not executed its comparisons. Multiple failure summaries fail closed.
summary="$(sed -n '/^\* What went wrong:$/,/^\* Try:$/p' "$log")"
if [[ "$(grep -c '^\* What went wrong:$' "$log" || true)" != 1 ]] ||
   ! grep -Fxq "Execution failed for task ':app:$task' (registered by plugin 'com.android.internal.application')." <<< "$summary" ||
   ! grep -Fq "Could not resolve all files for configuration ':app:_internal-screenshot-validation-junit-engine'." <<< "$summary" ||
   ! grep -Fq 'Received status code 429 from server: Too Many Requests' <<< "$summary" ||
   grep -Eiq '(^|[[:space:]])(AssertionError|There were failing tests|[0-9]+ tests? (completed|failed)|[0-9]+ failed)' "$log"; then
  exit 1
fi
echo 'Transient screenshot JUnit engine dependency throttling; retry task once before comparisons.'
sleep 30
./gradlew "$task" --no-configuration-cache --stacktrace
