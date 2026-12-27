import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import migration_order  # noqa: E402

BASE = ["backend/src/main/resources/db/migration/V975__LD-076_a.sql", "backend/src/main/resources/db/migration/V977__LD-082_b.sql"]


def at(*names):
    return [f"backend/src/main/resources/db/migration/{n}" for n in names]


class OrderTest(unittest.TestCase):
    def test_a_version_below_the_newest_is_refused(self):
        errors = migration_order.order_errors(BASE, BASE + at("V976__LD-073_c.sql"))
        self.assertEqual(1, len(errors))
        self.assertIn("V976__LD-073_c.sql", errors[0])
        self.assertIn("978", errors[0])

    def test_the_same_version_as_the_newest_is_refused(self):
        self.assertEqual(1, len(migration_order.order_errors(BASE, BASE + at("V977__LD-073_c.sql"))))

    def test_a_version_above_the_newest_is_accepted(self):
        self.assertEqual([], migration_order.order_errors(BASE, BASE + at("V978__LD-073_c.sql", "V990__LD-074_d.sql")))

    def test_files_already_on_the_base_are_not_new(self):
        # a branch that is behind has fewer files than the base, and an old file stays accepted
        self.assertEqual([], migration_order.order_errors(BASE, BASE[:1]))
        self.assertEqual([], migration_order.order_errors(BASE, BASE))

    def test_every_offending_file_is_named(self):
        errors = migration_order.order_errors(BASE, BASE + at("V970__LD-073_c.sql", "V976__LD-073_d.sql", "V978__LD-073_e.sql"))
        self.assertEqual(2, len(errors))

    def test_other_files_are_ignored(self):
        self.assertEqual([], migration_order.order_errors(BASE, BASE + at("README.md", "notes.txt")))

    def test_without_migrations_on_the_base_nothing_is_refused(self):
        self.assertEqual([], migration_order.order_errors([], at("V1__LD-001_a.sql")))


class GitTest(unittest.TestCase):
    """The same rule through real revisions."""

    def git(self, *args):
        subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", *args], cwd=self.dir, check=True,
                       capture_output=True)

    def commit_file(self, name):
        path = Path(self.dir, migration_order.MIGRATIONS, name)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("select 1;\n")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", name)

    def test_revisions(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.dir = tmp
            self.git("init", "-q")
            self.commit_file("V977__LD-082_b.sql")
            self.git("branch", "base")
            self.commit_file("V976__LD-073_c.sql")
            old = subprocess.run
            try:
                subprocess.run = lambda cmd, **kw: old(cmd, cwd=self.dir, **kw)
                self.assertEqual(1, len(migration_order.order_errors(migration_order.tree_names("base"), migration_order.tree_names("HEAD"))))
                self.assertEqual([], migration_order.order_errors(migration_order.tree_names("base"), migration_order.tree_names("base")))
            finally:
                subprocess.run = old


if __name__ == "__main__":
    unittest.main()
