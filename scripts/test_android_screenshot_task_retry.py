"""Exercise the bounded screenshot dependency retry without running Gradle."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().with_name("run-android-screenshot-task.sh")
TASK = "validateDebugScreenshotTest"


def throttled(task=TASK):
    return f"""FAILURE: Build failed with an exception.

* What went wrong:
Execution failed for task ':app:{task}' (registered by plugin 'com.android.internal.application').
> Could not resolve all files for configuration ':app:_internal-screenshot-validation-junit-engine'.
   > Could not HEAD 'https://repo.maven.apache.org/example'. Received status code 429 from server: Too Many Requests

* Try:
> Run with --info.
"""


class AndroidScreenshotTaskRetryTest(unittest.TestCase):
    def run_task(self, first, second="", first_status=1, second_status=0, task=TASK):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "first.log").write_text(first, encoding="utf-8")
            (root / "second.log").write_text(second, encoding="utf-8")
            fake_gradle = root / "gradlew"
            fake_gradle.write_text(
                "#!/usr/bin/env bash\n"
                "echo \"$*\" >> calls\n"
                "if [[ $(wc -l < calls) == 1 ]]; then\n"
                f"  cat first.log; exit {first_status}\n"
                f"else cat second.log; exit {second_status}; fi\n",
                encoding="utf-8",
            )
            fake_gradle.chmod(0o755)
            sleep = root / "sleep"
            sleep.write_text("#!/usr/bin/env bash\necho \"$*\" >> sleeps\n", encoding="utf-8")
            sleep.chmod(0o755)
            result = subprocess.run(
                ["bash", str(SCRIPT), task], cwd=root,
                env={**os.environ, "PATH": f"{root}:{os.environ['PATH']}"},
                text=True, capture_output=True, check=False,
            )
            calls = (root / "calls").read_text().splitlines() if (root / "calls").exists() else []
            sleeps = (root / "sleeps").read_text().splitlines() if (root / "sleeps").exists() else []
            return result.returncode, calls, sleeps

    def assert_attempts(self, result, status, count, task=TASK):
        self.assertEqual(result, (status, [f"{task} --no-configuration-cache --stacktrace"] * count,
                                  ["30"] if count == 2 else []))

    def test_success_only_once(self):
        self.assert_attempts(self.run_task("BUILD SUCCESSFUL", first_status=0), 0, 1)

    def test_only_exact_dependency_resolution_429_retries_once(self):
        self.assert_attempts(self.run_task(throttled()), 0, 2)
        update = "updateDebugScreenshotTest"
        self.assert_attempts(self.run_task(throttled(update), task=update), 0, 2, update)

    def test_second_failure_still_fails_gate(self):
        self.assert_attempts(self.run_task(throttled(), throttled(), second_status=1), 1, 2)

    def test_visual_failure_never_retries(self):
        self.assert_attempts(self.run_task("AssertionError: screenshot changed\n" + throttled()), 1, 1)
        self.assert_attempts(self.run_task(throttled().replace(
            "Could not resolve all files for configuration ':app:_internal-screenshot-validation-junit-engine'.",
            "There were failing tests.")), 1, 1)

    def test_unrelated_or_multiple_failures_fail_closed(self):
        self.assert_attempts(self.run_task(throttled().replace("429", "404")), 1, 1)
        self.assert_attempts(self.run_task(throttled("compileDebugKotlin")), 1, 1)
        self.assert_attempts(self.run_task(throttled() + throttled()), 1, 1)
        self.assert_attempts(self.run_task("Received status code 429 from server: Too Many Requests"), 1, 1)

    def test_rejects_non_screenshot_task_without_execution(self):
        self.assert_attempts(self.run_task(throttled(), task="assembleRelease"), 2, 0, "assembleRelease")


if __name__ == "__main__":
    unittest.main()
