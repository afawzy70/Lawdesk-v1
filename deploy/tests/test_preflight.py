"""The pre-deployment rehearsal (deploy/preflight): what it may publish and what it treats as a data change."""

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


class DataChangeTest(unittest.TestCase):
    def test_only_tables_a_release_names_may_change(self):
        import preflight
        before = {"legal_case": "2:x", "audit": "1:y", "gone": "1:z"}
        after = {"legal_case": "2:CHANGED", "audit": "1:CHANGED", "new_table": "0:"}

        self.assertEqual(["audit", "gone", "legal_case"], sorted(preflight.unexpected_changes(before, after, set())))
        self.assertEqual(["gone", "legal_case"], sorted(preflight.unexpected_changes(before, after, {"audit"})))

    def test_the_expected_changes_file_of_this_release_is_empty(self):
        import preflight
        self.assertEqual(set(), preflight.expected_changes(DEPLOY_DIR / "preflight" / "expected-data-changes.txt"))


if __name__ == "__main__":
    unittest.main()
