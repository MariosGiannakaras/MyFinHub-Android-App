import unittest
from verify_staging_signer import PRODUCTION_CERT, verify

TEST_CERT = "c5b14b8c1f455ce5d841ae521653cd9169d48fc13dd6b3abda631ff01f5bd02f"


def report(prefix="V2 Signer:", digest=TEST_CERT, count=1):
    return f"Verifies\nVerified using v2 scheme (APK Signature Scheme v2): true\nNumber of signers: {count}\n{prefix} certificate SHA-256 digest: {digest}\n"


class StagingSignerTests(unittest.TestCase):
    def test_build_tools_37_report(self):
        self.assertEqual(TEST_CERT, verify(report()))

    def test_legacy_report(self):
        self.assertEqual(TEST_CERT, verify(report("Signer #1", TEST_CERT.upper())))

    def test_production_signer_denied(self):
        with self.assertRaisesRegex(ValueError, "production signer"):
            verify(report(digest=PRODUCTION_CERT.upper()))

    def test_missing_or_malformed_digest_denied(self):
        for value in ("", "a" * 63, "z" * 64, "a" * 65):
            with self.subTest(digest=value), self.assertRaises(ValueError):
                verify(report(digest=value))

    def test_wrong_signer_number_or_duplicated_certificate_denied(self):
        for value in (report(count=2), report("Signer #2"), report() + f"V3 Signer: certificate SHA-256 digest: {TEST_CERT}\n", report().replace("Verifies", "DOES NOT VERIFY")):
            with self.subTest(report=value), self.assertRaises(ValueError):
                verify(value)


if __name__ == "__main__":
    unittest.main()
