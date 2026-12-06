from __future__ import annotations

import json
import tempfile
import unittest
from unittest.mock import patch
import subprocess
from pathlib import Path

import production_release_request_gate as gate


class ProductionRequestGateTests(unittest.TestCase):
    def test_owner_only_main_dispatch(self) -> None:
        context = {
            "GITHUB_EVENT_NAME": "workflow_dispatch",
            "GITHUB_REF": "refs/heads/main",
            "GITHUB_ACTOR": gate.EXPECTED_ACTOR,
            "SOURCE_PR": "70",
            "VERSION_NAME": "1.0.0-rc35",
        }
        with patch.dict(gate.os.environ, context, clear=True):
            self.assertEqual((70, "1.0.0-rc35"), gate.resolve_request())
        for change in ({"GITHUB_REF": "refs/heads/develop"}, {"GITHUB_ACTOR": "other"}):
            with patch.dict(gate.os.environ, {**context, **change}, clear=True):
                with self.assertRaises(gate.RequestGateError):
                    gate.resolve_request()

    def test_push_is_owner_only_main_and_exact_request_file(self) -> None:
        with patch.object(gate.subprocess, "run", return_value=subprocess.CompletedProcess(
                args=[], returncode=0, stdout=str(gate.REQUEST_PATH) + "\n", stderr="")):
            gate.validate_push("a" * 40, "b" * 40, "refs/heads/main", gate.EXPECTED_ACTOR)
            with self.assertRaises(gate.RequestGateError):
                gate.validate_push("a" * 40, "b" * 40, "refs/heads/develop", gate.EXPECTED_ACTOR)
            with self.assertRaises(gate.RequestGateError):
                gate.validate_push("a" * 40, "b" * 40, "refs/heads/main", "other")
        with patch.object(gate.subprocess, "run", return_value=subprocess.CompletedProcess(
                args=[], returncode=0, stdout=str(gate.REQUEST_PATH) + "\nREADME.md\n", stderr="")):
            with self.assertRaises(gate.RequestGateError):
                gate.validate_push("a" * 40, "b" * 40, "refs/heads/main", gate.EXPECTED_ACTOR)

    def test_accepts_exact_request_shape(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "production.json"
            path.write_text(json.dumps({
                "source_pr": 70,
                "version_name": "1.0.0",
                "request_id": "prod-20260905-a",
            }), encoding="utf-8")
            source_pr, version_name = gate.parse_request(path)
        self.assertEqual(70, source_pr)
        self.assertEqual("1.0.0", version_name)

    def test_rejects_extra_fields(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "production.json"
            path.write_text(json.dumps({
                "source_pr": 70,
                "version_name": "1.0.0",
                "request_id": "prod-20260905-a",
                "signer": "do-not-accept",
            }), encoding="utf-8")
            with self.assertRaises(gate.RequestGateError):
                gate.parse_request(path)

    def test_rejects_unsafe_version_name(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "production.json"
            path.write_text(json.dumps({
                "source_pr": 70,
                "version_name": "1.0.0 unsafe",
                "request_id": "prod-20260905-a",
            }), encoding="utf-8")
            with self.assertRaises(gate.RequestGateError):
                gate.parse_request(path)


if __name__ == "__main__":
    unittest.main()
