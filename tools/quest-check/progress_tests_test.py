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




def edit(text, *pairs):
    for a, b in pairs:
        assert a in text, a
        text = text.replace(a, b)
    return text


def with_write(expr, before="", more=""):
    """MAIN with one more write, `setState(expr)`, after the lines `before`; `more` = extra constants or functions."""
    return edit(MAIN, ("setState(ASKED)\n", f"setState(ASKED)\n        {before}\n        setState({expr})\n"),
                ("    companion object {\n", f"{more}\n\n    companion object {{\n"))


RENUMBER = edit(MAIN, ("ASKED = 10", "ASKED = 20"), ("GEARED = 20", "GEARED = 25"))
WHOLE = "demo\t*\tthe helper has no progress numbers\n"
PIN = 'pinned(GROUP, Demo.ASKED to "talkToBob", Demo.GEARED to "dive")'
ALL = edit(TEST, ('Demo.GEARED to "dive"', 'Demo.GEARED to "dive", Demo.WET to "surface"'))
NONE = ["writes 10", "writes 20"]
WET = "    private val x = 0\n    object More {\n        const val WET = 25\n    }"
# one write of each kind that can't be read: the same code in the base, then one number elsewhere in it changed
HIDDEN = {
    "arithmetic": with_write("state + STEP", more="    object More {\n        const val STEP = 3\n    }"),
    "a local var": with_write("next", "var next = 10\n        next = 3"),
    "a list": with_write("ALL[1]", more="    private val ALL = listOf(10, 3)"),
    "a plain val outside": with_write("LATER", more="    private val LATER = 3"),
    "maxOf in a helper": with_write("maxOf(state, 3)"),
    "a default argument": edit(with_write("10", "jump()"), ("    companion", "    private fun jump(to: Int = 3) = setState(to)\n\n    companion")),
    "a lambda": with_write("10", "listOf(3).forEach { to -> setState(to) }"),
    "a property setter": with_write("10", "stage = 3", "    private var stage: Int\n        get() = 0\n        set(value) = player.setQuestState(DEMO, value)"),
    "a direct varbit write": with_write("10", "VarPlayerIntMapSetter.set(player, DemoBits.demo, 3)"),
    "vars[..] =": with_write("10", "vars[DemoBits.demo] = 3"),
    "a function reference": with_write("10", "later(3, ::reach)"),
    "a sum in a constant": with_write("SUM", more="    object More {\n        const val SUM = 10 + 3\n    }"),
    "one unreadable arm": with_write("if (state == 0) ASKED else next(3)"),
    "a QuestDef it can't read": edit(with_write("10", "other(3)"), ('QuestDef(name = "Demo", varbit = { DemoBits.demo }, complete = DONE)', 'QuestDef("Demo", DemoBits.demo, DONE)')),
    "a real() that is no plain table": with_write("real(ASKED)", more="    private fun real(stage: Int): Int = stage * 3"),
}
FREE = "    private fun free(quest: QuestDef) {\n        if (questState(quest) < quest.complete) completeQuest(quest)\n    }"
REAL = edit(MAIN, ("setQuestState(DEMO, value)", "setQuestState(DEMO, real(value))"), ("ASKED = 10", "ASKED = 1"), ("GEARED = 20", "GEARED = 2"),
            ("        val DEMO", "        fun real(stage: Int): Int =\n            when (stage) {\n                ASKED -> 10\n"
                                  "                in GEARED..3 -> 20\n                else -> stage\n            }\n\n        val DEMO"))
REAL_TEST = edit(TEST, ("Demo.ASKED", "Demo.real(Demo.ASKED)"), ("Demo.GEARED", "Demo.real(Demo.GEARED)"))
LOCAL = edit(MAIN, ("setState(ASKED)\n", "{\n            val next =\n                when (state) {\n                    0 -> ASKED\n"
                                         "                    else -> return\n                }\n            setState(next)\n        }\n"))
# name -> (needed, pinned, texts the problems must hold one by one: none = green, what judge gets)
CASES = {
    "new quest, all pinned": (2, 2, [], {}),
    "new quest, no test": (2, 0, ["demo: writes 10", "demo: writes 20"], dict(test=None)),
    "a test that compares nothing": (2, 0, NONE, dict(test=edit(TEST, (PIN, "pinned(GROUP)")))),
    "a test that only reads the table": (2, 0, NONE, dict(test=edit(TEST, (PIN, 'check(File("qh_steps.tsv").isFile)')))),
    "one number left out": (2, 1, ["writes 20"], dict(test=edit(TEST, (', Demo.GEARED to "dive"', "")))),
    "bare numbers instead of constants": (2, 0, NONE, dict(test=edit(TEST, ("Demo.ASKED", "10"), ("Demo.GEARED", "20")))),
    "the test's own constants": (2, 0, ["can't work out", "can't work out", *NONE], dict(test=edit(
        TEST, ("Demo.ASKED", "MINE"), ("Demo.GEARED", "MINE"), ('const val GROUP', 'const val MINE = 10\n        const val GROUP')))),
    "pins without @Test": (2, 0, NONE, dict(test=edit(TEST, ("@Test", "")))),
    "pins in a disabled test": (2, 0, NONE, dict(test=edit(TEST, ("@Test", "@Disabled\n    @Test")))),
    "pins after @Test @Disabled": (2, 0, NONE, dict(test=edit(TEST, ("@Test", "@Test\n    @Disabled")))),
    "a disabled test class": (2, 0, NONE, dict(test=edit(TEST, ("class DemoProgressTest", '@Disabled("later")\nclass DemoProgressTest')))),
    "commented-out pins": (2, 0, NONE, dict(test=edit(TEST, (PIN, "pinned(GROUP) // " + PIN)))),
    "old numbers in another call": (2, 0, NONE, dict(test=edit(TEST, ("pinned(", "caught(")))),
    "pins for another quest": (2, 0, NONE, dict(test=edit(TEST, ('GROUP = "demo"', 'GROUP = "other"')))),
    "a step that isn't at that number": (2, 1, ["is 20, where Quest Helper has ['dive']", "writes 20"],
                                         dict(test=edit(TEST, ('to "dive"', 'to "surface"')))),
    "untouched quest without a test": (0, 0, [], dict(base=MAIN, test=None)),
    "other code changed": (0, 0, [], dict(base=MAIN, main=edit(MAIN, ("talk()", "chat()")), test=None)),
    "constant renamed, same number": (0, 0, [], dict(base=MAIN, main=edit(MAIN, ("ASKED", "TOLD")), test=None)),
    "a second write of the same number": (0, 0, [], dict(base=MAIN, main=with_write("GEARED"), test=None)),
    "constants renumbered, writes untouched": (2, 0, ["writes 20", "writes 25"], dict(base=MAIN, main=RENUMBER, test=None)),
    "renumbered, test left as it was": (2, 0, ["is 20, where", "is 25, where", "writes 20", "writes 25"], dict(base=MAIN, main=RENUMBER)),
    "two constants swapped": (2, 0, NONE, dict(base=MAIN, test=None, main=edit(MAIN, ("ASKED = 10", "ASKED = 20"), ("GEARED = 20", "GEARED = 10")))),
    "one number added": (1, 0, ["writes 25"], dict(base=MAIN, main=with_write("25"), test=None)),
    "a write taken away needs a pin too": (0, 0, ["no test pins any"], dict(base=MAIN, main=edit(MAIN, ("reach(GEARED)", "mes()")), test=None)),
    "the last number of the quest": (2, 2, [], dict(main=with_write("DONE"))),
    "a number past the last one": (3, 2, ["writes 40"], dict(main=with_write("40"))),
    "number Quest Helper hasn't": (2, 1, ["writes 15, not pinned to a Quest Helper step (has there: nothing"],
                                   dict(main=edit(MAIN, ("= 10", "= 15")), test=edit(TEST, ('Demo.ASKED to "talkToBob", ', "")))),
    "the same with a reason": (2, 1, [], dict(main=edit(MAIN, ("= 10", "= 15")), test=edit(TEST, ('Demo.ASKED to "talkToBob", ', "")),
                                              allow="demo\t15\tours alone: between two steps\n")),
    "a reason that is too short": (2, 2, ["reason of 10"], dict(allow="demo\t15\tshort\n")),
    "a reason for a number that's gone": (2, 2, ["15 isn't needed"], dict(allow="demo\t15\tours alone: between two steps\n")),
    "an old reason still in use": (1, 0, ["writes 25"], dict(base=MAIN, main=with_write("25"), test=None,
                                                             allow="demo\t20\tours alone: between two steps\n")),
    "quest without a helper": (0, 0, ["no Quest Helper match"], dict(steps="zzz\t1\tx\tNpcStep\n", test=None)),
    "a helper whose name only looks alike": (0, 0, ["no Quest Helper match"], dict(quest="dragonslayer2", steps=STEPS.replace("demo\t", "dragonslayer\t"))),
    "a helper whose name starts with the": (2, 0, NONE, dict(quest="magearena", test=None, steps=STEPS.replace("demo\t", "themagearenai\t"))),
    "no helper, whole quest excused": (0, 0, [], dict(steps="zzz\t1\tx\tNpcStep\n", test=None, allow=WHOLE)),
    "whole quest excused, though it has a helper": (2, 2, ["excuse single numbers"], dict(allow=WHOLE)),
    "if inside the call": (3, 2, ["writes 25"], dict(main=with_write("if (state == 77) ASKED else 25"))),
    "a call in the if's condition": (3, 2, ["writes 25"], dict(main=with_write("if (real(state) == 77) ASKED else 25"))),
    "when inside the call": (3, 2, ["writes 25"], dict(main=with_write("when (state) { 77 -> ASKED; else -> 25 }"))),
    "a named argument": (3, 2, ["writes 25"], dict(main=with_write("value = 25"))),
    "a local val": (2, 2, [], dict(main=LOCAL)),
    "a local val, number changed": (1, 0, ["writes 11"], dict(base=LOCAL, main=edit(LOCAL, ("ASKED = 10", "ASKED = 11")), test=None)),
    "real() table, all pinned": (2, 2, [], dict(main=REAL, test=REAL_TEST)),
    "real() table changed": (1, 0, ["writes 25"], dict(base=REAL, main=edit(REAL, ("3 -> 20", "3 -> 25")), test=None)),
    "real() table, pins of our own numbers": (2, 0, ["is 1, where", "is 2, where", *NONE], dict(main=REAL)),
    "new quest whose writes aren't seen": (0, 0, ["no progress write found"], dict(main=edit(MAIN, ("setQuestState", "put"), ("DEMO, value", "value")))),
    "its own function that completes it": (2, 2, [], dict(main=with_write("10", "free(DEMO)", FREE))),
    "its own function that writes it": (3, 2, ["missing [25]"], dict(main=with_write("10", "free(DEMO)", edit(FREE, ("completeQuest(quest)", "put(quest, 25)"))))),
    "unreadable, only text changed": (0, 0, [], dict(base=with_write("state + 3", 'mes("a")'), main=with_write("state + 3", 'mes("b") // c'), test=None)),
    "unreadable, every number pinned": (3, 3, [], dict(main=with_write("state + 3", more=WET), test=edit(ALL, ("Demo.WET", "More.WET")))),
    "unreadable, one number never used": (3, 2, [], dict(main=with_write("state + 3"), allow="demo\t25\tskipped: we surface by itself\n")),
}
for what, kt in HIDDEN.items():
    CASES[f"unreadable, untouched: {what}"] = (0, 0, [], dict(base=kt, main=kt, test=None))
    CASES[f"unreadable, number changed: {what}"] = (3, 0, ["can't be read, so every number"], dict(base=kt, main=edit(kt, ("3", "4")), test=None))
    CASES[f"unreadable, new quest: {what}"] = (3, 2, ["missing [25]"], dict(main=kt))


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
        n, bad, _ = judge(**args)
        good = (n["needed"], n["pinned"]) == (needed, pinned) and bool(bad) == bool(want) and len(bad) == len(want) \
            and all(any(w in b for b in bad) for w in want)
        ok += good
        print(f"{'ok  ' if good else 'FAIL'} {name}" + ("" if good else f"  [needed={n['needed']} pinned={n['pinned']} {bad}]"))
    n, bad, _ = parts()
    good = n["touched"] == 2 and n["pinned"] == 2 and [b.split(",")[0] for b in bad] == ["demo@other_var: writes 5", "demo@other_var: writes 20"]
    ok += good
    print(f"{'ok  ' if good else 'FAIL'} two quests in one dir" + ("" if good else f"  [{dict(n)} {bad}]"))
    print(f"PROGRESS-TESTS-FIXTURES cases={len(CASES) + 1} ok={ok}")
    return 0 if ok == len(CASES) + 1 else 1


if __name__ == "__main__":
    sys.exit(main())
