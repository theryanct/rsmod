#!/usr/bin/env python3
"""One test round starts by itself when the independent SHIP lands (release-events design, item 3).

Called by .github/workflows/round-start.yml (on: status) from MAIN's copy, in a checkout of the reviewed sha:

    python3 -I <main>/tools/ci/round_start.py <sha> [--dry-run]

It decides, then dispatches at most ONE focused run and ONE strict run on that sha's item branch:
  - the SHIP status must read back trusted (ship_status.judge: the newest ship/independent status, the repo owner, a User);
    the status event's own payload is never trusted;
  - exactly one item/* branch must have the sha as its tip (the dispatch ref); the tip of none (an item commit whose
    branch moved on to its R) is nothing to start, green; the tip of two is refused;
  - a tooling-only diff (tools/, .github/, docs, *.md) takes the long path: nothing is started;
  - affected_tests mode full: refused, never a full run; mode none: nothing to run;
  - the selection is affected-tests.txt: no whole-module line (that would run everything there), StrictQuestReportTest
    never in a focused list, and base_checks' limit: a filter that reaches over a third of the quest classes is refused;
  - strict only when quest files changed: the changed quests' package names as STRICT_FILTER pieces, under the same limit;
  - never twice: a focused or strict run on the same tree with the same inputs (the key job's WHAT), running or finished,
    means that one is not dispatched again.
Nothing is dispatched unless the repo variable ROUND_START is exactly "on" (env ROUND_START_SWITCH); otherwise it is a
dry run that prints what it would dispatch.

By hand (12-25, the content entry round at the R push, before any SHIP), from the laptop in a checkout of the pushed R:

    python3 -I <main>/tools/ci/round_start.py <R sha> --by-hand [--dry-run]

skips ONLY the SHIP-trust check and reads no repo variable (the flag is the switch); every other rule above is the same
code. On top: the checkout's HEAD must be the sha and GITHUB_ACTIONS must not be "true"; the sha must be the tip of
exactly one item/ branch (a pushed R; none is refused, not green); strict also takes every changed *PlaythroughTest, and
when NOTHING under content/quests/ changed (tests included; a change there that names no quest is refused), the small
standard strict run (STANDARD_STRICT) is dispatched, because short_release rule 3 needs a green
strict run on every item and R; and ticket-checks.yml is dispatched on the same ref, so the ticket's rows come from CI.
A mode=full CONTENT release by hand is not refused (12-25, manager): its round is the release's changed and new test
classes (*Test.kt in the diff that still exist: the standing "small run = all changed tests of the item"), or the
standard set when it changed none (never an empty dispatch); its long run covers the rest. Over DISPATCH_MAX characters
of inputs it is refused with the size, never cut.
Exit 0 when it dispatched or there was nothing to do; 1 when it refused (the job goes red and says why).
Its cases: python3 -I tools/ci/round_start_test.py (a fake gh).
"""
import json
import os
import re
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import base_checks  # noqa: E402
import gh_logs  # noqa: E402  (scope_problems, reach: the one 1/3 limit)
import ship_status  # noqa: E402
import tools_only  # noqa: E402  (standard_set: the one reader of the standard test set)

REPO = "theryanct/rsmod"
FOCUSED, STRICT, TICKET = "focused-integ.yml", "strict-quests.yml", "ticket-checks.yml"
# By hand, when no quest file changed: the tools entry round's strict inputs (stones strict run 51457359570's WHAT), so
# short_release rule 3 sees a green strict run on the sha. Small: two quests, the default warm-up and seeds.
STANDARD_STRICT = "FamilyPest,HisFaithfulServants"
# GitHub refuses a workflow_dispatch whose inputs pass 65,535 characters; this leaves room for the other fields.
DISPATCH_MAX = 60000
TEST_FILE_RX = re.compile(r"^(?P<mod>(?:api|content|server)/[\w/.-]+?)/src/(?P<kind>integration|test)/kotlin/(?:[\w.-]+/)*"
                          r"(?P<cls>\w+Test)\.kt$")
FULL_SAY = "ROUND-START by hand: mode=full, round = changed tests only; the long run covers the rest"
# 12-25 (manager, after Duke's ticket was blocked): the ticket's interruption row wants every InterruptionTest @Test passed in
# a focused run on the sha whenever quest_code() of the change is non-empty. That rule lives in the laptop hook
# (full_run_gate.quest_code, read, never imported); this is its copy, so the round names the class up front.
INTERRUPTION_TASK, INTERRUPTION_PAT = ":content:quests:integration", "*InterruptionTest"
INTERRUPTION_SAY = "ROUND-START: quest or boss code changed: *InterruptionTest added to the focused run (the ticket's interruption row)"


# 12-28 (manager, r60's release run 52301713479: StrictWalkLegendsCaveExitTest red, picked by the selector but never in the
# round): a change to a walking route or shortcut (agility rows and obstacles, loc transports and their gates, charters,
# the quests' transport gates) can shut a tile a strict walk starts or passes on. The round then names every StrictWalk
# class, as it names *InterruptionTest for quest code. The list of route files is affected_tests.WALK_ROUTE_RX (one
# list, read from there). The ticket does not demand it yet: until a tools release brings that, the manager checks it
# by hand (RELEASE-RUNBOOK).
# Second commit (review of e473a8ae7): the classes are written out, one *Name pattern each, so focused-integ's split can
# still read the round (a star in the middle of a pattern kept a round on one machine). The names are read from this
# file's repo; when none can be read, the starred pattern is the fallback, and that is said.
STRICT_WALK_TASK, STRICT_WALK_PAT = ":content:quests:integration", "*StrictWalk*Test"
STRICT_WALK_SAY = "ROUND-START: a walking route or shortcut changed: every StrictWalk class added to the focused run"
STRICT_WALK_STAR_SAY = "ROUND-START: no StrictWalk class could be read: *StrictWalk*Test instead (the round stays on one machine)"


def walk_routes(files):
    """affected_tests.walk_routes: the changed files that can move or shut a tile a strict walk uses."""
    import affected_tests  # noqa: PLC0415  (as every_spec_tests: the one list, imported, never copied)
    return affected_tests.walk_routes(files)


def strict_walk_pats(root=None):
    """-> (patterns, written_out): '*Name' for each StrictWalk class of the checkout at root (default: this file's
    repo), or ([STRICT_WALK_PAT], False)."""
    import affected_tests  # noqa: PLC0415
    names = affected_tests.strict_walk_classes(root)
    return (["*" + n for n in names], True) if names else ([STRICT_WALK_PAT], False)


def with_strict_walk(changed, tasks, pats, walk_pats=None, root=None):
    """(tasks, pats, added): every StrictWalk class (walk_pats, default strict_walk_pats(root)) and its module added
    when walk_routes(changed) is non-empty; a class already named is not named twice. added: [] nothing added, else the
    patterns added."""
    if not walk_routes(changed):
        return list(tasks), list(pats), []
    walk = walk_pats if walk_pats is not None else strict_walk_pats(root)[0]
    new = [p for p in walk if p not in pats and p.lstrip("*") not in {q.lstrip("*") for q in pats}]
    if not new and STRICT_WALK_TASK in tasks:
        return list(tasks), list(pats), []
    return list(dict.fromkeys([*tasks, STRICT_WALK_TASK])), list(dict.fromkeys([*pats, *new])), new


# 12-28 (manager, r62's release run 52336894435: ShutInLandingsTest red, a quest fight on script-spawned npcs that ended
# before it began, in no round): a change to the npc registry's spawn clock, the quests' TempSpawns, the quest-boss
# toolkit or how an npc attacks a player names every quest class that fights a script-spawned npc or goes through the
# quest-boss toolkit. The list of files is affected_tests.SPAWN_FIGHT_RX, the classes affected_tests.spawn_fight_classes
# (one list, read from there). Third StrictWalk commit (manager, same day): both rules read their class names from the
# reviewed commit's checkout (ROUND_CHECKOUT), not from main's tools/ci: a class renamed or deleted on the reviewed
# commit would otherwise waste a round on a name that is not there.
SPAWN_FIGHT_TASK = ":content:quests:integration"
SPAWN_FIGHT_SAY = "ROUND-START: how a scripted npc starts or fights changed: every spawn-fight class added to the focused run"
SPAWN_FIGHT_NONE_SAY = "ROUND-START: how a scripted npc starts or fights changed, but no spawn-fight class could be read"


def spawn_fight_routes(files):
    """affected_tests.spawn_fight_routes: the changed files that can change how a scripted quest fight starts or ends."""
    import affected_tests  # noqa: PLC0415
    return affected_tests.spawn_fight_routes(files)


def with_spawn_fight(changed, tasks, pats, fight_pats=None, root=None):
    """(tasks, pats, added, read): every spawn-fight class (fight_pats, default '*Name' for each of
    affected_tests.spawn_fight_classes(root, clock=...)) and its module added when spawn_fight_routes(changed) is
    non-empty; clock (the killSpawned classes too) only when the spawn clock itself changed. A class already named is
    not named twice. read: False when the rule fired but no class could be read."""
    if not spawn_fight_routes(changed):
        return list(tasks), list(pats), [], True
    if fight_pats is None:
        import affected_tests  # noqa: PLC0415
        clock = bool(affected_tests.spawn_clock_routes(changed))
        fight_pats = ["*" + n for n in affected_tests.spawn_fight_classes(root, clock=clock)]
    if not fight_pats:
        return list(tasks), list(pats), [], False
    have = {q.lstrip("*") for q in pats}
    new = [p for p in fight_pats if p not in pats and p.lstrip("*") not in have]
    if not new and SPAWN_FIGHT_TASK in tasks:
        return list(tasks), list(pats), [], True
    return list(dict.fromkeys([*tasks, SPAWN_FIGHT_TASK])), list(dict.fromkeys([*pats, *new])), new, True


def _spawn_fight_step(ctx, out, changed, tasks, pats):
    tasks, pats, added, read = with_spawn_fight(changed, tasks, pats, root=ctx.get("root"))
    if added:
        out["why"].append(SPAWN_FIGHT_SAY)
    elif not read:
        out["why"].append(SPAWN_FIGHT_NONE_SAY)
    return tasks, pats


def quest_code(files):
    """The hook's quest_code: content/quests/** and content/bosses/**, but not their src/test, nor bosses' src/integration."""
    return [f for f in files if f.startswith(("content/quests/", "content/bosses/"))
            and not f.startswith(("content/quests/src/test/", "content/bosses/src/test/", "content/bosses/src/integration/"))]


def with_interruption(changed, tasks, pats):
    """(tasks, pats, added): InterruptionTest and its module added when quest_code(changed) is non-empty."""
    if not quest_code(changed) or INTERRUPTION_PAT in pats and INTERRUPTION_TASK in tasks:
        return list(tasks), list(pats), False
    return list(dict.fromkeys([*tasks, INTERRUPTION_TASK])), list(dict.fromkeys([*pats, INTERRUPTION_PAT])), True


def changed_tests(present):
    """Paths in the diff that still exist -> [(gradle task, test class)] of the *Test.kt among them, in order, once each."""
    out = []
    for p in present:
        m = TEST_FILE_RX.match(p)
        if m:
            t = (":" + m.group("mod").replace("/", ":") + ":" + m.group("kind"), m.group("cls"))
            if t not in out:
                out.append(t)
    return out
NEVER_FOCUSED = ("StrictQuestReportTest",)
# 12-25 (manager, Corp's long run 51743621206: BossSafeLogoutTileTest red, never in his round): a new or changed boss spec
# reaches every test that reads all the specs, which no changed test class names. Those tests are affected_tests'
# EVERY_SPEC_TESTS (one list, read from there), all in the bosses module; the round names them, never the whole module.
BOSS_SPEC_RX = re.compile(r"content/bosses/specs/\w+\.toml$")
EVERY_SPEC_TASK = ":content:bosses:integration"
EVERY_SPEC_SAY = "ROUND-START: a boss spec changed: the tests over every boss spec added (affected_tests EVERY_SPEC_TESTS)"


def every_spec_tests():
    """affected_tests.EVERY_SPEC_TESTS, sorted: the one list (imported here, never copied)."""
    import affected_tests  # noqa: PLC0415  (only when a spec changed)
    return sorted(affected_tests.EVERY_SPEC_TESTS)


def with_every_spec(changed, tasks, pats):
    """-> (tasks, pats, added): EVERY_SPEC_TESTS and their module put after [tasks]/[pats] when a boss spec changed."""
    specs = [c for c in changed if BOSS_SPEC_RX.match(c)]
    if not specs:
        return list(tasks), list(pats), []
    new = [p for p in ("*" + c for c in every_spec_tests()) if p not in pats]
    tasks = list(tasks) + ([EVERY_SPEC_TASK] if EVERY_SPEC_TASK not in tasks else [])
    return tasks, list(pats) + new, new
TOOLING_RX = re.compile(r"(tools/|\.github/|docs/|\.claude/)|.*\.md$")
QUEST_SRC_RX = re.compile(r"content/quests/src/main/(?:kotlin|resources)/org/rsmod/content/quests/(\w+)/")
QUEST_SPEC_RX = re.compile(r"content/quests/specs/(\w+)\.toml$")
QUEST_PLAY_RX = re.compile(r"content/quests/src/integration/kotlin/(?:[\w.-]+/)*(\w+PlaythroughTest)\.kt$")
GH_TIMEOUT = 60  # one gh call; past it the call is unreadable (red), never an empty answer
STRICT_DEFAULTS = "|1||"  # warm_up=1, order_seed='', ambient_seed='' as strict-quests.yml's key job joins them


class GhError(Exception):
    pass


def selection(lines):
    """affected-tests.txt -> (tasks, classes, problems)."""
    tasks, classes, problems = [], set(), []
    for line in lines:
        p = line.split()
        if not p:
            continue
        cl = [c.split(".")[-1].lstrip("*") for i, c in enumerate(p) if i and p[i - 1] == "--tests"]
        if not cl:
            problems.append(f"{p[0]} runs whole: that is not a focused round (start it by hand with its long-run yes)")
            continue
        if p[0] not in tasks:
            tasks.append(p[0])
        classes.update(cl)
    return tasks, sorted(classes), problems


def strict_filter(changed):
    pieces = set()
    for c in changed:
        m = QUEST_SRC_RX.match(c) or QUEST_SPEC_RX.match(c)
        if m:
            pieces.add(m.group(1))
    return ",".join(sorted(pieces))


PLAY_DIR = "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough"
STRICT_ROWS = "tools/ci/strict_gate_baseline.tsv"
IMPORT_RX = re.compile(r"^import org\.rsmod\.content\.quests\.(\w+)\.", re.M)
LEFT_OUT_SAY = "ROUND-START note: strict piece {p} names no strict quest: left out"


def _root(root):
    return root or os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def strict_importers(root=None):
    """{quest package: [*PlaythroughTest class names]}: the playthroughs the strict run plays (PLAY_DIR itself, not
    spec/) that import from org.rsmod.content.quests.<package>. dttd -> DeathToTheDorgeshuunPlaythroughTest."""
    folder = os.path.join(_root(root), PLAY_DIR)
    out = {}
    for n in sorted(os.listdir(folder)) if os.path.isdir(folder) else []:
        if n.endswith("PlaythroughTest.kt"):
            with open(os.path.join(folder, n), encoding="utf-8") as f:
                for pkg in sorted(set(IMPORT_RX.findall(f.read()))):
                    if pkg != "playthrough":
                        out.setdefault(pkg.lower(), []).append(n[:-3])
    return out


def strict_rows(root=None):
    """The quest names of strict_gate_baseline.tsv (each one a quest the strict run reports)."""
    try:
        with open(os.path.join(_root(root), STRICT_ROWS), encoding="utf-8") as f:
            return [l.split("\t")[0] for l in f.read().splitlines() if l.strip() and not l.startswith("#")]
    except OSError:
        return []


def resolve_strict(flt, playthroughs, importers, rows):
    """(12-29, manager; #1696) Each strict piece that reaches no playthrough the strict run plays:
      - its package is imported by played playthroughs: those classes instead, said;
      - it names a quest that has a strict row (the piece, less SpecPlaythroughTest/PlaythroughTest, is the row's
        name): refused, a quest with a row is never left out;
      - else left out, with LEFT_OUT_SAY (and why, when it reaches only playthrough/spec/ classes).
    -> (filter, notes, refusal or None); filter "" when every piece was left out."""
    sub = [c for c in playthroughs if c.rpartition(".")[0].startswith(base_checks.STRICT_PACKAGE + ".")]
    played = [c for c in playthroughs if c not in sub]
    low = {q.lower(): q for q in rows}
    keep, notes = [], []
    for p in [x for x in flt.split(",") if x]:
        # A spec's piece is its file name (dragon_slayer_ii): class names, packages and rows have no "_" (review of
        # ff61fe4df, blocker 2). Each piece is matched without it.
        n = p.replace("_", "")
        if base_checks.reach(n, played, True):
            keep.append(n)
            if n != p:
                notes.append(f"strict piece {p} is {n} (no '_', as the class names are)")
            continue
        mapped = importers.get(n.lower(), [])
        if mapped:
            keep += mapped
            notes.append(f"strict piece {p} plays no quest by name: {', '.join(mapped)} instead (they import its package)")
            continue
        name = re.sub(r"(Spec)?PlaythroughTest$", "", n).lower()
        # A row named in full, or inside the piece (a_tail_of_two_cats -> TailOfTwoCats): play that row's quest, or refuse.
        rows_in = [low[name]] if name in low else sorted((q for k, q in low.items() if len(k) >= 6 and k in name),
                                                         key=len, reverse=True)
        if rows_in:
            q = rows_in[0]
            if base_checks.reach(q, played, True):
                keep.append(q)
                notes.append(f"strict piece {p} is the quest {q} (its strict row)")
                continue
            return "", notes, (f"strict piece {p} names {q}, which has a strict row, but no playthrough the strict"
                               f" run plays: refused (a quest with a strict row is never left out)")
        notes.append(LEFT_OUT_SAY.format(p=p) + (" (only playthrough/spec/ classes, which the strict run never plays,"
                                                  " #1696)" if base_checks.reach(n, sub, True) else ""))
    return ",".join(dict.fromkeys(keep)), notes, None


def _strict_pieces(ctx, flt):
    importers = ctx["strict_importers"] if "strict_importers" in ctx else strict_importers(ctx.get("root"))
    rows = ctx["strict_rows"] if "strict_rows" in ctx else strict_rows(ctx.get("root"))
    return resolve_strict(flt, ctx.get("playthroughs") or [], importers, rows)


QUEST_TEST_RX = re.compile(r"content/quests/src/(?:integration|test)/kotlin/(?:[\w.-]+/)*(\w+Test)\.kt$")
TESTS_ONLY_SAY = ("ROUND-START by hand: quest folder change is tests only (no quest package, no playthrough): standard"
                  " strict; the changed tests run in the focused run")


def hand_strict(changed, present, done, focused_tests=""):
    """By hand: the strict filter, or None and the reason to refuse. (12-25, manager) A quest file is ANY file under
    content/quests/, tests included: the quest packages and specs (strict_filter), plus every changed and still present
    *PlaythroughTest under content/quests/src/integration. When none of those changed:
      - nothing under content/quests/ changed: the standard strict;
      - only test classes there (route tests of a boss or area, e.g. DukeSucellusRouteTest): the standard strict, said
        (TESTS_ONLY_SAY), and each such still-present class must be in the focused dispatch (focused_tests), else refused;
      - a deleted *PlaythroughTest, or any other file there (build.gradle.kts, ...): refused (no quest can be named, and
        an unrelated green strict run must not stand in).
    -> (filter or None, [notes], [say lines])"""
    pieces = [p for p in strict_filter(changed).split(",") if p]
    pieces += sorted({m.group(1) for p in present for m in [QUEST_PLAY_RX.match(p)] if m} - set(pieces))
    if pieces:
        return ",".join(pieces), [], []
    quests = [c for c in changed if c.startswith("content/quests/")]
    say = []
    if quests:
        gone = [c for c in quests if QUEST_PLAY_RX.match(c) and c not in present]
        other = [c for c in quests if not QUEST_TEST_RX.match(c)]
        if gone or other:
            return None, [f"by hand: changed under content/quests/ and naming no quest package, spec or present"
                          f" *PlaythroughTest: {(gone + other)[0]}" + (f" and {len(gone + other) - 1} more" if len(gone + other) > 1 else "")
                          + ("" if not gone else " (a deleted playthrough)") + ": no strict filter can be read, and the"
                          " standard strict would stand in for an unrelated quest: refused"], []
        picked = {p.lstrip("*") for p in focused_tests.split(",") if p}
        tests = sorted({m.group(1) for c in quests if c in present for m in [QUEST_TEST_RX.match(c)] if m})
        missing = [t for t in tests if t not in picked]
        if missing:
            return None, [f"by hand: the quest folder change is tests only, but {missing} are not in the focused"
                          " dispatch: they would run nowhere; refused"], []
        say = [TESTS_ONLY_SAY]
    why = "only test classes under content/quests/ changed" if quests else "nothing under content/quests/ changed"
    if done(STRICT, STANDARD_STRICT + STRICT_DEFAULTS):
        return STANDARD_STRICT, [f"{why}; the standard strict already ran or runs on this tree"], say
    return STANDARD_STRICT, [f"{why}: the standard strict ({STANDARD_STRICT}), so short_release rule 3 has a strict run"
                             " on this sha"], say


def decide(ctx):
    """ctx: trusted (ok, why), branches [names whose tip is the sha], changed [paths vs main], mode, lines, quest_classes
    [qualified], playthroughs [qualified *PlaythroughTest], existing [{workflow, status, conclusion, what}].
    by_hand (exactly True: --by-hand from the laptop at the R push; the trust check is skipped, nothing else).
    -> {"action": dispatch|nothing|refuse, "why": [...], "ref", "focused": {module, tests}|None, "strict": filter|None,
        "ticket": True when by hand and something is dispatched (ticket-checks.yml on the same ref)}"""
    out = {"action": "refuse", "why": [], "ref": None, "focused": None, "strict": None, "ticket": False}
    by_hand = ctx.get("by_hand") is True
    if by_hand:
        out["why"].append("by hand (at the R push): the SHIP-trust check is skipped, and only that")
    else:
        ok, why = ctx.get("trusted") or (False, "no read back")
        if not ok:
            out["why"].append(f"the SHIP status is not trusted: {why}")
            return out
    names = list(ctx.get("branches") or [])
    # The prefix exactly at the start of the name, and a name after it ("xitem/a" or "item/" alone is no item branch).
    items = [b for b in names if b.startswith("item/") and len(b) > len("item/")]
    if not items and by_hand:
        out["why"].append(f"by hand: the sha must be the tip of exactly one pushed item/ branch (its R, pushed and read"
                          f" back); it is the tip of none (branches that point at it: {names})")
        return out
    if not items:
        # 12-24 (manager): a tools release records a SHIP on the item commit AND on its release commit R; the item
        # commit is then the tip of no item/ branch (R is). That is no error: nothing to start, green. (It sits after
        # the trust check on purpose: an untrusted status is red whatever the branches.)
        out["action"] = "nothing"
        # Only a READ answer gets here (an unreadable one raised GhError: red). A late answer, still empty, can't be told
        # from none, nor can a branch that moved on or was deleted: the note says what was seen, at read time.
        at = (ctx.get("sha") or "this sha")[:9]
        if not names:
            seen = f"no branch points at {at}"
        else:
            seen = f"no item/ branch points at {at}; the branches that do: {names}"
            look = [b for b in names if "item/" in b and b not in items]
            if look:
                seen += f" ({look}: not item/ branches, the name does not start with item/<name>)"
        out["why"].append("0 item/ branches hold this sha at read time (a late answer, a branch that moved on or was"
                          f" deleted can't be told from none): nothing to start; {seen}")
        return out
    if len(items) != 1:
        out["why"].append(f"the sha must be the tip of exactly one item/ branch, it is of {items or 'none'}")
        return out
    out["ref"] = items[0]
    changed = ctx.get("changed") or []
    if not changed:
        out["why"].append("no change against main: nothing to test")
        return out
    if all(TOOLING_RX.match(c) for c in changed):
        out["action"] = "nothing"
        out["why"].append("a tooling-only change: it takes the long path, which starts only with the owner's yes")
        return out
    mode = ctx.get("mode")
    if mode == "full" and by_hand:
        return _full_by_hand(ctx, out, changed)
    if mode == "full":
        out["why"].append("affected_tests says mode=full: never a full run from here")
        return out
    if mode == "none":
        out["action"] = "nothing"
        out["why"].append("affected_tests says mode=none: no in-game test to run")
        return out
    if mode != "affected":
        out["why"].append(f"affected_tests gave no mode ({mode!r})")
        return out
    tasks, classes, problems = selection(ctx.get("lines") or [])
    dropped = [c for c in classes if c in NEVER_FOCUSED]
    classes = [c for c in classes if c not in NEVER_FOCUSED]
    if dropped:
        out["why"].append(f"left out of the focused list (never in a focused run): {dropped}")
    if problems:
        out["why"] += problems
        return out
    if not classes or not tasks:
        out["why"].append("the selection is empty: nothing would be counted")
        return out
    tasks, pats, added = with_interruption(changed, tasks, ["*" + c for c in classes])
    if added:
        out["why"].append(INTERRUPTION_SAY)
    tasks, pats, added = with_strict_walk(changed, tasks, pats, root=ctx.get("root"))
    if added:
        out["why"].append(STRICT_WALK_SAY if added != [STRICT_WALK_PAT] else STRICT_WALK_STAR_SAY)
    tasks, pats = _spawn_fight_step(ctx, out, changed, tasks, pats)
    tasks, pats, added = with_every_spec(changed, tasks, pats)
    if added:
        out["say"] = [EVERY_SPEC_SAY]
        out["why"].append(f"a boss spec changed: + {len(added)} test(s) over every boss spec: {', '.join(added)}")
    tests = ",".join(pats)
    module = " ".join(tasks)
    existing = ctx.get("existing") or []

    def done(wf, what):
        return [r for r in existing if r["workflow"] == wf and r.get("what") == what and r.get("conclusion") != "cancelled"]

    bad = base_checks.scope_problems(module, tests, ctx.get("quest_classes") or [])
    if by_hand:
        flt, notes, say = hand_strict(changed, ctx.get("present") or [], done, tests)
        if flt is None:
            out["why"] += notes
            return out
        if say:
            out["say"] = out.get("say", []) + say
    else:
        flt, notes = strict_filter(changed), []
    if flt and flt != STANDARD_STRICT:
        flt, more, refusal = _strict_pieces(ctx, flt)
        if refusal:
            bad.append(f"strict: {refusal}")
        notes = notes + more
        if any(m.startswith("ROUND-START note") for m in more):
            out["say"] = out.get("say", []) + [m for m in more if m.startswith("ROUND-START note")]
        if not flt and not refusal:
            if by_hand:
                flt = STANDARD_STRICT
                notes.append(f"every strict piece was left out: the standard strict ({STANDARD_STRICT})")
            else:
                flt = None
    if flt and flt != STANDARD_STRICT:
        bad += [f"strict: {x}" for x in base_checks.scope_problems("", flt, ctx.get("playthroughs") or [], strict=True)]
    if bad:
        out["why"] += bad
        return out
    out["why"] += notes

    if done(FOCUSED, f"{module}|{tests}"):
        out["why"].append(f"focused already ran or runs with this selection on this tree: {[r.get('id') for r in done(FOCUSED, f'{module}|{tests}')]}")
    else:
        out["focused"] = {"module": module, "tests": tests}
    if flt:
        if done(STRICT, flt + STRICT_DEFAULTS):
            if flt != STANDARD_STRICT or not by_hand:
                out["why"].append("strict already ran or runs with this filter on this tree")
        else:
            out["strict"] = flt
    else:
        out["why"].append("no quest file changed: no strict run")
    out["action"] = "dispatch" if out["focused"] or out["strict"] else "nothing"
    out["ticket"] = by_hand and out["action"] == "dispatch"
    return out


def _full_by_hand(ctx, out, changed):
    """By hand, mode=full: the changed tests (or the standard set), strict and ticket-checks; never twice, never cut."""
    existing = ctx.get("existing") or []

    def done(wf, what):
        return [r for r in existing if r["workflow"] == wf and r.get("what") == what and r.get("conclusion") != "cancelled"]

    out["say"] = [FULL_SAY]
    picks = [(t, c) for t, c in changed_tests(ctx.get("present") or []) if c not in NEVER_FOCUSED]
    if picks:
        tasks = list(dict.fromkeys(t for t, _ in picks))
        pats = list(dict.fromkeys("*" + c for _, c in picks))
        out["why"].append(f"mode=full by hand: focused = the release's {len(pats)} changed or new test class(es) in"
                          f" {len(tasks)} module(s)")
    else:
        try:
            tasks, pats = tools_only.standard_set()
        except tools_only.ListError as e:
            out["why"].append(f"mode=full by hand, no changed test class, and the standard set can't be read: {e}")
            return out
        out["why"].append("mode=full by hand: no changed test class: the standard set (never an empty dispatch)")
    tasks, pats, added = with_interruption(changed, tasks, pats)
    if added:
        out["why"].append(INTERRUPTION_SAY)
    tasks, pats, added = with_strict_walk(changed, tasks, pats, root=ctx.get("root"))
    if added:
        out["why"].append(STRICT_WALK_SAY if added != [STRICT_WALK_PAT] else STRICT_WALK_STAR_SAY)
    tasks, pats = _spawn_fight_step(ctx, out, changed, tasks, pats)
    tasks, pats, added = with_every_spec(changed, tasks, pats)
    if added:
        out["say"].append(EVERY_SPEC_SAY)
        out["why"].append(f"a boss spec changed: + {len(added)} test(s) over every boss spec: {', '.join(added)}")
    module, tests = " ".join(tasks), ",".join(pats)
    flt, notes, say = hand_strict(changed, ctx.get("present") or [], done, tests)
    if flt is None:
        out["why"] += notes
        return out
    out["say"] += say
    if flt != STANDARD_STRICT:
        flt, more, refusal = _strict_pieces(ctx, flt)
        if refusal:
            out["why"] += notes + more + [f"strict: {refusal}"]
            return out
        notes = notes + more
        out["say"] += [m for m in more if m.startswith("ROUND-START note")]
        if not flt:
            flt = STANDARD_STRICT
            notes.append(f"every strict piece was left out: the standard strict ({STANDARD_STRICT})")
    if flt != STANDARD_STRICT:
        bad = base_checks.scope_problems("", flt, ctx.get("playthroughs") or [], strict=True)
        if bad:
            out["why"] += [f"strict: {x}" for x in bad]
            return out
    out["why"] += notes
    size = len(module) + len(tests) + len(flt)
    if size > DISPATCH_MAX:
        out["why"].append(f"the round's inputs are {size} characters, over DISPATCH_MAX {DISPATCH_MAX}: not dispatched"
                          " and not cut; split the changed tests into shards by hand")
        return out
    if done(FOCUSED, f"{module}|{tests}"):
        out["why"].append("focused already ran or runs with these changed tests on this tree")
    else:
        out["focused"] = {"module": module, "tests": tests}
    if done(STRICT, flt + STRICT_DEFAULTS):
        if flt != STANDARD_STRICT:
            out["why"].append("strict already ran or runs with this filter on this tree")
    else:
        out["strict"] = flt
    out["action"] = "dispatch" if out["focused"] or out["strict"] else "nothing"
    out["ticket"] = out["action"] == "dispatch"
    return out


# ---- GitHub and the checkout ----------------------------------------------------------------------

class Gh:
    def __init__(self, repo=REPO):
        self.repo = repo

    def _run(self, *args):
        try:
            p = subprocess.run(["gh", *args], capture_output=True, text=True, encoding="utf-8", errors="replace",
                               timeout=GH_TIMEOUT)
        except subprocess.TimeoutExpired:
            raise GhError(f"gh {' '.join(args[:3])}: no answer in {GH_TIMEOUT} s") from None
        if p.returncode:
            raise GhError(f"gh {' '.join(args[:3])}: {(p.stderr or p.stdout).strip()[:300]}")
        return p.stdout

    def api(self, path):
        return json.loads(self._run("api", path) or "null")

    def branches(self, sha):
        """The branch names whose tip is the sha. GhError unless GitHub answered with a list of branches: an error body
        (rate limit, {"message": ...}), non-JSON or no answer is never read as "no branch" (12-24)."""
        try:
            got = self.api(f"repos/{self.repo}/commits/{sha}/branches-where-head")
        except ValueError as e:
            raise GhError(f"branches-where-head: not JSON: {e}") from None
        if not isinstance(got, list) or not all(isinstance(b, dict) and isinstance(b.get("name"), str) for b in got):
            raise GhError(f"branches-where-head: not a list of branches: {str(got)[:120]}")
        return [b["name"] for b in got]

    def tree(self, sha):
        return self.api(f"repos/{self.repo}/commits/{sha}")["commit"]["tree"]["sha"]

    def runs_on_tree(self, workflow, tree, sha=None, pages=5):
        """Runs whose commit has this tree: the sha's own (however old), then the newest pages*100 of the workflow."""
        base = f"repos/{self.repo}/actions/workflows/{workflow}/runs?per_page=100"
        got = self.api(f"{base}&head_sha={sha}")["workflow_runs"] if sha else []
        for n in range(1, pages + 1):
            page = self.api(f"{base}&page={n}")["workflow_runs"]
            got += page
            if len(page) < 100:
                break
        seen, out = set(), []
        for r in got:
            if r["id"] not in seen and (r.get("head_commit") or {}).get("tree_id") == tree:
                seen.add(r["id"])
                out.append({"id": r["id"], "workflow": workflow, "status": r["status"], "conclusion": r["conclusion"]})
        return out

    def what(self, run_id):
        """The key job's WHAT (its inputs joined), from the step's env in the job log, read as the laptop hook's run_units
        reads it; None when it can't be read (no key job, no line, or two different lines)."""
        jobs = self.api(f"repos/{self.repo}/actions/runs/{run_id}/jobs?per_page=100")["jobs"]
        keys = [j["id"] for j in jobs if j["name"] == "key"]
        if len(keys) != 1:
            return None
        try:
            log = gh_logs.job_log(self.repo, keys[0])
        except gh_logs.GhLogError as e:
            raise GhError(str(e)) from None
        lines = set(re.findall(r"^\S+ +WHAT: (.*?)\r?$", log, re.M))
        return lines.pop().strip() if len(lines) == 1 else None

    def dispatch(self, workflow, ref, fields):
        args = ["workflow", "run", workflow, "-R", self.repo, "--ref", ref]
        for k, v in fields.items():
            args += ["-f", f"{k}={v}"]
        self._run(*args)


def head_of(root, run=subprocess.run):
    return run(["git", "-C", root, "rev-parse", "HEAD"], capture_output=True, text=True, check=True).stdout.strip()


def dirty_of(root, run=subprocess.run):
    """Tracked files changed in the checkout (staged or not); untracked ones are not read by any fact."""
    out = run(["git", "-C", root, "status", "--porcelain", "--untracked-files=no"], capture_output=True, text=True,
              check=True).stdout
    return [x[3:] for x in out.splitlines() if x.strip()]


def checkout_facts(root, run=subprocess.run):
    """In the checkout of the sha: (changed paths vs origin/main, mode, affected-tests lines, quest classes, playthroughs).
    affected_tests is main's copy (this file's folder), run with the checkout as its working tree."""
    here = os.path.dirname(os.path.abspath(__file__))
    changed = run(["git", "-C", root, "diff", "--name-only", "origin/main...HEAD"], capture_output=True, text=True,
                  check=True).stdout.split()
    r = run([sys.executable, "-I", os.path.join(here, "affected_tests.py"), "origin/main"], cwd=root, capture_output=True,
            text=True)
    m = re.search(r"\bmode=(full|affected|none)\b", r.stdout)
    mode = m.group(1) if m and r.returncode == 0 else None
    lines = []
    path = os.path.join(root, ".data", "ci", "affected-tests.txt")
    if mode == "affected" and os.path.isfile(path):
        lines = open(path, encoding="utf-8").read().splitlines()
    cwd = os.getcwd()
    try:
        os.chdir(root)
        quest = base_checks.quest_classes()
    finally:
        os.chdir(cwd)
    # The changed paths that still exist at the sha (a deleted test is no test to run).
    present = run(["git", "-C", root, "diff", "--name-only", "--no-renames", "--diff-filter=d", "origin/main...HEAD"],
                  capture_output=True, text=True, check=True).stdout.split()
    return changed, mode, lines, quest, [c for c in quest if c.endswith("PlaythroughTest")], present


def start(sha, gh, facts, dry_run=False, wait=60, sleep=time.sleep, out=print, by_hand=False, root=None):
    """root: the reviewed commit's checkout; the StrictWalk and spawn-fight class names are read from there."""
    try:
        trusted = None if by_hand else ship_status.judge(gh.statuses(sha), gh.owner())
        branches = gh.branches(sha)
        tree = gh.tree(sha)
        existing = []
        for wf in (FOCUSED, STRICT):
            for r in gh.runs_on_tree(wf, tree, sha):
                r["what"] = gh.what(r["id"])
                existing.append(r)
    except (GhError, ship_status.GhError, KeyError, TypeError, ValueError) as e:
        out(f"ROUND-START refuse {sha[:9]}: GitHub could not be read: {e}")
        return 1
    unread = [r["id"] for r in existing if r["what"] is None]
    if unread:
        out(f"ROUND-START refuse {sha[:9]}: runs on this tree whose inputs can't be read {unread}: can't rule out a repeat")
        return 1
    changed, mode, lines, quest, plays = facts[:5]
    present = facts[5] if len(facts) > 5 else []
    d = decide({"sha": sha, "trusted": trusted, "branches": branches, "changed": changed, "mode": mode, "lines": lines,
                "quest_classes": quest, "playthroughs": plays, "existing": existing, "by_hand": by_hand is True,
                "root": root,
                "present": present})
    for s in d.get("say", []):
        out(s)
    for w in d["why"]:
        out(f"ROUND-START note: {w}")
    if d["action"] != "dispatch":
        out(f"ROUND-START {'nothing to start' if d['action'] == 'nothing' else d['action']} {sha[:9]}")
        return 1 if d["action"] == "refuse" else 0
    plan = []
    if d["focused"]:
        plan.append((FOCUSED, d["focused"]))
    if d["strict"]:
        plan.append((STRICT, {"filter": d["strict"]}))
    older_tickets = set()
    if d.get("ticket"):
        plan.append((TICKET, {}))
    if d.get("ticket") and not dry_run:
        # Review S3 (12-25): an older ticket-checks run on the tree must not be taken for the one dispatched now.
        try:
            older_tickets = {r["id"] for r in gh.runs_on_tree(TICKET, tree, sha)}
        except (GhError, KeyError, TypeError, ValueError) as e:
            out(f"ROUND-START refuse {sha[:9]}: the ticket-checks runs on this tree could not be read: {e}")
            return 1
    for wf, fields in plan:
        out(f"ROUND-START {'would dispatch' if dry_run else 'dispatch'} {wf} on {d['ref']} {sha[:9]}: {fields}")
        if not dry_run:
            try:
                gh.dispatch(wf, d["ref"], fields)
            except GhError as e:
                out(f"ROUND-START red: the dispatch of {wf} failed: {e}")
                return 1
    if dry_run:
        return 0
    # Wait until GitHub lists them, so a second trigger (queued behind this one) sees them and starts nothing.
    before = {r["id"] for r in existing} | older_tickets
    for _ in range(max(1, wait // 5)):
        try:
            seen = {wf for wf, _ in plan if {x["id"] for x in gh.runs_on_tree(wf, tree, sha)} - before}
        except GhError:
            seen = set()
        if seen == {wf for wf, _ in plan}:
            out(f"ROUND-START listed {sorted(seen)}")
            return 0
        sleep(5)
    out("ROUND-START red: the dispatched runs are not listed yet; a second trigger could repeat them")
    return 1


class FullGh(Gh, ship_status.Gh):
    def __init__(self, repo=REPO):
        Gh.__init__(self, repo)


def main(argv):
    if not argv or not re.fullmatch(r"[0-9a-f]{40}", argv[0]):
        print(__doc__)
        return 2
    root = os.environ.get("ROUND_CHECKOUT", ".")
    by_hand = "--by-hand" in argv
    if by_hand and os.environ.get("GITHUB_ACTIONS") == "true":
        # Review S4: --by-hand skips the SHIP-trust check; it is for the laptop at the R push, never a workflow.
        print("ROUND-START refuse: --by-hand is for the laptop at the R push; it never runs on GitHub Actions")
        return 1
    # Review B1: every fact below is read from the checkout, so the checkout must BE the sha (in the workflow it is by
    # construction; by hand it is not).
    try:
        head = head_of(root)
    except (subprocess.CalledProcessError, OSError) as e:
        print(f"ROUND-START refuse: the checkout can't be read: {e}")
        return 1
    if head != argv[0]:
        print(f"ROUND-START refuse: the checkout {root} is at {head[:12] or '?'}, not {argv[0][:12]}: its changed paths,"
              " picks and strict filter would come from another tree")
        return 1
    if by_hand:
        # Review N2: by hand, tracked files edited in the checkout would change the picks without being in the sha.
        try:
            dirty = dirty_of(root)
        except (subprocess.CalledProcessError, OSError) as e:
            print(f"ROUND-START refuse: the checkout can't be read: {e}")
            return 1
        if dirty:
            print(f"ROUND-START refuse: the checkout {root} has {len(dirty)} changed tracked file(s) (e.g. {dirty[0]}):"
                  " the picks would not be the sha's")
            return 1
    try:
        facts = checkout_facts(root)
    except (subprocess.CalledProcessError, OSError) as e:
        print(f"ROUND-START refuse: the checkout can't be read: {e}")
        return 1
    if by_hand:
        print("ROUND-START by hand: the repo variable ROUND_START is not read; the SHIP-trust check is skipped")
        live = True
    else:
        live = switch_on(os.environ.get(SWITCH_ENV))
    if not live:
        print(f"ROUND-START switch off: repo variable ROUND_START is {os.environ.get(SWITCH_ENV)!r}, not 'on': "
              "a dry run, it only prints what it would dispatch")
    return start(argv[0], FullGh(), facts, dry_run="--dry-run" in argv or not live, by_hand=by_hand, root=root)


# The off switch (12-23 release 2 review): nothing is dispatched unless the repo variable ROUND_START is exactly "on"
# (round-start.yml passes it as ROUND_START_SWITCH). Unset, empty, "ON", "On", " on", "yes", "true": all off. One exact
# spelling, so a typo can only ever leave it off.
SWITCH_ENV = "ROUND_START_SWITCH"


def switch_on(value):
    return value == "on"


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
