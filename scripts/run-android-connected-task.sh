#!/usr/bin/env bash
set -euo pipefail

# Called only by the hosted emulator runner after device/service readiness.
# Retrying a test that actually started could hide a product regression.
if [[ "$#" != 0 || "${GITHUB_ACTIONS:-}" != true || "${RUNNER_ENVIRONMENT:-}" != github-hosted || -z "${MYFINHUB_EXPECTED_ANDROID_API:-}" ]]; then
  echo 'Expected a disposable hosted Android emulator.' >&2
  exit 2
fi

log="$(mktemp)"
trap 'rm -f "$log"' EXIT
if ./gradlew connectedDebugAndroidTest --stacktrace 2>&1 | tee "$log"; then
  exit 0
else
  status=$?
fi

# Observed in #666/#667: the configuration-cache graph cannot resolve UTP's
# additional-test-output plugin before connectedDebugAndroidTest executes.
summary="$(sed -n '/^\* What went wrong:$/,/^\* Try:$/p' "$log")"
if [[ "$(grep -c '^\* What went wrong:$' "$log" || true)" != 1 ]] ||
   ! grep -Eq '^Configuration cache state could not be cached: .*task `:app:connectedDebugAndroidTest` of type `com.android.build.gradle.internal.tasks.DeviceProviderInstrumentTestTask`:' <<< "$summary" ||
   ! grep -Fq "Could not resolve all files for configuration ':app:unified-test-platform-android-test-plugin-host-additional-test-output'." <<< "$summary" ||
   ! grep -Eq "Could not (GET|HEAD) 'https://repo\.maven\.apache\.org/maven2/[^']+'\. Received status code 429 from server: Too Many Requests" <<< "$summary" ||
   grep -Eiq '(^> Task :app:connectedDebugAndroidTest([[:space:]]|$)|Starting [0-9]+ tests?|Finished [0-9]+ tests?|INSTRUMENTATION_STATUS|AssertionError|There were failing tests|[0-9]+ tests? (completed|failed)|[0-9]+ failed)' "$log"; then
  exit "$status"
fi
echo 'Transient hosted UTP dependency throttling before instrumentation; retry once.'
sleep 30
./gradlew connectedDebugAndroidTest --stacktrace
