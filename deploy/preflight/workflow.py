"""The existing product driven through its HTTP API, and the check report. Shared by the pre-deployment rehearsal
(preflight.py, which ships with every release) and by tools/db-split/compat_drill.py. Standard library only. It writes test
records: it is only ever pointed at a disposable copy of a database."""
import datetime
import http.client
import json
import re
import time
import urllib.error
import urllib.request
import uuid

PDF = (b"%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj 2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj "
       b"3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 10 10]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n")
ADMIN_PASSWORD = "Drill-Admin-" + uuid.uuid4().hex[:12]
NEW_PASSWORD = "Drill-Changed-" + uuid.uuid4().hex[:12]
USER_PASSWORD = "Drill-User-" + uuid.uuid4().hex[:12]


ID = re.compile(r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|(?<=/)\d{3,}(?=/|$|\?)")


class Failed(Exception):
    pass


_OBJECT = r"([A-Za-z0-9_.]{1,64})"
_DENIED = re.compile(r"permission denied for ([a-z ]{3,24}?) " + _OBJECT)
_OWNER = re.compile(r"must be owner of ([a-z ]{3,24}?) " + _OBJECT)
_STAMP = re.compile(r'"@timestamp"\s*:\s*"([0-9T:.\-]+)Z?"')


def describe_permission_lines(lines, drill_started, drill_ended):
    """LD-087. What a backend log says about permission errors, with no data in it: where the error came from (the database or a
    file), what kind it is (the wording of the error and its SQLSTATE), the public name of the object, when it appeared (while the
    application started, during the API drill, or after it) and how many times. Only these words are ever returned, never the
    line, so a value quoted by the database ("Failing row contains ...") cannot reach the published report."""
    found = {}
    for line in lines:
        low = line.lower()
        if not ("permission denied" in low or "must be owner" in low or "42501" in low or "accessdeniedexception" in low):
            continue
        denied, owner = _DENIED.search(low), _OWNER.search(low)
        if denied or owner or "org.postgresql" in low or "42501" in low or "psqlexception" in low:
            source = "database"
        elif "accessdeniedexception" in low or "/" in low:
            source = "files"
        else:
            source = "other"
        if denied:
            kind, obj = "permission denied for " + denied.group(1).strip(), denied.group(2)
        elif owner:
            kind, obj = "must be owner of " + owner.group(1).strip(), owner.group(2)
        elif source == "files":
            kind, obj = "file access denied", "(path withheld)"
        else:
            kind, obj = "permission error", "(not named)"
        stamp = _STAMP.search(line)
        when = "unknown"
        if stamp:
            try:
                moment = datetime.datetime.fromisoformat(stamp.group(1) + "+00:00").timestamp()
                when = "startup" if moment < drill_started else "drill" if moment <= drill_ended + 1 else "after-drill"
            except ValueError:
                pass
        key = (source, kind, obj, "42501" if "42501" in low or source == "database" and (denied or owner) else "-", when)
        found[key] = found.get(key, 0) + 1
    return ["source=%s kind=\"%s\" object=%s sqlstate=%s when=%s count=%d" % (key + (count,))
            for key, count in sorted(found.items())]


class Report:
    def __init__(self, echo_detail=True):
        """`echo_detail=False` prints check names only: a deployment's output is published, and details can quote data."""
        self.checks, self.facts, self.echo_detail = [], {}, echo_detail
        self.steps, self.mark = [], time.time()
        self.warnings, self.diagnostics = [], []

    def step(self, method, path, status, seconds):
        """One call of the API drill: the method, the path with its identifiers taken out, the answer and how long it took. The
        path template and the status are all that is kept, so the line can be published."""
        self.steps.append("step %s %s %s %.1fs" % (method, ID.sub("{id}", path), status, seconds))

    def diag(self, text):
        """A published line that explains a failure without changing any verdict."""
        self.diagnostics.append(text)
        print("DIAG " + text, flush=True)

    def warn(self, text):
        """A finding that does not stop the deployment; it is printed and published as a warning."""
        self.warnings.append(text)
        print("WARN " + text, flush=True)

    def check(self, name, ok, detail=""):
        now = time.time()
        self.checks.append({"check": name, "ok": bool(ok), "detail": str(detail)[:600], "seconds": round(now - self.mark)})
        self.mark = now
        print(("PASS " if ok else "FAIL ") + name + ("" if ok or not self.echo_detail else "  -> " + str(detail)[:600]), flush=True)

    def require(self, name, ok, detail=""):
        self.check(name, ok, detail)
        if not ok:
            raise Failed(name)


class Client:
    def __init__(self, backend):
        # a containerised backend has its own address; a local process is reached on its port
        self.base = getattr(backend, "base", None) or "http://127.0.0.1:%d" % backend.port
        self.cookies = {}

    def call(self, method, path, body=None, raw=None, content_type="application/json"):
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
        request = urllib.request.Request(self.base + path, data=data, method=method)
        if data is not None:
            request.add_header("Content-Type", content_type)
        if self.cookies:
            request.add_header("Cookie", "; ".join("%s=%s" % kv for kv in self.cookies.items()))
        if "XSRF-TOKEN" in self.cookies:
            request.add_header("X-XSRF-TOKEN", self.cookies["XSRF-TOKEN"])
        try:
            response = urllib.request.urlopen(request, timeout=60)
        except urllib.error.HTTPError as e:
            response = e
        for header in response.headers.get_all("Set-Cookie") or []:
            name, _, value = header.split(";", 1)[0].partition("=")
            if value:
                self.cookies[name] = value
            else:
                self.cookies.pop(name, None)
        payload = response.read()
        try:
            return response.status, json.loads(payload) if payload else None
        except ValueError:
            return response.status, payload

    def login(self, username, password):
        self.call("GET", "/api/v1/auth/csrf")
        status, me = self.call("POST", "/api/v1/auth/login", {"login": username, "password": password})
        self.call("GET", "/api/v1/auth/csrf")
        return status, me


def signed_in(backend, report, username, password, new_password):
    """Signs in, completing a forced password change on the first use of an account."""
    client = Client(backend)
    status, me = client.login(username, password)
    if status != 200:
        client = Client(backend)
        status, me = client.login(username, new_password)
        report.require("%s: %s signs in" % (backend.tag, username), status == 200, (status, me))
        return client
    if me.get("mustChangePassword"):
        status, body = client.call("POST", "/api/v1/me/password", {"currentPassword": password, "newPassword": new_password})
        report.require("%s: %s changes the temporary password" % (backend.tag, username), status < 300, (status, body))
        client = Client(backend)
        status, me = client.login(username, new_password)
    report.require("%s: %s signs in" % (backend.tag, username), status == 200, (status, me))
    return client


def workflow(backend, report, n, admin_name="admin"):
    """The existing product, through its API: cases, proceedings, judgments, deadlines, documents, tasks, search, reports, jobs,
    permissions. `n` makes every created value unique, and the case list must keep every case of earlier phases."""
    tag = backend.tag
    drill_started = time.time()
    admin = signed_in(backend, report, admin_name, ADMIN_PASSWORD, NEW_PASSWORD)
    failures, calls = [], []

    def phases(path):
        """After the follow-up run, the length of each of its phases (names and seconds only), also when it did not answer: the
        run goes on in the backend, so the phase that is still running is the slow one."""
        if not path.endswith("/follow-up/run"):
            return
        try:
            status, payload = admin.call("GET", "/api/v1/follow-up/last-run")
        except (OSError, http.client.HTTPException):
            return
        if status == 200 and isinstance(payload, dict):
            for phase in payload.get("phases") or []:
                name = re.sub(r"[^a-z0-9-]", "", str(phase.get("name", "")).lower())[:60]
                report.step("PHASE", "follow-up:" + name, "running" if phase.get("running") else "done",
                            float(phase.get("seconds") or 0))
            clean = lambda value: re.sub(r"[^A-Za-z0-9_]", "", str(value or "none"))[:30]  # noqa: E731
            report.step("RUNS", "follow-up:refused-while-running", int(payload.get("runsRefusedWhileRunning") or 0), 0)
            database = payload.get("database")
            if isinstance(database, dict):  # the run is still going: what its database session waits for
                report.step("SESSION", "follow-up:%s/%s/%s" % (clean(database.get("state")), clean(database.get("waitEventType")),
                                                               clean(database.get("waitEvent"))),
                            "blocked-by-%d-sessions" % int(database.get("blockedBySessions") or 0), 0)

    def ok(method, path, body=None, expect=(200, 201, 204), **kw):
        calls.append(path)
        started = time.time()
        try:
            status, payload = admin.call(method, path, body, **kw)
        except (OSError, http.client.HTTPException) as e:  # the call itself never answered: say which one and for how long, and stop the drill
            seconds = time.time() - started
            report.step(method, path, type(e).__name__, seconds)
            phases(path)
            name = "%s: %s %s did not answer (%s after %.0fs)" % (tag, method, ID.sub("{id}", path), type(e).__name__, seconds)
            report.check(name, False)
            raise Failed(name) from e
        report.step(method, path, status, time.time() - started)
        phases(path)
        if status not in expect:
            failures.append("%s %s -> %s %s" % (method, path, status, str(payload)[:200]))
        return payload if isinstance(payload, (dict, list)) else {}

    me = ok("GET", "/api/v1/me")
    before = ok("GET", "/api/v1/cases?size=100").get("totalItems", -1)
    court = ok("POST", "/api/v1/courts", {"code": "DRILL%d" % n, "nameAr": "محكمة %d" % n, "nameEn": "Drill court %d" % n,
                                          "level": "FIRST_INSTANCE"})
    case = ok("POST", "/api/v1/cases", {"title": "قضية تمرين %d" % n, "caseType": "CIVIL", "openedOn": "2026-01-10"})
    ok("POST", "/api/v1/cases", {"title": "external ref %d" % n, "caseType": "CIVIL", "openedOn": "2026-01-10", "referenceNo": "EXT-%d" % n})
    cid = case.get("id")
    ok("PUT", "/api/v1/cases/%s" % cid, {"title": "قضية معدلة %d" % n, "caseType": "CIVIL", "openedOn": "2026-01-10",
                                           "version": case.get("version", 0)})
    proceeding = ok("POST", "/api/v1/cases/%s/proceedings" % cid, {"stage": "FIRST_INSTANCE", "courtId": court.get("id"),
                    "courtCaseNumber": str(100 + n), "courtCaseYear": 2026, "filingDate": "2026-01-12"})
    judgment = ok("POST", "/api/v1/proceedings/%s/judgment" % proceeding.get("id"),
                  {"judgmentDate": "2026-02-01", "outcome": "AGAINST", "effectOnAuthority": "FULLY_AGAINST", "summary": "drill"})
    deadline = ok("POST", "/api/v1/cases/%s/deadlines" % cid, {"sourceType": "JUDGMENT", "sourceId": judgment.get("id"),
                  "dueOn": "2026-03-01", "action": "appeal"})
    ok("PUT", "/api/v1/judgments/%s/appeal-deadline" % judgment.get("id"), {"deadlineId": deadline.get("id")})
    ok("POST", "/api/v1/tasks", {"title": "drill task %d" % n, "caseId": cid, "assigneeId": me.get("id"), "dueDate": (datetime.date.today() + datetime.timedelta(days=30)).isoformat()})
    boundary = "drill" + uuid.uuid4().hex
    multipart = (("--%s\r\nContent-Disposition: form-data; name=\"file\"; filename=\"d%d.pdf\"\r\nContent-Type: application/pdf\r\n\r\n"
                  % (boundary, n)).encode() + PDF + ("\r\n--%s--\r\n" % boundary).encode())
    document = ok("POST", "/api/v1/cases/%s/documents" % cid, raw=multipart, content_type="multipart/form-data; boundary=" + boundary)
    if document.get("id"):
        ok("POST", "/api/v1/documents/%s/withdraw" % document["id"], {"version": document.get("version", 0), "reason": "drill"})
        hidden = ok("GET", "/api/v1/documents/%s" % document["id"])
        ok("POST", "/api/v1/documents/%s/restore" % document["id"], {"version": hidden.get("version", 0), "reason": "drill restore by the administrator"})
    for path in ("/api/v1/cases/%s" % cid, "/api/v1/cases/%s/judgments" % cid, "/api/v1/deadlines?size=5", "/api/v1/search?q=drill",
                 "/api/v1/reports/dashboard", "/api/v1/reports/indicators", "/api/v1/reports/cases/export?format=csv",
                 "/api/v1/tasks?overdue=true", "/api/v1/users", "/api/v1/roles"):
        ok("GET", path)
    # background jobs, run now (their schedules also run in the process)
    ok("POST", "/api/v1/deadlines/reminders/run")
    ok("POST", "/api/v1/follow-up/run")
    after = ok("GET", "/api/v1/cases?size=100").get("totalItems", -1)

    # permissions: a user without administration rights is still refused, and sees what the role allows
    username = "drill.staff%d" % n
    ok("POST", "/api/v1/users", {"username": username, "email": "%s@lawdesk.invalid" % username, "displayName": "Drill staff",
                                  "locale": "ar", "roles": ["LEGAL_STAFF"], "temporaryPassword": USER_PASSWORD})
    staff = signed_in(backend, report, username, USER_PASSWORD, NEW_PASSWORD)
    status_users, _ = staff.call("GET", "/api/v1/users")
    status_cases, _ = staff.call("GET", "/api/v1/cases")
    if status_users != 403 or status_cases not in (200, 403):
        failures.append("permissions: staff GET users=%s cases=%s" % (status_users, status_cases))
    time.sleep(2)
    report.check("%s: %d API calls of the existing product succeed" % (tag, len(calls)), not failures, "; ".join(failures))
    report.check("%s: every earlier case is still listed" % tag, after == before + 2, (before, after))
    permission_errors = backend.permission_errors()
    report.check("%s: no permission error in the backend log" % tag, not permission_errors, permission_errors[:5])
    if permission_errors and hasattr(backend, "permission_diagnostics"):
        for line in backend.permission_diagnostics(drill_started, time.time()):
            report.diag("%s: %s" % (tag, line))
