#!/usr/bin/env python3
"""Fixtures for tools/ci/small_fix_release.py (Ryan 12-28: the full run beside the round, small-fix content releases only):
one must-fail per rule, the fail-closed edges, and the real core list read whole. The yes case is the content release
of 12-28 (8687f4f4b: content/ plus two tools/quest-check baselines)."""
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import small_fix_release as sf  # noqa: E402

SHIP = "Verdict SHIP\nsha: x\nsmall-fix-content: four small quest and skill fixes, no boss and no shared code\n"
CORE = ["engine/", "api/game-process/", "tools/ci/affected_tests.py", "build.gradle.kts"]
GOOD = ["content/quests/src/main/kotlin/org/rsmod/content/quests/fremenniktrials/FtManni.kt",
        "content/quests/src/main/resources/org/rsmod/content/quests/framework/journals/quest_wanted.journal",
        "content/skills/cooking/src/main/resources/org/rsmod/content/skills/cooking/scripts/cooking.tsv",
        "content/quests/src/test/kotlin/org/rsmod/content/quests/misthalinmystery/MisthalinMysteryProgressTest.kt",
        "tools/quest-check/op_coverage_baseline.tsv", "tools/quest-check/stage_invisible_baseline.tsv"]


def v(paths=GOOD, ship=SHIP, on_main=True, core=CORE):
    return sf.verdict(paths, ship, on_main, core)


def no(r, word):
    return r[0] is False and word in r[1]


def git(d, *a):
    return subprocess.run(["git", "-C", d, *a], capture_output=True, text=True, check=True).stdout.strip()


def cases():
    yield ("yes: content/ and two quest-check baselines, with the line", v()[0] is True)
    yield ("yes names the file count and the reason", "6 files" in v()[1] and "four small" in v()[1])
    # rule 1: the reviewer's line
    yield ("no line in the SHIP", no(v(ship="Verdict SHIP\nsha: x\n"), "small-fix-content"))
    yield ("a line under 20 characters", no(v(ship="small-fix-content: tiny fixes\n"), "small-fix-content"))
    yield ("the line not at the start of a line", no(v(ship="note small-fix-content: " + "x" * 30 + "\n"),
                                                     "small-fix-content"))
    yield ("an empty SHIP", no(v(ship=""), "small-fix-content"))
    yield ("no SHIP text at all", no(v(ship=None), "small-fix-content"))
    # rule 2
    yield ("not built on main", no(v(on_main=False), "origin/main"))
    yield ("no changed file", no(v(paths=[]), "no file"))
    # rule 3: content/ and quest-check lists only
    for p in ("tools/ci/affected_tests.py", "tools/ci/small_fix_release.py", "tools/quest-check/quest_grade.py",
              ".github/workflows/batch-boot.yml", "api/testing/src/main/kotlin/A.kt", "engine/game/B.kt",
              "server/app/C.kt", "build.gradle.kts", "README.md", "tools/rail/prepush.sh",
              "tools/quest-check/op_coverage_baseline.py", "tools/quest-check/sub/x_baseline.tsv",
              "contentx/quests/A.kt"):
        yield (f"refuses {p}", no(v(paths=GOOD + [p]), p))
    yield ("a quest-check allowlist is taken", v(paths=["tools/quest-check/dialogue_allowlist.txt"])[0] is True)
    yield ("a quest-check _allow list is taken", v(paths=["tools/quest-check/talk-allow.tsv"])[0] is True)
    # rule 4: boss work
    for p in ("content/bosses/specs/vorkath.toml", "content/bosses/src/main/kotlin/org/rsmod/content/bosses/X.kt",
              "content/quests/src/integration/resources/boss-baseline/melzar_the_mad.txt",
              "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/TarnFightTest.kt"):
        yield (f"boss work {os.path.basename(p)}", no(v(paths=GOOD + [p]), "boss work"))
    # 12-28 review 2: shared code under content/, and boss helpers
    for p in ("content/quests/src/main/kotlin/org/rsmod/content/quests/framework/QuestSpecRunner.kt",
              "content/quests/src/main/kotlin/org/rsmod/content/quests/framework/QuestJournal.kt",
              "content/quests/src/main/resources/org/rsmod/content/quests/framework/blocks.toml",
              "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/PlaythroughRunner.kt",
              "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/spec/SpecPlayAllTest.kt",
              "content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/doors/Doors.kt",
              "content/generic/generic-npcs/src/main/kotlin/org/rsmod/content/generic/npcs/cow/DairyCow.kt",
              "content/quests/build.gradle.kts", "content/skills/cooking/build.gradle.kts"):
        yield (f"shared: refuses {p.rsplit('/', 1)[-1]}", no(v(paths=GOOD + [p]), "shared code"))
    for p in ("content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/PersonalBossFight.kt",
              "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/QuestBossField.kt",
              "content/quests/src/main/kotlin/org/rsmod/content/quests/x/BossReach.kt",
              "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/BossBaselineTest.kt"):
        yield (f"boss helper: refuses {p.rsplit('/', 1)[-1]}", v(paths=GOOD + [p])[0] is False)
    yield ("a quest journal under framework/journals/ stays allowed",
           v(paths=["content/quests/src/main/resources/org/rsmod/content/quests/framework/journals/quest_wanted.journal"])[0])
    yield ("a quest's own integration test stays allowed",
           v(paths=["content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/QuestJournalScrollTest.kt"])[0])
    yield ("100 files pass, 101 are refused", v(paths=[f"content/quests/src/main/kotlin/q/A{i}.kt" for i in range(100)])[0]
           and no(v(paths=[f"content/quests/src/main/kotlin/q/A{i}.kt" for i in range(101)]), "101 files"))
    # rule 5: core_paths
    yield ("a content path on core_paths.tsv", no(v(paths=GOOD, core=CORE + ["content/quests/src/main/"]),
                                                  "core_paths"))
    yield ("a core folder matches by prefix only", sf.on_core("engine/a/b.kt", ["engine/"])
           and not sf.on_core("engines/a.kt", ["engine/"]))
    # the real core list: read whole, and no row under content/ today
    with open(sf.CORE, encoding="utf-8") as f:
        core = sf.core_paths(f.read())
    yield ("the real core_paths.tsv reads (engine/ and affected_tests.py in it)",
           "engine/" in core and "tools/ci/affected_tests.py" in core and not any(c.startswith(("#", "=")) for c in core))
    yield ("no core row is under content/ today (rule 5 only guards a later one)",
           not any(c.startswith("content/") for c in core))
    # the command, end to end, in a small repo: yes, no, and unreadable
    yield from command_cases()


def command_cases():
    d = tempfile.mkdtemp(prefix="smallfix-")
    script = os.path.join(HERE, "small_fix_release.py")
    try:
        git(d, "init", "-q", "-b", "main")
        git(d, "config", "user.email", "t@example.invalid")
        git(d, "config", "user.name", "t")
        os.makedirs(os.path.join(d, "content", "quests"))
        with open(os.path.join(d, "content", "quests", "A.kt"), "w") as f:
            f.write("a\n")
        git(d, "add", "-A")
        git(d, "commit", "-q", "-m", "base")
        git(d, "update-ref", "refs/remotes/origin/main", "HEAD")
        with open(os.path.join(d, "content", "quests", "A.kt"), "a") as f:
            f.write("b\n")
        git(d, "commit", "-q", "-am", "fix")
        ship = os.path.join(d + "-ship.md")  # outside the repo: `add -A` must not commit it
        with open(ship, "w", encoding="utf-8") as f:
            f.write(SHIP)
        run = lambda *a: subprocess.run([sys.executable, "-I", script, *a], cwd=d, capture_output=True, text=True)
        r = run("HEAD", ship)
        yield ("command: yes, exit 0", r.returncode == 0 and r.stdout.startswith("SMALL-FIX yes"))
        os.makedirs(os.path.join(d, "tools", "ci"))
        with open(os.path.join(d, "tools", "ci", "x.py"), "w") as f:
            f.write("x\n")
        git(d, "add", "-A")
        git(d, "commit", "-q", "-m", "tools")
        r = run("HEAD", ship)
        yield (f"command: a tools file, exit 1 (got {r.returncode}: {r.stdout.strip()[:120]})",
               r.returncode == 1 and r.stdout.startswith("SMALL-FIX no: tools/ci/x.py"))
        r = run("HEAD", os.path.join(d, "missing.md"))
        yield ("command: an unreadable SHIP is a no", r.returncode == 1 and r.stdout.startswith("SMALL-FIX no: could not read"))
        r = run("HEAD")
        yield ("command: no SHIP argument is a no", r.returncode == 1 and r.stdout.startswith("SMALL-FIX no: usage"))
        r = run("nosuchrev", ship)
        yield ("command: an unknown rev is a no", r.returncode == 1 and r.stdout.startswith("SMALL-FIX no:"))
    finally:
        shutil.rmtree(d, ignore_errors=True)
        if os.path.exists(d + "-ship.md"):
            os.remove(d + "-ship.md")


def main():
    got = list(cases())
    bad = [n for n, ok in got if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"SMALL-FIX-FIXTURES cases={len(got)} ok={len(got) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
