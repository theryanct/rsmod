#!/usr/bin/env python3
"""Cases for ship_status.py, no network (a fake gh): python3 -I tools/ci/ship_status_test.py"""
import contextlib
import hashlib
import io
import json
import os
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ship_status as s  # noqa: E402

bad = []
cases = []
SHA, BASE = "a" * 40, "c" * 40
OWNER = "the-owner"


def want(name, cond):
    print(("ok   " if cond else "FAIL ") + name)
    cases.append(name)
    if not cond:
        bad.append(name)


def record(text):
    return {"review": {"verdict": "SHIP", "ship_text": text, "ship_sha256": hashlib.sha256(text.encode("utf-8")).hexdigest()}}


FULL = f"Verdict SHIP\nsha: {SHA}\nscope: full\n\nThe review.\n"
DELTA = f"Verdict SHIP\nsha: {SHA}\nscope: delta {BASE}\n\nThe delta review.\n"


class FakeGh:
    def __init__(self, statuses=(), owner=OWNER, fail=(), poster=OWNER, poster_type="User"):
        self.list, self.own, self.fail = list(statuses), owner, set(fail)
        self.poster, self.poster_type, self.posted = poster, poster_type, []

    def owner(self):
        if "owner" in self.fail:
            raise s.GhError("owner")
        return self.own

    def statuses(self, sha):
        if "statuses" in self.fail:
            raise s.GhError("statuses")
        return list(self.list)

    def post(self, sha, body):
        if "post" in self.fail:
            raise s.GhError("post")
        self.posted.append((sha, body))
        self.list.insert(0, dict(body, creator={"login": self.poster, "type": self.poster_type},
                                 created_at=f"2026-12-23T12:{len(self.list):02d}:00Z", id=100 + len(self.list)))


def st(state="success", login=OWNER, typ="User", desc="SHIP full sha256 0123456789ab", at="2026-12-23T10:00:00Z", ctx=s.CONTEXT, i=1):
    return {"context": ctx, "state": state, "description": desc, "creator": {"login": login, "type": typ}, "created_at": at, "id": i}


def quiet(fn, *a):
    with contextlib.redirect_stdout(io.StringIO()) as out:
        rc = fn(*a)
    return rc, out.getvalue()


# ---- write: what may be posted ----------------------------------------------------------------------
body, why = s.status_body(record(FULL), SHA)
want("write: a full SHIP gives 'SHIP full sha256 <12>' on ship/independent",
     body and body["context"] == "ship/independent" and body["state"] == "success" and s.DESC_RX.match(body["description"])
     and body["description"].startswith("SHIP full "))
body, why = s.status_body(record(DELTA), SHA)
want("write: a delta SHIP names its base", body and body["description"].startswith("SHIP delta " + BASE[:9] + " "))

r = record(FULL)
r["review"]["ship_text"] += "edited after the review"
want("must fail: write a SHIP text changed after it was recorded", s.status_body(r, SHA)[0] is None)
want("must fail: write a record whose header names another sha", s.status_body(record(FULL), "d" * 40)[0] is None)
r = record(FULL)
r["review"]["verdict"] = "FIX"
want("must fail: write a FIX verdict", s.status_body(r, SHA)[0] is None)
want("must fail: write with no record", s.status_body(None, SHA)[0] is None)
want("must fail: write a text without the fixed header", s.status_body(record("SHIP, looks fine\n"), SHA)[0] is None)
want("must fail: write on a short sha", s.status_body(record(FULL), SHA[:9])[0] is None)

g = FakeGh()
rc, out = quiet(s.write, SHA, g, record(FULL))
want("write: posts once and reads it back trusted", rc == 0 and len(g.posted) == 1 and "written" in out)
g = FakeGh()
rc, out = quiet(s.write, SHA, g, None)
want("must fail: write with no record posts nothing", rc == 2 and g.posted == [])
g = FakeGh(fail={"post"})
rc, out = quiet(s.write, SHA, g, record(FULL))
want("must fail: a failed POST is red", rc == 1 and "red" in out)
g = FakeGh(poster="github-actions[bot]", poster_type="Bot")
rc, out = quiet(s.write, SHA, g, record(FULL))
want("must fail: written under a bot token, the read back refuses it", rc == 1 and "red, read back" in out)

# ---- read: what is trusted ---------------------------------------------------------------------------
want("read: the owner's success with the fixed text is trusted", s.judge([st()], OWNER)[0])
want("must fail: read with no ship/independent status", not s.judge([st(ctx="ci/other")], OWNER)[0])
want("must fail: read a status from another user", not s.judge([st(login="someone")], OWNER)[0])
want("must fail: read a status from a bot", not s.judge([st(login=OWNER, typ="Bot")], OWNER)[0])
want("must fail: read github-actions' status", not s.judge([st(login="github-actions[bot]", typ="Bot")], OWNER)[0])
want("must fail: read a failure status", not s.judge([st(state="failure")], OWNER)[0])
want("must fail: read a pending status", not s.judge([st(state="pending")], OWNER)[0])
want("must fail: read a free-text description", not s.judge([st(desc="LGTM")], OWNER)[0])
want("must fail: a newer status from someone else wins over the owner's",
     not s.judge([st(at="2026-12-23T10:00:00Z", i=1), st(login="someone", at="2026-12-23T11:00:00Z", i=2)], OWNER)[0])
want("must fail: a newer failure from the owner wins over an older success",
     not s.judge([st(at="2026-12-23T10:00:00Z", i=1), st(state="failure", at="2026-12-23T11:00:00Z", i=2)], OWNER)[0])
want("read: a newer owner success after an older failure is trusted",
     s.judge([st(state="failure", at="2026-12-23T10:00:00Z", i=1), st(at="2026-12-23T11:00:00Z", i=2)], OWNER)[0])
want("must fail: read when the owner can't be known", not s.judge([st()], None)[0])
want("read: the list order doesn't matter (newest by time)",
     s.judge([st(state="failure", at="2026-12-23T09:00:00Z", i=1), st(at="2026-12-23T12:00:00Z", i=3)][::-1], OWNER)[0])

rc, _ = quiet(s.read, SHA, FakeGh([st()]))
want("read: exit 0 on a trusted status", rc == 0)
rc, out = quiet(s.read, SHA, FakeGh([st()], fail={"statuses"}))
want("must fail: read when the API fails is red", rc == 1 and "could not read" in out)
rc, out = quiet(s.read, SHA, FakeGh([st()], fail={"owner"}))
want("must fail: read when the owner can't be read is red", rc == 1)

# ---- main: arguments and the record file -------------------------------------------------------------
with tempfile.TemporaryDirectory() as d:
    json.dump(record(FULL), open(os.path.join(d, SHA + ".json"), "w", encoding="utf-8"))
    g = FakeGh()
    rc, _ = quiet(s.main, ["write", SHA], g, d)
    want("main: write reads the record file record_ship wrote", rc == 0 and len(g.posted) == 1)
    g = FakeGh()
    rc, _ = quiet(s.main, ["write", "e" * 40], g, d)
    want("must fail: main write with no record file posts nothing", rc == 2 and g.posted == [])
rc, _ = quiet(s.main, ["read", "abc"], FakeGh())
want("must fail: main refuses a short sha", rc == 2)
rc, _ = quiet(s.main, ["post", SHA], FakeGh())
want("must fail: main refuses an unknown command", rc == 2)

print(f"SHIP-STATUS-FIXTURES cases={len(cases)} passed={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
