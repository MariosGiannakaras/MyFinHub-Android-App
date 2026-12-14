"""Prove the narrow hosted UTP dependency retry without Gradle or a device."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().with_name("run-android-connected-task.sh")
TASK = "connectedDebugAndroidTest --stacktrace"
THROTTLED = """FAILURE: Build failed with an exception.

* What went wrong:
Configuration cache state could not be cached: field `__additionalTestOutputPlugin__` of `com.android.tools.utp.gradle.api.UtpDependencies_Decorated` bean found in field `__utpDependencies__` of task `:app:connectedDebugAndroidTest` of type `com.android.build.gradle.internal.tasks.DeviceProviderInstrumentTestTask`: error writing value of type 'org.gradle.api.internal.file.collections.DefaultConfigurableFileCollection'
> Could not resolve all files for configuration ':app:unified-test-platform-android-test-plugin-host-additional-test-output'.
   > Could not GET 'https://repo.maven.apache.org/maven2/com/google/protobuf/protobuf-java/4.28.3/protobuf-java-4.28.3.pom'. Received status code 429 from server: Too Many Requests

* Try:
> Run with --info.
"""


class AndroidConnectedTaskRetryTest(unittest.TestCase):
    def run_task(self, first, second="", first_status=1, second_status=0, **overrides):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "first.log").write_text(first)
            (root / "second.log").write_text(second)
            gradle = root / "gradlew"
            gradle.write_text(
                '#!/usr/bin/env bash\necho "$*" >> calls\n'
                'if [[ $(wc -l < calls) == 1 ]]; then\n'
                f'cat first.log; exit {first_status}\n'
                f'else cat second.log; exit {second_status}; fi\n'
            )
            gradle.chmod(0o755)
            sleep = root / "sleep"
            sleep.write_text('#!/usr/bin/env bash\necho "$*" >> sleeps\n')
            sleep.chmod(0o755)
            env = {**os.environ, "PATH": f"{root}:{os.environ['PATH']}",
                   "GITHUB_ACTIONS": "true", "RUNNER_ENVIRONMENT": "github-hosted",
                   "MYFINHUB_EXPECTED_ANDROID_API": "35", **overrides}
            result = subprocess.run(["bash", str(SCRIPT)], cwd=root, env=env,
                                    capture_output=True, text=True, timeout=10)
            calls = (root / "calls").read_text().splitlines() if (root / "calls").exists() else []
            sleeps = (root / "sleeps").read_text().splitlines() if (root / "sleeps").exists() else []
            return result.returncode, calls, sleeps

    def assert_attempts(self, result, status, count):
        self.assertEqual(result, (status, [TASK] * count, ["30"] if count == 2 else []))

    def test_success_only_once(self):
        self.assert_attempts(self.run_task("BUILD SUCCESSFUL", first_status=0), 0, 1)

    def test_exact_pre_execution_429_retries_once(self):
        self.assert_attempts(self.run_task(THROTTLED), 0, 2)
        self.assert_attempts(self.run_task(THROTTLED.replace("Could not GET", "Could not HEAD")), 0, 2)

    def test_second_failure_still_fails_gate(self):
        self.assert_attempts(self.run_task(THROTTLED, THROTTLED, second_status=1), 1, 2)

    def test_no_retry_after_test_execution_or_assertion(self):
        for marker in ("Starting 304 tests on test(AVD)", "Finished 304 tests", "AssertionError: test failed",
                       "There were failing tests", "> Task :app:connectedDebugAndroidTest FAILED", "INSTRUMENTATION_STATUS: test=x"):
            with self.subTest(marker=marker):
                self.assert_attempts(self.run_task(marker + "\n" + THROTTLED), 1, 1)

    def test_unrelated_or_multiple_failures_fail_closed(self):
        for log in (THROTTLED.replace("429", "404"), THROTTLED.replace("repo.maven.apache.org", "example.org"),
                    THROTTLED.replace("connectedDebugAndroidTest", "compileDebugKotlin"),
                    THROTTLED.replace("additional-test-output", "other"), THROTTLED + THROTTLED,
                    "Received status code 429 from server: Too Many Requests"):
            with self.subTest(log=log):
                self.assert_attempts(self.run_task(log), 1, 1)

    def test_non_hosted_context_refused(self):
        for env in ({"GITHUB_ACTIONS": "false"}, {"RUNNER_ENVIRONMENT": "self-hosted"},
                    {"MYFINHUB_EXPECTED_ANDROID_API": ""}):
            with self.subTest(env=env):
                self.assert_attempts(self.run_task(THROTTLED, **env), 2, 0)


if __name__ == "__main__":
    unittest.main()
