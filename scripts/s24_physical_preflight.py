#!/usr/bin/env python3
"""Read-only USB preflight for the owner's physical Galaxy S24 Ultra.

This script does NOT install/upgrade, change device settings, inspect app data,
retrieve APKs, authenticate, test finance writes, or certify physical acceptance.
Its output is intentionally limited to non-secret device/build metadata.
"""
from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
import sys

PACKAGE = "app.myfinhub.android"
# Public GitHub prerelease metadata, rechecked 2026-12-07 against
# tag v1.0.1 (published 2026-12-11 UTC).
# These code/name pairs are only a read-only consistency allowlist: neither the
# release listing nor an ADB-reported version proves APK signer, Play Protect
# clearance, safe in-place update, source trust, or physical owner acceptance.
# Update this allowlist against verified published release metadata before assessing
# a later candidate. Unknown future version codes fail expected-code matching.
PUBLISHED_RELEASE_VERSION_NAMES = {
    10011: "1.0.0-rc12",
    10012: "1.0.0-rc13",
    10013: "1.0.0-rc14",
    10014: "1.0.0-rc15",
    10015: "1.0.0-rc16",
    10016: "1.0.0-rc17",
    10017: "1.0.0-rc18",
    10018: "1.0.0-rc19",
    10019: "1.0.0-rc20",
    10020: "1.0.0-rc21",
    10021: "1.0.0-rc22",
    10022: "1.0.0-rc23",
    10023: "1.0.0-rc24",
    10024: "1.0.0-rc25",
    10025: "1.0.0-rc26",
    10026: "1.0.0-rc27",
    10027: "1.0.0-rc28",
    10028: "1.0.0-rc29",
    10029: "1.0.0-rc30",
    10030: "1.0.0-rc31",
    10031: "1.0.0-rc32",
    10032: "1.0.0-rc33",
    10033: "1.0.0-rc34",
    10034: "1.0.0-rc35",
    10035: "1.0.0-rc36",
    10036: "1.0.0",
    10037: "1.0.1",
    10038: "1.0.2",
    10039: "1.0.3",
    10040: "1.0.4",
    10041: "1.0.5",
}
LATEST_PUBLISHED_VERSION_CODE = 10041
LATEST_PUBLISHED_VERSION_NAME = PUBLISHED_RELEASE_VERSION_NAMES[LATEST_PUBLISHED_VERSION_CODE]
LATEST_PUBLISHED_RELEASE_LABEL = LATEST_PUBLISHED_VERSION_NAME.rsplit("-", 1)[-1]
LAST_KNOWN_SIGNED_VERSION_CODE = 10011  # rc12 lower bound; old candidates remain inspectable
MODEL_PATTERN = re.compile(r"SM-S928[A-Z0-9]*\Z")
VERSION_PATTERN = re.compile(r"[A-Za-z0-9._+-]{1,64}\Z")
ANDROID_PATTERN = re.compile(r"[A-Za-z0-9.]{1,32}\Z")
PACKAGE_HEADER = re.compile(r"(?m)^[ \t]*Package \[([^\]\r\n]+)\]")


class PreflightError(Exception):
    """Intentional non-sensitive error; never propagate raw adb output."""


def _adb(*args: str) -> str:
    # Every command is read-only and addresses a single physical USB device.
    # -d fails closed if no USB phone (or multiple physical phones) is connected.
    try:
        result = subprocess.run(
            ["adb", "-d", *args],
            text=True,
            capture_output=True,
            timeout=15,
            check=False,
        )
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise PreflightError("ADB unavailable or device query timed out.") from None
    if result.returncode != 0:
        raise PreflightError("ADB query failed. Connect and authorize one physical USB phone.")
    return result.stdout.strip()



def _package_section(info: str) -> str:
    """Locate the exact package section without exposing raw output."""
    headers = list(PACKAGE_HEADER.finditer(info))
    owners = [i for i, header in enumerate(headers) if header.group(1) == PACKAGE]
    if len(owners) != 1:
        raise PreflightError("Installed package identity was not readable.")

    index = owners[0]
    end = headers[index + 1].start() if index + 1 < len(headers) else len(info)
    return info[headers[index].end():end]


def _installed_version(info: str) -> tuple[int, str]:
    """Read exactly one version from the exact package section of dumpsys."""
    section = _package_section(info)
    codes = re.findall(r"(?m)^[ \t]*versionCode=([0-9]+)(?=\s|$)", section)
    names = re.findall(r"(?m)^[ \t]*versionName=([^\r\n]*)$", section)
    if len(codes) != 1 or len(names) != 1 or len(codes[0]) > 18:
        raise PreflightError("Installed package version was not readable.")

    code = int(codes[0])
    name = names[0].strip()
    if code <= 0 or VERSION_PATTERN.fullmatch(name) is None:
        raise PreflightError("Installed package version was not valid.")
    return code, name


SMS_PERMISSIONS = (
    "android.permission.RECEIVE_SMS",
    "android.permission.READ_SMS",
    "android.permission.POST_NOTIFICATIONS",
)
USER_HEADER = re.compile(r"(?m)^([ \t]*)User ([0-9]+):[^\r\n]*$")
RUNTIME_HEADER = re.compile(r"(?m)^([ \t]*)runtime permissions:[ \t]*$")
PERMISSION_ROW = re.compile(
    r"^[ \t]*(android\.permission\.[A-Z_]+): granted=(true|false)(?:,.*)?$"
)


def _nested_block(section: str, header: re.Match[str]) -> str:
    """Stop at a sibling/ancestor heading; never read another user's grants."""
    indent = len(header.group(1).expandtabs())
    rows = []
    for row in section[header.end():].splitlines():
        if not row.strip():
            continue
        if len(row[:len(row) - len(row.lstrip(" \t"))].expandtabs()) <= indent:
            break
        rows.append(row)
    return "\n".join(rows)


def _sms_permission_states(info: str, current_user: str) -> dict[str, str]:
    """Report only exact, unambiguous grant rows for the current Android user."""
    states = dict.fromkeys(SMS_PERMISSIONS, "not_observed")
    if re.fullmatch(r"[0-9]{1,10}", current_user) is None:
        return states
    section = _package_section(info)
    users = [m for m in USER_HEADER.finditer(section) if m.group(2) == current_user]
    if len(users) != 1:
        return states
    user_section = _nested_block(section, users[0])
    headers = list(RUNTIME_HEADER.finditer(user_section))
    if len(headers) != 1:
        return states
    runtime = _nested_block(user_section, headers[0])
    observed: dict[str, list[str]] = {name: [] for name in SMS_PERMISSIONS}
    for row in runtime.splitlines():
        match = PERMISSION_ROW.fullmatch(row)
        if match and match.group(1) in observed:
            observed[match.group(1)].append(match.group(2))
    for name, values in observed.items():
        if len(values) == 1:
            states[name] = "granted" if values[0] == "true" else "denied"
    return states


def inspect(expected_version_code: int | None = None) -> dict[str, object]:
    if expected_version_code is not None and (
        isinstance(expected_version_code, bool)
        or not isinstance(expected_version_code, int)
        or expected_version_code <= LAST_KNOWN_SIGNED_VERSION_CODE
        or len(str(expected_version_code)) > 18
    ):
        raise PreflightError("Expected candidate version code must be newer than rc12.")

    if shutil.which("adb") is None:
        raise PreflightError("Android platform-tools (adb) are not installed.")

    if _adb("get-state") != "device":
        raise PreflightError("One authorized physical USB device is required.")

    model = _adb("shell", "getprop", "ro.product.model")
    manufacturer = _adb("shell", "getprop", "ro.product.manufacturer").lower()
    if manufacturer != "samsung" or MODEL_PATTERN.fullmatch(model) is None:
        raise PreflightError("Connected device is not the supported Samsung SM-S928 family.")

    release = _adb("shell", "getprop", "ro.build.version.release")
    if ANDROID_PATTERN.fullmatch(release) is None:
        raise PreflightError("Android release could not be validated.")

    scale_text = _adb("shell", "settings", "get", "system", "font_scale")
    try:
        font_scale = float(scale_text)
    except ValueError:
        font_scale = None
    if font_scale is not None and not (0.5 <= font_scale <= 3.0):
        font_scale = None

    installed_path = _adb("shell", "pm", "path", PACKAGE)
    if not installed_path:
        result: dict[str, object] = {
            "supported_device": "Samsung Galaxy S24 Ultra (SM-S928 family)",
            "android_release": release,
            "font_scale": font_scale,
            "package": PACKAGE,
            "installation": "not_found",
            "candidate_check": "not_installed",
            "play_protect": "not_assessed",
            "physical_acceptance": "not_assessed",
        }
        if expected_version_code is not None:
            result["expected_version_code"] = expected_version_code
            result["candidate_version_matches_expected"] = False
        return result

    if not all(re.fullmatch(r"package:/[^\s]+\.apk", line) for line in installed_path.splitlines()):
        raise PreflightError("Installed package path was not readable.")

    info = _adb("shell", "dumpsys", "package", PACKAGE)
    version_code, version_name = _installed_version(info)

    # Optional read-only grant snapshot. Failure must not prevent version inspection.
    # No SMS provider query, app-op mutation, permission grant, or raw dump output.
    try:
        current_user = _adb("shell", "am", "get-current-user")
    except PreflightError:
        current_user = ""
    sms_permissions = _sms_permission_states(info, current_user)

    # A newer code alone does NOT establish trusted signer, source provenance,
    # safe in-place upgrade, or product/owner acceptance.
    known_release_name = PUBLISHED_RELEASE_VERSION_NAMES.get(version_code)
    if known_release_name is not None and version_name != known_release_name:
        freshness = "unrecognized_build_requires_source_and_signer_verification"
    elif version_code < LATEST_PUBLISHED_VERSION_CODE:
        freshness = f"older_than_published_{LATEST_PUBLISHED_RELEASE_LABEL}"
    elif version_code == LATEST_PUBLISHED_VERSION_CODE:
        freshness = f"published_{LATEST_PUBLISHED_RELEASE_LABEL}_version_only_requires_signer_and_owner_verification"
    else:
        freshness = "newer_build_requires_source_and_signer_verification"
    result: dict[str, object] = {
        "supported_device": "Samsung Galaxy S24 Ultra (SM-S928 family)",
        "android_release": release,
        "font_scale": font_scale,
        "package": PACKAGE,
        "installation": "installed",
        "version_name": version_name,
        "version_code": version_code,
        "sms_runtime_permissions": sms_permissions,
        "sms_installer_eligibility": "not_assessed",
        "sms_consent_delivery_recovery_notification_channel": "not_assessed",
        "candidate_check": freshness,
        "play_protect": "not_assessed",
        "physical_acceptance": "not_assessed",
    }
    if expected_version_code is not None:
        result["expected_version_code"] = expected_version_code
        # Exact code alone must not validate a spoofed old release or an
        # unknown future build. The latter needs an updated release allowlist.
        result["candidate_version_matches_expected"] = (
            version_code == expected_version_code
            and PUBLISHED_RELEASE_VERSION_NAMES.get(expected_version_code) == version_name
        )
    return result


def _expected_code_arg(raw: str) -> int:
    if re.fullmatch(r"[0-9]{1,18}", raw) is None:
        raise argparse.ArgumentTypeError("Expected version code must be numeric.")
    code = int(raw)
    if code <= LAST_KNOWN_SIGNED_VERSION_CODE:
        raise argparse.ArgumentTypeError(
            "D7 candidate must be newer than the already published rc12."
        )
    return code


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--json", action="store_true", help="Print only privacy-safe JSON")
    parser.add_argument(
        "--expected-version-code",
        type=_expected_code_arg,
        metavar="CODE",
        help="Fail closed unless the installed package matches a newer signed candidate code.",
    )
    args = parser.parse_args(argv)

    try:
        result = inspect(expected_version_code=args.expected_version_code)
    except PreflightError as exc:
        print(f"D7 preflight blocked: {exc}", file=sys.stderr)
        return 2

    if args.expected_version_code is not None and not result.get(
        "candidate_version_matches_expected", False
    ):
        print(
            "D7 preflight blocked: installed package does not match the expected candidate.",
            file=sys.stderr,
        )
        return 2

    if args.json:
        print(json.dumps(result, ensure_ascii=False, indent=2))
    else:
        print("D7 physical S24 read-only preflight (NOT owner acceptance)")
        for key, value in result.items():
            print(f"{key}: {value}")
        print("APK signer, release source, Play Protect, in-place data continuity,")
        print("and real-device user journeys require separate owner verification.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
