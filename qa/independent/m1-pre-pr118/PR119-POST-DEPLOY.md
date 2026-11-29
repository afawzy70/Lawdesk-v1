# PR #119 post-deployment check — release edf815f05cd5d7c23b6a5f3ef065fdab15cd67c7 (run 46223784869)
Verdict: **ACCEPT WITH CONDITIONS (partial, no QA-VERDICT PASS)**. Developer's authorization record is not independently confirmed.

VERIFIED_EXECUTION (public job log read by QA): run success, headSha = deployed SHA; preflight 29/29 PASS; recovery protect 6/6;
verify 5/5 (one aggregate "ownership and privilege inspection" line, no role detail); privilege audit passed; running backend AND
web verified at the SHA; protected: pre-split dump 20261128T212223Z (pinned) + 20261129T043805Z (recovery point), sha256 published.
VERIFIED_EXECUTION (isolated PG 18.6): 94d8acc fix of PR119-QA-1: op_<name> member of lawdesk_operator passes; op_ with
CREATEROLE / superuser / extra membership, and a non-op_ name in lawdesk_operator, still fail. Always 15 rows.
VERIFIED_SOURCE: 94d8acc (3 files, +25/-6): 15 rows required; missing pin published as `pinned-not-on-this-host=`.
Not verified: authenticated GET /api/v1/release (no viewer login given to QA); the host report; real DB owner listing (now replaced by
the pipeline's aggregate verdict, which proves 15 checks, not the 7 drift families in PR119-REVIEW.md); the 80 s interruption figure.

Open: 
- **M1PRE-QA-011 worsened (P3)**: rehearsal_seconds 649 -> 902 of 1200 (margin 298 s); deploy job ~20 of 30 min. A bigger database or a slower host fails the gate, which fails closed. Owner decision: raise the limits or speed up.
- **M1PRE-QA-012 residual (P3)**: the public log still prints `/srv/deployments/lawdesk/{backups,secrets}/...` lines from the gate's history output (old entries), and the SSH target `devops@<IP>` in the env block.
- M1PRE-QA-001 (blocks M2), 002-006 unchanged. QA-004/005 remain only partially covered (7 drift cases missed).
- Smoke 35/36 (case-creation audit event, QA-009) still unmapped to the owner's source.
