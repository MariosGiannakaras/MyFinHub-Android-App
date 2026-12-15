import hashlib
import json
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from audit_play_protect_apk import (AuditError, RELEASES, UNATTENDED_INSTALL_PERMISSION, apk_check,
                                   metadata_check, report, validate_zip, signer_digests, zip_diff,
                                   receipt_provider_check, bank_sms_receiver_check, PRIVATE_SMS_PERMISSIONS, PRIVATE_SMS_RECOVERY_PERMISSIONS)


class PublishedApkAuditTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def apk(self, prefix=b"", traversal=False):
        file = self.root / "mock.apk"
        with zipfile.ZipFile(file, "w", zipfile.ZIP_DEFLATED) as z:
            z.writestr("AndroidManifest.xml", "x")
            z.writestr("classes.dex", "d")
            if traversal:
                z.writestr("../escape", "bad")
        if prefix:
            file.write_bytes(prefix + file.read_bytes())
        return file

    def test_v3_apksigner_certificate_line(self):
        value = "a" * 64
        self.assertEqual([value], signer_digests(
            "V3.0 Signer: certificate SHA-256 digest: " + value + "\n"
            + "V3.0 Signer: public key SHA-256 digest: " + "b" * 64))

    def test_legacy_apksigner_certificate_line(self):
        value = "c" * 64
        self.assertEqual([value], signer_digests(
            "Signer #1 certificate SHA-256 digest: " + value))

    def test_valid_archive(self):
        self.assertEqual(1, validate_zip(self.apk())[1])

    def test_nonstandard_prefix_rejected(self):
        with self.assertRaises(AuditError):
            validate_zip(self.apk(prefix=b"BAD"))

    def test_traversal_rejected(self):
        with self.assertRaises(AuditError):
            validate_zip(self.apk(traversal=True))

    def test_release_metadata_rejects_changed_bytes(self):
        file = self.apk()
        digest = hashlib.sha256(file.read_bytes()).hexdigest()
        metadata = self.root / "metadata.json"
        metadata.write_text(json.dumps({
            "version_name": "1.0.0-rc16", "version_code": 10015,
            "direct_apk_size_bytes": file.stat().st_size, "direct_apk_sha256": digest,
            "signer_certificate_sha256": "a" * 64,
        }))
        release = ("1.0.0-rc16", 10015, digest)
        self.assertEqual(digest, metadata_check(file, metadata, release)[0])
        file.write_bytes(file.read_bytes() + b"tampered")
        with self.assertRaises(AuditError):
            metadata_check(file, metadata, release)

    def test_zip_diff_detects_changed_dex_without_executing_it(self):
        old = self.apk()
        new = self.root / "new.apk"
        with zipfile.ZipFile(new, "w", zipfile.ZIP_DEFLATED) as z:
            z.writestr("AndroidManifest.xml", "x")
            z.writestr("classes.dex", "different-dex")
        difference = zip_diff(old, new)
        self.assertEqual(["classes.dex"], difference["changed"])
        self.assertEqual([], difference["added"])
        self.assertEqual([], difference["removed"])

    def test_hardened_release_rejects_unattended_install_permission(self):
        for label in ("rc18", "rc20", "rc21", "rc22", "rc23", "rc24", "rc25", "rc26", "rc27", "rc28", "rc29", "rc30", "rc31", "rc32", "rc33", "rc34", "rc35", "rc36"):
            name, code, _ = RELEASES[label]
            badging = f"package: name='app.myfinhub.android' versionCode='{code}' versionName='{name}'"
            if label in ("rc26", "rc27", "rc28", "rc29", "rc30", "rc31", "rc32", "rc33", "rc34", "rc35", "rc36"):
                badging += "\nsdkVersion:'26'\ntargetSdkVersion:'37'\n"
            permissions = f"uses-permission: name='{UNATTENDED_INSTALL_PERMISSION}'"
            with self.subTest(label=label), patch("audit_play_protect_apk.run", side_effect=[badging, permissions]):
                with self.assertRaisesRegex(AuditError, "Unexpected dangerous APK permissions"):
                    apk_check(self.apk(), RELEASES[label], "a" * 64, "aapt", "apksigner")

    def test_historical_rc17_retains_permission_evidence(self):
        name, code, _ = RELEASES["rc17"]
        badging = f"package: name='app.myfinhub.android' versionCode='{code}' versionName='{name}'"
        permissions = f"uses-permission: name='{UNATTENDED_INSTALL_PERMISSION}'"
        signer = "a" * 64
        with patch("audit_play_protect_apk.run", side_effect=[
            badging, permissions, "Signer #1 certificate SHA-256 digest: " + signer,
        ]):
            self.assertEqual((signer, [UNATTENDED_INSTALL_PERMISSION]),
                             apk_check(self.apk(), RELEASES["rc17"], signer, "aapt", "apksigner"))

    def test_report_labels_actual_compared_releases(self):
        a = {"signer": "a" * 64, "perms": [], "version": "1.0.0-rc18", "size": 1,
             "entries": 2, "dex": 1, "digest": "a" * 64}
        b = {**a, "version": "1.0.0-rc22", "digest": "b" * 64}
        text = report(a, b)
        self.assertIn("rc18 versus rc22", text)
        self.assertIn("rc22 SHA-256: " + "b" * 64, text)
        self.assertIn("cannot determine malware absence", text)

    def test_receipt_provider_is_private_and_grant_scoped(self):
        xml = """    E: provider (line=42)
      A: android:name(0x01010003)="androidx.core.content.FileProvider" (Raw: "androidx.core.content.FileProvider")
      A: android:authorities(0x01010018)="app.myfinhub.android.receipt" (Raw: "app.myfinhub.android.receipt")
      A: android:exported(0x01010010)=(type 0x12)0x0
      A: android:grantUriPermissions(0x0101001b)=(type 0x12)0xffffffff
      E: meta-data (line=44)
        A: android:name(0x01010003)="android.support.FILE_PROVIDER_PATHS"
    E: receiver (line=48)
"""
        receipt_provider_check(xml)
        for invalid in (
            xml.replace("0x0\n", "0xffffffff\n"),
            xml.replace("0xffffffff", "0x0"),
            xml.replace(".receipt", ".wrong"),
            xml.replace("androidx.core.content.FileProvider", "untrusted.Provider"),
            xml + xml,
        ):
            with self.subTest(invalid=invalid), self.assertRaises(AuditError):
                receipt_provider_check(invalid)

    def test_rc23_permissions_must_match_rc22(self):
        a = {"signer": "a" * 64, "perms": ["android.permission.INTERNET"],
             "version": "1.0.0-rc22", "size": 1, "entries": 2,
             "dex": 1, "digest": "a" * 64}
        b = {**a, "version": "1.0.0-rc23"}
        self.assertIn("Added permissions: none", report(a, b))
        with self.assertRaisesRegex(AuditError, "permission set differs"):
            report(a, {**b, "perms": a["perms"] + ["android.permission.CAMERA"]})

    def test_rc24_permissions_and_executable_delta(self):
        a = {"signer": "a" * 64, "perms": ["android.permission.INTERNET"],
             "version": "1.0.0-rc23", "size": 1, "entries": 2,
             "dex": 1, "digest": "a" * 64}
        b = {**a, "version": "1.0.0-rc24"}
        diff = {"added": [], "removed": [], "changed": ["classes.dex"]}
        self.assertIn("Added permissions: none", report(a, b, diff))
        with self.assertRaisesRegex(AuditError, "permission set differs"):
            report(a, {**b, "perms": a["perms"] + ["android.permission.CAMERA"]}, diff)
        for unverified in (None, {**diff, "changed": ["AndroidManifest.xml"]}):
            with self.subTest(diff=unverified):
                with self.assertRaisesRegex(AuditError, "executable DEX delta"):
                    report(a, b, unverified)

    def test_rc25_only_approved_camera_permission_and_executable_delta(self):
        a = {"signer": "a" * 64, "perms": ["android.permission.INTERNET"],
             "version": "1.0.0-rc24", "size": 1, "entries": 2,
             "dex": 1, "digest": "a" * 64}
        b = {**a, "version": "1.0.0-rc25", "perms": a["perms"] + ["android.permission.CAMERA"]}
        diff = {"added": [], "removed": [], "changed": ["classes.dex"]}
        self.assertIn("Added permissions: android.permission.CAMERA", report(a, b, diff))
        for invalid in (a["perms"], b["perms"] + ["android.permission.RECORD_AUDIO"],
                        ["android.permission.CAMERA"]):
            with self.subTest(perms=invalid):
                with self.assertRaisesRegex(AuditError, "permission delta must be exactly CAMERA"):
                    report(a, {**b, "perms": invalid}, diff)
        for unverified in (None, {**diff, "changed": ["AndroidManifest.xml"]}):
            with self.subTest(diff=unverified):
                with self.assertRaisesRegex(AuditError, "executable DEX delta"):
                    report(a, b, unverified)

    def test_rc26_unchanged_permissions_and_executable_delta(self):
        a = {"signer": "a" * 64, "perms": ["android.permission.INTERNET", "android.permission.CAMERA"],
             "version": "1.0.0-rc25", "size": 1, "entries": 2,
             "dex": 1, "digest": "a" * 64}
        b = {**a, "version": "1.0.0-rc26"}
        diff = {"added": [], "removed": [], "changed": ["classes.dex"]}
        self.assertIn("Added permissions: none", report(a, b, diff))
        for perms in ([], a["perms"] + ["android.permission.READ_SMS"]):
            with self.assertRaisesRegex(AuditError, "permission set differs"):
                report(a, {**b, "perms": perms}, diff)
        with self.assertRaisesRegex(AuditError, "executable DEX delta"):
            report(a, b, {**diff, "changed": ["AndroidManifest.xml"]})

    def test_rc26_rejects_wrong_or_missing_packaged_sdk(self):
        name, code, _ = RELEASES["rc26"]
        badging = f"package: name='app.myfinhub.android' versionCode='{code}' versionName='{name}'"
        for suffix in ("", "\nsdkVersion:'26'\ntargetSdkVersion:'36'\n", "\nsdkVersion:'27'\ntargetSdkVersion:'37'\n"):
            with self.subTest(suffix=suffix), patch("audit_play_protect_apk.run", return_value=badging+suffix):
                with self.assertRaisesRegex(AuditError, "SDK declaration mismatch"):
                    apk_check(self.apk(), RELEASES["rc26"], "a" * 64, "aapt", "apksigner")

    def test_rc27_receiver_and_exact_permission_delta(self):
        xml = """    E: receiver (line=42)
      A: android:name(0x01010003)="app.myfinhub.android.feature.bankalert.BankSmsReceiver"
      A: android:permission(0x01010006)="android.permission.BROADCAST_SMS"
      A: android:exported(0x01010010)=(type 0x12)0xffffffff
      E: intent-filter (line=43)
        E: action (line=44)
          A: android:name(0x01010003)="android.provider.Telephony.SMS_RECEIVED"
    E: receiver (line=48)
"""
        bank_sms_receiver_check(xml)
        for invalid in (xml.replace("BROADCAST_SMS", "RECEIVE_SMS"),
                        xml.replace("0xffffffff", "0x0"),
                        xml.replace("SMS_RECEIVED", "SMS_DELIVER"), xml + xml):
            with self.subTest(invalid=invalid), self.assertRaises(AuditError):
                bank_sms_receiver_check(invalid)
        old = {"signer": "a" * 64, "perms": sorted(PRIVATE_SMS_PERMISSIONS - {
            "android.permission.RECEIVE_SMS", "android.permission.POST_NOTIFICATIONS"}),
            "version": "1.0.0-rc26", "size": 1, "entries": 2, "dex": 1, "digest": "a" * 64}
        new = {**old, "version": "1.0.0-rc27", "perms": sorted(PRIVATE_SMS_PERMISSIONS)}
        diff = {"added": [], "removed": [], "changed": ["classes.dex"]}
        self.assertIn("Added permissions: android.permission.POST_NOTIFICATIONS, android.permission.RECEIVE_SMS",
                      report(old, new, diff))
        with self.assertRaisesRegex(AuditError, "permission delta must be exactly"):
            report(old, {**new, "perms": new["perms"] + ["android.permission.READ_SMS"]}, diff)
        with self.assertRaisesRegex(AuditError, "executable DEX delta"):
            report(old, new, {**diff, "changed": ["AndroidManifest.xml"]})

    def test_rc27_nine_permissions_only_historical_receive_sms_still_forbidden(self):
        for label in ("rc26", "rc27"):
            name, code, _ = RELEASES[label]
            badging = f"package: name='app.myfinhub.android' versionCode='{code}' versionName='{name}'\nsdkVersion:'26'\ntargetSdkVersion:'37'\n"
            if label == "rc26":
                with patch("audit_play_protect_apk.run", side_effect=[badging, "uses-permission: name='android.permission.RECEIVE_SMS'"]):
                    with self.assertRaisesRegex(AuditError, "Unexpected dangerous"):
                        apk_check(self.apk(), RELEASES[label], "a" * 64, "aapt", "apksigner")
            else:
                perms = PRIVATE_SMS_PERMISSIONS - {"android.permission.POST_NOTIFICATIONS"}
                dump = "\n".join(f"uses-permission: name='{permission}'" for permission in perms)
                with patch("audit_play_protect_apk.run", side_effect=[badging, dump]):
                    with self.assertRaisesRegex(AuditError, "exactly the approved nine"):
                        apk_check(self.apk(), RELEASES[label], "a" * 64, "aapt", "apksigner")

    def test_rc28_exact_recovery_permission_delta_and_receiver(self):
        signer = "a" * 64
        old = {"signer": signer, "perms": sorted(PRIVATE_SMS_PERMISSIONS),
               "version": "1.0.0-rc27", "size": 1, "entries": 2, "dex": 1, "digest": "a" * 64}
        new = {**old, "version": "1.0.0-rc28", "perms": sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS)}
        diff = {"added": [], "removed": [], "changed": ["classes.dex"]}
        self.assertIn("Added permissions: android.permission.READ_SMS", report(old, new, diff))
        for invalid in (old["perms"], new["perms"] + ["android.permission.SEND_SMS"],
                        sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS - {"android.permission.RECEIVE_SMS"})):
            with self.subTest(invalid=invalid), self.assertRaisesRegex(AuditError, "permission delta must be exactly"):
                report(old, {**new, "perms": invalid}, diff)
        with self.assertRaisesRegex(AuditError, "executable DEX delta"):
            report(old, new, {**diff, "changed": ["AndroidManifest.xml"]})

        def badging(label):
            name, code, _ = RELEASES[label]
            return f"package: name='app.myfinhub.android' versionCode='{code}' versionName='{name}'\nsdkVersion:'26'\ntargetSdkVersion:'37'\n"

        def dump(perms):
            return "\n".join(f"uses-permission: name='{permission}'" for permission in sorted(perms))

        with patch("audit_play_protect_apk.run", side_effect=[
            badging("rc28"), dump(PRIVATE_SMS_RECOVERY_PERMISSIONS), "manifest",
            "Signer #1 certificate SHA-256 digest: " + signer,
        ]), patch("audit_play_protect_apk.receipt_provider_check") as provider, patch("audit_play_protect_apk.bank_sms_receiver_check") as receiver:
            self.assertEqual((signer, sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS)),
                             apk_check(self.apk(), RELEASES["rc28"], signer, "aapt", "apksigner"))
            provider.assert_called_once_with("manifest")
            receiver.assert_called_once_with("manifest")
        for perms, message in ((PRIVATE_SMS_PERMISSIONS, "exactly the approved ten"),
                               (PRIVATE_SMS_RECOVERY_PERMISSIONS | {"android.permission.SEND_SMS"}, "Unexpected dangerous"),
                               (PRIVATE_SMS_RECOVERY_PERMISSIONS - {"android.permission.RECEIVE_SMS"}, "exactly the approved ten")):
            with self.subTest(perms=perms), patch("audit_play_protect_apk.run", side_effect=[badging("rc28"), dump(perms)]):
                with self.assertRaisesRegex(AuditError, message):
                    apk_check(self.apk(), RELEASES["rc28"], signer, "aapt", "apksigner")
        for label in ("rc26", "rc27"):
            with self.subTest(label=label), patch("audit_play_protect_apk.run", side_effect=[badging(label), dump(PRIVATE_SMS_RECOVERY_PERMISSIONS)]):
                with self.assertRaisesRegex(AuditError, "Unexpected dangerous"):
                    apk_check(self.apk(), RELEASES[label], signer, "aapt", "apksigner")

    def test_rc29_same_permissions_and_executable_delta(self):
        signer = "a" * 64
        old = {"signer": signer, "perms": sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS),
               "version": "1.0.0-rc28", "size": 1, "entries": 2, "dex": 1, "digest": "a" * 64}
        new = {**old, "version": "1.0.0-rc29", "digest": "b" * 64}
        diff = {"added": [], "removed": [], "changed": ["classes.dex"]}
        self.assertIn("Added permissions: none", report(old, new, diff))
        with self.assertRaisesRegex(AuditError, "permission set differs"):
            report(old, {**new, "perms": sorted(PRIVATE_SMS_PERMISSIONS)}, diff)
        with self.assertRaisesRegex(AuditError, "executable DEX delta"):
            report(old, new, {**diff, "changed": ["AndroidManifest.xml"]})
        name, code, _ = RELEASES["rc29"]
        badging = f"package: name='app.myfinhub.android' versionCode='{code}' versionName='{name}'\nsdkVersion:'26'\ntargetSdkVersion:'37'\n"
        dump = lambda perms: "\n".join(f"uses-permission: name='{permission}'" for permission in sorted(perms))
        with patch("audit_play_protect_apk.run", side_effect=[
            badging, dump(PRIVATE_SMS_RECOVERY_PERMISSIONS), "manifest",
            "Signer #1 certificate SHA-256 digest: " + signer,
        ]), patch("audit_play_protect_apk.receipt_provider_check") as provider, patch("audit_play_protect_apk.bank_sms_receiver_check") as receiver:
            self.assertEqual((signer, sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS)),
                             apk_check(self.apk(), RELEASES["rc29"], signer, "aapt", "apksigner"))
            provider.assert_called_once_with("manifest")
            receiver.assert_called_once_with("manifest")
        for perms in (PRIVATE_SMS_PERMISSIONS, PRIVATE_SMS_RECOVERY_PERMISSIONS | {"android.permission.SEND_SMS"}):
            with self.subTest(perms=perms), patch("audit_play_protect_apk.run", side_effect=[badging, dump(perms)]):
                with self.assertRaises(AuditError):
                    apk_check(self.apk(), RELEASES["rc29"], signer, "aapt", "apksigner")

    def test_rc30_same_permissions_and_executable_delta(self):
        signer = "a" * 64
        old = {"signer": signer, "perms": sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS),
               "version": "1.0.0-rc29", "size": 1, "entries": 2, "dex": 1, "digest": "a" * 64}
        new = {**old, "version": "1.0.0-rc30", "digest": "b" * 64}
        diff = {"added": [], "removed": [], "changed": ["classes.dex"]}
        self.assertIn("Added permissions: none", report(old, new, diff))
        with self.assertRaisesRegex(AuditError, "permission set differs"):
            report(old, {**new, "perms": sorted(PRIVATE_SMS_PERMISSIONS)}, diff)
        with self.assertRaisesRegex(AuditError, "executable DEX delta"):
            report(old, new, {**diff, "changed": ["AndroidManifest.xml"]})
        name, code, _ = RELEASES["rc30"]
        badging = f"package: name='app.myfinhub.android' versionCode='{code}' versionName='{name}'\nsdkVersion:'26'\ntargetSdkVersion:'37'\n"
        dump = lambda perms: "\n".join(f"uses-permission: name='{permission}'" for permission in sorted(perms))
        with patch("audit_play_protect_apk.run", side_effect=[
            badging, dump(PRIVATE_SMS_RECOVERY_PERMISSIONS), "manifest",
            "Signer #1 certificate SHA-256 digest: " + signer,
        ]), patch("audit_play_protect_apk.receipt_provider_check") as provider, patch("audit_play_protect_apk.bank_sms_receiver_check") as receiver:
            self.assertEqual((signer, sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS)),
                             apk_check(self.apk(), RELEASES["rc30"], signer, "aapt", "apksigner"))
            provider.assert_called_once_with("manifest")
            receiver.assert_called_once_with("manifest")
        for perms in (PRIVATE_SMS_PERMISSIONS, PRIVATE_SMS_RECOVERY_PERMISSIONS | {"android.permission.SEND_SMS"}):
            with self.subTest(perms=perms), patch("audit_play_protect_apk.run", side_effect=[badging, dump(perms)]):
                with self.assertRaises(AuditError):
                    apk_check(self.apk(), RELEASES["rc30"], signer, "aapt", "apksigner")

    def test_rc31_same_permissions_and_executable_delta(self):
        signer = "a" * 64
        old = {"signer": signer, "perms": sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS),
               "version": "1.0.0-rc30", "size": 1, "entries": 2, "dex": 1, "digest": "a" * 64}
        new = {**old, "version": "1.0.0-rc31", "digest": "b" * 64}
        diff = {"added": [], "removed": [], "changed": ["classes.dex"]}
        self.assertIn("Added permissions: none", report(old, new, diff))
        with self.assertRaisesRegex(AuditError, "permission set differs"):
            report(old, {**new, "perms": sorted(PRIVATE_SMS_PERMISSIONS)}, diff)
        with self.assertRaisesRegex(AuditError, "executable DEX delta"):
            report(old, new, {**diff, "changed": ["AndroidManifest.xml"]})
        name, code, _ = RELEASES["rc31"]
        badging = f"package: name='app.myfinhub.android' versionCode='{code}' versionName='{name}'\nsdkVersion:'26'\ntargetSdkVersion:'37'\n"
        with patch("audit_play_protect_apk.run", return_value=badging.replace("targetSdkVersion:'37'", "targetSdkVersion:'36'")):
            with self.assertRaisesRegex(AuditError, "SDK declaration mismatch"):
                apk_check(self.apk(), RELEASES["rc31"], signer, "aapt", "apksigner")
        dump = lambda perms: "\n".join(f"uses-permission: name='{permission}'" for permission in sorted(perms))
        with patch("audit_play_protect_apk.run", side_effect=[
            badging, dump(PRIVATE_SMS_RECOVERY_PERMISSIONS), "manifest",
            "Signer #1 certificate SHA-256 digest: " + signer,
        ]), patch("audit_play_protect_apk.receipt_provider_check") as provider, patch("audit_play_protect_apk.bank_sms_receiver_check") as receiver:
            self.assertEqual((signer, sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS)),
                             apk_check(self.apk(), RELEASES["rc31"], signer, "aapt", "apksigner"))
            provider.assert_called_once_with("manifest")
            receiver.assert_called_once_with("manifest")
        for perms in (PRIVATE_SMS_PERMISSIONS, PRIVATE_SMS_RECOVERY_PERMISSIONS | {"android.permission.SEND_SMS"}):
            with self.subTest(perms=perms), patch("audit_play_protect_apk.run", side_effect=[badging, dump(perms)]):
                with self.assertRaises(AuditError):
                    apk_check(self.apk(), RELEASES["rc31"], signer, "aapt", "apksigner")

    def test_rc32_same_permissions_and_executable_delta(self):
        signer = "a" * 64
        old = {"signer": signer, "perms": sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS),
               "version": "1.0.0-rc31", "size": 1, "entries": 2, "dex": 1, "digest": "a" * 64}
        new = {**old, "version": "1.0.0-rc32", "digest": "b" * 64}
        diff = {"added": [], "removed": [], "changed": ["classes.dex"]}
        self.assertIn("Added permissions: none", report(old, new, diff))
        with self.assertRaisesRegex(AuditError, "permission set differs"):
            report(old, {**new, "perms": sorted(PRIVATE_SMS_PERMISSIONS)}, diff)
        with self.assertRaisesRegex(AuditError, "executable DEX delta"):
            report(old, new, {**diff, "changed": ["AndroidManifest.xml"]})
        name, code, _ = RELEASES["rc32"]
        badging = f"package: name='app.myfinhub.android' versionCode='{code}' versionName='{name}'\nsdkVersion:'26'\ntargetSdkVersion:'37'\n"
        with patch("audit_play_protect_apk.run", return_value=badging.replace("targetSdkVersion:'37'", "targetSdkVersion:'36'")):
            with self.assertRaisesRegex(AuditError, "SDK declaration mismatch"):
                apk_check(self.apk(), RELEASES["rc32"], signer, "aapt", "apksigner")
        dump = lambda perms: "\n".join(f"uses-permission: name='{permission}'" for permission in sorted(perms))
        with patch("audit_play_protect_apk.run", side_effect=[
            badging, dump(PRIVATE_SMS_RECOVERY_PERMISSIONS), "manifest",
            "Signer #1 certificate SHA-256 digest: " + signer,
        ]), patch("audit_play_protect_apk.receipt_provider_check") as provider, patch("audit_play_protect_apk.bank_sms_receiver_check") as receiver:
            self.assertEqual((signer, sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS)),
                             apk_check(self.apk(), RELEASES["rc32"], signer, "aapt", "apksigner"))
            provider.assert_called_once_with("manifest")
            receiver.assert_called_once_with("manifest")
        for perms in (PRIVATE_SMS_PERMISSIONS, PRIVATE_SMS_RECOVERY_PERMISSIONS | {"android.permission.SEND_SMS"}):
            with self.subTest(perms=perms), patch("audit_play_protect_apk.run", side_effect=[badging, dump(perms)]):
                with self.assertRaises(AuditError):
                    apk_check(self.apk(), RELEASES["rc32"], signer, "aapt", "apksigner")

    def _assert_same_permissions_and_executable_delta(self, older, newer):
        signer = "a" * 64
        old = {"signer": signer, "perms": sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS),
               "version": RELEASES[older][0], "size": 1, "entries": 2, "dex": 1, "digest": "a" * 64}
        new = {**old, "version": RELEASES[newer][0], "digest": "b" * 64}
        diff = {"added": [], "removed": [], "changed": ["classes.dex"]}
        self.assertIn("Added permissions: none", report(old, new, diff))
        with self.assertRaisesRegex(AuditError, "permission set differs"):
            report(old, {**new, "perms": sorted(PRIVATE_SMS_PERMISSIONS)}, diff)
        with self.assertRaisesRegex(AuditError, "executable DEX delta"):
            report(old, new, {**diff, "changed": ["AndroidManifest.xml"]})
        name, code, _ = RELEASES[newer]
        badging = f"package: name='app.myfinhub.android' versionCode='{code}' versionName='{name}'\nsdkVersion:'26'\ntargetSdkVersion:'37'\n"
        with patch("audit_play_protect_apk.run", return_value=badging.replace("targetSdkVersion:'37'", "targetSdkVersion:'36'")):
            with self.assertRaisesRegex(AuditError, "SDK declaration mismatch"):
                apk_check(self.apk(), RELEASES[newer], signer, "aapt", "apksigner")
        dump = lambda perms: "\n".join(f"uses-permission: name='{permission}'" for permission in sorted(perms))
        with patch("audit_play_protect_apk.run", side_effect=[
            badging, dump(PRIVATE_SMS_RECOVERY_PERMISSIONS), "manifest",
            "Signer #1 certificate SHA-256 digest: " + signer,
        ]), patch("audit_play_protect_apk.receipt_provider_check") as provider, patch("audit_play_protect_apk.bank_sms_receiver_check") as receiver:
            self.assertEqual((signer, sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS)),
                             apk_check(self.apk(), RELEASES[newer], signer, "aapt", "apksigner"))
            provider.assert_called_once_with("manifest")
            receiver.assert_called_once_with("manifest")
        for perms in (PRIVATE_SMS_PERMISSIONS, PRIVATE_SMS_RECOVERY_PERMISSIONS | {"android.permission.SEND_SMS"}):
            with self.subTest(perms=perms), patch("audit_play_protect_apk.run", side_effect=[badging, dump(perms)]):
                with self.assertRaises(AuditError):
                    apk_check(self.apk(), RELEASES[newer], signer, "aapt", "apksigner")

    def _assert_metadata_source_must_match_tested_tag(self, version, code, source):
        file = self.apk()
        digest = hashlib.sha256(file.read_bytes()).hexdigest()
        metadata = self.root / "metadata.json"
        data = {
            "version_name": version, "version_code": code,
            "direct_apk_size_bytes": file.stat().st_size, "direct_apk_sha256": digest,
            "signer_certificate_sha256": "a" * 64,
            "source_sha": source,
        }
        release = (version, code, digest)
        metadata.write_text(json.dumps(data))
        self.assertEqual((digest, "a" * 64), metadata_check(file, metadata, release))
        for bad in (None, "0" * 40):
            with self.subTest(source_sha=bad):
                metadata.write_text(json.dumps({**data, "source_sha": bad}))
                with self.assertRaisesRegex(AuditError, "source SHA mismatch"):
                    metadata_check(file, metadata, release)

    def test_rc33_same_permissions_and_executable_delta(self):
        self._assert_same_permissions_and_executable_delta("rc32", "rc33")

    def test_rc33_metadata_source_must_match_tested_tag(self):
        self._assert_metadata_source_must_match_tested_tag("1.0.0-rc33", 10032, "599099184e14d2782d72c3ebd5e0bd25abe480c4")

    def test_rc34_same_permissions_and_executable_delta(self):
        self._assert_same_permissions_and_executable_delta("rc33", "rc34")

    def test_rc34_metadata_source_must_match_tested_tag(self):
        self._assert_metadata_source_must_match_tested_tag("1.0.0-rc34", 10033, "88b7b4384aeeb352aabafe3ceaabf1f493643f60")

    def test_rc35_same_permissions_and_executable_delta(self):
        self._assert_same_permissions_and_executable_delta("rc34", "rc35")

    def test_rc35_metadata_source_must_match_tested_tag(self):
        self._assert_metadata_source_must_match_tested_tag("1.0.0-rc35", 10034, "014574b09c19ddf384f8bf99d91f0b5d02acf4c3")

    def test_rc36_same_permissions_and_executable_delta(self):
        self._assert_same_permissions_and_executable_delta("rc35", "rc36")

    def test_rc36_metadata_source_must_match_tested_tag(self):
        self._assert_metadata_source_must_match_tested_tag("1.0.0-rc36", 10035, "56630b6b102776392851511f6abd39f72796ef75")

    def test_stable_metadata_source_must_match_tested_tag(self):
        self._assert_metadata_source_must_match_tested_tag("1.0.0", 10036, "3186b075b9957f49345077760671852fd3206a24")

    def test_stable_same_permissions_and_signer_without_required_dex_delta(self):
        signer = "a" * 64
        old = {"signer": signer, "perms": sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS),
               "version": "1.0.0-rc36", "size": 1, "entries": 2, "dex": 1, "digest": "a" * 64}
        new = {**old, "version": "1.0.0", "digest": "b" * 64}
        diff = {"added": [], "removed": [], "changed": ["AndroidManifest.xml"]}
        self.assertIn("Added permissions: none", report(old, new, diff))
        with self.assertRaisesRegex(AuditError, "permission set differs"):
            report(old, {**new, "perms": sorted(PRIVATE_SMS_PERMISSIONS)}, diff)
        with self.assertRaises(AuditError):
            report(old, {**new, "signer": "b" * 64}, diff)
        name, code, _ = RELEASES["stable"]
        badging = f"package: name='app.myfinhub.android' versionCode='{code}' versionName='{name}'\nsdkVersion:'26'\ntargetSdkVersion:'37'\n"
        dump = lambda perms: "\n".join(f"uses-permission: name='{permission}'" for permission in sorted(perms))
        with patch("audit_play_protect_apk.run", side_effect=[
            badging, dump(PRIVATE_SMS_RECOVERY_PERMISSIONS), "manifest",
            "Signer #1 certificate SHA-256 digest: " + signer,
        ]), patch("audit_play_protect_apk.receipt_provider_check") as provider, patch("audit_play_protect_apk.bank_sms_receiver_check") as receiver:
            self.assertEqual((signer, sorted(PRIVATE_SMS_RECOVERY_PERMISSIONS)),
                             apk_check(self.apk(), RELEASES["stable"], signer, "aapt", "apksigner"))
            provider.assert_called_once_with("manifest")
            receiver.assert_called_once_with("manifest")
        for perms in (PRIVATE_SMS_PERMISSIONS, PRIVATE_SMS_RECOVERY_PERMISSIONS | {"android.permission.SEND_SMS"}):
            with self.subTest(perms=perms), patch("audit_play_protect_apk.run", side_effect=[badging, dump(perms)]):
                with self.assertRaises(AuditError):
                    apk_check(self.apk(), RELEASES["stable"], signer, "aapt", "apksigner")

    def test_stable101_metadata_source_must_match_tested_tag(self):
        self._assert_metadata_source_must_match_tested_tag("1.0.1", 10037, "e7632da0145b37d879f7e6a7721aa588e0a0b10a")

    def test_stable101_same_permissions_and_executable_delta(self):
        self._assert_same_permissions_and_executable_delta("stable", "stable101")

    def test_stable102_metadata_source_must_match_tested_tag(self):
        self._assert_metadata_source_must_match_tested_tag("1.0.2", 10038, "cef83dd99c003e9197275dbe4ce55d212b6b3b96")

    def test_stable102_same_permissions_and_executable_delta(self):
        self._assert_same_permissions_and_executable_delta("stable101", "stable102")

    def test_stable103_metadata_source_must_match_tested_tag(self):
        self._assert_metadata_source_must_match_tested_tag("1.0.3", 10039, "4929c58aa8652c278047ad65ca35783d8faa1fc2")

    def test_stable103_same_permissions_and_executable_delta(self):
        self._assert_same_permissions_and_executable_delta("stable102", "stable103")

    def test_stable104_metadata_source_must_match_tested_tag(self):
        self._assert_metadata_source_must_match_tested_tag("1.0.4", 10040, "5e45dbf1dde35c9cf0dbe699d558181da9e17f03")

    def test_stable104_same_permissions_and_executable_delta(self):
        self._assert_same_permissions_and_executable_delta("stable103", "stable104")

    def test_stable105_metadata_source_must_match_tested_tag(self):
        self._assert_metadata_source_must_match_tested_tag("1.0.5", 10041, "83408e7829c3b39a1226da216e326abe980b847a")

    def test_stable105_same_permissions_and_executable_delta(self):
        self._assert_same_permissions_and_executable_delta("stable104", "stable105")

    def test_signer_continuity_required(self):
        a = {"signer": "a" * 64, "perms": [], "version": "rc16", "size": 1,
             "entries": 2, "dex": 1, "digest": "a" * 64}
        with self.assertRaises(AuditError):
            report(a, {**a, "signer": "b" * 64})


if __name__ == "__main__":
    unittest.main()
