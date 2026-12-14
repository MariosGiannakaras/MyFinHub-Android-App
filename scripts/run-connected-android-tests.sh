#!/usr/bin/env bash
set -euo pipefail

font_scale="${1:-}"

adb wait-for-device
if [[ -n "${MYFINHUB_EXPECTED_ANDROID_API:-}" ]]; then
  actual_api="$(adb shell getprop ro.build.version.sdk | tr -d '\r\n')"
  if [[ "$actual_api" != "$MYFINHUB_EXPECTED_ANDROID_API" ]]; then
    echo "Expected Android API $MYFINHUB_EXPECTED_ANDROID_API; actual API $actual_api." >&2
    exit 1
  fi
  echo "Verified Android runtime API $actual_api."
fi
ready=false
for attempt in $(seq 1 60); do
  if adb shell service check package 2>/dev/null | grep -Eq '^Service package: found[[:space:]]*$' && \
     adb shell service check activity 2>/dev/null | grep -Eq '^Service activity: found[[:space:]]*$'; then
    ready=true
    break
  fi
  sleep 2
done

if [[ "$ready" != "true" ]]; then
  echo 'Android package/activity services did not become ready.' >&2
  exit 1
fi

# Only the disposable hosted emulator: long suites may otherwise lose
# foreground window focus when the virtual display sleeps. Never change
# physical-device power/lock settings through this test script.
if [[ -n "${MYFINHUB_EXPECTED_ANDROID_API:-}" ]]; then
  adb shell df -k /data
  if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r\n')" == "1" ]]; then
    adb shell svc power stayon true
    adb shell input keyevent KEYCODE_WAKEUP
    # Hosted image keyboards can be detected as hardware input even on a
    # virtual phone. Require the system software keyboard for real IME tests.
    adb shell settings put secure show_ime_with_hard_keyboard 1
    if [[ "$(adb shell settings get secure show_ime_with_hard_keyboard | tr -d '\r\n')" != "1" ]]; then
      echo 'Hosted emulator did not retain the software keyboard setting.' >&2
      exit 1
    fi
  fi
fi

if [[ -n "$font_scale" ]]; then
  adb shell settings put system font_scale "$font_scale"
fi

# Only the disposable hosted emulator may retry the narrowly identified
# pre-execution dependency failure. Physical/local runs remain single-attempt.
if [[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted &&
      -n "${MYFINHUB_EXPECTED_ANDROID_API:-}" &&
      "$(adb shell getprop ro.kernel.qemu | tr -d '\r\n')" == 1 ]]; then
  bash scripts/run-android-connected-task.sh
else
  ./gradlew connectedDebugAndroidTest --stacktrace
fi
