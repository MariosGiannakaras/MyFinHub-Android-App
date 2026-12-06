#!/usr/bin/env python3
"""Fail closed on the staging APK certificate report, not on tool cosmetic changes."""
from pathlib import Path
import re
import sys

PRODUCTION_CERT = "4fbb940a1b51ab62b73d3b7a5b47f45c140f35c56c4a524734145999871ccb53"
DIGEST_LINE = re.compile(r"(?:Signer #1|V[123](?:\.[12])? Signer:) certificate SHA-256 digest: ([0-9a-fA-F]{64})")


def verify(report: str) -> str:
    lines = report.splitlines()
    if lines.count("Verifies") != 1:
        raise ValueError("Missing unambiguous successful APK verification")
    if [line for line in lines if line.startswith("Number of signers:")] != ["Number of signers: 1"]:
        raise ValueError("Expected exactly one APK signer")
    # Build-tools 37 calls the signer 'V2 Signer:'; older versions use 'Signer #1'.
    # Reject unexpected/duplicate certificate records, rather than accepting arbitrary hex.
    candidates = [line for line in lines if "certificate SHA-256 digest:" in line]
    match = DIGEST_LINE.fullmatch(candidates[0]) if len(candidates) == 1 else None
    if match is None:
        raise ValueError("Expected one valid certificate SHA-256 record")
    signer = match.group(1).lower()
    if signer == PRODUCTION_CERT:
        raise ValueError("Staging must never use the production signer")
    return signer


def main() -> None:
    try:
        signer = verify(Path(sys.argv[1]).read_text(encoding="utf-8"))
    except (ValueError, OSError, IndexError) as error:
        sys.exit(f"Staging signature verification failed: {error}")
    print(f"PASS: distinct staging APK signer SHA-256 {signer}")


if __name__ == "__main__":
    main()
