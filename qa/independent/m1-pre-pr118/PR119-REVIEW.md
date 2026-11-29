# PR #119 (head 3e31709) — independent source review, no verdict

Scope: deploy scripts / CI / docs only (recovery.py, verify-ownership.sql, deploy.sh, ci.yml, deploy-staging.yml).
Status when read: CI not finished (checks pending). **No QA verdict. Nothing executed through Docker** (not available to QA);
`verify-ownership.sql` WAS executed by QA on isolated PostgreSQL 18.6 (real migrations, real ownership.sql). Evidence class below.

## What was executed (VERIFIED_EXECUTION, isolated PG 18.6, not staging)
- Clean split schema: all 15 checks pass.
- 34 drift cases (same list as the audit-drift run): 26 caught, 7 missed, 1 not executable (`outputs/pr119-verify-drift.txt`).
- Missed: default privileges of the owner for future objects (2), sequence grant option, FDW usage, language usage,
  tablespace create, `disable trigger all` on another table. These are the same families the audit already misses (M1PRE-QA-004);
  PR #119 does not close 004, and the audit remains the main control.

## Findings
- **PR119-QA-1 (P3, latent red pipeline)**: check 7 (`memberships are only the designed ones`) fails for any login created by the
  designed `operator-login.sql` (`op_<name>` is a member of `lawdesk_operator`, not a superuser). Reproduced:
  `outputs/pr119-verify-with-operator-login.txt` — with `op_qa` present the baseline fails and every drift case "passes"
  as caught for the wrong reason. Harmless today if no operator login exists; the first one the owner creates (D-09) turns every
  deployment red. Fix: allow members of `lawdesk_operator` that are `op_*` logins.
- **PR119-QA-2 (P3)**: a pinned backup that is not on the host is only a host-side fact (`pins_not_on_this_host`); the published
  verdict is still PASS. The owner's decision "a protected backup outside rotation" can silently not happen. The pinned file is a
  hard requirement now; make a missing pin a FAIL (or publish it).
- **PR119-QA-3 (P4)**: `judge_inspection` does not require the expected 15 rows; a truncated result passes if the lines shown are 't'.
- **PR119-QA-4 (P3, time budget)**: the new steps (restore of the recovery backup, restore of each pinned backup, verify) add
  to the 649 s of the 1200 s rehearsal budget measured earlier (M1PRE-QA-011). Each phase has a 900 s timeout; no combined
  limit is shown. Read the CI/deploy log for the real total after deployment.
- **PR119-QA-5 (P4)**: protected store is on the same disk, 0400 files owned by the deploy account; it survives rotation, not a
  host loss or the deploy account. The text says so; the owner should know it is not an off-host backup.
- The negative test in CI proves only one check (TRUNCATE grant). The other 14 are proven only by my run above.

## Good (VERIFIED_SOURCE)
Restore runs with `--network none`; protected copy hash-verified before `os.replace`; rotation `find -maxdepth 1` does not touch
`protected/`; a verification finding never rolls back; rollback and `LAWDESK_PREFLIGHT=off` skip it; published lines carry names,
hashes and one aggregate verdict only; report dirs 0700 / files 0600.

## Not verified
Real Docker behaviour; the real database; the owner's relayed decisions (recorded by the developer session only);
any browser or `qa.viewer` login (no credential given or requested).
