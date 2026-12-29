#!/usr/bin/env python3
"""Must-pass and must-fail cases for a release that runs only the tests it touches: the choice (affected_tests.py, uses.py), the
plan and its daily rule (release_plan.py, daily.py), the failure report, part tests, every class once, and the judge of a
picked set (base_checks.py picked, full_runner.py --only). No network, no game cache."""
import contextlib
import datetime
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import affected_tests as at  # noqa: E402
import base_checks as bc  # noqa: E402
import compiled  # noqa: E402
import daily  # noqa: E402
import failures  # noqa: E402
import parts  # noqa: E402
import local_check  # noqa: E402
import part_tests  # noqa: E402
import ran_once  # noqa: E402
import release_plan  # noqa: E402
import uses  # noqa: E402

T = " {\n    @Test\n    fun works() {}\n}\n"
Q, PT, QT = at.QUESTS_MAIN, "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/", "org.rsmod.content.quests.playthrough."
PICK = "content/skills/pick/src/"
REPO = {  # a small made-up game
    "api/shops/src/main/kotlin/org/rsmod/api/shops/Shops.kt": "package org.rsmod.api.shops\nclass Shops\n",
    "api/shops/src/main/kotlin/org/rsmod/api/shops/Lonely.kt": "package org.rsmod.api.shops\nclass Lonely\n",
    "api/testing/src/main/kotlin/Harness.kt": "package org.rsmod.api.testing\nclass Harness\n",
    "api/db/schema.sql": "select 1\n",
    PICK + "main/kotlin/Pick.kt": "package org.rsmod.content.skills.pick\nimport org.rsmod.api.shops.Shops\nclass Pick\n",
    PICK + "main/kotlin/Deep.kt": "package org.rsmod.content.skills.pick.deep\nimport org.rsmod.content.skills.pick.Pick\nclass Deep\n",
    PICK + "main/resources/rows.toml": "[[row]]\nobj = \"iron_pick\"\ntile = 1\n\n[[row]]\nobj = \"gold_pick\"\ntile = 1\n",
    PICK + "integration/kotlin/PickTest.kt": "package org.rsmod.content.skills.pick\nval pick = Pick()\nclass PickTest" + T,
    "content/other/far/src/integration/kotlin/FarTest.kt": "package org.rsmod.content.other.far\nimport org.rsmod.content.skills.pick.deep.Deep\nclass FarTest" + T,
    Q + "golem/Golem.kt": "package org.rsmod.content.quests.golem\nclass Golem\n",
    Q + "troll/Troll.kt": "package org.rsmod.content.quests.troll\nval item = \"iron_pick\"\nclass Troll\n",
    "content/quests/src/main/resources/org/rsmod/content/quests/golem/talk.dialogue": "hello\n",
    "content/quests/specs/golem_quest.toml": "key = \"golem_quest\"\n",
    Q + "golem/GolemSpec.kt": "package org.rsmod.content.quests.golem\nval spec = \"golem_quest\"\n",
    PT + "GolemPlaythroughTest.kt": "package org.rsmod.content.quests.playthrough\nimport org.rsmod.content.quests.golem.Golem\nclass GolemPlaythroughTest" + T,
    PT + "TrollPlaythroughTest.kt": "package org.rsmod.content.quests.playthrough\nimport org.rsmod.content.quests.troll.Troll\nclass TrollPlaythroughTest" + T,
    PT + "Helper.kt": "package org.rsmod.content.quests.playthrough\nfun walk() = 1\n",
    PT + "WalkTest.kt": "package org.rsmod.content.quests.playthrough\nclass WalkTest {\n    @Test\n    fun a() { walk() }\n}\n",
    PT + "QuietTest.kt": "package org.rsmod.content.quests.playthrough\n// they walk() here\n/* walk /* walk */ walk */\nclass QuietTest" + T,
    PT + "UrlTest.kt": "package org.rsmod.content.quests.playthrough\nclass UrlTest {\n    @Test\n    fun a() { open(\"http://x/${walk()}\") }\n}\n",
    "content/quests/src/integration/resources/menu/one.txt": "x\n",
    PT + "MenuTest.kt": "package org.rsmod.content.quests.playthrough\nval all = \"menu/$name.txt\"\nclass MenuTest" + T,
    "README.md": "words\n", "tools/x.py": "pass\n",
}
ALWAYS = {"QuestJournalCoverageTest"}


def git(d, *a):
    return subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "-c", "core.autocrlf=false", *a],
                          cwd=d, check=True, capture_output=True, text=True).stdout


def put(d, path, text):
    os.makedirs(os.path.dirname(os.path.join(d, path)) or d, exist_ok=True)
    with open(os.path.join(d, path), "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


class Game:
    """The made-up game in a repository of its own; choose() runs the real affected_tests.py on a change to it."""

    def __init__(self, d):
        self.d = d
        for p, t in REPO.items():
            put(d, p, t)
        git(d, "init", "-q", "-b", "base")
        git(d, "add", "-A")
        git(d, "commit", "-q", "-m", "base")

    def choose(self, changes, must=None, patch=""):
        """changes: {path: new text, None = deleted} or [paths to add a line to] -> (first line, {class: rule}, all lines).
        patch: Python run after the import (e.g. a stand-in tools_only list)."""
        git(self.d, "checkout", "-q", "-f", "-B", "work", "base")
        if not isinstance(changes, dict):
            changes = {p: REPO[p] + "// changed\n" for p in changes}
        for p, t in changes.items():
            if t is None:
                os.remove(os.path.join(self.d, p))
            else:
                put(self.d, p, t)
        git(self.d, "add", "-A", "--", *changes)
        git(self.d, "commit", "-q", "-m", "change")
        script = ("import sys; sys.path.insert(0, sys.argv[1]); import affected_tests as at; at.must_picks = lambda: " + repr(must or [])
                  + "\n" + patch + "\nsys.exit(at.main(['base']))")
        r = subprocess.run([sys.executable, "-I", "-c", script, HERE], cwd=self.d, capture_output=True, text=True)
        if r.returncode:
            raise RuntimeError(r.stderr)
        with open(os.path.join(self.d, ".data/ci/selection.tsv"), encoding="utf-8") as f:
            rows = {x.split("\t")[1].split(".")[-1]: x.rstrip("\n").split("\t")[2] for x in list(f)[1:]}
        return r.stdout.splitlines()[0], rows, r.stdout


def choices(g):
    def got(changes, mode, classes=None, must=None):
        first, rows, _ = g.choose(changes, must)
        return first.startswith("mode=" + mode) and (classes is None or set(rows) == set(classes))
    toml = PICK + "main/resources/rows.toml"
    yield "choice: a file of a module runs that module, and what uses it in two steps", got([PICK + "main/kotlin/Pick.kt"], "affected", ["PickTest", "FarTest"])
    yield "choice: a shared api file reaches the tests behind what uses it", got(["api/shops/src/main/kotlin/org/rsmod/api/shops/Shops.kt"], "affected", ["PickTest"])
    yield "choice: an api file that leads to no test runs everything", got(["api/shops/src/main/kotlin/org/rsmod/api/shops/Lonely.kt"], "full (1 changed file(s) lead to no test")
    yield "choice: one unknown file among known ones runs everything", got([PICK + "main/kotlin/Pick.kt", "api/db/schema.sql"], "full (1 changed file(s) lead to no test")
    yield "choice: a new kind of file runs everything", got({"content/skills/pick/odd.bin": "x"}, "full (1 changed")
    yield "choice: core code runs everything", got(["api/testing/src/main/kotlin/Harness.kt"], "full (1 core file(s)")
    yield "choice: a quest's code and its dialogue run that quest only", all(got([p], "affected", ["GolemPlaythroughTest"]) for p in (
        Q + "golem/Golem.kt", "content/quests/src/main/resources/org/rsmod/content/quests/golem/talk.dialogue"))
    hint = "REQUIRED in a focused run on this commit before its release run: *InterruptionTest*"
    yield "choice: changed quest code names the test its focused run needs, other changes don't", [hint in g.choose(p)[2] for p in (
        [Q + "golem/Golem.kt"], [PICK + "main/kotlin/Pick.kt"], [PT + "WalkTest.kt"])] == [True, False, False]
    whint = "REQUIRED in a focused run on this commit before its release run: the StrictWalk classes"
    agility = "content/skills/agility/src/main/resources/org/rsmod/content/skills/agility/agility.tsv"
    yield "choice: a changed walking route (agility.tsv, r60's red 52301713479) names the StrictWalk classes, quest code doesn't", [
        whint in g.choose(p)[2] for p in ({agility: "row\n"}, [Q + "golem/Golem.kt"], [PICK + "main/kotlin/Pick.kt"])] == [True, False, False]
    yield "choice: a quest's spec runs that quest", got(["content/quests/specs/golem_quest.toml"], "affected", ["GolemPlaythroughTest"])
    yield "choice: a changed row runs its module and the quest that names it", got({toml: REPO[toml].replace('"iron_pick"\ntile = 1', '"iron_pick"\ntile = 2')}, "affected", ["PickTest", "TrollPlaythroughTest"])
    yield "choice: another row of that file leaves the quest alone", got({toml: REPO[toml].replace('"gold_pick"\ntile = 1', '"gold_pick"\ntile = 2')}, "affected", ["PickTest"])
    first, rows, _ = g.choose([PT + "Helper.kt"])
    yield "choice: a test helper runs the tests of its package that use it, also from inside a string", first.startswith("mode=affected") and {"WalkTest", "UrlTest"} <= set(rows)
    yield "choice: a test that only speaks of it in a comment is left alone", set(rows) == {"WalkTest", "UrlTest"}
    yield "choice: a test runs itself", got([PT + "WalkTest.kt"], "affected", ["WalkTest"])
    yield "choice: a test's own input file runs that test", got(["content/quests/src/integration/resources/menu/one.txt"], "affected", ["MenuTest"])
    yield "choice: documents alone need no tests", got(["README.md"], "none", [])
    yield "choice: a tool alone is no reason to run everything or nothing", got(["tools/x.py"], "affected", [])
    must = [(Q + "golem/", QT + "TrollPlaythroughTest", "daily run 1: the troll stood still")]
    yield "choice: a test the daily run had caught is picked from then on", got([Q + "golem/Golem.kt"], "affected", ["GolemPlaythroughTest", "TrollPlaythroughTest"], must)
    many = {PT + f"N{i}Test.kt": f"package org.rsmod.content.quests.playthrough\nclass N{i}Test {{\n    @Test\n    fun a() {{ run() }}\n}}\n" for i in range(41)}
    runner = {PT + "Runner.kt": "package org.rsmod.content.quests.playthrough\nimport org.rsmod.content.skills.pick.Pick\nfun run() = 1\n"}
    git(g.d, "checkout", "-q", "-f", "base")
    for p, t in {**many, **runner}.items():
        put(g.d, p, t)
    git(g.d, "add", "-A", "--", *many, *runner)
    git(g.d, "commit", "-q", "-m", "many tests share a helper")
    first, rows, text = g.choose([PICK + "main/kotlin/Pick.kt"])
    yield "choice: a helper many tests share is not followed, and the report says so with the number", (
        first.startswith("mode=affected") and "N1Test" not in rows and "not followed: Runner.kt, shared by 41 test files" in text)
    first, rows, _ = g.choose({PT + "Runner.kt": runner[PT + "Runner.kt"] + "// changed\n"})
    yield "choice: when that helper itself changed, all of them are picked", first.startswith("mode=affected") and sum(c.startswith("N") for c in rows) == 41


QUESTS_TASK = ":content:quests:integration"
PICK_TASK = ":content:skills:pick:integration"
# A stand-in list (the real one is tools_only_paths.txt): tools/ allowed, tools/ci/keep.py and .github/full/ kept full.
FAKE_LIST = ("at.tools_only.classify = lambda ps: (('tools', []) if ps and all(p.startswith(('tools/', '.github/')) and p != 'tools/ci/keep.py'"
             " and not p.startswith('.github/full/') for p in ps) else ('full', [(p, 'x') for p in ps]))\n"
             "at.tools_only.list_blob = lambda: 'b10b'\n")


def standard(modules, patterns):
    return FAKE_LIST + f"at.tools_only.standard_set = lambda: ({modules!r}, {patterns!r})\n"


def tools_only_cases(g):
    """#1531: a tools-only change runs the standard set (the entry round's tests), each name as the test classes it
    declares; anything else runs as before; a set that is not all found runs everything."""
    two = {PT + "DiaryTest.kt": "package org.rsmod.content.quests.playthrough\nclass DiaryTest" + T + "class Diary2Test" + T}
    git(g.d, "checkout", "-q", "-f", "base")
    for p, t in two.items():
        put(g.d, p, t)
    git(g.d, "add", "-A", "--", *two)
    git(g.d, "commit", "-q", "-m", "a test file that declares two test classes")
    std = standard([QUESTS_TASK, PICK_TASK], ["*WalkTest", "*Diary2Test", "*PickTest"])
    first, rows, text = g.choose(["tools/x.py"], patch=std)
    yield "tools-only: a tools change runs the standard set, each name as the class it declares, in its own module", (
        first == "mode=affected (tools-only: standard set, 1 path(s), list b10b)" and rows == dict.fromkeys(("WalkTest", "Diary2Test", "PickTest"), at.STANDARD)
        and "tools-only: tools/x.py" in text)
    picks = open(os.path.join(g.d, at.OUT), encoding="utf-8").read().splitlines()
    yield f"tools-only: ... one Gradle line per module, real class names {picks}", picks == [
        f"{QUESTS_TASK} --tests {QT}Diary2Test --tests {QT}WalkTest",
        f"{PICK_TASK} --tests org.rsmod.content.skills.pick.PickTest"]
    yield "tools-only: ... a second class of one file is found by its declaration, not the file name", "Diary2Test" in rows and "DiaryTest" not in rows
    new = {"tools/ci/new_tool.py": "pass\n", ".github/workflows/x.yml": "on: push\n"}
    yield "tools-only: new files and a deleted one under tools/ and .github/ too (the list said tools)", (
        g.choose({**new, "tools/x.py": None}, patch=std)[0].startswith("mode=affected (tools-only: standard set, 3 path(s)"))
    yield "tools-only: a path the real list has no row for (tools/x.py) answers as today", not g.choose(["tools/x.py"])[0].startswith("mode=affected (tools-only")
    for changes, why in ((["tools/x.py", PICK + "main/kotlin/Pick.kt"], "a mixed change (a tool and game code)"),
                         ([PICK + "main/kotlin/Pick.kt"], "game code alone"),
                         ({"tools/ci/keep.py": "pass\n"}, "a tool on a full row"),
                         ({"tools/x.py": "pass\n# x\n", ".github/full/a.yml": "x\n"}, "a tool beside a path in a full folder"),
                         ({".github/workflows/x.yml": "on: push\n", "tools/ci/keep.py": "pass\n"}, "an allowed path first, a full row after it"),
                         (["api/testing/src/main/kotlin/Harness.kt"], "core code"),
                         (["README.md"], "documents")):
        a, b = g.choose(changes, patch=std), g.choose(changes)
        yield f"tools-only: {why} answers exactly as without the tools rule", a[0] == b[0] and a[1] == b[1] and not a[0].startswith("mode=affected (tools-only")
    for pats, mods, why in ((["*WalkTest", "*NoSuchTest"], [QUESTS_TASK], "a name no class declares"),
                            (["*WalkTest"], [QUESTS_TASK, PICK_TASK], "a module none of the names is in"),
                            (["*PickTest"], [QUESTS_TASK], "a name only another module declares"),
                            (["*Walk*"], [QUESTS_TASK], "a wildcard inside a name"),
                            (["*WalkTest", "*PickTest"], [QUESTS_TASK], "a name of a module outside the set, beside a good one"),
                            ([], [QUESTS_TASK], "no names"),
                            (["*WalkTest"], [], "no modules"),
                            ([], [], "an empty set")):
        first = g.choose(["tools/x.py"], patch=standard(mods, pats))[0]
        yield f"tools-only: {why} runs everything", first.startswith("mode=full (tools-only, but the standard set is not all found")
    broken = FAKE_LIST + "def _bad():\n    raise at.tools_only.ListError('line 3: no tab')\nat.tools_only.standard_set = _bad\n"
    try:
        first = g.choose(["tools/x.py"], patch=broken)[0]
    except RuntimeError as e:  # affected_tests crashed: a red case, not a crash of this file
        first = f"crashed: {str(e)[-200:]}"
    yield f"tools-only: an unreadable standard set runs everything ({first[:120]})", first == (
        "mode=full (tools-only, but the standard set is not all found: standard_set.txt: line 3: no tab)")
    # The real list (tools_only_paths.tsv) through the real classify(), the made-up game's set: a tools row runs the set,
    # each full row answers as if the tools rule were not there.
    import tools_only
    rows = tools_only.read_rows()
    game_set = f"at.tools_only.standard_set = lambda: ({[QUESTS_TASK]!r}, ['*WalkTest'])\n"
    off = "at.tools_only.classify = lambda ps: ('full', [(p, 'off') for p in ps])\n"

    def at_row(p):
        return p + "new_file.py" if p.endswith("/") else p
    tools_rows = [p for c, p, _ in rows if c == "tools" and not any(c2 == "full" and (at_row(p) == p2 or p2.endswith("/") and at_row(p).startswith(p2)) for c2, p2, _ in rows)]
    first, picked, _ = g.choose({at_row(tools_rows[0]): "x\n"}, patch=game_set)
    yield f"tools-only: a real tools row ({tools_rows[0]}) runs the standard set", first.startswith("mode=affected (tools-only: standard set, 1 path(s), list " + tools_only.list_blob()) and set(picked) == {"WalkTest"}
    # S4 (12-24): the full rows come from tools_only_test.py's pinned literal, not from the list under test, so a full
    # row dropped from the list is still asked here (tools_only_test pins the list to the literal).
    from tools_only_test import PINNED_FULL
    wrong = []
    for p in PINNED_FULL:
        a, b = g.choose({at_row(p): "x\n"}, patch=game_set), g.choose({at_row(p): "x\n"}, patch=off)
        if a[0] != b[0] or a[1] != b[1] or a[0].startswith("mode=affected (tools-only"):
            wrong.append(p)
    yield f"tools-only: each of the {len(PINNED_FULL)} pinned full rows answers as without the tools rule {wrong}", not wrong and len(PINNED_FULL) > 0
    # gate (12-24, #396/#397): a gate file runs everything, by short_release.blocked() itself
    not_full = [p for c, p, _ in rows if c == "full" and not g.choose({at_row(p): "x\n"}, patch=game_set)[0].startswith("mode=full")]
    yield (f"gate: each of the {sum(c == 'full' for c, _, _ in rows)} real full rows alone runs everything {not_full}",
           not not_full and sum(c == "full" for c, _, _ in rows) >= 60)
    first, picked, _ = g.choose({at_row(tools_rows[0]): "x\n"}, patch=game_set)
    yield f"gate: a real tools row alone still runs the standard set ({tools_rows[0]})", (
        first.startswith("mode=affected (tools-only: standard set, 1 path(s)") and set(picked) == {"WalkTest"})
    for path, why in (("tools/ci/release_count.py", "#397's gate file"), ("tools/ci/new_gate.py", "a new file under tools/ci/"),
                      ("tools/rail/x.sh", "tools/rail/"), ("tools/quest-check/x.py", "tools/quest-check/"),
                      ("tools/quests/x.py", "tools/quests/"), (".github/workflows/new.yml", "a new workflow")):
        first, _, text = g.choose({path: "x\n"}, patch=game_set)
        yield f"gate: {why} ({path}) runs everything and says so", (
            first.startswith("mode=full (1 gate file(s), e.g. " + path + ": ") or first.startswith("mode=full (1 core file(s)")) and (
            f"gate {path}: " in text or "core " in text)
    first, _, text = g.choose({"tools/ci/release_count.py": "x\n", "tools/ci/release_count_test.py": "y\n"}, patch=game_set)
    yield "gate: #397's real shape (a gate and its test) runs everything", first.startswith("mode=full (2 gate file(s), e.g. tools/ci/release_count.py: CI and its gates)")
    a = g.choose({"tools/x.py": "pass\n# gate\n"}, patch=game_set)  # the made-up game has tools/x.py = "pass\n"
    b = g.choose({"tools/x.py": "pass\n# gate\n"}, patch=game_set + "at.gate_files = lambda *a, **k: []\n")
    yield "gate: a tool outside BLOCKED's folders (tools/x.py) answers exactly as without the gate rule", a[0] == b[0] and a[1] == b[1] and not a[0].startswith("mode=full (1 gate")
    for changes, why in (([PICK + "main/kotlin/Pick.kt"], "game code"), (["README.md"], "documents"),
                         (["api/testing/src/main/kotlin/Harness.kt"], "core code")):
        a = g.choose(changes, patch=game_set)
        c = g.choose(changes, patch=game_set + "at.gate_files = lambda *a, **k: []\n")
        yield f"gate: {why} answers byte for byte as without the gate rule", a == c
    yield "gate: a diff with no tools/ or .github/ file is never judged by short_release", at.gate_files("base", [PICK + "main/kotlin/Pick.kt", "README.md"],
                                                                                                        sr=object()) == []
    boom = game_set + "import short_release as _sr\n_sr.changes = lambda *a: (_ for _ in ()).throw(RuntimeError('boom'))\n"
    first, _, _ = g.choose({"tools/ci/release_count.py": "x\n"}, patch=boom)
    yield f"gate (must fail closed): an error in the gate rule runs everything ({first[:110]})", first.startswith(
        "mode=full (1 gate file(s), e.g. tools/ci/release_count.py: the gate rule could not be read (RuntimeError: boom))")
    # rule 2b decides a quest gate's exception list that grew: called, not copied (a stand-in that clears it)
    first, _, _ = g.choose({"tools/quest-check/x_allow.tsv": "row\n"},
                           patch=game_set + "import short_release as _sr\n_sr.row_rules = lambda *a: (lambda p: [])\n")
    yield f"gate: a quest-gate exception list rule 2b clears is no gate file ({first[:80]})", not first.startswith("mode=full (1 gate")
    first, _, _ = g.choose({"tools/quest-check/x_allow.tsv": "row\n"},
                           patch=game_set + "import short_release as _sr\n_sr.row_rules = lambda *a: (lambda p: ['a row for no quest of this change'])\n")
    yield "gate: ... and one rule 2b refuses runs everything", first.startswith("mode=full (1 gate file(s), e.g. tools/quest-check/x_allow.tsv: a row for no quest")
    first, _, _ = g.choose({"tools/ci/release_count.py": "x\n"}, patch=game_set + "import short_release as _sr\n_sr.blocked = lambda *a, **k: None\n")
    yield f"gate (must fail closed): blocked() giving None runs everything ({first[:90]})", first.startswith(
        "mode=full (1 gate file(s), e.g. tools/ci/release_count.py: the gate rule gave no list (NoneType))")
    first, _, _ = g.choose({PICK + "main/kotlin/Pick.kt": REPO[PICK + "main/kotlin/Pick.kt"] + "// c\n", "tools/ci/release_count.py": "x\n"},
                           patch=game_set)
    yield f"gate: a gate file with game code runs everything ({first[:90]})", first.startswith("mode=full (1 gate file(s), e.g. tools/ci/release_count.py: ")


def gate_2b_cases(d):
    """The gate rule on a real repository with rule 2b's own inputs (cure review B1, 12-24): rule 2b reads the release's
    bosses and quests from every changed path, so a list grown for the release's own boss or quest (with its trailer)
    is no gate file, as short_release.blocked() says. The two shapes of real releases that grew such a list: bf7c52636
    (#376: boss specs and code + npc_anim_skeletons_allow.tsv) and 1133d7cc6 (#380: a quest's code + its
    stage_invisible_baseline.tsv rows re-stamped). A row no trailer names still runs everything."""
    anim, stage = "tools/quest-check/npc_anim_skeletons_allow.tsv", "tools/quest-check/stage_invisible_baseline.tsv"
    spec, boss_kt = "content/bosses/specs/vardorvis.toml", "content/bosses/src/main/kotlin/org/rsmod/content/bosses/vardorvis/Vardorvis.kt"
    ruff = "content/quests/src/main/kotlin/org/rsmod/content/quests/ruffsituation/RuffSituation.kt"

    def g(*a):
        return subprocess.run(["git", "-c", "core.autocrlf=false", *a], cwd=d, capture_output=True, text=True, check=True).stdout.strip()

    def at_head(msg, files):
        g("checkout", "-q", "-f", "-B", "work", "base")
        for p, t in files.items():
            put(d, p, t)
        g("add", "-A")
        g("commit", "-q", "-m", msg)
        cwd = os.getcwd()
        os.chdir(d)
        try:
            return at.gate_files("base", sorted(files))
        finally:
            os.chdir(cwd)
    put(d, anim, "# npc\tfield\tnote\nold_npc\tdeath_anim\tkept\n")
    put(d, stage, "# quest\tstage\tcoord\tnote\nA Ruff Situation\t4\t2503,3012,0\told note\n")
    put(d, ruff, '    QuestDef(\n        name = "A Ruff Situation",\n')
    put(d, "README.md", "x\n")
    g("init", "-q", "-b", "base")
    g("config", "user.email", "t@example.invalid")
    g("config", "user.name", "t")
    g("add", "-A")
    g("commit", "-q", "-m", "base")
    row = "vardorvis\tdeath_anim\tno frame data on his rig"
    boss = {spec: '[npc]\nmain = "vardorvis"\n', boss_kt: "object Vardorvis\n",
            anim: "# npc\tfield\tnote\nold_npc\tdeath_anim\tkept\n" + row + "\n"}
    named = f"Vardorvis\n\nBaseline-Grow: {anim}: vardorvis | death_anim: no frame data on his rig, estimate 5"
    got = at_head(named, boss)
    yield f"gate on git: #376's shape (a boss + its own anim row, named) is no gate file {got}", got == []
    quest = {ruff: '    QuestDef(\n        name = "A Ruff Situation",\n    )\n',
             stage: "# quest\tstage\tcoord\tnote\nA Ruff Situation\t4\t2503,3012,0\tnew note\n"}
    got = at_head(f"Ruff\n\nBaseline-Grow: {stage}: A Ruff Situation | 4 | 2503,3012,0: the den tile, re-stamped", quest)
    yield f"gate on git: #380's shape (a quest + its own row re-stamped, named) is no gate file {got}", got == []
    got = at_head("Vardorvis, no trailer", boss)
    yield f"gate on git: ... the boss row with no trailer runs everything {got[:1]}", [p for p, _ in got] == [anim]
    got = at_head(named, {anim: boss[anim], "README.md": "y\n"})
    yield f"gate on git: ... a named row for a boss this release does not change runs everything {got[:1]}", [p for p, _ in got] == [anim]
    got = at_head(named, {**boss, "tools/ci/release_count.py": "x\n"})
    yield f"gate on git: ... a cleared row beside a real gate file still runs everything {got}", [p for p, _ in got] == ["tools/ci/release_count.py"]


def boss_own_cases(d):
    """12-29 (manager; r69's run 52454336640: PhantomMuspahRouteTest red, a changed muspah/ folder had not picked it): a
    boss's spec or code folder picks his own *Fight/Route/Kill/Gates/Drops Test classes in every module. Only adds."""
    game = Game(d)
    boss, bt = "content/bosses/src/main/kotlin/org/rsmod/content/bosses/", "content/bosses/src/integration/kotlin/org/rsmod/content/bosses/"
    files = {
        "content/bosses/specs/phantom_nine.toml": '[npc]\nmain = "phantom_nine"\n',
        "content/bosses/specs/lonely_boss.toml": '[npc]\nmain = "lonely_boss"\n',
        "content/bosses/specs/giant_one.toml": '[npc]\nmain = "giant_one"\n',
        "content/bosses/specs/giant_two.toml": '[npc]\nmain = "giant_two"\n',
        boss + "nine/Nine.kt": "package org.rsmod.content.bosses.nine\nobject Nine\n",
        boss + "toolkit/Kit.kt": "package org.rsmod.content.bosses.toolkit\nobject Kit\n",
        bt + "NineReachFightTest.kt": "package org.rsmod.content.bosses\nclass NineReachFightTest" + T,
        PT + "PhantomNineRouteTest.kt": "package org.rsmod.content.quests.playthrough\nclass PhantomNineRouteTest" + T,
        PT + "GiantTwoRouteTest.kt": "package org.rsmod.content.quests.playthrough\nclass GiantTwoRouteTest" + T,
        PT + "NineHelperTest.kt": "package org.rsmod.content.quests.playthrough\nclass NineHelperTest" + T,
        PT + "KitRouteTest.kt": "package org.rsmod.content.quests.playthrough\nclass KitRouteTest" + T,
    }
    git(d, "checkout", "-q", "-f", "base")
    for p, t in files.items():
        put(d, p, t)
    git(d, "add", "-A")
    git(d, "commit", "-q", "-m", "bosses")
    first, rows, _ = game.choose({"content/bosses/specs/phantom_nine.toml": '[npc]\nmain = "phantom_nine"\nhp = 2\n'})
    yield (f"boss: his changed spec picks his own tests in both modules (bosses and quests) {sorted(rows)}",
           first.startswith("mode=affected") and "PhantomNineRouteTest" in rows and "NineReachFightTest" in rows
           and rows["PhantomNineRouteTest"].startswith("boss: "))
    yield "boss: ... and not a test that is no Fight/Route/Kill/Gates/Drops test, nor another boss's", (
        "NineHelperTest" not in rows and "GiantTwoRouteTest" not in rows)
    first, rows, _ = game.choose({boss + "nine/Nine.kt": files[boss + "nine/Nine.kt"] + "// reach\n"})
    yield (f"boss: his code folder (r69's muspah/ shape) picks his route test in the quests module {sorted(rows)}",
           first.startswith("mode=affected") and rows.get("PhantomNineRouteTest", "").startswith("boss: ")
           and rows.get("NineReachFightTest", "").startswith(("boss: ", "module: ")))
    first, rows, out = game.choose({"content/bosses/specs/lonely_boss.toml": '[npc]\nmain = "lonely_boss"\nhp = 2\n'})
    yield (f"boss: a boss without own tests doesn't fail the picker, and picks nothing more {sorted(rows)}",
           first.startswith("mode=affected") and not any(r.startswith("boss: ") for r in rows.values()))
    first, rows, _ = game.choose({"content/bosses/specs/giant_one.toml": '[npc]\nmain = "giant_one"\nhp = 2\n'})
    yield (f"boss: a word two bosses share (giant) is no one's name: giant_one does not pick GiantTwoRouteTest {sorted(rows)}",
           "GiantTwoRouteTest" not in rows)
    first, rows, _ = game.choose({boss + "toolkit/Kit.kt": files[boss + "toolkit/Kit.kt"] + "// x\n"})
    yield "boss: the shared toolkit/ folder is no boss: KitRouteTest is not picked by this rule", (
        not rows.get("KitRouteTest", "").startswith("boss: "))
    keys = (frozenset({"phantom_muspah", "kril_tsutsaroth", "giant_mole", "giant_roc", "me"}), frozenset({"muspah", "kq"}))
    yield "boss: tokens: phantom_muspah's spec -> muspah, phantom, phantommuspah (his folder is the same boss)", (
        at.boss_tokens("content/bosses/specs/phantom_muspah.toml", keys) == ("muspah", "phantom", "phantommuspah"))
    yield "boss: tokens: giant_roc -> giantroc only; me and kq -> none (too short to be a name in a class)", (
        at.boss_tokens("content/bosses/specs/giant_roc.toml", keys) == ("giantroc",)
        and at.boss_tokens("content/bosses/specs/me.toml", keys) == ()
        and at.boss_tokens("content/bosses/src/main/kotlin/org/rsmod/content/bosses/kq/Kq.kt", keys) == ())
    yield "boss: own = a *Fight/Route/Kill/Gates/Drops Test naming a token", (
        at.boss_own("PhantomMuspahRouteTest", ("muspah",)) and at.boss_own("MuspahReachFightTest", ("muspah",))
        and not at.boss_own("MuspahHelperTest", ("muspah",)) and not at.boss_own("PhantomMuspahRouteTest", ()))


def standard_real(src):
    """The real standard_set.txt against the real source: every name is a declared test class of its modules."""
    picks, bad = at.standard_picks(src)
    n = sum(map(len, picks.values()))
    yield f"tools-only: the real standard set is found in the source ({n} classes) {bad[:3]}", not bad and n >= len(at.tools_only.standard_set()[1])
    names = {c.split(".")[-1] for cs in picks.values() for c in cs}
    yield "tools-only: ... with the two classes declared inside NorthWestDiaryEasyTest.kt", {"NorthWestDiaryEasy2Test", "NorthWestDiaryElementalsTest"} <= names


SPAWNS = "content/areas/world/src/main/resources/some_npcs.toml"
QUEST_SPAWNS = at.QUESTS_RES + "npcs.toml"
SWEPT = {  # the made-up game, with the tests of sweeps.tsv in it
    SPAWNS: '[[spawn]]\nnpc = "lobster_spot"\ncoords = "1"\n', QUEST_SPAWNS: '[[spawn]]\nnpc = "doric"\ncoords = "1"\n',
    "content/areas/world/src/integration/kotlin/WorldTest.kt": "package org.rsmod.content.areas.world\nclass WorldTest" + T,
    "content/generic/generic-locs/src/main/resources/loc_transports_hand.tsv": "1\told_ladder\n",
    "content/generic/generic-locs/src/main/kotlin/Doors.kt": "package org.rsmod.content.generic.locs\nclass Doors\n",
    "content/generic/generic-locs/src/integration/kotlin/DoorsTest.kt": "package org.rsmod.content.generic.locs\nval d = Doors()\nclass DoorsTest" + T,
}


def sweep_cases(d):
    rows, quiet = at.sweeps()
    names = sorted({t for r in rows for t in r[3]})
    game = Game(d)
    mine = dict(SWEPT, **{f"content/sweeps/src/integration/kotlin/{n}.kt": f"package org.rsmod.content.sweeps\nclass {n}" + T for n in names})
    for p, t in mine.items():
        put(d, p, t)
    git(d, "add", "-A", "--", *mine)
    git(d, "commit", "-q", "-m", "sweeps")

    def got(changes):
        first, picked, _ = game.choose(changes)
        return first.startswith("mode=affected"), set(picked) & set(names)
    spawn = set(next(r[3] for r in rows if r[1] == "file" and "spawn" in r[2].pattern))
    yield "sweeps: a moved world spawn runs every test that reads the spawn files", got({SPAWNS: mine[SPAWNS].replace('"1"', '"2"')}) == (True, spawn)
    yield "sweeps: a moved quest spawn too", got({QUEST_SPAWNS: mine[QUEST_SPAWNS].replace('"1"', '"2"')}) == (True, spawn)
    yield "sweeps: a spawn file that went away too", got({SPAWNS: None})[1] == spawn
    yield "sweeps: another data file of rows doesn't", got({PICK + "main/resources/rows.toml": REPO[PICK + "main/resources/rows.toml"].replace("tile = 1", "tile = 2")})[1] == set()
    golem = Q + "golem/Golem.kt"
    yield "sweeps: a quest's code runs the sweep over quest objects", got([golem]) == (True, {"QuestLocReachSweepTest"})
    yield "sweeps: ... and the one over bindings when it binds an object", got({golem: REPO[golem] + "fun a() { onOpLoc1(door) }\n"}) == (True, {"QuestLocReachSweepTest", "ShortcutBindingsTest"})
    yield "sweeps: a quest's dialogue and its spec run the test of all specs", all(got([p]) == (True, {"QuestSpecsTest"}) for p in (
        at.QUESTS_RES + "golem/talk.dialogue", "content/quests/specs/golem_quest.toml"))
    locs = "content/generic/generic-locs/src/main/"
    yield "sweeps: a transport row", got({locs + "resources/loc_transports_hand.tsv": "1\tnew_ladder\n"}) == (True, {"ShortcutBindingsTest", "StrictWalkCorsairDeckTest", "StrictWalkTwinsTest"})
    yield "sweeps: the code of doors and ladders", got({locs + "kotlin/Doors.kt": mine[locs + "kotlin/Doors.kt"] + "// x\n"}) == (True, {"ShortcutBindingsTest", "StrongholdToApeAtollTest"})
    yield "sweeps: a module of scripts", got({PICK + "main/kotlin/Pick.kt": REPO[PICK + "main/kotlin/Pick.kt"] + "class PickModule : PluginModule() {}\n"}) == (True, {"StrictWalkCorsairDeckTest"})
    lonely = "content/lonely/src/main/resources/npcs.toml"
    yield "sweeps: they don't excuse a file that leads to no test of its own", game.choose({lonely: mine[SPAWNS].replace("lobster_spot", "nobody")})[0].startswith("mode=full (1 changed file(s) lead to no test")


def sweep_rows_cases(d):
    """#1530 item 9: sweeps.tsv changed only by added rows for test classes the change adds is no core change (short_release
    rule 2c's form, the same function); any other change to it still runs everything."""
    game = Game(d)
    sw, old = "tools/ci/sweeps.tsv", "-\t-\tOldWalkTest\tone old walk, kept\n"
    base = {sw: "# header\n" + old, PT + "OldWalkTest.kt": "package org.rsmod.content.quests.playthrough\nclass OldWalkTest" + T}
    for p, t in base.items():
        put(d, p, t)
    git(d, "add", "-A", "--", *base)
    git(d, "commit", "-q", "-m", "a sweeps list")
    new = {PT + "NewWalkTest.kt": "package org.rsmod.content.quests.playthrough\nclass NewWalkTest" + T}
    row = "-\t-\tNewWalkTest\tone new walk with every script\n"

    def got(changes):
        first, picked, text = game.choose(changes)
        return first, set(picked), text
    first, picked, _ = got({**new, sw: base[sw] + row})
    yield "sweeps rows: a row added for a test the change adds is no core change, and that test runs", (
        first.startswith("mode=affected") and "NewWalkTest" in picked)
    full = "mode=full (1 core file(s), e.g. tools/ci/sweeps.tsv"
    yield "sweeps rows: a changed row stays core", got({**new, sw: "# header\n-\t-\tOldWalkTest\tone old walk, changed\n" + row})[0].startswith(full)
    yield "sweeps rows: a removed row stays core", got({sw: "# header\n"})[0].startswith(full)
    yield "sweeps rows: a row for a test that exists already stays core", got({sw: base[sw] + "-\t-\tOldWalkTest\tagain\n"})[0].startswith(full)
    yield "sweeps rows: a row for a test the change does not add stays core", got({sw: base[sw] + row})[0].startswith(full)
    yield "sweeps rows: an added comment stays core", got({**new, sw: base[sw] + row + "# a note\n"})[0].startswith(full)
    yield "sweeps rows: a malformed added row stays core", got({**new, sw: base[sw] + "-\tNewWalkTest\twhy\n"})[0].startswith(full)
    yield "sweeps rows (review 7): a valid new row beside another core file is still full", got(
        {**new, sw: base[sw] + row, "tools/ci/core_paths.tsv": "tools/ci/sweeps.tsv\tx\n"})[0].startswith("mode=full")
    yield "sweeps rows (review 7): a deleted old row beside a valid new row stays core", got(
        {**new, sw: "# header\n" + row})[0].startswith(full)
    first, picked, _ = got({**new, sw: base[sw] + "content/.*\\.toml\tline ^walk\tNewWalkTest\tone new walk\n"})
    yield "sweeps rows (review 7): a trigger row (only if: line ...) for a test the change adds is no core change", (
        first.startswith("mode=affected") and "NewWalkTest" in picked)
    first, _, text = got({sw: "# header\n"})
    yield "sweeps rows: the report says why the file stays core", "core tools/ci/sweeps.tsv: tools/ci/sweeps.tsv: a row deleted" in text


def drop_rows_cases(d):
    """#1530 item 10: drop_tables.tsv / clue_drops.tsv read as their loaders read them; a change that only adds whole new
    entries for new npcs picks the file's readers, the loader's own test, the tests naming a new key and the tests of
    the new npcs by their symbols, not every row name. Anything else keeps the wide pick by name: an edit or removal
    (also beside a valid new block), a block put inside another, an id or shared name the file has (lists and trimmed
    cells read as the loader reads them), a clue row the loader can't read, an npc id with no symbol."""
    game = Game(d)
    dt, cd = at.DROP_TABLES, at.CLUE_DROPS
    dk = "api/death/src/integration/kotlin/org/rsmod/api/death/"
    files = {
        dt: "# drops\ntable\t100,101\t# goblins\nmain\t995\t1\t5\t0\t1\t2\t# gold_ring\n\nshared\trdt\nmain\t995\t1\t1\t0\t1\t1\t# gold_ring\n",
        cd: "clue\teasy\t100\t1\t128\t# goblin\n",
        # 901 and 902 have symbols, so a refused id list is refused by the reading, not by the no-symbol guard (3a C);
        # 903's symbol cell is empty (3a E).
        at.NPC_SYMS: "# id\tsymbol\tname\n100\tgoblin\tGoblin\n101\tgoblin_two\tGoblin\n900\tboss_nine\tBoss nine\n"
                     "901\tnine_one\tNine one\n902\tnine_two\tNine two\n903\t\tNo symbol\n",
        # The test that loads the real clue file through ClueDrops: without it a clue change is judged wide (3a D).
        dk + at.CLUE_LOAD_TEST + ".kt": "package org.rsmod.api.death\nclass " + at.CLUE_LOAD_TEST
                                        + " { val c = ClueDrops.load(\"clue_drops.tsv\")" + T[1:],
        # A test over every boss spec, naming no npc (3a B), and one with the symbol inside a longer string.
        "content/bosses/src/integration/kotlin/org/rsmod/content/bosses/EverySpecTest.kt":
            "package org.rsmod.content.bosses\nclass EverySpecTest { val s = BossSpecLoader.loadAll()" + T[1:],
        "content/bosses/src/integration/kotlin/org/rsmod/content/bosses/InlineSpecTest.kt":
            "package org.rsmod.content.bosses\nclass InlineSpecTest { val s = \"[npc]\\nmain = \\\"boss_nine\\\"\"" + T[1:],
        # A test that reaches the new npc only through the script that names it (named(): the main files' uses).
        "content/bosses/src/main/kotlin/org/rsmod/content/bosses/NineScript.kt":
            "package org.rsmod.content.bosses\nclass NineScript { val n = \"boss_nine\" }\n",
        "content/bosses/src/integration/kotlin/org/rsmod/content/bosses/NineScriptTest.kt":
            "package org.rsmod.content.bosses\nclass NineScriptTest { val s = NineScript()" + T[1:],
        # A test that names the new id only (the key-word pick, 3a C).
        "content/bosses/src/integration/kotlin/org/rsmod/content/bosses/IdNineTest.kt":
            "package org.rsmod.content.bosses\nclass IdNineTest { val id = 900" + T[1:],
        "api/death/src/main/kotlin/org/rsmod/api/death/Drops.kt": "package org.rsmod.api.death\nclass Drops { val f = \"drop_tables.tsv\" }\n",
        dk + "DropTablesLoadTest.kt": "package org.rsmod.api.death\nclass DropTablesLoadTest { val f = \"drop_tables.tsv\"; val g = \"clue_drops.tsv\"" + T[1:],
        dk + at.DROP_LOAD_TEST + ".kt": "package org.rsmod.api.death\nclass " + at.DROP_LOAD_TEST + " { val f = 1" + T[1:],
        # A script that names a common row name, and a test that uses it: what the wide pick by name reaches.
        "content/skills/pick/src/main/kotlin/Coins.kt": "package org.rsmod.content.skills.pick\nclass CoinPouch { val c = \"gold_ring\"; val e = \"easy\" }\n",
        PT + "CoinsTest.kt": "package org.rsmod.content.quests.playthrough\nimport org.rsmod.content.skills.pick.CoinPouch\nclass CoinsTest { val p = CoinPouch()" + T[1:],
        # A test that fights the new npc: it names it by its symbol only, never by its id.
        PT + "BossNineTest.kt": "package org.rsmod.content.quests.playthrough\nclass BossNineTest { val n = \"boss_nine\"" + T[1:],
    }
    for p, t in files.items():
        put(d, p, t)
    git(d, "add", "-A", "--", *files)
    git(d, "commit", "-q", "-m", "drop tables")
    block = "\n# boss nine\ntable\t900\t# boss nine\nsharedref\tninestd\t1\t1\n\nshared\tninestd\nmain\t995\t9\t9\t0\t1\t1\t# gold_ring\n"
    narrow = {"DropTablesLoadTest", at.DROP_LOAD_TEST, "BossNineTest", "EverySpecTest", "InlineSpecTest", "IdNineTest",
              "NineScriptTest"}

    def picked(changes):
        first, rows, _ = game.choose(changes)
        return first.startswith("mode=affected"), set(rows)

    def wide(changes, named=True):
        """The file judged by every name in its changed rows again: no narrowing note, and CoinsTest when a changed row
        names gold_ring ([named])."""
        _first, rows, out = game.choose(changes)
        return "narrowed drop_tables" not in out and "narrowed clue_drops" not in out and ("CoinsTest" in rows or not named)
    ok, rows = picked({dt: files[dt] + block})
    yield "drop rows: a new block for a new npc picks the readers, the loader's test and the npc's tests by symbol, not every row name", (
        ok and narrow <= rows and "CoinsTest" not in rows)
    ok, rows = picked({dt: files[dt].replace("\nshared\trdt", block + "\nshared\trdt")})
    yield "drop rows: a new block between two whole blocks too", ok and narrow <= rows and "CoinsTest" not in rows
    ok, rows = picked({cd: files[cd] + "clue\teasy\t900\t1\t160\t# boss nine\n"})
    yield "drop rows: a clue row for a new npc too", ok and narrow <= rows and "CoinsTest" not in rows
    ok, rows = picked({dt: files[dt] + block, cd: files[cd] + "clue\thard\t900\t1\t160\n"})
    yield "drop rows: both files in one change too", ok and narrow <= rows and "CoinsTest" not in rows
    ok, rows = picked({dt: files[dt] + block, "content/skills/pick/src/main/kotlin/Coins.kt": files["content/skills/pick/src/main/kotlin/Coins.kt"] + "// x\n"})
    yield "drop rows: another file's picks still join the narrow pick", ok and narrow <= rows and "CoinsTest" in rows
    yield "drop rows: an edited row keeps the wide pick", wide({dt: files[dt].replace("1\t5\t0", "1\t6\t0")})
    yield "drop rows: a removed row keeps the wide pick", wide({dt: files[dt].replace("main\t995\t1\t1\t0\t1\t1\t# gold_ring\n", "")})
    yield "drop rows: a removed row beside a valid new block keeps the wide pick", wide(
        {dt: files[dt].replace("main\t995\t1\t1\t0\t1\t1\t# gold_ring\n", "") + block})
    # Item A (12-25): an edited or removed clue row is no longer judged by its tier word ("easy" reached CoinsTest): it
    # is keyed to its npcs (keyed_rows_cases). Still not the new-entry narrowing, and the wide pick when it can't be read.
    def keyed_clue(changes):
        _first, rows, out = game.choose(changes)
        return "narrowed clue_drops" not in out and "keys of clue_drops.tsv's changed rows" in out and "CoinsTest" not in rows
    yield "drop rows: a removed clue row beside a valid new one is keyed to its npcs, not the new-entry pick", keyed_clue({cd: "clue\teasy\t900\t1\t160\n"})
    yield "drop rows: a row added to a block that was there keeps the wide pick", wide(
        {dt: files[dt].replace("# goblins\n", "# goblins\nmain\t995\t2\t2\t0\t1\t2\t# gold_ring\n")})
    yield "drop rows: a new block put inside an old one keeps the wide pick", wide(
        {dt: files[dt].replace("# goblins\n", "# goblins\ntable\t900\t# boss nine\n")}, named=False)
    yield "drop rows: a new block for an id in an old head's list keeps the wide pick", wide({dt: files[dt] + block.replace("table\t900", "table\t101")})
    yield "drop rows: a new list head with an id the file has keeps the wide pick", wide({dt: files[dt] + block.replace("table\t900", "table\t900,100")})
    yield "drop rows: an id the loader reads as an old one (0100) keeps the wide pick", wide({dt: files[dt] + block.replace("table\t900", "table\t0100")})
    yield "drop rows: a head id the loader can't read keeps the wide pick", wide({dt: files[dt] + block.replace("table\t900", "table\t900, 902")})
    yield "drop rows: a shared name the file has (cells trimmed as the loader trims) keeps the wide pick", wide(
        {dt: files[dt] + block.replace("shared\tninestd", "shared\t rdt")})
    yield "drop rows: a row kind the loader doesn't read keeps the wide pick", wide({dt: files[dt] + block.replace("sharedref\tninestd", "sharedrefs\tninestd")})
    yield "drop rows: an npc with no symbol keeps the wide pick", wide({dt: files[dt] + block.replace("table\t900", "table\t904")})
    yield "drop rows: a clue row for an npc that has clue rows is keyed to its npc, not the new-entry pick", keyed_clue(
        {cd: files[cd] + "clue\teasy\t100\t1\t160\n"})
    yield "drop rows: a clue id list with a blank (the loader's toInt throws) keeps the wide pick", wide({cd: files[cd] + "clue\teasy\t900, 901\t1\t160\n"})
    yield "drop rows: a clue chance that is no number keeps the wide pick", wide({cd: files[cd] + "clue\teasy\t900\t1\t16O\n"})
    yield "drop rows: a clue numerator that is no plain number (x, 1.5, -1, 10 digits) keeps the wide pick", all(
        wide({cd: files[cd] + f"clue\teasy\t900\t{n}\t160\n"}) for n in ("x", "1.5", "-1", "1234567890"))
    yield "drop rows: a clue denominator of 0 keeps the wide pick", wide({cd: files[cd] + "clue\teasy\t900\t1\t0\n"})
    yield "drop rows: a clue row with four cells keeps the wide pick", wide({cd: files[cd] + "clue\teasy\t900\t1\n"})
    script = {"api/death/src/main/kotlin/org/rsmod/api/death/Nine.kt": "package org.rsmod.api.death\nval nine = \"ninestd\"\n"}
    yield "drop rows: a new shared table a main script names keeps the wide pick", wide({dt: files[dt] + block, **script})
    # 3a A: a line ends only where readLines() ends it.
    yield "drop rows (3a A): a form feed inside a comment line does not start a block (the loader reads one comment line)", wide(
        {dt: files[dt] + "# note\x0ctable\t900\nmain\t995\t7\t7\t0\t1\t2\n"}, named=False)
    yield "drop rows (3a A): every character splitlines() cuts at but readLines() does not keeps the wide pick", all(
        wide({dt: files[dt] + f"# note{ch}table\t900\nmain\t995\t7\t7\t0\t1\t2\n"}, named=False)
        for ch in "\x0b\x0c\x1c\x1d\x1e\x85\u2028\u2029")
    yield ("drop rows (3a A): a clue denominator with a form feed and junk (the loader's toInt throws) keeps the wide pick",
           wide({cd: files[cd] + "clue\thard\t900\t1\t160\x0cjunk\n"}, named=False))
    # 3a B: tests over every spec, and a symbol inside a longer string.
    ok, rows = picked({dt: files[dt] + block})
    yield "drop rows (3a B): the narrow pick holds the tests over every boss spec and a symbol inside an inline spec", (
        ok and {"EverySpecTest", "InlineSpecTest"} <= rows)
    # 3a C: the guards that had no biting case.
    old_dangling = files[dt].replace("# goblins\n", "# goblins\nsharedref\tghost\t1\t1\n")
    git_files = {dt: old_dangling}
    git(d, "checkout", "-q", "-f", "base")  # choose() works on a branch it resets to base: the old file goes on base
    for p, t in git_files.items():
        put(d, p, t)
    git(d, "add", "-A", "--", *git_files)
    git(d, "commit", "-q", "-m", "an old dangling sharedref")
    yield "drop rows (3a C): a new `shared` block for a name an old sharedref points at keeps the wide pick", wide(
        {dt: old_dangling + "\nshared\tghost\nmain\t995\t9\t9\t0\t1\t1\n"}, named=False)
    ok, _rows = picked({dt: old_dangling + block})
    yield "drop rows (3a C): ... while a new block of its own on the same file still narrows", ok
    yield "drop rows (3a C): a four-cell clue row beside a valid new row keeps the wide pick", wide(
        {cd: files[cd] + "clue\teasy\t900\t1\t160\nclue\teasy\t901\t1\n"}, named=False)
    ok, rows = picked({dt: old_dangling + block})
    yield "drop rows (3a C): a test that names only the new id is picked", ok and "IdNineTest" in rows
    yield "drop rows (3a C): a head id list with a blank, both ids with symbols, keeps the wide pick", wide(
        {dt: old_dangling + block.replace("table\t900", "table\t900, 902")}, named=False)
    yield "drop rows (3a C): a clue id list with a blank, both ids with symbols, keeps the wide pick", wide(
        {cd: files[cd] + "clue\teasy\t900, 901\t1\t160\n"}, named=False)
    # 3a E: an empty symbol cell is no symbol.
    yield "drop rows (3a E): an npc whose symbol cell is empty keeps the wide pick", wide(
        {dt: old_dangling + block.replace("table\t900", "table\t903")}, named=False)
    # 3a D: clue_drops.tsv narrows only beside a test that loads it through ClueDrops.
    clue = at.CLUE_DROPS
    gone = "api/death/src/integration/kotlin/org/rsmod/api/death/" + at.CLUE_LOAD_TEST + ".kt"
    ok, rows = picked({clue: files[cd] + "clue\teasy\t900\t1\t160\n"})
    yield "drop rows (3a D): with the ClueDrops load test a new clue row narrows, and that test is picked", ok and at.CLUE_LOAD_TEST in rows
    yield "drop rows (3a D): without it a new clue row is judged wide", wide({clue: files[cd] + "clue\teasy\t900\t1\t160\n", gone: None}, named=False)
    yield "drop rows (3a D): a test of that name that does not load through ClueDrops is no such test", wide(
        {clue: files[cd] + "clue\teasy\t900\t1\t160\n", gone: "package org.rsmod.api.death\nclass " + at.CLUE_LOAD_TEST + " { val c = 1" + T[1:]},
        named=False)
    load_text = files[dk + at.CLUE_LOAD_TEST + ".kt"]
    for mark, other in (("ClueDrops.load", "ClueDrops.read"), ("clue_drops.tsv", "clue_drops.csv")):
        yield f"drop rows (SHIP 3.3 #2): a load test with only one mark ({mark} written {other}) is no such test", wide(
            {clue: files[cd] + "clue\teasy\t900\t1\t160\n", gone: load_text.replace(mark, other)}, named=False)
    # The load test somewhere that is not a reader by name (it names the file outside any string): picked by its own rule.
    far = "content/other/clues/src/integration/kotlin/org/rsmod/content/other/clues/" + at.CLUE_LOAD_TEST + ".kt"
    first, why, _ = game.choose({clue: files[cd] + "clue\teasy\t900\t1\t160\n", gone: None,
                                 far: "package org.rsmod.content.other.clues\nclass " + at.CLUE_LOAD_TEST
                                      + " { val c = ClueDrops.load(paths.clue_drops.tsv)" + T[1:]})
    yield f"drop rows (SHIP 3.3 #2): the clue load test is picked by its own rule, also where it is no reader by name {why.get(at.CLUE_LOAD_TEST)}", (
        first.startswith("mode=affected") and "loads it through ClueDrops" in why.get(at.CLUE_LOAD_TEST, ""))
    # SHIP 3.3 #1: a character outside tab / LF / CR / printable ASCII anywhere in either version: the wide pick.
    yield "drop rows (SHIP 3.3 #1): U+0085 after an old shared name, with a new block, keeps the wide pick", wide(
        {dt: old_dangling.replace("shared\trdt", "shared\trdt\x85") + block}, named=False)
    yield "drop rows (SHIP 3.3 #1): U+0085 inside an old row, with a new block, keeps the wide pick", wide(
        {dt: old_dangling.replace("main\t995\t1\t1", "main\t995\x85\t1\t1") + block}, named=False)
    yield "drop rows (SHIP 3.3 #1): U+0085 after an old clue tier, with a new clue row, keeps the wide pick", wide(
        {cd: files[cd].replace("clue\teasy", "clue\teasy\x85") + "clue\teasy\t900\t1\t160\n"}, named=False)
    yield "drop rows (SHIP 3.3 #1): a non-ASCII letter only in a new block's comment keeps the wide pick", wide(
        {dt: old_dangling + block.replace("# boss nine\ntable", "# boss n\xefne\ntable")}, named=False)
    ok, _rows = picked({dt: old_dangling + block})
    yield "drop rows (SHIP 3.3 #1): ... while the same block in plain ASCII narrows", ok
    git(d, "checkout", "-q", "-f", "base")  # the OLD version holds the character: the last case, base moves
    put(d, dt, old_dangling.replace("# goblins", "# gobl\xefns"))
    put(d, cd, files[cd].replace("# goblin", "# gobl\xefn"))
    git(d, "add", "-A", "--", dt, cd)
    git(d, "commit", "-q", "-m", "a non-ASCII comment on base")
    yield "drop rows (SHIP 3.3 #1): a non-ASCII character in the OLD drop file only keeps the wide pick", wide(
        {dt: old_dangling + block}, named=False)
    yield "drop rows (SHIP 3.3 #1): ... and in the OLD clue file only", wide(
        {cd: files[cd] + "clue\teasy\t900\t1\t160\n"}, named=False)


def keyed_rows_cases(d):
    """Item A (owner 12-25): rows keyed to their own npc. A [[config]] block of the enricher's npcs.toml, a clue row and
    a spec put into BossSpecFiles.all reach that npc's (or spec's) tests and the tests over a whole list, not every test
    of a file that names it among others. Must-fail: a format change, another shape, an unreadable row, a removal from
    the spec list or any other byte of BossSpec.kt: the file is judged as before (wider)."""
    game = Game(d)
    boss = "content/bosses/src/main/kotlin/org/rsmod/content/bosses/"
    bt = "content/bosses/src/integration/kotlin/org/rsmod/content/bosses/"
    enr = "api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/npc/npcs.toml"
    npcs = ("[[config]]\nnpc = 'boss_nine'\nexamine = \"Nine # eyes\"\nattack_anim = 1\n\n"
            "[[config]]\nnpc = 'goblin'\nattack_anim = 2 # its swing\n")
    spec_kt = ("package org.rsmod.content.bosses.spec\n\npublic object BossSpecFiles {\n    public val all: List<String> =\n        listOf(\n"
               "            \"boss_nine\",\n        )\n\n    public val quest: List<String> =\n        listOf(\n            \"quest_one\",\n        )\n}\n")
    files = {
        enr: npcs,
        "api/cache-enricher/src/integration/kotlin/org/rsmod/api/cache/enricher/EnricherTest.kt":
            "package org.rsmod.api.cache.enricher\nclass EnricherTest { val f = \"npcs.toml\"" + T[1:],
        at.CLUE_DROPS: "clue\teasy\t100\t1\t128\t# goblin\n",
        "api/death/src/integration/kotlin/org/rsmod/api/death/ClueReaderTest.kt":
            "package org.rsmod.api.death\nclass ClueReaderTest { val f = \"clue_drops.tsv\"" + T[1:],
        at.NPC_SYMS: "# id\tsymbol\tname\n100\tgoblin\tGoblin\n900\tboss_nine\tBoss nine\n",
        # The list of every boss, a test that takes the whole list, and one that only uses the list's code.
        boss + "toolkit/BossToolkit.kt": "package org.rsmod.content.bosses.toolkit\nobject Bosses { val all = listOf(\"boss_nine\", \"goblin\") }\n",
        bt + "AllBossesTest.kt": "package org.rsmod.content.bosses\nimport org.rsmod.content.bosses.toolkit.Bosses\nclass AllBossesTest { val b = Bosses.all" + T[1:],
        bt + "ListUserTest.kt": "package org.rsmod.content.bosses\nimport org.rsmod.content.bosses.toolkit.Bosses\nclass ListUserTest { val b = Bosses.hashCode()" + T[1:],
        bt + "NineFightTest.kt": "package org.rsmod.content.bosses\nclass NineFightTest { val n = \"boss_nine\"" + T[1:],
        # A script of its own that names the npc (not a list): its users are followed as before.
        boss + "NineScript.kt": "package org.rsmod.content.bosses\nclass NineScript { val n = \"boss_nine\" }\n",
        bt + "NineScriptTest.kt": "package org.rsmod.content.bosses\nclass NineScriptTest { val s = NineScript()" + T[1:],
        # A script that names a config field and its test: what a changed block's field names reach when judged by name.
        "content/skills/pick/src/main/kotlin/Anims.kt": "package org.rsmod.content.skills.pick\nclass Anims { val a = \"attack_anim\" }\n",
        PT + "AnimsTest.kt": "package org.rsmod.content.quests.playthrough\nimport org.rsmod.content.skills.pick.Anims\nclass AnimsTest { val p = Anims()" + T[1:],
        # A data file of a module of its own whose row names the npc (judged by name, not keyed).
        "content/other/far/src/main/resources/hybrid.tsv": "hybrid\tgoblin\t10\n",
        # A script that says "easy" (a diary tier) and its test: the clue tier is no name.
        "content/skills/pick/src/main/kotlin/Diary.kt": "package org.rsmod.content.skills.pick\nclass Diary { val e = \"easy\" }\n",
        PT + "DiaryTest.kt": "package org.rsmod.content.quests.playthrough\nimport org.rsmod.content.skills.pick.Diary\nclass DiaryTest { val p = Diary()" + T[1:],
        # BossSpec.kt, the quest-boss code that uses it, and a test over every spec outside the bosses module.
        at.BOSS_SPEC_KT: spec_kt,
        boss + "quest/QuestBossFight.kt": "package org.rsmod.content.bosses.quest\nimport org.rsmod.content.bosses.spec.BossSpecFiles\nval q = BossSpecFiles.quest\n",
        PT + "QuestFightTest.kt": "package org.rsmod.content.quests.playthrough\nimport org.rsmod.content.bosses.quest.QuestBossFight\nclass QuestFightTest { val q = q" + T[1:],
        "content/other/far/src/integration/kotlin/FarSpecTest.kt": "package org.rsmod.content.other.far\nclass FarSpecTest { val s = BossSpecLoader.loadAll()" + T[1:],
        PT + "TenFightTest.kt": "package org.rsmod.content.quests.playthrough\nclass TenFightTest { val n = \"boss_ten\"" + T[1:],
    }
    for p, t in files.items():
        put(d, p, t)
    git(d, "add", "-A", "--", *files)
    git(d, "commit", "-q", "-m", "keyed rows")

    def picked(changes):
        first, rows, out = game.choose(changes)
        return first.startswith("mode=affected"), set(rows), out

    ok, rows, out = picked({enr: npcs.replace("attack_anim = 1", "attack_anim = 7")})
    yield "keyed rows: an npc's own config row picks its tests, the list's whole-list tests and its script's users, not every user of the list", (
        ok and {"NineFightTest", "AllBossesTest", "NineScriptTest", "EnricherTest"} <= rows and "ListUserTest" not in rows
        and "keys of npcs.toml's changed rows: boss_nine" in out)
    ok, rows, _ = picked({enr: npcs.replace("attack_anim = 2", "attack_anim = 3")})
    yield "keyed rows: another npc's row leaves this npc's tests alone", ok and "NineFightTest" not in rows and "ListUserTest" not in rows
    ok, rows, _ = picked({enr: npcs + "\n[[config]]\nnpc = 'boss_ten'\nattack_anim = 9\n"})
    yield "keyed rows: a new npc's block picks the tests that name it", ok and "TenFightTest" in rows and "NineFightTest" not in rows
    for why, text in (("a field the file never used (a format change)", npcs.replace("attack_anim = 1", "attack_anim = 1\nspin_anim = 4")),
                      ("another table", npcs + "\n[[other]]\nnpc = 'boss_nine'\nattack_anim = 3\n"),
                      ("a block without its npc", npcs.replace("npc = 'goblin'\n", "")),
                      ("a block with two keys", npcs.replace("npc = 'goblin'\n", "npc = 'goblin'\nobj = 'goblin_mail'\n")),
                      ("two blocks of one npc", npcs + "\n[[config]]\nnpc = 'boss_nine'\nattack_anim = 9\n"),
                      ("a value over two lines", npcs.replace("attack_anim = 1", "attack_anim = 1\nanims = [\n 1,\n]"))):
        _ok, rows, out = picked({enr: text})
        yield f"keyed rows must-fail: {why} is judged as before (every name: a field name's script too)", (
            "AnimsTest" in rows and "keys of npcs.toml" not in out)
    ok, rows, out = picked({enr: npcs.replace("attack_anim = 1", "attack_anim = 7")})
    yield "keyed rows: ... while a keyed row doesn't reach a field name's script", ok and "AnimsTest" not in rows
    hy = "content/other/far/src/main/resources/hybrid.tsv"
    ok, rows, out = picked({hy: "hybrid\tgoblin\t10\nhybrid\tboss_nine\t12\n"})
    yield "keyed rows: a row judged by name reaches, through the boss list, only the tests that name it and the whole-list tests", (
        ok and {"NineFightTest", "AllBossesTest", "NineScriptTest"} <= rows and "ListUserTest" not in rows
        and "only the tests that name it and the tests over the whole list" in out)
    ok, rows, _ = picked({hy: "hybrid\tgoblin\t10\nhybrid\tboss_nine\t12\n",
                          boss + "toolkit/BossToolkit.kt": files[boss + "toolkit/BossToolkit.kt"] + "// changed\n"})
    yield "keyed rows must-fail: when the list file itself changed, all its users are picked", ok and "ListUserTest" in rows
    ok, rows, out = picked({at.CLUE_DROPS: files[at.CLUE_DROPS] + "clue\telite\t900\t1\t160\t# boss nine\n"})
    yield "keyed rows: a clue row picks its npc's tests and the file's readers, not every test that says its tier", (
        ok and {"NineFightTest", "ClueReaderTest", "AllBossesTest"} <= rows and "DiaryTest" not in rows and "ListUserTest" not in rows)
    ok, rows, _ = picked({at.CLUE_DROPS: "clue\teasy\t100\t1\t64\t# goblin\n"})
    yield "keyed rows: an edited clue row is keyed to its npc too", ok and "DiaryTest" not in rows and "NineFightTest" not in rows and "ClueReaderTest" in rows
    for why, text in (("a line that is no clue row", files[at.CLUE_DROPS] + "tier\teasy\t1\n"),
                      ("an npc id without a symbol", files[at.CLUE_DROPS] + "clue\teasy\t905\t1\t160\n"),
                      ("a row the loader can't read", files[at.CLUE_DROPS] + "clue\teasy\t900\t1\n")):
        _ok, rows, out = picked({at.CLUE_DROPS: text})
        yield f"keyed rows must-fail: a clue change with {why} is judged as before (the tier reaches DiaryTest)", "DiaryTest" in rows
    ok, rows, out = picked({at.BOSS_SPEC_KT: spec_kt.replace("\"boss_nine\",\n", "\"boss_nine\",\n            \"boss_ten\",\n", 1)})
    yield "keyed rows: a spec put into BossSpecFiles.all picks the bosses module, the tests over every spec and its own, not the quest-boss code's users", (
        ok and {"FarSpecTest", "TenFightTest", "NineFightTest"} <= rows and "QuestFightTest" not in rows and "BossSpecFiles.all gains boss_ten" in out)
    for why, text in (("a spec put into the quest list", spec_kt.replace("\"quest_one\",\n", "\"quest_one\",\n            \"quest_two\",\n")),
                      ("a spec taken out of the list", spec_kt.replace("            \"boss_nine\",\n", "")),
                      ("another byte of BossSpec.kt beside the new name", spec_kt.replace("\"boss_nine\",\n", "\"boss_nine\",\n            \"boss_ten\",\n", 1)
                       .replace("public object", "object")),
                      ("the same name twice", spec_kt.replace("\"boss_nine\",\n", "\"boss_nine\",\n            \"boss_ten\",\n            \"boss_ten\",\n", 1))):
        _ok, rows, out = picked({at.BOSS_SPEC_KT: text})
        yield f"keyed rows must-fail: {why} is judged as before (the quest-boss code's users)", "QuestFightTest" in rows and "BossSpecFiles.all gains" not in out


# A test that takes in more than it names: every file of a folder, every spawn, every script, or every binding.
TAKES_ALL = re.compile(r"\b(?:walkTopDown|walkBottomUp|walkFileTree|listFiles|listDirectoryEntries|newDirectoryStream|getResources|ClassGraph)\b"
                       r"|\bFiles\s*\.\s*(?:walk|list|find)\b|\bWorldNpcSpawns\s*\.\s*(?:all|byNpc)\b|\bStrictScripts\s*\.\s*(?:all|modules|probe)\b"
                       r"|\bstrict\s*=\s*true\b|\bval\s+\w+\s*=\s*eventBus\s*$", re.M)


def unlisted(src, listed):
    """Tests that take in more than they name, and stand on no list."""
    return sorted(c for p, k in src.files.items() if k.is_test and TAKES_ALL.search(k.text) for c in src.test_classes(p) if c.split(".")[-1] not in listed)


def real_lists(src):
    """The lists against the real source."""
    rows, quiet = at.sweeps()
    always = {c.split(".")[-1] for c in at.REGISTRY_TESTS | at.SPAWN_TESTS}
    on_rows = {t for r in rows for t in r[3]}
    tests = {c for p in src.files for c in src.test_classes(p)}
    simple = {c.split(".")[-1] for c in tests}
    missing = unlisted(src, on_rows | set(quiet) | always)
    yield f"lists: every test that takes in whole folders, scripts or rows is on sweeps.tsv {missing}", not missing
    yield "lists: ... and one that isn't is found", unlisted(src, (on_rows | set(quiet) | always) - {"QuestSpawnChecksTest"}) == [QT + "QuestSpawnChecksTest"]
    gone = sorted((on_rows | set(quiet) | always) - simple)
    yield f"lists: every test they name exists {gone}", not gone
    double = sorted(n for n in on_rows | set(quiet) if sum(c.split(".")[-1] == n for c in tests) > 1)
    yield f"lists: each name is one test {double}", not double
    yield "lists: no test is on both halves", not on_rows & set(quiet)
    files = git(os.path.join(HERE, "..", ".."), "ls-files").splitlines()
    unused = [r[0].pattern for r in rows if not any(r[0].fullmatch(f) for f in files)]
    yield f"lists: every path pattern matches a file {unused}", not unused
    every = sorted(c.split(".")[-1] for p, k in src.files.items() if k.is_test and at.EVERY_SPEC_MARK.search(k.text)
                   for c in src.test_classes(p))
    off = sorted(set(every) - at.EVERY_SPEC_TESTS)
    yield f"lists (3a B): every test that reads every boss spec is on EVERY_SPEC_TESTS {off}", not off and len(every) >= 10
    stale = sorted(at.EVERY_SPEC_TESTS - simple)
    yield f"lists (3a B): every test EVERY_SPEC_TESTS names exists {stale}", not stale
    # 12-25 (Duke's ticket): both checks must-fail on the real tree, as the list gains and loses a name.
    yield "lists (3a B) must-fail: a test that loads every spec, off the list, is found", (
        sorted(set(every) - (at.EVERY_SPEC_TESTS - {"BossStandInsMapTest"})) == ["BossStandInsMapTest"])
    yield "lists (3a B) must-fail: a name on the list with no test (one deleted) is found", (
        sorted((at.EVERY_SPEC_TESTS | {"DukeSucellusShutTest"}) - simple) == ["DukeSucellusShutTest"])
    drop_load = [c for p, k in src.files.items() if k.is_test and os.path.basename(p) == at.DROP_LOAD_TEST + ".kt"
                 and "drop_tables.tsv" in k.text for c in src.test_classes(p)]
    yield f"lists (SHIP 3.3 #5): DROP_LOAD_TEST ({at.DROP_LOAD_TEST}) is one real test that names drop_tables.tsv {drop_load}", (
        len(drop_load) == 1)
    lost = [x for x in at.must_picks() if x[1] not in tests or not any(f == x[0] or x[0].endswith("/") and f.startswith(x[0]) for f in files)]
    yield f"lists: every path and test of must_pick.tsv exists {lost}", not lost


CODE = [  # (Kotlin, what is left of it without the spaces)
    ('val a = 1 // Strike\nval b = 2', 'vala=1\nvalb=2'),
    ('/** [Strike]\n * x */\nclass A', '\n\nclassA'),
    ('a /* b /* c */ d */ e', 'ae'),
    ('val u = "http://x/*y*/" // z', 'valu="http://x/*y*/"'),
    ('val r = """a "b" // c""" // d', 'valr="""a"b"//c"""'),
    ('val s = "${f("http://x") /* c */}//y" // z', 'vals="${f("http://x")}//y"'),
    ('val s = "a\\"//b" // c', 'vals="a\\"//b"'),
    ("val q = '\"' // c\nval p = '/'", "valq='\"'\nvalp='/'"),
    ("fun `it's \"x\" // y`() {} // c", "fun`it's\"x\"//y`(){}"),
    ('val m = "${if (a) { "}" } else "/*"}" // c', 'valm="${if(a){"}"}else"/*"}"'),
]


VERIFY = """
import json, os, sys, types
sys.path.insert(0, sys.argv[1])
sys.modules["check_record"] = rec = types.ModuleType("check_record")  # it lives beside the merge gate, not in this repository
import verify as v
got = {}
rec.write_section = lambda repo, sha, part, row: got.update(row)
with open("TEST-x.ATest.xml", "w") as f:
    f.write('<testsuite name="x.ATest" tests="2" skipped="2" failures="0" errors="0"></testsuite>')
counts = v.xml_counts(".")
v.sh = lambda *a, check=True: os.getcwd() if a[:3] == ("git", "rev-parse", "--show-toplevel") else "a" * 40 if a[:2] == ("git", "rev-parse") else ""
v.names = lambda *a: ["content/x/A.kt"]
v.push_runs = lambda sha: []
modes = []
for rc, writes in ((0, True), (1, False), (0, False)):
    os.makedirs(os.path.dirname(v.at.OUT), exist_ok=True)
    open(v.at.OUT, "w").write(":x:integration --tests x.OldTest")
    def run(*a, **k):
        if writes:
            open(v.at.OUT, "w").write(":x:integration --tests x.NewTest")
        return types.SimpleNamespace(stdout="mode=affected (x)\\n", stderr="", returncode=rc)
    v.subprocess = types.SimpleNamespace(run=run)
    v.main(["a" * 40])
    modes.append(got["local_mode"])
print("GOT " + json.dumps([counts, modes]))
"""


def short_pick_cases():
    """short_pick.py on affected_tests' real list for content-a3 (61 classes in 6 modules)."""
    import short_pick as sp
    pick = sp.parse(open(os.path.join(HERE, "short_pick_a3_fixture.txt"), encoding="utf-8").read())
    module, tests = sp.inputs(pick)
    names = sorted({c.split(".")[-1] for cs in pick.values() for c in cs})
    a3 = {c: (2, 0) for c in ("BlackKnightsFortressPlaythroughTest", "EnterTheAbyssPlaythroughTest", "GrimstoneAndHotVentsTest",
                              "InterruptionTest", "ShortcutBindingsTest", "StrictWalkCorsairDeckTest", "StrictWalkTwinsTest",
                              "ThrowerTrollMaxHitTest")}
    every = {c: (1, 0) for c in names}
    yield "short pick: a3's list reads as 61 classes in 6 modules", (len(names), len(pick)) == (61, 6)
    yield ("short pick: the focused inputs name every module once and every class by its full name",
           module.split() == list(pick) and len(tests.split(",")) == 61 and all("." in t and "*" not in t for t in tests.split(",")))
    yield "short pick: a3's real focused run misses 53 of the 61", len(sp.missing(pick, a3)) == 53
    yield "short pick: every class run green covers it", sp.missing(pick, every) == []
    yield "short pick: one red class is missing", sp.missing(pick, dict(every, RantzCaveTest=(3, 1))) == ["RantzCaveTest"]
    yield "short pick: a class with no test that ran is missing", sp.missing(pick, dict(every, SignReadTest=(0, 0))) == ["SignReadTest"]
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as d:
        for c, (t, r) in a3.items():
            open(os.path.join(d, f"TEST-x.{c}.xml"), "w").write(
                f'<testsuite name="x.{c}" tests="{t}" skipped="1" failures="{r}" errors="0"></testsuite>')
        yield "short pick: JUnit counts leave out skipped tests", sp.counts_of([d])["GrimstoneAndHotVentsTest"] == (1, 0)
    yield "short pick: the dispatch line carries both inputs", f"-f module='{module}'" in sp.dispatch_line(pick, "x") and f"-f tests='{tests}'" in sp.dispatch_line(pick, "x")


def verify_cases():
    """verify.py's own reading of files, run for real in an empty folder with made-up answers from git and GitHub."""
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as d:
        r = subprocess.run([sys.executable, "-I", "-c", VERIFY, HERE], cwd=d, env=dict(os.environ, HOME=d, USERPROFILE=d), capture_output=True, text=True)
    line = next((x[4:] for x in r.stdout.splitlines() if x.startswith("GOT ")), None)
    counts, modes = json.loads(line) if line else (r.stderr[-300:], [])
    yield "verify: a class whose two tests are both switched off counts as 0", counts == {"ATest": [0, 0]}
    yield f"verify: a failed selector, or one that wrote no list, gives unknown even with an old list on disk {modes}", modes == ["affected", "unknown", "unknown"]


def part_ends(script=os.path.join(HERE, "integ_shard.sh")):
    """A part ends when its tests do: its output is piped, and whatever still holds the pipe keeps the step open."""
    t0, got = time.time(), []
    p = subprocess.Popen([local_check.find_bash(), script, "9"], cwd=os.path.join(HERE, "..", ".."), stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    reader = threading.Thread(target=lambda: got.append(p.stdout.read().decode("utf-8", "replace")), daemon=True)
    reader.start()
    reader.join(90)
    yield f"part: the hang watchdog doesn't keep a finished part open ({time.time() - t0:.0f} s)", "unknown shard 9" in "".join(got)


NOW = datetime.datetime(2026, 12, 20, 12, tzinfo=datetime.timezone.utc)


def run(hours, conclusion, i=1, status="completed"):
    return {"databaseId": i, "status": status, "conclusion": conclusion, "updatedAt": (NOW - datetime.timedelta(hours=hours)).strftime("%Y-%m-%dT%H:%M:%SZ")}


RED = {("content/quests", QT + "GolemPlaythroughTest")}


def rule(runs, results):
    return daily.rule(runs, NOW, lambda r: results[r["databaseId"]])


def plan(ref, first, answer=("ok", "daily run 1, 5 h ago, was green", [])):
    try:
        return release_plan.decide("refs/heads/" + ref, first, lambda: answer, lambda: RED)
    except ValueError:
        return "error", "", []


XML = ('<testsuite name="{0}" tests="3" failures="1" errors="0" time="1"><testcase name="walks()" classname="{0}"/>'
       '<testcase name="opens the gate()" classname="{0}"><failure message="org.opentest4j.AssertionFailedError: gate ==&gt; expected: &lt;open&gt; but was: &lt;closed&gt;">at x</failure></testcase>'
       '<testcase name="off()" classname="{0}"><skipped/></testcase></testsuite>')


def report():
    with tempfile.TemporaryDirectory() as d:
        for cls in ("GolemGateTest", "GolemPlaythroughTest"):
            put(d, f"content/quests/build/test-results/integration/TEST-{QT}{cls}.xml", XML.format(QT + cls))
            put(d, f"{PT}{cls}.kt", f"package org.rsmod.content.quests.playthrough\nimport org.rsmod.content.quests.golem.Golem\nclass {cls}\n")
        put(d, "content/bosses/build/test-results/integration/TEST-org.rsmod.content.bosses.OborFightTest.xml", '<testsuite name="x"><testca')
        rows = failures.test_rows(d, d)
        bad = daily.failed_classes(d)
    log = "> Task :a\ne: file:///home/runner/work/rsmod/rsmod/content/quests/src/main/kotlin/A.kt:12:3 Unresolved reference 'x'.\ne: file:///home/runner/work/rsmod/rsmod/api/b/src/B.kt:7:1 Type mismatch\n"
    text = failures.report(rows + failures.compile_rows(log) + failures.compile_rows(log))
    order = [text.find(x) for x in ("== Doesn't compile (2) ==", "== Checks and server start (1) ==", "== Parts (1) ==", "quest golem", "== Whole fights and quests (1) ==")]
    yield "report: compile errors, checks, parts, then whole quests, each once", -1 not in order and order == sorted(order) and text.startswith("FAILURES 5 in ")
    yield "report: names the test, what it expected and what it got", "GolemGateTest: opens the gate\n      expected: gate: open\n      got:      closed" in text
    yield "report: a cut-off result file is a failure, not a gap", "cut off" in text and ("content/bosses", "org.rsmod.content.bosses.OborFightTest") in bad
    yield "report: nothing failed is said as such", failures.report([]).startswith("FAILURES 0")
    yield "report: an error text without a form of its own is shown whole", failures.expected_got("java.lang.IllegalStateException: 2 of 19 ways wrong") == ("-", "2 of 19 ways wrong")
    yield "daily: no results at all is not the same as no failure", daily.failed_classes(os.path.join(HERE, "no-such-folder")) is None


def boot_cases():
    """The static checks run once, in boot: one round names every red one, and one that did not run is red too."""
    lc = local_check
    steps = [{"name": "Set up"}, {"name": "A", "id": "a", "if": lc.GOES_ON}, {"name": "B", "id": "b", "if": lc.GOES_ON},
             {"name": "Ratchet", "id": "r", "if": lc.NOT_ON_MAIN}]
    def boot(main=False, listed=("A", "B", "Ratchet"), **got):
        return failures.boot_rows(listed, steps, {"Set up": "why"}, {k: {"outcome": v} for k, v in {"install": "success", **got}.items()}, main)
    rows, line, complete = boot(a="failure", b="success", r="failure")
    yield "boot: two red checks are both named in one round", [r[2] for r in rows] == ["A", "Ratchet"] and complete and line == "BOOT-STATIC steps=3 ran=3 red=2"
    yield "boot: all green names nothing", boot(a="success", b="success", r="success") == ([], "BOOT-STATIC steps=3 ran=3 red=0", True)
    for what, got in (("skipped", {"b": "skipped"}), ("cancelled", {"b": "cancelled"}), ("without a result", {})):
        rows, line, complete = boot(a="success", r="success", **got)
        yield f"boot: a check {what} is red and named", [r[2] for r in rows] == ["B"] and not complete
    yield "boot: main leaves out only what compares with main", boot(True, a="success", b="success", r="skipped")[2] and not boot(True, a="success", b="skipped")[2]
    rows, line, complete = boot(install="failure", a="skipped", b="skipped", r="skipped")
    yield "boot: nothing ran after a red build, said once", len(rows) == 1 and not complete and "ran=0" in line
    yield "boot: no checks at all is red", not failures.boot_rows([], [], {}, {}, False)[2]
    green = {"a": "success", "b": "success", "r": "success"}
    rows, _, complete = boot(listed=("A", "B", "Ratchet", "Gone"), **green)
    yield "boot: a listed check that is gone from the workflow is red and named", [r[2] for r in rows] == ["Gone"] and not complete
    rows, _, complete = boot(True, ("A", "B", "Ratchet", "Gone"), **green)
    yield "boot: on main too", [r[2] for r in rows] == ["Gone"] and not complete
    rows, _, complete = boot(listed=("A", "Ratchet"), **green)
    yield "boot: a check that is not on the list is red and named", [r[2] for r in rows] == ["B"] and not complete
    with open(os.path.join(HERE, "..", "..", lc.WORKFLOW), encoding="utf-8") as f:
        text = f.read()
    real = lc.parse_steps(text)
    allowed, _ = lc.load_allow(os.path.join(HERE, "..", ".."))
    static = [s for s in real if s["name"] not in allowed]
    names = [s["name"] for s in real]
    listed = failures.listed_checks(os.path.join(HERE, "boot_checks.txt"))
    yield "boot: the list names exactly the workflow's static checks, each once", sorted(listed) == sorted(s["name"] for s in static)
    yield "boot: every static check has its own id and goes on after a red one", (
        len(static) >= 50 and all(s.get("id") and s.get("if") in lc.KNOWN_IFS for s in static) and len({s["id"] for s in static}) == len(static))
    yield "boot: only the two checks that compare with main stay out of main", (
        {s["name"] for s in static if lc.not_on_main(s["if"])} == {"Baseline ratchet", "Part tests of new quests and bosses"})
    yield "boot (12-23): every static check stands down on a named boot-static twin, and only on that", (
        all(s["if"] in (lc.GOES_ON_TWIN, lc.NOT_ON_MAIN_TWIN) for s in static)
        and not any("bootstatic" in (s.get("if") or "") for s in real if s["name"] in allowed))
    tsteps = [{"name": "Set up"}, {"name": "A", "id": "a", "if": lc.GOES_ON_TWIN}, {"name": "B", "id": "b", "if": lc.GOES_ON_TWIN},
              {"name": "Ratchet", "id": "r", "if": lc.NOT_ON_MAIN_TWIN}]

    def tboot(twin, **got):
        return failures.boot_rows(("A", "B", "Ratchet"), tsteps, {"Set up": "why"},
                                  {k: {"outcome": v} for k, v in {"install": "success", **got}.items()}, False, twin)
    skipped = {"a": "skipped", "b": "skipped", "r": "skipped"}
    rows, line, complete = tboot("51459869584", **skipped)
    yield "boot twin: every step stood down for a named twin: complete, and the line names the run", (
        complete and not rows and "twin=51459869584" in line)
    rows, _, complete = tboot("51459869584", a="success", b="skipped", r="skipped")
    yield "boot twin: a step that ran though its twin stands for it is red and named", [r[2] for r in rows] == ["A"] and not complete
    yield "boot twin: a twin that is no run id is red", [not tboot(x, **skipped)[2] for x in ("$TWIN", "5 6", "x")] == [True] * 3
    yield "boot twin: no twin and every step skipped is red, as before", not tboot("", **skipped)[2]
    yield "boot twin: no twin and every step green is green", tboot("", a="success", b="success", r="success")[2]
    yield "boot: no check may be red quietly, and the report comes after the last one", (
        not any("continue-on-error" in s for s in real) and max(names.index(s["name"]) for s in static) < names.index("Failures"))
    yield "boot: a red op coverage is named in the report too", "steps.coverage.outcome" in text and any(s.get("id") == "coverage" and s["name"] == "Op coverage (C1)" for s in real)
    job = text.split("\n  boot:\n")[1].split("\n  base:\n")[0]
    piped = [subprocess.run([lc.find_bash(), *how, "-c", "false | tail"]).returncode for how in (
        ("--noprofile", "--norc", "-eo", "pipefail"), ("-e",))]  # what GitHub starts with `shell: bash`, and without it
    yield "boot: a check in front of a pipe can't hide its red", (
        piped[0] != 0 and piped[1] == 0 and "    defaults:\n      run:\n        shell: bash\n    steps:\n" in job and job.count("shell:") == 1)
    with tempfile.TemporaryDirectory() as d:
        van = os.path.join(d, ".data", "cache", "vanilla")
        os.makedirs(van)
        for n, b in (("dat2", b"x"), ("idx255", bytes([0, 0, 1, 0, 0, 1]))):
            with open(os.path.join(van, "main_file_cache." + n), "wb") as f:
                f.write(b)
        def cache():
            r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "local_check.py"), "--cache", "--root", d], capture_output=True, text=True)
            return r.returncode, r.stdout
        short = cache()
        with open(os.path.join(van, "main_file_cache.idx0"), "wb") as f:
            f.write(b"x")
        yield "boot: an incomplete game cache is red with its own message, first of all checks", (
            short[0] == 1 and "::error::game cache:" in short[1] and "idx0 is missing or empty" in short[1] and cache() == (0, "GAME-CACHE complete\n")
            and static[0]["name"] == "Game cache is complete" and "run: python3 -I tools/ci/local_check.py --cache\n" in job)
    last = text.split("      - name: Failures\n")[1].split("      - name: ")[0]
    yield "boot: the report reads every step and passes its result on", (
        "        if: always()\n" in last and "STEPS: ${{ toJSON(steps) }}" in last and "failures.py boot .data/failures/boot-static.tsv || rc=$?" in last
        and last.rstrip().endswith("exit $rc"))


def split_cases():
    """parts.py: every quest class and every module in exactly one part, evenly by time."""
    q = parts.QUESTS
    times = {(q, f"x.Q{i}Test"): s for i, s in enumerate([150, 140, 90, 47, 39, 38, 27] + [2] * 200)}
    times.update({("content/bosses", "x.BTest"): 119.0, **{(f"api/m{i}", "x.MTest"): 1.0 for i in range(40)}})
    mods = sorted({m for m, _ in times} - {q})

    def owners(split, every, modules):
        """How often each quest class and module runs, read from the lines a part gets."""
        got = []
        for p in split:
            quests, tasks, others = parts.lines(p)
            got += [c for m, c in every if m == q and c not in others.split(",")] if quests == "*" else [c for c in quests.split(",") if c != "-"]
            got += [t for t in tasks.split() if t != "-"]
        return sorted(got) == sorted([c for m, c in every if m == q] + [":" + m.replace("/", ":") + ":integration" for m in modules])

    even = parts.split(set(times), mods, times, 6)
    cost = [p[3] for p in even]
    yield "split: every quest class and module is in exactly one part", owners(even, set(times), mods)
    yield f"split: no part takes much longer than the average {[round(c) for c in cost]}", max(cost) < 1.15 * sum(cost) / 6
    yield "split: the same files give the same split", even == parts.split(set(reversed(sorted(times))), list(reversed(mods)), dict(reversed(list(times.items()))), 6)
    new = set(times) | {(q, "x.NewTest"), ("content/new", "x.YTest")}
    yield "split: a new class and a new module without a time are dealt too", owners(parts.split(new, mods + ["content/new"], times, 6), new, mods + ["content/new"])
    yield "split: a deleted class is in no list", "x.Q0Test" not in str(parts.split(set(times) - {(q, "x.Q0Test")}, mods, times, 6))
    yield "split: no times at all still deals everything", owners(parts.split(set(times), mods, {}, 6), set(times), mods)
    yield "split: one part takes all quest classes but the named ones, so one nobody knows still runs", sum(p[0] == "*" for p in even) == 1
    try:
        parts.split({("content/bosses", "x.BTest")}, mods, times, 6)
        refused = False
    except ValueError:
        refused = True
    yield "split: no quest class in the source is an error, not an empty part", refused
    repo = os.path.join(HERE, "..", "..")
    every, modules = ran_once.expected(repo), parts.modules_of(repo)
    yield "split: this repository's own classes, each once", owners(parts.split(every, modules, parts.read_times(os.path.join(HERE, "test_times.tsv")), 6), every, modules)
    yield "split: every module with a test class is a module of the split", {m for m, _ in every} <= set(modules) | {q}
    with open(os.path.join(HERE, "integ_shard.sh"), encoding="utf-8") as f:
        sh = f.read()
    yield "split: a part without its list is red", "parts.py \"$shard\" \"$SHARDS\") || {" in sh and sh.count("exit 2") == 4 and "SHARDS=6\n" in sh
    log = "[0.1s][info][gc] GC(0) Pause Young (Normal) (G1 Evacuation Pause) 24M->5M(256M) 3.2ms\n[9s][info][gc] GC(1) Pause Full (System.gc()) 2G->831M(4G) 90ms\n"
    yield "memory: the most in use after a collection, per test process", parts.memory({"_content_quests-7": log, "_api_x-8": ""}) == [(831, 4096, "_content_quests-7")]
    # (12-27) Whether the heap was really short: full collections, evacuation failures, what a remark left, with times.
    timed = ("[2026-12-28T01:19:36.500+0000][1.2s][info][gc] GC(0) Pause Young (Normal) (G1 Evacuation Pause) 3900M->3800M(4096M) 9ms\n"
             "[2026-12-28T01:19:50.000+0000][14.0s][info][gc] GC(1) Pause Remark 3850M->3700M(4096M) 20ms\n"
             "[2026-12-28T01:19:51.000+0000][15.0s][info][gc] GC(2) Pause Young (Normal) (G1 Evacuation Pause) (Evacuation Failure: Allocation) 4090M->4000M(4096M) 30ms\n"
             "[2026-12-28T01:20:34.000+0000][58.0s][info][gc] GC(3) Pause Full (G1 Compaction Pause) 4095M->2900M(4096M) 900ms\n")
    calm = "[2026-12-28T01:21:06.000+0000][0.9s][info][gc] GC(0) Pause Young (Normal) (G1 Evacuation Pause) 3000M->900M(4096M) 5ms\n"
    rows = parts.pressure({"_content_quests-9": calm, "_content_quests-7": timed, "_api_x-8": ""})
    yield "memory pressure: the pressed process first, one that never collected left out", [r["name"] for r in rows] == ["_content_quests-7", "_content_quests-9"]
    yield "memory pressure: full collections, evacuation failures and what full and remark left", \
        (rows[0]["full"], rows[0]["evac"], rows[0]["after_full"], rows[0]["after_remark"], rows[0]["heap"]) == (1, 1, 2900, 3700, 4096)
    yield "memory pressure: the first and last time stamp, to line up with the XML", (rows[0]["first"], rows[0]["last"]) == ("2026-12-28T01:19:36", "2026-12-28T01:20:34")
    yield "memory pressure: a calm process has no full, no failure, no remark", \
        (rows[1]["full"], rows[1]["evac"], rows[1]["after_full"], rows[1]["after_remark"]) == (0, 0, None, None)
    yield "memory pressure: JDK 17's to-space line counts as an evacuation failure", \
        parts.pressure({"p": "[x][gc] GC(4) To-space exhausted\n[x][gc] GC(4) Pause Young (Normal) (G1 Evacuation Pause) 4G->4G(4G) 9ms\n"})[0]["evac"] == 1
    yield "memory pressure: the old number stays beside it, the same for the timed log", parts.memory({"_content_quests-7": timed}) == [(4000, 4096, "_content_quests-7")]
    # (12-27) The alarm r54 lacked: a process that keeps more than 90% of its heap after a collection gets a ::warning.
    def kept(mb):
        return f"[0.1s][info][gc] GC(0) Pause Young (Normal) (G1 Evacuation Pause) 990M->{mb}M(1000M) 3ms\n"
    logs = {"above": kept(901), "at": kept(900), "below": kept(899), "empty": ""}
    warn, hot = parts.alarm("3", parts.memory(logs), len(logs))
    yield "memory alarm: above 90% warns with part, process and MB; exactly 90% and below don't; an empty log counts, quietly", (
        warn == ["::warning title=test process memory::part 3, process above: 901 MB of 1000 MB still in use after a "
                 "collection (90%, above 90%)"] and hot == "1 of 4 processes above 90%")
    yield "memory alarm: r53's part 1 (3846 of 4096 MB, 94%) warns", \
        len(parts.alarm("1", [(3846, 4096, "_content_quests-5")], 1)[0]) == 1
    yield "memory alarm: nothing logged warns nothing", parts.alarm("2", [], 0) == ([], "0 of 0 processes above 90%")
    with tempfile.TemporaryDirectory() as d:
        for n, t in logs.items():
            with open(os.path.join(d, f"gc{n}.log"), "w", encoding="utf-8") as f:
                f.write(t)
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "parts.py"), "memory", d, "3"], capture_output=True,
                           text=True, timeout=60)
        out = r.stdout.splitlines()
    yield "memory alarm: parts.py memory prints the count on its summary line and the warning, and stays 0 (a report)", (
        r.returncode == 0 and out[0].startswith("PART-MEMORY part=3 test processes=4, most still in use after a collection: 901 MB of 1000 MB (above)")
        and out[0].endswith("; 1 of 4 processes above 90%")
        and [l for l in out if l.startswith("::warning")] == warn)
    lines = parts.pressure_lines("1", rows)
    yield "memory pressure: a summary line, then one line per process", \
        lines[0] == ("PART-MEMORY-PRESSURE part=1 processes=2 full_collections=1 evacuation_failures=1, left after a remark at most: "
                     "3700 MB of 4096 MB (_content_quests-7), - of 4096 MB (_content_quests-9)") and len(lines) == 3 \
        and lines[1] == ("PART-MEMORY-PROCESS part=1 _content_quests-7 2026-12-28T01:19:36..2026-12-28T01:20:34 full=1 evac=1"
                         " after_full=2900 MB after_remark=3700 MB heap=4096 MB")
    yield "memory pressure: nothing logged says so", parts.pressure_lines("2", []) == [
        "PART-MEMORY-PRESSURE part=2 processes=0 full_collections=0 evacuation_failures=0, left after a remark at most: nothing logged"]
    with open(os.path.join(HERE, "..", "..", ".github", "workflows", "nightly-ci.yml"), encoding="utf-8") as f:
        nightly = f.read()
    yield "memory: the collector log carries its time", ":time,uptime,level,tags'" in sh
    # Review of 904d3b5c8: a step of its own could turn a good full run red. The logs ride in the part's JUnit folder,
    # from the path integ_shard.sh writes them to, and a copy that fails can't fail the step.
    collect = nightly.split("- name: Collect JUnit XML", 1)[1].split("\n      - name:", 1)[0]
    gc_dir = re.search(r'gc="\$PWD/(\S+)"', sh)
    yield "memory: the logs ride in the part's ci-xml, copied from where integ_shard.sh writes them", \
        bool(gc_dir) and f"cp {gc_dir.group(1)}/gc*.log \"$gcd\"/" in collect \
        and "gcd=ci-xml/.data/gc/part-${{ matrix.shard }}" in collect and "|| echo \"collector logs: none copied\"" in collect \
        and "2>/dev/null" in collect
    yield "memory: no upload step of their own", "gc-part-" not in nightly and "Upload collector logs" not in nightly
    # The report job's readers walk ci-xml but take TEST-*.xml only, so the logs change no count.
    for reader in ("script_errors.py", "specplayer_report.py"):
        with open(os.path.join(HERE, reader), encoding="utf-8") as f:
            src = f.read()
        yield f"memory: {reader} reads TEST-*.xml only", 'startswith("TEST-")' in src and 'endswith(".xml")' in src


FORK_PARTS = (  # parts.py's three lines per part: quest classes, other modules, the classes other parts name
    "x.ATest,x.BTest\n:api:m:integration\n-\n",
    "*\n-\nx.ATest,x.BTest\n",
    "-\n:api:n:integration\n-\n",
)


def fork_every_cases():
    """INTEG_FORK_EVERY (2026-12-26, 12-27): integ_shard.sh sets 100 for the '*' part (Gradle counts its excluded classes
    toward forkEvery), 15 for named classes, none for the other modules; base.yml sets 10 for the affected run and 30 for
    its exclude run; the quests build reads it, else 15. integ_shard.sh runs for real against a stub ./gradlew and parts.py."""
    with tempfile.TemporaryDirectory() as d:
        os.makedirs(os.path.join(d, "tools", "ci"))
        os.makedirs(os.path.join(d, "bin"))
        with open(os.path.join(HERE, "integ_shard.sh"), encoding="utf-8") as f, \
                open(os.path.join(d, "tools", "ci", "integ_shard.sh"), "w", encoding="utf-8", newline="\n") as o:
            o.write(f.read())
        with open(os.path.join(d, "tools", "ci", "parts.py"), "w", encoding="utf-8", newline="\n") as o:
            o.write(f"import sys\nP = {FORK_PARTS!r}\nif sys.argv[1].isdigit():\n"  # show / memory print nothing
                    "    sys.stdout.buffer.write(P[int(sys.argv[1]) - 1].encode())\n")
        with open(os.path.join(d, "gradlew"), "w", encoding="utf-8", newline="\n") as o:
            o.write('#!/usr/bin/env bash\nprintf "%s|%s|%s\\n" "${INTEG_FORK_EVERY-unset}" "${INTEG_EXCLUDE-unset}" '
                    '"$(printf "%s " "$@" | sed "s/-I [^ ]*init.gradle //")" >> calls.txt\n')
        py = sys.executable.replace("\\", "/")
        with open(os.path.join(d, "bin", "python3"), "w", encoding="utf-8", newline="\n") as o:
            o.write(f'#!/usr/bin/env bash\nexec "{py}" "$@"\n')
        for p in ("gradlew", os.path.join("bin", "python3")):
            os.chmod(os.path.join(d, p), 0o755)
        env = {k: v for k, v in os.environ.items() if k not in ("INTEG_FORK_EVERY", "INTEG_EXCLUDE")}
        env["PATH"] = os.path.join(d, "bin") + os.pathsep + env.get("PATH", "")
        calls, bash = {}, "bash"
        if os.name == "nt":  # Windows' own bash.exe is WSL's; Git for Windows keeps its bash in <Git>/bin, above git.exe
            up = os.path.dirname(shutil.which("git") or "")
            while up != os.path.dirname(up) and not os.path.isfile(os.path.join(up, "bin", "bash.exe")):
                up = os.path.dirname(up)
            bash = os.path.join(up, "bin", "bash.exe")
        for shard in (1, 2, 3):
            open(os.path.join(d, "calls.txt"), "w").close()
            r = subprocess.run([bash, "tools/ci/integ_shard.sh", str(shard)], cwd=d, env=env, capture_output=True,
                               text=True, timeout=120)
            with open(os.path.join(d, "calls.txt"), encoding="utf-8") as f:
                calls[shard] = (r.returncode, [tuple(l.split("|")) for l in f.read().splitlines()])
    g = "--continue --console=plain "
    yield "fork every: a named part runs its classes with 15, then its modules with none", calls[1] == (0, [
        ("15", "unset", g + ":content:quests:integration --tests x.ATest --tests x.BTest "),
        ("unset", "unset", g + ":api:m:integration ")])
    yield "fork every: the '*' part runs with 100 and its excludes", calls[2] == (0, [
        ("100", "x.ATest,x.BTest", g + ":content:quests:integration ")])
    yield "fork every: a modules-only part sets none", calls[3] == (0, [("unset", "unset", g + ":api:n:integration ")])
    with open(os.path.join(HERE, "..", "..", "content", "quests", "build.gradle.kts"), encoding="utf-8") as f:
        kts = f.read()
    yield "fork every: the quests build reads INTEG_FORK_EVERY (1-9999), else 15, never on a '*' pattern", (
        'System.getenv("INTEG_FORK_EVERY")' in kts and 'Regex("[1-9][0-9]{0,3}").matches(forkEnv)' in kts
        and "forkEnv.toInt() else 15" in kts and "else 30" not in kts and "if (!wildcardTests) forkEvery = fork.toLong()" in kts)
    # 12-27, release r54 52219351364: the affected run started with no value, the build took 30, and a process ran out of
    # heap. Every base.yml step that runs in-game tests now sets its own value where the run starts.
    with open(os.path.join(HERE, "..", "..", ".github", "workflows", "base.yml"), encoding="utf-8") as f:
        base = f.read()
    steps = {m.group(1): m.group(2) for m in re.finditer(r"\n      - name: ([^\n]+)\n(.*?)(?=\n      - name: |\Z)", base, re.S)}
    picked = steps.get("In-game tests (picked)", "")
    rest = steps.get("In-game tests (the quests without the untouched slow sweeps, and each changed module's own)", "")
    def line(body, text):  # a whole, live line (a commented-out copy doesn't count)
        return re.search(rf"^[ \t]*{re.escape(text)}[ \t]*$", body, re.M) is not None
    yield "fork every: the affected run sets 10 where it starts (all its quest classes in one job)", \
        line(picked, "INTEG_FORK_EVERY: 10") and "INTEG_FORK_EVERY: 15" not in picked
    yield "fork every: base's exclude run writes its 30 out (its excludes count toward forkEvery)", line(rest, "INTEG_FORK_EVERY: 30")
    yield "fork every: every base step that runs gradle_tests.sh sets a value", all(
        re.search(r"^[ \t]*INTEG_FORK_EVERY: [1-9][0-9]*[ \t]*$", body, re.M) for body in steps.values() if "gradle_tests.sh" in body)
    yield "fork every: the affected step may run 50 min and its job 60 (24 processes at ~30 s each, 12-27)", \
        line(picked, "timeout-minutes: 50") and re.search(r"^  ingame:\n(?:    .*\n)*?    timeout-minutes: 60\n", base, re.M) is not None
    yield "memory: the affected run logs its collections, reads them, and keeps its result", (
        "-I \"$gc/init.gradle\"" in picked and ":time,uptime,level,tags'" in picked
        and "| tee ingame.log || rc=$?" in picked
        and line(picked, "python3 -I tools/ci/parts.py memory \"$gc\" affected || true") and line(picked, "exit $rc"))
    collect = steps.get("Collect JUnit XML", "")
    # Review of 39ce3e24d: "Upload JUnit XML" doesn't take hidden files, so the logs must not sit under a dot folder.
    upload = steps.get("Upload JUnit XML", "")
    yield "memory: the affected run's logs ride in its ci-xml, outside any hidden folder, and a failed copy can't fail", (
        line(collect, "gcd=ci-xml/gc/affected") and 'cp .data/gc/gc*.log "$gcd"/' in collect
        and '|| echo "collector logs: none copied"' in collect and "2>/dev/null" in collect
        and line(upload, "path: ci-xml") and "include-hidden-files: true" not in upload)


def compiled_cases():
    """compiled.py: the Kotlin compiler's new results are handed on, and nothing else."""
    def entry(d, name, identity, first="METADATA"):
        with tarfile.open(os.path.join(d, name), "w:gz") as t:
            for n, text in ((first, f"#x\nbuildCacheKey={name}\nidentity={identity}\ntype=T\n"), ("tree-x/A.class", "x")):
                info = tarfile.TarInfo(n)
                info.size = len(text)
                t.addfile(info, io.BytesIO(text.encode()))
    key = [c * 32 for c in "0123456789"]
    with tempfile.TemporaryDirectory() as d, tempfile.TemporaryDirectory() as out:
        entry(d, key[0], r"\:a\:compileKotlin")
        before = compiled.entries(d)
        entry(d, key[1], r"\:content\:quests\:compileKotlin")
        entry(d, key[2], r"\:content\:quests\:compileIntegrationKotlin")
        entry(d, key[3], r"\:install")
        entry(d, key[4], r"\:content\:quests\:integration")
        entry(d, key[5], r"\:a\:compileKotlin", first="tree-y/B.class")
        with open(os.path.join(d, key[6]), "wb") as f:
            f.write(b"cut off")
        with open(os.path.join(d, "gc.properties"), "w") as f:
            f.write("")
        tasks, others = compiled.pack(before, out, d)
        got = sorted(os.listdir(out))
    yield "compiled: only new results of the Kotlin compiler are handed on", (tasks, others, got) == (
        [":content:quests:compileKotlin", ":content:quests:compileIntegrationKotlin"], 4, [key[1], key[2]])
    yield "compiled: no cache folder is no error", compiled.entries(os.path.join(HERE, "no-such-folder")) == set()
    with open(os.path.join(HERE, "../../.github/workflows/nightly-ci.yml"), encoding="utf-8") as f:
        full = f.read()
    with open(os.path.join(HERE, "../../.github/workflows/base.yml"), encoding="utf-8") as f:
        base = f.read()
    name = "name: compiled-${{ github.sha }}-${{ github.run_id }}"
    step = full.split("- name: Classes compiled in base\n")[1].split("\n      - name:")[0]
    yield "compiled: the parts take what base hands on, and go on without it", name in base and name in step and "continue-on-error: true" in step
    order = [full.find("name: " + x) for x in ("Set up Gradle", "Classes compiled in base", "Set up RS Mod")]
    yield "compiled: after Gradle's own cache is back and before anything compiles", -1 not in order and order == sorted(order)
    yield from compiled_count_cases(full, base)


def compiled_count_cases(full, base):
    """How many results base handed on reaches the six parts: exactly 0 = no download (nothing was uploaded, so no error
    marker; long run 51482906489 had one per part); anything else, also unknown, downloads, so a missing package stays red."""
    import types
    saved = os.environ.get("GITHUB_OUTPUT")
    got = {}
    for n in (0, 2):
        with tempfile.TemporaryDirectory() as d:
            cache, out, gh = os.path.join(d, "cache"), os.path.join(d, "out"), os.path.join(d, "gh_output")
            os.makedirs(cache)
            with open(os.path.join(d, "before.txt"), "w") as f:
                f.write("")
            for i in range(n):
                with tarfile.open(os.path.join(cache, str(i) * 32), "w:gz") as t:
                    text = f"#x\nbuildCacheKey={i}\nidentity=\\:m{i}\\:compileKotlin\ntype=T\n".encode()
                    info = tarfile.TarInfo("METADATA")
                    info.size = len(text)
                    t.addfile(info, io.BytesIO(text))
            with open(gh, "w") as f:
                f.write("earlier=1\n")
            os.environ["GITHUB_OUTPUT"] = gh
            with contextlib.redirect_stdout(io.StringIO()):
                compiled.main(["pack", os.path.join(d, "before.txt"), out, cache])
            with open(gh) as f:
                got[n] = f.read()
    if saved is None:
        os.environ.pop("GITHUB_OUTPUT", None)
    else:
        os.environ["GITHUB_OUTPUT"] = saved
    yield "compiled: pack writes how many results it handed on to the step's output, after what is there", \
        got == {0: "earlier=1\nhanded=0\n", 2: "earlier=1\nhanded=2\n"}
    with open(os.path.join(HERE, "../../.github/workflows/batch-boot.yml"), encoding="utf-8") as f:
        boot = f.read()
    unit = base.split("\n  unit:\n")[1].split("\n    steps:\n")[0]
    yield "compiled: base's unit job and the workflow give the count on", (
        "compiled: ${{ steps.compiled.outputs.handed }}" in unit and "id: compiled" in base
        and "value: ${{ jobs.unit.outputs.compiled }}" in base.split("\njobs:\n")[0])
    calls = [b for b in re.split(r"\n  (?=[a-z-]+:\n)", boot) if "uses: ./.github/workflows/nightly-ci.yml" in b]
    yield "compiled: Batch boot's full and integ hand base's count to the parts", (
        len(calls) == 2 and all("      compiled: ${{ needs.base.outputs.compiled }}" in b and "needs: [scope, base]" in b
                                for b in calls))
    text = full.replace("\r\n", "\n")
    yield "compiled: the parts take the count as an input, empty by default", re.search(
        r"\n      compiled:\n(?:        .*\n)*?        type: string\n        required: false\n        default: ''\n", text) is not None
    cond = text.split("- name: Classes compiled in base\n        if: ")[1].split("\n")[0]
    py = cond.replace("!=", " NE ").replace("!", " not ").replace(" NE ", " != ").replace("&&", " and ").replace("||", " or ")

    def downloads(event="push", base_done=True, compiled_in="", base_out=""):
        ns = {"github": types.SimpleNamespace(event_name=event),
              "inputs": types.SimpleNamespace(base_done=base_done, compiled=compiled_in),
              "needs": types.SimpleNamespace(base=types.SimpleNamespace(outputs=types.SimpleNamespace(compiled=base_out)))}
        return bool(eval(py, {"__builtins__": {}}, ns))  # noqa: S307 (the workflow's own if, on fixed names)
    yield "compiled: 0 handed on (Batch boot) = no download, so no error marker", not downloads(compiled_in="0")
    yield "compiled: some handed on = the download runs, and a failed one stays an error marker", (
        downloads(compiled_in="3") and downloads(compiled_in="3918") and "continue-on-error: true" in
        text.split("- name: Classes compiled in base\n")[1].split("\n      - name:")[0])
    yield "compiled: an unknown count (pack failed or never ran) downloads", downloads(compiled_in="")
    yield "compiled: nightly-ci's own base: 0 = no download, unknown = download", (
        not downloads(base_done=False, base_out="0") and downloads(base_done=False, base_out="")
        and downloads(base_done=False, base_out="5"))
    yield "compiled: a caller's count is not overridden by nightly-ci's skipped own base", (
        downloads(compiled_in="2", base_out="0") and not downloads(compiled_in="0", base_out=""))
    yield "compiled: the scheduled run never downloads", not downloads(event="schedule", base_done=False, base_out="4")
    wf = os.path.join(HERE, "../../.github/workflows")
    others = []
    for n in sorted(os.listdir(wf)):
        with open(os.path.join(wf, n), encoding="utf-8") as f:
            steps = re.split(r"\n\s*- name: ", f.read().replace("\r\n", "\n"))
        if n != "nightly-ci.yml" and any("download-artifact" in s and "name: compiled-" in s for s in steps):
            others.append(n)
    yield f"compiled: no other workflow downloads base's compiled classes {others}", others == []
    yield from own_upload_cases(wf)


def artifact_steps(text):
    """{job: [("up" | "down", name or pattern or "*")]} in step order. A download with neither name nor pattern takes
    every artifact of the run: "*". Line-based (a regex reader, not a YAML parser); CRLF reads as LF."""
    out = {}
    jobs = text.replace("\r\n", "\n").split("\njobs:\n", 1)[-1]
    for block in re.split(r"\n(?=  [A-Za-z0-9_-]+:\n)", "\n" + jobs):
        job = block.strip().split(":", 1)[0]
        for step in re.split(r"\n\s*- (?=name: |uses: )", block):
            name = re.search(r"\n\s+name: ([^\n]+)", step)  # the whole line: ${{ github.sha }} holds spaces
            pattern = re.search(r"\n\s+pattern: ([^\n]+)", step)
            if "actions/upload-artifact" in step and name:
                out.setdefault(job, []).append(("up", name.group(1).strip().strip("'\"")))
            elif "actions/download-artifact" in step:
                want = (pattern or name).group(1).strip().strip("'\"") if (pattern or name) else "*"
                out.setdefault(job, []).append(("down", want))
    return out


def own_downloads(text):
    """[(job, download pattern or name, upload name)] where a job's download-artifact step could match an artifact the
    same job uploaded in an earlier step: GitHub may not serve it yet (run 51543678680, 12-24, red with no test failed).
    Matched as download-artifact does (a glob: *, ?, [!x]); ${{ ... }} stands for itself on both sides."""
    import fnmatch
    out = []
    for job, steps in artifact_steps(text).items():
        uploads = []
        for kind, x in steps:
            if kind == "up":
                uploads.append(x)
            else:
                out += [(job, x, u) for u in uploads if fnmatch.fnmatchcase(u, x)]
    return out


REPORTS = (("nightly-ci.yml", "report"), ("batch-boot.yml", "failures"))  # the two failure reports


def run_members(texts, wf):
    """wf and every workflow it calls (uses: ./.github/workflows/x.yml), recursively: the jobs of one run."""
    seen, todo = set(), [wf]
    while todo:
        n = todo.pop()
        if n in seen or n not in texts:
            continue
        seen.add(n)
        todo += re.findall(r"uses: \./\.github/workflows/([A-Za-z0-9_.-]+)", texts[n])
    return sorted(seen)


def report_misses(texts):
    """[(report workflow, workflow, failures-* name)]: an artifact named failures-* uploaded in a run that the run's
    failure report job neither downloads nor uploads itself, so its rows would be dropped (16b review B1, 12-24)."""
    import fnmatch
    out = []
    for wf, job in REPORTS:
        steps = artifact_steps(texts[wf]).get(job, [])
        downs, own = [x for k, x in steps if k == "down"], {x for k, x in steps if k == "up"}
        out += [(wf, n, u) for n in run_members(texts, wf) for s in artifact_steps(texts[n]).values() for k, u in s
                if k == "up" and u.startswith("failures-") and u not in own and not any(fnmatch.fnmatchcase(u, d) for d in downs)]
    return out


def job_steps(text, job):
    """The step blocks of one job, in order (the same line-based reading as artifact_steps)."""
    jobs = text.replace("\r\n", "\n").split("\njobs:\n", 1)[-1]
    for block in re.split(r"\n(?=  [A-Za-z0-9_-]+:\n)", "\n" + jobs):
        if block.strip().split(":", 1)[0] == job:
            return re.split(r"\n\s*- (?=name: |uses: )", block)[1:]
    return []


def own_copied(text, job="report"):
    """None when the job copies its own failures-* upload's `path` into the folder `failures.py show` reads, in a step
    before that show; else why not (16b review B3: without it the report job's own check rows are lost, silently)."""
    steps = job_steps(text, job)
    own = [s for s in steps if "actions/upload-artifact" in s and re.search(r"\n\s+name: failures-", s)]
    path = re.search(r"\n\s+path: ([^\n]+)", own[0]) if own else None
    show = [i for i, s in enumerate(steps) if re.search(r"failures\.py show (\S+)", s)]
    if not path or not show:
        return "no own failures upload with a path, or no failures.py show step"
    src, dest = path.group(1).strip(), re.search(r"failures\.py show (\S+)", steps[show[0]]).group(1)
    for s in steps[:show[0]]:
        if any(re.search(r"\bcp\b", x) and src in x and dest in x for x in s.splitlines() if not x.strip().startswith("#")):
            return None
    return f"no step before `failures.py show {dest}` copies {src} into it"


KINDS = {"part", "report", "static", "unit", "ingame", "boot"}  # every failures-* list the workflows upload (12-24)


def all_reach(texts):
    """(ok, why): every failures-* artifact reaches its run's failure report, and the reader saw every kind of list,
    so a reader that sees none proves nothing (16b review R9)."""
    miss = report_misses(texts)
    names = {u for t in texts.values() for s in artifact_steps(t).values() for k, u in s if k == "up" and u.startswith("failures-")}
    kinds = {u.split("-$")[0].split("-")[1] for u in names}
    return miss == [] and kinds >= KINDS, f"{len(names)} names, kinds {sorted(kinds)}, missed {miss}, kinds not seen {sorted(KINDS - kinds)}"


def own_upload_cases(wf):
    texts = {}
    for n in sorted(os.listdir(wf)):
        with open(os.path.join(wf, n), encoding="utf-8") as f:
            texts[n] = f.read()
    bad = [(n, *x) for n, t in texts.items() for x in own_downloads(t)]
    yield f"artifacts: no job downloads an artifact it uploaded itself {bad}", bad == []
    night = texts["nightly-ci.yml"]
    yield f"artifacts: the daily's report copies its own failures in before the report ({own_copied(night)})", own_copied(night) is None
    cp = "          if [ -d .data/failures ]; then cp -R .data/failures/. .data/all-failures/report/; fi\n"
    yield "artifacts (must fail): ... the cp line removed", cp in night and own_copied(night.replace(cp, "")) is not None
    yield "artifacts (must fail): ... also from a CRLF copy", own_copied(night.replace(cp, "").replace("\n", "\r\n")) is not None
    own_step = re.search(r"      - name: This job's own failures\n(?:        [^\n]*\n|          [^\n]*\n)+", night)
    show_step = re.search(r"      - name: Failure report\n(?:        [^\n]*\n)+", night)
    moved = night.replace(own_step.group(0), "").replace(show_step.group(0), show_step.group(0) + own_step.group(0)) if (
        own_step and show_step) else night
    yield "artifacts (must fail): ... the copy moved after the report", moved != night and own_copied(moved) is not None
    yield "artifacts (must fail): ... the cp line commented out", own_copied(night.replace(cp, cp.replace("          if ", "          # if "))) is not None
    yield "artifacts (must fail): ... a copy into another folder (.data/other/report/)", own_copied(
        night.replace(cp, cp.replace(".data/all-failures/report/", ".data/other/report/"))) is not None
    yield "artifacts: ... the real file as CRLF still copies its own failures in", own_copied(night.replace("\n", "\r\n")) is None
    ok, why = all_reach(texts)
    yield f"artifacts: every failures-* artifact of every workflow reaches the failure report ({why})", ok
    no_base = {n: t for n, t in texts.items() if n != "base.yml"}
    yield f"artifacts (must fail): a reader that sees no base.yml (no static/unit/ingame list) is no proof ({all_reach(no_base)[1]})", (
        not all_reach(no_base)[0])
    blind = {n: re.sub(r"(\n\s+pattern: )failures-[^\n]*", r"\1nothing-at-all", t) for n, t in texts.items()}
    lost = {(w, u.split("-$")[0]) for w, _, u in report_misses(blind)}
    yield (f"artifacts (must fail): with no failures download in either report, every other job's list is missed in both {sorted(lost)}",
           {("nightly-ci.yml", f"failures-{k}") for k in ("part", "static", "unit", "ingame")} <= lost
           and {("batch-boot.yml", f"failures-{k}") for k in ("part", "static", "unit", "ingame", "boot", "report")} <= lost)
    bb = texts["batch-boot.yml"]
    narrow = bb.replace("pattern: failures-*-${{ github.sha }}-${{ github.run_id }}\n          path: .data/failures",
                        "pattern: failures-part-*-${{ github.sha }}-${{ github.run_id }}\n          path: .data/failures")
    yield "artifacts (must fail): Batch boot's report narrowed to failures-part-* misses failures-boot", narrow != bb and (
        "batch-boot.yml", "failures-boot") in {(w, u.split("-$")[0]) for w, _, u in report_misses({**texts, "batch-boot.yml": narrow})}
    with open(os.path.join(HERE, "fixtures", "nightly-ci_6fe90ce63.yml"), encoding="utf-8") as f:
        real = f.read()  # main's nightly-ci.yml at the 12-24 red daily's own commit
    yield "artifacts (must fail): the real 12-24 report step (pattern failures-*) is caught", own_downloads(real) == [
        ("report", "failures-*-${{ github.sha }}-${{ github.run_id }}", "failures-report-${{ github.sha }}-${{ github.run_id }}")]
    yield "artifacts (must fail): ... also from a CRLF copy", own_downloads(real.replace("\n", "\r\n")) == own_downloads(real) != []
    part_only = real.replace("pattern: failures-*-", "pattern: failures-part-*-")
    yield "artifacts: failures-part-* alone is no own download", own_downloads(part_only) == []
    yield ("artifacts (must fail): ... but drops base.yml's failures-static/-unit/-ingame from the daily's report",
           {u.split("-$")[0] for w, _, u in report_misses({**texts, "nightly-ci.yml": part_only}) if w == "nightly-ci.yml"} >= {
               "failures-static", "failures-unit", "failures-ingame"})
    rail = {**texts, "base.yml": texts["base.yml"].replace("name: failures-static-", "name: failures-rail-")}
    yield "artifacts (must fail): a failures artifact whose name starts with r (failures-rail-*) misses the daily's report", [
        u.split("-$")[0] for w, _, u in report_misses(rail) if w == "nightly-ci.yml"] == ["failures-rail"]
    yield "artifacts: a daily run's jobs are nightly-ci's and base.yml's; Batch boot's take in both", (
        run_members(texts, "nightly-ci.yml") == ["base.yml", "nightly-ci.yml"]
        and {"base.yml", "nightly-ci.yml", "batch-boot.yml"} <= set(run_members(texts, "batch-boot.yml")))
    up = "jobs:\n  j:\n    steps:\n      - name: Up\n        uses: actions/upload-artifact@v4\n        with:\n          name: own-x\n"
    down_name = "      - name: Down\n        uses: actions/download-artifact@v4\n        with:\n          name: own-x\n"
    down_all = "      - name: Down\n        uses: actions/download-artifact@v4\n        with:\n          path: d\n"
    yield "artifacts (must fail): a download by name of its own upload", own_downloads(up + down_name) == [("j", "own-x", "own-x")]
    yield "artifacts (must fail): a download with neither name nor pattern (every artifact) after an upload", own_downloads(
        up + down_all) == [("j", "*", "own-x")]
    yield "artifacts: a download before the upload is no own download", own_downloads(
        "jobs:\n  j:\n    steps:\n" + down_name + up.split("steps:\n", 1)[1]) == []
    split = real.replace("      - name: Every failure, parts first\n", "  later:\n    needs: report\n    steps:\n      - name: Every failure, parts first\n")
    yield "artifacts: another job downloading it (after needs) is fine", "  later:\n" in split and own_downloads(split) == []


def part_cases():
    spec, pkg = ["new_boss"], ["newquest"]
    main = {"content/bosses/src/main/kotlin/New.kt": 'package org.rsmod.content.bosses.newboss\nval b = "new_boss"\n',
            Q + "newquest/New.kt": "package org.rsmod.content.quests.newquest\nclass New\n"}
    whole = {PT + "NewPlaythroughTest.kt": 'package a\nimport org.rsmod.content.quests.newquest.New\nval s = "new_boss"\nclass NewPlaythroughTest' + T}
    part = {PT + "NewRulesTest.kt": 'package a\nimport org.rsmod.content.quests.newquest.New\nval s = "new_boss"\nclass NewRulesTest' + T}
    empty = {PT + "NewHelpers.kt": "package a\nimport org.rsmod.content.quests.newquest.New\n"}
    yield "part tests: none at all is refused, for a boss and for a quest", len(part_tests.missing(spec, pkg, main)) == 2
    yield "part tests: a playthrough alone is refused", len(part_tests.missing(spec, pkg, {**main, **whole})) == 2
    yield "part tests: a test of the parts is enough", part_tests.missing(spec, pkg, {**main, **whole, **part}) == []
    yield "part tests: a helper without a test is refused", part_tests.missing([], pkg, {**main, **empty}) != []
    yield "part tests: only what main doesn't have yet counts", part_tests.new_things(
        ["content/bosses/specs/new_boss.toml", "content/bosses/specs/schema.toml", Q + "golem/More.kt", Q + "newquest/New.kt"], [Q + "golem/Golem.kt"]) == (spec, pkg)


A, B = ("m", "x.ATest"), ("m", "x.BTest")
BOT = ("content/quests", "x.BotServerTest")
with open(os.path.join(HERE, "..", "..", ".github", "workflows", "nightly-ci.yml"), encoding="utf-8") as _f:
    NIGHTLY = _f.read().replace("\r\n", "\n")


def heads(total, ks=None):
    """{ran-part-<k>: its first line} of a run whose matrix declared `total` parts, lists from parts ks (default 1..total)."""
    return {f"ran-part-{k}": f"#part\t{k}\tof\t{total}" for k in (range(1, total + 1) if ks is None else ks)}


def quiet(f, argv):
    """(f(argv), whether it said the total is never an argument), its output kept out of the log (an ::error:: line
    there would be an error annotation on the run)."""
    with contextlib.redirect_stdout(io.StringIO()) as out:
        rc = f(argv)
    return rc, "never from an argument" in out.getvalue()


def ran_once_check():
    """ran_once check through main(), on lists written to a temp folder (the source's classes stood in by the lists'
    own, so only the parts decide): [(exit 0, the line wanted is in the output, an ::error:: line)] for six good
    lists, a list without its first line, 9 lists of a declared 10, two totals."""
    import shutil
    rows = lambda k: f"m\tx.C{k}Test\t2\n"  # noqa: E731
    sets = [({k: f"#part\t{k}\tof\t6\n" for k in range(1, 7)}, "parts=6"),
            ({**{k: f"#part\t{k}\tof\t6\n" for k in range(1, 7)}, 2: ""}, "declare its part"),
            ({k: f"#part\t{k}\tof\t10\n" for k in range(1, 10)}, "declared 10 parts"),
            ({**{k: f"#part\t{k}\tof\t10\n" for k in range(1, 11)}, 3: "#part\t3\tof\t6\n"}, "2 totals")]
    out, keep = [], ran_once.expected
    try:
        for heads_, want in sets:
            d = tempfile.mkdtemp(prefix="ran-once-check-")
            for k, h in heads_.items():
                with open(os.path.join(d, f"ran-part-{k}.tsv"), "w", encoding="utf-8", newline="\n") as f:
                    f.write(h + rows(k))
            ran_once.expected = lambda repo=".", ks=tuple(heads_): {("m", f"x.C{k}Test") for k in ks}
            with contextlib.redirect_stdout(io.StringIO()) as o:
                rc = ran_once.main(["check", d])
            text = o.getvalue()
            out.append((rc == 0, want in text, "::error::" in text))
            shutil.rmtree(d, ignore_errors=True)
    finally:
        ran_once.expected = keep
    return out


def ran_once_list():
    """ran_once list, for real, into a temp folder: (the list's first line with part 4 of 10, the exit code without the
    total set, whether that run wrote a list)."""
    d = tempfile.mkdtemp(prefix="ran-once-")
    out, keep = os.path.join(d, "out", "ran-part-4.tsv"), {k: os.environ.get(k) for k in (ran_once.PART_ENV, ran_once.TOTAL_ENV)}
    try:
        os.environ.update({ran_once.PART_ENV: "4", ran_once.TOTAL_ENV: "10"})
        with contextlib.redirect_stdout(io.StringIO()):
            ran_once.main(["list", d, out])
        with open(out, encoding="utf-8") as f:
            first = f.readline()
        os.remove(out)
        os.environ.pop(ran_once.TOTAL_ENV)
        with contextlib.redirect_stdout(io.StringIO()):
            rc = ran_once.main(["list", d, out])
        return first, rc, os.path.exists(out)
    finally:
        for k, v in keep.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v
        import shutil
        shutil.rmtree(d, ignore_errors=True)
TABLE = {A: (5, {"golem"}), B: (0, set())}
CASES = [
    *((f"comments: {a[:40]!r}", uses.code_of(a).replace(" ", "") == b) for a, b in CODE),
    ("plan: main runs no tests again", plan("main", "")[0] == "main"),
    ("plan: a release with a clean daily run runs its picks", plan("integ/b1", "mode=affected tasks=1 (x)")[0] == "affected"),
    ("plan: a release follows a core change", plan("integ/b1", "mode=full (core)")[0] == "full"),
    ("plan: a release whose changes lead to nothing runs everything", plan("integ/b1", "mode=none (docs)")[0] == "full"),
    ("plan: a red daily run adds its tests to the release", plan("integ/b1", "mode=affected (x)", ("add", "daily run 7, 3 h ago, was red", sorted(RED)))[2]
     == [("content/quests", QT + "GolemPlaythroughTest", "red in the daily run 7")]),
    ("plan: a red test that no longer exists under its name runs everything", plan("integ/b1", "mode=affected (x)",
     ("add", "daily run 7, 3 h ago, was red", [("content/quests", QT + "RenamedTest")]))[0] == "full"),
    ("plan: without a daily run everything runs", plan("integ/b1", "mode=affected (x)", ("full", "none", []))[0] == "full"),
    ("plan: a worker's branch doesn't ask for the daily run", plan("feat/x", "mode=affected (x)", ("full", "none", []))[0] == "affected"),
    ("plan: a selector that says nothing is an error", plan("integ/b1", "")[0] == "error" and plan("feat/x", "boom")[0] == "error"),
    ("daily: green", rule([run(5, "success")], {})[0] == "ok"),
    ("daily: one still running doesn't hide the one before", rule([run(0, None, 2, "in_progress"), run(5, "success")], {})[0] == "ok"),
    ("daily: red tests are added", rule([run(5, "failure")], {1: (RED, 0)})[::2] == ("add", sorted(RED))),
    ("daily: a green run later ends it", rule([run(2, "success", 2), run(5, "failure")], {1: (RED, 0)})[0] == "ok"),
    ("daily: red without a failed test runs everything", rule([run(5, "failure")], {1: (set(), 0)})[0] == "full"),
    ("daily: red with tests that left no result runs everything", rule([run(5, "failure")], {1: (RED, 3)})[0] == "full"),
    ("daily: one that broke without results leaves it to the one before", [rule([run(2, "failure", 2), run(20, c)], {1: (RED, 0), 2: (None, 1)})[0] for c in ("success", "failure")] == ["ok", "add"]),
    ("daily: broken ones only, or none for 48 hours, runs everything", rule([run(2, "failure")], {1: (None, 1)})[0] == "full"
     and rule([run(49, "success")], {})[0] == "full" and rule([], {})[0] == "full"),
    ("daily: the merge that had missed it is named, with its files and the row to add", daily.missed_lines(RED, [
        ("one (#2)", "affected", {"x.Other"}, ["content/a.kt"]), ("two (#1)", "full", set(), ["b.kt"]), ("three (#0)", "affected", {QT + "GolemPlaythroughTest"}, ["c.kt"])])[1:]
     == ["  not picked for one (#2), which changed:", "    content/a.kt", "  add the file that broke it to tools/ci/must_pick.tsv:", f"    <path>\t{QT}GolemPlaythroughTest\t<this run: what broke>"]),
    ("once: each class in one part", ran_once.problems({"p1": {A}, "p2": {B}}, 2) == []),
    ("once: a class in two parts, a missing part and an empty part are found", [len(ran_once.problems(p, 2)) for p in ({"p1": {A}, "p2": {A, B}}, {"p1": {A}}, {"p1": {A}, "p2": set()})] == [1, 1, 1]),
    ("once: a test file that no part ran is named", ran_once.problems({"p1": {A}, "p2": {("m", "x.C")}}, 2, {A, B, ("m", "x.C")}) == ["x.BTest (m) ran in no part"]),
    ("once: a class that ran but that the search doesn't see is named", len(ran_once.problems({"p1": {A}, "p2": {B}}, 2, {A})) == 1),
    ("once: a class without a test that ran is red, but for the listed ones", [len(ran_once.switched_off({"p1": {A: 2, B: n, BOT: 0}})) for n in (1, 0)] == [0, 1]),
    ("once: two classes in one file are two", ran_once.classes_of(
        "package x\n\ninternal class ATest(x: Int) : Base() {\n    @Test\n    fun a() {}\n}\n\nclass Helper {\n    fun b() {}\n}\n\n@Tag(\"x\")\nclass BTest {\n"
        "    @ParameterizedTest\n    fun c() {}\n    class Inner {\n        @Test\n        fun d() {}\n    }\n}\n\nabstract class Base {\n    @Test\n    fun e() {}\n}\n") == ["ATest", "BTest"]),
    # Ten parts, step 1 (12-24): the number of parts is the run's own, from each list's first line, 6 or 10.
    ("once: 6 lists declaring 6, and 10 declaring 10, are the run's total", [ran_once.declared(heads(n)) for n in (6, 10)] == [(6, []), (10, [])]),
    ("once (must-fail): the matrix declared 10 parts but 9 lists came", ran_once.declared(heads(10, range(1, 10)))[0] is None
     and "declared 10 parts, but lists came from parts [1, 2, 3, 4, 5, 6, 7, 8, 9]" in ran_once.declared(heads(10, range(1, 10)))[1][0]),
    ("once (must-fail): parts=7 (7 lists declaring 7) is no allowed total", ran_once.declared(heads(7)) == (None, ["the matrix declared 7 parts, not one of 6/10"])),
    ("once (must-fail): two totals, a list without its line, a list whose line names another part, a gap",
     [ran_once.declared(h)[0] for h in (dict(heads(10), **{"ran-part-3": "#part\t3\tof\t6"}), dict(heads(6), **{"ran-part-2": "m\tx.ATest\t2"}),
                                        dict(heads(6), **{"ran-part-2": "#part\t5\tof\t6"}), heads(6, [1, 2, 3, 5, 6, 7]))] == [None] * 4),
    ("once (must-fail): a class in two parts of a ten-part run is still found", ran_once.problems({f"ran-part-{k}": ({A, B} if k == 4 else {A} if k == 9 else {("m", f"x.C{k}")})
                                                                                                 for k in range(1, 11)}, 10)[-1] == "x.ATest (m) ran in 2 parts: ran-part-4, ran-part-9"),
    ("once (must-fail): the total from an argument instead of the run: check <folder> <n> is refused, before anything is read",
     quiet(ran_once.main, ["check", "/nonexistent-ran-once", "6"]) == (2, True)
     and quiet(ran_once.main, ["check", "/nonexistent-ran-once", "10"]) == (2, True)),
    ("once: check through main() on real lists: six good ones say parts=6; no first line, 9 of 10, two totals are red",
     ran_once_check() == [(True, True, False), (False, True, True), (False, True, True), (False, True, True)]),
    ("once: a part's list starts with its part and the matrix's total; no total set is an error, no list",
     ran_once_list() == ("#part\t4\tof\t10\n", 2, False)),
    ("once: wiring: each part's list takes its index and the matrix's own total; check takes no number",
     'RAN_ONCE_PART: ${{ matrix.shard }}' in NIGHTLY and 'RAN_ONCE_TOTAL: ${{ strategy.job-total }}' in NIGHTLY
     and "ran_once.py check ci-xml/.data/integ\n" in NIGHTLY and "ran_once.py check ci-xml/.data/integ " not in NIGHTLY),
    ("picked: exactly the picks ran", bc.picked_problems({A, B}, {A: (2, 0, 5), B: (1, 0, 0)}, {A}) == ([], [])),
    ("picked: a class whose every test is switched off did not run", len(bc.picked_problems({A, B}, {A: (2, 0, 5), B: (2, 2, 0)}, {A})[0]) == 1),
    ("picked: a listed one may be off beside one that ran, but not alone", [len(bc.picked_problems(p, {k: r for k, r in {A: (2, 0, 5), BOT: (1, 1, 0)}.items() if k in p}, {A})[0])
     for p in ({A, BOT}, {BOT})] == [0, 1]),
    ("picked: one that left no result, ran unasked, ran nothing or lost its traces is red", [len(bc.picked_problems(p, r, {A})[0]) for p, r in (
        ({A, B}, {A: (2, 0, 5)}), ({A}, {A: (2, 0, 5), B: (1, 0, 0)}), ({B}, {B: (0, 0, 0)}), ({A}, {A: (2, 0, 0)}))] == [1, 1, 1, 1]),
    ("picked: quests judged are those a pick plays in full, and a changed one no table knows", bc.judged_quests({A, B}, TABLE, [Q + "brandnew/X.kt", Q + "framework/Y.kt"]) == {"golem", "brandnew"}),
    ("picked: a quest of which only a part was picked is not judged", bc.judged_quests({B}, TABLE, [Q + "golem/X.kt"]) == set()),
    ("core list: every row has a reason, and the three limits are there", len(at.core_paths()) > 10 and at.limits()["hub"] >= 2 and 0 < at.limits()["large"] < 1),
    ("core list: what divides, starts, repeats and feeds the tests of a full run is on it",
     {"tools/ci/" + x for x in ("integ_shard.sh", "parts.py", "compiled.py", "gradle_tests.sh", "gradle_retry.sh", "ran_once.py")} <= {p for p, _ in at.core_paths()}),
    ("core list: every entry exists", [p for p, _ in at.core_paths() if not os.path.exists(os.path.join(HERE, "..", "..", p))] == []),
]


def runner_parts():
    """full_runner.py on a quest of several parts, with the real quest list and made-up traces. #357's release run 50676418946
    picked only Awowogei's playthrough of Recipe for Disaster, and a boss test set Sir Amik's part up (ForceState): the other
    parts must count as not run, but only in a run of picked tests."""
    root = os.path.join(HERE, "..", "..")

    def judge(lines, only):
        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "TEST-x.RfdTest.xml"), "w", encoding="utf-8") as f:
                f.write("".join(f"QH-TRACE\t{x}\n" for x in lines))
            r = subprocess.run([sys.executable, "-I", "tools/ci/full_runner.py", "--trace", d, "--out", os.path.join(d, "out.tsv"),
                                *(["--only", only] if only is not None else [])], cwd=root, capture_output=True, text=True)
            rows = {}
            if os.path.exists(os.path.join(d, "out.tsv")):
                rows = {x.split("\t")[1]: x.split("\t")[5].strip() for x in open(os.path.join(d, "out.tsv"), encoding="utf-8").readlines()[1:]}
            return r.returncode, r.stdout, rows

    played = ["Freeing King Awowogei\t0\t50\tNpcOp", "Freeing Sir Amik Varze\t0\t10\tForceState"]
    rc, out, rows = judge(played, "recipefordisaster")
    yield ("full runner: picked, one part played and one only set up: the others were not run",
           rc == 0 and "NEW GAP" not in out and rows.get("Freeing King Awowogei") == "yes"
           and rows.get("Freeing Sir Amik Varze") == rows.get("Freeing Evil Dave") == "not-run")
    rc, out, rows = judge(played, None)
    yield ("full runner: the same in the full run: a part that didn't run is a gap",
           "NEW GAP recipefordisaster" in out and rows.get("Freeing Evil Dave") == "no" and rows.get("Freeing Sir Amik Varze") == "no")
    rc, out, rows = judge(played + ["Freeing Evil Dave\t0\t1\tNpcOp"], "recipefordisaster")
    yield ("full runner: picked, a part that was started but stops early is still a gap",
           rc == 1 and "NEW GAP recipefordisaster" in out and rows.get("Freeing Evil Dave") == "no")
    rc, out, rows = judge(["Freeing Sir Amik Varze\t0\t10\tForceState"], "recipefordisaster")
    yield ("full runner: picked, a quest of several parts with nothing played, only set up, is still a gap",
           rc == 1 and "NEW GAP recipefordisaster" in out and rows.get("Freeing Sir Amik Varze") == "no")
    rc, out, rows = judge(["Cook's Assistant\t0\t1\tForceState"], "cooksassistant")
    yield ("full runner: picked, a quest of one part that its tests didn't play, or only set up, is still a gap",
           rc == 1 and "NEW GAP cooksassistant" in out and rows.get("Cook's Assistant") == "no"
           and judge([], "cooksassistant")[2].get("Cook's Assistant") in ("no", None))


def short_cases(d):
    """short_release.py: what lets a release skip its release run (Ryan 2026-12-20), on a real little repo for the merges."""
    import short_release as sr
    core = [("engine/", "core"), ("api/testing/", "harness"), ("build.gradle.kts", "build")]
    ok_files = [("content/quests/src/main/kotlin/x/Golem.kt", 5, 1), (PT + "GolemPlaythroughTest.kt", 9, 0)]
    yield ("short: a quest and its playthrough test need no release run", sr.blocked(ok_files, core) == [])
    # tools-only (#1531): the prune fix's own diff, with the real list
    import tools_only
    prune = [("tools/ci/branch_prune.py", 25, 2), ("tools/ci/branch_prune_test.py", 43, 2)]
    yield ("short tools-only: a diff the list calls tools is not blocked",
           sr.blocked(prune, core, None, None, tools_only.classify) == [])
    yield ("short tools-only: the same diff without the reader is blocked as before",
           [p for p, _ in sr.blocked(prune, core)] == ["tools/ci/branch_prune.py", "tools/ci/branch_prune_test.py"])
    for extra, what in ((("tools/ci/affected_tests.py", 1, 0), "a full row"), (("tools/ci/new_tool.py", 1, 0), "a new file"),
                        (("content/quests/src/main/kotlin/x/Golem.kt", 1, 0), "a game file"),
                        (("tools/ci/sweeps.tsv", 1, 0), "sweeps.tsv")):
        got = [p for p, _ in sr.blocked(prune + [extra], core, None, lambda: ["no"], tools_only.classify)]
        yield (f"short tools-only: with {what} beside it every rule stands", got[:2] == ["tools/ci/branch_prune.py",
               "tools/ci/branch_prune_test.py"])
    yield ("short tools-only: a reader that says full changes nothing", [p for p, _ in sr.blocked(
           prune, core, None, None, lambda ps: ("full", [(ps[0], "x")]))] == [p for p, _, _ in prune])
    yield ("short tools-only: an empty diff is not tools-only", sr.blocked([], core, None, None, lambda ps: ("tools", [])) == [])
    src = open(sr.__file__, encoding="utf-8").read()
    yield ("short tools-only: check() hands blocked() the real reader",
           "blocked(changed, at.core_paths(), rules, sweeps, tools_only.classify)" in src)
    yield ("short: core, harness, build, CI, gates and in-game helper code each need it", [p for p, _ in sr.blocked([
        ("engine/a/B.kt", 1, 0), ("api/testing/T.kt", 1, 0), ("build.gradle.kts", 1, 0), (".github/workflows/x.yml", 1, 0),
        ("tools/ci/x.py", 1, 0), ("tools/rail/x.sh", 1, 0), ("tools/quest-check/x.py", 1, 1), ("tools/quests/x.py", 1, 0),
        (PT + "PlaythroughRunner.kt", 1, 0), ("content/bosses/src/integration/kotlin/x/FightHelp.kt", 1, 0)], core)] == [
        "engine/a/B.kt", "api/testing/T.kt", "build.gradle.kts", ".github/workflows/x.yml", "tools/ci/x.py", "tools/rail/x.sh",
        "tools/quest-check/x.py", "tools/quests/x.py", PT + "PlaythroughRunner.kt", "content/bosses/src/integration/kotlin/x/FightHelp.kt"])
    yield ("short: a quest gate's list that only lost rows is no gate change; one that grew, or a binary, is",
           [p for p, _ in sr.blocked([("tools/quest-check/a_baseline.tsv", 0, 3), ("tools/quest-check/b_baseline.tsv", 1, 3),
                                      ("tools/quest-check/c.tsv", None, None), ("tools/ci/d_baseline.txt", 0, 2),
                                      ("content/quests/src/integration/resources/e-baseline.txt", 0, 4),
                                      ("content/quests/src/integration/resources/f-baseline.txt", 2, 4),
                                      ("content/quests/src/integration/resources/npc-reach-allowlist.tsv", 0, 1),
                                      ("tools/quest-check/kotlin_talk_allow.tsv", 0, 2)], core)]
           == ["tools/quest-check/b_baseline.tsv", "tools/quest-check/c.tsv", "tools/ci/d_baseline.txt",
               "content/quests/src/integration/resources/f-baseline.txt"])
    yield ("short: a truth or reference list that lost rows is a gate change: the gate it feeds gets weaker", [p for p, _ in sr.blocked([
        ("tools/quest-check/client_shared_vars.txt", 0, 1), ("tools/quest-check/qh_steps.tsv", 0, 3),
        ("tools/quest-check/quest_end_states.tsv", 0, 1), ("tools/quest-check/qh_allow_grandfathered.tsv", 0, 1),
        ("content/quests/src/integration/resources/quest-data.tsv", 0, 1)], core)] == [
        "tools/quest-check/client_shared_vars.txt", "tools/quest-check/qh_steps.tsv", "tools/quest-check/quest_end_states.tsv",
        "tools/quest-check/qh_allow_grandfathered.tsv", "content/quests/src/integration/resources/quest-data.tsv"])
    trees = {"a1": "T", "a2": "T", "b": "U"}

    WHAT = {}  # run id -> what it ran (its WHAT line); runs are (sha, status, conclusion, start minute, end minute, what)
    FULL, SMALL, MOD = ":q:integration|*ATest*,*BTest*", ":q:integration|*ATest*", ":q:integration|"

    def runs_of(*runs):
        out = []
        for i, (s, st, c, a, b, *w) in enumerate(runs):
            WHAT[i] = w[0] if w else FULL
            out.append({"databaseId": i, "headSha": s, "status": st, "conclusion": c, "attempt": 1,
                        "createdAt": f"2026-12-23T10:{a:02d}:00Z", "updatedAt": f"2026-12-23T10:{b:02d}:00Z"})
        return out

    def verdict(*runs, units=True):
        u = (lambda r: sr.run_units("focused-integ.yml", WHAT.get(r["databaseId"]))) if units else None
        return sr.run_verdict(runs_of(*runs), trees.get, "T", u)[0]
    yield ("short runs: green on the same files, also on a twin commit; a red cleared by a later covering green", [
        verdict(("a1", "completed", "success", 0, 5)),
        verdict(("a1", "completed", "failure", 0, 5), ("a2", "completed", "success", 6, 9)),
        verdict(("a1", "completed", "cancelled", 0, 5), ("a1", "completed", "success", 6, 9)),
        verdict(("b", "completed", "failure", 0, 5), ("a1", "completed", "success", 6, 9)),
        verdict(("a1", "completed", "failure", 0, 5, SMALL), ("a2", "completed", "success", 6, 9, MOD))] == [True] * 5)
    yield ("short runs: a red stands: newer than the green, an older red with another filter, a green that started "
           "before the red ended, an unreadable red; none, only cancelled or other files is not green", [
        verdict(("a1", "completed", "success", 0, 5), ("a1", "completed", "failure", 6, 9)),
        verdict(("a2", "completed", "failure", 0, 5, FULL), ("a1", "completed", "success", 6, 9, SMALL)),
        verdict(("a2", "completed", "timed_out", 0, 8), ("a1", "completed", "success", 6, 9)),
        verdict(("a2", "completed", "failure", 0, 5, "junk"), ("a1", "completed", "success", 6, 9)),
        verdict(("a1", "completed", "failure", 0, 5), ("a2", "completed", "success", 6, 9), units=False),
        verdict(), verdict(("a1", "completed", "cancelled", 0, 5)), verdict(("b", "completed", "success", 0, 5)),
        verdict(("x", "completed", "success", 0, 5))] == [False] * 9)
    yield ("short runs: a run on the same files still queued or running waits, also beside a green one (half still running)", [
        verdict(("a1", "in_progress", None, 6, 9), ("a2", "completed", "success", 0, 5)),
        verdict(("a1", "queued", None, 6, 9), ("a2", "completed", "success", 0, 5)),
        verdict(("b", "in_progress", None, 6, 9), ("a2", "completed", "success", 0, 5))] == [False, False, True])
    rerun = runs_of(("a1", "completed", "cancelled", 0, 9), ("a2", "completed", "success", 1, 5))
    rerun[0]["attempt"] = 2
    yield ("short runs: a red attempt under a cancelled rerun stands; a cancelled one under it says nothing", [
        sr.run_verdict(rerun, trees.get, "T", lambda r: sr.run_units("focused-integ.yml", WHAT.get(r["databaseId"])),
                       lambda rid, n: "failure")[0],
        sr.run_verdict(rerun, trees.get, "T", lambda r: sr.run_units("focused-integ.yml", WHAT.get(r["databaseId"])),
                       lambda rid, n: "cancelled")[0]] == [False, True])
    yield ("short runs: strict units: the same quests, warm-up and seeds, or all quests", [
        sr.covers(sr.run_units("strict-quests.yml", "A,B|1|2|3"), sr.run_units("strict-quests.yml", "A|1|2|3")),
        sr.covers(sr.run_units("strict-quests.yml", "A|1|2|3"), sr.run_units("strict-quests.yml", "A,B|1|2|3")),
        sr.covers(sr.run_units("strict-quests.yml", "A|1|2|3"), sr.run_units("strict-quests.yml", "A|1|9|3")),
        sr.covers(sr.run_units("strict-quests.yml", "A|1|2|3"), sr.run_units("strict-quests.yml", "|1|2|3"))]
        == [False, True, False, True])

    def page_api(days):
        """A fake REST list: {day: [run, ..]}; a day may be "fail" or a number of extra runs GitHub claims."""
        import json as _json

        def api(path):
            q = dict(x.split("=", 1) for x in path.split("?", 1)[1].split("&"))
            rows = days.get(q["created"], [])
            if rows == "fail":
                raise RuntimeError("gh api: HTTP 502")
            extra = 0
            if isinstance(rows, int):
                rows, extra = [], rows
            n, per = int(q["page"]), int(q["per_page"])
            return _json.dumps({"total_count": len(rows) + extra, "workflow_runs": rows[(n - 1) * per:n * per]})
        return api
    import datetime as _dt
    now = _dt.datetime(2026, 12, 23, 12, tzinfo=_dt.timezone.utc)
    row = lambda i: {"id": i, "head_sha": "a1", "status": "completed", "conclusion": "success",  # noqa: E731
                     "created_at": "2026-12-20T10:00:00Z", "updated_at": "2026-12-20T10:05:00Z", "head_commit": {"tree_id": "T"}}

    def raised(fn):
        try:
            fn()
        except RuntimeError as e:
            return str(e)
        return ""
    yield ("short runs: the list reads every day of 21, all pages, and raises for a failing day, a short one or the cap", [
        len(sr.runs_of("focused-integ.yml", now, page_api({"2026-12-20": [row(i) for i in range(250)]}))),
        "502" in raised(lambda: sr.runs_of("focused-integ.yml", now, page_api({"2026-12-10": "fail"}))),
        "gave" in raised(lambda: sr.runs_of("focused-integ.yml", now, page_api({"2026-12-11": 3}))),
        "at most" in raised(lambda: sr.runs_of("focused-integ.yml", now, page_api({"2026-12-12": [row(i) for i in range(1000)]})))]
        == [250, True, True, True])
    sel = ["ATest", "BTest", "StrictQuestReportTest", "Helper"]
    yield ("short 5: every picked class in the focused results, run and green; a switched-off one may be missing", [
        sr.coverage_problems("affected", sel, {"ATest": (2, 0), "BTest": (1, 0)}),
        sr.coverage_problems("none", sel, None)] == [[], []])
    yield ("short 5: a narrow green run, a red class, mode=full or unreadable results: not short", all([
        sr.coverage_problems("affected", sel, {"ATest": (2, 0)}), sr.coverage_problems("affected", sel, {"ATest": (2, 0), "BTest": (1, 1)}),
        sr.coverage_problems("full", sel, {"ATest": (2, 0), "BTest": (1, 0)}), sr.coverage_problems("affected", sel, None)]))
    yield ("short 5: the reason names the missing class", "BTest" in sr.coverage_problems("affected", sel, {"ATest": (2, 0)})[0])
    yield ("short: decide adds rule 5's reasons", sr.decide([], [], [], [("release", "focused-integ.yml", True, "")],
                                                           ("ok", "", []), ["narrow"]) == (False, ["narrow"]))
    good = [("release", "focused-integ.yml", True, ""), ("item", "strict-quests.yml", True, "")]
    daily_ok = ("ok", "daily run 1, 5 h ago, was green", [])
    yield ("short: everything green", sr.decide([], [], [], good, daily_ok) == (True, []))
    yield ("short: not with a red or missing run, a hand-made merge, a commit of its own, a gate file, or nothing to judge", [
        sr.decide([], [], [], good + [("item", "strict-quests.yml", False, "red")], daily_ok)[0], sr.decide(["merge x"], [], [], good, daily_ok)[0],
        sr.decide([], ["own commit"], [], good, daily_ok)[0], sr.decide([], [], [("tools/ci/x.py", "CI")], good, daily_ok)[0],
        sr.decide([], [], [], [], daily_ok)[0]] == [False] * 5)
    yield ("short: not unless the newest daily run is green", [sr.decide([], [], [], good, r)[0] for r in (
        ("add", "red", [("m", "x.ATest")]), ("full", "none in 48 hours", []))] == [False, False])
    yield ("short: the newest finished daily run decides, and must be green and less than 48 hours old", [
        sr.daily_green([run(5, "success")], NOW)[0], sr.daily_green([run(0, None, 2, "in_progress"), run(5, "success")], NOW)[0],
        sr.daily_green([run(5, "failure")], NOW)[0], sr.daily_green([run(2, "failure", 2), run(5, "success")], NOW)[0],
        sr.daily_green([run(49, "success")], NOW)[0], sr.daily_green([], NOW)[0], sr.daily_green([run(3, "cancelled")], NOW)[0]]
        == [True, True, False, False, False, False, False])
    yield ("plan: a release whose short runs passed is short, whatever its picks", [
        plan_short("integ/b1", "mode=affected (x)", True)[0], plan_short("integ/b1", "mode=full (large)", True)[0]] == ["short", "short"])
    yield ("plan: not short when they didn't, nor off a release, nor with a red daily run", [
        plan_short("integ/b1", "mode=affected (x)", False)[0], plan_short("feat/x", "mode=affected (x)", True)[0], plan_short("main", "", True)[0],
        plan_short("integ/b1", "mode=affected (x)", True, ("add", "daily run 7, 3 h ago, was red", sorted(RED)))[0]] == ["affected", "affected", "main", "affected"])

    # The merges, on a real repo: main, an item merged clean, an item whose conflict was resolved by hand, a commit of its own.
    def g(*a):
        return subprocess.run(["git", *a], cwd=d, capture_output=True, text=True, check=True).stdout.strip()
    g("init", "-q", "-b", "main")
    g("config", "user.email", "t@t")
    g("config", "user.name", "t")
    with open(os.path.join(d, "a.txt"), "w") as f:
        f.write("one\n")
    g("add", "-A")
    g("commit", "-qm", "main")
    main_sha = g("rev-parse", "HEAD")

    def item(name, text):
        """An item branch off main: a file of its own (text None), or a changed a.txt."""
        g("checkout", "-q", "-b", name, main_sha)
        with open(os.path.join(d, "a.txt" if text else name + ".txt"), "w") as f:
            f.write(text or name)
        g("add", "-A")
        g("commit", "-qm", name)
        return g("rev-parse", "HEAD")
    clean, c1, c2 = item("clean", None), item("c1", "two\n"), item("c2", "three\n")
    g("checkout", "-q", "-b", "rel", main_sha)
    g("merge", "-q", "--no-ff", "--no-edit", clean)
    good_line = g("rev-parse", "HEAD")
    g("merge", "-q", "--no-ff", "--no-edit", c1)
    subprocess.run(["git", "merge", "-q", "--no-ff", "--no-edit", c2], cwd=d, capture_output=True)
    with open(os.path.join(d, "a.txt"), "w") as f:
        f.write("two and three\n")
    g("commit", "-qam", "resolved by hand")
    hand = g("rev-parse", "HEAD")
    with open(os.path.join(d, "own.txt"), "w") as f:
        f.write("x")
    g("add", "-A")
    g("commit", "-qm", "own")
    own = g("rev-parse", "HEAD")
    cwd = os.getcwd()
    os.chdir(d)
    try:
        r_good, r_hand, r_own = (sr.line_of(main_sha, x) for x in (good_line, hand, own))
    finally:
        os.chdir(cwd)
    yield ("short: the items are the merge parents not on main; a clean line has no issue", r_good == ([], [], [clean]))
    yield ("short: a conflict resolved by hand is found", len(r_hand[1]) == 1 and hand[:9] in r_hand[1][0] and sorted(r_hand[2]) == sorted([clean, c1, c2]) and r_hand[0] == [])
    yield ("short: a commit of its own on the release line is found", len(r_own[0]) == 1 and own[:9] in r_own[0][0])
    yield from short_rows_cases(d)


def short_rows_cases(d):
    """Rule 2b (Ryan 2026-12-23): an exception row for this release's own boss or quest, named by a trailer, needs no release run."""
    import short_release as sr
    anim, stage = "tools/quest-check/npc_anim_skeletons_allow.tsv", "tools/quest-check/stage_invisible_baseline.tsv"
    qh = "tools/quest-check/qh_semantic_allow.tsv"
    subj = {"npc": {"duke_sucellus_awake"}, "quest": {"Curse of the Empty Lord"}, "quest_dir": {"curseoftheemptylord"}}
    duke = "duke_sucellus_awake\tdeath_anim\tno frame data on his rig"
    cotel = "Curse of the Empty Lord\t0\t3036,3708,0\tnearest=x d=3\tQH-MISMATCH: QH files the later ghosts at Valdez's tile"
    trailer = [f"Duke\n\nBaseline-Grow: {anim}: duke_sucellus_awake | death_anim: no frame data on his rig, estimate 5"]
    yield ("short 2b: a row for this release's boss, named by a trailer, needs no release run",
           sr.rows_verdict(anim, [duke], subj, trailer) == [])
    yield ("short 2b: a quest row by its name, and a quest-package row by its package",
           [sr.rows_verdict(stage, [cotel], subj, [f"x\n\nBaseline-Grow: {stage}: Curse of the Empty Lord | 0 | 3036,3708,0: QH files them at Valdez"]),
            sr.rows_verdict(qh, ["curseoftheemptylord\tMEANING-MISMATCH\t1->2\twhy"], subj,
                            [f"s\n\nBaseline-Grow: {qh}: curseoftheemptylord | MEANING-MISMATCH | 1->2: two npcs share a handler"])] == [[], []])
    must_fail = {
        "another boss": sr.rows_verdict(anim, ["vardorvis\tdeath_anim\tx"], subj, [f"s\n\nBaseline-Grow: {anim}: vardorvis | death_anim: a reason long enough"]),
        "a quest not in the release": sr.rows_verdict(stage, ["Cold War\t10\t1,1,0\tx"], subj, [f"s\n\nBaseline-Grow: {stage}: Cold War | 10 | 1,1,0: a reason long enough"]),
        "no trailer": sr.rows_verdict(anim, [duke], subj, ["Duke Sucellus on the template"]),
        "a trailer naming the list only (the old form)": sr.rows_verdict(anim, [duke], subj, [f"s\n\nBaseline-Grow: {anim}: duke's death anim, no frames"]),
        "a trailer for another key": sr.rows_verdict(anim, [duke], subj, [f"s\n\nBaseline-Grow: {anim}: duke_sucellus: no frame data on his rig"]),
        "a trailer with no reason": sr.rows_verdict(anim, [duke], subj, [f"s\n\nBaseline-Grow: {anim}: duke_sucellus_awake | death_anim: ok"]),
        # These three name the row exactly, so only the wildcard or empty-column check can refuse them.
        "a wildcard npc": [x for x in sr.rows_verdict(anim, ["duke_*\tdeath_anim\tx"], {"npc": {"duke_*"}},
                                                      [f"s\n\nBaseline-Grow: {anim}: duke_* | death_anim: a reason long enough"]) if "wildcard" in x],
        "a wildcard in an exact column (any value of the quest)": [x for x in sr.rows_verdict(
            stage, ["Curse of the Empty Lord\t*\t3036,3708,0\tx"], subj,
            [f"s\n\nBaseline-Grow: {stage}: Curse of the Empty Lord | * | 3036,3708,0: a reason long enough"]) if "wildcard" in x],
        "an empty exact column": [x for x in sr.rows_verdict(stage, ["Curse of the Empty Lord\t0\t\tx"], subj,
                                                             [f"s\n\nBaseline-Grow: {stage}: Curse of the Empty Lord | 0 | : a reason long enough"])
                                  if "has no column" in x],
        "an unknown list": sr.rows_verdict("tools/quest-check/oplabel_allow.tsv", ["duke_sucellus_awake\tx"], subj,
                                           [f"s\n\nBaseline-Grow: tools/quest-check/oplabel_allow.tsv: duke_sucellus_awake: a reason long enough"]),
        "a list that grew with no row read": sr.rows_verdict(anim, [], subj, trailer),
        "a trailer naming the key alone (R1)": sr.rows_verdict(anim, [duke], subj,
                                                         [f"s\n\nBaseline-Grow: {anim}: duke_sucellus_awake: no frame data on his rig"]),
        "four rows of one quest, one trailer line (R1)": sr.rows_verdict(
            stage, [f"Curse of the Empty Lord\t{v}\t3036,3708,0\tx" for v in (0, 10, 20, 30)], subj,
            [f"s\n\nBaseline-Grow: {stage}: Curse of the Empty Lord | 0 | 3036,3708,0: a reason long enough"]),
        "two rows with the same id, one trailer line (a line names one row)": sr.rows_verdict(anim, [duke, duke + " again"], subj, trailer),
        "the trailer in the subject line (R6)": sr.rows_verdict(anim, [duke], subj,
                                                          [f"Baseline-Grow: {anim}: duke_sucellus_awake | death_anim: no frame data on his rig"]),
        "the trailer line in the body, not the last paragraph (R6)": sr.rows_verdict(
            anim, [duke], subj, [f"s\n\nBaseline-Grow: {anim}: duke_sucellus_awake | death_anim: no frame data on his rig\n\nCo-Authored-By: x"]),
        "one good row and one for another boss": sr.rows_verdict(anim, [duke, "vardorvis\tdeath_anim\tx"], subj,
                                                                 trailer + [f"s\n\nBaseline-Grow: {anim}: vardorvis | death_anim: a reason long enough"]),
    }
    yield ("short 2b must fail: " + ", ".join(k for k, v in must_fail.items() if not v) if any(not v for v in must_fail.values())
           else "short 2b must fail: another boss, a quest not in the release, no trailer, the old trailer form, another key, no reason, "
                "wildcards, an empty column, an unknown list, no row, one bad row of two, the key alone, one line for four rows, "
                "the trailer outside the trailer block", all(must_fail.values()))
    yield ("short 2b: four rows of one quest, a trailer line for each, pass",
           sr.rows_verdict(stage, [f"Curse of the Empty Lord\t{v}\t3036,3708,0\tx" for v in (0, 10, 20, 30)], subj,
                           ["s\n\n" + "\n".join(f"Baseline-Grow: {stage}: Curse of the Empty Lord | {v} | 3036,3708,0: a reason long enough"
                                                  for v in (0, 10, 20, 30))]) == [])
    core = [("engine/", "core")]
    yield ("short 2b: blocked() asks the rule only for a grown quest-gate exception list; a script, a truth list or a list outside "
           "tools/quest-check stays blocked", [p for p, _ in sr.blocked([
               (anim, 1, 0), (stage, 2, 2), ("tools/quest-check/npc_anim_skeletons.py", 1, 0), ("tools/quest-check/qh_steps.tsv", 1, 0),
               ("content/quests/src/integration/resources/npc-reach-allowlist.tsv", 1, 0), ("tools/ci/x_baseline.txt", 1, 0)],
               core, lambda p: [])] == [
               "tools/quest-check/npc_anim_skeletons.py", "tools/quest-check/qh_steps.tsv",
               "content/quests/src/integration/resources/npc-reach-allowlist.tsv", "tools/ci/x_baseline.txt"])
    yield ("short 2b: the rule's reasons are blocked()'s", sr.blocked([(anim, 1, 0)], core, lambda p: ["another boss"]) == [(anim, "another boss")])
    yield ("short 2b: without the rule a grown list stays blocked", [p for p, _ in sr.blocked([(anim, 1, 0)], core)] == [anim])

    # subjects(): what the release changes, read at the release.
    files = {
        "content/bosses/specs/duke_sucellus.toml": '[npc]\nmain = "duke_sucellus_awake"\nvariants = ["duke_sucellus_asleep"]\n',
        "content/bosses/specs/schema.toml": '[npc]\nmain = "schema_npc"\n',
        "content/quests/specs/curse_of_the_empty_lord.toml": 'name = "Curse of the Empty Lord"\n',
        "content/quests/src/main/kotlin/org/rsmod/content/quests/curseoftheemptylord/CotEL.kt": 'const val SPEC = "curse_of_the_empty_lord"\n',
        "content/quests/src/main/kotlin/org/rsmod/content/quests/ruffsituation/Ruff.kt": '    QuestDef(\n        name = "A Ruff Situation",\n',
        "content/quests/src/main/kotlin/org/rsmod/content/quests/coldwar/ColdWar.kt": '        name = "Cold War",\n',
        "content/quests/src/main/kotlin/org/rsmod/content/quests/framework/Q.kt": '        name = "Framework",\n',
        "content/quests/src/main/resources/org/rsmod/content/quests/ruffsituation/a_ruff_situation.dialogue": "dog: woof\n",
        "content/bosses/specs/vardorvis.toml": '# tuned\n[npc]\nmain = "vardorvis"\n',
        "content/quests/src/main/kotlin/org/rsmod/content/quests/coldwar/Note.kt": "// a new comment\n",
        "content/quests/src/main/kotlin/org/rsmod/content/quests/ragandboneman/RagI.kt": 'name = "Rag and Bone Man I",\n',
        "content/quests/src/main/kotlin/org/rsmod/content/quests/ragandboneman/RagII.kt": 'name = "Rag and Bone Man II",\n',
    }
    base_files = {
        "content/bosses/specs/duke_sucellus.toml": '[npc]\nmain = "duke_sucellus_awake"\n',
        "content/bosses/specs/schema.toml": '[npc]\nmain = "old"\n',
        "content/quests/src/main/resources/org/rsmod/content/quests/ruffsituation/a_ruff_situation.dialogue": "dog: grr\n",
        "content/bosses/specs/vardorvis.toml": '[npc]\nmain = "vardorvis"\n',
        "content/quests/src/main/kotlin/org/rsmod/content/quests/ragandboneman/RagII.kt": 'name = "Rag and Bone Man II",\n// old\n',
    }

    def under(prefix):
        return sorted(p for p in files if p.startswith(prefix))
    got = sr.subjects(["content/bosses/specs/duke_sucellus.toml", "content/bosses/specs/schema.toml",
                       "content/quests/specs/curse_of_the_empty_lord.toml",
                       "content/quests/src/main/resources/org/rsmod/content/quests/ruffsituation/a_ruff_situation.dialogue",
                       "content/quests/src/main/kotlin/org/rsmod/content/quests/framework/Q.kt"], files.get, under, base_files.get)
    yield ("short 2b: subjects are the changed boss specs' npcs (not schema.toml), the changed quests' names and packages "
           "(by a resource file too, and a spec's loader), never framework",
           got == {"npc": {"duke_sucellus_awake", "duke_sucellus_asleep"}, "quest": {"Curse of the Empty Lord", "A Ruff Situation"},
                   "quest_dir": {"curseoftheemptylord", "ruffsituation"}})
    r2 = sr.subjects(["content/bosses/specs/vardorvis.toml", "content/quests/src/main/kotlin/org/rsmod/content/quests/coldwar/Note.kt"],
                     files.get, under, base_files.get)
    yield ("short 2b (R2): a comment added to a boss spec or a quest package owns nothing", r2 == {"npc": set(), "quest": set(), "quest_dir": set()})
    r3 = sr.subjects(["content/quests/src/main/kotlin/org/rsmod/content/quests/ragandboneman/RagI.kt"], files.get, under, base_files.get)
    yield ("short 2b (R2): a package that declares two quests owns neither", r3 == {"npc": set(), "quest": set(), "quest_dir": set()})

    # On a real repo: the rows and the trailers come from the diff and the commits that change the list.
    r = os.path.join(d, "rows")
    os.makedirs(r)

    def g(*a):
        return subprocess.run(["git", *a], cwd=r, capture_output=True, text=True, check=True).stdout.strip()

    def put(path, text):
        os.makedirs(os.path.dirname(os.path.join(r, path)), exist_ok=True)
        with open(os.path.join(r, path), "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
    g("init", "-q", "-b", "main")
    g("config", "user.email", "t@t")
    g("config", "user.name", "t")
    put(anim, "# npc\tfield\tnote\nold_npc\tdeath_anim\tkept\n")
    put("content/bosses/specs/duke_sucellus.toml", '[npc]\nmain = "duke_sucellus_awake"\n')
    g("add", "-A")
    g("commit", "-qm", "main")
    base = g("rev-parse", "HEAD")
    put("content/bosses/specs/duke_sucellus.toml", '[npc]\nmain = "duke_sucellus_awake"\nsize = 7\n')
    g("commit", "-qam", "Duke: his spec")
    put(anim, "# npc\tfield\tnote\nold_npc\tdeath_anim\tkept\n" + duke + "\n")
    g("commit", "-qam", f"Duke: his row\n\nBaseline-Grow: {anim}: duke_sucellus_awake | death_anim: no frame data on his rig, estimate 5")
    named_head = g("rev-parse", "HEAD")
    put(anim, "# npc\tfield\tnote\nold_npc\tdeath_anim\tchanged\n" + duke + "\n")
    g("commit", "-qam", "touch the old row too")
    changed_head = g("rev-parse", "HEAD")
    # An item whose row commit has no trailer, merged into a release whose merge commit carries it; and one merged without.
    g("checkout", "-q", "-b", "item", base)
    put("content/bosses/specs/duke_sucellus.toml", '[npc]\nmain = "duke_sucellus_awake"\nsize = 7\n')
    put(anim, "# npc\tfield\tnote\nold_npc\tdeath_anim\tkept\n" + duke + "\n")
    g("commit", "-qam", "Duke, no trailer")
    g("checkout", "-q", "-b", "rel", base)
    g("merge", "-q", "--no-ff", "-m", f"Release: merge Duke\n\nBaseline-Grow: {anim}: duke_sucellus_awake | death_anim: no frame data on his rig, estimate 5",
      "item")
    merge_named = g("rev-parse", "HEAD")
    g("checkout", "-q", "-b", "rel2", base)
    g("merge", "-q", "--no-ff", "-m", "Release: merge Duke", "item")
    merge_bare = g("rev-parse", "HEAD")
    g("checkout", "-q", "-b", "cr", named_head)
    put(anim, "# npc\tfield\tnote\nold_npc\tdeath_anim\tkept\n" + duke + "\nduke_sucellus_awake\tzz_anim\tnote\rvardorvis\t*\tsneaked\n")
    g("commit", "-qam", f"one more\n\nBaseline-Grow: {anim}: duke_sucellus_awake | zz_anim: a reason long enough")
    cr_head = g("rev-parse", "HEAD")
    g("checkout", "-q", "-b", "mv", base)
    put("tools/ci/gate.py", "x = 1\n")
    g("add", "-A")
    g("commit", "-qm", "gate")
    mv_base = g("rev-parse", "HEAD")
    os.makedirs(os.path.join(r, "docs"), exist_ok=True)
    g("mv", "tools/ci/gate.py", "docs/gate.py")
    g("commit", "-qm", "moved out")
    mv_head = g("rev-parse", "HEAD")
    cwd = os.getcwd()
    os.chdir(r)
    try:
        cr_rule = sr.row_rules(base, cr_head, ["content/bosses/specs/duke_sucellus.toml", anim])(anim)
        moved = [p for p, _, _ in sr.changes(mv_base, mv_head)]
        paths = ["content/bosses/specs/duke_sucellus.toml", anim]
        on_git = [sr.row_rules(base, named_head, paths)(anim), sr.row_rules(base, changed_head, paths)(anim),
                  sr.row_rules(base, named_head, [anim])(anim), sr.row_rules(base, merge_named, paths)(anim),
                  sr.row_rules(base, merge_bare, paths)(anim)]
    finally:
        os.chdir(cwd)
    yield ("short 2b on git: the Duke row with its trailer passes", on_git[0] == [])
    yield ("short 2b on git: a lone carriage return hiding a second row (another boss, a wildcard) is long",
           any("carriage return" in x for x in cr_rule))
    yield ("short: changes() lists a moved gate under its old path too (--no-renames)", sorted(moved) == ["docs/gate.py", "tools/ci/gate.py"])
    yield ("short 2b on git: a changed old row counts as added, and another npc's row is long",
           len(on_git[1]) == 1 and "old_npc" in on_git[1][0])
    yield ("short 2b on git: when the release doesn't change the boss spec, its row is long", len(on_git[2]) == 1 and "duke_sucellus_awake" in on_git[2][0])
    yield ("short 2b on git: the trailer on the release's merge commit counts; with no trailer anywhere the row is long",
           on_git[3] == [] and len(on_git[4]) == 1 and "trailer" in on_git[4][0])
    yield from short_sweeps_cases(d)


def short_sweeps_cases(d):
    """Rule 2c (Ryan 2026-12-23): sweeps.tsv rows for test classes the release adds, that ran green in its focused run."""
    import short_release as sr

    def diff(*lines):
        return "\n".join(["diff --git a/tools/ci/sweeps.tsv b/tools/ci/sweeps.tsv", "--- a/tools/ci/sweeps.tsv",
                          "+++ b/tools/ci/sweeps.tsv", "@@ -26,0 +27,2 @@ x", *lines])
    new_row = "+-\t-\tStrictWalkNewTest\tone walk in the world with every script; what it names leads to it"
    trigger = "+content/bosses/specs/\\w+\\.toml\tfile ^cannon\tNewSweepTest,StrictWalkNewTest\treads every boss spec"
    new_tests = {"StrictWalkNewTest", "NewSweepTest"}
    ran = {"StrictWalkNewTest": (3, 0), "NewSweepTest": (1, 0), "OldTest": (2, 0)}
    yield ("short 2c: a new test's `- - Test` row and a trigger row naming new tests, both ran green: short",
           sr.sweeps_verdict(diff(new_row, trigger), new_tests, ran) == [])
    must_fail = {
        "a row for a test that exists already": sr.sweeps_verdict(diff("+-\t-\tOldTest\twhy it is here, long enough"), new_tests, ran),
        "a trigger row naming one new and one old test": sr.sweeps_verdict(diff("+x\t-\tNewSweepTest,OldTest\twhy"), new_tests, ran),
        "a deleted row": sr.sweeps_verdict(diff(new_row, "--\t-\tGoneTest\twhy"), new_tests, ran),
        "a changed row (deleted + added)": sr.sweeps_verdict(diff("--\t-\tStrictWalkNewTest\told", new_row), new_tests, ran),
        "a row for a test not in the release": sr.sweeps_verdict(diff("+-\t-\tElsewhereTest\twhy"), new_tests, ran),
        "a new test that did not run in focused": sr.sweeps_verdict(diff(new_row), new_tests, {"NewSweepTest": (1, 0)}),
        "a new test red in focused": sr.sweeps_verdict(diff(new_row), new_tests, {"StrictWalkNewTest": (3, 1)}),
        "a new test with 0 tests that ran": sr.sweeps_verdict(diff(new_row), new_tests, {"StrictWalkNewTest": (0, 0)}),
        "no focused run read": sr.sweeps_verdict(diff(new_row), new_tests, None),
        "a comment line added": sr.sweeps_verdict(diff(new_row, "+# a new note"), new_tests, ran),
        "a row with 3 columns": sr.sweeps_verdict(diff("+-\tStrictWalkNewTest\twhy"), new_tests, ran),
        "a tests cell that is no class": sr.sweeps_verdict(diff("+-\t-\t*Test\twhy"), new_tests, ran),
        "a diff with no hunk": sr.sweeps_verdict("diff --git a/x b/x", new_tests, ran),
        "an empty change": sr.sweeps_verdict(diff(), new_tests, ran),
    }
    bad = [k for k, v in must_fail.items() if not v]
    yield ("short 2c must fail: " + (", ".join(bad) if bad else ", ".join(must_fail)), not bad)
    core = [("tools/ci/sweeps.tsv", "decides which tests run")]
    yield ("short 2c: blocked() lets sweeps.tsv through only on the rule's word; without the rule it stays core",
           sr.blocked([("tools/ci/sweeps.tsv", 2, 0)], core, None, lambda: []) == []
           and sr.blocked([("tools/ci/sweeps.tsv", 2, 0)], core, None, lambda: ["no"]) == [("tools/ci/sweeps.tsv", "no")]
           and sr.blocked([("tools/ci/sweeps.tsv", 2, 0)], core) == [("tools/ci/sweeps.tsv", "decides which tests run")]
           and [p for p, _ in sr.blocked([("tools/ci/must_pick.tsv", 1, 0)], [("tools/ci/must_pick.tsv", "x")], None, lambda: [])]
           == ["tools/ci/must_pick.tsv"])
    x = os.path.join(d, "junit", "a", "b")
    os.makedirs(x)
    with open(os.path.join(x, "TEST-org.rsmod.StrictWalkNewTest.xml"), "w", encoding="utf-8") as f:
        f.write('<testsuite name="org.rsmod.StrictWalkNewTest" tests="3" skipped="1" failures="0" errors="0"/>')
    with open(os.path.join(x, "TEST-org.rsmod.RedTest.xml"), "w", encoding="utf-8") as f:
        f.write('<testsuite name="org.rsmod.RedTest" tests="2" skipped="0" failures="1" errors="0"/>')
    yield ("short 2c: junit_ran reads ran (tests - skipped) and red per class",
           sr.junit_ran(os.path.join(d, "junit")) == {"StrictWalkNewTest": (2, 0), "RedTest": (2, 1)})
    trees = {"a": "T", "b": "T", "c": "OTHER"}.get

    def fake_dl(rid, name, dest):
        os.makedirs(dest, exist_ok=True)
        with open(os.path.join(dest, "TEST-x.xml"), "w", encoding="utf-8") as f:
            f.write(f'<testsuite name="org.Run{rid}Test" tests="1" skipped="0" failures="0" errors="0"/>')

    def run(rid, sha, concl="success", start=0):
        return {"databaseId": rid, "headSha": sha, "status": "completed", "conclusion": concl, "attempt": 1,
                "createdAt": f"2026-12-23T10:{start:02d}:00Z", "updatedAt": f"2026-12-23T10:{start + 5:02d}:00Z"}
    one = lambda r: {("m", "")}  # noqa: E731  (every run: the whole module)
    yield ("short 2c: focused_ran reads every counting green on the same files together: another tree's run is passed "
           "over, a red not cleared later gives None, never an older green one",
           sr.focused_ran([run(3, "c"), run(2, "a")], "T", trees, fake_dl, one) == {"Run2Test": (1, 0)}
           and sr.focused_ran([run(3, "b", "failure", 10), run(2, "a")], "T", trees, fake_dl, one) is None
           and sr.focused_ran([run(3, "c")], "T", trees, fake_dl, one) is None)
    yield ("short 2c: two green runs on the same files count together (a split selection)",
           sr.focused_ran([run(3, "b", start=1), run(2, "a")], "T", trees, fake_dl, one) == {"Run2Test": (1, 0), "Run3Test": (1, 0)})
    rp = {
        "spaces in the tests cell": "-\t-\t StrictWalkNewTest\twhy",
        "a name twice": "x\t-\tNewSweepTest,NewSweepTest\twhy",
        "two names on a `- -` row": "-\t-\tNewSweepTest,StrictWalkNewTest\twhy",
        "an empty reason": "-\t-\tNewSweepTest\t ",
        "a broken pattern": "content/(x\t-\tNewSweepTest\twhy",
        "a broken only-if": "x\tfile\tNewSweepTest\twhy",
        "a broken only-if pattern": "x\tline (a\tNewSweepTest\twhy",
    }
    bad = [k for k, row in rp.items() if not sr.sweeps_row_problem(row)]
    yield ("short 2c: rows affected_tests would read otherwise, or crash on, are long: " + (", ".join(bad) if bad else ", ".join(rp)),
           not bad and sr.sweeps_row_problem("x\tline \\bfoo\tNewSweepTest,StrictWalkNewTest\twhy") is None)
    yield ("short 2c: sweeps_verdict refuses a row that names one new test twice", any(
        "once each" in x for x in sr.sweeps_verdict(diff("+x\t-\tNewSweepTest,NewSweepTest\twhy"), new_tests, ran)))
    yield ("short 2c: a hunk line that is neither added nor removed (text after a lone CR) is long",
           any("neither" in x for x in sr.sweeps_verdict(diff(new_row, "content/.*\t-\tOldTest\tx"), new_tests, ran)))
    yield ("short 2c: focused_ran: no finished run on these files, or a red newest one, gives None",
           sr.focused_ran([], "t", units=lambda r: None) is None and sr.focused_ran(
               [{"status": "completed", "conclusion": "failure", "headSha": "HEAD", "databaseId": 1, "attempt": 1,
                 "createdAt": "", "updatedAt": ""}], sr.tree_of("HEAD"), units=lambda r: None) is None)

    # On a real repo: the added test files come from the diff; with no focused run nothing is short.
    r = os.path.join(d, "sweeps")
    os.makedirs(r)

    def g(*a):
        return subprocess.run(["git", *a], cwd=r, capture_output=True, text=True, check=True).stdout.strip()

    def put(path, text):
        os.makedirs(os.path.dirname(os.path.join(r, path)), exist_ok=True)
        with open(os.path.join(r, path), "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
    g("init", "-q", "-b", "main")
    g("config", "user.email", "t@t")
    g("config", "user.name", "t")
    put("tools/ci/sweeps.tsv", "# header\n-\t-\tOldTest\tkept\n")
    put("content/x/src/integration/kotlin/OldTest.kt", "class OldTest\n")
    put("content/y/src/integration/kotlin/Other.kt", "class Helper\nclass HiddenTest {\n}\n")
    put("content/w/src/integration/kotlin/LonelyTest.kt", "fun lonely() = 1\n")  # the name, but no class of it
    g("add", "-A")
    g("commit", "-qm", "main")
    base = g("rev-parse", "HEAD")
    put("content/x/src/integration/kotlin/StrictWalkNewTest.kt", "class StrictWalkNewTest\n")
    put("tools/ci/sweeps.tsv", "# header\n-\t-\tOldTest\tkept\n-\t-\tStrictWalkNewTest\tone walk, its names lead to it\n")
    g("add", "-A")
    g("commit", "-qm", "new test")
    new_head = g("rev-parse", "HEAD")
    put("tools/ci/sweeps.tsv", "# header\n-\t-\tOldTest\tkept\n-\t-\tStrictWalkNewTest\tone walk, its names lead to it\n"
        "-\t-\tOldTest\ttwice now, a reason\n")
    g("commit", "-qam", "old test row")
    old_head = g("rev-parse", "HEAD")
    cwd = os.getcwd()
    os.chdir(r)
    try:
        sr.focused_ran, real = (lambda runs, tree: {"StrictWalkNewTest": (1, 0), "OldTest": (1, 0)}), sr.focused_ran
        try:
            on_git = [sr.sweeps_rule(base, new_head, [])(), sr.sweeps_rule(base, old_head, [])()]
        finally:
            sr.focused_ran = real
        no_run = sr.sweeps_rule(base, new_head, [])()
        put("tools/ci/sweeps.tsv", "# header\n-\t-\tOldTest\tkept\n-\t-\tStrictWalkNewTest\tone walk\r-\t-\tOldTest\thidden row\n")
        g("commit", "-qam", "a lone CR")
        sr.focused_ran = lambda runs, tree: {"StrictWalkNewTest": (1, 0), "OldTest": (1, 0)}
        try:
            cr = sr.sweeps_rule(base, g("rev-parse", "HEAD"), [])()
        finally:
            sr.focused_ran = real

        def variant(branch, row, files=(), moves=()):
            """A release from base that adds this sweeps row, these files and moves; rule 2c with every class green."""
            g("checkout", "-q", "-b", branch, base)
            for f, text in files:
                put(f, text)
            for a, b in moves:
                os.makedirs(os.path.dirname(os.path.join(r, b)), exist_ok=True)
                g("mv", a, b)
            put("tools/ci/sweeps.tsv", "# header\n-\t-\tOldTest\tkept\n" + row + "\n")
            g("add", "-A")
            g("commit", "-qm", branch)
            sr.focused_ran = lambda runs, tree: {"OldTest": (1, 0), "HiddenTest": (1, 0), "BrandNewTest": (1, 0), "LonelyTest": (1, 0)}
            try:
                return sr.sweeps_rule(base, g("rev-parse", "HEAD"), [])()
            finally:
                sr.focused_ran = real
        added = {
            "edited": variant("v-edit", "-\t-\tOldTest\tagain, with a reason",
                              [("content/x/src/integration/kotlin/OldTest.kt", "class OldTest {\n}\n")]),
            "moved": variant("v-move", "-\t-\tOldTest\tagain, with a reason",
                             moves=[("content/x/src/integration/kotlin/OldTest.kt", "content/x/src/integration/kotlin/sub/OldTest.kt")]),
            "docs copy": variant("v-docs", "-\t-\tBrandNewTest\ta reason", [("docs/BrandNewTest.kt", "class BrandNewTest\n")]),
            "same name elsewhere": variant("v-twin", "-\t-\tOldTest\ta reason",
                                           [("content/z/src/integration/kotlin/OldTest.kt", "class OldTest\n")]),
            "declared in another file": variant("v-hidden", "-\t-\tHiddenTest\ta reason",
                                                [("content/z/src/integration/kotlin/HiddenTest.kt", "class HiddenTest\n")]),
            "a file name the base has": variant("v-name", "-\t-\tLonelyTest\ta reason",
                                                [("content/z/src/integration/kotlin/LonelyTest.kt", "class LonelyTest\n")]),
            "really new": variant("v-new", "-\t-\tBrandNewTest\ta reason",
                                  [("content/z/src/integration/kotlin/BrandNewTest.kt", "class BrandNewTest\n")]),
        }
    finally:
        os.chdir(cwd)
    yield ("short 2c on git: an edited, moved, docs-copied, twin or otherwise-declared test is no new test: long",
           all(any("adds" in x for x in added[k]) for k in ("edited", "moved", "docs copy", "same name elsewhere", "declared in another file", "a file name the base has")))
    yield ("short 2c on git: a really new in-game test and its row: short", added["really new"] == [])
    yield ("short 2c on git: a new test file and its row pass; a row for the old test is long",
           on_git[0] == [] and len(on_git[1]) == 1 and "OldTest" in on_git[1][0])
    yield ("short 2c on git: with no focused run on the release's files, its new row is long", len(no_run) == 1 and "focused" in no_run[0])
    yield ("short 2c on git: a lone carriage return inside an added row (a second row for the gate) is long",
           any("carriage return" in x for x in cr))


def plan_short(ref, first, short, answer=("ok", "daily run 1, 5 h ago, was green", [])):
    asked = []

    def rule():
        asked.append(1)
        import short_release as sr
        return sr.decide([], [], [], [("r", "f", short, "")], answer) if answer[0] == "ok" else (False, ["daily"])
    try:
        out = release_plan.decide("refs/heads/" + ref, first, lambda: answer, lambda: RED, rule)
    except ValueError:
        return "error", "", []
    if not ref.startswith("integ/") and asked:
        return "asked off a release", "", []
    return out


def early_cases():
    """tools/ci/early_boot.py (12-23, release-10min part 3): when a release run may take an early run's boot and base."""
    import early_boot as eb
    S, M, M2 = "a" * 40, "b" * 40, "c" * 40
    good = {j: "success" for j in eb.NEEDED}

    def r(i, at, status="completed", conclusion="success", main=M, jobs=None):
        return {"id": i, "status": status, "conclusion": conclusion, "created_at": at, "main": main, "jobs": good if jobs is None else jobs}
    yield ("early: the newest early run, green, on this main, every job green: reused",
           eb.decide([r(1, "2026-12-23T10:00:00Z"), r(2, "2026-12-23T11:00:00Z")], M)[0] == 2)
    yield ("early: a newer red or unfinished early run wins over an older green one", [eb.decide(
        [r(1, "2026-12-23T10:00:00Z"), r(2, "2026-12-23T11:00:00Z", **k)], M)[0] for k in (
        {"conclusion": "failure"}, {"conclusion": "cancelled"}, {"status": "in_progress", "conclusion": None})] == [None] * 3)
    yield ("early (12-23 review M4): a newer early run without its mark yet (queued, red before the upload, or green without"
           " it) wins over an older green one; an older unmarked one doesn't; none at all: no reuse", [eb.decide(x, M)[0] for x in (
        [r(1, "2026-12-23T10:00:00Z"), r(2, "2026-12-23T11:00:00Z", conclusion="failure", main=None)],
        [r(1, "2026-12-23T10:00:00Z"), r(2, "2026-12-23T11:00:00Z", status="queued", conclusion=None, main=None)],
        [r(1, "2026-12-23T10:00:00Z"), r(2, "2026-12-23T11:00:00Z", main=None)],
        [r(1, "2026-12-23T10:00:00Z", main=None), r(2, "2026-12-23T11:00:00Z")], [], [r(2, "x", main=None)])]
        == [None, None, None, 2, None, None])
    yield ("early: judged on another main, or a needed job not green or missing: no reuse", [eb.decide([r(1, "t", **k)], M)[0] for k in (
        {"main": M2}, {"main": "two"}, {"jobs": dict(good, **{"base / unit": "skipped"})}, {"jobs": {j: "success" for j in eb.NEEDED[1:]}})]
        == [None] * 4)
    yield ("early: the main from the artifact's name; two marks or a bad length are no answer", [eb.early_main(n, S) for n in (
        [eb.artifact_name(S, M), "server-install-" + S], ["server-install-" + S], [eb.artifact_name(S, M), eb.artifact_name(S, M2)],
        ["early-" + S + "-abc"], [eb.artifact_name("d" * 40, M)])] == [M, None, "two", None, None])

    def api(runs, arts, jobs, fail=()):
        def call(path):
            if any(f in path for f in fail):
                raise RuntimeError("GitHub said: " + path)
            if "/workflows/" in path:
                return {"total_count": len(runs), "workflow_runs": runs}
            rid = int(path.split("/runs/")[1].split("/")[0])
            return {"artifacts": [{"name": n} for n in arts.get(rid, [])]} if "/artifacts" in path else {"jobs": [
                {"name": n, "conclusion": c} for n, c in jobs.get(rid, {}).items()]}
        return call
    w = [{"id": 5, "head_sha": S, "head_branch": "early/r", "status": "completed", "conclusion": "success", "created_at": "t1"},
         {"id": 6, "head_sha": S, "head_branch": "early/r", "status": "completed", "conclusion": "success", "created_at": "t2"},
         {"id": 7, "head_sha": "e" * 40, "head_branch": "early/r", "status": "completed", "conclusion": "failure", "created_at": "t3"},
         {"id": 8, "head_sha": S, "head_branch": "feat/r", "status": "completed", "conclusion": "success", "created_at": "t4"}]
    a = api(w, {5: [eb.artifact_name(S, M)], 6: ["server-install-" + S], 8: [eb.artifact_name(S, M)]}, {5: good, 8: good})
    yield ("early: GitHub's answer read: the early runs found by their mark on early/**, another sha's or branch's left out",
           [(x["id"], x["main"]) for x in eb.runs_of(S, a)] == [(5, M), (6, None)] and eb.decide(eb.runs_of(S, a), M)[0] is None
           and eb.decide(eb.runs_of(S, api(w[:1] + w[2:], {5: [eb.artifact_name(S, M)]}, {5: good})), M)[0] == 5)

    a5 = api(w[:1] + w[2:], {5: [eb.artifact_name(S, M)]}, {5: good})

    def cli(*argv, api=a5):
        out, err = io.StringIO(), io.StringIO()
        return eb.main(list(argv), api, out, err), out.getvalue(), err.getvalue()
    yield ("early: find prints the reuse for the job's output and never fails; check is red unless it is the same run", [
        cli("find", S, M)[:2], cli("find", S, M2)[:2], cli("find", S, M, api=api(w, {}, {}, fail=("/artifacts",)))[:2],
        cli("check", S, M, "5")[0], cli("check", S, M2, "5")[0], cli("check", S, M, "5", api=api(w, {}, {}, fail=("/workflows/",)))[0]]
        == [(0, "reuse=5\n"), (0, "reuse=\n"), (0, "reuse=\n"), 0, 1, 1])
    yield ("early: more dispatched runs than one page: no answer", eb.decide.__name__ and raises_rt(lambda: eb.runs_of(S, lambda p: {
        "total_count": 101, "workflow_runs": []})))
    yield from short_answer_cases(eb)


def short_answer_cases(eb):
    """early_boot.py short-answer (3.6): what batch-boot.yml's early wait does with main's short_release.py output, read
    through the CLI the step runs (stdin in, one word out), with the real core list of this checkout."""
    import affected_tests  # noqa: PLC0415

    def ask(*reasons, first="SHORT-RELEASE no", core=None):
        text = first + "\n" + "".join(f"  {r}\n" for r in reasons)
        old_in, sys.stdin = sys.stdin, io.StringIO(text)
        old_core = affected_tests.core_paths
        if core is not None:
            affected_tests.core_paths = core
        try:
            out, err = io.StringIO(), io.StringIO()
            rc = eb.main(["short-answer"], out=out, err=err)
            return out.getvalue().strip(), rc, err.getvalue()
        except Exception as e:  # a crashed reader is a failed case, never a crashed file
            return f"crashed: {type(e).__name__}", None, ""
        finally:
            sys.stdin, affected_tests.core_paths = old_in, old_core
    c = "release commit 7e99f2a8b"
    none = f"{c}: focused-integ.yml: no finished run on this commit or one with the same files"
    unfinished = f"{c}: strict-quests.yml: run 5 on 7e99f2a8b is in_progress: not finished"
    red = f"{c}: focused-integ.yml: run 5 on 7e99f2a8b is failure, and no green run that started after it covers what it ran"
    full = "affected_tests.py says mode=full: the focused runs can't stand in for the release run"
    unknown_mode = "affected_tests.py says mode=unknown: the focused runs can't stand in for the release run"
    p_text = ("7e99f2a8b is a commit of its own on the release line, not a merge of a reviewed item", full,
              ".github/workflows/batch-boot.yml: decides which tests run", "tools/ci/verify.py: CI and its gates", none,
              "the daily run on main: daily run 51543678680, 6 h ago: failure")
    yield ("short-answer: early run 51601579222's real text (rule 1, mode=full, a core file, a gate, no run, daily red):"
           " definite, exit 0", ask(*p_text)[:2] == ("definite", 0))
    yield ("short-answer (3.6 review): a core-list reason alone is definite (from the diff's paths, no run changes it):"
           " a file, a file under a core folder, the reason with its own note", [ask(x, none)[0] for x in (
               "tools/ci/uses.py: decides which tests run", "tools/ci/base_checks.py: decides which tests run and judges them",
               "engine/x/A.kt: the game loop's own building blocks: every test runs on them",
               "tools/ci/short_release.py: decides which tests run (sweeps_form: whether a sweeps.tsv change runs everything)")]
           == ["definite"] * 4)
    yield ("short-answer (3.6 review): a core reason on a path not on the list, or another reason on a core path: not definite",
           [ask(x, none)[0] for x in ("content/x/A.kt: decides which tests run", "tools/ci/uses.py: runs the picked tests",
                                       "engines/x.kt: the game loop's own building blocks: every test runs on them")]
           == ["wait-unknown"] * 3)
    yield ("short-answer (3.6 review): mode=unknown (affected_tests failed once on the runner) waits, alone or beside a"
           " run not there; mode=full is definite", [ask(*x)[0] for x in ((unknown_mode,), (unknown_mode, none),
                                                                          (unknown_mode, unfinished), (full, none))]
           == ["wait", "wait", "wait", "definite"])
    yield ("short-answer: a red run alone is now; a run missing or unfinished waits; a text it does not know, or no"
           " `SHORT-RELEASE no` first line, is wait-unknown", [ask(*x)[0] for x in ((red,), (none,), (unfinished,), (none, unfinished),
                                                                               ("something new",))]
           + [ask(none, first="SHORT-RELEASE maybe")[0], ask(first="")[0]]
           == ["now", "wait", "wait", "wait", "wait-unknown", "wait-unknown", "wait-unknown"])

    def broken():
        raise OSError("no core_paths.tsv")
    got = [ask("tools/ci/uses.py: decides which tests run", none, core=broken), ask(p_text[0], core=broken)]
    yield ("short-answer: the core list unread: its lines are only not definite (named on stderr), rule 1 still is",
           [g[:2] for g in got] == [("wait-unknown", 0), ("definite", 0)] and "core list could not be read" in got[0][2])


def raises_rt(f):
    try:
        f()
    except RuntimeError:
        return True
    return False


def what_unread_cases():
    """3.2b review (b): short_release.what_of's note for an unreadable WHAT line goes to the same log as the real
    SHORT-RELEASE line, and release_count's SHORT_RX takes the first "SHORT-RELEASE (yes|no)" it finds. The note must
    never be read as a verdict: the real functions, the note first, the real line after it."""
    import gh_logs
    import release_count
    import short_release
    real = (short_release.gh_api, gh_logs.job_log)

    def dead(repo, job_id, **kw):
        raise gh_logs.GhLogError(f"gh api .../jobs/{job_id}/logs: rc 1: the response contains terminal escape sequences")
    short_release.gh_api = lambda path: json.dumps({"jobs": [{"id": 7, "name": "key"}]})
    gh_logs.job_log = dead
    err = io.StringIO()
    try:
        with contextlib.redirect_stderr(err):
            got = short_release.what_of(5)
    finally:
        short_release.gh_api, gh_logs.job_log = real
    note = err.getvalue().strip()
    yield "what_of: an unreadable WHAT line is None and says so in one line", got is None and note.count("\n") == 0 \
        and "run 5" in note and "escape" in note
    m = release_count.SHORT_RX.search(note + "\n2026-12-24T03:00:00.1Z SHORT-RELEASE yes\n")
    yield ("must fail: release_count reads the real SHORT-RELEASE yes after what_of's note, never the note",
           bool(m) and m.group(1) == "yes")


def job_block(text, job):
    """One job's whole block of a workflow (the same line-based reading as job_steps), '' when there is none."""
    jobs = text.replace("\r\n", "\n").split("\njobs:\n", 1)[-1]
    for block in re.split(r"\n(?=  [A-Za-z0-9_-]+:\n)", "\n" + jobs):
        if block.strip().split(":", 1)[0] == job:
            return block
    return ""


def needs_of(text, job):
    """The jobs a job needs: `needs: x` or `needs: [x, y]`; None when the job or its needs line is missing."""
    m = re.search(r"\n    needs: (\[[^\]\n]*\]|[A-Za-z0-9_-]+)\n", job_block(text, job) + "\n")
    return None if not m else [x.strip() for x in m.group(1).strip("[]").split(",") if x.strip()]


def boot_problems(boot):
    """[why]: the whole suite (Batch boot's full and integ) waits for base, not for boot; rail-gate still needs boot
    (12-24, long-run legs: the parts take nothing from boot, so waiting for it cost 2:18-3:21 a run)."""
    out = []
    for job in ("full", "integ"):
        n = needs_of(boot, job)
        if n is None or "base" not in n or "boot" in n:
            out.append(f"{job} needs {n}: base, never boot")
    if "boot" not in (needs_of(boot, "rail-gate") or []):
        out.append(f"rail-gate needs {needs_of(boot, 'rail-gate')}: boot too")
    return out


def probes_problems(night):
    """[why]: the unlock-gate probes (report-only, static) run in a job of their own beside the parts, never on the report
    job's path, and their table still reaches the report's integ-report artifact (.data/integ/unlock-probes.tsv)."""
    out, tool = [], "tools/quest-check/unlock_probes.py"
    runners = [j for j in re.findall(r"\n  ([A-Za-z0-9_-]+):\n", "\n" + night.replace("\r\n", "\n").split("\njobs:\n", 1)[-1])
               if tool in job_block(night, j)]
    if "report" in runners:
        out.append("the report job runs the probes itself")
    own = [j for j in runners if j not in ("report", "shard")]
    if len(own) != 1:
        return out + [f"no one job of its own runs the probes ({runners})"]
    steps = job_steps(night, own[0])
    run = [s for s in steps if tool in s]
    if not run or "continue-on-error: true" not in run[0]:
        out.append("the probes step does not go on on error (report-only)")
    if needs_of(night, own[0]) not in (["base"], None):
        out.append(f"the probes job waits for {needs_of(night, own[0])}, not only base")
    up = [s for s in steps if "actions/upload-artifact" in s and "name: unlock-probes-${{ github.sha }}-${{ github.run_id }}" in s]
    if not up or "path: .data/integ/unlock-probes.tsv" not in up[0] or "if: always()" not in up[0]:
        out.append("the probes job does not upload .data/integ/unlock-probes.tsv as unlock-probes-<sha>-<run>, always")
    if own[0] not in (needs_of(night, "report") or []):
        out.append(f"report needs {needs_of(night, 'report')}: not the probes job, so it may miss the table")
    # review S2: with two needs, always() is what keeps the report (ran_once, evidence, DoD, QH) running when the probes job
    # is skipped or red, and the gate step still reads the shards' own result
    if not re.search(r"\n    if: always\(\)\n", job_block(night, "report").replace("\r\n", "\n") + "\n"):
        out.append("report is not `if: always()`: a skipped or red probes job would skip the report's gates")
    gate = [s for s in job_steps(night, "report") if s.startswith("name: Fail if any integration test failed")]
    if not gate or "if: needs.shard.result != 'success' || " not in gate[0]:
        out.append("report's gate step does not fail on the shards' own result")
    rsteps = job_steps(night, "report")
    down = [i for i, s in enumerate(rsteps) if "actions/download-artifact" in s and "name: unlock-probes-${{ github.sha }}-${{ github.run_id }}" in s]
    report_up = [i for i, s in enumerate(rsteps) if "name: integ-report-" in s and "path: .data/integ/*" in s]
    if not down or "path: .data/integ\n" not in rsteps[down[0]] + "\n" or "continue-on-error: true" not in rsteps[down[0]]:
        out.append("report does not take the probes' table into .data/integ (going on without it)")
    elif not report_up or down[0] > report_up[0]:
        out.append("report takes the probes' table after its integ-report upload")
    return out


def legs_cases():
    """Long-run legs (12-24): the whole suite no longer waits for boot, the probes are off the report's path."""
    wfd = os.path.join(HERE, "..", "..", ".github", "workflows")
    with open(os.path.join(wfd, "batch-boot.yml"), encoding="utf-8") as f:
        boot = f.read()
    with open(os.path.join(wfd, "nightly-ci.yml"), encoding="utf-8") as f:
        night = f.read()
    yield f"legs: the whole suite waits for base, not boot; rail-gate needs boot {boot_problems(boot)}", boot_problems(boot) == []
    for job in ("integ", "full"):
        back = re.sub(rf"(\n  {job}:\n    needs: )\[scope, base\]", r"\1[scope, boot, base]", boot.replace("\r\n", "\n"))
        yield f"legs (must fail): boot back in {job}'s needs", back != boot.replace("\r\n", "\n") and boot_problems(back) != []
    no_gate = re.sub(r"(\n  rail-gate:\n(?:    [^\n]*\n)*?    needs: \[)scope, boot, ", r"\1scope, ", boot.replace("\r\n", "\n"))
    yield "legs (must fail): rail-gate without boot", no_gate != boot.replace("\r\n", "\n") and boot_problems(no_gate) != []
    yield "legs: ... the real file as CRLF reads the same", boot_problems(boot.replace("\n", "\r\n")) == []
    yield f"legs: the unlock-gate probes run beside the parts, their table reaches the report {probes_problems(night)}", (
        probes_problems(night) == [])
    n = night.replace("\r\n", "\n")
    run_step = ("      - name: Unlock-gate probes (report)\n        continue-on-error: true\n"
                "        run: python3 -I tools/quest-check/unlock_probes.py --repo .\n")
    back = n.replace("      - name: Stage visibility (gate, new only)\n", run_step + "\n      - name: Stage visibility (gate, new only)\n", 1)
    yield "legs (must fail): the probes back on the report job's path", back != n and probes_problems(back) != []
    loose = n.replace("    needs: [shard, unlock-probes]\n", "    needs: shard\n")
    yield "legs (must fail): report no longer waits for the probes job", loose != n and probes_problems(loose) != []
    late = n.replace("          path: .data/integ\n", "          path: .data/elsewhere\n", 1)
    yield "legs (must fail): the probes' table taken into another folder", late != n and probes_problems(late) != []
    hard = n.replace("        continue-on-error: true\n        run: python3 -I tools/quest-check/unlock_probes.py",
                     "        run: python3 -I tools/quest-check/unlock_probes.py", 1)
    yield "legs (must fail): the probes step red on error", hard != n and probes_problems(hard) != []
    yield "legs: ... the real file as CRLF reads the same", probes_problems(night.replace("\n", "\r\n")) == []
    rep = job_block(n, "report")
    no_always = n.replace(rep, rep.replace("\n    if: always()\n", "\n", 1), 1)
    yield "legs (must fail): report without `if: always()`", no_always != n and probes_problems(no_always) != []
    no_shard = n.replace("        if: needs.shard.result != 'success' || ", "        if: ", 1)
    yield "legs (must fail): report's gate step not reading the shards' result", no_shard != n and probes_problems(no_shard) != []


def daily_proof_cases():
    """Item D (12-25): a green full release run on main's tree, newer than the red daily, stands for a green daily.
    The runs are tonight's real ones: red daily 51543678680 (6fe90ce63, 12-24 08:16Z) and Batch boot 51702256729 on
    #409's R 6f3e8cbb7, whose tree a17721c29 is main 8505864ca's; its jobs and key log lines as GitHub served them."""
    import short_release as sr
    now = datetime.datetime(2026, 12, 25, 3, 30, tzinfo=datetime.timezone.utc)
    tree, sha = "a17721c291ec895c2d37bc595145a484e1a7ba1a", "6f3e8cbb7d1329417404803da4705e2ef459e4ae"
    red = {"databaseId": 51543678680, "status": "completed", "conclusion": "failure", "createdAt": "2026-12-24T08:16:08Z",
           "updatedAt": "2026-12-24T08:28:26Z"}
    full = {"id": 51702256729, "path": ".github/workflows/batch-boot.yml", "head_sha": sha, "head_branch": "integ/duke-prep-tools",
            "event": "push", "status": "completed", "conclusion": "success", "created_at": "2026-12-25T01:31:18Z",
            "run_started_at": "2026-12-25T01:31:18Z", "updated_at": "2026-12-25T01:45:40Z", "head_commit": {"tree_id": tree},
            "head_repository": {"full_name": "theryanct/rsmod"}, "run_attempt": 1}
    names = {159826229786: "scope", 159826576491: "reused", 159826576631: "base / unit", 159826576673: "base / static",
             159826576718: "boot", 159826578487: "base / ingame", 159827167104: "base / verdict",
             159827249656: "integ / unlock-probes", 159827249720: "integ / shard (2)", 159827249736: "integ / shard (5)",
             159827249749: "integ / shard (6)", 159827249750: "integ / shard (3)", 159827249828: "integ / shard (4)",
             159827249845: "integ / shard (1)", 159827250476: "full", 159827250974: "integ / base",
             159831527718: "integ / report", 159832103888: "failures", 159832103892: "rail-gate"}
    skipped = {"base / ingame", "full", "integ / base"}
    jobs = [{"id": i, "name": n, "status": "completed", "conclusion": "skipped" if n in skipped else "success"}
            for i, n in names.items()]
    st = "2026-12-25T01:45:30.1234567Z "
    logs = {159826229786: st + "mode=full (daily run 51543678680, 17 h ago, was red though every test passed: a report check failed)",
            159832103892: st + "RAIL-GATE scope=success code=true boot=success mode=full base=success full=skipped integ=success"
            " reuse= reused=success ref=refs/heads/integ/duke-prep-tools\n" + st + "RAIL-GATE pass",
            159831527718: st + "RAN-ONCE parts=6 classes=798 in the source=798 problems=0\n" + st
            + "FAILURES 0: no failed test, check or compile error was reported by any job"}

    def proof(cands=None, main_tree=tree, same_sha=None, js=None, lg=None, ann=(), red_run=red):
        cs = [full] if cands is None else cands
        j = jobs if js is None else js
        lgs = logs if lg is None else lg
        return daily.full_proof(main_tree, red_run, cs, lambda s: same_sha if same_sha is not None else
                                [c for c in cs if c.get("head_sha") == s], lambda rid: j, lambda jid: lgs.get(jid, ""),
                                lambda rid: list(ann), now)

    def with_log(jid, text):
        return {**logs, jid: text}

    got = proof()
    yield "daily proof: tonight's real full release run 51702256729 on main's tree, after red daily 51543678680, stands", (
        got[0] == 51702256729 and got[1].startswith("full release run 51702256729 on main's tree a17721c29, newer than red"
                                                    " daily run 51543678680: full mode"))
    ok, text = sr.daily_green([red], now, proof=lambda r: proof(red_run=r))
    yield "short rule 4: a red daily + that run: green, and the reason names the proof", (
        ok and "daily run 51543678680, 19 h ago: failure; proof: full release run 51702256729 on main's tree" in text)
    kind, text, extra = daily.rule([red], now, lambda r: (set(), 0), lambda r: proof(red_run=r))
    yield "daily.rule: a red daily + that run: ok, its text names the proof", (
        kind == "ok" and extra == [] and "was red; proof: full release run 51702256729" in text)
    kind, text, _ = daily.rule([red], now, lambda r: (RED, 0), lambda r: (None, "no green full release run"))
    yield "daily.rule: a red daily with a real failure and no proof: still adds its failed tests", kind == "add"
    seen = []
    ok, text = sr.daily_green([run(5, "success")], NOW, proof=lambda r: seen.append(r) or (1, "x"))
    yield "short rule 4: a green daily is the proof itself, named 'daily'; the full runs are not read", (
        ok and text.endswith("green (proof: daily)") and seen == [])
    yield "daily.rule: a green daily is named 'daily'", daily.rule([run(5, "success")], NOW, None, lambda r: (1, "x"))[1].endswith(
        "was green (proof: daily)")
    old = dict(red, updatedAt="2026-12-23T02:00:00Z", createdAt="2026-12-23T01:50:00Z")
    yield "must-fail: a red daily older than 48 hours: no proof is asked, still red / full", (
        sr.daily_green([old], now, proof=lambda r: (1, "x"))[0] is False
        and daily.rule([old], now, lambda r: (set(), 0), lambda r: (1, "x"))[0] == "full")
    shard3 = 159827249750
    refusals = [
        ("a full run on a different tree", proof(main_tree="d" * 40)),
        ("an affected run", proof(lg=with_log(159826229786, st + "mode=affected (3 classes)"))),
        ("a short run", proof(lg=with_log(159826229786, st + "mode=short (the short runs passed)"))),
        ("a tools-only run", proof(lg=with_log(159826229786, st + "mode=short (tools only)"))),
        ("a run older than the red daily", proof(cands=[dict(full, created_at="2026-12-24T08:00:00Z")])),
        ("a run created the same second as the red daily", proof(cands=[dict(full, created_at=red["createdAt"])])),
        ("a skipped part", proof(js=[dict(j, conclusion="skipped") if j["id"] == shard3 else j for j in jobs])),
        ("a missing part", proof(js=[j for j in jobs if j["id"] != shard3])),
        ("a red part", proof(js=[dict(j, conclusion="failure") if j["id"] == shard3 else j for j in jobs])),
        ("a cancelled run", proof(cands=[dict(full, conclusion="cancelled")])),
        ("a run of a fork / another repo", proof(cands=[dict(full, head_repository={"full_name": "someone/rsmod"})])),
        ("a run without its repository", proof(cands=[dict(full, head_repository=None)])),
        ("another workflow's run", proof(cands=[dict(full, path=".github/workflows/focused-integ.yml")])),
        ("RAN-ONCE problems=1", proof(lg=with_log(159831527718, st + "RAN-ONCE parts=6 classes=798 in the source=798"
                                                  " problems=1\n" + st + "FAILURES 0"))),
        ("no FAILURES 0 line", proof(lg=with_log(159831527718, st + "RAN-ONCE parts=6 classes=798 in the source=798 problems=0"))),
        ("FAILURES 2", proof(lg=with_log(159831527718, st + "RAN-ONCE parts=6 classes=798 in the source=798 problems=0\n"
                                         + st + "FAILURES 2 in 2 classes"))),
        ("an echoed FAILURES 0", proof(lg=with_log(159831527718, st + "RAN-ONCE parts=6 classes=798 in the source=798"
                                                   " problems=0\n" + st + 'echo "FAILURES 0"'))),
        ("no rail-gate pass", proof(lg=with_log(159832103892, st + "RAIL-GATE scope=success mode=full"))),
        ("an error annotation", proof(ann=[{"job": "integ / shard (2)", "level": "failure", "message": "x"}])),
        ("a newer red run on the same sha", proof(same_sha=[full, dict(full, id=51702256800, created_at="2026-12-25T02:00:00Z",
                                                                       conclusion="failure")])),
        ("F2: a re-run (attempt 2)", proof(cands=[dict(full, run_attempt=2)])),
        ("F2: attempt True", proof(cands=[dict(full, run_attempt=True)])),
        ("F2: attempt '1'", proof(cands=[dict(full, run_attempt="1")])),
        ("F2: no attempt", proof(cands=[{k: v for k, v in full.items() if k != "run_attempt"}])),
        ("a red daily without its start time", proof(red_run=dict(red, createdAt=None))),
        ("main's tree unread", proof(main_tree=None)),
        ("no candidate at all", proof(cands=[])),
    ]
    yield ("must-fail: each of these is no proof (still red): " + ", ".join(n for n, _ in refusals),
           [g[0] for _, g in refusals] == [None] * len(refusals))
    yield "must-fail: the refusal says which run and why", (
        "(51702256729: Batch boot 51702256729 is cancelled)" in dict(refusals)["a cancelled run"][1]
        and dict(refusals)["a full run on a different tree"][1] == "no green full release run on main's tree newer than the red daily")

    def boom(rid):
        raise RuntimeError("rate limited")
    yield "must-fail: an unreadable run is no proof", daily.full_proof(
        tree, red, [full], lambda s: [full], boom, lambda j: "", lambda r: [], now)[0] is None
    ok, text = sr.daily_green([red], now, proof=lambda r: proof(red_run=r, main_tree="d" * 40))
    yield "short rule 4: a red daily and no proof: red, with the reason", (not ok) and "no green full release run" in text


def main():
    # The made-up game's handful of tests would count as a large bundle by its own times: the real table is used, as in CI.
    at_always = at.REGISTRY_TESTS | at.SPAWN_TESTS
    assert at_always  # they don't exist in the made-up game, so a pick there is only what the rules found
    cases = list(CASES)
    with tempfile.TemporaryDirectory() as d:
        cases += list(choices(Game(d)))
    with tempfile.TemporaryDirectory() as d:
        cases += list(tools_only_cases(Game(d)))
    with tempfile.TemporaryDirectory() as d:
        cases += list(gate_2b_cases(d))
    with tempfile.TemporaryDirectory() as d:
        cases += list(boss_own_cases(d))
    with tempfile.TemporaryDirectory() as d:
        cases += list(sweep_cases(d))
    with tempfile.TemporaryDirectory() as d:
        cases += list(sweep_rows_cases(d))
    with tempfile.TemporaryDirectory() as d:
        cases += list(drop_rows_cases(d))
    with tempfile.TemporaryDirectory() as d:
        cases += list(keyed_rows_cases(d))
    with tempfile.TemporaryDirectory() as d:
        cases += list(short_cases(d))
    real_src = uses.Sources(os.path.join(HERE, "..", ".."))
    cases += list(real_lists(real_src)) + list(standard_real(real_src))
    cases += list(report()) + list(boot_cases()) + list(split_cases()) + list(fork_every_cases()) + list(compiled_cases()) + list(part_cases()) + list(verify_cases()) + list(short_pick_cases()) + list(part_ends()) + list(runner_parts()) + list(early_cases()) + list(what_unread_cases()) + list(legs_cases()) + list(daily_proof_cases())
    bad = [n for n, ok in cases if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"RELEASE-PLAN-FIXTURES cases={len(cases)} ok={len(cases) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
