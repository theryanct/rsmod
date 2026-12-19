#!/usr/bin/env python3
"""progress_tests.py on small made-up quests: which changes need a pin, and which pins count."""
import os
import shutil
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import progress_tests as pt  # noqa: E402

TEST_DIR = pt.TESTS + "/org/rsmod/content/quests/demo/"
MAIN = """package org.rsmod.content.quests.demo
class Demo {
    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(DEMO, value)

    private fun ProtectedAccess.talk() {
        if (state == 0) setState(ASKED)
        if (state == ASKED) reach(GEARED)
    }

    /* setState(99) */
    private fun ProtectedAccess.reach(to: Int) {
        if (state < to) setState(to)
    }

    companion object {
        const val ASKED = 10
        const val GEARED = 20
        const val DONE = 30
        val DEMO = QuestDef(name = "Demo", varbit = { DemoBits.demo }, complete = DONE)
    }
}
object DemoBits : VarBitReferences() {
    val demo = find("demo_var")
}
"""
TEST = """package org.rsmod.content.quests.demo
/** Reads qh_steps.tsv. */
class DemoProgressTest {
    @Test
    fun `follows quest helper`() =
        pinned(GROUP, Demo.ASKED to "talkToBob", Demo.GEARED to "dive")

    private companion object {
        const val GROUP = "demo"
    }
}
"""
STEPS = "demo\t0\tstart\tNpcStep\ndemo\t10\ttalkToBob\tNpcStep\ndemo\t20\tdive\tNpcStep\ndemo\t25\tsurface\tNpcStep\n"


def judge(main=MAIN, test=TEST, base=None, allow="", steps=STEPS, quest="demo"):
    """The problems and counts for a quest on a branch; base = the same quest on main, None = it is new there."""
    d = tempfile.mkdtemp(prefix="pt-")
    try:
        files = {f"new/{pt.qs.QUESTS}/{quest}/Demo.kt": main, "new/" + pt.STEPS: steps, "new/" + pt.ALLOW: allow,
                 "new/" + TEST_DIR.replace("/demo/", f"/{quest}/") + "DemoProgressTest.kt": test}
        if base is not None:
            files[f"old/{pt.qs.QUESTS}/{quest}/Demo.kt"] = base
        for path, text in files.items():
            if text is not None:
                os.makedirs(os.path.dirname(os.path.join(d, path)), exist_ok=True)
                with open(os.path.join(d, path), "w", encoding="utf-8") as w:
                    w.write(text)
        return pt.check(d + "/new", d + "/old", [quest])
    finally:
        shutil.rmtree(d, ignore_errors=True)


SWAP = MAIN.replace("ASKED = 10", "ASKED = 20").replace("GEARED = 20", "GEARED = 25")
WHOLE = "demo\t*\tthe helper has no progress numbers\n"
PIN = 'pinned(GROUP, Demo.ASKED to "talkToBob", Demo.GEARED to "dive")'
# name -> (needed, pinned, texts the problems must hold one by one: none = green, what judge gets)
CASES = {
    "new quest, all pinned": (2, 2, [], {}),
    "new quest, no test": (2, 0, ["demo: writes 10", "demo: writes 20"], dict(test=None)),
    "a test that compares nothing": (2, 0, ["writes 10", "writes 20"], dict(test=TEST.replace(PIN, "pinned(GROUP)"))),
    "a test that only reads the table": (2, 0, ["writes 10", "writes 20"], dict(test=TEST.replace(PIN, 'check(File("qh_steps.tsv").isFile)'))),
    "one number left out": (2, 1, ["writes 20"], dict(test=TEST.replace(', Demo.GEARED to "dive"', ""))),
    "pins without @Test": (2, 0, ["writes 10", "writes 20"], dict(test=TEST.replace("@Test", ""))),
    "pins in a disabled test": (2, 0, ["writes 10", "writes 20"], dict(test=TEST.replace("@Test", "@Disabled\n    @Test"))),
    "pins after @Test @Disabled": (2, 0, ["writes 10", "writes 20"], dict(test=TEST.replace("@Test", "@Test\n    @Disabled"))),
    "commented-out pins": (2, 0, ["writes 10", "writes 20"], dict(test=TEST.replace(PIN, "pinned(GROUP) // " + PIN))),
    "old numbers in another call": (2, 0, ["writes 10", "writes 20"], dict(test=TEST.replace("pinned(", "caught("))),
    "pins for another quest": (2, 0, ["writes 10", "writes 20"], dict(test=TEST.replace('GROUP = "demo"', 'GROUP = "other"'))),
    "a step that isn't at that number": (2, 1, ["is 20, where Quest Helper has ['dive']", "writes 20"],
                                         dict(test=TEST.replace('to "dive"', 'to "surface"'))),
    "untouched quest without a test": (0, 0, [], dict(base=MAIN, test=None)),
    "other code changed": (0, 0, [], dict(base=MAIN, main=MAIN.replace("talk()", "chat()"), test=None)),
    "constant renamed, same number": (0, 0, [], dict(base=MAIN, main=MAIN.replace("ASKED", "TOLD"), test=None)),
    "constants renumbered, writes untouched": (1, 0, ["writes 25"], dict(base=MAIN, main=SWAP, test=None)),
    "renumbered, test left as it was": (1, 0, ["is 20, where", "is 25, where", "writes 25"], dict(base=MAIN, main=SWAP)),
    "one number added": (1, 0, ["writes 25"], dict(base=MAIN, main=MAIN.replace("setState(ASKED)", "setState(25)"), test=None)),
    "a write taken away needs a pin too": (0, 0, ["no test pins any"], dict(base=MAIN, main=MAIN.replace("reach(GEARED)", "mes()"), test=None)),
    "number Quest Helper hasn't": (2, 1, ["writes 15, not pinned to a Quest Helper step (has there: nothing"], dict(main=MAIN.replace("= 10", "= 15"),
                                   test=TEST.replace('Demo.ASKED to "talkToBob", ', ""))),
    "the same with a reason": (2, 1, [], dict(main=MAIN.replace("= 10", "= 15"), test=TEST.replace('Demo.ASKED to "talkToBob", ', ""),
                                              allow="demo\t15\tours alone: between two steps\n")),
    "a reason that is too short": (2, 2, ["reason of 10"], dict(allow="demo\t15\tshort\n")),
    "a reason for a number that's gone": (2, 2, ["no longer writes 15"], dict(allow="demo\t15\tours alone: between two steps\n")),
    "an old reason still in use": (1, 0, ["writes 25"], dict(base=MAIN, main=MAIN.replace("setState(ASKED)", "setState(ASKED); setState(25)"), test=None,
                                          allow="demo\t20\tours alone: between two steps\n")),
    "quest without a helper": (0, 0, ["no Quest Helper match"], dict(steps="zzz\t1\tx\tNpcStep\n", test=None)),
    "a helper whose name only looks alike": (0, 0, ["no Quest Helper match"], dict(quest="dragonslayer2", steps=STEPS.replace("demo\t", "dragonslayer\t"))),
    "the same, whole quest excused": (0, 0, [], dict(steps="zzz\t1\tx\tNpcStep\n", test=None, allow=WHOLE)),
    "a number worked out at run time": (2, 2, ["can't work out the number in `state + 10`"],
                                        dict(main=MAIN.replace("setState(ASKED)", "setState(ASKED); setState(state + 10)"))),
    "if inside the call": (3, 2, ["writes 25"], dict(main=MAIN.replace("setState(ASKED)", "setState(if (state == 77) ASKED else 25)"))),
    "a call in the if's condition": (3, 2, ["writes 25"], dict(main=MAIN.replace("setState(ASKED)", "setState(if (real(state) == 77) ASKED else 25)"))),
    "an if without any number": (2, 2, ["can't work out the number in `if"], dict(main=MAIN.replace("setState(ASKED)", "setState(ASKED); setState(if (a) b else c)"))),
    "new quest whose writes aren't seen": (0, 0, ["no progress write found"], dict(main=MAIN.replace("setQuestState", "put").replace("setState", "save"))),
}


def parts():
    """Two quests in one dir, each on its own var and with its own numbers: one right, one without a pin."""
    d = tempfile.mkdtemp(prefix="pt-")
    try:
        q = f"{d}/new/{pt.qs.QUESTS}/demo"
        other = MAIN.replace("Demo", "Other").replace("DEMO", "OTHER").replace("demo_var", "other_var").replace("ASKED = 10", "ASKED = 5")
        for path, text in ((q + "/a/Demo.kt", MAIN), (q + "/b/Other.kt", other), (d + "/new/" + pt.ALLOW, ""),
                           (d + "/new/" + TEST_DIR + "T.kt", TEST.replace('"demo"', '"demo@demo_var"')),
                           (d + "/new/" + pt.STEPS, STEPS + "".join(
                               ln.replace("demo\t", g + "\t", 1) + "\n" for g in ("demo@demo_var", "demo@other_var") for ln in STEPS.splitlines()))):
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "w", encoding="utf-8") as w:
                w.write(text)
        return pt.check(d + "/new", d + "/old", ["demo"])
    finally:
        shutil.rmtree(d, ignore_errors=True)


def main():
    ok = 0
    for name, (needed, pinned, want, args) in CASES.items():
        n, bad = judge(**args)
        good = (n["needed"], n["pinned"]) == (needed, pinned) and bool(bad) == bool(want) and len(bad) == len(want) \
            and all(any(w in b for b in bad) for w in want)
        ok += good
        print(f"{'ok  ' if good else 'FAIL'} {name}" + ("" if good else f"  [needed={n['needed']} pinned={n['pinned']} {bad}]"))
    n, bad = parts()
    good = n["touched"] == 2 and n["pinned"] == 2 and [b.split(",")[0] for b in bad] == ["demo@other_var: writes 5", "demo@other_var: writes 20"]
    ok += good
    print(f"{'ok  ' if good else 'FAIL'} two quests in one dir" + ("" if good else f"  [{dict(n)} {bad}]"))
    print(f"PROGRESS-TESTS-FIXTURES cases={len(CASES) + 1} ok={ok}")
    return 0 if ok == len(CASES) + 1 else 1


if __name__ == "__main__":
    sys.exit(main())
