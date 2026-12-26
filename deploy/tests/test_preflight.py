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

    def test_a_call_that_never_answers_stops_the_drill_whichever_backend_it_is(self):
        """LD-088: the temporary tolerance of LD-086 is gone; the rollback drill is judged like the candidate's."""
        import contextlib
        import io
        import socket

        import preflight

        class Backend:
            tag = "rollbackRelease"
            base = "http://backend.invalid"

        report = preflight.workflow.Report(echo_detail=False)
        original = preflight.workflow.Client.call

        def call(self, method, path, body=None, raw=None, content_type="application/json"):
            if path == "/api/v1/follow-up/run":
                raise socket.timeout("timed out")
            if path.startswith("/api/v1/auth/"):
                return 200, {"mustChangePassword": False}
            return 200, {"id": "00000000-0000-0000-0000-000000000001", "totalItems": 1, "items": []}

        preflight.workflow.Client.call = call
        try:
            with contextlib.redirect_stdout(io.StringIO()), self.assertRaises(preflight.workflow.Failed):
                preflight.workflow.workflow(Backend(), report, 1, admin_name="a")
        finally:
            preflight.workflow.Client.call = original
        self.assertEqual([], report.warnings)
        self.assertIn("rollbackRelease: POST /api/v1/follow-up/run did not answer", [c["check"] for c in report.checks if not c["ok"]][0])
        self.assertFalse(hasattr(preflight.workflow, "KNOWN_SLOW_RUNNING_RELEASE"))
        self.assertFalse(hasattr(preflight.workflow, "tolerated_timeout"))

    def test_a_warning_is_published_without_changing_a_verdict(self):
        import contextlib
        import io

        import preflight
        report = preflight.workflow.Report(echo_detail=False)
        with contextlib.redirect_stdout(io.StringIO()):
            report.warn("something to know")
            report.check("a check", True)
        text = preflight.public_evidence(report, "a" * 40, "b" * 40)
        self.assertIn("WARN something to know", text)
        self.assertIn("result=PASS passed=1 failed=0", text)

    # ---- LD-087: what a permission error in the backend log is, without any data ----------------------------------------------

    def test_a_permission_error_is_described_by_source_kind_object_time_and_count_never_by_its_line(self):
        import datetime

        import preflight
        started, ended = 1_000_000.0, 1_000_100.0

        def stamp(offset):
            return datetime.datetime.fromtimestamp(started + offset, datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.000Z")

        lines = [
            '{"@timestamp":"%s","message":"ERROR: permission denied for table audit_event DETAIL: Failing row contains (secret@example.org)"}' % stamp(-30),
            '{"@timestamp":"%s","message":"ERROR: permission denied for table audit_event"}' % stamp(-20),
            '{"@timestamp":"%s","message":"PSQLException: ERROR: permission denied for function pg_blocking_pids"}' % stamp(50),
            '{"@timestamp":"%s","message":"ERROR: must be owner of table legal_case"}' % stamp(500),
            '{"@timestamp":"%s","message":"java.nio.file.AccessDeniedException: /secret/host/path/key.pem"}' % stamp(10),
            'something with permission denied and no time',
            '{"@timestamp":"%s","message":"all fine"}' % stamp(1),
        ]
        described = preflight.workflow.describe_permission_lines(lines, started, ended)
        text = "\n".join(described)
        self.assertIn('source=database kind="permission denied for table" object=audit_event sqlstate=42501 when=startup count=2', text)
        self.assertIn('kind="permission denied for function" object=pg_blocking_pids sqlstate=42501 when=drill count=1', text)
        self.assertIn('kind="must be owner of table" object=legal_case sqlstate=42501 when=after-drill count=1', text)
        self.assertIn('source=files kind="file access denied" object=(path withheld) sqlstate=- when=drill count=1', text)
        self.assertIn("when=unknown count=1", text)
        for forbidden in ("secret", "example.org", "/secret", "key.pem", "Failing row", "DETAIL"):
            self.assertNotIn(forbidden, text)
        self.assertEqual(5, len(described))
        self.assertEqual([], preflight.workflow.describe_permission_lines(['{"message":"all fine"}'], started, ended))

    def test_the_diagnosis_is_published_and_changes_no_verdict(self):
        import contextlib
        import io

        import preflight

        class Backend:
            tag = "candidate"
            base = "http://backend.invalid"

            def permission_errors(self):
                return ["3 log line(s) mention a permission error"]

            def permission_diagnostics(self, started, ended):
                return ['source=database kind="permission denied for table" object=t sqlstate=42501 when=drill count=3']

        report = preflight.workflow.Report(echo_detail=False)
        original = preflight.workflow.Client.call

        def call(self, method, path, body=None, raw=None, content_type="application/json"):
            if path.startswith("/api/v1/auth/"):
                return 200, {"mustChangePassword": False}
            return 200, {"id": "00000000-0000-0000-0000-000000000001", "totalItems": 1, "items": []}

        preflight.workflow.Client.call = call
        try:
            with contextlib.redirect_stdout(io.StringIO()):
                preflight.workflow.workflow(Backend(), report, 1, admin_name="a")
        finally:
            preflight.workflow.Client.call = original
        failed = [c["check"] for c in report.checks if not c["ok"]]
        self.assertIn("candidate: no permission error in the backend log", failed)  # still a failure: the rule is unchanged
        text = preflight.public_evidence(report, "a" * 40, "b" * 40)
        self.assertIn('DIAG candidate: source=database kind="permission denied for table" object=t sqlstate=42501 when=drill count=3', text)

    def test_identifiers_are_taken_out_of_the_steps(self):
        import preflight
        report = preflight.workflow.Report(echo_detail=False)
        report.step("PUT", "/api/v1/cases/6f5d743c-ff88-4d5f-b826-32992eca55ff/documents/12345?size=5", 200, 1.26)
        self.assertEqual(["step PUT /api/v1/cases/{id}/documents/{id}?size=5 200 1.3s"], report.steps)
