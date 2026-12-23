"""How the stipend is distributed, through the real APIs. Run it with e2e/run.sh.

Everything happens in last month, because only a finished month can be calculated.
"""
import json, os, subprocess, sys, time, urllib.error, urllib.request
from datetime import date, datetime, timedelta, timezone

import utils.transport
import utils.session
A, S = os.environ["ATTENDANCE_URL"], os.environ["STIPEND_URL"]
# bcrypt of "e2e-only-password"; only ever stored in the throwaway database.
PASSWORD, HASH = "e2e-only-password", "$2a$10$HgB71M/4q/D3sJynXJjAVuxlmFsCwOLCtGpIQB4x2MzxB0Vj9ZA1i"
LAST = date.today().replace(day=1) - timedelta(days=1)
Y, M = LAST.year, LAST.month
P, L, X, C = "PRESENT", "LATE_PRESENT", "ABSENT", "ABSENT_COMMUNICATED"
failures = []


def call(method, url, body=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(url, method=method, data=data, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=20) as r:
            code, raw = r.status, r.read()
    except urllib.error.HTTPError as e:
        code, raw = e.code, e.read()
    try:
        return code, json.loads(raw)
    except ValueError:
        return code, raw.decode(errors="replace")


def must(method, url, body=None, token=None):
    code, data = call(method, url, body, token)
    if code >= 300:
        sys.exit(f"SETUP FAILED {method} {url}: {code} {str(data)[:400]}")
    return data


def check(name, actual, expected):
    ok = actual == expected
    print(("PASS  " if ok else "FAIL  ") + name + ("" if ok else f"\n        expected {expected}\n        got      {actual}"), flush=True)
    if not ok:
        failures.append(name)


def until(fn, expected, seconds=30):
    end = time.time() + seconds
    while (value := fn()) != expected and time.time() < end:
        time.sleep(0.5)
    return value


def sql(db, query):
    return subprocess.run(["docker", "compose", "-f", "docker-compose.yml", "exec", "-T", db, "psql", "-U", "postgres",
                           "-d", "app", "-Atc", query], check=True, capture_output=True, text=True).stdout.strip()


def find(data, *keys):
    """The first of these keys anywhere in a response."""
    if isinstance(data, list):
        data = dict(enumerate(data))
    if isinstance(data, dict):
        for key in keys:
            if data.get(key):
                return data[key]
        for value in data.values():
            if found := find(value, *keys):
                return found


def day(n):
    return LAST.replace(day=n).isoformat()


def up(url):
    try:
        return call("GET", url + "/actuator/health")[0]
    except OSError:
        return 0


for name, url in (("attendance", A), ("stipend", S)):
    if until(lambda: up(url), 200, 120) != 200:
        sys.exit(f"{name} did not become healthy")
sql("attendance-db", f"update app_user set password='{HASH}'")
login = lambda user: must("POST", A + "/api/v1/auth/login", {"email": user, "password": PASSWORD})["accessToken"]
ADMIN, TRAINER = login("admin@shecancode.org"), login("trainer1@shecancode.org")
PROGRAM = find(must("POST", A + "/api/v1/programs", {
    "programName": "E2E", "programDuration": 12, "programStartDate": day(1),
    "programEndDate": (LAST + timedelta(days=330)).isoformat()}, ADMIN), "programId", "id")


def cohort(name, groups=None, eligible=True):
    body = {"cohortNumber": name, "programId": PROGRAM, "hasGroups": bool(groups), "startDate": day(1),
            "endDate": (LAST + timedelta(days=300)).isoformat(), "stipendEligible": eligible}
    if groups:
        body["groups"] = [{"name": g, "tracks": ["General"]} for g in groups]
    if eligible:
        body |= {"stipendAmount": 50000, "stipendCurrency": "RWF"}
    cid = find(must("POST", A + "/api/v1/cohort", body, ADMIN), "cohortId", "id")
    listed = must("GET", f"{A}/api/v1/cohort/{cid}/groups", None, ADMIN)
    return cid, {g["name"]: g.get("groupId") or g.get("id") for g in listed}


def student(cid, name, group=None, joined=1):
    body = {"email": f"{name}@example.com", "programId": PROGRAM, "cohortId": cid, "enrolledOn": day(joined)}
    if group:
        body["groupId"] = group
    return find(must("POST", A + "/api/v1/students", body, ADMIN), "studentId", "id")


def register(cid, n, marks, group=None):
    query = f"?groupId={group}" if group else ""
    saved = must("PUT", f"{A}/api/v1/programs/{PROGRAM}/cohorts/{cid}/attendance/sessions/{day(n)}{query}",
                 {"students": [{"studentId": s, "attendanceStatus": v} for s, v in marks.items()]}, ADMIN)
    if saved.get("skipped"):
        sys.exit(f"SETUP FAILED register {day(n)} skipped {saved['skipped']}")


def attend(cid, plans, group=None):
    """plans: {student: statuses from day 1}; None leaves the student unmarked that day."""
    for n in range(1, max(map(len, plans.values())) + 1):
        marks = {s: v[n - 1] for s, v in plans.items() if len(v) >= n and v[n - 1]}
        register(cid, n, marks, group)


def pay(cid):
    data = must("GET", f"{S}/api/v1/cohorts/{cid}/stipends?year={Y}&month={M}", None, ADMIN)
    return {s["studentId"]: s for s in data}


def amounts(cid, names):
    stipends = pay(cid)
    return {n: (float(stipends[i]["calculatedAmount"]) if i in stipends else None) for n, i in names.items()}


# ---- cohort without groups: ten class days, 5,000 a day
PLANS = {
    "full": [P] * 10, "absent": [X] + [P] * 9, "with-notice": [C] + [P] * 9, "unmarked": [None] + [P] * 9,
    "two-lates": [L] * 2 + [P] * 8, "three-lates": [L] * 3 + [P] * 7, "six-lates": [L] * 6 + [P] * 4,
    "mixed": [X, C, None, L, L, L, P, P, P, P], "never-came": [X] * 10, "joined-day-6": [None] * 5 + [P] * 5}
EXPECTED = {"full": 50000, "absent": 45000, "with-notice": 45000, "unmarked": 45000, "two-lates": 50000,
            "three-lates": 45000, "six-lates": 40000, "mixed": 30000, "never-came": 0, "joined-day-6": 25000}
plain, _ = cohort("E2E-PLAIN")
plain_ids = {n: student(plain, "plain-" + n, joined=6 if n == "joined-day-6" else 1) for n in PLANS}
attend(plain, {plain_ids[n]: v for n, v in PLANS.items()})

# ---- cohort with groups: A met on days 1-10 with every case above; B only on days 11-15, 10,000 a day
grouped, G = cohort("E2E-GROUPS", ["Group A", "Group B"])
a_ids = {n: student(grouped, "a-" + n, G["Group A"], 6 if n == "joined-day-6" else 1) for n in PLANS}
b_ids = {n: student(grouped, "b-" + n, G["Group B"]) for n in ("full", "absent", "unmarked")}
attend(grouped, {a_ids[n]: v for n, v in PLANS.items()}, G["Group A"])
for n in range(11, 16):
    register(grouped, n, {b_ids["full"]: P, b_ids["absent"]: X if n == 11 else P,
                          **({} if n == 11 else {b_ids["unmarked"]: P})}, G["Group B"])

# ---- not eligible, uneven division, and a group added to a cohort that started without groups
unpaid, _ = cohort("E2E-UNPAID", eligible=False)
unpaid_ids = {"nobody": student(unpaid, "unpaid")}
attend(unpaid, {unpaid_ids["nobody"]: [P] * 3})
thirds, default = cohort("E2E-THIRDS")
thirds_ids = {n: student(thirds, "thirds-" + n) for n in ("one-of-three", "two-of-three")}
attend(thirds, {thirds_ids["one-of-three"]: [P, X, X], thirds_ids["two-of-three"]: [P, P, X]})
added = must("POST", f"{A}/api/v1/cohort/{thirds}/groups", {"name": "Added later"}, ADMIN)
late_group = added["groupId"]
listed = must("GET", f"{A}/api/v1/cohort/{thirds}/groups", None, ADMIN)
check("adding a group answers with its saved ids", added in listed and bool(added["tracks"][0]["trackId"]), True)
second = must("POST", f"{A}/api/v1/cohort/{thirds}/groups/{late_group}/tracks", {"name": "Second"}, ADMIN)
check("adding a track answers with its saved id", all(t["trackId"] for t in second["tracks"]) and len(second["tracks"]) == 2, True)
extra = next(t["trackId"] for t in second["tracks"] if t["name"] == "Second")
must("DELETE", f"{A}/api/v1/cohort/{thirds}/groups/{late_group}/tracks/{extra}", None, ADMIN)
thirds_ids["added-group"] = student(thirds, "thirds-added", late_group)
for n in (20, 21):
    register(thirds, n, {thirds_ids["added-group"]: P if n == 20 else X}, late_group)

marks = sum(1 for v in PLANS.values() for s in v if s) * 2 + 14 + 3 + 6 + 2
cohorts = ",".join(f"'{c}'" for c in (plain, grouped, unpaid, thirds))
check("Kafka delivers every attendance record",
      until(lambda: sql("stipend-db", f"select count(*) from stipend_attendance where cohort_id in ({cohorts})"), str(marks)), str(marks))

run = must("POST", f"{S}/api/v1/stipend-runs/{Y}/{M}/calculate", None, ADMIN)
check("cohort without groups", amounts(plain, plain_ids), {k: float(v) for k, v in EXPECTED.items()})
check("group A, same cases, same pay", amounts(grouped, a_ids), {k: float(v) for k, v in EXPECTED.items()})
check("group B uses its own class days", amounts(grouped, b_ids), {"full": 50000.0, "absent": 40000.0, "unmarked": 40000.0})
check("class days counted per group", (pay(grouped)[a_ids["full"]]["scheduledTrainingDays"], pay(grouped)[b_ids["full"]]["scheduledTrainingDays"]), (10, 5))
check("uneven amounts are rounded; a group added later is separate", amounts(thirds, thirds_ids),
      {"one-of-three": 16666.67, "two-of-three": 33333.33, "added-group": 25000.0})
check("cohort that is not eligible is not paid", pay(unpaid), {})
unmarked = [d for d in run["report"]["unmarkedDays"]]
check("unmarked days are reported", len(unmarked), 5)

# ---- a move between groups that shared the same class days keeps full pay
moved, MG = cohort("E2E-MOVE", ["One", "Two"])
mover, stays, stays2 = student(moved, "mover", MG["One"]), student(moved, "stays", MG["One"]), student(moved, "stays2", MG["Two"])
for n in (1, 2):
    register(moved, n, {mover: P, stays: P}, MG["One"])
    register(moved, n, {stays2: P}, MG["Two"])
must("PUT", f"{A}/api/v1/students/{mover}/placement", {"groupId": MG["Two"]}, ADMIN)
for n in (3, 4):
    register(moved, n, {stays: P}, MG["One"])
    register(moved, n, {mover: P, stays2: P}, MG["Two"])
names = {"mover": mover, "stays": stays, "stays2": stays2}
check("moving between groups with the same class days", until(lambda: amounts(moved, names), {n: 50000.0 for n in names}), {n: 50000.0 for n in names})

# ---- a move between groups that met on different days: One on 1-4, Two on 1-8
apart, AG = cohort("E2E-MOVE-APART", ["One", "Two"])
early, late, one, two = (student(apart, n, AG[g]) for n, g in (("early", "One"), ("late", "One"), ("in-one", "One"), ("in-two", "Two")))
for n in range(1, 9):
    if n <= 4:
        register(apart, n, {early: P, late: P, one: P}, AG["One"])
    register(apart, n, {two: P}, AG["Two"])
# "late" moves today, after last month ended; "early" is made to have moved on the 5th of last month.
for s in (early, late):
    must("PUT", f"{A}/api/v1/students/{s}/placement", {"groupId": AG["Two"]}, ADMIN)
sql("attendance-db", f"update student_group_move set moved_on='{day(5)}' where student_id='{early}'")
must("POST", f"{A}/api/v1/admin/stipend-sync/students", None, ADMIN)
until(lambda: sql("stipend-db", f"select count(*) from stipend_student_group_moves where student_id in ('{early}','{late}') and (moved_on='{day(5)}' or student_id='{late}')"), "2")
for n in (6, 7):
    register(apart, n, {early: P}, AG["Two"])
# early: days 1-4 in One, then 6-8 in Two (8 unmarked); the day of the move is not charged. 6 of 7 days.
names = {"moved later": late, "moved mid-month": early, "stayed in One": one, "stayed in Two": two}
expected = {"moved later": 50000.0, "moved mid-month": 42857.14, "stayed in One": 50000.0, "stayed in Two": 50000.0}
check("each group's days count only while the student was in it", until(lambda: amounts(apart, names), expected), expected)

# ---- accounts, the agreement, onboarding and a trainer's own cohorts
def tokens(email):
    # Invitations are not emailed here, so the account is switched on in the database.
    sql("attendance-db", f"update app_user set password='{HASH}', enabled=true, account_status='PROFILE_INCOMPLETE' where username='{email}'")
    return login(email)


ME = tokens("plain-full@example.com")
me = must("GET", f"{A}/api/v1/students/me", None, ME)
check("onboarding starts as false, with no agreement", (me["onboardingCompleted"], me["agreement"], bool(me["userId"])), (False, None, True))
signed = must("POST", f"{A}/api/v1/students/me/terms", {"signedName": "Aline Keza", "version": "v1"}, ME)
again = must("POST", f"{A}/api/v1/students/me/terms", {"signedName": "Other", "version": "v1"}, ME)
check("the agreement is stored once", (signed["signedName"], again["signedName"], abs((datetime.fromisoformat(signed["signedAt"].replace("Z", "+00:00")) - datetime.fromisoformat(again["signedAt"].replace("Z", "+00:00"))).total_seconds()) < 1), ("Aline Keza", "Aline Keza", True))
profile = {"studentFirstName": "Aline", "studentLastName": "Keza", "dateOfBirth": "2001-05-14", "gender": "FEMALE",
           "phoneNumber": "0780000001", "nationality": "Rwandan", "province": "Kigali City", "district": "Gasabo", "sector": "Kimironko",
           "cell": "Bibare", "village": "Ineza", "emergencyContactName": "Jean Mugabo", "emergencyContactRelationship": "Parent",
           "emergencyContactPhone": "0788000000", "occupation": "INTERNSHIP", "educationLevel": "HIGH_SCHOOL", "academicBackground": "Science",
           "englishProficiency": "FLUENT", "strongestEnglishSkill": "READING", "referralSource": "ALUMNI", "motivation": "I want to build software. " * 3}
must("PUT", f"{A}/api/v1/students/me/profile", profile, ME)
me = must("GET", f"{A}/api/v1/students/me", None, ME)
seen = must("GET", f"{A}/api/v1/students/{plain_ids['full']}", None, ADMIN)["student"]
check("onboarding becomes true, and an admin sees the agreement",
      (me["onboardingCompleted"], me["accountStatus"], seen["agreement"]["signedName"]), (True, "PROFILE_COMPLETE", "Aline Keza"))
seeded = must("GET", f"{A}/api/v1/trainers/me/cohorts", None, TRAINER)
check("a trainer starts with only the demo cohort", len(seeded), 1)
trainer_id = must("GET", f"{A}/api/v1/users/me", None, TRAINER)["userId"]
must("POST", f"{A}/api/v1/cohort/{grouped}/trainers", {"trainerId": trainer_id}, ADMIN)
mine = must("GET", f"{A}/api/v1/trainers/me/cohorts", None, TRAINER)
check("a trainer sees the cohort they were assigned", [(c["cohort"]["cohortId"], len(c["cohort"]["groups"])) for c in mine if c not in seeded], [(grouped, 2)])
check("an admin sees the same list", must("GET", f"{A}/api/v1/trainers/{trainer_id}/cohorts", None, ADMIN) == mine, True)
edit = lambda uid, body, token=None: call("PATCH", f"{A}/api/v1/users/{uid}", body, token or ADMIN)
for path, who in (("trainers", "facilitator"), ("finance-users", "accountant")):
    account = must("POST", f"{A}/api/v1/{path}", {"email": f"{who}@example.com", "fullName": "First Name"}, ADMIN)["userId"]
    tokens(f"{who}@example.com")
    code, data = edit(account, {"fullName": "New Name", "email": f"new-{who}@example.com", "bio": "Hi"})
    check(f"an admin edits the {who}", (code, data["fullName"], data["email"], data["bio"]), (200, "New Name", f"new-{who}@example.com", "Hi"))
    token = login(f"new-{who}@example.com")
    check(f"deactivating the {who} ends access at once", (edit(account, {"enabled": False})[0], call("GET", f"{A}/api/v1/users/me", None, token)[0]), (200, 401))
    check(f"the {who} can be restored", (edit(account, {"enabled": True})[0], bool(login(f"new-{who}@example.com"))), (200, True))
check("an email already in use is refused", edit(trainer_id, {"email": "admin@shecancode.org"})[0], 409)
check("only an admin edits accounts", edit(trainer_id, {"fullName": "Mine Now"}, TRAINER)[0], 403)

# ---- corrections, approval and payment
register(plain, 1, {plain_ids["absent"]: P})
check("a corrected absence updates the stipend by itself", until(lambda: amounts(plain, plain_ids)["absent"], 50000.0), 50000.0)
one = pay(plain)[plain_ids["full"]]["id"]
paid = {"paymentReference": "E2E-1", "paidAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")}
base, month = f"{S}/api/v1/cohorts/{grouped}/stipends", f"?year={Y}&month={M}"
check("paying before approval is refused", call("PATCH", f"{S}/api/v1/stipends/{one}/mark-paid", paid, ADMIN)[0], 409)
check("no token is refused", call("GET", base + month)[0], 401)
check("a trainer cannot read stipends", call("GET", base + month, None, TRAINER)[0], 403)
check("a trainer cannot approve", call("PATCH", f"{base}/approve{month}", {}, TRAINER)[0], 403)
check("wrong expected count changes nothing", (call("PATCH", f"{base}/approve{month}", {"expectedCount": 1}, ADMIN)[0],
      {s["status"] for s in pay(grouped).values()}), (409, {"CALCULATED"}))
total = len(a_ids) + len(b_ids)
check("approve both groups together", must("PATCH", f"{base}/approve{month}", {"expectedCount": total}, ADMIN)["updatedCount"], total)
register(grouped, 11, {b_ids["absent"]: P}, G["Group B"])
until(lambda: sql("stipend-db", f"select status from stipend_attendance where student_id='{b_ids['absent']}' and date='{day(11)}'"), P)
must("POST", f"{S}/api/v1/stipend-runs/{Y}/{M}/calculate", None, ADMIN)
check("an approved stipend is never changed", amounts(grouped, b_ids)["absent"], 40000.0)
check("pay both groups together", must("PATCH", f"{base}/mark-paid{month}", {**paid, "expectedCount": total}, ADMIN)["updatedCount"], total)
check("every stipend is PAID", {s["status"] for s in pay(grouped).values()}, {"PAID"})
check("paying twice pays nobody", must("PATCH", f"{base}/mark-paid{month}", paid, ADMIN)["updatedCount"], 0)
today = date.today()
check("the current month cannot be calculated", call("POST", f"{S}/api/v1/stipend-runs/{today.year}/{today.month}/calculate", None, ADMIN)[0], 400)
check("the dev-only endpoint is off in production", call("POST", f"{S}/api/dev/stipends/calculate?period={Y}-{M:02d}", None, ADMIN)[0] in (403, 404), True)

print(f"\n{len(failures)} failed" if failures else "\nAll stipend checks passed")
sys.exit(bool(failures))
