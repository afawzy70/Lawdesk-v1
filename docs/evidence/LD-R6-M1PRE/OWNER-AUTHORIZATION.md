# M1-pre — owner authorization for the staging (UAT) release

Recorded by the development session from the owner's instructions of 2026-11-28. It authorizes M1-pre only.

1. **History correction:** reword one over-long commit subject on `feature/LD-R6-m1-pre-db-ownership` with `--force-with-lease` (done).
2. **Controlled release:** deploy PR #118 to UAT once mandatory data-safety and release-integrity gates pass.
3. **Order:** "DEPLOY FIRST, QA AFTER." Full independent functional QA is not a prerequisite for this UAT deployment; data safety and release integrity are.
4. **Merge:** the release engineer (development session) may merge PR #118 into `develop` once the mandatory deployment safety checks pass. This is an exception, for this release, to "only the owner merges" in `docs/delivery/DEVELOP-PROTECTION.md`.
5. **Pipeline:** the existing CI/CD pipeline owns backup, restore rehearsal, transfer, migration, verification, evidence and the notice to QA; no manual operator step for a normal deployment. Do not merge until the pipeline protects the live database by itself.

Policy mechanism used: the existing repository variable `LAWDESK_DEVELOP_POLICY=uat` (owner decision 2026-10-23: merged pull requests deploy to UAT without waiting for a QA verdict). No policy, branch rule or check was changed or bypassed.

Not authorized: M1, any R6 legal behaviour or gate, R5, OCR, data or schema deletion, changes to Matbakhy or Floorplan, Docker access for the agent account.

**Independent QA state at the time of release** (branch `qa/independent-m1pre-pr118-20261128`, `5d26cb4`, reviewed `eb60d46`): code and scripts **accept with conditions**, no P0/P1; **no `QA-VERDICT: PASS`, no approval to merge or deploy given by QA**. The pipeline changes after `eb60d46` have not been reviewed by QA. QA's conditions include its review of the preflight result and of the ownership inspection, and the owner's acceptance of: an old release that must run its own DDL cannot start on the split schema; a short interruption (about 25 s measured on CI) while the database container is recreated.

Findings carried from that review: **M1PRE-QA-001 (P2) blocks M2** (a restored pre-split dump re-grants rights a later milestone withdrew); 002–005 (P3, audit and stored-setting hardening) open; 006 (a migration job that outlives its time-out is unverified in `deploy.sh`; the rehearsal runs the migration first); 007 addressed in the pipeline preflight (signals, leftovers, published output, deployment lock held by the caller); 008 the gate always sets the backup directory.

## Owner decisions of 2026-11-29

1. Read-only inspection of staging database ownership and role settings is approved.
2. A protected, verified backup of the current staging database is to be retained outside automatic rotation.
3. Independent QA may use the existing `qa.viewer` account for non-destructive testing, with its existing permissions only.
4. These are to be done by the CI/CD pipeline and the restricted gate, not by manual operator commands. No credentials, role
   details or sensitive output may be published. The release is authorized once the automated safety checks and CI pass; no
   R5/R6 legal function, OCR or unapproved feature.

Implementation: `deploy/preflight/recovery.py` and `deploy/postgres/verify-ownership.sql`, run by `deploy.sh`. The installed
gate, its permissions, branch rules, repository policy and secret scanning are unchanged.
