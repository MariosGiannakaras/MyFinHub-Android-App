import unittest
from pathlib import Path
import xml.etree.ElementTree as ET
from unittest.mock import patch
from types import SimpleNamespace
from run_s24_usb_staging import ANDROID_BRANCH, PACKAGE, WEB, SUPABASE, clean_env, fresh_config, hosted_smoke_allowed, request, totp, validate_apk
from verify_staging_signer import PRODUCTION_CERT


class UsbStagingSafetyTests(unittest.TestCase):
    def test_rfc6238_totp(self):
        self.assertEqual('287082', totp('GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', 59))
        self.assertEqual('081804', totp('GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', 1111111109))

    def test_no_ambient_production_credentials_or_remote_docker(self):
        self.assertEqual({'Path': 'tools', 'HOME': 'home'}, clean_env({'Path': 'tools', 'HOME': 'home', 'SUPABASE_URL': 'production', 'SUPABASE_SECRET_KEY': 'secret', 'CARD_VAULT_KEY': 'secret', 'MYFINHUB_ANDROID_BIOMETRIC_BRIDGE_KEY_HEX': 'secret', 'DOCKER_HOST': 'tcp://remote', 'NODE_OPTIONS': '--import evil'}))

    def test_disposable_project_only(self):
        original = 'project_id = "rheomiq"\n[studio]\nenabled = true\n'
        self.assertIn('project_id = "myfinhub-s24-123456abcdef"', fresh_config(original, 'myfinhub-s24-123456abcdef'))
        for name in ('rheomiq', 'production', 'myfinhub-s24-not-a-random-id'):
            with self.assertRaises(ValueError):
                fresh_config(original, name)
        with self.assertRaises(ValueError):
            fresh_config(original.replace('rheomiq', 'changed'), 'myfinhub-s24-123456abcdef')

    def test_smoke_is_branch_and_runner_bound(self):
        good = {'GITHUB_ACTIONS': 'true', 'RUNNER_ENVIRONMENT': 'github-hosted', 'GITHUB_REF': f'refs/heads/{ANDROID_BRANCH}'}
        self.assertTrue(hosted_smoke_allowed(good))
        for k in good:
            self.assertFalse(hosted_smoke_allowed({**good, k: 'wrong'}))

    def test_http_refuses_production_or_redirect_path(self):
        for base, path in [('https://mgfinhub.vercel.app', '/api/health'), ('https://ahsukppxwaiagampsuzb.supabase.co', '/auth/v1/user'), (WEB, '//remote.invalid/a'), (SUPABASE, 'invalid')]:
            with self.assertRaises(RuntimeError):
                request(base, path)

    def test_actual_signer_and_package_gate(self):
        correct = f"package: name='{PACKAGE}'\napplication-label:'MyFinHub Staging'\n"
        signer = 'a' * 64
        def report(cert):
            return f'Verifies\nNumber of signers: 1\nV2 Signer: certificate SHA-256 digest: {cert}\n'
        def output(text):
            return SimpleNamespace(stdout=text)
        with patch('run_s24_usb_staging.command', side_effect=[output(correct), output(report(signer))]):
            self.assertEqual(signer, validate_apk('test.apk', 'aapt', 'apksigner'))
        for bad in (correct.replace(PACKAGE, 'app.myfinhub.android'), correct + "uses-permission: name='android.permission.READ_SMS'\n"):
            with patch('run_s24_usb_staging.command', return_value=output(bad)), self.assertRaises(RuntimeError):
                validate_apk('test.apk', 'aapt', 'apksigner')
        with patch('run_s24_usb_staging.command', side_effect=[output(correct), output(report(PRODUCTION_CERT))]), self.assertRaises(ValueError):
            validate_apk('test.apk', 'aapt', 'apksigner')

    def test_cleartext_is_only_staging_loopback(self):
        root = Path(__file__).resolve().parent.parent
        xml = ET.parse(root / 'app/src/staging/res/xml/staging_network_security_config.xml').getroot()
        self.assertEqual('false', xml.find('base-config').get('cleartextTrafficPermitted'))
        self.assertEqual(['127.0.0.1'], [x.text for x in xml.findall('domain-config/domain')])
        self.assertEqual('false', xml.find('domain-config/domain').get('includeSubdomains'))


if __name__ == '__main__':
    unittest.main()
