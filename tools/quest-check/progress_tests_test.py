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


def judge(main=MAIN, test=TEST, base=None, allow="", steps=STEPS, quest="demo", spec=None):
    """The problems and counts for a quest on a branch; base = the same quest on main, None = it is new there."""
    d = tempfile.mkdtemp(prefix="pt-")
    try:
        files = {f"new/{pt.qs.QUESTS}/{quest}/Demo.kt": main, "new/" + pt.STEPS: steps, "new/" + pt.ALLOW: allow,
                 "new/" + TEST_DIR.replace("/demo/", f"/{quest}/") + "DemoProgressTest.kt": test}
        if base is not None:
            files[f"old/{pt.qs.QUESTS}/{quest}/Demo.kt"] = base
        files["new/" + pt.SPECS + "/demo.toml"] = spec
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
    "a writer nothing here calls": with_write("10", more="    internal fun ProtectedAccess.jump(to: Int) = setState(to)\n    // 3\n    private val y = 3"),
    "DemoBits.run": with_write("10", "DemoBits.run { vars[demo] = 3 }"),
    "the QuestDef under another name": "import a.Demo.Companion.DEMO as Q\n" + with_write("10", "player.setQuestState(Q, 3)"),
    "a local val of another type": with_write("10", "hop(10)", "    private fun hop(to: Int) {\n        val to: Int? = 3\n        setState(to)\n    }"),
    "a local val with an operator at the line's end": with_write("next", "val next = GEARED +\n            3"),
    "vars[..]++": with_write("10", "vars[DemoBits.demo]++ // x\n        mes(3)"),
    "an infix writer": with_write("10", "player goTo 3", "    private infix fun Player.goTo(to: Int) {\n        setQuestState(DEMO, to)\n    }"),
    "a local val that goes on on the next line": with_write("next", "val next = GEARED\n            .coerceAtLeast(3)"),
    "a lambda's value named like a local val": with_write("next", "val next = ASKED\n        listOf(3).forEach { next -> setState(next) }"),
    "a loop's value named like a local val": with_write("next", "val next = ASKED\n        for (next in listOf(3)) setState(next)"),
    "a loop's value named like a parameter": with_write("10", "hop(10)", "    private fun hop(to: Int) {\n        for (to in listOf(3)) setState(to)\n    }"),
    "a destructured value named like a parameter": with_write("10", "hop(10)", "    private fun hop(to: Int) {\n        val (a, to) = 1 to 3\n        setState(to)\n    }"),
    "two local vals of one name": with_write("next", "run { val next = 3 }\n        val next = 10"),
    "a plain val named like another object's constant": with_write("STEP", more="    private val STEP = 3\n    object More {\n        const val OTHER = 1\n    }")
    + "object Z {\n    const val STEP = 10\n}\n",
    "vars[..] +=": with_write("10", "vars[DemoBits.demo] += 3"),
    "the QuestDef's own var": with_write("10", "player.vars[DEMO.varbit!!()] = 3"),
    "an own function that writes the QuestDef's var": with_write("10", "putIt(DEMO, 3)", "    private fun putIt(q: QuestDef, to: Int) {\n        player.vars[q.varbit!!()] = to\n    }"),
    "an own writer with a framework name": with_write("10", "grant(DEMO, 3)", "    private fun grant(q: QuestDef, to: Int) {\n        put(q, to)\n    }"),
    "a delegate on the var": with_write("10", "stage = 3", "    private var stage by varbit(DemoBits.demo)"),
    "an own varbit() that writes": with_write("10", "varbit(DemoBits.demo)", "    private fun varbit(type: VarBitType) {\n        put(type, 3)\n    }"),
    "a list whose var is handed on": with_write("10", "listOf(DemoBits.demo to 5).count { (b, n) -> put(b, 3) }"),
    "with(the refs object)": with_write("10", "with(DemoBits) { vars[demo] = 3 }"),
    "the refs object under another name": "import a.DemoBits as DB\n" + with_write("10", "put(DB.demo, 3)"),
    "a real() that is no plain table": with_write("real(ASKED)", more="    private fun real(stage: Int): Int = stage * 3"),
}
FREE = "    private fun free(quest: QuestDef) {\n        if (questState(quest) < quest.complete) completeQuest(quest)\n    }"
NO_NUMBERS = "demo\t0\tstart\tNpcStep\ndemo\t77\tx\tNpcStep\n"
JUMP = with_write("10", more="    internal fun ProtectedAccess.jump(to: Int) {\n        setState(to)\n    }")
CALLER = "class Cal {\n    private fun jump(s: String) = mes(s)\n    fun ProtectedAccess.go() {\n        demo.jump(13)\n    }\n}\n"
ONE_LINERS = edit(MAIN, ("value)\n\n    private fun ProtectedAccess.talk() {\n",
                         "value)\n    private fun ProtectedAccess.reach2(value: Int) {\n        if (state < value) setState(value)\n\n"
                         "        mes()\n        if (state == 3) setState(value)\n    }\n\n    private fun ProtectedAccess.talk() {\n        reach2(25)\n"))
TWICE = "class B {\n    fun ProtectedAccess.go() = player.setQuestState(DEMO, ASKED)\n\n    companion object {\n        const val ASKED = 20\n    }\n}\n"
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
    "a disabled test class": (2, 0, NONE, dict(test=edit(
        TEST, ("class DemoProgressTest {\n", '@Disabled("later")\nclass DemoProgressTest {\n    private val x = 0\n\n')))),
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
    "a write taken away needs a pin too": (0, 0, ["no test pins any"], dict(base=MAIN, main=edit(MAIN, ("reach(GEARED)", "reach(ASKED)")), test=None)),
    "a write taken away that nothing can pin": (0, 0, [], dict(base=MAIN, main=edit(MAIN, ("reach(GEARED)", "reach(ASKED)")), test=None,
                                                              steps="demo\t0\tstart\tNpcStep\ndemo\t77\tx\tNpcStep\n")),
    "a constant moved to the end": (0, 0, ["GEARED was [20] and is now 30, the quest's end"], dict(
        base=MAIN, main=edit(MAIN, ("GEARED = 20", "GEARED = 30")), test=edit(TEST, (', Demo.GEARED to "dive"', "")))),
    "a constant moved to the start": (0, 0, ["ASKED was [10] and is now 0, the quest's start"], dict(
        base=MAIN, main=edit(MAIN, ("ASKED = 10", "ASKED = 0")), test=edit(TEST, ('Demo.ASKED to "talkToBob", ', "")))),
    "the same in a quest without Quest Helper numbers": (0, 0, ["is now 30", "no test pins any"], dict(
        base=MAIN, main=edit(MAIN, ("GEARED = 20", "GEARED = 30")), test=None, steps=NO_NUMBERS)),
    "its start in a quest without Quest Helper numbers": (0, 0, ["is now 0", "no test pins any"], dict(
        base=MAIN, main=edit(MAIN, ("ASKED = 10", "ASKED = 0")), test=None, steps=NO_NUMBERS)),
    "another constant written, without Quest Helper numbers": (0, 0, ["no test pins any"], dict(
        base=MAIN, main=edit(MAIN, ("reach(GEARED)", "reach(DONE)")), test=None, steps=NO_NUMBERS)),
    "the quest's end itself renumbered": (0, 0, [], dict(
        base=with_write("DONE"), main=edit(with_write("DONE"), ("DONE = 30", "DONE = 31")), test=edit(TEST, ('Demo.ASKED to "talkToBob", ', "")))),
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
    "after a quote character": (3, 2, ["writes 25"], dict(main=with_write("10", "if (c == '\"') setState(25) // \""))),
    "a named argument": (3, 2, ["writes 25"], dict(main=with_write("value = 25"))),
    "a local val": (2, 2, [], dict(main=LOCAL)),
    "a local val, number changed": (1, 0, ["writes 11"], dict(base=LOCAL, main=edit(LOCAL, ("ASKED = 10", "ASKED = 11")), test=None)),
    "real() table, all pinned": (2, 2, [], dict(main=REAL, test=REAL_TEST)),
    "real() table changed": (1, 0, ["writes 25"], dict(base=REAL, main=edit(REAL, ("3 -> 20", "3 -> 25")), test=None)),
    "real() table, pins of our own numbers": (2, 0, ["is 1, where", "is 2, where", *NONE], dict(main=REAL)),
    "new quest whose writes aren't seen": (0, 0, ["no progress write found"], dict(main=edit(MAIN, ("setQuestState", "put"), ("DEMO, value", "value")))),
    "a one-line function right above another": (3, 2, ["writes 25"], dict(main=ONE_LINERS)),
    "the var only counted in a list": (2, 2, [], dict(main=with_write("10", "listOf(DemoBits.demo to 5).count { (b, n) -> player.vars[b] < n }"))),
    "its own plain varbit()": (2, 2, [], dict(main=with_write("10", "varbit(DemoBits.demo)", "    private fun varbit(type: VarBitType): Int = vars[type]"))),
    "a framework name on an own function without QuestDef": (2, 2, [], dict(main=with_write(
        "10", "JournalStages.register(DEMO) { 1 }", "    fun register(owner: String) {\n        put(owner)\n    }"))),
    "its own function that completes it": (2, 2, [], dict(main=with_write("10", "free(DEMO)", FREE))),
    "its own function that writes it": (3, 2, ["missing [25]"], dict(main=with_write("10", "free(DEMO)", edit(FREE, ("completeQuest(quest)", "put(quest, 25)"))))),
    "unreadable, only text changed": (0, 0, [], dict(base=with_write("state + 3", 'mes("a")'), main=with_write("state + 3", 'mes("b") // c'), test=None)),
    "unreadable, every number pinned": (3, 3, [], dict(main=with_write("state + 3", more=WET), test=edit(ALL, ("Demo.WET", "More.WET")))),
    "unreadable, one number never used": (3, 2, [], dict(main=with_write("state + 3"), allow="demo\t25\tskipped: we surface by itself\n")),
}
# a number the quest's spec sets: excused only while the quest can't be read and the spec really sets it
ODD = with_write("state + 3")
SPEC = '[[talk]]\nthen = ["take:coins", "set_state:25"]  # "set_state:99"\nsection = "set_state:98 is text"\n'
SPEC_ROW = "demo\t25\tspec demo.toml: the talk sets it\n"
BIND = edit(MAIN, ("    companion object {\n", "    init {\n        with(spec) { bind(DEMO, SPEC, Demo::class.java, hooks()) }\n"
                   "    }\n\n    companion object {\n        const val SPEC = \"demo\"\n"))
CASES |= {
    "spec row, the spec sets it": (3, 2, [], dict(main=ODD, allow=SPEC_ROW, spec=SPEC)),
    "spec row, the spec sets it, untouched": (0, 0, [], dict(base=ODD, main=ODD, test=None, allow=SPEC_ROW, spec=SPEC)),
    "spec row, the spec sets another number, untouched": (
        0, 0, ["doesn't set 25"], dict(base=ODD, main=ODD, test=None, allow=SPEC_ROW, spec=edit(SPEC, ("set_state:25", "set_state:20")))),
    "spec row, only in a comment": (
        0, 0, ["doesn't set 99"], dict(base=ODD, main=ODD, test=None, allow=edit(SPEC_ROW, ("25", "99")), spec=SPEC)),
    "spec row, only in other text": (
        0, 0, ["doesn't set 98"], dict(base=ODD, main=ODD, test=None, allow=edit(SPEC_ROW, ("25", "98")), spec=SPEC)),
    "spec row, no such spec": (0, 0, ["no such spec"], dict(base=ODD, main=ODD, test=None, allow=SPEC_ROW)),
    "spec row, no file named": (
        0, 0, ["no such spec"], dict(base=ODD, main=ODD, test=None, allow="demo\t25\tspec sets it in a talk\n", spec=SPEC)),
    "spec row left behind, untouched": (
        0, 0, ["can read the quest now"], dict(base=MAIN, main=MAIN, test=None, allow=SPEC_ROW, spec=SPEC)),
    "spec row left behind when the quest became readable": (
        0, 0, ["can read the quest now", "25 isn't needed", "no test pins any"], dict(base=ODD, main=MAIN, test=None, allow=SPEC_ROW, spec=SPEC)),
    # #1429: a spec quest's `with(spec) { bind(QUEST, SPEC, ..) }` writes its spec's set_state numbers, so it is readable
    "spec quest: bind writes the spec's numbers": (3, 2, ["writes 25"], dict(main=BIND, spec=SPEC)),
    "spec quest: bind of a spec that isn't there": (3, 2, ["missing [25]"], dict(main=BIND)),
    "spec row of a quest that is gone": (
        0, 0, ["no such quest"], dict(base=MAIN, main=MAIN, test=None, allow=edit(SPEC_ROW, ("demo\t", "gone\t")), spec=SPEC)),
}
for what, kt in HIDDEN.items():
    CASES[f"unreadable, untouched: {what}"] = (0, 0, [], dict(base=kt, main=kt, test=None))
    CASES[f"unreadable, number changed: {what}"] = (3, 0, ["this lint can't read"], dict(base=kt, main=edit(kt, ("3", "4")), test=None))
    CASES[f"unreadable, new quest: {what}"] = (3, 2, ["missing [25]"], dict(main=kt))


def two_files(new, old):
    """Demo.kt and B.kt against their base, without a test -> (needed, problems)."""
    d = tempfile.mkdtemp(prefix="pt-")
    try:
        files = {"new/" + pt.STEPS: STEPS, "new/" + pt.ALLOW: ""}
        for side, (main, b) in (("new", new), ("old", old)):
            files.update({f"{side}/{pt.qs.QUESTS}/demo/Demo.kt": main, f"{side}/{pt.qs.QUESTS}/demo/B.kt": b})
        for path, text in files.items():
            os.makedirs(os.path.dirname(os.path.join(d, path)), exist_ok=True)
            with open(os.path.join(d, path), "w", encoding="utf-8") as w:
                w.write(text)
        n, bad, _ = pt.check(d + "/new", d + "/old", ["demo"])
        return n["needed"], bad
    finally:
        shutil.rmtree(d, ignore_errors=True)


def parts(allow="", base=False):
    """Two quests in one dir, each on its own var and with its own numbers: one right, one without a pin. With `base`,
    main has both and only the first one changed."""
    d = tempfile.mkdtemp(prefix="pt-")
    try:
        q = f"{d}/new/{pt.qs.QUESTS}/demo"
        other = MAIN.replace("Demo", "Other").replace("DEMO", "OTHER").replace("demo_var", "other_var").replace("ASKED = 10", "ASKED = 5")
        for path, text in ((q + "/a/Demo.kt", MAIN), (q + "/b/Other.kt", other), (d + "/new/" + pt.ALLOW, allow),
                           *([(q.replace("/new/", "/old/") + "/a/Demo.kt", edit(MAIN, ("ASKED = 10", "ASKED = 7"))),
                              (q.replace("/new/", "/old/") + "/b/Other.kt", other)] if base else []),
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
    reason = "\t5\tours alone: between two steps\n"
    more = {
        "a row of another part that nobody touched": not parts("demo@other_var" + reason, base=True)[1],
        "a row of the touched part that it doesn't need": [b for b in parts("demo@demo_var" + reason, base=True)[1] if "5 isn't needed" in b],
        "a row of a part that doesn't exist": [b for b in parts("demo@gone" + reason, base=True)[1] if "5 isn't needed" in b],
        "a caller whose file has its own function of that name": two_files((JUMP, CALLER.replace("13", "25")), (JUMP, CALLER)) == (
            1, [b for b in two_files((JUMP, CALLER.replace("13", "25")), (JUMP, CALLER))[1] if "writes 25" in b]),
        "one name, two numbers, nothing changed": two_files((MAIN, TWICE), (MAIN, TWICE)) == (0, []),
        "one name, two numbers, other code changed": two_files((edit(MAIN, ("talk()", "chat()")), TWICE), (MAIN, TWICE)) == (0, []),
    }
    for name, good in more.items():
        ok += bool(good)
        print(f"{'ok  ' if good else 'FAIL'} {name}")
    total = len(CASES) + 1 + len(more)
    print(f"PROGRESS-TESTS-FIXTURES cases={total} ok={ok}")
    return 0 if ok == total else 1


if __name__ == "__main__":
    sys.exit(main())
