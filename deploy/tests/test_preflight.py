"""The pre-deployment rehearsal (deploy/preflight): what it may publish and what it treats as a data change."""

import re
import sys
import unittest
from pathlib import Path

DEPLOY_DIR = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(DEPLOY_DIR / "preflight"))


class EvidenceTest(unittest.TestCase):
    def test_published_evidence_carries_check_names_and_no_detail_or_counts_of_data(self):
        import preflight
        report = preflight.workflow.Report(echo_detail=False)
        report.check("backup taken", True, "file /srv/x")
        report.check("tables unchanged", False, {"legal_case": ("4711:abc", "4710:def")})
        report.facts.update(backup={"file": "/srv/deployments/lawdesk/backups/b.preflight.pgdump", "sha256": "f" * 64},
                            rows=4711, rows_by_table={"legal_case": 4711}, containers=["other-project-db Up"], tables=91,
                            server_version="18.6", ownership_inspection=["role secretive"])

        text = preflight.public_evidence(report, "a" * 40, "b" * 40)

        self.assertIn("result=FAIL passed=1 failed=1", text)
        self.assertIn("FAIL tables unchanged", text)
        self.assertIn("backup=b.preflight.pgdump sha256=" + "f" * 64, text)
        self.assertIn("tables=91", text)
        for private in ["4711", "4710", "legal_case", "other-project", "secretive", "/srv/"]:
            self.assertNotIn(private, text)
        self.assertTrue(text.startswith("-----BEGIN LAWDESK EVIDENCE-----"))
        self.assertTrue(text.rstrip().endswith("-----END LAWDESK EVIDENCE-----"))

    def test_a_quiet_report_prints_names_only(self):
        import contextlib
        import io

        import preflight
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            preflight.workflow.Report(echo_detail=False).check("tables unchanged", False, "row value 12345")
        self.assertEqual("FAIL tables unchanged\n", out.getvalue())


class RecoveryStoreTest(unittest.TestCase):
    """deploy/preflight/recovery.py: the protected store, outside the rotation of the ordinary backups."""

    def setUp(self):
        import tempfile
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        import recovery
        self.recovery = recovery
        self.store = recovery.Store(self.root / "protected")
        self.dump = self.root / "20300101T000000Z-x.dump"
        self.dump.write_bytes(b"PGDMP-content")

    def tearDown(self):
        self.tmp.cleanup()

    def test_a_kept_backup_is_a_read_only_private_copy_with_a_recorded_hash(self):
        self.store.keep(self.dump, "recovery-point", "900")

        kept = self.root / "protected" / self.dump.name
        self.assertEqual(b"PGDMP-content", kept.read_bytes())
        self.assertEqual(0o400, kept.stat().st_mode & 0o777)
        self.assertEqual(0o700, kept.parent.stat().st_mode & 0o777)
        entry = self.recovery.Store(self.root / "protected").entries[self.dump.name]
        self.assertEqual(("recovery-point", "900"), (entry["reason"], entry["schema"]))
        self.assertEqual([], self.store.damaged())

    def test_a_changed_or_missing_kept_backup_is_found(self):
        self.store.keep(self.dump, "pinned", "300")
        kept = self.root / "protected" / self.dump.name
        kept.chmod(0o600)
        kept.write_bytes(b"tampered")
        self.assertEqual([self.dump.name], self.store.damaged())
        kept.unlink()
        self.assertEqual([self.dump.name], self.store.damaged())

    def test_one_recovery_point_per_schema_version_is_enough(self):
        self.store.keep(self.dump, "pinned", "900")
        self.assertFalse(self.store.has_recovery_point("900"))
        self.store.keep(self.dump, "recovery-point", "900")
        self.assertTrue(self.store.has_recovery_point("900"))
        self.assertFalse(self.store.has_recovery_point("901"))

    def test_only_lost_rows_are_findings(self):
        lost = self.recovery.shrunk_tables({"a": 2, "b": 2, "gone": 1, "named": 5}, {"a": 3, "b": 1, "named": 4}, {"named"})
        self.assertEqual(["b", "gone"], lost)

    def test_the_inspection_publishes_one_verdict_and_no_role_detail(self):
        report = self.recovery.workflow.Report(echo_detail=False)
        self.recovery.judge_inspection(report, "runtime owns nothing|t\nlawdesk_app holds TRUNCATE|f\n")

        text = self.recovery.public_evidence(report, "verify", "a" * 40)

        self.assertIn("result=FAIL", text)
        self.assertIn("FAIL ownership and privilege inspection", text)
        for private in ["TRUNCATE", "lawdesk_app", "runtime owns"]:
            self.assertNotIn(private, text)

    def test_an_empty_or_partial_inspection_is_not_a_pass(self):
        for lines in ["", "one|t\n" * 14]:
            report = self.recovery.workflow.Report(echo_detail=False)
            self.recovery.judge_inspection(report, lines)
            self.assertFalse(report.checks[0]["ok"])
        report = self.recovery.workflow.Report(echo_detail=False)
        self.recovery.judge_inspection(report, "one|t\n" * 15)
        self.assertTrue(report.checks[0]["ok"])
        sql = (DEPLOY_DIR / "postgres" / "verify-ownership.sql").read_text(encoding="utf-8")
        self.assertEqual(self.recovery.INSPECTION_CHECKS, len(re.findall(r"(?:SELECT \d+ AS n,|UNION ALL SELECT \d+,)", sql)))

    def test_a_pinned_backup_missing_on_the_host_is_published(self):
        report = self.recovery.workflow.Report(echo_detail=False)
        report.facts["pins_not_on_this_host"] = ["old.dump"]
        self.assertIn("pinned-not-on-this-host=old.dump", self.recovery.public_evidence(report, "protect", "a" * 40))

    def test_the_pre_split_staging_backup_is_pinned(self):
        pins = self.recovery.preflight.expected_changes(DEPLOY_DIR / "preflight" / "protected-backups.txt")
        self.assertEqual({"20261128T212223Z-92822792dbb31c0246380d1ba3046bbd6b51d341.dump"}, pins)


class DataChangeTest(unittest.TestCase):
    def test_only_tables_a_release_names_may_change(self):
        import preflight
        before = {"legal_case": "2:x", "audit": "1:y", "gone": "1:z"}
        after = {"legal_case": "2:CHANGED", "audit": "1:CHANGED", "new_table": "0:"}

        self.assertEqual(["audit", "gone", "legal_case"], sorted(preflight.unexpected_changes(before, after, set())))
        self.assertEqual(["gone", "legal_case"], sorted(preflight.unexpected_changes(before, after, {"audit"})))

    def test_this_release_names_exactly_the_tables_it_means_to_change(self):
        import preflight
        # LD-076: V972 renames four litigation_status values in legal_case. Back to an empty set in the next release.
        self.assertEqual({"legal_case", "proceeding"},
                         preflight.expected_changes(DEPLOY_DIR / "preflight" / "expected-data-changes.txt"))


if __name__ == "__main__":
    unittest.main()


class DrillDiagnosticsTest(unittest.TestCase):
    """A deployment refused by the rehearsal says which step failed, how, and how long each step took, with no data in it."""

    def setUp(self):
        sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "preflight"))

    def test_a_call_that_never_answers_is_named_and_stops_the_drill(self):
        import contextlib
        import io
        import socket

        import preflight

        class Backend:
            tag = "candidate"
            base = "http://backend.invalid"

        out = io.StringIO()
        report = preflight.workflow.Report(echo_detail=False)
        original = preflight.workflow.Client.call
        calls = []

        def call(self, method, path, body=None, raw=None, content_type="application/json"):
            calls.append(path)
            if path.startswith("/api/v1/auth/csrf") or path.startswith("/api/v1/auth/login"):
                return 200, {"mustChangePassword": False}
            if path == "/api/v1/me":
                return 200, {"id": "x"}
            raise socket.timeout("timed out")

        preflight.workflow.Client.call = call
        try:
            with contextlib.redirect_stdout(out), self.assertRaises(preflight.workflow.Failed):
                preflight.workflow.workflow(Backend(), report, 1, admin_name="a")
        finally:
            preflight.workflow.Client.call = original
        names = [c["check"] for c in report.checks if not c["ok"]]
        self.assertEqual(["candidate: GET /api/v1/cases?size=100 did not answer (TimeoutError after 0s)"], names)
        self.assertIn("step GET /api/v1/me 200", "\n".join(report.steps))
        text = preflight.public_evidence(report, "a" * 40, "b" * 40)
        self.assertIn("FAIL candidate: GET /api/v1/cases?size=100 did not answer (TimeoutError after 0s) [0s]", text)
        self.assertIn("step GET /api/v1/cases?size=100 TimeoutError 0.0s", text)

    def test_the_phase_that_is_slow_is_named_when_the_follow_up_does_not_answer(self):
        import contextlib
        import io
        import socket

        import preflight

        class Backend:
            tag = "candidate"
            base = "http://backend.invalid"

        report = preflight.workflow.Report(echo_detail=False)
        original = preflight.workflow.Client.call

        def call(self, method, path, body=None, raw=None, content_type="application/json"):
            if path == "/api/v1/follow-up/run":
                raise socket.timeout("timed out")
            if path == "/api/v1/follow-up/last-run":
                return 200, {"phases": [{"name": "tasks", "seconds": 0.4, "running": False},
                                        {"name": "dates-new-cases", "seconds": 61.25, "running": True}],
                             "runsRefusedWhileRunning": 1,
                             "database": {"state": "active", "waitEventType": "Lock", "waitEvent": "transactionid",
                                          "blockedBySessions": 2}}
            if path.startswith("/api/v1/auth/"):
                return 200, {"mustChangePassword": False}
            return 200, {"id": "00000000-0000-0000-0000-000000000001", "totalItems": 1, "items": []}

        preflight.workflow.Client.call = call
        try:
            with contextlib.redirect_stdout(io.StringIO()), self.assertRaises(preflight.workflow.Failed):
                preflight.workflow.workflow(Backend(), report, 1, admin_name="a")
        finally:
            preflight.workflow.Client.call = original
        text = preflight.public_evidence(report, "a" * 40, "b" * 40)
        self.assertIn("step POST /api/v1/follow-up/run TimeoutError", text)
        self.assertIn("step PHASE follow-up:tasks done 0.4s", text)
        self.assertIn("step PHASE follow-up:dates-new-cases running 61.2s", text)
        self.assertIn("step RUNS follow-up:refused-while-running 1 0.0s", text)
        self.assertIn("step SESSION follow-up:active/Lock/transactionid blocked-by-2-sessions 0.0s", text)

    # ---- LD-086: the one tolerated timeout of the rollback drill ------------------------------------------------------------

    KNOWN = "51335a39022181f016c99a518fb770bbeddf6f79"

    def _drill(self, tag, running, error, candidate=(200, 5.5), path_that_fails="/api/v1/follow-up/run", answer=None):
        """Runs the whole drill against a stub that raises `error` on `path_that_fails`; returns (report, outcome)."""
        import contextlib
        import io

        import preflight

        class Backend:
            base = "http://backend.invalid"

            def permission_errors(self):
                return []

        Backend.tag = tag
        report = preflight.workflow.Report(echo_detail=False)
        if candidate is not None:
            report.timings[("candidate", "POST", "/api/v1/follow-up/run")] = candidate
        original = preflight.workflow.Client.call

        def call(self, method, path, body=None, raw=None, content_type="application/json"):
            if path == path_that_fails and method == "POST":
                if answer is not None:
                    return answer, {}
                raise error
            if path.startswith("/api/v1/auth/"):
                return 200, {"mustChangePassword": False}
            return 200, {"id": "00000000-0000-0000-0000-000000000001", "totalItems": 1, "items": []}

        preflight.workflow.Client.call = call
        outcome = "completed"
        try:
            with contextlib.redirect_stdout(io.StringIO()):
                try:
                    preflight.workflow.workflow(Backend(), report, 1, admin_name="a", running=running)
                except preflight.workflow.Failed:
                    outcome = "stopped"
        finally:
            preflight.workflow.Client.call = original
        return report, outcome

    def test_the_known_slow_release_may_time_out_on_the_follow_up_in_the_rollback_drill_with_a_warning(self):
        import preflight
        report, outcome = self._drill("rollbackRelease", self.KNOWN, TimeoutError("timed out"))
        self.assertEqual("completed", outcome)
        self.assertEqual(1, len(report.warnings))
        self.assertIn(self.KNOWN, report.warnings[0])
        self.assertIn("5.5s", report.warnings[0])
        # nothing about the follow-up call is a failure (the stub's own answers to the permission probes are not under test)
        self.assertFalse([c for c in report.checks if not c["ok"] and ("follow-up" in c["detail"] or "did not answer" in c["check"])])
        text = preflight.public_evidence(report, "a" * 40, self.KNOWN)
        self.assertIn("WARN rollbackRelease: POST /api/v1/follow-up/run did not answer within", text)

    def test_no_other_release_gets_the_exception(self):
        report, outcome = self._drill("rollbackRelease", "b" * 40, TimeoutError("timed out"))
        self.assertEqual("stopped", outcome)
        self.assertEqual([], report.warnings)
        self.assertIn("rollbackRelease: POST /api/v1/follow-up/run did not answer", [c["check"] for c in report.checks if not c["ok"]][0])
        report, outcome = self._drill("rollbackRelease", None, TimeoutError("timed out"))
        self.assertEqual("stopped", outcome)

    def test_the_candidate_never_gets_the_exception(self):
        report, outcome = self._drill("candidate", self.KNOWN, TimeoutError("timed out"))
        self.assertEqual("stopped", outcome)
        self.assertEqual([], report.warnings)

    def test_only_a_timeout_is_tolerated_never_another_error_or_a_server_error(self):
        import socket
        for error in (ConnectionResetError("reset"), socket.gaierror("no host"), OSError("boom")):
            report, outcome = self._drill("rollbackRelease", self.KNOWN, error)
            self.assertEqual("stopped", outcome, type(error).__name__)
            self.assertEqual([], report.warnings)
        report, outcome = self._drill("rollbackRelease", self.KNOWN, None, answer=500)
        self.assertEqual("completed", outcome)
        self.assertTrue([c for c in report.checks if not c["ok"] and "follow-up/run -> 500" in c["detail"]])
        self.assertEqual([], report.warnings)

    def test_no_other_call_is_tolerated(self):
        report, outcome = self._drill("rollbackRelease", self.KNOWN, TimeoutError("timed out"), path_that_fails="/api/v1/deadlines/reminders/run")
        self.assertEqual("stopped", outcome)
        self.assertEqual([], report.warnings)

    def test_the_exception_needs_the_candidate_to_have_answered_quickly(self):
        for candidate in (None, (500, 1.0), (200, 10.0), (200, 61.0)):
            report, outcome = self._drill("rollbackRelease", self.KNOWN, TimeoutError("timed out"), candidate=candidate)
            self.assertEqual("stopped", outcome, candidate)
            self.assertEqual([], report.warnings)

    def test_identifiers_are_taken_out_of_the_steps(self):
        import preflight
        report = preflight.workflow.Report(echo_detail=False)
        report.step("PUT", "/api/v1/cases/6f5d743c-ff88-4d5f-b826-32992eca55ff/documents/12345?size=5", 200, 1.26)
        self.assertEqual(["step PUT /api/v1/cases/{id}/documents/{id}?size=5 200 1.3s"], report.steps)
