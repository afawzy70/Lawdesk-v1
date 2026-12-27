#!/usr/bin/env python3
"""A new Flyway migration must be numbered above every migration already on the branch it merges into (LD-090).

Usage: migration_order.py <base-revision> <head-revision>

Why: the release that is running knows the migrations of its own tree. Flyway there ignores a migration of the database that is
numbered ABOVE its newest one ("future", see ignore-migration-patterns in application.yaml), but a migration numbered BELOW
its newest one is "missing" and stops the rollback release from starting. LD-073 had reserved V976 and merged after V977.

A migration file is new when it is in <head-revision> and not in <base-revision>. Exit code 0 compliant, 1 violation, 2 usage.
"""

import re
import subprocess
import sys

MIGRATIONS = "backend/src/main/resources/db/migration"
_NAME = re.compile(r"V(?P<version>\d+)__.+\.sql")


def versions(names):
    """The version numbers of the migration file names; a name that is not a migration is ignored."""
    found = {}
    for name in names:
        match = _NAME.fullmatch(name.rsplit("/", 1)[-1])
        if match:
            found[name.rsplit("/", 1)[-1]] = int(match["version"])
    return found


def order_errors(base_names, head_names):
    base = versions(base_names)
    head = versions(head_names)
    if not base:
        return []
    newest = max(base.values())
    newest_name = next(n for n, v in base.items() if v == newest)
    return [f"{name}: version {version} is not above {newest} ({newest_name}) already on the base branch; "
            f"number it {newest + 1} or higher so a rollback to the running release still starts"
            for name, version in sorted(head.items(), key=lambda item: item[1])
            if name not in base and version <= newest]


def tree_names(revision):
    out = subprocess.run(["git", "ls-tree", "-r", "--name-only", revision, "--", MIGRATIONS],
                         check=True, capture_output=True, text=True).stdout
    return out.splitlines()


def main(argv):
    if len(argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    errors = order_errors(tree_names(argv[1]), tree_names(argv[2]))
    for error in errors:
        print(f"::error::{error}", file=sys.stderr)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
