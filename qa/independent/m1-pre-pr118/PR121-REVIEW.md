# PR #121 (head fbccf73) — public-log redaction and timeouts. Source review + filter executed. NO verdict. Not merged.
This file and its test data use documentation stand-ins (203.0.113.7, ci_user, example.net), never the real staging values.
VERIFIED_EXECUTION (filter extracted verbatim from the PR, run with stand-in target/URL):
- The unfiltered public job log of run 46223784869 (576 lines; kept locally, not published) through the filter with the real values
  in the environment: 576 lines in, 576 out, no residual of the address, account, host name, `/srv` or `/home`. Verdict lines,
  SHAs, hashes, versions and timestamps survive.
- 36 adversarial lines (`outputs/pr121-redact-cases.tsv`, `scripts/redact-cases.txt`): ssh / known-hosts / curl-certificate errors,
  IPv4, IPv6, provider host names, reverse-DNS names, paths with and without directories — identifiers redacted.
Findings:
- **PR121-QA-1 (P3, owner decision)**: redaction is forward-only. Earlier runs (fa1e912, edf815f and before) keep address, account,
  URL and host paths in their public logs, and old Deployment records keep the environment URL. Deleting them is the owner's choice.
  The name stays discoverable through the wildcard DNS name and certificate transparency: this is hygiene, not secrecy.
- **PR121-QA-2 (P4)**: not a credential filter: `password=`, `Bearer`, `scheme://user:pw@`, `Set-Cookie` pass untouched (GitHub
  masks only registered secrets). Safety rests on deploy.sh never printing credentials; keep a test that asserts it.
- **PR121-QA-3 (P4, cosmetic)**: `/run/secrets/<name>` and `~/.ssh/<name>` pass (names only); any dotted quad (a `1.2.3.4`
  version, a MAC address) becomes `<ip>`; `/usr/bin/bash` becomes `<path>/bash`.
- **PR121-QA-4 (P4)**: with the two secrets unset only the generic rules apply and the account name is not redacted (the run fails
  earlier on the target check).
- Source OK: a filter failure stops the step and does not roll back; rollback/status output is filtered; the 75 min job limit exceeds
  the worst case of the host phases (1800+120, 900+60 twice, plus build); a >3/4-of-limit warning is logged; the evidence grep
  includes the timing lines.
Not verified: the PR's own CI and tests, real GitHub secret masking, host-side behaviour. QA did not and will not create secrets.
