#!/usr/bin/env python3
"""Disposable S24 hardware proof. Never use a hosted project or production APK.

Run from the dedicated Android staging checkout on the PC connected to the S24.
The script creates its own local database, owner, signer-bound server and app.
No external credentials, permanent deployment, prod data, or repository edits.
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import ssl
import struct
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

from run_shared_pin_real_stack import OPENER, fixture_request, local_status
from verify_staging_signer import verify as verify_signer

WEB_SHA = "f095f45f049f7f899e4a7307d47cc2d0bd70157d"
WEB_REPO = "https://github.com/MariosGiannakaras/MyFinHub.git"
ANDROID_BRANCH = "android/isolated-s24-staging-20261205"
SUPABASE = "http://127.0.0.1:54321"
WEB = "http://127.0.0.1:4317"
PACKAGE = "app.myfinhub.android.staging"
ROOTS = "https://android.googleapis.com/attestation/root"
PORTS = (4317, 54320, 54321, 54322, 54323, 54324, 54325, 54326, 54327, 54328, 54329)
SAFE_ENV = {"PATH", "HOME", "USERPROFILE", "SYSTEMROOT", "WINDIR", "COMSPEC", "TEMP", "TMP", "TMPDIR", "LANG", "LC_ALL", "APPDATA", "LOCALAPPDATA", "PROGRAMFILES", "PROGRAMFILES(X86)", "PATHEXT", "JAVA_HOME", "ANDROID_HOME", "ANDROID_SDK_ROOT", "GRADLE_USER_HOME"}


def clean_env(source=None):
    source = os.environ if source is None else source
    return {k: v for k, v in source.items() if k.upper() in SAFE_ENV}


def command(args, *, cwd=None, env=None, data=None, timeout=1800, check=True):
    # Never echo commands, stdout/stderr or input: some fixture operations carry credentials.
    args = [str(x) for x in args]
    result = subprocess.run(args, cwd=cwd, env=clean_env() if env is None else env,
                            input=data, text=True, capture_output=True, timeout=timeout)
    if check and result.returncode:
        raise RuntimeError(f"Local command failed ({Path(args[0]).name}, exit {result.returncode})")
    return result


def executable(name):
    path = shutil.which(name)
    if not path:
        raise RuntimeError(f"Missing local prerequisite: {name}")
    return path


def sdk_tool(sdk, name):
    base = sdk / "build-tools" / "37.0.0"
    for suffix in ("", ".exe", ".bat", ".cmd"):
        path = base / (name + suffix)
        if path.is_file():
            return path
    raise RuntimeError(f"Missing Android SDK build-tools 37.0.0: {name}")


def check_ports():
    for port in PORTS:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
            sock.settimeout(0.3)
            if sock.connect_ex(("127.0.0.1", port)) == 0:
                raise RuntimeError(f"Local port {port} already in use; no existing stack will be changed")


def fresh_config(text, project_id):
    if not re.fullmatch(r"myfinhub-s24-[0-9a-f]{12}", project_id):
        raise ValueError("Invalid disposable project identifier")
    if text.count('project_id = "rheomiq"') != 1 or text.count('[studio]\nenabled = true') != 1 or '[local_smtp]' in text:
        raise ValueError("Unexpected source Supabase config")
    return (text.replace('project_id = "rheomiq"', f'project_id = "{project_id}"', 1)
            .replace('[studio]\nenabled = true', '[studio]\nenabled = false', 1)
            + '\n[local_smtp]\nenabled = false\n')


def totp(secret, at=None):
    secret = secret.strip().upper()
    key = base64.b32decode(secret + '=' * (-len(secret) % 8))
    counter = int(time.time() if at is None else at) // 30
    digest = hmac.new(key, struct.pack('>Q', counter), hashlib.sha1).digest()
    offset = digest[-1] & 15
    return f"{(struct.unpack('>I', digest[offset:offset+4])[0] & 0x7fffffff) % 1_000_000:06d}"


def request(base, path, *, method='GET', key=None, bearer=None, body=None, headers=None, status=200):
    if base not in (WEB, SUPABASE) or not path.startswith('/') or path.startswith('//'):
        raise RuntimeError('Refusing non-loopback request')
    accepted = (status,) if isinstance(status, int) else tuple(status)
    fields = {'Accept': 'application/json', **(headers or {})}
    if key:
        fields['apikey'] = key
    if bearer:
        fields['Authorization'] = f'Bearer {bearer}'
    if body is not None:
        fields['Content-Type'] = 'application/json'
    req = urllib.request.Request(base + path, method=method, headers=fields,
                                 data=json.dumps(body).encode() if body is not None else None)
    try:
        with OPENER.open(req, timeout=20) as res:
            if res.status not in accepted:
                raise RuntimeError(f"Unexpected local HTTP {res.status}")
            raw = res.read()
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as error:
        if error.code in accepted:
            return {}
        raise RuntimeError(f"Unexpected HTTP {error.code} for isolated {method} {path.split('?')[0]}") from None


def official_roots():
    # System TLS verification, no redirects, only the official Google root list.
    with OPENER.open(ROOTS, timeout=30) as reply:
        if reply.geturl() != ROOTS:
            raise RuntimeError('Unexpected attestation-root source')
        roots = json.loads(reply.read(50001))
    if not isinstance(roots, list) or not 1 <= len(roots) <= 4:
        raise RuntimeError('Invalid Google attestation root list')
    return json.dumps([base64.urlsafe_b64encode(ssl.PEM_cert_to_DER_cert(pem)).decode().rstrip('=') for pem in roots])


def validate_apk(apk, aapt, apksigner):
    badging = command([aapt, 'dump', 'badging', apk]).stdout
    if f"package: name='{PACKAGE}'" not in badging or "application-label:'MyFinHub Staging'" not in badging:
        raise RuntimeError('Unexpected staging package/label')
    if re.search(r'android\.permission\.(REQUEST_INSTALL_PACKAGES|UPDATE_PACKAGES_WITHOUT_USER_ACTION|READ_SMS|RECEIVE_SMS|POST_NOTIFICATIONS)', badging):
        raise RuntimeError('Forbidden production permission in stage APK')
    return verify_signer(command([apksigner, 'verify', '--verbose', '--print-certs', apk]).stdout)


def hosted_smoke_allowed(env):
    return env.get('GITHUB_ACTIONS') == 'true' and env.get('RUNNER_ENVIRONMENT') == 'github-hosted' and env.get('GITHUB_REF') == f'refs/heads/{ANDROID_BRANCH}'


def prereqs(repo, smoke=False):
    names = ('git', 'node', 'npm', 'java', 'docker', 'supabase') + (() if smoke else ('adb',))
    tools = {name: executable(name) for name in names}
    if not command([tools['node'], '--version']).stdout.startswith('v24.'):
        raise RuntimeError('Node.js 24 required by the Web repository')
    if not re.search(r'version \"17(?:\.|\")', command([tools['java'], '-version']).stderr):
        raise RuntimeError('JDK 17 required')
    if command([tools['supabase'], '--version']).stdout.strip() != '2.119.0':
        raise RuntimeError('Supabase CLI 2.119.0 required')
    context = json.loads(command([tools['docker'], 'context', 'inspect']).stdout)
    host = context[0]['Endpoints']['docker']['Host'] if len(context) == 1 else ''
    if not (host.startswith('npipe://') or host.startswith('unix://')):
        raise RuntimeError('Local Docker Desktop/Unix Docker context required; no remote Docker')
    command([tools['docker'], 'info'], timeout=30)
    sdk_raw = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
    if not sdk_raw:
        raise RuntimeError('ANDROID_HOME or ANDROID_SDK_ROOT must point to Android SDK 37')
    sdk = Path(sdk_raw)
    tools['aapt'], tools['apksigner'] = sdk_tool(sdk, 'aapt'), sdk_tool(sdk, 'apksigner')
    adb = []
    if not smoke:
        serial = command([tools['adb'], '-d', 'get-serialno'], timeout=15).stdout.strip()
        if not serial or serial == 'unknown':
            raise RuntimeError('Connect exactly one authorized physical USB S24 Ultra')
        adb = [tools['adb'], '-s', serial]
        if not command([*adb, 'shell', 'getprop', 'ro.product.model'], timeout=15).stdout.strip().startswith('SM-S928'):
            raise RuntimeError('Only the supported Samsung Galaxy S24 Ultra may run this proof')
        if 'package:' in command([*adb, 'shell', 'pm', 'path', PACKAGE], check=False).stdout:
            raise RuntimeError('A staging app is already present; this runner will not overwrite it')
        mappings = command([*adb, 'reverse', '--list']).stdout
        if 'tcp:4317' in mappings or 'tcp:54321' in mappings:
            raise RuntimeError('Existing USB reverse mapping; no existing mapping will be changed')
    check_ports()
    branch = command([tools['git'], 'branch', '--show-current'], cwd=repo).stdout.strip()
    if (not smoke and branch != ANDROID_BRANCH) or command([tools['git'], 'diff', '--quiet', 'HEAD', '--'], cwd=repo, check=False).returncode:
        raise RuntimeError('Use the clean dedicated Android staging branch, not main/develop or a locally modified checkout')
    if not (repo / 'gradle/wrapper/gradle-wrapper.jar').exists():
        tools['gradle'] = executable('gradle')
    print('PASS: local tools, clean staging source and unused local ports' + (' (hosted smoke)' if smoke else ', authorized USB S24'))
    return tools, adb


def provision_owner(public, service, suffix):
    email = f'android-s24-{suffix}@example.test'
    password = secrets.token_urlsafe(24) + '9!'
    owner = fixture_request('/auth/v1/admin/users', service, {'email': email, 'password': password, 'email_confirm': True})
    if not re.fullmatch(r'[0-9a-f-]{36}', owner.get('id', '')):
        raise RuntimeError('Invalid disposable owner identity')
    fixture_request('/rest/v1/rheomiq_owner', service, {'singleton': True, 'user_id': owner['id']})
    sign_in = request(SUPABASE, '/auth/v1/token?grant_type=password', method='POST', key=public, body={'email': email, 'password': password})
    aal1 = sign_in['access_token']
    factor = request(SUPABASE, '/auth/v1/factors', method='POST', key=public, bearer=aal1, body={'factor_type': 'totp', 'friendly_name': 'Isolated S24 QA'}, status=(200,201))
    factor_id, secret = factor['id'], factor['totp']['secret']
    if not re.fullmatch(r'[0-9a-f-]{36}', factor_id):
        raise RuntimeError('Invalid disposable TOTP factor')
    challenge = request(SUPABASE, f'/auth/v1/factors/{factor_id}/challenge', method='POST', key=public, bearer=aal1, body={})
    if time.time() % 30 > 25:
        time.sleep(6)
    enrollment_code = totp(secret)
    verified = request(SUPABASE, f'/auth/v1/factors/{factor_id}/verify', method='POST', key=public, bearer=aal1, body={'challenge_id': challenge['id'], 'code': enrollment_code}, status=(200,201))
    token = verified['access_token']
    part = token.split('.')[1]
    claims = json.loads(base64.urlsafe_b64decode(part + '=' * (-len(part) % 4)))
    if claims.get('aal') != 'aal2' or claims.get('sub') != owner['id']:
        raise RuntimeError('Synthetic owner requires real password and verified TOTP AAL2')
    return email, password, secret, enrollment_code, token


def main():
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument('--preflight', action='store_true', help='Check local prerequisites without creating or changing anything')
    args.add_argument('--ci-smoke', action='store_true', help='Hosted isolated setup proof only; never claims physical S24 acceptance')
    options = args.parse_args()
    if options.ci_smoke and not hosted_smoke_allowed(os.environ):
        raise RuntimeError('Hosted smoke only on the dedicated GitHub-hosted staging branch')
    repo = Path(__file__).resolve().parent.parent
    tools, adb = prereqs(repo, options.ci_smoke)
    if options.preflight:
        return
    if not options.ci_smoke:
        print('This creates a NEW disposable local database and installs only MyFinHub Staging on the attached S24. It removes its own app, USB mappings and disposable containers after the test. The installed production app is never changed.')
        if input('Type TEST to proceed: ').strip() != 'TEST':
            return
    suffix = secrets.token_hex(6)
    project = f'myfinhub-s24-{suffix}'
    android_sha = command([tools['git'], 'rev-parse', 'HEAD'], cwd=repo).stdout.strip()
    if options.ci_smoke and android_sha != os.environ.get('GITHUB_SHA'):
        raise RuntimeError('Hosted smoke immutable source mismatch')
    with tempfile.TemporaryDirectory(prefix='myfinhub-s24-usb-') as tmp:
        root = Path(tmp); android = root / 'android'; web = root / 'web'
        stack = False; server = None; installed = False; mappings = []
        try:
            print('Preparing immutable Android/Web source checkouts')
            command([tools['git'], 'clone', '--no-hardlinks', '--no-checkout', repo, android])
            command([tools['git'], 'checkout', '--detach', android_sha], cwd=android)
            web.mkdir(); command([tools['git'], 'init'], cwd=web)
            command([tools['git'], 'fetch', '--depth', '1', WEB_REPO, WEB_SHA], cwd=web)
            command([tools['git'], 'checkout', '--detach', 'FETCH_HEAD'], cwd=web)
            if command([tools['git'], 'rev-parse', 'HEAD'], cwd=web).stdout.strip() != WEB_SHA:
                raise RuntimeError('Immutable stage backend checkout mismatch')
            config = web / 'supabase/config.toml'
            config.write_text(fresh_config(config.read_text(encoding='utf-8'), project), encoding='utf-8')
            container = f'supabase_db_{project}'
            if command([tools['docker'], 'inspect', container], check=False).returncode == 0:
                raise RuntimeError('Refusing pre-existing disposable container identity')
            print(f'Starting fresh local Supabase project {project} with reviewed source migrations')
            stack = True
            command([tools['supabase'], 'start'], cwd=web)
            psql = [tools['docker'], 'exec', '-i', container, 'psql', '-U', 'postgres', '-d', 'postgres', '-v', 'ON_ERROR_STOP=1']
            source_versions = sorted(p.name.split('_', 1)[0] for p in (web / 'supabase/migrations').glob('*.sql'))
            applied_versions = command([*psql, '-At'], data='select version from supabase_migrations.schema_migrations order by version;\n').stdout.splitlines()
            if len(source_versions) != 70 or applied_versions != source_versions:
                raise RuntimeError('Disposable migration ledger does not match all 70 reviewed source migrations')
            public, service = local_status(command([tools['supabase'], 'status', '-o', 'json'], cwd=web).stdout)
            if not re.fullmatch(r'sb_publishable_[A-Za-z0-9_-]+', public):
                raise RuntimeError('Expected modern local publishable key')
            # Create stage-only owner and real verified TOTP; admin key is not passed to server/APK.
            email, password, secret, enrollment_code, token = provision_owner(public, service, suffix)
            del service
            wrapper = android / ('gradlew.bat' if os.name == 'nt' else 'gradlew')
            if not (android / 'gradle/wrapper/gradle-wrapper.jar').exists():
                command([tools['gradle'], 'wrapper', '--gradle-version', '9.7.0', '--distribution-type', 'bin'], cwd=android)
            print('Building and verifying isolated USB APK (never production signer/package)')
            command([wrapper, ':app:test', ':app:assembleStaging', '-PSTAGING_USB_LOOPBACK=true', f'-PSTAGING_API_BASE_URL={WEB}', f'-PSTAGING_SUPABASE_URL={SUPABASE}', f'-PSTAGING_SUPABASE_PUBLISHABLE_KEY={public}'], cwd=android)
            apks = list((android / 'app/build/outputs/apk/staging').glob('*.apk'))
            if len(apks) != 1:
                raise RuntimeError('Expected one staging APK')
            apk = apks[0]; signer = validate_apk(apk, tools['aapt'], tools['apksigner'])
            build_configs = list((android / 'app/build/generated').glob('**/staging/**/BuildConfig.java'))
            if len(build_configs) != 1:
                raise RuntimeError('Expected one staging BuildConfig')
            bc = build_configs[0].read_text(encoding='utf-8')
            if not all(x in bc for x in (f'APPLICATION_ID = "{PACKAGE}"', f'MYFINHUB_API_BASE_URL = "{WEB}"', f'SUPABASE_URL = "{SUPABASE}"', f'SUPABASE_PUBLISHABLE_KEY = "{public}"', 'SELF_UPDATE_ENABLED = false', 'BANK_SMS_CAPTURE_ENABLED = false')):
                raise RuntimeError('Unexpected generated USB stage configuration')
            bridge = secrets.token_hex(32)
            command(psql, data="insert into private.myfinhub_android_biometric_verifier(singleton,secret) values(true,decode('" + bridge + "','hex'));\n")
            env = clean_env(); env.update({'MYFINHUB_ANDROID_USB_TEST': '1', 'RHEOMIQ_HOST': '127.0.0.1', 'RHEOMIQ_PORT': '4317', 'SUPABASE_URL': SUPABASE, 'SUPABASE_PUBLISHABLE_KEY': public, 'CARD_VAULT_KEY': secrets.token_hex(32), 'CARD_VAULT_KEY_VERSION': '1', 'MYFINHUB_ANDROID_BIOMETRIC_BRIDGE_KEY_HEX': bridge, 'MYFINHUB_ANDROID_APK_SIGNER_SHA256': signer, 'MYFINHUB_ANDROID_ATTESTATION_ROOTS_JSON': official_roots()})
            print('Building isolated backend with actual APK certificate and official roots')
            command([tools['npm'], 'ci', '--prefer-offline', '--no-audit', '--no-fund'], cwd=web)
            command([tools['npm'], 'run', 'build'], cwd=web, env=env)
            tsx = web / 'node_modules/.bin' / ('tsx.cmd' if os.name == 'nt' else 'tsx')
            server = subprocess.Popen([tools['node'], '--import', 'tsx', 'server/index.ts', '--serve-dist'], cwd=web, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            for _ in range(120):
                if server.poll() is not None:
                    raise RuntimeError('Isolated backend exited before readiness')
                try:
                    request(WEB, '/api/health'); break
                except (urllib.error.URLError, TimeoutError, RuntimeError):
                    time.sleep(0.5)
            else:
                raise RuntimeError('Isolated backend health not ready')
            request(WEB, '/api/auth/app-lock-native', method='POST', body={'action': 'begin'}, status=401)
            fixture = json.loads(command([tsx, '-e', "import { realStackFinanceData } from './scripts/real-stack-fixture.ts'; process.stdout.write(JSON.stringify(realStackFinanceData()))"], cwd=web).stdout)
            request(WEB, '/api/import', method='POST', bearer=token, body=fixture, headers={'x-rheomiq-confirm-import': 'replace'})
            # Configure a different Web PIN without exposing it to the Android owner.
            shared = request(WEB, '/api/auth/app-lock', method='POST', bearer=token, body={'action': 'configure', 'newPin': f'{secrets.randbelow(10000):04d}', 'idleMinutes': 5})
            if not shared.get('ok') or not shared.get('enabled'):
                raise RuntimeError('Synthetic Web PIN configuration failed')
            request(WEB, '/api/data', bearer=token, status=423)
            request(SUPABASE, '/auth/v1/logout?scope=local', method='POST', key=public, bearer=token, status=204)
            del token
            if options.ci_smoke:
                print('PASS: local USB-mode APK and actual signer, all 70 PostgreSQL migrations, synthetic owner/password/TOTP, isolated server, unauthenticated denial, synthetic finance import and independent Web lock. No physical S24 claim; no APK uploaded.')
                return
            for port in (4317, 54321):
                command([*adb, 'reverse', f'tcp:{port}', f'tcp:{port}']); mappings.append(port)
            command([*adb, 'install', apk]); installed = True
            print('PASS: local health, anonymous denial, synthetic Web lock, distinct staging APK and USB transport.')
            print('Open MyFinHub Staging (NOT the existing MyFinHub). Only disposable data are present.')
            # These are disposable credentials, displayed ONLY to the local operator; never saved in evidence.
            print(f'Temporary email: {email}\nTemporary password: {password}')
            while totp(secret) == enrollment_code:
                time.sleep(1)
            while True:
                print(f'Current temporary TOTP: {totp(secret)}')
                if input('Enter for fresh TOTP, or type DONE after completing the physical test: ').strip().upper() == 'DONE':
                    break
            prompts = {
                'independent_pin': 'Login/password/TOTP, establish local PIN and load sample accounts without Web PIN',
                'strong_biometric': 'Lock and unlock with enrolled strong biometrics',
                'pin_fallback': 'Cancel biometrics and unlock using only the local PIN',
                'offline_cache': 'Airplane mode/offline cached data only, reconnect and revalidate',
                'background_privacy': 'Foreground screenshots allowed, Recents hidden, relock on background',
                'key_lifecycle': 'Forgot PIN/sign out and fresh password/TOTP re-enrollment; no Web PIN',
            }
            observed = {name: input(f'{label} [pass/fail/skip]: ').strip().lower() for name, label in prompts.items()}
            observed = {k: v if v in ('pass', 'fail') else 'skip' for k, v in observed.items()}
            # Count only proof metadata; never store user IDs, secrets, signatures or finance content.
            count = command([*psql, '-At'], data='select count(*) from private.myfinhub_android_local_sessions where material is not null;\n').stdout.strip()
            if not count.isdecimal():
                raise RuntimeError('Native proof count unavailable')
            evidence = {'android_commit': android_sha, 'web_commit': WEB_SHA, 'staging_signer_sha256': signer, 'attested_sessions': int(count), 'owner_observations': observed, 'production_signer_or_installed_data_continuity_verified': False}
            out = Path.home() / f'MyFinHub-S24-evidence-{suffix}.json'
            out.write_text(json.dumps(evidence, indent=2) + '\n', encoding='utf-8')
            print(f'Sanitized evidence: {out}')
            if int(count) == 0:
                print('FAIL: no currently attested session observed; do not claim physical acceptance')
        finally:
            def cleanup(args, **kwargs):
                try:
                    if command(args, check=False, **kwargs).returncode:
                        print('WARNING: isolated cleanup command returned nonzero; inspect only the disposable test resources')
                except (OSError, subprocess.TimeoutExpired):
                    print('WARNING: isolated cleanup command could not finish; inspect only the disposable test resources')
            if installed:
                cleanup([*adb, 'uninstall', PACKAGE], timeout=30)
            for port in reversed(mappings):
                cleanup([*adb, 'reverse', '--remove', f'tcp:{port}'], timeout=15)
            if server is not None and server.poll() is None:
                server.terminate()
                try:
                    server.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    server.kill(); server.wait(timeout=10)
            if stack:
                cleanup([tools['supabase'], 'stop', '--no-backup'], cwd=web)


if __name__ == '__main__':
    try:
        main()
    except KeyboardInterrupt:
        sys.exit('Isolated S24 test interrupted; no physical acceptance inferred.')
    except (RuntimeError, ValueError, KeyError, OSError, subprocess.TimeoutExpired, urllib.error.URLError) as exc:
        # Do not expose raw exception fields from network/JSON handlers.
        sys.exit(str(exc) if isinstance(exc, RuntimeError) else f'Isolated S24 test stopped ({type(exc).__name__}); no physical acceptance inferred.')
