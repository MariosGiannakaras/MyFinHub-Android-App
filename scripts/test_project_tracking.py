"""Regression checks for memory-independent redesign progress integrity."""
import copy
import unittest

import render_project_tracking as tracking
import verify_visual_reference_mirrors as visual_mirrors


class RedesignTrackingTests(unittest.TestCase):
    def setUp(self):
        self.state = copy.deepcopy(tracking.load_state())
        for task in self.state["redesign_tasks"]:
            for sub in task["subtasks"]:
                sub.update(status="pending", evidence=[])

    def test_counts_are_derived_and_preparation_is_separate(self):
        for sub in self.state["redesign_tasks"][0]["subtasks"]:
            sub.update(status="completed", evidence=["Fixture validation passed"])
        self.state["redesign_tasks"][1]["subtasks"][0].update(
            status="completed", evidence=["Rendered fixture reviewed"]
        )
        tracking.validate_redesign(self.state)
        outputs = tracking.rendered(self.state)
        for path, content in outputs.items():
            if path.name == "CURRENT_HANDOFF.md":
                self.assertNotIn("## Android redesign progress", content)
            else:
                self.assertIn("Tasks: 1/10 · Subtasks: 5/40", content)

    def test_completion_requires_evidence(self):
        self.state["redesign_tasks"][0]["subtasks"][0]["status"] = "completed"
        with self.assertRaisesRegex(SystemExit, "needs evidence"):
            tracking.validate_redesign(self.state)

    def test_blocker_requires_reason(self):
        self.state["redesign_tasks"][0]["subtasks"][0]["status"] = "blocked"
        with self.assertRaisesRegex(SystemExit, "needs a reason"):
            tracking.validate_redesign(self.state)

    def test_blocker_is_visible_in_generated_handoff(self):
        self.state["redesign_tasks"][0]["subtasks"][0].update(
            status="blocked", blocker="Existing contract unavailable"
        )
        tracking.validate_redesign(self.state)
        self.assertIn("S1.1: Existing contract unavailable", "\n".join(tracking.redesign_lines(self.state)))

    def test_missing_slice_is_rejected(self):
        self.state["redesign_tasks"].pop()
        with self.assertRaisesRegex(SystemExit, "ten agreed slices"):
            tracking.validate_redesign(self.state)

    def test_reassigned_subtask_id_is_rejected(self):
        self.state["redesign_tasks"][0]["subtasks"][0]["id"] = "S9.1"
        with self.assertRaisesRegex(SystemExit, "IDs must remain stable"):
            tracking.validate_redesign(self.state)

    def test_completed_redesign_does_not_claim_future_physical_acceptance(self):
        for task in self.state["redesign_tasks"]:
            for sub in task["subtasks"]:
                sub.update(status="completed", evidence=["Acceptance evidence"])
        self.state["current_redesign_pass"]["blockers"] = []
        rendered = "\n".join(tracking.rendered(self.state).values())
        self.assertIn("No recorded blocker.", rendered)
        self.assertNotIn("Physical S24 acceptance remains a future required gate", rendered)

    def test_completed_workstream_does_not_show_open_implementation(self):
        self.state["active_workstream"].update(status="completed", next=[])
        outputs = tracking.rendered(self.state)
        status = next(value for path, value in outputs.items() if path.name == "STATUS.md")
        todo = next(value for path, value in outputs.items() if path.name == "TODO.md")
        handoff = next(value for path, value in outputs.items() if path.name == "CURRENT_HANDOFF.md")
        self.assertIn("## Last completed workstream", status)
        self.assertIn("No active implementation tasks.", status)
        self.assertIn("No active implementation tasks.", todo)
        self.assertNotIn("- [ ]", todo.split("## Completed foundations", 1)[0])
        self.assertIn("## Completed workstream outcome", handoff)
        self.assertNotIn("## Why implementation is open", handoff)

    def test_historical_state_remains_readable(self):
        del self.state["redesign_tasks"]
        tracking.validate_redesign(self.state)
        self.assertEqual(tracking.redesign_lines(self.state), [])


class WebParityTrackingTests(unittest.TestCase):
    def setUp(self):
        self.state = copy.deepcopy(tracking.load_state())

    def test_reconciliation_counts_are_derived(self):
        stages = self.state['reconciliation_workstream']['stages']
        # Isolate this synthetic fixture from any future live stage completions.
        for stage in stages:
            for sub in stage['subtasks']:
                sub.update(status='pending', evidence=[])
        for sub in stages[0]['subtasks']:
            sub.update(status='completed', evidence=['merged and validated'])
        stages[1]['subtasks'][0].update(status='completed', evidence=['merged and validated'])
        self.state['reconciliation_workstream']['current_subtask'] = 'W2.2'
        tracking.validate_reconciliation(self.state)
        lines = '\n'.join(tracking.reconciliation_lines(self.state))
        self.assertIn('Implementations: 1/6 · Subtasks: 5/24', lines)

    def test_completed_requires_evidence(self):
        sub = self.state['reconciliation_workstream']['stages'][0]['subtasks'][0]
        sub.update(status='completed', evidence=[])
        with self.assertRaisesRegex(SystemExit, 'needs evidence'):
            tracking.validate_reconciliation(self.state)

    def test_reconciliation_id_invariant(self):
        self.state['reconciliation_workstream']['stages'][0]['subtasks'][0]['id'] = 'W9.1'
        with self.assertRaisesRegex(SystemExit, 'ID'):
            tracking.validate_reconciliation(self.state)

    def test_old_schema_without_web_parity_still_reads(self):
        del self.state['reconciliation_workstream']
        tracking.validate_reconciliation(self.state)
        self.assertEqual(tracking.reconciliation_lines(self.state), [])



class CurrentAgentHandoffTests(unittest.TestCase):
    def setUp(self):
        self.state = copy.deepcopy(tracking.load_state())

    def test_brief_handoff_shows_actual_counters_without_duplicate_tables(self):
        handoff = tracking.rendered(self.state)[tracking.ROOT / "docs/CURRENT_HANDOFF.md"]
        deployment = self.state["deployment_progress"]["stages"]
        web = self.state["reconciliation_workstream"]["stages"]
        deploy_done = sum(stage["status"] == "completed" for stage in deployment)
        web_done = sum(all(sub["status"] == "completed" for sub in stage["subtasks"])
                       for stage in web)
        subtasks = [sub for stage in web for sub in stage["subtasks"]]
        sub_done = sum(sub["status"] == "completed" for sub in subtasks)
        self.assertIn(f"Deploy: **{deploy_done}/{len(deployment)}**", handoff)
        self.assertIn(f"Web parity: **{web_done}/{len(web)} implementations · "
                      f"{sub_done}/{len(subtasks)} subtasks**", handoff)
        self.assertNotIn("## Active Web parity progress", handoff)
        self.assertNotIn("## Android redesign progress", handoff)
        self.assertNotIn("### Subtasks", handoff)
        self.assertIn(f"Verify live `{self.state['authoritative_branch']}`, the active PR exact head", handoff)
        self.assertIn("avoid idle polling", handoff)
        self.assertNotIn("recent merged PRs and relevant workflow results", handoff)

    def test_native_software_acceptance_leaves_physical_gates_open(self):
        # Native integration is synthetic here; actual owner acceptance may advance
        # independently in canonical state without requiring stale test constants.
        stages = self.state["reconciliation_workstream"]["stages"]
        for stage in stages:
            for sub in stage["subtasks"]:
                sub.update(status="completed", evidence=["Synthetic native validation"])
        stages[5]["subtasks"][3].update(status="pending", evidence=[])
        self.state["reconciliation_workstream"]["current_subtask"] = "W6.4"
        deployment = self.state["deployment_progress"]
        for stage in deployment["stages"]:
            stage.update(status="completed", evidence=["Synthetic native validation"])
        for stage in deployment["stages"][6:]:
            stage.update(status="pending", evidence=[])
        deployment["current_stage"] = "D7"
        tracking.validate_reconciliation(self.state)
        tracking.validate_deployment(self.state)
        self.assertEqual(
            ["W6.4"],
            [sub["id"] for sub in stages[5]["subtasks"] if sub["status"] != "completed"],
        )
        self.assertEqual(
            ["D7", "D8"],
            [stage["id"] for stage in self.state["deployment_progress"]["stages"]
             if stage["status"] != "completed"],
        )
        detail = "\n".join(tracking.reconciliation_lines(self.state))
        self.assertIn("Implementations: 5/6 · Subtasks: 23/24", detail)
        self.assertIn("W6.4", detail)

    def test_owner_physical_completion_is_separate_from_stable_deployment(self):
        stages = self.state["reconciliation_workstream"]["stages"]
        for stage in stages:
            for sub in stage["subtasks"]:
                sub.update(status="completed", evidence=["Synthetic native validation"])
        stages[5]["subtasks"][3]["evidence"] = ["Synthetic owner D7 pass"]
        deployment = self.state["deployment_progress"]
        for stage in deployment["stages"][:7]:
            stage.update(status="completed", evidence=["Synthetic acceptance"])
        deployment["stages"][6]["evidence"] = ["Synthetic owner D7 pass"]
        deployment["stages"][7].update(status="pending", evidence=[])
        deployment["current_stage"] = "D8"
        tracking.validate_reconciliation(self.state)
        tracking.validate_deployment(self.state)
        handoff = tracking.rendered(self.state)[tracking.ROOT / "docs/CURRENT_HANDOFF.md"]
        self.assertIn("Deploy: **7/8**", handoff)
        self.assertIn("Web parity: **6/6 implementations · 24/24 subtasks**", handoff)

    def test_merged_pr_cannot_render_as_open_or_none_literal(self):
        self.state["reconciliation_workstream"]["pr"] = None
        self.state["reconciliation_workstream"]["branch"] = "develop"
        details = "\n".join(tracking.reconciliation_lines(self.state))
        self.assertIn("no open PR, branch develop", details)
        self.assertNotIn("PR #None", details)


    def test_main_only_branch_model_keeps_stable_acceptance_independent(self):
        self.state["authoritative_branch"] = "main"
        self.state["release_branch"] = "main"
        handoff = tracking.rendered(self.state)[tracking.ROOT / "docs/CURRENT_HANDOFF.md"]
        self.assertIn("Verify live `main`", handoff)
        self.assertIn("`main` is the sole permanent implementation/release branch", handoff)
        self.assertIn("stable acceptance remains a separate explicit release gate", handoff)


class PublicVisualReferenceTests(unittest.TestCase):
    def test_current_public_images_match_the_reviewed_compose_goldens(self):
        self.assertEqual([], visual_mirrors.verify_mirrors())

    def test_all_primary_native_journeys_have_reviewable_public_examples(self):
        self.assertEqual(29, len(visual_mirrors.MIRRORS))
        for name in ("home", "activity", "money", "plan", "quick-entry",
                     "utilities", "reports", "auth"):
            self.assertTrue(any(key.startswith(f"screenshots/{name}/")
                                for key in visual_mirrors.MIRRORS), name)
        for suffix in ("compact", "dark", "large-font"):
            self.assertIn(f"screenshots/reports/reports-{suffix}.png",
                          visual_mirrors.MIRRORS)
        self.assertNotIn("screenshots/utilities/change-history.png",
                         visual_mirrors.MIRRORS)


class WorkflowGateConsistencyTests(unittest.TestCase):
    """Protect all four CI PR jobs from mutable checkout drift."""

    def test_kotlin_checks_fail_fast_before_costly_benchmark_build(self):
        source = (tracking.ROOT / ".github" / "workflows" / "android-ci.yml").read_text(encoding="utf-8")
        unit = source.index("      - name: Unit, instrumentation compile, lint and debug assembly")
        benchmark = source.index("      - name: Benchmark and Baseline Profile tooling build")
        release = source.index("      - name: Optimized unsigned release and Play bundle assembly")
        self.assertLess(unit, benchmark)
        self.assertLess(benchmark, release)
        self.assertIn(":app:compileDebugAndroidTestKotlin", source)
        self.assertIn("assembleRelease bundlePlayRelease analyzeReleaseR8Config", source)

    def test_ui_jobs_fail_fast_on_stale_tracking_before_sdk_bootstrap(self):
        source = (tracking.ROOT / ".github" / "workflows" / "android-ui-quality.yml").read_text(encoding="utf-8")
        screenshot, rest = source.split("  s24-emulator-shard:\n", 1)
        emulator, gate = rest.split("  s24-ultra-target-instrumented:\n", 1)
        for job in (screenshot, emulator):
            check = job.index("      - name: Fail fast on canonical tracking drift")
            setup = job.index("      - name: Set up JDK 17")
            self.assertLess(check, setup)
            self.assertIn("python3 scripts/render_project_tracking.py --check", job)


    def test_canonical_release_source_pr_triggers_all_exact_head_gates(self):
        root = tracking.ROOT / ".github" / "workflows"
        ci = (root / "android-ci.yml").read_text(encoding="utf-8")
        pr_trigger, push_trigger = ci.split("  push:\n", 1)
        self.assertIn("  pull_request:\n", pr_trigger)
        self.assertNotIn("paths-ignore:", pr_trigger)
        self.assertIn("paths-ignore:", push_trigger)
        for workflow in ("android-shared-pin-real-stack.yml", "android-finance-parity-real-stack.yml"):
            source = (root / workflow).read_text(encoding="utf-8")
            trigger = source.split("  workflow_dispatch:", 1)[0]
            self.assertIn("  pull_request:\n", trigger)
            self.assertIn("      - 'tracking/android-project-state.json'", trigger)
        ui = (root / "android-ui-quality.yml").read_text(encoding="utf-8")
        self.assertIn("      - 'tracking/**'", ui.split("  workflow_dispatch:", 1)[0])

    def test_gate_jobs_remain_present(self):
        root = tracking.ROOT / ".github" / "workflows"
        ci = (root / "android-ci.yml").read_text(encoding="utf-8")
        ui = (root / "android-ui-quality.yml").read_text(encoding="utf-8")
        checks = (root / "project-tracking.yml").read_text(encoding="utf-8")
        self.assertIn("jobs:\n  android-verify:", ci)
        self.assertIn("  screenshot-regression:", ui)
        self.assertIn("  s24-emulator-shard:", ui)
        self.assertIn("  s24-ultra-target-instrumented:", ui)
        self.assertIn("jobs:\n  tracking-verify:", checks)
        self.assertIn("validateDebugScreenshotTest", ui)
        self.assertIn("scripts/run-connected-android-tests.sh", ui)
        self.assertIn("python3 scripts/render_project_tracking.py --check", checks)

    def test_hosted_s24_shards_keep_full_suite_and_required_gate(self):
        ui = (tracking.ROOT / ".github" / "workflows" / "android-ui-quality.yml").read_text(encoding="utf-8")
        gradle = (tracking.ROOT / "app" / "build.gradle.kts").read_text(encoding="utf-8")
        shard, gate = ui.split("  s24-ultra-target-instrumented:", 1)
        self.assertIn("  s24-emulator-shard:", shard)
        self.assertIn("fail-fast: false", shard)
        self.assertIn("shard: [0, 1]", shard)
        self.assertIn("MYFINHUB_ANDROID_TEST_SHARD_COUNT: '2'", shard)
        self.assertIn("MYFINHUB_ANDROID_TEST_SHARD_INDEX: ${{ matrix.shard }}", shard)
        self.assertIn("scripts/run-connected-android-tests.sh", shard)
        self.assertIn("needs: s24-emulator-shard", gate)
        self.assertIn("if: always()", gate)
        self.assertIn('[[ "$SHARD_RESULT" != "success" ]]', gate)
        self.assertIn('MYFINHUB_ANDROID_TEST_SHARD_COUNT', gradle)
        self.assertIn('MYFINHUB_ANDROID_TEST_SHARD_INDEX', gradle)
        self.assertIn('testInstrumentationRunnerArguments["numShards"]', gradle)
        self.assertIn('testInstrumentationRunnerArguments["shardIndex"]', gradle)

    def test_all_four_gates_use_immutable_pull_request_merge_checkout(self):
        root = tracking.ROOT / ".github" / "workflows"
        pinned = "uses: actions/checkout@d23441a48e516b6c34aea4fa41551a30e30af803"
        for name in ("android-ci.yml", "android-ui-quality.yml", "project-tracking.yml"):
            source = (root / name).read_text(encoding="utf-8")
            self.assertIn("pull_request:", source, name)
            self.assertIn("cancel-in-progress: true", source, name)
            self.assertNotIn("ref: ${{ github.head_ref }}", source, name)
            self.assertIn(pinned, source, name)
        ui = (root / "android-ui-quality.yml").read_text(encoding="utf-8")
        screenshot, rest = ui.split("  s24-emulator-shard:", 1)
        emulator, gate = rest.split("  s24-ultra-target-instrumented:", 1)
        for job in (screenshot, emulator):
            self.assertEqual(job.count(pinned), 1)
            step = job.split(pinned, 1)[1].split("      - name:", 1)[0]
            self.assertNotIn("ref:", step)
            self.assertNotIn("head_ref", step)

if __name__ == "__main__":
    unittest.main()
