"""Exercise build-only dependency retries with a fake Gradle executable."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().with_name("run-android-prebuild-task.sh")
TASKS = {
    "instrumentation": "assembleDebug assembleDebugAndroidTest --stacktrace",
    "benchmark": ":app:packageBenchmarkRelease :benchmark:packageBenchmarkRelease --stacktrace",
}
THROTTLED = """FAILURE: Build failed with an exception.

* What went wrong:
Execution failed for task ':app:checkDebugAarMetadata'.
> Could not resolve all files for configuration ':app:debugRuntimeClasspath'.
   > Could not GET 'https://repo.maven.apache.org/maven2/com/google/protobuf/protobuf-java/4.28.3/protobuf-java-4.28.3.pom'. Received status code 429 from server: Too Many Requests

* Try:
> Run with --info.
"""


class AndroidPrebuildTaskRetryTest(unittest.TestCase):
    def run_task(self, first, mode="instrumentation", first_status=1, second_status=0):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "first.log").write_text(first)
            gradle = root / "gradlew"
            gradle.write_text(
                '#!/usr/bin/env bash\necho "$*" >> calls\n'
                'if [[ $(wc -l < calls) == 1 ]]; then\n'
                f'cat first.log; exit {first_status}\n'
                f'else exit {second_status}; fi\n'
            )
            gradle.chmod(0o755)
            sleep = root / "sleep"
            sleep.write_text('#!/usr/bin/env bash\necho "$*" >> sleeps\n')
            sleep.chmod(0o755)
            result = subprocess.run(["bash", str(SCRIPT), mode], cwd=root,
                                    env={**os.environ, "PATH": f"{root}:{os.environ['PATH']}"},
                                    capture_output=True, text=True, timeout=10)
            calls = (root / "calls").read_text().splitlines() if (root / "calls").exists() else []
            sleeps = (root / "sleeps").read_text().splitlines() if (root / "sleeps").exists() else []
            return result.returncode, calls, sleeps

    def assert_attempts(self, result, status, count, mode="instrumentation"):
        self.assertEqual(result, (status, [TASKS[mode]] * count, ["30"] if count == 2 else []))

    def test_success_only_once(self):
        self.assert_attempts(self.run_task("BUILD SUCCESSFUL", first_status=0), 0, 1)

    def test_both_build_modes_retry_exact_maven_throttle(self):
        for mode in TASKS:
            for verb in ("GET", "HEAD"):
                with self.subTest(mode=mode, verb=verb):
                    self.assert_attempts(self.run_task(THROTTLED.replace("GET", verb), mode), 0, 2, mode)

    def test_second_failure_propagates(self):
        self.assert_attempts(self.run_task(THROTTLED, second_status=7), 7, 2)

    def test_unrelated_or_multiple_failures_fail_closed(self):
        for log in (THROTTLED.replace("429", "404"), THROTTLED.replace("repo.maven.apache.org", "example.org"),
                    THROTTLED.replace("Could not resolve all files for configuration", "Unexpected failure in"),
                    THROTTLED + THROTTLED, "Received status code 429 from server: Too Many Requests",
                    "e: Kotlin compilation failed\n" + THROTTLED, "AssertionError\n" + THROTTLED,
                    "There were failing tests\n" + THROTTLED):
            with self.subTest(log=log):
                self.assert_attempts(self.run_task(log, first_status=5), 5, 1)

    def test_non_build_task_refused(self):
        self.assertEqual(self.run_task(THROTTLED, "connectedDebugAndroidTest"), (2, [], []))


if __name__ == "__main__":
    unittest.main()
