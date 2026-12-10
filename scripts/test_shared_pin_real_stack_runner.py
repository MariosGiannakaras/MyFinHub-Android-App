import json
import re
import tempfile
import unittest
from pathlib import Path

from run_shared_pin_real_stack import WEB_SHA, FINANCE_WEB_SHA, local_status, require_test_executed, safe_test_failure, safe_transport_diagnostics, safe_finance_stages


class IsolatedRunnerSafetyTest(unittest.TestCase):
    def test_workflow_and_runner_pin_same_immutable_web_sha(self):
        workflow = (Path(__file__).resolve().parent.parent / '.github/workflows/android-shared-pin-real-stack.yml').read_text()
        self.assertRegex(WEB_SHA, r'^[0-9a-f]{40}$')
        self.assertEqual(re.findall(r'(?m)^\s+ref: ([0-9a-f]{40})\s*$', workflow), [WEB_SHA])

    def test_finance_workflow_pins_reviewed_web_sha_and_requires_actual_scenario_marker(self):
        workflow = (Path(__file__).resolve().parent.parent / '.github/workflows/android-finance-parity-real-stack.yml').read_text()
        self.assertEqual(re.findall(r'(?m)^\s+ref: ([0-9a-f]{40})\s*$', workflow), [FINANCE_WEB_SHA])
        self.assertIn("run_shared_pin_real_stack.py isolated-web --finance-parity", workflow)
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp) / "test.xml"
            body = '<testcase name="nativeIndependentLockAgainstRealLocalStack"/>'
            report.write_text(f"<testsuite>{body}</testsuite>")
            with self.assertRaises(RuntimeError):
                require_test_executed(report, finance_parity=True)
            report.write_text(f"<testsuite>{body}<system-out>ISOLATED_FINANCE_PARITY=PASS</system-out></testsuite>")
            require_test_executed(report, finance_parity=True)

    def test_only_exact_loopback_and_distinct_keys(self):
        config = {"API_URL": "http://127.0.0.1:54321", "PUBLISHABLE_KEY": "p" * 30, "SERVICE_ROLE_KEY": "s" * 30}
        self.assertEqual(local_status(json.dumps(config)), ("p" * 30, "s" * 30))
        for url in ("https://production.example", "http://localhost:54321", "http://127.0.0.1:9000",
                    "http://127.0.0.1:54321@production.example", "http://127.0.0.1:54321/path"):
            with self.subTest(url=url), self.assertRaises(RuntimeError):
                local_status(json.dumps({**config, "API_URL": url}))
        with self.assertRaises(RuntimeError):
            local_status(json.dumps({**config, "SERVICE_ROLE_KEY": "p" * 30}))
        with self.assertRaises(RuntimeError):
            local_status(json.dumps({**config, "nested": {"api_url": "https://production.example"}}))
        self.assertEqual(local_status(json.dumps({"nested": config})), ("p" * 30, "s" * 30))

    def test_failure_diagnostic_restricts_stage_and_never_emits_raw_payload(self):
        name = "nativeIndependentLockAgainstRealLocalStack"
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp) / "test.xml"
            report.write_text(
                f'<testsuite><testcase name="{name}"><failure message="java.lang.IllegalStateException: '
                'native challenge: lock request failed (AUTH_REQUIRED, HTTP 401)">'
                'private_fixture_material\nNativeAppLockRealStackTest.kt:274</failure></testcase></testsuite>')
            self.assertEqual(safe_test_failure(report),
                             'Isolated native test stage: native challenge; lock request failed: AUTH_REQUIRED; HTTP 401; source lines 274')
            report.write_text(f'<testsuite><testcase name="{name}"><failure message="private_fixture_material">'
                              'private_fixture_material</failure></testcase></testsuite>')
            self.assertEqual(safe_test_failure(report), 'Isolated native test failed; source lines unknown')
            report.unlink()
            self.assertIsNone(safe_test_failure(report))

    def test_transport_diagnostic_only_accepts_fixed_categories(self):
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp) / "test.xml"
            report.write_text("<testsuite><system-out>ISOLATED_HTTP_TRANSPORT=EOF\n"
                              "ISOLATED_HTTP_TRANSPORT=PRIVATE_TOKEN\n"
                              "ISOLATED_HTTP_TRANSPORT=TIMEOUT\nraw password"
                              "</system-out></testsuite>")
            self.assertEqual(safe_transport_diagnostics(report), ["EOF", "TIMEOUT"])

    def test_finance_stage_diagnostics_never_emit_raw_value(self):
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp) / "test.xml"
            report.write_text("<testsuite><system-out>ISOLATED_FINANCE_STAGE=GROUPS\n"
                              "ISOLATED_FINANCE_STAGE=PRIVATE_VALUE\n"
                              "ISOLATED_FINANCE_STAGE=LOAN_CREATE\n"
                              "ISOLATED_FINANCE_STAGE=GROUP_SPLIT\n"
                              "ISOLATED_FINANCE_STAGE=CYCLE_DENIAL\n"
                              "ISOLATED_FINANCE_STAGE=EXPENSE_ANALYSIS\n"
                              "ISOLATED_FINANCE_STAGE=ANALYSIS_CLEAR\n"
                              "ISOLATED_FINANCE_STAGE=ANALYSIS_MOVE\n"
                              "ISOLATED_FINANCE_STAGE=ANALYSIS_RETIRE\n"
                              "ISOLATED_FINANCE_STAGE=ANALYSIS_PRIVATE</system-out></testsuite>")
            self.assertEqual(safe_finance_stages(report), ["GROUPS", "LOAN_CREATE", "GROUP_SPLIT", "CYCLE_DENIAL", "EXPENSE_ANALYSIS", "ANALYSIS_CLEAR", "ANALYSIS_MOVE", "ANALYSIS_RETIRE"])

    def test_report_must_prove_execution_not_skip_or_empty_suite(self):
        name = "nativeIndependentLockAgainstRealLocalStack"
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp) / "test.xml"
            for body in ("", f'<testcase name="{name}"><skipped/></testcase>',
                         f'<testcase name="{name}"><failure/></testcase>', '<testcase name="other"/>'):
                report.write_text(f"<testsuite>{body}</testsuite>")
                with self.assertRaises(RuntimeError):
                    require_test_executed(report)
            report.write_text(f'<testsuite><testcase name="{name}"/></testsuite>')
            require_test_executed(report)


if __name__ == "__main__":
    unittest.main()

