"""Continuous deployment to Contabo staging: contract for .github/workflows/deploy-staging.yml and its call from CI.

Policy (owner, 2026-10-23): every merge into develop that passes every CI gate deploys automatically; unmerged pull
request code is never deployed. The runner reaches the host only through the SSH forced command
deploy/host/lawdesk-deploy-gate, which accepts `deploy <sha>`, `rollback` and `status` and nothing else.
"""

import json
import os
import re
import subprocess
import tempfile
import textwrap
import unittest
from pathlib import Path

import yaml

REPO_ROOT = Path(__file__).resolve().parents[2]
CI = REPO_ROOT / ".github" / "workflows" / "ci.yml"
CD = REPO_ROOT / ".github" / "workflows" / "deploy-staging.yml"
PINNED_ACTION = re.compile(r"^[\w.-]+/[\w./-]+@[0-9a-f]{40}$")
GATES = {"policy", "backend", "backend-postgres-image", "frontend", "stack", "secrets"}
# Push-only check that develop moved by exactly one QA-cleared pull request merge (tools/develop_guard.py, B4).
GUARD = "develop-guard"
SHA = "e5db1904666bdf45b470c30efa4a662c1cf4709b"

# Plays the GitHub API for the "Validate the release commit" step: answers compare and check-runs from fixtures, applies
# --jq with the real jq, and records each call.
FAKE_GH = textwrap.dedent("""\
    #!/usr/bin/env python3
    import json, os, subprocess, sys
    args = sys.argv[1:]
    with open(os.environ["FAKE_GH_LOG"], "a") as f:
        f.write(" ".join(args) + "\\n")
    path = args[1]
    if "/compare/" in path:
        body = {"status": os.environ["FAKE_COMPARE"]}
    elif "/check-runs" in path:
        body = json.loads(os.environ["FAKE_CHECK_RUNS"])
    else:
        sys.exit(1)
    text = json.dumps(body)
    if "--jq" in args:
        text = subprocess.run(["jq", "-r", args[args.index("--jq") + 1]], input=text, text=True, check=True,
                              capture_output=True).stdout
    sys.stdout.write(text)
    """)


def load(path):
    with path.open(encoding="utf-8") as f:
        workflow = yaml.safe_load(f)
    workflow["on"] = workflow.pop(True, workflow.get("on"))
    return workflow


def steps(workflow):
    return [step for job in workflow["jobs"].values() for step in job.get("steps", [])]


def scripts(workflow):
    return [step["run"] for step in steps(workflow) if "run" in step]


class SelfHostedDeployTest(unittest.TestCase):
    """The deploy job runs on the persistent Contabo runner, which also runs untrusted pull request code, so it must
    leave nothing a later job could read (docs/operations/CI-RUNNER.md)."""

    def setUp(self):
        self.cd = load(CD)
        self.job = self.cd["jobs"]["deploy"]

    def test_deploys_from_a_github_hosted_runner_only(self):
        # A secure self-hosted deployment path has not been verified independently (docs/operations/CI-RUNNER.md), so
        # the deployment privileges stay off the shared Contabo runner and no repository variable can move them there.
        self.assertEqual("ubuntu-24.04", self.job["runs-on"])

    def test_the_gate_credentials_live_in_the_job_temp_directory_only(self):
        text = CD.read_text(encoding="utf-8")
        self.assertNotIn("$HOME/.ssh", text, "a persistent home directory would keep the key after the job")
        self.assertIn("$RUNNER_TEMP/gate-credentials", text)
        self.assertIn("umask 077", text)

    def test_the_credentials_are_removed_when_the_job_ends_whatever_the_result(self):
        last = self.job["steps"][-1]
        self.assertEqual("always()", last.get("if"))
        self.assertTrue(last["name"].startswith("Remove the gate credentials"), last["name"])
        self.assertIn('rm -rf "$RUNNER_TEMP/gate-credentials"', last["run"])
        self.assertIn('"$RUNNER_TEMP/gate"', last["run"])

    def test_only_deploy_steps_see_the_ssh_secrets(self):
        holders = [s.get("name") for s in self.job["steps"] if "secrets." in str(s.get("env", ""))]
        self.assertEqual(["Configure the gate connection"], holders)


class CallFromCiTest(unittest.TestCase):
    def setUp(self):
        self.ci = load(CI)
        self.job = self.ci["jobs"].get("deploy-staging")

    def test_deploy_runs_only_after_every_gate_and_the_develop_guard_pass(self):
        self.assertIsNotNone(self.job, "ci.yml must have a deploy-staging job")
        self.assertEqual(GATES | {GUARD}, set(self.job["needs"]))

    def test_develop_guard_checks_every_push_to_develop(self):
        guard = self.ci["jobs"][GUARD]
        self.assertIn("github.event_name == 'push'", guard["if"])
        self.assertIn("github.ref == 'refs/heads/develop'", guard["if"])
        # contents: the guard file at the parent; pull-requests: the merged PR and its comments; checks: the parent's
        # guard run (the check-runs endpoint needs Checks read on a private repository).
        self.assertEqual({"contents": "read", "pull-requests": "read", "checks": "read"}, guard["permissions"])
        script = "\n".join(s["run"] for s in guard["steps"] if "run" in s)
        self.assertIn("tools/develop_guard.py", script)
        self.assertNotIn("${{", script)
        env = {k: v for s in guard["steps"] for k, v in s.get("env", {}).items()}
        self.assertEqual("${{ github.event.before }}", env["BEFORE"])
        self.assertEqual("${{ github.event.forced }}", env["FORCED"])
        # The owner chooses the policy with a repository variable; unset means the strict QA policy.
        self.assertEqual("${{ vars.LAWDESK_DEVELOP_POLICY || 'qa' }}", env["POLICY"])
        self.assertIn('--policy "$POLICY"', script)

    def test_deploy_runs_only_for_pushes_to_develop_in_this_repository(self):
        condition = self.job["if"]
        self.assertIn("github.event_name == 'push'", condition)
        self.assertIn("github.ref == 'refs/heads/develop'", condition)
        self.assertIn("github.repository == 'afawzy70/Lawdesk-v1'", condition)
        self.assertNotIn("pull_request", condition)

    def test_deploy_job_may_read_check_results_and_nothing_more(self):
        # The called workflow reads the commit's check runs for hand-dispatched redeploys (QAD-016).
        self.assertEqual({"contents": "read", "checks": "read"}, self.job["permissions"])

    def test_deploy_uses_the_staging_workflow_with_the_pushed_commit(self):
        self.assertEqual("./.github/workflows/deploy-staging.yml", self.job["uses"])
        self.assertEqual("${{ github.sha }}", self.job["with"]["sha"])
        self.assertEqual("inherit", self.job["secrets"])

    def test_a_newer_push_never_cancels_a_running_deployment(self):
        cancel = str(self.ci["concurrency"]["cancel-in-progress"])
        self.assertIn("github.event_name == 'pull_request'", cancel)


class DeployWorkflowTest(unittest.TestCase):
    def setUp(self):
        self.cd = load(CD)
        self.job = self.cd["jobs"]["deploy"]

    def test_only_called_from_ci_or_dispatched_by_hand(self):
        self.assertEqual({"workflow_call", "workflow_dispatch"}, set(self.cd["on"]))
        for trigger in self.cd["on"].values():
            self.assertTrue(trigger["inputs"]["sha"]["required"])

    def test_token_is_read_only(self):
        self.assertEqual({"contents": "read", "checks": "read"}, self.cd["permissions"])
        self.assertNotIn("permissions", self.job)

    def test_one_deployment_at_a_time_and_none_is_cancelled(self):
        self.assertEqual("lawdesk-staging-deploy", self.cd["concurrency"]["group"])
        self.assertIs(False, self.cd["concurrency"]["cancel-in-progress"])

    def test_runs_in_the_staging_environment_with_a_timeout(self):
        self.assertEqual("staging", self.job["environment"]["name"])
        # Bounded, and above the host's own limits for the long phases, so that CI does not stop watching a deployment that
        # is still within them: preflight (limit + kill grace), then both recovery phases. Observed: about 20 minutes.
        deploy = (REPO_ROOT / "deploy" / "scripts" / "deploy.sh").read_text(encoding="utf-8")
        preflight = int(re.search(r"preflight_limit=(\d+)", deploy).group(1))
        recovery = int(re.search(r"--kill-after=60 (\d+) python3", deploy).group(1))
        self.assertGreaterEqual(preflight, 1800, "about twice the slowest preflight measured on staging (906 s)")
        self.assertGreater(self.job["timeout-minutes"] * 60, preflight + 120 + 2 * (recovery + 60) + 600)
        self.assertLessEqual(self.job["timeout-minutes"], 90)

    def test_is_switched_on_by_a_repository_variable(self):
        self.assertIn("vars.LAWDESK_STAGING_DEPLOY == 'enabled'", self.job["if"])

    def test_actions_are_pinned(self):
        for step in steps(self.cd):
            if "uses" in step:
                with self.subTest(action=step["uses"]):
                    self.assertRegex(step["uses"], PINNED_ACTION)

    def test_expressions_never_reach_shell_code_directly(self):
        # Inputs and secrets go through env:, so a crafted value cannot become shell syntax.
        for script in scripts(self.cd):
            with self.subTest(script=script[:60]):
                self.assertNotIn("${{", script)

    def test_commit_is_validated_against_develop_before_anything_reaches_the_host(self):
        text = CD.read_text(encoding="utf-8")
        self.assertIn("^[0-9a-f]{40}$", text)
        self.assertIn("/compare/$SHA...develop", text)
        names = [step.get("name", "") for step in steps(self.cd)]
        validate = next(i for i, n in enumerate(names) if n.startswith("Validate the release commit"))
        deploy = next(i for i, n in enumerate(names) if n.startswith("Deploy"))
        self.assertLess(validate, deploy)

    def test_ssh_verifies_the_host_key_and_sends_only_gate_requests(self):
        # The only ssh invocation is the helper "$RUNNER_TEMP/gate" <request>; each call passes a fixed request.
        for script in scripts(self.cd):
            for line in script.splitlines():
                with self.subTest(line=line):
                    if re.search(r"(^|[\s;&|(])ssh\s", line):
                        self.assertTrue(line.strip().startswith("exec ssh "), line)
                        self.assertTrue(line.rstrip().endswith('"$1"'), line)
                    if '"$RUNNER_TEMP/gate" "' in line:
                        self.assertRegex(line, r'"\$RUNNER_TEMP/gate" "(deploy \$SHA|status|rollback)"')
        text = CD.read_text(encoding="utf-8")
        self.assertIn("StrictHostKeyChecking=yes", text)
        self.assertIn("BatchMode=yes", text)
        self.assertNotIn("StrictHostKeyChecking=no", text)

    def test_public_checks_require_a_trusted_certificate(self):
        text = CD.read_text(encoding="utf-8")
        for insecure in ["--insecure", " -k ", "-k\n", "curl -k"]:
            self.assertNotIn(insecure, text)
        self.assertIn("--proto =https", text)

    def test_failed_public_verification_rolls_back(self):
        names = [step.get("name", "") for step in steps(self.cd)]
        self.assertTrue(any(n.startswith("Roll back") for n in names), names)
        rollback = next(s for s in steps(self.cd) if s.get("name", "").startswith("Roll back"))
        self.assertIn("failure()", rollback["if"])

    def test_the_evidence_is_published_whether_the_deployment_succeeded_or_not(self):
        names = [step.get("name", "") for step in steps(self.cd)]
        evidence = next(s for s in steps(self.cd) if s.get("name") == "Publish the deployment evidence")
        self.assertIn("always()", evidence["if"])
        self.assertIn("/BEGIN LAWDESK EVIDENCE/,/END LAWDESK EVIDENCE/p", evidence["run"])
        self.assertIn("GITHUB_STEP_SUMMARY", evidence["run"])
        self.assertLess(names.index("Publish the deployment evidence"), len(names) - 1, "the credential removal stays last")
        upload = next(s for s in steps(self.cd) if "upload-artifact" in s.get("uses", ""))
        self.assertIs(True, upload["continue-on-error"], "a full artifact quota never turns a good deployment into a failure")

    def test_verification_findings_fail_the_run_without_rolling_back(self):
        names = [step.get("name", "") for step in steps(self.cd)]
        name = "Fail when the post-deployment verification reported findings"
        self.assertLess(names.index("Roll back after failed public verification"), names.index(name))
        self.assertLess(names.index("Publish the deployment evidence"), names.index(name))
        step = next(s for s in steps(self.cd) if s.get("name") == name)
        self.assertNotIn("rollback", step["run"])
        self.assertIn("post-deployment verification FAILED", step["run"])
        self.assertIn("post-deployment verification FAILED", (REPO_ROOT / "deploy" / "scripts" / "deploy.sh").read_text())

    def test_deployment_result_is_recorded_in_the_job_summary(self):
        self.assertIn("GITHUB_STEP_SUMMARY", CD.read_text(encoding="utf-8"))


# The shapes the deployment log really has (documentation addresses stand in for the real ones).
HOST_OUTPUT = """\
2026-11-29T04:38:10Z backed up database to /srv/deployments/lawdesk/backups/20261129T043805Z-aaaa.dump
2026-11-28T21:11:30Z generated the password file /srv/deployments/lawdesk/secrets/db_owner_password.txt
env file /srv/deployments/lawdesk/staging.env not found: stat /srv/deployments/lawdesk/staging.env: no such file
/srv/deployments/lawdesk/releases/bbbb/deploy/scripts/deploy.sh: line 42: syntax error
fatal: could not read from /home/devops/lawdesk/repo.git
devops@203.0.113.7: Permission denied (publickey).
ssh: connect to host 203.0.113.7 port 22: Connection timed out
kex_exchange_identification: read: Connection reset by 2001:db8:85a3::8a2e:370:7334 port 22
* subject: CN=lawdesk.203-0-113-7.sslip.io
curl: (28) Failed to connect to lawdesk.203-0-113-7.sslip.io port 443
gate: running as devops on vmi1234567
::error::$URL/healthz answered 000, expected 200
PASS privilege audit passes on the copy
FAIL ownership and privilege inspection
protected=20261128T212223Z-aaaa.dump sha256=24aa38ca44f64c1043e491ade6dc2777d0138b5d8b1576825ac72cc0d2872f42 reason=pinned
preflight release=edf815f05cd5d7c23b6a5f3ef065fdab15cd67c7 result=PASS passed=29 failed=0
rehearsal_seconds=902
2026-11-29T04:40:52Z verified the running backend: revision edf815f05cd5d7c23b6a5f3ef065fdab15cd67c7
#12 [build 5/6] RUN ./gradlew bootJar  04:21:45.123 Successfully validated 69 migrations (execution time 00:00.542s)
ok   /api/v1/cases -> 401
server_version=18.6
#8 [build 1/6] FROM docker.io/library/eclipse-temurin:21.0.8.9_1-jdk-alpine-3.22
"""
UNCHANGED = ["::error::$URL/healthz answered 000, expected 200", "PASS privilege audit passes on the copy",
             "FAIL ownership and privilege inspection", "rehearsal_seconds=902", "ok   /api/v1/cases -> 401", "server_version=18.6",
             "sha256=24aa38ca44f64c1043e491ade6dc2777d0138b5d8b1576825ac72cc0d2872f42 reason=pinned",
             "preflight release=edf815f05cd5d7c23b6a5f3ef065fdab15cd67c7 result=PASS passed=29 failed=0",
             "verified the running backend: revision edf815f05cd5d7c23b6a5f3ef065fdab15cd67c7",
             "eclipse-temurin:21.0.8.9_1-jdk-alpine-3.22",
             "04:21:45.123 Successfully validated 69 migrations (execution time 00:00.542s)"]


class PublishedLogTest(unittest.TestCase):
    """The repository is public: whatever the host says is filtered before it reaches the job log or summary."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.step = next(s for s in steps(load(CD)) if s.get("name") == "Configure the gate connection")
        env = {"PATH": "/usr/bin:/bin", "RUNNER_TEMP": self.tmp.name, "SSH_KEY": "k", "KNOWN_HOSTS": "h",
               "LAWDESK_SSH_TARGET": "devops@203.0.113.7", "LAWDESK_URL": "https://lawdesk.203-0-113-7.sslip.io"}
        self.env = env
        subprocess.run(["bash", "-e", "-c", self.step["run"]], env=env, check=True, capture_output=True, timeout=30)

    def tearDown(self):
        self.tmp.cleanup()

    def redact(self, text, **env):
        return subprocess.run([str(Path(self.tmp.name) / "redact")], input=text.encode(), env={**self.env, **env},
                              capture_output=True, check=True, timeout=30).stdout.decode()

    def test_no_path_account_address_or_host_name_survives(self):
        out = self.redact(HOST_OUTPUT)

        for private in ["/srv/", "/home/", "devops", "203.0.113.7", "203-0-113-7", "sslip.io", "2001:db8", "vmi1234567"]:
            self.assertNotIn(private, out)

    def test_no_line_error_or_verdict_is_lost(self):
        out = self.redact(HOST_OUTPUT)

        self.assertEqual(len(HOST_OUTPUT.splitlines()), len(out.splitlines()))
        for kept in UNCHANGED:
            self.assertIn(kept, out)
        for useful in ["backed up database to <path>/20261129T043805Z-aaaa.dump", "<path>/deploy.sh: line 42: syntax error",
                       "Permission denied (publickey).", "port 22: Connection timed out", "env file <path>/staging.env not found"]:
            self.assertIn(useful, out)

    def test_a_missing_configuration_still_redacts_by_shape(self):
        out = self.redact(HOST_OUTPUT, LAWDESK_SSH_TARGET="", LAWDESK_URL="")

        for private in ["/srv/", "203.0.113.7", "203-0-113-7", "devops@"]:
            self.assertNotIn(private, out)

    def test_every_request_to_the_host_goes_through_the_filter(self):
        for script in scripts(load(CD)):
            for line in script.splitlines():
                if '"$RUNNER_TEMP/gate" "' in line:
                    with self.subTest(line=line):
                        self.assertIn('2>&1 | "$RUNNER_TEMP/redact"', line)

    def test_the_account_and_address_come_from_secrets_which_the_log_masks(self):
        text = CD.read_text(encoding="utf-8")
        self.assertNotIn("vars.LAWDESK_STAGING_SSH_TARGET", text)
        self.assertNotIn("vars.LAWDESK_STAGING_URL", text)
        self.assertNotIn("vars.LAWDESK_STAGING_URL", CI.read_text(encoding="utf-8"))
        self.assertEqual({"name": "staging"}, load(CD)["jobs"]["deploy"]["environment"], "an environment URL is published")

    def test_a_failed_filter_fails_the_deploy_step_and_the_gate_status_is_kept(self):
        step = next(s for s in steps(load(CD)) if s.get("name") == "Deploy the release on the host")
        self.assertIn("status=${parts[0]}", step["run"])
        self.assertIn("parts[1]", step["run"])


def check_runs(*passed, failed=(), app="github-actions"):
    runs = [{"name": n, "conclusion": "success", "app": {"slug": app}} for n in passed]
    runs += [{"name": n, "conclusion": "failure", "app": {"slug": app}} for n in failed]
    return json.dumps({"total_count": len(runs), "check_runs": runs})


class ValidateReleaseStepTest(unittest.TestCase):
    """Runs the real "Validate the release commit" script against a fake GitHub API (QAD-016)."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        bin_dir = root / "bin"
        bin_dir.mkdir()
        (bin_dir / "gh").write_text(FAKE_GH, encoding="utf-8")
        (bin_dir / "gh").chmod(0o755)
        self.gh_log = root / "gh.log"
        self.gh_log.touch()
        self.output = root / "output"
        self.output.touch()
        step = next(s for s in steps(load(CD)) if s.get("name", "").startswith("Validate the release commit"))
        self.script = step["run"]
        ci = load(CI)
        self.gate_names = [ci["jobs"][job]["name"] for job in sorted(GATES | {GUARD})]
        self.env = {"PATH": f"{bin_dir}:/usr/bin:/bin", "HOME": str(root), "GITHUB_OUTPUT": str(self.output),
                    "SHA": SHA, "REPO": "afawzy70/Lawdesk-v1", "GH_TOKEN": "x", "EVENT": "workflow_dispatch",
                    "REF": "refs/heads/develop", "FAKE_GH_LOG": str(self.gh_log), "FAKE_COMPARE": "identical",
                    "FAKE_CHECK_RUNS": check_runs(*self.gate_names)}

    def tearDown(self):
        self.tmp.cleanup()

    def validate(self, **extra):
        return subprocess.run(["bash", "-e", "-c", self.script], env={**self.env, **extra}, capture_output=True,
                              text=True, check=False, timeout=30)

    def outputs(self):
        return self.output.read_text(encoding="utf-8")

    def test_dispatch_of_a_merged_commit_whose_gates_all_passed_deploys(self):
        result = self.validate()

        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("skip=false", self.outputs())
        self.assertIn(f"repos/afawzy70/Lawdesk-v1/commits/{SHA}/check-runs", self.gh_log.read_text(encoding="utf-8"))

    def test_dispatch_is_refused_when_a_gate_failed_or_never_ran_for_that_commit(self):
        fixtures = {
            "failed": check_runs(*self.gate_names[1:], failed=self.gate_names[:1]),
            "missing": check_runs(*self.gate_names[1:]),
            "none": check_runs(),
            "other app": check_runs(*self.gate_names, app="impostor"),
        }
        for label, runs in fixtures.items():
            with self.subTest(label):
                self.output.write_text("", encoding="utf-8")
                result = self.validate(FAKE_CHECK_RUNS=runs)
                self.assertNotEqual(0, result.returncode, result.stdout)
                self.assertNotIn("skip=false", self.outputs())

    def test_a_gate_that_failed_once_and_passed_on_rerun_counts_as_passed(self):
        runs = check_runs(*self.gate_names, failed=self.gate_names[:1])

        self.assertEqual(0, self.validate(FAKE_CHECK_RUNS=runs).returncode)

    def test_dispatch_from_any_branch_but_develop_is_refused(self):
        for ref in ["refs/heads/feature/x", "refs/heads/main", "refs/tags/v1", ""]:
            with self.subTest(ref=ref):
                result = self.validate(REF=ref)
                self.assertNotEqual(0, result.returncode)
                self.assertNotIn("skip=false", self.outputs())

    def test_commit_not_on_develop_is_refused(self):
        for status in ["behind", "diverged", ""]:
            with self.subTest(status=status):
                self.assertNotEqual(0, self.validate(FAKE_COMPARE=status).returncode)

    def test_call_from_ci_relies_on_the_gates_it_needs(self):
        # The calling CI run is still in progress; its deploy job runs only after every gate passed (needs:).
        result = self.validate(EVENT="workflow_call", FAKE_CHECK_RUNS=check_runs())

        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("skip=false", self.outputs())

    def test_call_for_a_superseded_commit_is_skipped(self):
        result = self.validate(EVENT="workflow_call", FAKE_COMPARE="ahead")

        self.assertEqual(0, result.returncode)
        self.assertIn("skip=true", self.outputs())

    def test_required_gates_are_exactly_the_ci_gate_jobs(self):
        for name in self.gate_names:
            self.assertIn(name, self.script)


if __name__ == "__main__":
    unittest.main()
