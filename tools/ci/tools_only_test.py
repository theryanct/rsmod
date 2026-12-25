#!/usr/bin/env python3
"""Fixtures for tools/ci/tools_only.py (#1531): one must-fail per full row, the fail-closed edges, the real list's
own shape and the standard set."""
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
import tools_only as to  # noqa: E402


def write(text):
    fd, p = tempfile.mkstemp(suffix=".tsv")
    with os.fdopen(fd, "wb") as f:
        f.write(text.encode("utf-8"))
    return p


# B1 (12-24): the list and the standard set are PINNED here, by name. Widening the list (a full row turned tools,
# a new tools row, a full row dropped) or shrinking the set is red until this file changes with it, in the same diff
# a reviewer reads; ci-rail (rail_rows.GATE_DATA) asks for that change.
PINNED_FULL = (
    '.github/workflows/base.yml',
    '.github/workflows/batch-boot.yml',
    '.github/workflows/core-ci.yml',
    '.github/workflows/focused-integ.yml',
    '.github/workflows/game-cache.yml',
    '.github/workflows/nightly-ci.yml',
    '.github/workflows/release-count.yml',
    '.github/workflows/strict-quests.yml',
    '.github/workflows/ticket-checks.yml',
    'tools/ci/affected_tests.py',
    'tools/ci/base_checks.py',
    'tools/ci/boot-test.sh',
    'tools/ci/boot_checks.txt',
    'tools/ci/bundle_check.py',
    'tools/ci/bundle_shape.py',
    'tools/ci/compiled.py',
    'tools/ci/content_steps.py',
    'tools/ci/core_paths.tsv',
    'tools/ci/daily.py',
    'tools/ci/early_boot.py',
    'tools/ci/failures.py',
    'tools/ci/features.toml',
    'tools/ci/flaky_quarantine.tsv',
    'tools/ci/full_count.py',
    'tools/ci/full_runner.py',
    'tools/ci/game_cache.py',
    'tools/ci/gate_eval.py',
    'tools/ci/gh_logs.py',
    'tools/ci/gradle_retry.sh',
    'tools/ci/gradle_tests.sh',
    'tools/ci/integ_evidence.py',
    'tools/ci/integ_shard.sh',
    'tools/ci/integ_summary.py',
    'tools/ci/list_keys.py',
    'tools/ci/local_check.py',
    'tools/ci/local_check_inputs.tsv',
    'tools/ci/must_pick.tsv',
    'tools/ci/op_new.py',
    'tools/ci/part_tests.py',
    'tools/ci/parts.py',
    'tools/ci/quest_dod.py',
    'tools/ci/rail_rows.py',
    'tools/ci/ran_once.py',
    'tools/ci/record_ship.py',
    'tools/ci/release_count.py',
    'tools/ci/release_evidence.py',
    'tools/ci/release_plan.py',
    'tools/ci/reuse_lines.py',
    'tools/ci/ship_status.py',
    'tools/ci/short_pick.py',
    'tools/ci/short_release.py',
    'tools/ci/standard_set.txt',
    'tools/ci/strict_gate.py',
    'tools/ci/sweeps.tsv',
    'tools/ci/test_times.py',
    'tools/ci/test_times.tsv',
    'tools/ci/ticket_checks.py',
    'tools/ci/tools_only.py',
    'tools/ci/tools_only_paths.tsv',
    'tools/ci/tools_only_test.py',
    'tools/ci/tree_reuse.py',
    'tools/ci/uses.py',
    'tools/ci/verify.py',
    'tools/ci/verify_logic.py',
    'tools/ci/verify_modes.py',
    'tools/rail/check.sh',
)

PINNED_TOOLS = (
    '.github/workflows/branch-prune.yml',
    '.github/workflows/cache-prune.yml',
    '.github/workflows/metrics.yml',
    '.github/workflows/round-start.yml',
    'tools/ci/branch_prune.py',
    'tools/ci/branch_prune_test.py',
    'tools/ci/cache_prune.py',
    'tools/ci/metrics_ci.py',
    'tools/ci/metrics_ci_test.py',
    'tools/ci/round_start.py',
    'tools/ci/round_start_test.py',
    'tools/rail/ci-wait.sh',
    'tools/rail/jfr_hot.py',
    'tools/rail/metrics_local.py',
    'tools/rail/metrics_local_test.py',
    'tools/rail/perf-time.sh',
)

PINNED_MODULES = (
    ':content:areas:misc:world-spawns:integration',
    ':content:generic:generic-locs:integration',
    ':content:minigames:guardians-of-the-rift:integration',
    ':content:quests:integration',
    ':content:skills:agility:integration',
)

PINNED_PATTERNS = (
    '*AgilityCourseRunnerTest',
    '*AgilityCrossingTest',
    '*AgilityLandingTilesTest',
    '*AgilityLocReachSweepTest',
    '*AgilityMinigameRelogTest',
    '*AgilityShortcutRunnerTest',
    '*AgrithNaarFightTest',
    '*AmoxliatlRouteTest',
    '*AnotherCooksQuestPlaythroughTest',
    '*ApeAtollWatchtowersTest',
    '*AscentOfArceuusPlaythroughTest',
    '*AsgarniaShortcutsTest',
    '*BankStonesLiveTest',
    '*BiohazardPlaythroughTest',
    '*BlackKnightsFortressPlaythroughTest',
    '*BootedInterceptorsTest',
    '*CatalyticGuardianTest',
    '*Cluster5ShortcutsTest',
    '*Cluster6ShortcutsTest',
    '*CrashSiteCavernTest',
    '*CulinaromancersChestTest',
    '*DepthsOfDespairPlaythroughTest',
    '*DesertDiaryEasyTest',
    '*DialogueTreeWalkTest',
    '*DiaryGapsArdFalTest',
    '*DiaryGapsFremLumTest',
    '*DiaryGapsMoryTest',
    '*DoorFallbackTest',
    '*DorgeshCourseQuestGateTest',
    '*DorgeshCourseTilesTest',
    '*DragonSlayerIIPlaythroughTest',
    '*DreamMentorPlaythroughTest',
    '*DreamVialTest',
    '*EagleTransportQuestGateTest',
    '*EnlightenedJourneyBranchesTest',
    '*FaladorDiaryEasyTest',
    '*FaladorDiaryEliteTest',
    '*FaladorDiaryHardTest',
    '*FaladorDiaryMediumTest',
    '*FarmingGuildOpsTest',
    '*ForthosFloorShortcutTest',
    '*GatedTransportsTest',
    '*GertrudesCatPlaythroughTest',
    '*InterruptionTest',
    '*KandarinShortcutsTest',
    '*KaramjaDiaryEliteTest',
    '*KaramjaDiaryHardTest',
    '*KaramjaDiaryMediumTest',
    '*KourendDiaryEasyTest',
    '*KourendDiaryMediumTest',
    '*LandingFloorsTest',
    '*LegendsDarkPathTest',
    '*LegendsQuestPlaythroughTest',
    '*LumbridgeDiaryHardTest',
    '*MageArenaPlaythroughTest',
    '*MonksFriendPlaythroughTest',
    '*MorytaniaDiaryHardTest',
    '*MorytaniaShortcutsTest',
    '*MountainDaughterBranchesTest',
    '*MultiNpcCombatTest',
    '*MultilocTransportTest',
    '*NorthWestDiaryEasy2Test',
    '*NorthWestDiaryEasyTest',
    '*NorthWestDiaryElementalsTest',
    '*NpcReachSweepTest',
    '*NpcSpawnStackSweepTest',
    '*PalaceWindowShortcutTest',
    '*PersonalQuestBossTest',
    '*PlainQuestBossBaselineTest',
    '*QueenOfThievesPlaythroughTest',
    '*QuestCompletionVarsTest',
    '*QuestGatedTransportsTest',
    '*QuestJournalCoverageTest',
    '*QuestRewardsCompletionTest',
    '*RantzCaveTest',
    '*RatcatchersPlaythroughTest',
    '*RequirementsTest',
    '*RfdAwowogeiPlaythroughTest',
    '*RfdAwowogeiTest',
    '*RfdEvilDavePlaythroughTest',
    '*RfdFullPlaythroughTest',
    '*RfdGoblinGeneralsPlaythroughTest',
    '*RfdGoblinKitchenTest',
    '*RfdLumbridgeGuidePlaythroughTest',
    '*RfdMountainDwarfPlaythroughTest',
    '*RfdPiratePetePlaythroughTest',
    '*RfdSirAmikPlaythroughTest',
    '*RfdSkrachPlaythroughTest',
    '*ScarRouteLiveTest',
    '*ScarRouteTest',
    '*ServedClimbsTest',
    '*ShadesOfMorttonPlaythroughTest',
    '*SharedNpcTalkTest',
    '*ShortcutBindingsTest',
    '*ShutInLandingsTest',
    '*SignReadTest',
    '*SoulWarsPortalTest',
    '*SpecPlayAllTest',
    '*StationaryNpcSweepTest',
    '*StranglewoodRouteTest',
    '*StrictShantayGateTest',
    '*StrictWalkCorsairDeckTest',
    '*StrictWalkLegendsCaveExitTest',
    '*StrictWalkTwinsTest',
    '*StrongholdToApeAtollTest',
    '*TrapdoorFallbackTest',
    '*TrapdoorPartnersTest',
    '*TrollStrongholdRocksShortcutTest',
    '*TrollheimShortcutsTest',
    '*VarrockDiaryEasyTest',
    '*VarrockDiaryHardTest',
    '*VarrockMuseumActivitiesTest',
    '*WallBeastsTest',
    '*WaterSourcesTest',
    '*WaterbirthRouteTest',
    '*WesternDiaryEasyTest',
    '*WesternDiaryHardTest',
    '*WesternDiaryMediumTest',
    '*WikiAggressionTest',
    '*WikiInstanceMapSpawnsTest',
    '*WildernessDiaryMediumTest',
    '*WildernessDitchWarningTest',
)


GOOD = "tools\ttools/ci/a.py\tr\ntools\ttools/x/\tr\nfull\ttools/x/gate.py\tr\n"


def cases():
    rows = to.read_rows()
    listed_full = sorted(p for c, p, _ in rows if c == "full")
    listed_tools = sorted(p for c, p, _ in rows if c == "tools")
    yield ("pinned: the list's full rows are exactly PINNED_FULL", listed_full == sorted(PINNED_FULL))
    yield ("pinned: the list's tools rows are exactly PINNED_TOOLS", listed_tools == sorted(PINNED_TOOLS))
    full, tools = list(PINNED_FULL), list(PINNED_TOOLS)  # the must-fail loop runs over the literals, never the list
    # one must-fail per full row: alone, and beside an allowed file
    for p in full:
        mode, why = to.classify([p])
        mode2, _ = to.classify([tools[0], p])
        yield (f"full row {p}: full alone and beside a tools file", mode == "full" and mode2 == "full"
               and why == [(p, why[0][1])] and why[0][1].startswith("full row: "))
    for p in tools:
        yield (f"tools row {p}: tools-only alone", to.classify([p]) == ("tools", []))
    yield ("every row names a file or folder that exists", all(os.path.exists(os.path.join(ROOT, p)) for _, p, _ in rows))
    yield ("the gates of this route are full rows", {"tools/ci/tools_only.py", "tools/ci/tools_only_paths.tsv",
           "tools/ci/standard_set.txt", "tools/ci/affected_tests.py", "tools/ci/short_release.py", "tools/ci/verify.py",
           "tools/ci/features.toml", ".github/workflows/batch-boot.yml"} <= set(full))
    # the prune fix (8d44c1965) is the first real tools-only diff
    yield ("the prune fix's diff is tools-only",
           to.classify(["tools/ci/branch_prune.py", "tools/ci/branch_prune_test.py"]) == ("tools", []))
    # fail closed
    for paths, what in ((["content/quests/x.kt"], "a game file"), (["build.gradle.kts"], "a root build file"),
                        (["tools/ci/branch_prune.py", "content/x.kt"], "a mixed diff"),
                        (["tools/ci/brand_new_tool.py"], "a new file no row names"),
                        (["tools/quest-check/qh.py"], "a quest gate no row names"),
                        ([".github/workflows/new.yml"], "a new workflow"),
                        (["tools/"], "a folder no row names"), ([], "an empty diff"), ([None], "a path that is not text"),
                        (["tools/ci/branch_prune.py.bak"], "a name that only starts like a tools row")):
        yield (f"fail closed: {what} is full", to.classify(paths)[0] == "full")
    # folder rows and the full row inside them
    p = write(GOOD)
    yield ("a folder row allows what is inside it", to.classify(["tools/x/y/z.py"], p) == ("tools", []))
    yield ("a full row inside a tools folder wins", to.classify(["tools/x/gate.py"], p)[0] == "full")
    yield ("an exact row is not a prefix", to.classify(["tools/ci/a.pyc"], p)[0] == "full")
    # a malformed list is full, never a smaller plan
    for text, what in (("tools\ttools/ci/a.py\n", "two columns"), ("tool\ttools/ci/a.py\tr\n", "a bad class"),
                       ("tools\ttools/ci/*.py\tr\n", "a glob"), ("tools\tcontent/a.kt\tr\n", "a path outside tools/"),
                       ("tools\ttools/ci/a.py\tr\ntools\ttools/ci/a.py\tr\n", "a path twice"),
                       ("tools\ttools/ci/a.py\tr\rfull\ttools/x.py\tr\n", "a lone carriage return"), ("full\ttools/ci/a.py\tr\n", "no tools row"),
                       ("tools\ttools/../content/\tr\n", "a .. path"), ("tools\t tools/ci/a.py\tr\n", "a padded path")):
        q = write(text)
        mode, why = to.classify(["tools/ci/a.py"], q)
        yield (f"malformed list ({what}): full", mode == "full" and why[0][1].startswith("the tools-only list: "))
        os.remove(q)
    # S3 (12-24): each reader check has a case that fails without it, beside a good tools row and on three columns, so
    # no other check stops the row first.
    for text, says, what in (("tool\ttools/ci/b.py\tr\ntools\ttools/ci/a.py\tr\n", "is not tools or full",
                              "a bad class beside a good tools row"),
                             ("tools\ttools/ci/a.py\tre\rason\n", "a lone carriage return",
                              "a lone CR inside the third of three columns")):
        q = write(text)
        mode, why = to.classify(["tools/ci/a.py"], q)
        yield (f"S3 malformed list ({what}): full, for that reason", mode == "full" and says in why[0][1])
        os.remove(q)
    yield ("S3 a changed path outside tools/ and .github/ is full, said so, though no row could name it",
           to.classify(["content/A.kt", "tools/x/y.py"], p) == ("full", [("content/A.kt", "outside tools/ and .github/")]))
    q = write(GOOD.replace("\n", "\r\n"))
    yield ("a CRLF checkout of the list reads as the LF one, with the same blob",
           to.classify(["tools/x/y.py"], q) == ("tools", []) and to.list_blob(q) == to.list_blob(p))
    os.remove(q)
    yield ("a missing list is full", to.classify(["tools/ci/a.py"], p + ".gone")[0] == "full")
    os.remove(p)
    # the blob is git's own
    # Git's own hash of the LF bytes, with no filter and no repository: the ticket's copy is a `git archive` of a CRLF
    # checkout with core.autocrlf=false, where `git hash-object <file>` hashes the CRLF bytes (12-24 ticket, RED).
    with open(to.LIST, "rb") as f:
        lf = f.read().replace(b"\r\n", b"\n")
    git = subprocess.run(["git", "hash-object", "--no-filters", "--stdin"], input=lf, capture_output=True, cwd=ROOT)
    yield ("list_blob is git hash-object's (LF bytes, no filters)",
           git.returncode == 0 and git.stdout.decode().strip() == to.list_blob())
    fd, q = tempfile.mkstemp(suffix=".tsv")
    with os.fdopen(fd, "wb") as f:
        f.write(lf.replace(b"\n", b"\r\n"))
    yield ("list_blob of a CRLF copy is the same blob (the ticket's archive)", to.list_blob(q) == to.list_blob())
    os.remove(q)
    # the standard set: the stones focused round, 5 modules and 122 patterns
    mods, pats = to.standard_set()
    yield ("pinned: the standard set is exactly PINNED_MODULES + PINNED_PATTERNS, in order",
           list(mods) == list(PINNED_MODULES) and list(pats) == list(PINNED_PATTERNS))
    yield ("standard set: 5 modules, 122 patterns", len(PINNED_MODULES) == 5 and len(PINNED_PATTERNS) == 122)
    for text, what in (("module\tcontent:quests\n", "a module without its colons"), ("pattern\t*A,*B\n", "two patterns"),
                       ("module\t:a:integration\nmodule\t:a:integration\npattern\t*A\n", "a module twice"),
                       ("module\t:a:integration\n", "no pattern"), ("thing\t*A\n", "an unknown row")):
        q = write(text)
        try:
            to.standard_set(q)
            ok = False
        except to.ListError:
            ok = True
        os.remove(q)
        yield (f"standard set refuses {what}", ok)


def main():
    got = list(cases())
    bad = [n for n, ok in got if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"TOOLS-ONLY-FIXTURES cases={len(got)} ok={len(got) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
