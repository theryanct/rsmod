#!/usr/bin/env python3
"""Cases for round_start.py, no network (a fake gh): python3 -I tools/ci/round_start_test.py"""
import contextlib
import copy
import io
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import round_start as r  # noqa: E402

bad = []
cases = []
SHA, TREE = "a" * 40, "b" * 40
QUESTS = [f"org.rsmod.content.quests.q{i}.Q{i}PlaythroughTest" for i in range(30)] + \
         [f"org.rsmod.content.quests.x.X{i}Test" for i in range(30)]
PLAYS = [c for c in QUESTS if c.endswith("PlaythroughTest")]
TRUSTED = (True, "trusted: SHIP full sha256 0123456789ab by owner")


def want(name, cond):
    print(("ok   " if cond else "FAIL ") + name)
    cases.append(name)
    if not cond:
        bad.append(name)


BASE = {
    "trusted": TRUSTED,
    "branches": ["item/boss-x"],
    "changed": ["content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt",
                "content/quests/src/main/kotlin/org/rsmod/content/quests/q3/Q3.kt"],
    "mode": "affected",
    "lines": [":content:bosses:integration --tests XFightTest --tests StrictQuestReportTest",
              ":content:quests:integration --tests XFightTest --tests StrictQuestReportTest"],
    "quest_classes": QUESTS,
    "playthroughs": PLAYS,
    "existing": [],
}


def d(**over):
    ctx = copy.deepcopy(BASE)
    ctx.update(over)
    return r.decide(ctx)


x = d()
want("pass: a trusted SHIP on one item branch dispatches one focused and one strict run",
     x["action"] == "dispatch" and x["ref"] == "item/boss-x"
     and x["focused"] == {"module": ":content:bosses:integration :content:quests:integration", "tests": "*XFightTest,*InterruptionTest"}
     and x["strict"] == "q3")
want("StrictQuestReportTest is never in the focused list, and that is said",
     "StrictQuestReportTest" not in x["focused"]["tests"] and any("never in a focused run" in w for w in x["why"]))
x = d(changed=["content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt"])
want("pass: no quest file changed: focused only, no strict", x["action"] == "dispatch" and x["strict"] is None)
x = d(changed=["content/quests/specs/q4.toml"])
want("strict: a changed quest spec names its quest", x["strict"] == "q4")


def refused(name, needle, **over):
    x = d(**over)
    want(f"must fail: {name}", x["action"] == "refuse" and x["focused"] is None and x["strict"] is None
         and any(needle in w for w in x["why"]))


refused("an untrusted status", "not trusted", trusted=(False, "the newest ship/independent status is from 'someone'"))
refused("no read back", "not trusted", trusted=None)
refused("mode=full", "never a full run", mode="full")
refused("no mode (affected_tests failed)", "gave no mode", mode=None)
refused("an empty selection", "selection is empty", lines=[":content:quests:integration --tests StrictQuestReportTest"])
refused("no affected-tests lines", "selection is empty", lines=[])
refused("a whole module in the selection", "runs whole", lines=[":content:bosses:integration"])
many = " ".join(f"--tests Q{i}PlaythroughTest" for i in range(25))
refused("a focused selection over the 1/3 limit", "reaches", lines=[":content:quests:integration " + many])
refused("a strict filter over the 1/3 limit", "strict: the filter reaches",
        changed=[f"content/quests/src/main/kotlin/org/rsmod/content/quests/q{i}/A.kt" for i in range(15)])
NOTE = ("0 item/ branches hold this sha at read time (a late answer, a branch that moved on or was deleted can't be told"
        " from none)")
x = d(branches=["main"])
want("the sha the tip of no item branch (an item commit under its R): nothing, said, no run",
     x["action"] == "nothing" and x["focused"] is None and x["strict"] is None
     and x["why"] == [f"{NOTE}: nothing to start; no item/ branch points at this sha; the branches that do: ['main']"])
x = d(branches=[], sha="c" * 40)
want("no branch at all: nothing, and the note says no branch points at the sha",
     x["action"] == "nothing" and x["why"] == [f"{NOTE}: nothing to start; no branch points at {'c' * 9}"])
# 12-24 review: the green block must sit after the trust check: an untrusted status with no item/ branch is red.
for br in ([], ["main"], ["xitem/a"]):
    refused(f"an untrusted status on the tip of no item/ branch ({br or 'no branch'})", "not trusted", branches=br,
            trusted=(False, "the newest ship/independent status is from 'someone'"))
    refused(f"no read back on the tip of no item/ branch ({br or 'no branch'})", "not trusted", branches=br, trusted=None)
# The prefix exactly at the start: a look-alike is no item branch, and the note names it.
x = d(branches=["xitem/a", "main"], sha="c" * 40)
want("a look-alike name (xitem/a) is no item branch: nothing, and the note names it",
     x["action"] == "nothing" and x["ref"] is None and len(x["why"]) == 1
     and "the branches that do: ['xitem/a', 'main'] (['xitem/a']: not item/ branches" in x["why"][0])
for look in (["origin/item/a"], ["Item/a"], ["item/"], ["items/a"]):
    x = d(branches=look)
    want(f"{look[0]!r} is no item/ branch: nothing, no ref", x["action"] == "nothing" and x["ref"] is None)
x = d(branches=["xitem/a", "item/boss-x"])
want("a look-alike beside the real item branch: the real one is taken", x["action"] == "dispatch" and x["ref"] == "item/boss-x")
refused("the sha the tip of two item branches", "exactly one item/ branch", branches=["item/a", "item/b"])
refused("no change against main", "no change", changed=[])

x = d(changed=["tools/ci/verify.py", ".github/workflows/batch-boot.yml", "docs/x.md"])
want("tooling-only: nothing at all (the long path)", x["action"] == "nothing" and x["focused"] is None and x["strict"] is None)
x = d(mode="none")
want("mode=none: nothing to run", x["action"] == "nothing")

# ---- never twice -------------------------------------------------------------------------------------
F_WHAT = ":content:bosses:integration :content:quests:integration|*XFightTest,*InterruptionTest"
S_WHAT = "q3|1||"
both = [{"id": 1, "workflow": r.FOCUSED, "status": "completed", "conclusion": "success", "what": F_WHAT},
        {"id": 2, "workflow": r.STRICT, "status": "in_progress", "conclusion": None, "what": S_WHAT}]
x = d(existing=both)
want("must fail: a second trigger starts nothing (same tree, same inputs, finished or running)",
     x["action"] == "nothing" and x["focused"] is None and x["strict"] is None)
x = d(existing=[dict(both[0], conclusion="failure")])
want("must fail: a red run with the same inputs is not repeated either", x["focused"] is None and x["strict"] == "q3")
x = d(existing=[dict(both[0], conclusion="cancelled")])
want("a cancelled run with the same inputs does not count", x["focused"] is not None)
x = d(existing=[dict(both[0], what=":content:quests:integration|*OtherTest")])
want("a run with other inputs on the tree does not count", x["focused"] is not None)

# ---- start(): read back, idempotence through GitHub, dispatch ------------------------------------------


class Fake:
    def __init__(self, statuses=None, owner="owner", branches=("item/boss-x",), runs=None, whats=None, fail=(),
                 appear=True):
        self.st = statuses if statuses is not None else [
            {"context": "ship/independent", "state": "success", "description": "SHIP full sha256 0123456789ab",
             "creator": {"login": "owner", "type": "User"}, "created_at": "2026-12-23T10:00:00Z", "id": 1}]
        self.own, self.br, self.runs = owner, list(branches), runs or {}
        self.whats, self.fail, self.appear, self.sent = whats or {}, set(fail), appear, []

    def _f(self, what):
        if what in self.fail:
            raise r.GhError(what)

    def statuses(self, sha):
        self._f("statuses")
        return self.st

    def owner(self):
        return self.own

    def branches(self, sha):
        self._f("branches")
        return self.br

    def tree(self, sha):
        return TREE

    def runs_on_tree(self, wf, tree, sha=None):
        self._f("runs")
        return list(self.runs.get(wf, []))

    def what(self, run_id):
        return self.whats.get(run_id)

    def dispatch(self, wf, ref, fields):
        self._f("dispatch " + wf)
        self.sent.append((wf, ref, dict(fields)))
        if self.appear:
            self.runs.setdefault(wf, []).append({"id": 90 + len(self.sent), "workflow": wf, "status": "queued",
                                                 "conclusion": None})
            self.whats[90 + len(self.sent)] = "x"


FACTS = (BASE["changed"], "affected", BASE["lines"], QUESTS, PLAYS)


def go(g, facts=FACTS, dry=False):
    with contextlib.redirect_stdout(io.StringIO()):
        out = []
        rc = r.start(SHA, g, facts, dry_run=dry, wait=10, sleep=lambda s: None, out=out.append)
    return rc, out


g = Fake()
rc, out = go(g)
want("start: dispatches focused then strict on the item branch, waits until both are listed",
     rc == 0 and [s[0] for s in g.sent] == [r.FOCUSED, r.STRICT] and all(s[1] == "item/boss-x" for s in g.sent)
     and any("listed" in x for x in out))
want("start: the strict dispatch carries the filter", g.sent[1][2] == {"filter": "q3"})
g = Fake(statuses=[{"context": "ship/independent", "state": "success", "description": "SHIP full sha256 0123456789ab",
                    "creator": {"login": "someone", "type": "User"}, "created_at": "2026-12-23T10:00:00Z", "id": 1}])
rc, _ = go(g)
want("must fail: start with a status from someone else dispatches nothing", rc == 1 and g.sent == [])
g = Fake(runs={r.FOCUSED: [{"id": 5, "workflow": r.FOCUSED, "status": "completed", "conclusion": "success"}]},
         whats={5: None})
rc, out = go(g)
want("must fail: a run on the tree whose inputs can't be read: nothing, red", rc == 1 and g.sent == []
     and any("can't rule out a repeat" in x for x in out))
g = Fake(runs={r.FOCUSED: [{"id": 5, "workflow": r.FOCUSED, "status": "completed", "conclusion": "success"}],
               r.STRICT: [{"id": 6, "workflow": r.STRICT, "status": "completed", "conclusion": "success"}]},
         whats={5: F_WHAT, 6: S_WHAT})
rc, _ = go(g)
want("must fail: the second trigger through GitHub starts nothing", rc == 0 and g.sent == [])
g = Fake(fail={"dispatch " + r.STRICT})
rc, out = go(g)
want("a failed dispatch is red", rc == 1 and any("dispatch of strict" in x for x in out))
g = Fake(appear=False)
rc, out = go(g)
want("dispatched runs that never get listed: red (a second trigger could repeat them)", rc == 1)
g = Fake(appear=False, runs={r.FOCUSED: [{"id": 5, "workflow": r.FOCUSED, "status": "completed", "conclusion": "failure"}],
                             r.STRICT: [{"id": 6, "workflow": r.STRICT, "status": "completed", "conclusion": "success"}]},
         whats={5: "older|small", 6: "other|1||"})
rc, out = go(g)
want("an older run on the tree is not taken for the new one being listed", rc == 1 and len(g.sent) == 2)
# 12-24 (manager): the tip of no item/ branch is green with the note; two item/ branches stay red.
g = Fake(branches=("main",))
rc, out = go(g)
want("start: the tip of no item/ branch: exit 0, the note and `ROUND-START nothing to start`, nothing dispatched",
     rc == 0 and g.sent == [] and f"ROUND-START nothing to start {SHA[:9]}" in out
     and f"ROUND-START note: {NOTE}: nothing to start; no item/ branch points at {SHA[:9]}; the branches that do: ['main']" in out)
# The three real red runs (12-24), each a SHIP on an item commit beside its R, with the switch off (a dry run) as they
# ran: the sha was the tip of no branch at all. Now each is green with the note and nothing to start.
for run_id, real in ((51516577155, "f9c6961d91b8de42c8363956dcdd4ecbf2d7896d"),
                     (51521996544, "b7f2d45c211c4f8ab2d4dcd7bb9f79cd2b2b7115"),
                     (51530432509, "b8f314f5b6502c655e918f36a75357cb8f6b7dce")):
    g = Fake(branches=())
    with contextlib.redirect_stdout(io.StringIO()):
        out = []
        rc = r.start(real, g, FACTS, dry_run=True, wait=10, sleep=lambda s: None, out=out.append)
    want(f"real run {run_id} ({real[:9]}, the tip of no branch, switch off): exit 0, `ROUND-START nothing to start`",
         rc == 0 and g.sent == [] and out[-1] == f"ROUND-START nothing to start {real[:9]}"
         and f"ROUND-START note: {NOTE}: nothing to start; no branch points at {real[:9]}" in out)
    g = Fake(branches=("item/tools-x", "item/tools-x-twin"))
    with contextlib.redirect_stdout(io.StringIO()):
        out = []
        rc = r.start(real, g, FACTS, dry_run=True, wait=10, sleep=lambda s: None, out=out.append)
    want(f"must fail: real run {run_id}'s sha as the tip of two item/ branches stays red", rc == 1 and g.sent == []
         and out[-1] == f"ROUND-START refuse {real[:9]}")
g = Fake(branches=("item/a", "item/b"))
rc, out = go(g)
want("must fail: start on the tip of two item/ branches is red: refuse, nothing dispatched",
     rc == 1 and g.sent == [] and f"ROUND-START refuse {SHA[:9]}" in out)
g = Fake(fail={"branches"})
rc, out = go(g)
want("must fail: GitHub unreadable: refuse, nothing dispatched", rc == 1 and g.sent == [])


# 12-24 (manager): only a READ answer that lists no item/ branch is "nothing"; an unreadable one is red. The real Gh's
# branches() on each kind of answer gh can give: a list reads, anything else raises GhError (which start() refuses).
class Answers(r.Gh):
    def __init__(self, body):
        super().__init__()
        self.body = body

    def _run(self, *args):
        if isinstance(self.body, Exception):
            raise self.body
        return self.body


def branches_of(body):
    try:
        return Answers(body).branches(SHA)
    except r.GhError as e:
        return f"GhError: {e}"
    except Exception as e:  # noqa: BLE001 - anything but GhError is a wrong answer here, not a crash of this file
        return f"{type(e).__name__}: {e}"


want("branches(): an empty list is read as no branch (the one green answer)", branches_of("[]") == [])
want("branches(): a list of branches is read", branches_of('[{"name": "item/a"}, {"name": "main"}]') == ["item/a", "main"])
for what, body in (("non-JSON", "<html>502 Bad Gateway</html>"),
                   ("a rate-limit body", '{"message": "API rate limit exceeded", "documentation_url": "x"}'),
                   ("null", "null"), ("an empty answer", ""), ("a list of strings", '["item/a"]'),
                   ("an API error", r.GhError("gh api repos/x: HTTP 502"))):
    want(f"must fail: branches() on {what} is unreadable (GhError), never `no branch`",
         str(branches_of(body)).startswith("GhError: "))
real_run = r.subprocess.run


asked = []


def hangs(*a, **k):
    asked.append(k.get("timeout"))
    raise r.subprocess.TimeoutExpired(a[0], k.get("timeout") or 0)


r.subprocess.run = hangs
try:
    timed = None
    try:
        r.Gh().branches(SHA)
    except r.GhError as e:
        timed = str(e)
    except Exception as e:  # noqa: BLE001 - a raw TimeoutExpired is a wrong answer here, not a crash of this file
        timed = None
        asked.append(type(e).__name__)
finally:
    r.subprocess.run = real_run
want("must fail: a gh call with no answer in GH_TIMEOUT s is unreadable (GhError), never `no branch`",
     timed is not None and "no answer in" in timed and asked == [r.GH_TIMEOUT])


class Unread(Fake):
    def branches(self, sha):
        raise r.GhError("branches-where-head: not a list of branches: {'message': 'API rate limit exceeded'}")


g = Unread()
rc, out = go(g)
want("must fail: start on a rate-limited branch answer: red, GitHub could not be read, nothing dispatched, no `nothing`",
     rc == 1 and g.sent == [] and any("GitHub could not be read" in x for x in out)
     and not any("nothing to start" in x for x in out))
g = Fake()
rc, out = go(g, dry=True)
want("dry run: says what it would dispatch, dispatches nothing", rc == 0 and g.sent == []
     and any("would dispatch" in x for x in out))
g = Fake()
rc, _ = go(g, facts=(BASE["changed"], "full", [], QUESTS, PLAYS))
want("must fail: start on mode=full dispatches nothing and is red", rc == 1 and g.sent == [])


# 3.2b (12-24): the key log is read through gh_logs. An unreadable log (gh 2.107.0's escape refusal, any rc, an empty
# body) is a GhError, so the round refuses and dispatches nothing; never None ("no line") and never a crash.
import gh_logs  # noqa: E402


class LogGh(r.Gh):
    def api(self, path):
        return {"jobs": [{"id": 5, "name": "key"}]}


class DeadLog(Fake):
    def what(self, run_id):
        return LogGh().what(run_id)


def dead(repo, job_id, **kw):
    raise gh_logs.GhLogError(f"gh api .../jobs/{job_id}/logs: rc 1: the response contains terminal escape sequences")


real_job_log, gh_logs.job_log = gh_logs.job_log, dead
try:
    try:
        LogGh().what(9)
        got = "no error"
    except r.GhError as e:
        got = "GhError " + str(e)
    except Exception as e:  # noqa: BLE001 - the case says which
        got = f"{type(e).__name__} {e}"
    g = DeadLog(runs={r.FOCUSED: [{"id": 5, "workflow": r.FOCUSED, "status": "completed", "conclusion": "success"}]})
    try:
        rc, out = go(g)
    except Exception as e:  # noqa: BLE001
        rc, out = f"crash {type(e).__name__}", []
finally:
    gh_logs.job_log = real_job_log
want("must fail: an unreadable key log is a GhError naming gh's words", got.startswith("GhError ") and "escape" in got)
want("must fail: a run on the tree whose key log can't be read: the round refuses, nothing dispatched",
     rc == 1 and g.sent == [] and any("could not be read" in x for x in out))


# The off switch (12-23 review): main() dispatches only when ROUND_START_SWITCH (the repo variable ROUND_START) is "on".
def by_switch(value):
    """main() on a valid sha with a trusted SHIP status, the switch set to value (None = unset): (rc, sent, printed)."""
    import contextlib
    import io
    g = Fake()
    real = (r.FullGh, r.checkout_facts, os.environ.get(r.SWITCH_ENV), r.head_of)
    r.FullGh, r.checkout_facts, r.head_of = (lambda: g), (lambda root: FACTS), (lambda root: SHA)
    if value is None:
        os.environ.pop(r.SWITCH_ENV, None)
    else:
        os.environ[r.SWITCH_ENV] = value
    buf = io.StringIO()
    try:
        with contextlib.redirect_stdout(buf):
            rc = r.main([SHA])
    finally:
        r.FullGh, r.checkout_facts, r.head_of = real[0], real[1], real[3]
        if real[2] is None:
            os.environ.pop(r.SWITCH_ENV, None)
        else:
            os.environ[r.SWITCH_ENV] = real[2]
    return rc, g.sent, buf.getvalue()


off = {v: by_switch(v) for v in (None, "", "ON", "On", " on", "true", "off")}
want("must fail: switch off (unset, empty, ON, On, ' on', true, off) + a valid SHIP status: zero dispatches, says so",
     all(rc == 0 and sent == [] and "switch off" in txt and "would dispatch" in txt for rc, sent, txt in off.values()))
rc, sent, txt = by_switch("on")
want("switch on (exactly 'on'): the round is dispatched", rc == 0 and len(sent) == 2 and "switch off" not in txt)
want("wiring: round-start.yml passes the repo variable ROUND_START as ROUND_START_SWITCH",
     "ROUND_START_SWITCH: ${{ vars.ROUND_START }}" in open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..",
                                                                        "..", ".github", "workflows", "round-start.yml"),
                                                           encoding="utf-8").read())

# ---- by hand (12-25): the content entry round at the R push, from the laptop -----------------------------------
x = d(by_hand=True, trusted=None)
want("by hand: no SHIP status needed; focused + strict + ticket-checks, and it says only the trust check is skipped",
     x["action"] == "dispatch" and x["ticket"] is True and x["strict"] == "q3"
     and x["focused"] == {"module": ":content:bosses:integration :content:quests:integration", "tests": "*XFightTest,*InterruptionTest"}
     and any("SHIP-trust check is skipped, and only that" in w for w in x["why"]))
x = d(trusted=None)
want("must fail: without --by-hand the trust check still stands (no read back: refused, no ticket-checks)",
     x["action"] == "refuse" and x["ticket"] is False)
x = d(by_hand="yes", trusted=None)
want("must fail: by_hand must be exactly True (a truthy look-alike leaves the trust check on)", x["action"] == "refuse")
x = d(by_hand=True, trusted=None, changed=["content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt"])
want("by hand, no quest file changed: the standard strict, with the reason (rule 3)",
     x["action"] == "dispatch" and x["strict"] == r.STANDARD_STRICT
     and any("the standard strict" in w and "rule 3" in w for w in x["why"]))
x = d(changed=["content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt"])
want("not by hand, no quest file changed: still no strict (the SHIP-time round is unchanged)", x["strict"] is None)
for br in ([], ["main"], ["xitem/a"]):
    x = d(by_hand=True, trusted=None, branches=br)
    want(f"must fail: by hand on a sha that is not a pushed R tip ({br or 'no branch'}): refused, not green",
         x["action"] == "refuse" and x["ticket"] is False and any("tip of exactly one pushed item/ branch" in w for w in x["why"]))
x = d(by_hand=True, trusted=None, branches=["item/a", "item/b"])
want("must fail: by hand on the tip of two item/ branches: refused", x["action"] == "refuse")
x = d(mode="full")
want("must fail: not by hand, mode=full is still refused (the SHIP-time round never runs a full release)",
     x["action"] == "refuse" and x["focused"] is None and "say" not in x)

# mode=full by hand, from Duke B's real R d12e74dc6 (main 8505864ca..R: 39 paths; 16 *Test.kt, one of them deleted)
DUKE = """api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/npc/npcs.toml
api/combat/combat-scripts/src/main/resources/org/rsmod/api/combat/npc_hybrid.tsv
api/death/src/main/resources/org/rsmod/api/death/clue_drops.tsv
api/death/src/main/resources/org/rsmod/api/death/drop_tables.tsv
content/areas/misc/world-spawns/src/main/kotlin/org/rsmod/content/areas/misc/worldspawns/StationaryNpcs.kt
content/bosses/specs/duke_sucellus.toml
content/bosses/src/integration/kotlin/org/rsmod/content/bosses/BossStandInsMapTest.kt
content/bosses/src/integration/kotlin/org/rsmod/content/bosses/BossToolkitKeysTest.kt
content/bosses/src/integration/kotlin/org/rsmod/content/bosses/DropTableWeightsTest.kt
content/bosses/src/integration/kotlin/org/rsmod/content/bosses/DukeSucellusDropsTest.kt
content/bosses/src/integration/kotlin/org/rsmod/content/bosses/DukeSucellusFightTest.kt
content/bosses/src/integration/kotlin/org/rsmod/content/bosses/DukeSucellusGatesTest.kt
content/bosses/src/integration/kotlin/org/rsmod/content/bosses/DukeSucellusKillTest.kt
content/bosses/src/integration/kotlin/org/rsmod/content/bosses/DukeSucellusShutTest.kt
content/bosses/src/main/kotlin/org/rsmod/content/bosses/spec/BossSpec.kt
content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossSpecAttacks.kt
content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossToolkit.kt
content/generic/generic-locs/src/integration/kotlin/org/rsmod/content/generic/locs/ghorrock/GhorrockGatesTest.kt
content/generic/generic-locs/src/integration/kotlin/org/rsmod/content/generic/locs/transports/QuestStandInsMapTest.kt
content/generic/generic-locs/src/integration/kotlin/org/rsmod/content/generic/locs/transports/SpiderCaveWebTunnelsTest.kt
content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/ghorrock/GhorrockMedallionGate.kt
content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/transports/QuestStandIns.kt
content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/transports/SpiderCaveWebTunnels.kt
content/generic/generic-locs/src/main/resources/org/rsmod/content/generic/locs/transports/loc_transports.tsv
content/generic/generic-locs/src/main/resources/org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv
content/generic/generic-locs/src/main/resources/org/rsmod/content/generic/locs/transports/quest_stand_ins.tsv
content/other/multicannon/src/main/kotlin/org/rsmod/content/other/multicannon/Multicannon.kt
content/other/pets/src/integration/kotlin/org/rsmod/content/other/pets/MinigamePetsTest.kt
content/other/pets/src/main/resources/org/rsmod/content/other/pets/pets.tsv
content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/DukeSucellusRouteTest.kt
content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/MulticannonFiresTest.kt
content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/SpiderCaveTunnelsLiveTest.kt
content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/WeissBoatTest.kt
content/quests/src/main/kotlin/org/rsmod/content/quests/coldwar/ColdWar.kt
content/quests/src/main/kotlin/org/rsmod/content/quests/coldwar/ColdWarConfigs.kt
tools/ci/sweeps.tsv
tools/quest-check/npc_anim_skeletons_allow.tsv
tools/quest-check/op_coverage_baseline.tsv
tools/quest-check/stage_invisible_baseline.tsv""".split()
DUKE_PRESENT = [p for p in DUKE if not p.endswith("DukeSucellusShutTest.kt")]  # --diff-filter=d: the deleted one is gone
WALK = r.strict_walk_pats()[0]  # every StrictWalk class of this repo, written out ('*Name' each)
FIGHT = ["*" + n for n in __import__("affected_tests").spawn_fight_classes()]  # every spawn-fight class of this repo
# 12-29: his strict piece coldwar is a quest the strict run plays (resolve_strict checks each piece)
DUKE_PLAYS = PLAYS + ["org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest"]
DUKE_CTX = dict(by_hand=True, trusted=None, branches=["item/duke-sucellus"], changed=DUKE, present=DUKE_PRESENT,
                mode="full", lines=[], playthroughs=DUKE_PLAYS)
x = d(**DUKE_CTX)
DUKE_TASKS = ":content:bosses:integration :content:generic:generic-locs:integration :content:other:pets:integration" \
             " :content:quests:integration"
DUKE_PATS = ["*BossStandInsMapTest", "*BossToolkitKeysTest", "*DropTableWeightsTest", "*DukeSucellusDropsTest",
             "*DukeSucellusFightTest", "*DukeSucellusGatesTest", "*DukeSucellusKillTest", "*GhorrockGatesTest",
             "*QuestStandInsMapTest", "*SpiderCaveWebTunnelsTest", "*MinigamePetsTest", "*DukeSucellusRouteTest",
             "*MulticannonFiresTest", "*SpiderCaveTunnelsLiveTest", "*WeissBoatTest", "*InterruptionTest",
             *WALK]  # 12-28: his R changes loc_transports*.tsv, a walking route: every StrictWalk class, written out
# 12-28 (r62's red run): his R changes bosses/toolkit (BossSpecAttacks, BossToolkit): every spawn-fight class, written out.
DUKE_PATS = DUKE_PATS + [p for p in FIGHT if p not in DUKE_PATS]
# Duke's R changes his spec (duke_sucellus.toml): the tests over every boss spec come after his own, those he changed
# himself (BossStandInsMapTest, BossToolkitKeysTest) once.
DUKE_EVERY = [p for p in ("*" + c for c in r.every_spec_tests()) if p not in DUKE_PATS]
DUKE_PATS = DUKE_PATS + DUKE_EVERY
want("Duke's real R, mode=full by hand: focused = its 15 changed/new test classes in 4 modules, *InterruptionTest, then the tests over every"
     " boss spec (his spec changed), strict coldwar, ticket-checks, and the say lines",
     x["action"] == "dispatch" and x["ref"] == "item/duke-sucellus" and x["ticket"] is True
     and x["focused"] == {"module": DUKE_TASKS, "tests": ",".join(DUKE_PATS)} and x["strict"] == "coldwar"
     and len(DUKE_EVERY) == 11 and x["say"] == [r.FULL_SAY, r.EVERY_SPEC_SAY]
     and r.FULL_SAY == "ROUND-START by hand: mode=full, round = changed tests only; the long run covers the rest")
want("must fail: Duke's deleted test (DukeSucellusShutTest) is never in its round",  # exact: ShutInLandingsTest is in
     "DukeSucellusShutTest" not in x["focused"]["tests"])
# Corp's real R 607e1af7e (main 7f68db8d8..R: 32 paths). Its round (51740538080) named only his 6 changed test classes;
# his long run 51743621206 went red on BossSafeLogoutTileTest (his safe_logout inside his arena), a test over every spec
# that no changed file names. A new boss spec must bring it, and the rest of EVERY_SPEC_TESTS, into the round.
CORP = """api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/npc/npcs.toml
api/combat/combat-scripts/src/main/resources/org/rsmod/api/combat/npc_hybrid.tsv
api/death/src/main/resources/org/rsmod/api/death/clue_drops.tsv
api/death/src/main/resources/org/rsmod/api/death/drop_tables.tsv
api/player/src/main/kotlin/org/rsmod/api/player/hit/PlayerExtensions.kt
api/player/src/main/kotlin/org/rsmod/api/player/hit/modifier/PlayerHitModifiers.kt
content/areas/misc/world-spawns/src/main/resources/org/rsmod/content/areas/misc/worldspawns/npcs_members.toml
content/bosses/specs/SCHEMA.md
content/bosses/specs/corporeal_beast.toml
content/bosses/specs/schema.toml
content/bosses/src/integration/kotlin/org/rsmod/content/bosses/BossElementalWeaknessTest.kt
content/bosses/src/integration/kotlin/org/rsmod/content/bosses/BossSpecLoadTest.kt
content/bosses/src/integration/kotlin/org/rsmod/content/bosses/CorporealBeastFightTest.kt
content/bosses/src/main/kotlin/org/rsmod/content/bosses/corp/CorporealBeast.kt
content/bosses/src/main/kotlin/org/rsmod/content/bosses/spec/BossSpec.kt
content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossHitRules.kt
content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossMoves.kt
content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossSoloScale.kt
content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossSpecAttacks.kt
content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossSpecEngine.kt
content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossToolkit.kt
content/generic/generic-locs/src/integration/kotlin/org/rsmod/content/generic/locs/transports/CorpRouteTest.kt
content/generic/generic-locs/src/main/resources/org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv
content/other/pets/src/test/kotlin/org/rsmod/content/other/pets/BossPetRatesTest.kt
content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/CorporealBeastRouteTest.kt
tools/bosses/wiki_boss_spec.py
tools/bosses/wiki_snapshot/Corporeal_Beast.infobox
tools/ci/op_new_test.py
tools/ci/sweeps.tsv
tools/quest-check/npc_anim_skeletons_allow.tsv
tools/quest-check/op_coverage_allow.tsv
tools/quest-check/quest_spec_tools_test.py""".split()
CORP_CTX = dict(by_hand=True, trusted=None, branches=["item/boss-corp-2"], changed=CORP, present=CORP, mode="full",
                lines=[])
x = d(**CORP_CTX)
corp_tests = x["focused"]["tests"].split(",") if x["focused"] else []
want("must fail (Corp 51743621206): his real R, mode=full by hand: the round names BossSafeLogoutTileTest",
     x["action"] == "dispatch" and "*BossSafeLogoutTileTest" in corp_tests)
want("Corp's real R: his 6 changed classes first, then every EVERY_SPEC_TESTS class once, in the bosses module, and"
     " the say line",
     corp_tests[:6] == ["*BossElementalWeaknessTest", "*BossSpecLoadTest", "*CorporealBeastFightTest", "*CorpRouteTest",
                        "*BossPetRatesTest", "*CorporealBeastRouteTest"]
     and corp_tests[6] == "*InterruptionTest"
     and corp_tests[7:7 + len(WALK)] == WALK  # 12-28: his R changes loc_transports_hand.tsv, a walking route
     # 12-28 (r62's red run): and bosses/toolkit files: every spawn-fight class next
     and corp_tests[7 + len(WALK):7 + len(WALK) + len(FIGHT)] == FIGHT
     and sorted(corp_tests[7 + len(WALK) + len(FIGHT):]) == sorted("*" + c for c in r.every_spec_tests()
                                                                    if c != "BossSpecLoadTest")
     and len(corp_tests) == len(set(corp_tests)) and r.EVERY_SPEC_TASK in x["focused"]["module"].split()
     and r.EVERY_SPEC_SAY in x["say"])
x = d(**dict(CORP_CTX, changed=[c for c in CORP if not c.startswith("content/bosses/specs/")]))
want("must fail: the same R without a boss spec change adds nothing over every spec (no BossSafeLogoutTileTest)",
     x["action"] == "dispatch" and "*BossSafeLogoutTileTest" not in x["focused"]["tests"]
     and r.EVERY_SPEC_SAY not in x["say"])
want("with_every_spec: SCHEMA.md alone is no spec (only content/bosses/specs/*.toml)",
     r.with_every_spec(["content/bosses/specs/SCHEMA.md"], [":a"], ["*A"]) == ([":a"], ["*A"], []))
want("with_every_spec: the module once, no pattern twice",
     r.with_every_spec(["content/bosses/specs/x.toml"], [r.EVERY_SPEC_TASK], ["*BossRegistryTest"])[0]
     == [r.EVERY_SPEC_TASK]
     and r.with_every_spec(["content/bosses/specs/x.toml"], [r.EVERY_SPEC_TASK], ["*BossRegistryTest"])[1].count(
         "*BossRegistryTest") == 1)
x = d(changed=["content/bosses/specs/x.toml"], lines=[":content:bosses:integration --tests XFightTest"])
want("affected path: a changed spec also names every EVERY_SPEC_TESTS class (the round names them, never the module)",
     x["action"] == "dispatch" and all(f"*{c}" in x["focused"]["tests"].split(",") for c in r.every_spec_tests())
     and x["focused"]["module"].split()[0] == r.EVERY_SPEC_TASK and "*InterruptionTest" in x["focused"]["tests"]
     and x["focused"]["module"].split().count(r.EVERY_SPEC_TASK) == 1 and r.EVERY_SPEC_SAY in x["say"])
want("changed_tests: only *Test.kt under src/integration or src/test, task per module and kind",
     r.changed_tests(["content/quests/src/test/kotlin/org/rsmod/content/quests/x/YTest.kt",
                      "content/quests/src/main/kotlin/org/rsmod/content/quests/x/ZTest.kt",
                      "content/quests/src/integration/kotlin/org/rsmod/content/quests/x/Helper.kt",
                      "tools/ci/a_test.py"]) == [(":content:quests:test", "YTest")])
no_tests = [p for p in DUKE_PRESENT if "Test.kt" not in p]
x = d(**dict(DUKE_CTX, present=no_tests))
mods, pats = r.tools_only.standard_set()
mods, pats = r.with_strict_walk(DUKE, mods, pats)[:2]  # 12-28: Duke's loc_transports change brings *StrictWalk*Test
mods, pats = r.with_spawn_fight(DUKE, mods, pats)[:2]  # 12-28: and his bosses/toolkit change the spawn-fight classes
want("must fail: mode=full by hand with no changed test class: the standard set, never an empty dispatch",
     x["action"] == "dispatch"
     and x["focused"] == {"module": " ".join(r.with_every_spec(DUKE, mods, pats)[0]),
                          "tests": ",".join(r.with_every_spec(DUKE, mods, pats)[1])}
     and x["focused"]["tests"].startswith(",".join(pats))
     and any("the standard set (never an empty dispatch)" in w for w in x["why"]))
x = d(**dict(DUKE_CTX, changed=[p for p in DUKE if "content/quests/" not in p],
             present=[p for p in DUKE_PRESENT if "content/quests/" not in p]))
want("mode=full by hand, nothing under content/quests/ changed: the standard strict", x["strict"] == r.STANDARD_STRICT
     and x["action"] == "dispatch")
# Review B2 (manager's ruling 12-25): a quest file is ANY file under content/quests/, tests included.
nq = [p for p in DUKE if "content/quests/src/main" not in p]
x = d(**dict(DUKE_CTX, changed=nq, present=[p for p in nq if not p.endswith("ShutTest.kt")]))
want("N1: Duke-shaped, the quest folder change is tests only: focused holds them, the standard strict, ticket-checks,"
     " and the line", x["action"] == "dispatch" and x["strict"] == r.STANDARD_STRICT and x["ticket"] is True
     and all(f"*{c}" in x["focused"]["tests"].split(",") for c in ("DukeSucellusRouteTest", "MulticannonFiresTest",
                                                                     "SpiderCaveTunnelsLiveTest", "WeissBoatTest"))
     and x["say"] == [r.FULL_SAY, r.EVERY_SPEC_SAY, r.TESTS_ONLY_SAY]
     and r.TESTS_ONLY_SAY == "ROUND-START by hand: quest folder change is tests only (no quest package, no playthrough):"
                             " standard strict; the changed tests run in the focused run")
QR = "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/WeissBoatTest.kt"
x = d(by_hand=True, trusted=None, changed=["content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt", QR],
      present=[QR], lines=[":content:quests:integration --tests WeissBoatTest"])
want("N1: affected path, a quest route test only, in the picks: dispatch with the standard strict and the line",
     x["action"] == "dispatch" and x["strict"] == r.STANDARD_STRICT and x["say"] == [r.TESTS_ONLY_SAY] and x["ticket"])
x = d(by_hand=True, trusted=None, changed=["content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt", QR],
      present=[QR])
want("must fail (N1): a changed quest route test missing from the focused picks: refused, with the reason",
     x["action"] == "refuse" and x["strict"] is None and x["ticket"] is False
     and any("['WeissBoatTest'] are not in the focused dispatch" in w for w in x["why"]))
x = d(by_hand=True, trusted=None, changed=["content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt", QR,
                                            "content/quests/build.gradle.kts"],
      present=[QR], lines=[":content:quests:integration --tests WeissBoatTest"])
want("must fail (N1): tests plus the quests build file: still refused", x["action"] == "refuse"
     and any("build.gradle.kts" in w for w in x["why"]))
PT = "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/Q7PlaythroughTest.kt"
x = d(**dict(DUKE_CTX, changed=nq + [PT], present=[p for p in nq if not p.endswith("ShutTest.kt")] + [PT]))
want("must fail (B2): mode=full by hand, a changed XPlaythroughTest.kt: strict is that class, never the standard",
     x["action"] == "dispatch" and x["strict"] == "Q7PlaythroughTest")
x = d(by_hand=True, trusted=None, changed=["content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt", PT],
      present=[PT])
want("must fail (B2): by hand, affected path, a changed XPlaythroughTest.kt: strict is that class, never the standard",
     x["action"] == "dispatch" and x["strict"] == "Q7PlaythroughTest")
x = d(by_hand=True, trusted=None, changed=["content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt",
                                            "content/quests/build.gradle.kts"])
want("must fail (B2): by hand, affected path, the quests build file changed: refused, never the standard strict",
     x["action"] == "refuse" and x["strict"] is None and any("content/quests/build.gradle.kts" in w for w in x["why"]))
x = d(by_hand=True, trusted=None, changed=BASE["changed"] + [PT], present=[PT])
want("by hand: a quest package and a playthrough both changed: both are filter pieces",
     x["strict"] == "q3,Q7PlaythroughTest")
x = d(changed=["content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt", PT], present=[PT])
want("not by hand: the SHIP-time round is unchanged (a playthrough alone gives no strict)", x["strict"] is None
     and x["action"] == "dispatch")
x = d(**dict(DUKE_CTX, changed=nq + [PT.replace("Q7", "Gone")], present=[p for p in nq if not p.endswith("ShutTest.kt")]))
want("must fail (B2): a DELETED playthrough is no filter piece (refused, not the standard)",
     x["action"] == "refuse" and x["strict"] is None)
huge = [f"content/quests/src/integration/kotlin/org/rsmod/content/quests/p/Q{i:05d}AVeryLongTestClassNameTest.kt"
        for i in range(2500)]
x = d(**dict(DUKE_CTX, present=huge))
want("must fail: inputs over DISPATCH_MAX: refused with the size, nothing cut or dispatched",
     x["action"] == "refuse" and x["focused"] is None and x["strict"] is None and x["ticket"] is False
     and any("over DISPATCH_MAX" in w and "not cut" in w for w in x["why"]))
D_WHAT = DUKE_TASKS + "|" + ",".join(DUKE_PATS)
x = d(**dict(DUKE_CTX, existing=[{"id": 7, "workflow": r.FOCUSED, "status": "completed", "conclusion": "success",
                                  "what": D_WHAT},
                                 {"id": 8, "workflow": r.STRICT, "status": "in_progress", "conclusion": None,
                                  "what": "coldwar" + r.STRICT_DEFAULTS}]))
want("must fail: mode=full by hand twice on the same tree: the second is a no-op", x["action"] == "nothing"
     and x["ticket"] is False)
x = d(**dict(DUKE_CTX, branches=[]))
want("must fail: mode=full by hand on a sha that is not a pushed R tip: refused", x["action"] == "refuse")
x = d(by_hand=True, trusted=None, lines=[":content:quests:integration " + many])
want("must fail: by hand keeps the 1/3 limit", x["action"] == "refuse" and any("reaches" in w for w in x["why"]))
x = d(by_hand=True, trusted=None, existing=both)
want("must fail: by hand twice on the same tree: the second is a no-op (nothing, no ticket-checks)",
     x["action"] == "nothing" and x["focused"] is None and x["strict"] is None and x["ticket"] is False)
STD_WHAT = r.STANDARD_STRICT + r.STRICT_DEFAULTS
x = d(by_hand=True, trusted=None, changed=["content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt"],
      existing=[both[0], {"id": 3, "workflow": r.STRICT, "status": "completed", "conclusion": "success", "what": STD_WHAT}])
want("must fail: by hand twice, standard strict case: the second is a no-op too", x["action"] == "nothing" and x["ticket"] is False)
x = d(by_hand=True, trusted=None, changed=["tools/ci/verify.py"])
want("by hand on a tooling-only diff: nothing (the tools entry round applies)", x["action"] == "nothing" and x["ticket"] is False)


def go_hand(g, facts=FACTS, dry=False):
    with contextlib.redirect_stdout(io.StringIO()):
        out = []
        rc = r.start(SHA, g, facts, dry_run=dry, wait=10, sleep=lambda s: None, out=out.append, by_hand=True)
    return rc, out


g = Fake(statuses=[])
rc, out = go_hand(g)
want("start by hand: no SHIP status at all; focused, strict, then ticket-checks on the item branch, all listed",
     rc == 0 and [s[0] for s in g.sent] == [r.FOCUSED, r.STRICT, r.TICKET] and all(s[1] == "item/boss-x" for s in g.sent)
     and g.sent[2][2] == {} and any("listed" in x for x in out))
g = Fake(statuses=[], fail={"statuses"})
rc, out = go_hand(g)
want("start by hand never reads the statuses (an unreadable one changes nothing)", rc == 0 and len(g.sent) == 3)
g = Fake(statuses=[], branches=("main",))
rc, out = go_hand(g)
want("must fail: start by hand on the tip of no item/ branch: red, nothing dispatched",
     rc == 1 and g.sent == [] and f"ROUND-START refuse {SHA[:9]}" in out)
g = Fake(statuses=[], runs={r.FOCUSED: [{"id": 5, "workflow": r.FOCUSED, "status": "in_progress", "conclusion": None}],
                            r.STRICT: [{"id": 6, "workflow": r.STRICT, "status": "queued", "conclusion": None}]},
         whats={5: F_WHAT, 6: S_WHAT})   # the first by-hand round's runs as GitHub lists them, with their key jobs' WHAT
rc, out = go_hand(g)
want("must fail: start by hand twice through GitHub: the second dispatches nothing (no ticket-checks either)",
     rc == 0 and g.sent == [])
class NoTicketAppears(Fake):
    """ticket-checks is dispatched but never listed; focused and strict are."""
    def dispatch(self, wf, ref, fields):
        if wf != r.TICKET:
            return Fake.dispatch(self, wf, ref, fields)
        self.sent.append((wf, ref, dict(fields)))


OLD_TICKET = {"id": 5, "workflow": r.TICKET, "status": "completed", "conclusion": "success"}
g = NoTicketAppears(statuses=[], runs={r.TICKET: [dict(OLD_TICKET)]})
rc, out = go_hand(g)
want("must fail (S3): an older ticket-checks run on the tree is not taken for the new one: red when the new one is"
     " never listed", rc == 1 and len(g.sent) == 3 and any("not listed yet" in x for x in out))
g = Fake(statuses=[], runs={r.TICKET: [dict(OLD_TICKET)]})
rc, out = go_hand(g)
want("S3: an older ticket-checks run on the tree and the new one listed: green", rc == 0 and len(g.sent) == 3)
class TicketUnread(Fake):
    """Only the ticket-checks runs on the tree can't be read; focused and strict read fine."""
    def runs_on_tree(self, wf, tree, sha=None):
        if wf == r.TICKET:
            raise r.GhError("rate limited")
        return Fake.runs_on_tree(self, wf, tree, sha)


g = TicketUnread(statuses=[])
rc, out = go_hand(g)
want("must fail (S3): only the ticket-checks runs unreadable: refused before any dispatch, and said",
     rc == 1 and g.sent == [] and any("ticket-checks runs on this tree could not be read" in x for x in out))
g = TicketUnread(statuses=[])
rc, out = go_hand(g, dry=True)
want("S3: --dry-run never reads the ticket-checks runs (says what it would dispatch, sends nothing)",
     rc == 0 and g.sent == [] and any("would dispatch " + r.TICKET in x for x in out))
g = Fake(statuses=[], branches=("item/duke-sucellus",))
rc, out = go_hand(g, facts=(DUKE, "full", [], QUESTS, DUKE_PLAYS, DUKE_PRESENT))
want("start by hand on Duke's mode=full R: the say line first, then focused, strict, ticket-checks on its branch",
     rc == 0 and out[0] == r.FULL_SAY and [s[0] for s in g.sent] == [r.FOCUSED, r.STRICT, r.TICKET]
     and g.sent[0][2] == {"module": DUKE_TASKS, "tests": ",".join(DUKE_PATS)} and g.sent[1][2] == {"filter": "coldwar"})
g = Fake()
rc, out = go(g, facts=(DUKE, "full", [], QUESTS, DUKE_PLAYS, DUKE_PRESENT))
want("must fail: start NOT by hand on mode=full stays red, nothing dispatched", rc == 1 and g.sent == [])


def by_hand_main(switch, extra=(), head=SHA, actions=None, dirty=()):
    """main([SHA, --by-hand, *extra]) with a fake gh and checkout at `head` with `dirty` tracked changes; GITHUB_ACTIONS
    set to `actions` (None = unset, so the case means the same on a runner, where it is "true")."""
    g = Fake(statuses=[])
    real = (r.FullGh, r.checkout_facts, r.head_of, os.environ.get(r.SWITCH_ENV), os.environ.get("GITHUB_ACTIONS"),
            r.dirty_of)
    r.FullGh, r.checkout_facts, r.head_of = (lambda: g), (lambda root: FACTS), (lambda root: head)
    r.dirty_of = lambda root: list(dirty)
    for k, v in ((r.SWITCH_ENV, switch), ("GITHUB_ACTIONS", actions)):
        if v is None:
            os.environ.pop(k, None)
        else:
            os.environ[k] = v
    buf = io.StringIO()
    try:
        with contextlib.redirect_stdout(buf):
            rc = r.main([SHA, "--by-hand", *extra])
    finally:
        r.FullGh, r.checkout_facts, r.head_of, r.dirty_of = real[0], real[1], real[2], real[5]
        for k, v in ((r.SWITCH_ENV, real[3]), ("GITHUB_ACTIONS", real[4])):
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v
    return rc, g.sent, buf.getvalue()


for sw in (None, "off", "on"):
    rc, sent, txt = by_hand_main(sw)
    want(f"main --by-hand with the repo variable {sw!r}: dispatches the same, reads no variable",
         rc == 0 and len(sent) == 3 and "ROUND-START by hand" in txt and "switch off" not in txt)
rc, sent, txt = by_hand_main(None, ["--dry-run"])
want("main --by-hand --dry-run: prints, dispatches nothing", rc == 0 and sent == [] and "would dispatch" in txt)
rc, sent, txt = by_hand_main("on", head="c" * 40)
want("must fail (B1): main --by-hand in a checkout whose HEAD is not the sha: refused, nothing dispatched",
     rc == 1 and sent == [] and "is at cccccccccccc, not aaaaaaaaaaaa" in txt)
rc, sent, txt = by_hand_main("on", dirty=["tools/ci/affected_tests.py"])
want("must fail (N2): main --by-hand in a checkout with a changed tracked file: refused, nothing dispatched",
     rc == 1 and sent == [] and "1 changed tracked file(s) (e.g. tools/ci/affected_tests.py)" in txt)
rc, sent, txt = by_hand_main("on", actions="true")
want("must fail (S4): main --by-hand with GITHUB_ACTIONS=true: refused, nothing dispatched",
     rc == 1 and sent == [] and "never runs on GitHub Actions" in txt)
rc, sent, txt = by_hand_main("on", actions="false")
want("main --by-hand with GITHUB_ACTIONS other than 'true' (a laptop shell): runs", rc == 0 and len(sent) == 3)
yml = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".github", "workflows", "round-start.yml")
want("wiring (S4): round-start.yml never passes --by-hand",
     os.path.isfile(yml) and "--by-hand" not in open(yml, encoding="utf-8").read())


# Review S6: checkout_facts' git calls, with a fake run (no checkout, no affected_tests).
class Done:
    def __init__(self, out="", rc=0):
        self.stdout, self.returncode = out, rc


calls = []


def fake_run(cmd, **k):
    calls.append(cmd)
    if cmd[:2] == ["git", "-C"] and "--diff-filter=d" in cmd:
        return Done("a/src/integration/kotlin/p/KeptTest.kt\n")
    if cmd[:2] == ["git", "-C"] and cmd[3] == "diff":
        return Done("a/src/integration/kotlin/p/KeptTest.kt\na/src/integration/kotlin/p/GoneTest.kt\n")
    if cmd[:2] == ["git", "-C"] and cmd[3] == "rev-parse":
        return Done(SHA + "\n")
    return Done("mode=none\n")


real_qc = r.base_checks.quest_classes
r.base_checks.quest_classes = lambda: ["org.x.APlaythroughTest", "org.x.BTest"]
try:
    facts = r.checkout_facts(".", run=fake_run)
finally:
    r.base_checks.quest_classes = real_qc
want("checkout_facts (S6): present = the diff with --no-renames --diff-filter=d against origin/main...HEAD (a deleted"
     " test is not in it); changed keeps it; mode read",
     facts[0] == ["a/src/integration/kotlin/p/KeptTest.kt", "a/src/integration/kotlin/p/GoneTest.kt"]
     and facts[1] == "none" and facts[4] == ["org.x.APlaythroughTest"]
     and facts[5] == ["a/src/integration/kotlin/p/KeptTest.kt"]
     and ["git", "-C", ".", "diff", "--name-only", "--no-renames", "--diff-filter=d", "origin/main...HEAD"] in calls)
want("head_of: git rev-parse HEAD of the checkout, stripped", r.head_of(".", run=fake_run) == SHA)
want("dirty_of: git status --porcelain --untracked-files=no, paths read; clean is []",
     r.dirty_of(".", run=lambda c, **k: Done(" M tools/ci/x.py\nM  a b.py\n")) == ["tools/ci/x.py", "a b.py"]
     and r.dirty_of(".", run=lambda c, **k: Done("")) == []
     and r.dirty_of(".", run=lambda c, **k: calls.append(c) or Done(""), ) == []
     and ["git", "-C", ".", "status", "--porcelain", "--untracked-files=no"] in calls)

# ---- 12-25: *InterruptionTest whenever the ticket's quest_code() would want it (Duke's blocked ticket) ----------------
BOSS_MAIN = "content/bosses/src/main/kotlin/org/rsmod/content/bosses/x/X.kt"
x = d(changed=[BOSS_MAIN], lines=[":content:bosses:integration --tests XFightTest"])
want("interruption: boss main code changed -> *InterruptionTest and its module added, and said",
     x["focused"] == {"module": ":content:bosses:integration :content:quests:integration", "tests": "*XFightTest,*InterruptionTest"}
     and r.INTERRUPTION_SAY in x["why"])
x = d(changed=["content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/DukeSucellusRouteTest.kt"],
      lines=[":content:quests:integration --tests DukeSucellusRouteTest"])
want("interruption: a quest route test changed (Duke's real block) -> added",
     x["focused"]["tests"] == "*DukeSucellusRouteTest,*InterruptionTest" and x["focused"]["module"] == ":content:quests:integration")
x = d(changed=["content/quests/src/main/kotlin/org/rsmod/content/quests/q3/Q3.kt"],
      lines=[":content:quests:integration --tests InterruptionTest --tests Q3PlaythroughTest"])
want("interruption: already picked -> not added twice, not said",
     x["focused"]["tests"].count("*InterruptionTest") == 1 and r.INTERRUPTION_SAY not in x["why"])
for path, what in (("content/bosses/src/integration/kotlin/org/rsmod/content/bosses/XFightTest.kt", "a boss's own in-game test"),
                   ("content/bosses/src/test/kotlin/org/rsmod/content/bosses/XUnitTest.kt", "a boss unit test"),
                   ("content/quests/src/test/kotlin/org/rsmod/content/quests/QUnitTest.kt", "a quest unit test"),
                   ("content/skills/src/main/kotlin/X.kt", "other content")):
    x = d(changed=[path], lines=[":content:bosses:integration --tests XFightTest"])
    want(f"interruption (must not add): only {what} changed", x["focused"] and "*InterruptionTest" not in x["focused"]["tests"])
want("interruption: quest_code is the hook's rule, copied",
     r.quest_code(["content/quests/a", "content/bosses/src/main/b", "content/bosses/src/integration/c", "content/quests/src/test/d",
                   "content/bosses/src/test/e", "api/f"]) == ["content/quests/a", "content/bosses/src/main/b"])
x = d(**dict(DUKE_CTX, changed=[BOSS_MAIN], present=[BOSS_MAIN]))
want("interruption: mode=full by hand with no changed test -> the standard set, which holds *InterruptionTest once",
     x["focused"] and x["focused"]["tests"].split(",").count("*InterruptionTest") == 1
     and ":content:quests:integration" in x["focused"]["module"].split())
x = d(**dict(DUKE_CTX, changed=[BOSS_MAIN, "content/bosses/src/integration/kotlin/org/rsmod/content/bosses/XFightTest.kt"],
             present=[BOSS_MAIN, "content/bosses/src/integration/kotlin/org/rsmod/content/bosses/XFightTest.kt"]))
want("interruption: mode=full by hand, boss code + its own test -> that test plus *InterruptionTest in :content:quests:integration",
     x["focused"] == {"module": ":content:bosses:integration :content:quests:integration", "tests": "*XFightTest,*InterruptionTest"}
     and r.INTERRUPTION_SAY in x["why"])


# ---- 12-28: every StrictWalk class when a walking route or shortcut changed (r60's red run 52301713479) ----------------
# Second commit (review of e473a8ae7): the wider list, and the classes written out (WALK, read from this repo).
want("strict walk: the classes are read from the repo and written out, one *Name each (no star in the middle)",
     len(WALK) >= 15 and "*StrictWalkLegendsCaveExitTest" in WALK and all(p.count("*") == 1 for p in WALK)
     and r.strict_walk_pats()[1] is True)
AGILITY_TSV = "content/skills/agility/src/main/resources/org/rsmod/content/skills/agility/agility.tsv"
x = d(changed=[AGILITY_TSV], lines=[":content:skills:agility:integration --tests ShortcutBindingsTest"])
want("strict walk: agility.tsv changed (r60's real red) -> every StrictWalk class and the quests module added, and said",
     x["focused"] == {"module": ":content:skills:agility:integration :content:quests:integration",
                      "tests": ",".join(["*ShortcutBindingsTest", *WALK])}
     and r.STRICT_WALK_SAY in x["why"])
Q = "content/quests/src/main/kotlin/org/rsmod/content/quests/"
for path in ("content/skills/agility/src/main/kotlin/org/rsmod/content/skills/agility/GenericObstacles.kt",
             "content/generic/generic-locs/src/main/resources/org/rsmod/content/generic/locs/transports/loc_transports_gated.tsv",
             "content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/transports/TransportGates.kt",
             "content/travel/charter/src/main/resources/org/rsmod/content/travel/charter/charter.tsv",
             Q + "framework/TransportQuestGates.kt",
             # the review's gaps:
             "content/travel/desert/src/main/kotlin/org/rsmod/content/travel/desert/MagicCarpets.kt",
             "content/travel/fairy-rings/src/main/kotlin/X.kt",
             "content/other/teleport-jewellery/src/main/kotlin/org/rsmod/content/other/teleportjewellery/JewelleryGates.kt",
             "content/skills/magic/utility/src/main/kotlin/org/rsmod/content/skills/magic/utility/TeleportQuestGate.kt",
             "content/skills/magic/teleports/src/main/kotlin/org/rsmod/content/skills/magic/teleports/TeletabScript.kt",
             "api/spells/src/main/kotlin/org/rsmod/api/spells/SpellQuestGates.kt",
             "content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/doors/DoorScript.kt",
             "content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/gate/PicketGate.kt",
             "content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/ladders/LadderScript.kt",
             "content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/staircase/StaircaseConfig.kt",
             "content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/manholes/TrapdoorPartners.kt",
             Q + "piratestreasure/PiratesTreasure.kt", Q + "lostcity/LostCity.kt", Q + "princeali/TollGate.kt",
             Q + "travel/BarnabyShips.kt", Q + "legends/LegendsQuest.kt", Q + "coldwar/ColdWar.kt",
             "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/StrictWalk.kt",
             "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/StrictTransports.kt",
             "content/other/achievement-diaries/src/main/kotlin/org/rsmod/content/other/diaries/MagicGuildDoor.kt",
             "content/skills/farming/src/main/kotlin/org/rsmod/content/skills/farming/SpiritTrees.kt",
             "content/areas/misc/brimhaven-dungeon/src/main/kotlin/org/rsmod/content/areas/misc/brimhavendungeon/BrimhavenDungeon.kt",
             "content/areas/misc/world-spawns/src/main/resources/org/rsmod/content/areas/misc/worldspawns/npcs_members.toml",
             "engine/routefinder/src/main/kotlin/org/rsmod/routefinder/RouteFinding.kt",
             "engine/game/src/main/kotlin/org/rsmod/game/map/collision/CollisionFlagMapExtensions.kt",
             "api/cache-enricher/src/main/kotlin/org/rsmod/api/cache/enricher/loc/LocCacheEnricher.kt"):
    x = d(changed=[path], lines=[":content:skills:agility:integration --tests ShortcutBindingsTest"])
    want(f"strict walk: {path.rsplit('/', 1)[-1]} changed -> added",
         x["focused"] and all(p in x["focused"]["tests"].split(",") for p in WALK))
for path, what in (("content/skills/agility/src/integration/kotlin/org/rsmod/content/skills/agility/ShortcutBindingsTest.kt",
                    "an agility test"),
                   ("content/skills/firemaking/src/main/kotlin/X.kt", "other skill code"),
                   ("content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/signpost/SignReadScript.kt",
                    "loc code that moves no one (signposts)"),
                   (Q + "cooksassistant/CooksAssistant.kt", "quest code no walk class plays"),
                   ("content/areas/misc/world-spawns/src/main/resources/org/rsmod/content/areas/misc/worldspawns/objs.toml",
                    "the ground item spawns")):
    x = d(changed=[path], lines=[":content:skills:agility:integration --tests ShortcutBindingsTest"])
    want(f"strict walk (must not add): only {what} changed", x["focused"] and "StrictWalk" not in x["focused"]["tests"])
x = d(changed=[AGILITY_TSV, Q + "q3/Q3.kt"], lines=[":content:skills:agility:integration --tests ShortcutBindingsTest"])
want("strict walk: after *InterruptionTest, each class once, the quests module once",
     x["focused"]["tests"].split(",") == ["*ShortcutBindingsTest", "*InterruptionTest", *WALK]
     and x["focused"]["module"].split().count(":content:quests:integration") == 1)
x = d(changed=[AGILITY_TSV], lines=[":content:quests:integration --tests StrictWalkTwinsTest"])
want("strict walk: a class the selection already named is not named twice",
     x["focused"]["tests"].split(",").count("*StrictWalkTwinsTest") == 1
     and set(WALK) <= set(x["focused"]["tests"].split(",")))
x = d(**dict(DUKE_CTX, changed=[AGILITY_TSV], present=[AGILITY_TSV]))
want("strict walk: mode=full by hand with no changed test -> the standard set plus every StrictWalk class",
     x["focused"] and set(WALK) <= set(x["focused"]["tests"].split(",")) and r.STRICT_WALK_SAY in x["why"])
want("strict walk: no class could be read -> the starred pattern, and the other say line",
     r.with_strict_walk([AGILITY_TSV], [":a"], ["*A"], walk_pats=[r.STRICT_WALK_PAT])
     == ([":a", r.STRICT_WALK_TASK], ["*A", r.STRICT_WALK_PAT], [r.STRICT_WALK_PAT]))
want("strict walk: nothing on the list changed -> nothing added",
     r.with_strict_walk(["content/skills/firemaking/src/main/kotlin/X.kt"], [":a"], ["*A"]) == ([":a"], ["*A"], []))
# Third commit (review of 66fe552d8): the loc enricher's locs.toml is a route file; magic utility only by its teleports.
want("strict walk: the loc enricher's locs.toml changed -> added",
     r.walk_routes(["api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/loc/locs.toml"]) != [])
_MU = "content/skills/magic/utility/src/main/kotlin/org/rsmod/content/skills/magic/utility/"
want("strict walk: MagicUtilityScript.kt (the city teleports' landing tiles) changed -> added",
     r.walk_routes([_MU + "MagicUtilityScript.kt"]) != [])
for f in ("AlchemyHooks.kt", "EnchantHooks.kt", "ThrallScript.kt", "MagicUtilityConfigs.kt"):
    want(f"strict walk (must not add): magic utility's {f} changed", r.walk_routes([_MU + f]) == [])


# ---- 12-28: every spawn-fight class when how a scripted npc starts or fights changed (r62's red run 52336894435) -------
import tempfile  # noqa: E402

FIGHT = ["*" + n for n in __import__("affected_tests").spawn_fight_classes()]
want("spawn fight: the classes are read from this repo, ShutInLandingsTest (r62's red) and NezikchenedFightTest among them",
     "*ShutInLandingsTest" in FIGHT and "*NezikchenedFightTest" in FIGHT and len(FIGHT) >= 20)
want("spawn fight: a class that only imports a quest package with a scripted spawn is not one (no fight on it)",
     "*InAidOfTheMyrequePlaythroughTest" not in FIGHT and "*RequirementsTest" not in FIGHT)
AT = __import__("affected_tests")
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))  # this repo's checkout
with tempfile.TemporaryDirectory() as td:  # 12-28: a named class needs no mark; another unmarked class stays out
    qd = os.path.join(td, AT.SPAWN_FIGHT_DIR, "x")
    os.makedirs(qd)
    for cls in ("ShutInLandingsTest", "PlainWalkTest"):
        with open(os.path.join(qd, cls + ".kt"), "w", encoding="utf-8") as f:
            f.write(f"class {cls} {{\n    fun fight() = player.opNpc2(target)\n}}\n")
    want("spawn fight: ShutInLandingsTest is picked by name without a mark; an unmarked class beside it is not",
         AT.spawn_fight_classes(td) == ["ShutInLandingsTest"])
CLOCK = ["*" + n for n in AT.spawn_fight_classes(clock=True)]  # the spawn clock itself changed: the killSpawned ones too
REG = "api/registry/src/main/kotlin/org/rsmod/api/registry/npc/NpcRegistry.kt"
TOOLKIT = "content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/QuestBossFight.kt"
x = d(changed=[REG], lines=[":api:registry:test --tests NpcRegistryTest"])
want("spawn fight: NpcRegistry.kt changed (r62's real red) -> every spawn-fight class and the killSpawned ones (the spawn"
     " clock itself) and the quests module added, and said",
     x["focused"] and x["focused"]["tests"].split(",") == ["*NpcRegistryTest", *CLOCK]
     and ":content:quests:integration" in x["focused"]["module"].split() and r.SPAWN_FIGHT_SAY in x["why"])
# FIX of 2f004bdde: the killSpawned classes only for the spawn clock (NpcRegistry, NpcRepository, TempSpawns).
want("spawn fight (clock): InAidOfTheMyrequePlaythroughTest (killSpawned on the ambush) comes with the spawn clock",
     "*InAidOfTheMyrequePlaythroughTest" in CLOCK and set(FIGHT) < set(CLOCK))
x = d(changed=[TOOLKIT], lines=[":content:bosses:integration --tests BossToolkitKeysTest"])
want("spawn fight (clock, must not add): a toolkit change brings the fight classes only, no killSpawned class",
     x["focused"]["tests"].split(",") == ["*BossToolkitKeysTest", "*InterruptionTest", *FIGHT])
_CS = "api/combat/combat-scripts/src/main/kotlin/org/rsmod/api/combat/"  # the real folder (2f004bdde had api/combat/src)
for path, clock in ((REG, True),
                    ("api/repo/src/main/kotlin/org/rsmod/api/repo/npc/NpcRepository.kt", True),
                    (Q + "framework/blocks/TempSpawns.kt", True),
                    (TOOLKIT, False),
                    ("content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossDelayedSpecials.kt", False),
                    ("content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossForms.kt", False),
                    ("content/bosses/src/main/kotlin/org/rsmod/content/bosses/spec/BossSpec.kt", False),
                    (_CS + "NvPCombat.kt", False),
                    (_CS + "NpcAttackChoosers.kt", False),
                    (_CS + "scripts/NvPCombatScript.kt", False),
                    ("api/combat/combat-commons/src/main/kotlin/org/rsmod/api/combat/commons/CombatAttack.kt", False)):
    want(f"spawn fight: {path.rsplit('/', 1)[-1]} changed -> the rule fires" + (", with the clock classes" if clock else ""),
         r.spawn_fight_routes([path]) == [path] and AT.spawn_clock_routes([path]) == ([path] if clock else []))
    want(f"spawn fight: {path.rsplit('/', 1)[-1]} is a real file of this repo", os.path.isfile(os.path.join(ROOT, path)))
want("must fail (2f004bdde's blocker): the path that was never in the repo fires nothing",
     r.spawn_fight_routes(["api/combat/src/main/kotlin/org/rsmod/api/combat/NvPCombat.kt"]) == [])
for path, what in (("content/bosses/src/main/kotlin/org/rsmod/content/bosses/obor/Obor.kt", "one boss's own code"),
                   (_CS + "PvNCombat.kt", "the player-attacks-npc side"),
                   ("api/registry/src/main/kotlin/org/rsmod/api/registry/loc/LocRegistry.kt", "another registry"),
                   (Q + "framework/QuestList.kt", "other quest framework code"),
                   ("content/bosses/src/integration/kotlin/org/rsmod/content/bosses/BossToolkitKeysTest.kt", "a boss test")):
    want(f"spawn fight (must not fire): only {what} changed", r.spawn_fight_routes([path]) == [])
x = d(changed=[AGILITY_TSV], lines=[":content:skills:agility:integration --tests ShortcutBindingsTest"])
want("spawn fight: nothing on its list changed -> no spawn-fight class added",
     "*NezikchenedFightTest" not in x["focused"]["tests"].split(",") and r.SPAWN_FIGHT_SAY not in x["why"])
x = d(changed=[REG], lines=[":content:quests:integration --tests ShutInLandingsTest"])
want("spawn fight: a class the selection already named is not named twice",
     x["focused"]["tests"].split(",").count("*ShutInLandingsTest") == 1 and set(FIGHT) <= set(x["focused"]["tests"].split(",")))
x = d(changed=[REG, Q + "q3/Q3.kt", AGILITY_TSV], lines=[":api:registry:test --tests NpcRegistryTest"])
want("spawn fight: after *InterruptionTest and the StrictWalk classes, the quests module once",
     x["focused"]["tests"].split(",")[:2 + len(WALK)] == ["*NpcRegistryTest", "*InterruptionTest", *WALK]
     and x["focused"]["module"].split().count(":content:quests:integration") == 1)
x = d(**dict(DUKE_CTX, changed=[REG], present=[REG]))
want("spawn fight: mode=full by hand with no changed test -> the standard set plus every spawn-fight and clock class",
     x["focused"] and set(CLOCK) <= set(x["focused"]["tests"].split(",")) and r.SPAWN_FIGHT_SAY in x["why"])


# ---- FIX of 2f004bdde: every part of both lists names a real file or folder of this repo -----------------------------
TRACKED = __import__("subprocess").run(["git", "-C", ROOT, "ls-files"], capture_output=True, text=True,
                                       check=True).stdout.split()
for name, parts in (("WALK_ROUTE_PARTS", AT.WALK_ROUTE_PARTS), ("SPAWN_FIGHT_PARTS", AT.SPAWN_FIGHT_PARTS)):
    for part in parts:
        rx = __import__("re").compile("^(" + part + ")")
        hit = any(rx.match(f) for f in TRACKED)
        want(f"parts: {name} {part[-60:]} names a real file or folder"
             + (" (or is on the not-on-main list)" if part in AT.PARTS_NOT_ON_MAIN else ""),
             hit or part in AT.PARTS_NOT_ON_MAIN)
want("parts: the not-on-main list holds only SpellQuestGates.kt", AT.PARTS_NOT_ON_MAIN
     == {r"api/spells/src/main/kotlin/org/rsmod/api/spells/SpellQuestGates\.kt$"})
want("must fail (parts): a made-up part matches no file of this repo",
     not any(__import__("re").match("^(api/combat/src/main/)", f) for f in TRACKED))


# ---- FIX of 2f004bdde: against silent drop-outs, today's picks are stored; one no longer picked is red ---------------
PICKED = [ln.split("\t") for ln in open(os.path.join(ROOT, "tools", "ci", "spawn_fight_picked.txt"), encoding="utf-8")
          .read().splitlines() if ln and not ln.startswith("#")]
want("picked list: every row is class<TAB>fight|clock", PICKED and all(len(p) == 2 and p[1] in ("fight", "clock")
                                                                      for p in PICKED))
for cls, kind in PICKED:
    want(f"picked list: {cls} is still picked ({kind})", "*" + cls in (FIGHT if kind == "fight" else CLOCK))
want("picked list: ShutInLandingsTest and NezikchenedFightTest are rows (r62's red, the red-first classes)",
     ["ShutInLandingsTest", "fight"] in PICKED and ["NezikchenedFightTest", "fight"] in PICKED)
want("spawn fight: the rule fired but no class could be read -> nothing added, read=False (said, never silent)",
     r.with_spawn_fight([REG], [":a"], ["*A"], fight_pats=[]) == ([":a"], ["*A"], [], False))
want("spawn fight: nothing on its list changed -> nothing added",
     r.with_spawn_fight(["content/skills/firemaking/src/main/kotlin/X.kt"], [":a"], ["*A"]) == ([":a"], ["*A"], [], True))


# ---- third StrictWalk commit (review of 66fe552d8): both rules read their names from the reviewed checkout -----------
def _fake_checkout(tmp, walk, fight, plain):
    pt = os.path.join(tmp, *"content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough".split("/"))
    os.makedirs(pt)
    for n in walk:
        open(os.path.join(pt, n + ".kt"), "w", encoding="utf-8").write(f"package p\n\nclass {n} {{}}\n")
    for n in fight:
        open(os.path.join(pt, n + ".kt"), "w", encoding="utf-8").write(
            f"package p\n\nclass {n} {{\n    fun t() = fightToDeath(\"x\", S, spawned = true)\n}}\n")
    for n in plain:
        open(os.path.join(pt, n + ".kt"), "w", encoding="utf-8").write(f"package p\n\nclass {n} {{}}\n")
    return tmp


with tempfile.TemporaryDirectory() as tmp:
    root = _fake_checkout(tmp, ["StrictWalkRenamedTest"], ["OnlyHereFightTest"], ["PlainTest"])
    want("root: the StrictWalk names come from the checkout given, not from this file's repo",
         r.strict_walk_pats(root) == (["*StrictWalkRenamedTest"], True))
    want("root: the spawn-fight names come from the checkout given, not from this file's repo",
         __import__("affected_tests").spawn_fight_classes(root) == ["OnlyHereFightTest"])
    x = d(changed=[REG, AGILITY_TSV], lines=[":api:registry:test --tests NpcRegistryTest"], root=root)
    want("root: decide() with ctx root names the reviewed checkout's classes only (a class deleted there is not named)",
         x["focused"]["tests"].split(",") == ["*NpcRegistryTest", "*StrictWalkRenamedTest", "*OnlyHereFightTest"])
with tempfile.TemporaryDirectory() as tmp:
    want("root: a checkout with no test folder -> the starred StrictWalk fallback, no spawn-fight class",
         r.strict_walk_pats(tmp) == ([r.STRICT_WALK_PAT], False)
         and __import__("affected_tests").spawn_fight_classes(tmp) == [])

# 12-29 (manager; #1696): a strict piece that reaches no playthrough the strict run plays. r69's godwars piece made the
# void red strict 52447650398; Cabin Fever, Lunar Diplomacy and Roving Elves have only playthrough/spec/ classes, which
# base_checks refuses, and the whole round with them.
PT = "content/quests/src/main/kotlin/org/rsmod/content/quests/"
SPEC_PLAY = "org.rsmod.content.quests.playthrough.spec.CabinFeverSpecPlaythroughTest"
B_PLAYS = PLAYS + ["org.rsmod.content.quests.playthrough.DeathToTheDorgeshuunPlaythroughTest", SPEC_PLAY]
B_CTX = dict(DUKE_CTX, playthroughs=B_PLAYS, strict_importers={"dttd": ["DeathToTheDorgeshuunPlaythroughTest"]},
             strict_rows=["DeathToTheDorgeshuun", "ColdWar", "LegendsQuest"])
GW = [PT + "godwars/GodWars.kt"]
x = d(**dict(B_CTX, changed=GW, present=GW))
want("B: by hand, a piece with no strict quest (godwars) is left out with the note, then the standard strict",
     x["action"] == "dispatch" and x["strict"] == r.STANDARD_STRICT
     and r.LEFT_OUT_SAY.format(p="godwars") in x["say"]
     and any("every strict piece was left out" in w for w in x["why"]))
x = d(**dict(B_CTX, changed=GW + [PT + "q3/Q3.kt"], present=GW + [PT + "q3/Q3.kt"]))
want("B: godwars left out beside a real piece: strict is q3 alone, the note said",
     x["strict"] == "q3" and r.LEFT_OUT_SAY.format(p="godwars") in x["say"])
x = d(**dict(B_CTX, changed=[PT + "dttd/Dttd.kt"], present=[PT + "dttd/Dttd.kt"]))
want("B: a package that names its quest otherwise (dttd) plays the importing playthrough, never left out",
     x["strict"] == "DeathToTheDorgeshuunPlaythroughTest"
     and not any(s.startswith("ROUND-START note") for s in x.get("say", []))
     and any("instead (they import its package)" in w for w in x["why"]))
x = d(**dict(B_CTX, changed=[PT + "legendsquest/Legends.kt"], present=[PT + "legendsquest/Legends.kt"]))
want("must fail (B): a piece naming a quest with a strict row but no played class is refused, never left out",
     x["action"] == "refuse" and x["strict"] is None and x["focused"] is None
     and any("LegendsQuest, which has a strict row" in w for w in x["why"]))
x = d(**dict(B_CTX, changed=[PT + "cabinfever/CabinFever.kt"], present=[PT + "cabinfever/CabinFever.kt"]))
want("#1696: by hand, a piece reaching only playthrough/spec/ classes: left out, said why, standard strict, focused"
     " still dispatched", x["action"] == "dispatch" and x["focused"] and x["strict"] == r.STANDARD_STRICT
     and any(s.startswith(r.LEFT_OUT_SAY.format(p="cabinfever")) and "#1696" in s for s in x["say"]))
x = d(changed=[PT + "cabinfever/CabinFever.kt"], playthroughs=B_PLAYS, strict_importers={}, strict_rows=[])
want("#1696: not by hand (SHIP-time), spec-only piece: focused dispatched, no strict, the note said",
     x["action"] == "dispatch" and x["focused"] and x["strict"] is None
     and any(s.startswith(r.LEFT_OUT_SAY.format(p="cabinfever")) for s in x["say"]))
x = d(changed=[PT + "q3/Q3.kt"], strict_importers={}, strict_rows=[])
want("B: a piece that plays a quest by name is unchanged, nothing said", x["strict"] == "q3" and "say" not in x)
imp = r.strict_importers()
want("B: the repo's importers: dttd -> DeathToTheDorgeshuunPlaythroughTest; nothing for godwars or spec/ classes",
     "DeathToTheDorgeshuunPlaythroughTest" in imp.get("dttd", []) and "godwars" not in imp
     and not any("Spec" in c for v in imp.values() for c in v))
# Review of ff61fe4df, blocker 2: a spec's piece is its file name with "_" (dragon_slayer_ii); class names, packages
# and rows have none. Matched without it; a row inside the piece (a_tail_of_two_cats -> TailOfTwoCats) is played, or
# the round is refused; never left out.
SPEC = "content/quests/specs/"
S_PLAYS = PLAYS + ["org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest",
                   "org.rsmod.content.quests.playthrough.TailOfTwoCatsPlaythroughTest"]
S_CTX = dict(DUKE_CTX, playthroughs=S_PLAYS, strict_importers={}, strict_rows=["DragonSlayerII", "TailOfTwoCats", "EyesOfGlouphrie"])
x = d(**dict(S_CTX, changed=[SPEC + "dragon_slayer_ii.toml"], present=[SPEC + "dragon_slayer_ii.toml"]))
want("must fail (B): only dragon_slayer_ii.toml changed: strict plays dragonslayerii, never the standard strict",
     x["action"] == "dispatch" and x["strict"] == "dragonslayerii"
     and not any(s.startswith("ROUND-START note") for s in x.get("say", [])))
x = d(**dict(S_CTX, changed=[SPEC + "a_tail_of_two_cats.toml"], present=[SPEC + "a_tail_of_two_cats.toml"]))
want("B: a_tail_of_two_cats.toml: its row's quest TailOfTwoCats is played", x["strict"] == "TailOfTwoCats")
x = d(**dict(S_CTX, changed=[SPEC + "the_eyes_of_glouphrie.toml"], present=[SPEC + "the_eyes_of_glouphrie.toml"]))
want("must fail (B): a piece holding a row (EyesOfGlouphrie) with no played class is refused, never left out",
     x["action"] == "refuse" and x["strict"] is None and any("EyesOfGlouphrie, which has a strict row" in w for w in x["why"]))
x = d(changed=[SPEC + "dragon_slayer_ii.toml"], playthroughs=S_PLAYS, strict_importers={}, strict_rows=[])
want("must fail (B): not by hand, the same spec: strict dragonslayerii (main had strict, so here too)",
     x["strict"] == "dragonslayerii")
REAL_PLAYS = [c for c in __import__("base_checks").quest_classes() if c.endswith("PlaythroughTest")]
REAL_IMP, REAL_ROWS = r.strict_importers(), r.strict_rows()
left, refused_specs = [], []
for f in sorted(os.listdir(os.path.join(ROOT, "content", "quests", "specs"))):
    if f.endswith(".toml"):
        flt, _notes, refusal = r.resolve_strict(r.strict_filter([SPEC + f]), REAL_PLAYS, REAL_IMP, REAL_ROWS)
        if refusal:
            refused_specs.append(f)
        elif not flt:
            left.append(f)
want(f"B over the real specs/*.toml: only cabin_fever and roving_elves are left out {left}, none refused {refused_specs}",
     left == ["cabin_fever.toml", "roving_elves.toml"] and refused_specs == [])
want("B: the repo's strict rows are read (header and comments skipped)",
     "ColdWar" in r.strict_rows() and not any(q.startswith("#") for q in r.strict_rows()))


print(f"ROUND-START-FIXTURES cases={len(cases)} passed={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
