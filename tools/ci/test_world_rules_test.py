#!/usr/bin/env python3
"""Fixture for affected_tests.test_world_rules and round_start.with_test_world (12-29, r70b's release run 52492743055:
PrayerAltarsTest and NpcBarrierInteractionTest red, picked by no round). Prints one line per case and
TEST-WORLD-RULES-FIXTURES cases=N ok=M; exit 1 if any case fails."""
import os
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import affected_tests as AT  # noqa: E402
import round_start as r  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(HERE))
cases = []


def want(name, ok):
    cases.append(bool(ok))
    print(("ok   " if ok else "FAIL ") + name)


FEATURES = "api/player/src/main/kotlin/org/rsmod/api/player/features/PlayerFeatures.kt"
FLAGMAP = "engine/routefinder/src/main/kotlin/org/rsmod/routefinder/collision/CollisionFlagMap.kt"
SCOPE = "api/testing/src/main/kotlin/org/rsmod/api/testing/scope/GameTestScope.kt"

# ---- which changed files fire ---------------------------------------------------------------------------------------
want("xp: PlayerFeatures.kt changed -> the xp rule fires", AT.xp_rate_routes([FEATURES]) == [FEATURES])
want("collision: CollisionFlagMap.kt changed -> the collision rule fires", AT.test_collision_routes([FLAGMAP]) == [FLAGMAP])
want("collision: GameTestScope.kt changed -> the collision rule fires", AT.test_collision_routes([SCOPE]) == [SCOPE])
for path in (FEATURES, FLAGMAP, SCOPE):
    want(f"{path.rsplit('/', 1)[-1]} is a real file of this repo", os.path.isfile(os.path.join(ROOT, path)))
for path, what in (("api/player/src/main/kotlin/org/rsmod/api/player/features/FeatureMenu.kt", "the feature menu"),
                   ("api/player/src/integration/kotlin/org/rsmod/api/player/features/SkillXpDefaultTest.kt", "a test"),
                   ("engine/routefinder/src/test/kotlin/org/rsmod/routefinder/collision/CollisionFlagMapTest.kt", "a unit test"),
                   ("content/skills/prayer/src/main/kotlin/org/rsmod/content/skills/prayer/scripts/AltarOffering.kt", "one skill")):
    want(f"must not fire: only {what} changed", AT.test_world_rules([path], ROOT) == [])

# ---- the classes, from this repo ------------------------------------------------------------------------------------
xp = AT.marked_classes(AT.XP_MARK_RX)
coll = AT.marked_classes(AT.COLLISION_WRITE_RX)
want("xp: PrayerAltarsTest (r70b's red) is found, with its task", xp.get("PrayerAltarsTest") == ":content:quests:integration")
want("collision: NpcBarrierInteractionTest (r70b's red) is found, with its task",
     coll.get("NpcBarrierInteractionTest") == ":api:game-process:integration")
want("xp: more than the red one is found (a search, not a list)", len(xp) >= 10)
want("collision: more than the red one is found, from more than one module", len(coll) >= 10 and len(set(coll.values())) >= 3)

# ---- the search itself, on a made-up checkout -----------------------------------------------------------------------
with tempfile.TemporaryDirectory() as td:
    def put(rel, text):
        p = os.path.join(td, *rel.split("/"))
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w", encoding="utf-8") as f:
            f.write(text)

    put("content/a/src/integration/kotlin/x/ReadsXpTest.kt", "class ReadsXpTest {\n val n = it.statMap.getXP(stats.prayer)\n}\n")
    put("content/a/src/integration/kotlin/x/NoXpTest.kt", "class NoXpTest {\n val n = player.prayerLvl\n}\n")
    put("content/b/c/src/integration/kotlin/y/WritesTest.kt",
        "class WritesTest {\n fun f() { flags.add(1, 2, 0, CollisionFlag.WALL_NORTH) }\n}\n")
    put("content/b/c/src/integration/kotlin/y/AllocTest.kt", "class AllocTest {\n fun f() { allocZoneCollision(TILE) }\n}\n")
    put("content/b/c/src/integration/kotlin/y/ReadsOnlyTest.kt",
        "import org.rsmod.routefinder.flag.CollisionFlag\nclass ReadsOnlyTest {\n val b = flags[1, 2, 0] and CollisionFlag.WALL_NORTH\n}\n")
    put("content/b/c/src/main/kotlin/y/NotATestTest.kt", "class NotATestTest {\n fun f() { allocZoneCollision(TILE) }\n}\n")
    put("content/b/c/build/src/integration/kotlin/y/BuiltTest.kt", "class BuiltTest {\n fun f() { allocZoneCollision(TILE) }\n}\n")
    want("search: a test reading xp is found with its task; one that doesn't, isn't",
         AT.marked_classes(AT.XP_MARK_RX, td) == {"ReadsXpTest": ":content:a:integration"})
    want("search: tests writing collision (add with a flag, allocZoneCollision) are found; reading it, main code and build output are not",
         AT.marked_classes(AT.COLLISION_WRITE_RX, td) == {"AllocTest": ":content:b:c:integration",
                                                          "WritesTest": ":content:b:c:integration"})
    want("both rules fire together for both files", [w.split(":")[0] for w, _ in AT.test_world_rules([FEATURES, SCOPE], td)]
         == ["the default xp rates changed", "where a test's own collision writes land changed"])
    with tempfile.TemporaryDirectory() as empty:
        want("a checkout with no tests: the rule fires but names nothing (said, never silent)",
             AT.test_world_rules([FEATURES], empty) == [(f"the default xp rates changed: {FEATURES}", {})])

    # ---- round_start adds them ----------------------------------------------------------------------------------------
    t, p, added, read = r.with_test_world([SCOPE], [":content:a:integration"], ["*AllocTest", "*Other"], root=td)
    want("round_start: a class already named isn't named twice; the new one's module is added once",
         t == [":content:a:integration", ":content:b:c:integration"] and p == ["*AllocTest", "*Other", "*WritesTest"]
         and added == ["*WritesTest"] and read)
    want("round_start: nothing on either list changed -> nothing added",
         r.with_test_world(["content/x/src/main/kotlin/A.kt"], [":a"], ["*A"], root=td) == ([":a"], ["*A"], [], True))
    want("round_start: a rule fired but named no class -> nothing added, read=False",
         r.with_test_world([FEATURES], [":a"], ["*A"], found=[("why", {})]) == ([":a"], ["*A"], [], False))

n, ok = len(cases), sum(cases)
print(f"TEST-WORLD-RULES-FIXTURES cases={n} ok={ok}")
sys.exit(0 if n == ok else 1)
