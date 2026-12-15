"""Synthetic, hermetic tests for the D7 read-only phone preflight."""
import contextlib
import io
import json
import subprocess
import unittest
from unittest.mock import patch

import s24_physical_preflight as preflight


class PhysicalS24PreflightTests(unittest.TestCase):
    def setUp(self):
        self.commands = []
        self.model = "SM-S928B"
        self.manufacturer = "samsung"
        self.installed = True
        self.version_name = "1.0.0-rc12"
        self.version_code = 10011
        self.error = None
        self.path_override = None
        self.dumpsys_override = None
        self.current_user = "0"

    def run_adb(self, args, **kwargs):
        self.commands.append(args)
        self.assertEqual(args[:2], ["adb", "-d"])
        self.assertEqual(kwargs["timeout"], 15)
        self.assertFalse(kwargs["check"])
        safe_queries = {
            ("get-state",): "device",
            ("shell", "getprop", "ro.product.model"): self.model,
            ("shell", "getprop", "ro.product.manufacturer"): self.manufacturer,
            ("shell", "getprop", "ro.build.version.release"): "15",
            ("shell", "settings", "get", "system", "font_scale"): "1.2",
            ("shell", "am", "get-current-user"): self.current_user,
            ("shell", "pm", "path", preflight.PACKAGE):
                "package:/data/app/redacted/base.apk" if self.installed else "",
            ("shell", "dumpsys", "package", preflight.PACKAGE):
                f"Packages:\n  Package [{preflight.PACKAGE}]\n"
                f"    versionCode={self.version_code} minSdk=26 targetSdk=36\n"
                f"    versionName={self.version_name}\n"
                "    synthetic-SECRET-PAN=4111111111111111\n",
        }
        self.assertIn(tuple(args[2:]), safe_queries, "Unapproved ADB command")
        if self.path_override is not None:
            safe_queries[("shell", "pm", "path", preflight.PACKAGE)] = self.path_override
        if self.dumpsys_override is not None:
            safe_queries[("shell", "dumpsys", "package", preflight.PACKAGE)] = self.dumpsys_override
        if self.error is not None:
            return subprocess.CompletedProcess(
                args=args, returncode=1, stdout="", stderr=self.error,
            )
        return subprocess.CompletedProcess(
            args=args, returncode=0, stdout=safe_queries[tuple(args[2:])], stderr="",
        )

    def check(self, expected_version_code=None):
        with patch.object(preflight.shutil, "which", return_value="/usr/bin/adb"):
            with patch.object(preflight.subprocess, "run", side_effect=self.run_adb):
                return preflight.inspect(expected_version_code=expected_version_code)

    def test_old_rc12_reports_insufficient_build_and_never_claims_acceptance(self):
        result = self.check()
        self.assertEqual(result["version_code"], 10011)
        self.assertEqual(result["candidate_check"], "older_than_published_1.0.5")
        self.assertEqual(result["physical_acceptance"], "not_assessed")
        self.assertEqual(result["play_protect"], "not_assessed")
        exported = json.dumps(result)
        self.assertNotIn("SECRET", exported)
        self.assertNotIn("4111111111111111", exported)
        self.assertNotIn("/data/app", exported)
        self.assertTrue(all(cmd[:2] == ["adb", "-d"] for cmd in self.commands))
        self.assertFalse(any("install" in cmd or "pull" in cmd or "put" in cmd for cmd in self.commands))

    def test_latest_stable_published_version_still_requires_independent_verification(self):
        self.version_code = 10041
        self.version_name = "1.0.5"
        result = self.check()
        self.assertEqual(
            result["candidate_check"], "published_1.0.5_version_only_requires_signer_and_owner_verification",
        )
        self.assertEqual(result["physical_acceptance"], "not_assessed")
        self.assertEqual(result["play_protect"], "not_assessed")
        self.assertNotIn("signer_verified", result)

    def test_expected_candidate_exact_version_matches_without_claiming_acceptance(self):
        self.version_code = 10041
        self.version_name = "1.0.5"
        result = self.check(expected_version_code=10041)
        self.assertEqual(result["expected_version_code"], 10041)
        self.assertIs(result["candidate_version_matches_expected"], True)
        self.assertEqual(
            result["candidate_check"],
            "published_1.0.5_version_only_requires_signer_and_owner_verification",
        )
        self.assertEqual(result["physical_acceptance"], "not_assessed")
        self.assertEqual(result["play_protect"], "not_assessed")
        self.assertNotIn("signer_verified", result)

    def test_expected_candidate_mismatch_does_not_claim_acceptance(self):
        self.version_code = 10018
        self.version_name = "1.0.0-rc19"
        result = self.check(expected_version_code=10019)
        self.assertEqual(result["version_code"], 10018)
        self.assertIs(result["candidate_version_matches_expected"], False)
        self.assertEqual(result["physical_acceptance"], "not_assessed")


    def test_older_published_release_names_are_known_but_not_latest(self):
        for code, name in (
            (10012, "1.0.0-rc13"),
            (10013, "1.0.0-rc14"),
            (10014, "1.0.0-rc15"),
            (10015, "1.0.0-rc16"),
            (10016, "1.0.0-rc17"),
            (10017, "1.0.0-rc18"),
            (10018, "1.0.0-rc19"),
            (10019, "1.0.0-rc20"),
            (10020, "1.0.0-rc21"),
            (10021, "1.0.0-rc22"),
            (10022, "1.0.0-rc23"),
            (10023, "1.0.0-rc24"),
            (10032, "1.0.0-rc33"),
            (10033, "1.0.0-rc34"),
            (10034, "1.0.0-rc35"),
            (10035, "1.0.0-rc36"),
            (10036, "1.0.0"),
        ):
            with self.subTest(code=code):
                self.version_code = code
                self.version_name = name
                result = self.check(expected_version_code=code)
                self.assertEqual(result["candidate_check"], "older_than_published_1.0.5")
                self.assertIs(result["candidate_version_matches_expected"], True)
                self.assertEqual(result["physical_acceptance"], "not_assessed")
                self.assertEqual(result["play_protect"], "not_assessed")

    def test_spoofed_known_published_release_name_fails_expected_code(self):
        for code, name in preflight.PUBLISHED_RELEASE_VERSION_NAMES.items():
            if code <= preflight.LAST_KNOWN_SIGNED_VERSION_CODE:
                continue
            with self.subTest(code=code):
                self.version_code = code
                self.version_name = name + "-untrusted"
                result = self.check(expected_version_code=code)
                self.assertEqual(
                    result["candidate_check"],
                    "unrecognized_build_requires_source_and_signer_verification",
                )
                self.assertIs(result["candidate_version_matches_expected"], False)
                self.assertEqual(result["physical_acceptance"], "not_assessed")
                self.assertEqual(result["play_protect"], "not_assessed")

    def test_spoofed_rc13_name_fails_exact_expected_code_match(self):
        self.version_code = 10012
        self.version_name = "1.0.0-rc13-fake"
        result = self.check(expected_version_code=10012)
        self.assertEqual(result["candidate_check"], "unrecognized_build_requires_source_and_signer_verification")
        self.assertIs(result["candidate_version_matches_expected"], False)
        self.assertEqual(result["physical_acceptance"], "not_assessed")

    def test_unknown_future_version_requires_independent_release_verification(self):
        self.version_code = 10041 + 1
        self.version_name = "1.0.6"
        result = self.check()
        self.assertEqual(result["candidate_check"], "newer_build_requires_source_and_signer_verification")
        self.assertEqual(result["physical_acceptance"], "not_assessed")
        self.assertEqual(result["play_protect"], "not_assessed")
        # Future versions cannot pass the expected-code gate until the
        # verified signed release metadata has been added to the allowlist.
        expected = self.check(expected_version_code=10041 + 1)
        self.assertIs(expected["candidate_version_matches_expected"], False)

    def test_rc18_through_stable_published_tags_remain_version_only_evidence(self):
        for code, name in ((10017, "1.0.0-rc18"), (10018, "1.0.0-rc19"), (10019, "1.0.0-rc20"), (10020, "1.0.0-rc21"), (10021, "1.0.0-rc22"), (10022, "1.0.0-rc23"), (10023, "1.0.0-rc24"), (10024, "1.0.0-rc25"), (10025, "1.0.0-rc26"), (10026, "1.0.0-rc27"), (10027, "1.0.0-rc28"), (10028, "1.0.0-rc29"), (10029, "1.0.0-rc30"), (10030, "1.0.0-rc31"), (10031, "1.0.0-rc32"), (10032, "1.0.0-rc33"), (10033, "1.0.0-rc34"), (10034, "1.0.0-rc35"), (10035, "1.0.0-rc36"), (10036, "1.0.0"), (10037, "1.0.1"), (10038, "1.0.2"), (10039, "1.0.3"), (10040, "1.0.4"), (10041, "1.0.5")):
            with self.subTest(code=code):
                self.version_code = code
                self.version_name = name
                result = self.check(expected_version_code=code)
                self.assertIs(result["candidate_version_matches_expected"], True)
                self.assertEqual(result["play_protect"], "not_assessed")
                self.assertEqual(result["physical_acceptance"], "not_assessed")
                self.assertNotIn("signer_verified", result)

    def test_expected_rc13_spoofed_name_exits_nonzero(self):
        self.version_code = 10012
        self.version_name = "1.0.0-rc13-fake"
        result = self.check(expected_version_code=10012)
        with patch.object(preflight, "inspect", return_value=result):
            with contextlib.redirect_stdout(io.StringIO()) as stdout, contextlib.redirect_stderr(io.StringIO()) as stderr:
                self.assertEqual(preflight.main(["--json", "--expected-version-code", "10012"]), 2)
        self.assertEqual(stdout.getvalue(), "")
        self.assertNotIn("1.0.0-rc13-fake", stderr.getvalue())

    def test_uninstalled_expected_candidate_is_explicitly_not_a_match(self):
        self.installed = False
        result = self.check(expected_version_code=10012)
        self.assertEqual(result["installation"], "not_found")
        self.assertEqual(result["expected_version_code"], 10012)
        self.assertIs(result["candidate_version_matches_expected"], False)
        self.assertNotIn("version_code", result)

    def test_invalid_expected_candidate_fails_without_running_adb(self):
        for invalid in (10011, 0, -1, True, "10012", 10**19):
            with self.subTest(value=invalid):
                with self.assertRaisesRegex(preflight.PreflightError, "newer than rc12"):
                    self.check(expected_version_code=invalid)
        self.assertEqual(self.commands, [])

    def test_different_physical_phone_is_rejected_before_app_inspection(self):
        self.model = "SM-S926B"
        with self.assertRaisesRegex(preflight.PreflightError, "not the supported"):
            self.check()
        self.assertFalse(any("dumpsys" in cmd for cmd in self.commands))

    def test_non_samsung_identity_is_rejected(self):
        self.manufacturer = "other"
        with self.assertRaises(preflight.PreflightError):
            self.check()

    def test_not_installed_does_not_invent_version_or_acceptance(self):
        self.installed = False
        result = self.check()
        self.assertEqual(result["installation"], "not_found")
        self.assertEqual(result["candidate_check"], "not_installed")
        self.assertEqual(result["physical_acceptance"], "not_assessed")
        self.assertEqual(result["play_protect"], "not_assessed")
        self.assertNotIn("version_code", result)

    def test_invalid_package_version_is_rejected(self):
        self.version_name = "bad version"
        with self.assertRaisesRegex(preflight.PreflightError, "not valid"):
            self.check()

    def test_package_version_is_scoped_to_exact_package_not_first_unrelated_version(self):
        self.dumpsys_override = (
            "Packages:\n  Package [com.unrelated.app]\n"
            "    versionCode=99999 minSdk=24\n    versionName=not-myfinhub\n"
            f"  Package [{preflight.PACKAGE}]\n"
            "    versionCode=10016 minSdk=26\n    versionName=1.0.0-rc17\n"
        )
        result = self.check()
        self.assertEqual(result["version_code"], 10016)
        self.assertEqual(
            result["candidate_check"], "older_than_published_1.0.5",
        )

    def _sms_dump(self, rows):
        self.dumpsys_override = (
            f"Packages:\n  Package [{preflight.PACKAGE}]\n"
            "    versionCode=10032 minSdk=26 targetSdk=37\n"
            "    versionName=1.0.0-rc33\n"
            + rows
        )

    def test_sms_grants_only_current_user_and_exact_permissions(self):
        self.current_user = "10"
        self._sms_dump(
            "    User 0: installed=true\n"
            "      runtime permissions:\n"
            "        android.permission.RECEIVE_SMS: granted=false, flags=[USER_SET]\n"
            "    User 10: installed=true\n"
            "      runtime permissions:\n"
            "        android.permission.RECEIVE_SMS: granted=true, flags=[SECRET]\n"
            "        android.permission.READ_SMS: granted=false, flags=[USER_SET]\n"
            "        android.permission.POST_NOTIFICATIONS: granted=true, flags=[]\n"
            "        android.permission.SEND_SMS: granted=true, flags=[]\n"
            "      other section:\n"
            "        android.permission.READ_SMS: granted=true\n"
            "    User 11: installed=true\n"
            "      runtime permissions:\n"
            "        android.permission.READ_SMS: granted=true\n"
        )
        result = self.check(10032)
        self.assertEqual(result["sms_runtime_permissions"], {
            "android.permission.RECEIVE_SMS": "granted",
            "android.permission.READ_SMS": "denied",
            "android.permission.POST_NOTIFICATIONS": "granted",
        })
        self.assertEqual(result["sms_installer_eligibility"], "not_assessed")
        self.assertEqual(result["sms_consent_delivery_recovery_notification_channel"], "not_assessed")
        self.assertNotIn("SECRET", json.dumps(result))
        self.assertNotIn("SEND_SMS", json.dumps(result))

    def test_sms_missing_or_duplicate_rows_do_not_infer_denial_or_grant(self):
        self._sms_dump(
            "    User 0: installed=true\n"
            "      runtime permissions:\n"
            "        android.permission.RECEIVE_SMS: granted=true\n"
            "        android.permission.RECEIVE_SMS: granted=false\n"
            "        android.permission.READ_SMS: granted=maybe\n"
            "        android.permission.POST_NOTIFICATIONS: granted=true\n"
        )
        self.assertEqual(list(self.check()["sms_runtime_permissions"].values()),
                         ["not_observed", "not_observed", "granted"])

    def test_sms_invalid_or_absent_current_user_does_not_use_other_user(self):
        self._sms_dump(
            "    User 0: installed=true\n"
            "      runtime permissions:\n"
            "        android.permission.RECEIVE_SMS: granted=true\n"
        )
        for user in ("10", "SECRET", "", "0\n10"):
            with self.subTest(user=user):
                self.current_user = user
                result = self.check()
                self.assertEqual(set(result["sms_runtime_permissions"].values()), {"not_observed"})
                self.assertNotIn("SECRET", json.dumps(result))

    def test_sms_duplicate_user_or_runtime_section_is_ambiguous(self):
        for rows in (
            "    User 0: installed=true\n      runtime permissions:\n"
            "        android.permission.RECEIVE_SMS: granted=true\n"
            "    User 0: installed=true\n      runtime permissions:\n"
            "        android.permission.RECEIVE_SMS: granted=true\n",
            "    User 0: installed=true\n      runtime permissions:\n"
            "        android.permission.RECEIVE_SMS: granted=true\n"
            "      runtime permissions:\n"
            "        android.permission.RECEIVE_SMS: granted=true\n",
        ):
            with self.subTest(rows=rows):
                self._sms_dump(rows)
                self.assertEqual(set(self.check()["sms_runtime_permissions"].values()), {"not_observed"})

    def test_missing_exact_package_section_fails_closed(self):
        self.dumpsys_override = (
            "Packages:\n  Package [com.unrelated.app]\n"
            "    versionCode=10013 minSdk=26\n    versionName=1.0.0-rc14\n"
        )
        with self.assertRaisesRegex(preflight.PreflightError, "identity"):
            self.check()

    def test_duplicate_exact_package_sections_fail_closed(self):
        section = (
            f"  Package [{preflight.PACKAGE}]\n"
            "    versionCode=10012 minSdk=26\n    versionName=1.0.0-rc13\n"
        )
        self.dumpsys_override = "Packages:\n" + section + section
        with self.assertRaisesRegex(preflight.PreflightError, "identity"):
            self.check()

    def test_duplicate_version_fields_fail_closed(self):
        self.dumpsys_override = (
            f"Packages:\n  Package [{preflight.PACKAGE}]\n"
            "    versionCode=10012 minSdk=26\n    versionCode=10013 minSdk=26\n"
            "    versionName=1.0.0-rc13\n"
        )
        with self.assertRaisesRegex(preflight.PreflightError, "not readable"):
            self.check()

    def test_malformed_pm_path_does_not_masquerade_as_not_installed(self):
        self.path_override = "Error: permission denied for package"
        with self.assertRaisesRegex(preflight.PreflightError, "path was not readable"):
            self.check()
        self.assertFalse(any("dumpsys" in cmd for cmd in self.commands))

    def test_adb_failure_never_leaks_raw_stderr_or_credential(self):
        self.error = "Bearer top-secret-credential"
        with self.assertRaises(preflight.PreflightError) as ctx:
            self.check()
        self.assertNotIn("top-secret", str(ctx.exception))

    def test_missing_adb_returns_private_data_free_error(self):
        with patch.object(preflight.shutil, "which", return_value=None):
            with self.assertRaisesRegex(preflight.PreflightError, "not installed"):
                preflight.inspect()

    def test_cli_exact_candidate_mismatch_is_nonzero_and_emits_no_data(self):
        stdout = io.StringIO()
        stderr = io.StringIO()
        with patch.object(preflight, "inspect", return_value={
            "candidate_version_matches_expected": False,
            "version_name": "synthetic-SECRET",
        }) as inspected:
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                self.assertEqual(
                    preflight.main(["--json", "--expected-version-code", "10012"]), 2
                )
        inspected.assert_called_once_with(expected_version_code=10012)
        self.assertEqual(stdout.getvalue(), "")
        self.assertNotIn("SECRET", stderr.getvalue())

    def test_cli_rejects_old_or_malformed_expected_version(self):
        for invalid in ("10011", "0", "-12", "+10012", "abc", "9" * 19):
            with self.subTest(value=invalid):
                with contextlib.redirect_stderr(io.StringIO()):
                    with self.assertRaises(SystemExit) as ctx:
                        preflight.main(["--expected-version-code", invalid])
                    self.assertEqual(ctx.exception.code, 2)

    def test_cli_json_output_only_contains_whitelisted_fields(self):
        sink = io.StringIO()
        with patch.object(preflight, "inspect", return_value={
            "version_name": "1.0.0-rc12",
            "physical_acceptance": "not_assessed",
        }):
            with contextlib.redirect_stdout(sink):
                self.assertEqual(preflight.main(["--json"]), 0)
        self.assertEqual(json.loads(sink.getvalue())["physical_acceptance"], "not_assessed")


if __name__ == "__main__":
    unittest.main()
