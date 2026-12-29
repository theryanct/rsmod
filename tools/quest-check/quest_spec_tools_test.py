#!/usr/bin/env python3
"""Regression fixtures for quest_speclint.py / quest_grade.py (stdlib unittest, about a second).

    python tools/quest-check/quest_spec_tools_test.py      # from a worktree root

Each test pins a checker bug the ASH / Lunar Diplomacy loops hit on 2026-12-08.
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import quest_grade as G  # noqa: E402
import quest_speclint as SL  # noqa: E402

REPO = SL.repo_root(HERE)
# 12-24 (A1): the Wiki cache as quest_speclint finds it (WIKI_CACHE, else ~/code/wiki-cache; cleared = none), and its
# dumps (QUEST_DUMPS). These six tests need them and skip without them; the run says so by name (SPEC-TOOLS-WIKI line),
# and the count is pinned: a seventh test that skips for want of the Wiki is red, and so is one of these six skipping
# while the Wiki is here. Without the cache (a runner, or content_steps with the Wiki env cleared) the laptop ticket's
# Wiki row runs exactly these six instead (tools/quest-check/wiki_row.py: `--wiki-row` below, none may skip), with the
# speclint Wiki rules.
WIKI = os.environ.get("WIKI_CACHE", os.path.expanduser("~/code/wiki-cache"))
WIKI_TESTS = ("test_npc_cache_name", "test_obj_cache_name_and_non_item_rewards", "test_apostrophe_cache_name_matches_link",
              "test_requirements_combat_not_a_quest", "test_policy_uncovered_step", "test_disambiguated_reward_picks_the_linked_obj")
WIKI_WORDS = ("wiki", "dumps", "cache names")  # what a skip for want of the Wiki or its dumps says


def wiki_here():
    return bool(WIKI) and os.path.isdir(WIKI) and bool(SL.cache_names("npc")) and bool(SL.cache_names("obj"))


def wiki_skip_problems(skipped, here, tests=WIKI_TESTS):
    """[problems] of a run's skips [(name, reason)]: the six skip exactly when the Wiki is not here, and no other test
    skips for want of it."""
    out = []
    if len(tests) != 6:
        out.append(f"WIKI_TESTS names {len(tests)} tests, pinned at 6")
    names = {n for n, _ in skipped}
    other = sorted(n for n, why in skipped if n not in tests and any(w in why.lower() for w in WIKI_WORDS))
    if other:
        out.append("skipped for want of the Wiki, not in WIKI_TESTS: " + ", ".join(other))
    if here and names & set(tests):
        out.append("the Wiki is here, yet skipped: " + ", ".join(sorted(names & set(tests))))
    if not here and set(tests) - names:
        out.append("no Wiki here, yet ran: " + ", ".join(sorted(set(tests) - names)))
    return out
IMP = os.path.join(REPO, SL.SPEC_DIR, "imp_catcher.toml")


def ctx():
    return dict(SL.make_ctx(REPO))


class Tmp(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp(prefix="speclint-")
        SL._WIKI_INDEX.clear()

    def tearDown(self):
        shutil.rmtree(self.dir, ignore_errors=True)
        SL._WIKI_INDEX.clear()

    def spec(self, text, name="imp_catcher.toml"):
        p = os.path.join(self.dir, name)
        with open(p, "w", encoding="utf-8") as fh:
            fh.write(text)
        return p

    def touch(self, rel, text="x"):
        p = os.path.join(self.dir, "wiki", rel)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w", encoding="utf-8") as fh:
            fh.write(text)
        return p


class RequirementsV2(Tmp):
    """Bug 1: v1's blanket 'requirements not built' rule fired on v2 specs."""

    def test_v2_requirements_with_start_rule_pass(self):
        text = open(IMP, encoding="utf-8").read()
        text = text.replace("schema_version = 1", "schema_version = 2")
        text = text.replace('skills = []', 'skills = [{ stat = "magic", level = 1 }]')
        text = text.replace('when = ["state=0"]\nsection', 'when = ["state=0"]\nstart = true\nsection', 1)
        r = SL.lint_spec(self.spec(text), REPO, None, ctx())
        rules = {f["rule"] for f in r["findings"] if f["severity"] == "error"}
        self.assertFalse(rules & {"built_requirements", "built_key", "requirements_start", "schema_version"}, r)

    def test_unknown_key_in_built_table_fails(self):
        text = open(IMP, encoding="utf-8").read().replace('qh = "impcatcher"', 'qh = "impcatcher"\nbogus = 1')
        r = SL.lint_spec(self.spec(text), REPO, None, ctx())
        self.assertIn("built_key", {f["rule"] for f in r["findings"]})

    def test_def_name_rfd_subquest(self):
        # checker 12-09: RFD subquest page "Recipe for Disaster/Freeing Pirate Pete", QuestDef
        # "Freeing Pirate Pete": def_name is a built key, drives the journal row, and a subquest
        # requirement link matches the def name.
        text = open(IMP, encoding="utf-8").read().replace(
            'qh = "impcatcher"', 'qh = "impcatcher"\ndef_name = "Freeing Pirate Pete"')
        r = SL.lint_spec(self.spec(text), REPO, None, ctx())
        self.assertNotIn("built_key", {f["rule"] for f in r["findings"]}, r)
        q = {"name": "Recipe for Disaster/Freeing Pirate Pete", "def_name": "Freeing Pirate Pete"}
        self.assertEqual("Freeing Pirate Pete", SL.def_name(q))
        self.assertEqual("quest_freeingpiratepete", SL.resolve_row(self.dir, self.spec(text), q))
        have = {G.norm("Another Cook's Quest")}
        self.assertTrue(G.req_quest_met("Recipe for Disaster/Another Cook's Quest", have))
        self.assertFalse(G.req_quest_met("Recipe for Disaster/Freeing King Awowogei", have))
        bad = text.replace('def_name = "Freeing Pirate Pete"', 'def_name = ""')
        r = SL.lint_spec(self.spec(bad), REPO, None, ctx())
        self.assertIn("[quest].def_name", {f["where"] for f in r["findings"] if f["severity"] == "error"})

    def test_schema_range(self):
        lo, hi = SL.read_versions(REPO)
        text = open(IMP, encoding="utf-8").read().replace("schema_version = 1", f"schema_version = {hi + 1}")
        r = SL.lint_spec(self.spec(text), REPO, None, ctx())
        self.assertIn("schema_version", {f["rule"] for f in r["findings"]})


class TalkWants(Tmp):
    """rsmod-backlog#1308 (manager 12-20): [[talk]] wants (opt-in) says when the quest wants the player in a shared
    npc's menu, in place of "any rule applies". It must be a non-empty list of built predicates; a hook: one must be
    declared. Absent, nothing changes."""

    ROVING = os.path.join(REPO, SL.SPEC_DIR, "roving_elves.toml")
    ISLWYN = 'npcs = ["roving_islwyn_1op", "roving_islwyn_2ops"]\n'

    def lint(self, wants):
        with open(self.ROVING, encoding="utf-8") as fh:
            text = fh.read()
        self.assertEqual(1, text.count(self.ISLWYN))
        p = self.spec(text.replace(self.ISLWYN, self.ISLWYN + f"wants = {wants}\n"), name="roving_elves.toml")
        r = SL.lint_spec(p, REPO, None, ctx())
        return {(f["rule"], f["where"]) for f in r["findings"] if f["severity"] == "error"}

    def wants_errors(self, wants):
        return {e[0] for e in self.lint(wants) if e[1].startswith("talk[0].wants")}

    def test_built_predicates_pass(self):
        self.assertEqual(set(), self.wants_errors('["started", "state<100"]'))

    def test_unbuilt_predicate_fails(self):
        self.assertIn("built_predicate", self.wants_errors('["moon_is_full"]'))

    def test_empty_list_fails(self):
        self.assertIn("rule_shape", self.wants_errors("[]"))

    def test_not_a_list_fails(self):
        self.assertIn("rule_shape", self.wants_errors('"started"'))

    def test_undeclared_hook_fails(self):
        self.assertIn("hook_declared", {e[0] for e in self.lint('["hook:no_such_hook"]')})


class Speakers(Tmp):
    """[speakers] (v5 extension 12-22, item/spec-speakers): each dialogue speaker names an npc in .data/symbols/npc.sym;
    an unknown name is an error, a name of another kind says which kind it is."""

    ROVING = os.path.join(REPO, SL.SPEC_DIR, "roving_elves.toml")
    ISLWYN = 'Islwyn = "roving_islwyn_1op"\n'

    def errors(self, line):
        with open(self.ROVING, encoding="utf-8") as fh:
            text = fh.read()
        self.assertEqual(1, text.count(self.ISLWYN))
        r = SL.lint_spec(self.spec(text.replace(self.ISLWYN, line), name="roving_elves.toml"), REPO, None, ctx())
        return {(f["rule"], f["where"]) for f in r["findings"] if f["severity"] == "error" and f["where"].startswith("[speakers]")}

    def test_npc_sym_passes(self):
        self.assertEqual(set(), self.errors(self.ISLWYN))

    def test_unknown_name_fails(self):
        self.assertEqual({("sym_missing", "[speakers].Islwyn")}, self.errors('Islwyn = "roving_islwyn_no_such_npc"\n'))

    def test_another_kind_fails(self):
        self.assertEqual({("sym_kind", "[speakers].Islwyn")}, self.errors('Islwyn = "coins"\n'))


class HookOnlyTalkRule(Tmp):
    """rsmod-backlog#1308 (manager 12-20): a talk rule whose conversation is all Kotlin (Curpile's quiz) runs only
    hook: actions. Opt-in per quest and hook (kotlin_talk_allow.tsv, with the reason); the hook must be declared and
    registered (also without a .dialogue file); the talk still counts as one for no_silent_talk (an error, not the
    all-authored warning). A rule with nothing, or with a hook and anything else and no section, stays red."""

    ROVING = os.path.join(REPO, SL.SPEC_DIR, "roving_elves.toml")
    ILFEEN = 'section = "Talking to Ilfeen"\n'
    ILFEEN_AFTER = 'section = "Talking to Ilfeen for the first time after the quest"\n'
    HOOKS = 'hooks = ["roving_reward_bow", "roving_reward_shield"]\n'

    def lint(self, then, allow=("roving_reward_bow",), edit=lambda t: t, wiki=None):
        with open(self.ROVING, encoding="utf-8") as fh:
            text = fh.read()
        for line in (self.ILFEEN, self.HOOKS):
            self.assertEqual(1, text.count(line))
        p = self.spec(edit(text.replace(self.ILFEEN, f"then = {then}\n")), name="roving_elves.toml")
        c = ctx()
        c["kotlin_talk"] = {"roving_elves": set(allow)}
        r = SL.lint_spec(p, REPO, wiki, c)
        return {(f["rule"], f["where"].split(".rules")[0]) for f in r["findings"] if f["severity"] == "error"}

    def rules(self, errors):
        return {e[0] for e in errors}

    def test_allowed_registered_hook_alone_passes(self):
        errors = self.lint('["hook:roving_reward_bow"]')
        self.assertFalse({e for e in errors if e[0] in ("rule_shape", "hook_declared", "hook_unregistered")}, errors)

    def test_hook_alone_without_an_allow_row_fails(self):
        self.assertIn("rule_shape", self.rules(self.lint('["hook:roving_reward_bow"]', allow=())))

    def test_empty_rule_fails(self):
        self.assertIn("rule_shape", self.rules(self.lint("[]")))

    def test_hook_with_other_actions_fails(self):
        self.assertIn("rule_shape", self.rules(self.lint('["hook:roving_reward_bow", "mes:Hi."]')))

    def test_unknown_hook_fails(self):
        self.assertIn("hook_declared", self.rules(self.lint('["hook:no_such_hook"]', allow=("no_such_hook",))))

    def declare_ghost(self, text):
        return text.replace(self.HOOKS, 'hooks = ["roving_reward_bow", "roving_reward_shield", "ghost_hook"]\n')

    def test_declared_but_unregistered_hook_fails(self):
        errors = self.lint('["hook:ghost_hook"]', allow=("ghost_hook",), edit=self.declare_ghost)
        self.assertIn("hook_unregistered", self.rules(errors))

    def test_unregistered_hook_fails_without_a_dialogue_file(self):
        def edit(text):
            text = self.declare_ghost(text)
            self.assertEqual(1, text.count('dialogue = "roving_elves"\n'))
            return text.replace('dialogue = "roving_elves"\n', "")
        errors = self.lint('["hook:ghost_hook"]', allow=("ghost_hook",), edit=edit)
        self.assertIn("hook_unregistered", self.rules(errors))

    def test_a_kotlin_only_talk_for_an_npc_in_no_transcript_fails(self):
        def edit(text):
            self.assertEqual(1, text.count(self.ILFEEN_AFTER))
            text = text.replace(self.ILFEEN_AFTER, 'then = ["hook:roving_reward_bow"]\n')
            return text.replace('npcs = ["roving_ilfeen_1op", "roving_ilfeen_2ops"]', 'npcs = ["hans"]')
        self.touch("Roving_Elves.wiki", "nothing")
        errors = self.lint('["hook:roving_reward_bow"]', edit=edit, wiki=os.path.join(self.dir, "wiki"))
        self.assertIn("no_silent_talk", self.rules(errors))

    def speaker_case(self, mapped_to, name="Mystery Hans"):
        """Hans talks for Ilfeen; the quest's transcript has a 'Mystery Hans' only. [speakers] maps [name] to
        [mapped_to] (None: no row)."""
        ilfeen = 'npcs = ["roving_ilfeen_1op", "roving_ilfeen_2ops"]'
        where = []

        def edit(text):
            self.assertEqual(1, text.count(self.ILFEEN_AFTER))
            self.assertEqual(1, text.count("[speakers]\n"))
            self.assertEqual(1, text.count(ilfeen))
            where.append(f"talk[{text[:text.index(ilfeen)].count('[[talk]]') - 1}].npcs")
            text = text.replace(self.ILFEEN_AFTER, 'then = ["hook:roving_reward_bow"]\n')
            text = text.replace(ilfeen, 'npcs = ["hans"]')
            if mapped_to:
                text = text.replace("[speakers]\n", f'[speakers]\n"{name}" = "{mapped_to}"\n')
            return text
        self.touch("Roving_Elves.wiki", "nothing")
        self.touch("Transcript_Roving_Elves.wiki", "'''Mystery Hans:''' Hello there.\n")
        errors = self.lint('["hook:roving_reward_bow"]', edit=edit, wiki=os.path.join(self.dir, "wiki"))
        # Only Hans's talk: the spec's other npcs don't speak in this one-line transcript either.
        return {rule for rule, w in errors if w == where[0]}

    def test_a_speakers_row_names_the_npc_for_no_silent_talk(self):
        # Perilous Moons 12-27: speclint read the transcript's names but not the spec's [speakers] mapping.
        self.assertNotIn("no_silent_talk", self.speaker_case("hans"))

    def test_a_mapped_name_that_speaks_nowhere_is_not_covered_by_its_own_page(self):
        # Review of #461 (B3), Roving Elves `"Aggie" = "vmq2_citizen"`: main refused it. The mapped name speaks in no
        # line of the quest's transcript; a Wiki page Transcript:Aggie existing must not let it through.
        self.touch("Transcript_Aggie.wiki", "'''Aggie:''' Hello.\n")
        self.assertIn("no_silent_talk", self.speaker_case("hans", name="Aggie"))

    def test_a_speakers_row_for_another_npc_does_not_cover_it(self):
        self.assertIn("no_silent_talk", self.speaker_case("roving_islwyn_1op"))
        self.assertIn("no_silent_talk", self.speaker_case(None))

    def test_wiki_only_holds_exactly_the_wiki_part(self):
        """12-24 (A1): a spec red today only through no_silent_talk is red in speclint_wiki (--wiki-only) and green
        without the Wiki cache (content_steps clears it); the full lint's findings = the cleared run's (less its one
        'not found' warning) + the Wiki part's."""
        def edit(text):
            text = text.replace(self.ILFEEN_AFTER, 'then = ["hook:roving_reward_bow"]\n')
            return text.replace('npcs = ["roving_ilfeen_1op", "roving_ilfeen_2ops"]', 'npcs = ["hans"]')
        with open(self.ROVING, encoding="utf-8") as fh:
            text = fh.read().replace(self.ILFEEN, 'then = ["hook:roving_reward_bow"]\n')
        p = self.spec(edit(text), name="roving_elves.toml")
        c = ctx()
        c["kotlin_talk"] = {"roving_elves": {"roving_reward_bow"}}
        self.touch("Roving_Elves.wiki", "nothing")
        full = SL.lint_spec(p, REPO, os.path.join(self.dir, "wiki"), c)
        cleared = SL.lint_spec(p, REPO, None, c)
        part = SL.wiki_part(full)
        self.assertFalse(full["pass"])
        self.assertTrue(cleared["pass"], cleared["findings"])
        self.assertFalse(part["pass"])
        self.assertEqual({"no_silent_talk"}, {f["rule"] for f in part["findings"] if f["severity"] == "error"})
        key = lambda f: (f["severity"], f["rule"], f["where"], f["msg"])  # noqa: E731
        rest = [key(f) for f in cleared["findings"] if not (f["rule"] == "wiki_page" and "wiki-cache not found" in f["msg"])]
        self.assertEqual(sorted(key(f) for f in full["findings"]), sorted(rest + [key(f) for f in part["findings"]]))

    def test_wiki_only_drops_every_other_rule(self):
        """--wiki-only keeps the Wiki rules only: another rule's error is not its finding and does not make it red."""
        r = {"tool": "speclint", "pass": False, "findings": [
            {"severity": "error", "rule": "item_source", "where": "a", "msg": "m"},
            {"severity": "warn", "rule": "no_silent_talk", "where": "b", "msg": "m"},
            {"severity": "warn", "rule": "wiki_page", "where": "c", "msg": "m"}]}
        part = SL.wiki_part(r)
        self.assertEqual(["no_silent_talk", "wiki_page"], [f["rule"] for f in part["findings"]])
        self.assertTrue(part["pass"])
        self.assertEqual(("wiki_page", "no_silent_talk"), SL.WIKI_RULES)

    def test_wiki_tests_skip_exactly_when_the_wiki_is_away(self):
        """12-24 (A1): the six Wiki tests, pinned: SKIPPED by name without the Wiki, run with it; a seventh is red."""
        six = [(n, "wiki-cache not present") for n in WIKI_TESTS]
        self.assertEqual([], wiki_skip_problems(six, here=False))
        self.assertEqual([], wiki_skip_problems([], here=True))
        self.assertIn("not in WIKI_TESTS", " ".join(wiki_skip_problems(six + [("test_new", "rev243 dumps not present")], here=False)))
        self.assertIn("yet skipped", " ".join(wiki_skip_problems(six[:1], here=True)))
        self.assertIn("yet ran", " ".join(wiki_skip_problems(six[1:], here=False)))
        self.assertIn("pinned at 6", " ".join(wiki_skip_problems(six, here=False, tests=WIKI_TESTS[:5])))
        self.assertEqual([], wiki_skip_problems(six + [("test_other", "no imp_catcher.dialogue")], here=False))
        self.assertEqual(6, len(set(WIKI_TESTS)))
        names = {m for c in unittest.TestCase.__subclasses__() for m in dir(c)} | {
            m for c in Tmp.__subclasses__() for m in dir(c)}
        self.assertEqual(set(), set(WIKI_TESTS) - names)  # each a real test of this file

    def test_wiki_cleared_means_no_wiki(self):
        r = subprocess.run([sys.executable, "-I", "-c", "import os,sys; sys.path.insert(0, sys.argv[1]); "
                            "import quest_spec_tools_test as T; print(repr(T.WIKI), T.wiki_here())", HERE],
                           capture_output=True, text=True, env=dict(os.environ, WIKI_CACHE=""))
        self.assertEqual("'' False", r.stdout.strip(), r.stderr)

    def test_wiki_row_runs_exactly_the_six_and_none_may_skip(self):
        """12-24 (A1 review B2): --wiki-row runs exactly WIKI_TESTS; a skip, a failure or a missing one is red."""
        self.assertEqual(sorted(WIKI_TESTS), sorted(x.id().rsplit(".", 1)[-1] for x in wiki_row_suite()))

        class R:
            def __init__(self, ran, skipped=0, failed=0):
                self.testsRun, self.skipped, self.failures, self.errors = ran, [None] * skipped, [None] * failed, []
        self.assertTrue(wiki_row_result(R(6))[0])
        for bad in (R(6, skipped=1), R(6, failed=1), R(5), R(7)):
            ok, line = wiki_row_result(bad)
            self.assertFalse(ok)
            self.assertNotIn(" failed=0", line)

    def test_wiki_only_without_a_cache_is_red(self):
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "quest_speclint.py"), "--all", "--wiki-only",
                            "--wiki", os.path.join(self.dir, "none"), "--repo", REPO], capture_output=True, text=True)
        self.assertEqual(1, r.returncode, r.stdout + r.stderr)
        self.assertIn("can't run", r.stdout)


WIKI_ROW_STUB = '''import os, sys
part = {part!r}
open(os.path.join({log!r}, part + "-" + str(os.getpid())), "w").write(os.environ.get("WIKI_CACHE", "") + "\\n" + " ".join(sys.argv[1:]))
red = os.path.exists(os.path.join({log!r}, "red-" + part))
if part == "grade" and os.path.exists(os.path.join({log!r}, "red-grade-" + os.path.basename(sys.argv[1]))):
    red = True
print(part + (" red" if red else " fine"))
if part == "tests" and not os.path.exists(os.path.join({log!r}, "red-quiet-tests")):
    print("SPEC-TOOLS-WIKI-ROW ran=6 of 6 skipped=0 failed=" + ("1" if red else "0"))
if part == "tests":  # 12-25: as the real six, unittest's verdict comes last, on stderr ("OK"), after the count line
    sys.stdout.flush()
    sys.stderr.write("\\nRan 6 tests in 0.4s\\n\\n" + ("FAILED (failures=1)" if red else "OK") + "\\n")
sys.exit(1 if red else 0)
'''


class WikiRow(unittest.TestCase):
    """12-24 (A1 review B2): wiki_row.py, the laptop ticket's Wiki row, runs the two things content_steps ran on the
    laptop with the Wiki and leaves out without it (speclint's Wiki rules, the six Wiki tests); the Wiki grade only with
    --with-grade (it never ran anywhere: no WIKI_CACHE env on the laptop, no Wiki on CI). Each red in the row, by stub
    tools in a made-up repo; each skipped BY NAME in the run with the Wiki cleared, by the repo's own files."""

    def setUp(self):
        import wiki_row
        self.w = wiki_row
        self.dir = tempfile.mkdtemp()
        self.repo, self.log, self.wiki = (os.path.join(self.dir, x) for x in ("r", "log", "wiki"))
        os.makedirs(os.path.join(self.repo, "tools", "quest-check"))
        os.makedirs(os.path.join(self.repo, "content", "quests", "specs"))
        os.makedirs(self.log)
        os.makedirs(self.wiki)
        for part, f in (("speclint", "quest_speclint.py"), ("tests", "quest_spec_tools_test.py"), ("grade", "quest_grade.py")):
            with open(os.path.join(self.repo, "tools", "quest-check", f), "w") as fh:
                fh.write(WIKI_ROW_STUB.format(part=part, log=self.log))
        for s in ("a.toml", "b.toml"):
            open(os.path.join(self.repo, "content", "quests", "specs", s), "w").close()

    def tearDown(self):
        shutil.rmtree(self.dir, ignore_errors=True)

    def row(self, wiki=None, red=(), grade=False):
        import contextlib
        import io
        for r in red:
            open(os.path.join(self.log, "red-" + r), "w").close()
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            rc = self.w.main(["--repo", self.repo, "--wiki", wiki or self.wiki] + (["--with-grade"] if grade else []))
        for r in red:
            os.remove(os.path.join(self.log, "red-" + r))
        return rc, out.getvalue()

    def seen(self):
        out = {}
        for fn in os.listdir(self.log):
            out.setdefault(fn.split("-")[0], []).append(open(os.path.join(self.log, fn)).read().split("\n"))
        return out

    def test_the_two_that_ran_before_green_each_with_the_wiki(self):
        """By default: the speclint Wiki rules and the six tests (what the laptop ran); the grade is off (never ran)."""
        rc, text = self.row()
        self.assertEqual(0, rc, text)
        self.assertIn("WIKI-ROW speclint=ok tests=ok\n", text)
        self.assertIn("grade off: never run before A1", text)
        seen = self.seen()
        self.assertEqual({"speclint", "tests"}, set(seen))  # no grade run at all
        self.assertTrue(all(x[0] == os.path.abspath(self.wiki) for v in seen.values() for x in v))  # WIKI_CACHE set
        self.assertIn("--all --wiki-only", seen["speclint"][0][1])
        self.assertEqual("--wiki-row", seen["tests"][0][1])

    def test_with_grade_the_grade_runs_once_per_spec(self):
        rc, text = self.row(grade=True)
        self.assertEqual(0, rc, text)
        self.assertIn("WIKI-ROW speclint=ok tests=ok grade=ok", text)
        self.assertEqual(2, len(self.seen().get("grade", [])))

    def test_each_part_red_alone_is_red_by_name(self):
        for part in ("speclint", "tests", "grade"):
            rc, text = self.row(red=(part,), grade=True)
            self.assertEqual(1, rc, part)
            self.assertIn(f"{part}=RED", text)
        self.assertEqual(0, self.row(red=("grade",))[0])  # off by default: a red grade can't make the row red

    def test_tests_green_only_by_their_own_count_line(self):
        """Exit 0 with no SPEC-TOOLS-WIKI-ROW line (the six never ran) is red."""
        rc, text = self.row(red=("quiet-tests",))
        self.assertEqual(1, rc)
        self.assertIn("tests=RED", text)

    def test_the_first_spec_red_is_red(self):
        """local_check's step is a shell loop whose exit is the LAST spec's; the row judges each spec."""
        rc, text = self.row(red=("grade-a.toml",), grade=True)
        self.assertEqual(1, rc)
        self.assertIn("a.toml", text)

    def test_the_trigger_is_stated_once_in_the_list(self):
        """Review should-fix 6: when the row is required comes from tools/ci/speclint_wiki_paths.txt alone, through
        needed(); the list's own prefixes say yes, others no; unreadable, empty or the list itself = yes."""
        text = open(os.path.join(REPO, "tools", "ci", "speclint_wiki_paths.txt"), encoding="utf-8").read()
        pre = self.w.prefixes(text)
        self.assertEqual(["content/quests/", "tools/quest-check/"], pre)
        for p in pre:
            self.assertTrue(self.w.needed([p + "x"], text), p)
        self.assertFalse(self.w.needed(["tools/ci/op_new.py", "content/npcs/a.toml", "content/questsx"], text))
        self.assertTrue(self.w.needed(["tools/ci/speclint_wiki_paths.txt"], text))
        self.assertTrue(self.w.needed(["tools/ci/op_new.py"], None))
        self.assertTrue(self.w.needed(["tools/ci/op_new.py"], "# only comments\n\n"))
        src = open(os.path.join(REPO, "tools", "quest-check", "wiki_row.py"), encoding="utf-8").read()
        self.assertNotIn('"content/quests/"', src)  # no second copy of the prefixes
        self.assertNotIn("whenever content_steps", src)

    def test_no_wiki_or_no_spec_is_red(self):
        self.assertEqual(1, self.row(wiki=os.path.join(self.dir, "none"))[0])
        for s in ("a.toml", "b.toml"):
            os.remove(os.path.join(self.repo, "content", "quests", "specs", s))
        rc, text = self.row(grade=True)
        self.assertEqual(1, rc)
        self.assertIn("grade=RED", text)

    def test_the_cleared_run_skips_exactly_these_by_name(self):
        sys.path.insert(0, os.path.join(REPO, "tools", "ci"))
        import local_check as lc
        grade = "Quest spec Wiki grade (local)"
        self.assertIn(grade, lc.NEEDS_WIKI)
        self.assertIn("tools/quest-check/quest_grade.py", dict(lc.EXTRA)[grade])
        old = os.environ.get("WIKI_CACHE")
        os.environ["WIKI_CACHE"] = ""
        try:
            rows, _ = lc.plan(REPO)
        finally:
            os.environ.pop("WIKI_CACHE") if old is None else os.environ.__setitem__("WIKI_CACHE", old)
        self.assertEqual(["skip"], [k for n, k, _ in rows if n == grade])  # by its allow row, never run
        self.assertEqual(sorted(WIKI_TESTS), sorted(x.id().rsplit(".", 1)[-1] for x in wiki_row_suite()))
        self.assertEqual(("wiki_page", "no_silent_talk"), SL.WIKI_RULES)


class WikiLookup(Tmp):
    """Bug 2: page/transcript lookup only tried <root>/Transcript_<page>.md."""

    def test_dotted_wiki_transcript(self):
        self.touch("Transcript_Another_Slice_of_H.A.M..wiki", "* '''Sigmund:''' Hi.")
        sp = SL.transcript_speakers(os.path.join(self.dir, "wiki"), "Another_Slice_of_H.A.M.")
        self.assertEqual({"sigmund"}, sp)

    def test_journals_subdir_spaces(self):
        self.touch("journals/Lunar Diplomacy.wiki")
        self.assertIsNotNone(SL.wiki_find(os.path.join(self.dir, "wiki"), "Lunar_Diplomacy", (".wiki",)))

    def test_escapes_and_apostrophes(self):
        self.touch("Transcript_Recipe_for_Disaster_%28Freeing_Pirate_Pete%29.md")
        self.touch("Transcript_Recruitment_Drive.md")
        w = os.path.join(self.dir, "wiki")
        self.assertIsNotNone(SL.wiki_find(w, "Transcript_Recipe_for_Disaster_(Freeing_Pirate_Pete)", (".md",)))
        self.touch("Icthlarin's_Little_Helper.wiki")
        SL._WIKI_INDEX.clear()
        self.assertIsNotNone(SL.wiki_find(w, "Icthlarin’s Little Helper", (".wiki",)))


class RewardMatching(unittest.TestCase):
    """Bug 3: 'the ancient mace' did not match [rewards].items ancient_goblin_mace."""

    def test_article_and_word_subset(self):
        self.assertEqual("ancient mace", G.norm("the [[ancient mace]]"))
        self.assertTrue(G.same_thing(G.norm("The ancient mace"), G.obj_display("ancient_goblin_mace")))
        self.assertFalse(G.same_thing("rune scimitar", "dragon scimitar"))


class Landmines(Tmp):
    """rsmod-quest-lessons.md "Known landmines": each automated check fires."""

    def lint(self, text=None, **over):
        c = ctx()
        c.update(over)
        return SL.lint_spec(self.spec(text or open(IMP, encoding="utf-8").read()), REPO, None, c)

    def rules(self, r):
        return {f["rule"] for f in r["findings"]}

    def test_item_sources(self):
        # The fixture adds its own [item_sources]: drop the spec's (one table per file in TOML).
        base = re.sub(r"\n\[item_sources\][^\[]*", "\n", open(IMP, encoding="utf-8").read())
        good = base + '\n[item_sources]\nred_bead = "drop:imp@3100,3250,0"\nwhite_bead = "spawn:3225,3290,0"\n'
        self.assertNotIn("item_source", self.rules(self.lint(good)))
        for bad in ('"drop:imp"', '"chest:x"', '"locker:sack"', '"spawn:imp"'):
            r = self.lint(base + f'\n[item_sources]\nred_bead = {bad}\n')
            self.assertIn("item_source", self.rules(r), bad)

    def test_make_source_and_loc_at(self):
        # v5 ext 4: make:<used>><target> needs an [[interact]] of the pair giving the obj; [test].loc_at tiles.
        lunar = open(os.path.join(os.path.dirname(IMP), "lunar_diplomacy.toml"), encoding="utf-8").read()
        self.assertNotIn("item_source", self.rules(self.lint(lunar)))
        no_rule = lunar.replace('"make:tinderbox>bullseye_lantern_unlit_lunar_quest"', '"make:spade>bullseye_lantern_unlit_lunar_quest"')
        self.assertIn("item_source", self.rules(self.lint(no_rule)))
        self.assertIn("item_source", self.rules(self.lint(lunar.replace('"make:tinderbox>bullseye_lantern_unlit_lunar_quest"', '"make:tinderbox"'))))
        bad_tile = lunar.replace("quest_lunar_cannon_symbol_multi = [2227, 3785, 3]", "quest_lunar_cannon_symbol_multi = [2227, 3785]")
        self.assertIn("expr_shape", self.rules(self.lint(bad_tile)))
        # v5 ext 5: make:<loc>><obj> needs the loc's giving [[interact]] and its [test].loc_at tile.
        no_tile = lunar.replace(", air_altar = [2843, 4833, 0]", "")
        self.assertIn("item_source", self.rules(self.lint(no_tile)))
        wrong_obj = lunar.replace('"make:air_altar>dramen_staff"', '"make:air_altar>dramen_staff_fire"')
        self.assertIn("item_source", self.rules(self.lint(wrong_obj)))

    def test_specplayer_pins(self):
        base = open(IMP, encoding="utf-8").read()
        ok = base + '\n[specplayer.pins]\ndoricquest = { value = 1, reason = "x" }\n'
        r = self.lint(ok)
        self.assertNotIn("pin", self.rules(r))
        self.assertNotIn("built_table", self.rules(r))
        self.assertIn("pin", self.rules(self.lint(base + '\n[specplayer.pins]\ndoricquest = { value = 1, reason = "" }\n')))
        self.assertIn("pin", self.rules(self.lint(base + '\n[specplayer.pins]\nimp = { value = 1, reason = "own state" }\n')))

    def test_built_quests(self):
        self.assertIn("built_quests", self.rules(self.lint(built_quests=set())))
        self.assertNotIn("built_quests", self.rules(self.lint()))

    def test_journal_coverage(self):
        jdir = os.path.join(self.dir, "journals")
        os.makedirs(jdir)
        with open(os.path.join(jdir, "quest_impcatcher.journal"), "w", encoding="utf-8") as fh:
            fh.write("before\tStart text\nstep\t1\t\tNo pin\n")
        old = SL.JOURNALS
        SL.JOURNALS = jdir
        try:
            r = self.lint()
        finally:
            SL.JOURNALS = old
        msgs = [f["msg"] for f in r["findings"] if f["rule"] == "journal_coverage"]
        self.assertTrue(any("'done'" in m for m in msgs), msgs)
        self.assertTrue(any("stage pin" in m for m in msgs), msgs)

    def test_op_handler_dup(self):
        r = self.lint(bindings={("interact", "x", "open"): ["other_quest"]})
        self.assertNotIn("op_handler_dup", self.rules(r))  # v3: two specs may share a Talk-to npc

    def test_cross_quest_npc_raw_handler(self):
        # A Talk-to bound with a raw onOpNpc1 elsewhere (not QuestTalk) blocks the spec's talk.
        raw = None
        out = SL.subprocess.run(["git", "-C", REPO, "grep", "-h", "-o", "-E", r'val \w+ = find\("[a-z0-9_]+"',
                                 "--", "content/areas/**/*.kt"], capture_output=True, text=True).stdout
        for line in out.splitlines()[:400]:
            npc = line.split('"')[1]
            if SL.npc_handlers(REPO, npc, None)["raw"]:
                raw = npc
                break
        if raw is None:
            self.skipTest("no raw onOpNpc1 npc found in content/areas")
        text = open(IMP, encoding="utf-8").read().replace('"wizard_mizgog_quest", "wizard_mizgog_post"', f'"{raw}"')
        self.assertIn("cross_quest_npc", self.rules(self.lint(text)))

    def test_shared_through_questtalk_is_fine(self):
        # Cook's Assistant binds the Cook through QuestTalk (The Lost Tribe shares him): no error.
        text = open(IMP, encoding="utf-8").read().replace('"wizard_mizgog_quest", "wizard_mizgog_post"', '"cook"')
        errs = {f["rule"] for f in self.lint(text)["findings"] if f["severity"] == "error"}
        self.assertNotIn("cross_quest_npc", errs)

    def test_second_default(self):
        text = open(IMP, encoding="utf-8").read().replace('use_items = "beads"', 'use_items = "beads"\ndefault = true')
        r = self.lint(text, bindings={("talk", "wizard_mizgog_quest"): ["imp_catcher", "x"], ("default", "wizard_mizgog_quest"): ["x"]})
        self.assertIn("op_handler_dup", self.rules(r))

    def test_sym_dup(self):
        self.assertIn("sym_dup", self.rules(self.lint(sym_dups={"obj": ["red_bead"]})))

    def test_npc_at_spawn(self):
        text = open(IMP, encoding="utf-8").read().replace(
            "npc_at = { wizard_mizgog_quest = [3103, 3163, 2] }", "npc_at = { wizard_mizgog_quest = [3115, 3163, 2] }")
        self.assertIn("npc_at_spawn", self.rules(self.lint(text)))
        self.assertNotIn("npc_at_spawn", self.rules(self.lint()))


class CacheNames(unittest.TestCase):
    """Golden-set checker bugs 12-08: display names come from the cache (dump name=), not the sym."""

    @unittest.skipUnless(SL.cache_names("npc"), "rev243 dumps not present")
    def test_npc_cache_name(self):
        self.assertIn("sylas", SL.npc_display_names("grim_sylas", {}))

    @unittest.skipUnless(SL.cache_names("obj"), "rev243 dumps not present")
    def test_obj_cache_name_and_non_item_rewards(self):
        self.assertIn("dwarven helmet", G.obj_names("grim_wear_helmet"))
        self.assertFalse(G.known_obj(G.norm("permission to use the Cook-o-matic")))
        self.assertTrue(G.known_obj("dwarven helmet"))

    def test_md_quest_page(self):
        d = tempfile.mkdtemp(prefix="speclint-")
        try:
            with open(os.path.join(d, "The Dig Site.md"), "w", encoding="utf-8") as fh:
                fh.write("x")
            SL._WIKI_INDEX.clear()
            self.assertIsNotNone(G.read(d, "The_Dig_Site", (".wiki", ".md")))
        finally:
            shutil.rmtree(d, ignore_errors=True)
            SL._WIKI_INDEX.clear()

    def test_client_shared_var(self):
        text = open(IMP, encoding="utf-8").read().replace('varp = "imp"', 'varp = "option_run"')
        d = tempfile.mkdtemp(prefix="speclint-")
        try:
            p = os.path.join(d, "imp_catcher.toml")
            with open(p, "w", encoding="utf-8") as fh:
                fh.write(text)
            c = dict(SL.make_ctx(REPO))
            c["client_shared"] = {"option_run"}
            r = SL.lint_spec(p, REPO, None, c)
            self.assertIn("client_shared_var", {f["rule"] for f in r["findings"]})
        finally:
            shutil.rmtree(d, ignore_errors=True)

    def test_chat_option_digit_prefix(self):
        # Legends' Quest: {{Chat option|3Can I speak to someone in charge?|1Can I go on the quest?}}
        step = "Talk to a [[Legends Guard]]. {{Chat option|3Can I speak to someone in charge?|1Can I go on the quest?}}"
        self.assertEqual(["can i speak to someone in charge", "can i go on the quest"], G.chat_options(step))
        self.assertEqual(["give me a quest please", "yes"], G.chat_options("{{Chat option|1 Give me a quest please.|1 Yes.}}"))

    @unittest.skipUnless(SL.cache_names("npc"), "rev243 dumps not present")
    def test_apostrophe_cache_name_matches_link(self):
        # Legends' Quest: [[Legends' Guard]] vs legends_guild_guard1 (cache name "Legends' Guard").
        names = {G.norm(x) for x in SL.npc_display_names("legends_guild_guard1", {})}
        self.assertTrue(set(G.links("Talk to a [[Legends' Guard]] east of [[Ardougne]]")) & names)

    def test_skill_alias(self):
        # Lunar Diplomacy: Wiki "Runecraft" xp vs stat.sym "runecrafting".
        self.assertTrue(G.same_skill("runecrafting", G.norm("Runecraft")))
        self.assertFalse(G.same_skill("magic", "mining"))

    def test_transcript_leaf_sections(self):
        # Cook's Assistant has only == sections; Imp Catcher nests === under == parts.
        self.assertEqual(["Starting off", "Talking to the Cook again"],
                         G.transcript_sections("==Starting off==\n* x\n==Talking to the Cook again==\n* y\n"))
        self.assertEqual(["A", "B", "C"], G.transcript_sections("==Part 1==\n===A===\nx\n===B===\nx\n==Part 2==\n===C===\nx\n"))

    def test_transcript_copies_and_empty_headers(self):
        # Repeated headings: QuestDialogue.parse names copies "Title (2)"; an empty header (Dream
        # Mentor "Health") runs nothing.
        text = "==P1==\n===Romeo===\nx\n==P2==\n===Romeo===\ny\n===Health===\n===Juliet===\nz\n"
        self.assertEqual(["Romeo", "Romeo (2)", "Juliet"], G.transcript_sections(text))

    def test_transcript_message_bullets_are_boxes(self):
        # A section of only game messages must not come out empty: QuestDialogue firstLine threw in
        # game (Tarn's Slayer-40 aura: a plain bullet) and spec rules played nothing (Lunar Diplomacy
        # "If the scenery does not have a symbol": {{RSFont|...}}). Stage directions stay out.
        sys.path.insert(0, os.path.join(REPO, "tools", "quests"))
        import transcript_to_dialogue as T
        rows = T.to_rows(
            "==Aura==\n* You feel a dark aura.\n"
            "==Mes==\n* {{mes|You pull the lever.}}\n"
            "==Font==\n* {{RSFont|Nope, nothing here.}}\n"
            "==Act==\n* {{qact|The player inspects the scenery.}}\n"
        )
        self.assertEqual(
            [("0", "section", "Aura"), ("1", "box", "You feel a dark aura."),
             ("0", "section", "Mes"), ("1", "box", "You pull the lever."),
             ("0", "section", "Font"), ("1", "box", "Nope, nothing here."),
             ("0", "section", "Act")],
            rows,
        )

    def test_reward_link_names(self):
        # R&J: [[Antique lamp (Romeo & Juliet)|antique lamp]] offers "antique lamp" (akd_lamp's cache name).
        self.assertIn("antique lamp", G.link_names("*[[Antique lamp (Romeo & Juliet)|antique lamp]]"))
        if SL.cache_names("obj"):  # osrs-dumps are local only (CI has no wiki-cache)
            self.assertTrue(any(G.same_thing(n, "antique lamp") for n in G.obj_names("akd_lamp")))
        # Its {{Quest rewards}} packs fields on one line ("|qp=5|rewards=").
        page = "{{Quest rewards|name=R & J|image=[[File:x.png|centre|500px]]|qp=5|rewards=\n*An [[Antique lamp (Romeo & Juliet)|antique lamp]].\n}}"
        self.assertEqual("5", G.template_field(page, "Quest rewards", "qp"))
        self.assertIn("antique lamp", G.template_field(page, "Quest rewards", "rewards"))

    def test_hooks_apply_block_and_consts(self):
        # ASH: QuestSpecHooks().apply { action(HAM_BUSH) { } } with const val HAM_BUSH = "ham_bush".
        src = 'const val HAM_BUSH = "ham_bush"\nval h = QuestSpecHooks().apply {\n    action(HAM_BUSH) { }\n    predicate("sigmund") { true }\n}\nhooks.action("swamp") { }\n'
        self.assertEqual({"ham_bush", "sigmund", "swamp"}, SL.registered_hooks(src))

    def test_quick_guide_prep_and_option_drift(self):
        self.assertEqual([], G.chat_options("Ensure that you have 2 empty inventory slots."))
        self.assertEqual([], G.links("Ensure that you have 2 empty inventory slots."))

    def test_quick_guide_all_checklists_and_travel(self):
        # Only the first {{Checklist}} was read (Legends' 7 blocks -> 2 steps; Cabin Fever lost 25 for one step).
        qg = "{{Checklist|*Talk to [[A]]. {{Chat option|1Yes.}}\n**sub}}\n==Part 2==\n{{Checklist|*Talk to [[B]].\n*Kill [[C]].}}"
        self.assertEqual(3, len(G.quick_guide_steps(qg)))
        self.assertTrue(G.TRAVEL.match("Travel to [[Port Phasmatys]] (take a [[charter ship]] if you don't have [[Ectophial]])"))
        self.assertFalse(G.TRAVEL.match("Talk to [[Bill Teach]] in the inn."))

    def test_unlock_rewards_and_talk_steps(self):
        # Roving Elves: "Isafdar painting for the Quest hall" is a POH build, not an item.
        self.assertTrue(G.UNLOCK.search("The ability to build an [[Isafdar painting]] for the [[Quest hall]]"))
        self.assertTrue(G.UNLOCK.search("[[Isafdar painting]] for the Quest hall in a player-owned house"))
        self.assertFalse(G.UNLOCK.search("The [[amulet of accuracy]]"))
        self.assertTrue(G.TALK_STEP.match("Talk to [[Wizard Mizgog]]."))
        self.assertFalse(G.TALK_STEP.match("Climb down the [[manhole]]."))
        for travel in ("Travel to [[Lunar Isle]].", "Head to [[Tirannwn]] through the [[Arandar]] pass.",
                       "Teleport or travel to [[Varrock]]."):
            self.assertTrue(G.TRAVEL.match(travel), travel)

    def test_step_text_ordinals_and_pronouns(self):
        # Tree Gnome Village: "the third tracker gnome" = tracker3 (cache "Tracker gnome 3").
        self.assertIn(" tracker gnome 3 ", G.step_text("Talk to the third tracker gnome in the south west."))
        self.assertTrue(G.PRONOUN.search("Then talk to him a third time."))
        self.assertFalse(G.PRONOUN.search("Talk to Joe."))

    def test_requirements_combat_not_a_quest(self):
        # Dream Mentor: "Combat level 85" was read as a quest and every quest as not carried.
        real = os.path.join(WIKI, "Imp_Catcher.wiki") if WIKI else ""
        if not os.path.isfile(real):
            self.skipTest("wiki-cache not present")
        d = tempfile.mkdtemp(prefix="speclint-")
        try:
            page = open(real, encoding="utf-8").read()
            fake = page.replace("|items =", "|requirements = *{{SCP|Combat|85}} [[Combat level]]\n*Completion of [[Imp Catcher]]\n|items =", 1)
            for name, body in (("Fake_Quest.wiki", fake), ("Imp_Catcher.wiki", page)):
                with open(os.path.join(d, name), "w", encoding="utf-8") as fh:
                    fh.write(body)
            text = open(IMP, encoding="utf-8").read().replace('wiki_page = "Imp_Catcher"', 'wiki_page = "Fake_Quest"')
            text = text.replace("quests = []", 'quests = ["imp_catcher"]')
            sp = os.path.join(d, "imp_catcher.toml")
            with open(sp, "w", encoding="utf-8") as fh:
                fh.write(text)
            SL._WIKI_INDEX.clear()
            r = G.grade(sp, REPO, d, [])
            rules = {f["rule"] for f in r["findings"]}
            self.assertNotIn("missing_requirement", rules, r["findings"])
            self.assertIn("requirement_unsupported", rules)
        finally:
            shutil.rmtree(d, ignore_errors=True)
            SL._WIKI_INDEX.clear()


class GoldenC(Tmp):
    """checker's golden-set bugs C1-C9 (quest-audit/golden/README)."""

    def test_c1_all_spawn_files(self):
        files = SL.subprocess.run(["git", "-C", REPO, "ls-files", "*npcs*.toml"], capture_output=True, text=True).stdout
        self.assertIn("npcs_infobox.toml", files)
        sp = SL.npc_spawns(REPO)
        self.assertIn("port_task_master_port_sarim", sp)

    def test_c2_journal_beside_spec(self):
        side = os.path.join(self.dir, "quest_impcatcher.journal")
        with open(side, "w", encoding="utf-8") as fh:
            fh.write("x")
        self.assertEqual(side, SL.journal_path(REPO, os.path.join(self.dir, "imp_catcher.toml"), "quest_impcatcher"))
        self.assertTrue(SL.journal_path(REPO, IMP, "quest_impcatcher").endswith("quest_impcatcher.journal"))

    def test_c3_ampersand_titles(self):
        self.touch("Transcript_Romeo_Juliet.md")
        self.assertIsNotNone(SL.wiki_find(os.path.join(self.dir, "wiki"), "Transcript_Romeo_&_Juliet", (".md",)))

    def test_c4_json_pages(self):
        import json as _json
        self.touch("Shield_of_Arrav.json", _json.dumps({"parse": {"wikitext": {"*": "{{Infobox Quest}}"}}}))
        self.assertEqual("{{Infobox Quest}}", G.read(os.path.join(self.dir, "wiki"), "Shield of Arrav"))

    def test_c7_alternative_chat_option(self):
        step = "Talk to [[Aris]]. {{Chat option|1The Demon Slayer Quest}}, or {{Chat option|3Talk about Recipe for Disaster}} if you've started [[Recipe for Disaster]]."
        self.assertEqual(["demon slayer quest"], G.chat_options(step))

    def test_policy_uncovered_step(self):
        # Manager 12-08: a loc/kill/use step the spec doesn't name is an error unless a hook covers it.
        base = open(IMP, encoding="utf-8").read()
        wiki = WIKI
        if not os.path.isdir(wiki):
            self.skipTest("wiki-cache not present")
        qg = "{{Checklist|*Talk to [[Wizard Mizgog]]. {{Chat option|1Give me a quest please.|1Yes.}}\n*Climb down the [[manhole]].}}"
        d = os.path.join(self.dir, "wiki")
        os.makedirs(d, exist_ok=True)
        for name in ("Imp_Catcher.wiki", "Transcript_Imp_Catcher.md"):
            with open(os.path.join(wiki, name), encoding="utf-8") as src, open(os.path.join(d, name), "w", encoding="utf-8") as dst:
                dst.write(src.read())
        with open(os.path.join(d, "Imp_Catcher_Quick_guide.wiki"), "w", encoding="utf-8") as fh:
            fh.write(qg)
        SL._WIKI_INDEX.clear()
        r = G.grade(self.spec(base), REPO, d, [])
        self.assertIn("missing_step", {x["rule"] for x in r["findings"] if x["severity"] == "error"})
        hooked = base.replace('"section:Quest complete", ', '"section:Quest complete", "hook:manhole", ', 1)
        self.assertIn("hook:manhole", hooked)
        SL._WIKI_INDEX.clear()
        r = G.grade(self.spec(hooked), REPO, d, [])
        rules = {x["rule"]: x["severity"] for x in r["findings"]}
        self.assertNotIn("missing_step", [x["rule"] for x in r["findings"] if x["severity"] == "error"])
        self.assertEqual("warn", rules.get("uncovered_step"))

    def test_prep_steps(self):
        for st in ("Prepare for a fight: ranged, mage or a halberd are recommended.",
                   "Note: during any cutscene dialogue between opponents you may click away.",
                   "You can ignore the guards.", "Take 25 un-noted bones from your bank."):
            self.assertTrue(G.PREP.match(st), st)
        for st in ("Use the keys on Sammy's prison door.", "Climb down the manhole.", "Talk to Joe."):
            self.assertFalse(G.PREP.match(st), st)


class HookOwnedAndV4(unittest.TestCase):
    def test_hook_owned_ids(self):
        src = """
// HOOK-owned locs: ham_bush,
//   glouphrie_tree
// (the spec must not bind these)
internal object L : LocReferences() { val door = find("ham_door") }
class H : PluginScript() { override fun ScriptContext.startup() { onOpLoc1(L.door) { }; onOpNpc1(find("ham_guard")) { } } }
"""
        self.assertEqual({"ham_bush", "glouphrie_tree", "ham_door", "ham_guard"}, SL.hook_owned_ids(src))
        self.assertNotIn("ham_cupboard", SL.hook_owned_ids(src))

    def test_v4_obj_interact_keys(self):
        a = SL.interact_keys({"obj": "pestle", "use": ["herb"]})
        b = SL.interact_keys({"obj": "herb", "use": ["pestle"]})
        self.assertEqual(a, b)  # item on item, either order: one handler
        self.assertEqual([("interact", "door", "open")], SL.interact_keys({"loc": "door", "op": "Open"}))


class RewardObj(unittest.TestCase):
    def test_disambiguated_reward_picks_the_linked_obj(self):
        # checker 12-08: R&J's [[Antique lamp (Romeo & Juliet)]] is randj_lamp, not A Kingdom
        # Divided's akd_lamp (same cache name "Antique lamp").
        if not G.obj_syms(REPO) or not SL.cache_names("obj"):
            self.skipTest("needs .data/symbols/obj.sym and the local osrs-dumps (cache names)")
        qr = "*An [[Antique lamp (Romeo & Juliet)|antique lamp]] giving 500 XP"
        self.assertTrue(G.reward_obj_matches("randj_lamp", qr, None, REPO))
        self.assertFalse(G.reward_obj_matches("akd_lamp", qr, None, REPO))
        self.assertTrue(G.reward_obj_matches("amulet_of_accuracy", "*An [[amulet of accuracy]]", None, REPO))
        self.assertIn("randj", G.initials("Romeo & Juliet"))
        self.assertIn("akd", G.initials("A Kingdom Divided"))


class RewardKeep(Tmp):
    """[rewards].keep (QuestRewards.keepItems) counts as a reward obj: Dragon Slayer II keeps its locator orb, which
    the Wiki lists under Rewards, and the grader called that bullet unmatched (`wrong_reward`, a gate error)."""

    PAGE = ("{{Infobox Quest\n|name = Imp Catcher\n}}\n==Rewards==\n{{Quest rewards\n|name = Imp Catcher\n|qp = 1\n"
            "|rewards = \n*{{SCP|Magic|875|link=yes}} [[experience]]\n*An [[amulet of accuracy]]\n}}\n")

    # The spec gives the kept amulet itself (a [[drops]] row), as Dragon Slayer II's give:ds2_orb does its orb.
    GIVEN = '\n[[drops]]\nnpc = "imp"\nobj = "amulet_of_accuracy"\ncount = 1\n'

    def reward_errors(self, rewards_items_line, extra="", rule="wrong_reward"):
        text = open(IMP, encoding="utf-8").read()
        line = 'items = [{ obj = "amulet_of_accuracy", count = 1 }]'
        self.assertIn(line, text)
        self.touch("Imp_Catcher.wiki", self.PAGE)
        sp = self.spec(text.replace(line, rewards_items_line, 1) + extra)
        SL._WIKI_INDEX.clear()
        r = G.grade(sp, REPO, os.path.join(self.dir, "wiki"), [])
        return [x for x in r["findings"] if x["rule"] == rule]

    def test_kept_obj_the_spec_gives_matches_a_wiki_reward_bullet(self):
        self.assertEqual([], self.reward_errors('keep = [{ obj = "amulet_of_accuracy", count = 1 }]', self.GIVEN))

    def test_kept_obj_nothing_in_the_spec_gives_is_not_a_delivered_reward(self):
        # Review of #461 (B1): the ending never grants a keep item, so moving the amulet from items to keep with
        # nothing giving it must stay wrong_reward (main refused it), and the warning names the ungiven keep obj.
        keep = 'keep = [{ obj = "amulet_of_accuracy", count = 1 }]'
        errs = self.reward_errors(keep)
        self.assertTrue(any("amulet of accuracy" in x["msg"] for x in errs), errs)
        warns = self.reward_errors(keep, rule="keep_not_given")
        self.assertTrue(any("amulet_of_accuracy" in x["msg"] for x in warns), warns)

    def test_keep_obj_the_wiki_does_not_list_is_not_wrong(self):
        # keep is an item got mid-quest and kept (QUEST_SCHEMA.md), on the Wiki's reward list or not
        # (keep_items_pending.tsv: dwarf_goldrock_helmet, tog_bowl...): no wrong_reward for it.
        errs = self.reward_errors('keep = [{ obj = "amulet_of_accuracy", count = 1 }, { obj = "bronze_axe", count = 1 }]',
                                  self.GIVEN)
        self.assertEqual([], errs)

    def test_given_obj_the_wiki_does_not_list_is_still_wrong(self):
        # The twin: the same obj given in items is not a Wiki reward.
        errs = self.reward_errors('items = [{ obj = "amulet_of_accuracy", count = 1 }, { obj = "bronze_axe", count = 1 }]')
        self.assertTrue(any("bronze_axe" in x["msg"] for x in errs), errs)

    def test_no_reward_obj_at_all_is_wrong(self):
        # The twin: with neither items nor keep, the same bullet is unmatched.
        errs = self.reward_errors("")
        self.assertTrue(any("amulet of accuracy" in x["msg"] for x in errs), errs)


class AnimSkeletonsAttackable(unittest.TestCase):
    """npc_anim_skeletons: who gets the human combat defaults. Run 52133228025 (Perilous Moons, boot-static): 6 errors
    on pmoon_digsite_workers_plank_vis / _noplank_vis (skel 1477), children of spawned bases that show Talk-to only."""

    @classmethod
    def setUpClass(cls):
        import npc_anim_skeletons as A  # noqa: E402 (needs tools/npc-anims, no cache)
        cls.A = A

    def test_talk_only_child_of_a_spawned_npc_is_not_attackable(self):
        # The digsite builders' cache ops (dump.npc rev243): op1=Talk-to, nothing else.
        for ops in (["Talk-to", "", "", "", ""], ["Talk-to", None, None, None, None]):
            self.assertFalse(self.A.is_attackable(ops, parent_spawned=True), ops)

    def test_attack_op_or_an_opless_child_of_a_spawned_npc_is_attackable(self):
        self.assertTrue(self.A.is_attackable(["Talk-to", "Attack", "", "", ""], parent_spawned=False))
        self.assertTrue(self.A.is_attackable(["", "attack", "", "", ""], parent_spawned=True))
        # A shown child with no ops of its own stays as before: counted through its spawned parent.
        self.assertTrue(self.A.is_attackable(["", "", "", "", ""], parent_spawned=True))

    def test_hidden_is_no_op(self):
        # Review of #461 (B2): baw_honey_buzzard shows only `hidden`, which NpcType.hasOp says is no op: it counts as
        # an opless child of a spawned npc, as before.
        self.assertTrue(self.A.is_attackable(["hidden", "", "", "", ""], parent_spawned=True))
        self.assertTrue(self.A.is_attackable(["", "Hidden", None, None, None], parent_spawned=True))

    def test_a_real_op_in_slot_2_keeps_the_parent_rule(self):
        # Review of #461 (B2): PvNCombat.canAttack takes any op 2 (combat spells too); enakh_boneguard has Talk-to there.
        self.assertTrue(self.A.is_attackable(["", "Talk-to", "", "", ""], parent_spawned=True))
        self.assertTrue(self.A.is_attackable(["Talk-to", "Talk-to", "", "", ""], parent_spawned=True))
        # Not spawned through a parent and no Attack: slot 2 alone changes nothing.
        self.assertFalse(self.A.is_attackable(["", "Talk-to", "", "", ""], parent_spawned=False))

    def test_nothing_spawned_and_no_attack_is_not_attackable(self):
        self.assertFalse(self.A.is_attackable(["", "", "", "", ""], parent_spawned=False))
        self.assertFalse(self.A.is_attackable(["Talk-to", "", "", "", ""], parent_spawned=False))


class WorldAsh(unittest.TestCase):
    def test_scp_expanded_in_norm(self):
        self.assertEqual("3000 mining experience", G.norm("{{SCP|Mining|3,000|link=yes}} experience"))


class RequirementsBuilt(unittest.TestCase):
    def test_required_quest_must_be_built(self):
        # ASH 12-08: Death to the Dorgeshuun listed, not in BuiltQuests -> boot "no built quest".
        names = SL.built_quest_names(REPO)
        if names is None:
            self.skipTest("BuiltQuests not found")
        self.assertIn("Imp Catcher", names)  # spec-driven QuestDef (name = spec.name)
        self.assertIn("imp_catcher", names)
        d = tempfile.mkdtemp(prefix="speclint-")
        try:
            text = open(IMP, encoding="utf-8").read().replace("quests = []", 'quests = ["Not A Built Quest"]', 1)
            sp = os.path.join(d, "imp_catcher.toml")
            with open(sp, "w", encoding="utf-8") as fh:
                fh.write(text)
            r = SL.lint_spec(sp, REPO, None, dict(SL.make_ctx(REPO)))
            rules = {f["rule"] for f in r["findings"] if f["severity"] == "error"}
            self.assertIn("requirements_built", rules)
            ok = text.replace('"Not A Built Quest"', '"Imp Catcher"')
            with open(sp, "w", encoding="utf-8") as fh:
                fh.write(ok)
            r = SL.lint_spec(sp, REPO, None, dict(SL.make_ctx(REPO)))
            self.assertNotIn("requirements_built", {f["rule"] for f in r["findings"]})
        finally:
            shutil.rmtree(d, ignore_errors=True)


class Interceptor(unittest.TestCase):
    def test_generic_shop_interceptor_covers_talk(self):
        # DttD 12-08: "Talk to a shopkeeper" runs through TourTalk (OpInterceptors.NpcOp, isShop).
        src = """
    private inner class TourTalk : OpInterceptors.NpcOp {
        override fun claims(player: Player, npc: Npc, op: InteractionOp): Boolean =
            op == InteractionOp.Op1 && (isCitizen(npc) || isShop(npc)) && zanikNear(player)
        override suspend fun ProtectedAccess.run(npc: Npc, op: InteractionOp) { if (isShop(npc)) tourShop(npc) }
    }"""
        self.assertTrue(G.interceptor_covers({"shopkeeper"}, src))
        self.assertFalse(G.interceptor_covers({"bartender"}, src))
        self.assertFalse(G.interceptor_covers({"shopkeeper"}, "fun isShop(npc: Npc) = true"))  # no interceptor


class CwdIndependence(unittest.TestCase):
    def test_hook_source_found_from_any_cwd(self):
        # skilling 12-08: grading from ~/code/rsmod-build-scripts lost every hook-run section.
        di = SL.dialogue_index(REPO, "imp_catcher")
        if not di:
            self.skipTest("no imp_catcher.dialogue")
        old = os.getcwd()
        try:
            os.chdir(tempfile.gettempdir())
            dp = os.path.relpath(di[0], REPO) if os.path.isabs(di[0]) else di[0]
            self.assertGreater(len(SL.pkg_source(SL.anchor_pkg(REPO, dp))), 0)
        finally:
            os.chdir(old)


class C10Rows(unittest.TestCase):
    def test_journal_row_resolution(self):
        # checker C10: roman numerals and QuestDef listRow (miniquests).
        self.assertIn("quest_elementalworkshop1", SL.list_row_candidates("Elemental Workshop I"))
        self.assertEqual("quest_elementalworkshop1", SL.resolve_row(REPO, IMP, {"name": "Elemental Workshop I"}))
        self.assertEqual("miniquest_magearena1", SL.resolve_row(REPO, IMP, {"name": "Mage Arena I"}))
        self.assertEqual("quest_impcatcher", SL.resolve_row(REPO, IMP, {"name": "Imp Catcher"}))
        self.assertEqual("x_row", SL.resolve_row(REPO, IMP, {"name": "Imp Catcher", "list_row": "x_row"}))


class ProseSteps(unittest.TestCase):
    def test_tips_and_cutscenes_are_not_steps(self):
        # checker 12-08, Tarn's Lair: 10 missing_steps from tips/cutscene prose.
        for st in ("Entrance is the same cave as the [[Haunted Mine]] quest, west of [[Burgh de Rott]].",
                   "This is the last place to restock or heal prior to moving on to Tarn Razorlor.",
                   "He can attack with both melee and magic.",
                   "Cut scene of Tarn transforming into a green mutant."):
            self.assertFalse(G.is_action_step(st), st)
        for st in ("As soon as the cut scene ends, turn on protect from melee and attack Tarn.",
                   "Tarn's diary is in this next room on a table, read through it to complete the miniquest.",
                   "Talk to [[Joe]].", "Climb down the manhole.", "Then use the key on the gate."):
            self.assertTrue(G.is_action_step(st), st)


class OwnerHandlers(unittest.TestCase):
    def test_label_and_use_handlers_are_owned(self):
        # world 12-08: WaterfallQuest binds via onLocOpLabel(locTypes, WfLocs.x, "Open") / onOpLocU(WfLocs.y, obj).
        src = """
internal object WfLocs : LocReferences() { val raft = find("log_raft"); val rock = find("waterfall_rock") }
class W { fun s() { onLocOpLabel(locTypes, WfLocs.raft, "Board") { }; onOpLocU(WfLocs.rock, WfObjs.rope) { } } }
"""
        self.assertEqual({"log_raft", "waterfall_rock"}, SL.hook_owned_ids(src))


class C11Apostrophe(Tmp):
    def test_apostrophe_dropped_page(self):
        # checker C11: cache had Transcript_Olafs_Quest.wiki for "Olaf's Quest".
        self.touch("Transcript_Olafs_Quest.wiki")
        self.assertIsNotNone(SL.wiki_find(os.path.join(self.dir, "wiki"), "Transcript_Olaf's_Quest", (".wiki",)))

    def test_punctuation_dropped_pages(self):
        # checker C11b: Contact! -> Transcript_Contact.wiki; "Fairytale I - Growing Pains" -> ..._I_Growing_Pains.md.
        self.touch("Transcript_Contact.wiki")
        self.touch("Transcript_Fairytale_I_Growing_Pains.md")
        w = os.path.join(self.dir, "wiki")
        self.assertIsNotNone(SL.wiki_find(w, "Transcript_Contact!", (".wiki",)))
        self.assertIsNotNone(SL.wiki_find(w, "Transcript_Fairytale_I_-_Growing_Pains", (".md",)))
        self.assertIsNone(SL.wiki_find(w, "Transcript_Contacts", (".wiki",)))


class ConverterSeam(unittest.TestCase):
    """quest_spec_gen.py (rsmod-build-scripts) converts transcripts only through
    transcript_diff.load_converter(repo). R1 moved the converter's loop into to_rows() and the old
    text-slice loader raised IndentationError, so every spec generation crashed on b204 (checker
    2026-12-08). Any converter refactor must keep this seam working."""

    def test_load_converter_matches_to_rows(self):
        import importlib.util
        import re

        sp = importlib.util.spec_from_file_location("transcript_diff", os.path.join(HERE, "transcript_diff.py"))
        td = importlib.util.module_from_spec(sp)
        sp.loader.exec_module(td)
        clean, convert = td.load_converter(REPO)
        text = (
            "==Starting out==\n"
            "===Talking to Spectator after getting the armour=== <!--armour need not be equipped-->\n"
            "* '''Spectator:''' Hello there.\n"
            "* {{tselect|Select an option}}\n"
            "** Yes.\n"
            "*** '''Spectator:''' Good.\n"
        )
        rows = convert(text)
        self.assertEqual(rows[1], ("0", "section", "Talking to Spectator after getting the armour"))
        self.assertIn(("1", "line", "Spectator", "Hello there."), rows)
        conv = open(os.path.join(REPO, "tools", "quests", "transcript_to_dialogue.py"), encoding="utf-8").read()
        if "def to_rows(" in conv:
            ns = {"__name__": "transcript_to_dialogue_test", "re": re}
            exec(compile(conv, "transcript_to_dialogue.py", "exec"), ns)
            self.assertEqual(rows, ns["to_rows"](text))
        self.assertTrue(callable(clean))


class Progression(unittest.TestCase):
    def test_complete_must_be_reachable(self):
        # manager 12-09: Lunar Diplomacy graded 96 but only ever set state 10.
        dead = {"quest": {"complete": 5}, "talk": [{"rules": [{"when": ["not_started"], "then": ["set_state:1"]}]}]}
        reach, comp, _ = G.progression(dead)
        self.assertNotIn(comp, reach)
        ok = {"quest": {"complete": 5}, "talk": [{"rules": [
            {"when": ["not_started"], "then": ["set_state:1"]},
            {"when": ["state=1"], "then": ["hook:fight"]},
            {"when": ["state in 3..4"], "then": ["complete"]}]}]}
        reach, comp, undeclared = G.progression(ok)
        self.assertNotIn(comp, reach)
        self.assertEqual(["fight"], undeclared)
        ok["quest"]["hook_states"] = {"fight": [3]}
        reach, comp, _ = G.progression(ok)
        self.assertIn(comp, reach)
        # Kotlin-only transitions (world DM: onOpNpcU feed 2->4->10)
        k = {"quest": {"complete": 10, "hook_states": {"kotlin:feed": ["2->4", "4->complete"]}},
             "talk": [{"rules": [{"when": ["not_started"], "then": ["set_state:2"]}]}]}
        self.assertIn(10, G.progression(k)[0])
        k["quest"]["hook_states"]["kotlin:feed"] = ["4->complete"]
        self.assertNotIn(10, G.progression(k)[0])
        # a guard that can never hold blocks the edge
        ok["talk"][0]["rules"][2]["when"] = ["state=9"]
        self.assertNotIn(5, G.progression(ok)[0])


class LeaveHooks(unittest.TestCase):
    """[quest].leave_hooks (the DS2 voyage): a leave hook is registered with hooks.leave("x"), never by an action."""

    SRC = 'hooks.action("greet") {}\nleave("ashore") { ashore(it) }\npredicate(DOCK) { true }\nconst val DOCK = "dock"\n'

    def test_leave_registrations_are_their_own_kind(self):
        self.assertEqual({"greet", "dock"}, SL.registered_hooks(self.SRC))
        self.assertEqual({"ashore"}, SL.registered_hooks(self.SRC, ("leave",)))

    def test_a_leave_hook_without_leave_is_red(self):
        got = SL.leave_hook_findings({"greet", "ashore"}, {"ashore": ["state=1"]}, {"greet"}, set())
        self.assertEqual([("error", "hook_unregistered", "leave hook 'ashore' is not registered (hooks.leave(\"ashore\"))")], got)
        self.assertEqual([], SL.leave_hook_findings({"greet", "ashore"}, {"ashore": ["state=1"]}, {"greet"}, {"ashore"}))

    def test_an_action_of_the_name_is_no_leave_hook(self):
        got = SL.leave_hook_findings({"ashore"}, {"ashore": ["state=1"]}, {"ashore"}, set())
        self.assertEqual(["hook_unregistered"], [r for _, r, _ in got])
        # and a leave() is no action: a plain hook registered only by leave() stays red.
        got = SL.leave_hook_findings({"greet"}, {}, set(), {"greet"})
        self.assertIn(("error", "hook_unregistered", "hook 'greet' is not registered (hooks.action/predicate(\"greet\"))"), got)

    def test_a_leave_the_spec_does_not_name_is_red(self):
        # The loader's bind refuses it (leaveHookMisuse), so the lint does too.
        got = SL.leave_hook_findings({"greet"}, {}, {"greet"}, {"other"})
        self.assertEqual([("error", "leave_hooks", "leave(\"other\") is registered but [quest].leave_hooks doesn't name it")], got)
        # Named by another spec whose anchor is the same package: that spec's own.
        self.assertEqual([], SL.leave_hook_findings({"greet"}, {}, {"greet"}, {"other"}, {"other"}))

    def test_a_leave_hook_run_as_hook_is_red(self):
        # Old lint: red (no action behind hook:ashore); the loader refuses it at bind.
        self.assertEqual({"ashore"}, SL.leave_hook_run_as_hook({"ashore": ["state=1"]}, {"greet", "ashore"}))
        self.assertEqual(set(), SL.leave_hook_run_as_hook({"ashore": ["state=1"]}, {"greet"}))

    def test_without_the_key_nothing_changes(self):
        self.assertEqual([], SL.leave_hook_findings({"greet"}, {}, {"greet"}, set()))
        self.assertEqual([], SL.leave_hook_shape({"hooks": ["greet"]}))

    def test_shape_refusals(self):
        for q, says in (
            ({"leave_hooks": {}}, "is empty"),
            ({"hooks": [], "leave_hooks": {"ashore": ["state=1"]}}, "no such hook"),
            ({"hooks": ["ashore"], "leave_hooks": {"ashore": []}}, "an empty list"),
            ({"hooks": ["ashore"], "leave_hooks": {"ashore": ["carries:hammer"]}}, "not a stage condition"),
            ({"hooks": ["ashore"], "leave_hooks": {"ashore": [" state=1"]}}, "not a stage condition"),
            ({"leave_hooks": ["ashore"]}, "must be a table"),
        ):
            self.assertTrue(any(says in m for m, _ in SL.leave_hook_shape(q)), (q, SL.leave_hook_shape(q)))
        self.assertEqual([], SL.leave_hook_shape({"hooks": ["ashore"], "leave_hooks": {"ashore": ["state in 1..2"]}}))


class HookNpcHandlers(unittest.TestCase):
    def test_only_real_npc_handlers_count(self):
        # skilling/manager 12-09 (LD dream npcs): a registered npc op handler covers its talk step;
        # a "HOOK-owned" comment, a loc handler or an unregistered field doesn't.
        src = (
            '// HOOK-owned npcs: lunar_commented_only\n'
            'val being = find("lunar_ethereal_being")\n'
            'val rock = find("lunar_rock")\n'
            'onNpcOpLabel(npcTypes, being, "Talk-to") { }\n'
            'onOpNpc1(find("lunar_fluke")) { }\n'
            'onOpLoc1(rock) { }\n'
        )
        self.assertEqual({"lunar_ethereal_being", "lunar_fluke"}, G.hook_npc_handlers(src))

    def test_checker_probes(self):
        # checker review 12-09: commented-out calls, non-talk ops and field-name collisions.
        commented = '// onOpNpc1(find("commented_npc")) { }\n/* onOpNpc1(find("block_npc")) { } */\n'
        self.assertEqual(set(), G.hook_npc_handlers(commented))
        ops = ('onOpNpc3(find("attack_npc")) { }\n'
               'onNpcOpLabel(npcTypes, find("thief_npc"), "Pickpocket") { }\n'
               'onNpcOpLabel(npcTypes, find("talk_npc"), "Talk-to") { }\n')
        self.assertEqual({"talk_npc"}, G.hook_npc_handlers(ops))
        clash = ('object DreamNpcs {\n    val npc = find("dream_being")\n}\n'
                 'object OtherNpcs {\n    val npc = find("other_guard")\n}\n'
                 'onNpcOpLabel(npcTypes, DreamNpcs.npc, "Talk-to") { }\n')
        self.assertEqual({"dream_being"}, G.hook_npc_handlers(clash))



class FindIndex(unittest.TestCase):
    """npc_handlers' one-grep index (S1 --changed, 2026-12-12): the same files per npc as the old
    per-npc `git grep -l -F 'find("<npc>"'`, on a temp repo with near-miss names."""

    def test_index_equals_per_npc_grep(self):
        import subprocess
        d = tempfile.mkdtemp(prefix="findidx-")
        try:
            files = {
                "content/a/src/main/kotlin/A.kt": 'val bob = find("bob")\nval x = find("bobby", 1)\n',
                "content/b/src/main/kotlin/refs/B.kt": 'val b: NpcType = find("bob", 123)\nfind("al")\n',
                "content/c/src/main/kotlin/C.kt": 'listOf(find("al"), find("bob_2"))\n',
                "content/c/src/main/kotlin/D.java": 'find("bob")\n',
                "api/x/E.kt": 'find("bob")\n',
            }
            for p, body in files.items():
                os.makedirs(os.path.dirname(os.path.join(d, p)), exist_ok=True)
                with open(os.path.join(d, p), "w", encoding="utf-8", newline="\n") as fh:
                    fh.write(body)
            for cmd in (["init", "-q"], ["add", "-A"]):
                subprocess.run(["git", "-C", d] + cmd, check=True, capture_output=True)
            SL._FIND_INDEX.pop(d, None)
            idx = SL.find_index(d)
            for npc in ("bob", "bobby", "al", "bob_2", "nobody"):
                old = subprocess.run(["git", "-C", d, "grep", "-l", "-F", f'find("{npc}"', "--", "content/**/*.kt"],
                                     capture_output=True, text=True).stdout.split()
                self.assertEqual(sorted(old), sorted(idx.get(npc, ())), npc)
            self.assertEqual({"content/a/src/main/kotlin/A.kt", "content/b/src/main/kotlin/refs/B.kt"}, idx["bob"])
        finally:
            SL._FIND_INDEX.pop(d, None)
            shutil.rmtree(d, ignore_errors=True)


class SpecPlayerReport(unittest.TestCase):
    """tools/ci/specplayer_report.py (nightly, report-only) + quest_verdict.py rows."""

    def test_parse_and_tsv(self):
        sys.path.insert(0, os.path.join(REPO, "tools", "ci"))
        import specplayer_report as R
        lines = [
            "SPECPLAYER imp_catcher sha=x spec=y runner=x path=0->1->2 edges=2 walked=2 reached=2 failures=0 gaps=1 unwalked=- rewards=ok unlocks=- verdict=GAPS",
            "GAP\timp_catcher\tgrant\t1->2",
            "FLOOR\tREGRESSION\tlunar_diplomacy walked 3 < floor 12 (regression)",
        ]
        quests, gaps, hints, floor = R.parse(lines)
        self.assertEqual({"edges": 2, "walked": 2, "reached": "2", "verdict": "GAPS"}, quests["imp_catcher"])
        self.assertEqual(1, gaps["imp_catcher"]["grant"])
        self.assertTrue(floor[0].startswith("REGRESSION"))
        self.assertIn("< floor 12", floor[0])
        d = tempfile.mkdtemp()
        try:
            x = os.path.join(d, "TEST-org.x.SpecPlayAllTest.xml")
            with open(x, "w", encoding="utf-8") as fh:
                fh.write("<testsuite name=\"SpecPlayAllTest\"><system-out>" + "".join("SPECPLAYER-ALL " + l.replace("<", "&lt;").replace("\t", "&#9;") + "\n" for l in lines) + "</system-out></testsuite>")
            cwd = os.getcwd()
            os.chdir(d)
            try:
                self.assertEqual(0, R.main([d]))
                rows = open(os.path.join(d, ".data", "integ", "specplayer.tsv"), encoding="utf-8").read().splitlines()
            finally:
                os.chdir(cwd)
            self.assertEqual("imp_catcher\t2\t2\t2\tGAPS\tgrant 1", rows[1])
            import quest_verdict as V
            self.assertEqual("2", V.specplayer_rows(os.path.join(d, ".data", "integ", "specplayer.tsv"))["imp_catcher"]["walked"])
        finally:
            shutil.rmtree(d, ignore_errors=True)


class UnlockProbes(unittest.TestCase):
    """unlock_probes.py: locked side = a test hears the refusal line, open side = names gate + quest."""

    def test_two_sides(self):
        import unlock_probes as U
        d = tempfile.mkdtemp()
        try:
            def put(rel, text):
                path = os.path.join(d, *rel.split("/"))
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path, "w", encoding="utf-8") as fh:
                    fh.write(text)
            put("content/quests/src/main/kotlin/q/gq/GoodQuest.kt", 'val GOOD_QUEST: QuestDef = QuestDef("Good Quest", 10)\n')
            put("content/skills/x/src/main/kotlin/x/Gates.kt",
                'object TrekGate {\n    fun ok() {\n        if (!p.isQuestComplete(GOOD_QUEST)) {\n            mes("You need to complete Good Quest to trek here.")\n        }\n    }\n}\n'
                'object GliderGate {\n    fun fly() {\n        mes("You need to complete Good Quest to fly the gliders.")\n    }\n}\n')
            put("content/skills/x/src/integration/kotlin/x/TrekGateTest.kt",
                'class T { fun t() { TrekGate.ok(); assert("You need to complete Good Quest to trek here."); completeOtherQuest(GOOD_QUEST) } }\n')
            out = os.path.join(d, "out.tsv")
            argv = sys.argv
            sys.argv = ["unlock_probes.py", "--repo", d, "--out", out]
            try:
                self.assertEqual(0, U.main())
            finally:
                sys.argv = argv
            rows = [r.split("\t") for r in open(out, encoding="utf-8").read().splitlines()[1:]]
            by = {(r[0], r[1]): r for r in rows}
            check = by[("GOOD_QUEST", "complete_check")]
            self.assertEqual(["yes", "yes", "yes"], check[3:6])
            # both need_messages live in one file: TrekGate's is heard (locked), the glider line isn't
            needs = sorted((int(r[2].rsplit(":", 1)[1]), r[3]) for r in rows if r[1] == "need_message")
            self.assertEqual([(4, "yes"), (10, "no")], needs)
        finally:
            shutil.rmtree(d, ignore_errors=True)


BOSS_SCHEMA = """[top]
key = { type = "string", source = "person" }
index = { type = "int", source = "person" }
display = { type = "string", source = "wiki" }
kc_key = { type = "string", source = "wiki" }
wiki_page = { type = "string", source = "person" }
quest_boss = { type = "bool", source = "person" }

[npc]
main = { type = "string", source = "person" }

["attacks[]"]
name = { type = "string", source = "person" }
style = { type = "enum", source = "wiki", values = ["melee_crush", "melee_stab", "magic", "ranged", "typeless"] }
max_hit = { type = "int", source = "wiki" }
speed = { type = "int", source = "wiki" }
when = { type = "string", source = "person" }

["specials[]"]
name = { type = "string", source = "person" }
effect = { type = "enum", source = "person", values = ["hits", "freeze"] }
params = { type = "table", source = "person" }
effects = { type = "tables", source = "person", section = "effects[]" }

["effects[]"]
effect = { type = "enum", source = "person", values = ["hits", "freeze"] }
params = { type = "table", source = "person" }

[tips]
lines = { type = "list", source = "person" }
"""


class BossSpecTool(unittest.TestCase):
    """tools/bosses/wiki_boss_spec.py --check, with a schema, spec and Wiki page of its own."""

    QUEST = 'key = "jelly"\nquest_boss = true\ndisplay = "Jelly"\nwiki_page = "Jelly"\n'
    LISTED = 'key = "jelly"\nindex = 3\ndisplay = "Jelly"\nkc_key = "jelly"\nwiki_page = "Jelly"\n'
    NPC = '[npc]\nmain = "jelly"\n'
    EFFECTS = '[[specials]]\nname = "s"\n[[specials.effects]]\neffect = "freeze"\nparams = { ticks = 2 }\n'

    def check(self, spec, styles="[[Magic]]", max_hit="7", more="", npcs="1\tjelly\n"):
        """(passed, what it printed)"""
        d = tempfile.mkdtemp(prefix="bossspec-")
        try:
            page = "{{Infobox Monster\n|name = Jelly\n|max hit = %s\n|attack style = %s\n%s}}\n" % (max_hit, styles, more)
            for name, text in (("schema.toml", BOSS_SCHEMA), ("jelly.toml", spec), ("Jelly.wiki", page),
                               ("npc.sym", npcs), ("seq.sym", "")):
                with open(os.path.join(d, name), "w", encoding="utf-8") as fh:
                    fh.write(text)
            tool = os.path.join(REPO, "tools", "bosses", "wiki_boss_spec.py")
            r = subprocess.run([sys.executable, "-I", tool, d, d, os.path.join(d, "jelly.toml"), "--check"],
                               capture_output=True, text=True)
            return r.returncode == 0, r.stdout + r.stderr
        finally:
            shutil.rmtree(d, ignore_errors=True)

    def passes(self, *args, **kw):
        ok, said = self.check(*args, **kw)
        self.assertTrue(ok, said)

    def fails(self, why, *args, **kw):
        ok, said = self.check(*args, **kw)
        self.assertFalse(ok, "passed, but should say: " + why)
        self.assertIn(why, said)

    def attack(self, style, max_hit):
        return self.QUEST + self.NPC + '[[attacks]]\nname = "a"\nstyle = "%s"\nmax_hit = %d\n' % (style, max_hit)

    def test_an_attack_of_a_form_takes_that_forms_max_hits(self):
        """The Phantom Muspah's shielded form (Infobox version 2 here) hits 72/79 where his first form hits 61/72: an
        attack `when` that form is checked against its own version, the others against the boss's."""
        box = dict(styles="[[Ranged]], [[Magic]]", max_hit="61 ([[Ranged]]), 72 ([[Magic]])",
                   more="|id1 = 1\n|id2 = 2\n|max hit2 = 72 ([[Ranged]]), 79 ([[Magic]])\n", npcs="1\tjelly\n2\tjelly_shielded\n")
        spec = self.QUEST + self.NPC + ('[[attacks]]\nname = "a"\nstyle = "ranged"\nmax_hit = 61\n'
                                        '[[attacks]]\nname = "b"\nstyle = "ranged"\nmax_hit = %d\nwhen = "jelly_shielded"\n')
        self.passes(spec % 72, **box)
        self.fails("attacks.max_hit: 61 -> 72", spec % 61, **box)

    def test_a_page_with_an_infobox_per_form_gives_the_one_with_the_npcs_id(self):
        """Koschei the deathless: four Infobox Monsters, one per form, each with its own `id`. The spec is checked
        against the box naming its [npc] main, not the page's first one."""
        more = "|id = 1\n}}\n{{Infobox Monster\n|name = Jelly\n|max hit = 9\n|attack style = [[Magic]]\n|id = 2\n"
        self.passes(self.attack("magic", 7), more=more, npcs="1\tjelly\n")
        self.passes(self.attack("magic", 9), more=more, npcs="2\tjelly\n")
        self.fails("attacks.max_hit: 7 -> 9", self.attack("magic", 7), more=more, npcs="2\tjelly\n")
        # No box names the npc: the first, as before.
        self.passes(self.attack("magic", 7), more=more, npcs="3\tjelly\n")

    def form_box(self, max_hit2, styles2="[[Stab]]"):
        """The Phantom Muspah's first two versions: 61/72 for Ranged and Magic, then his melee form (Stab)."""
        return dict(styles="[[Ranged]], [[Magic]]", max_hit="61 ([[Ranged]]), 72 ([[Magic]])",
                    more="|id1 = 1\n|id2 = 2\n|max hit2 = %s\n|attack style2 = %s\n" % (max_hit2, styles2),
                    npcs="1\tjelly\n2\tjelly_melee\n")

    def form_spec(self, style, max_hit):
        return self.QUEST + self.NPC + ('[[attacks]]\nname = "a"\nstyle = "ranged"\nmax_hit = 61\n'
                                        '[[attacks]]\nname = "b"\nstyle = "%s"\nmax_hit = %d\nwhen = "jelly_melee"\n' % (style, max_hit))

    def test_a_forms_one_unlabelled_max_hit_is_checked(self):
        """The Phantom Muspah's melee form (version 2 here): "34", no label. It was never compared, so any number passed."""
        self.passes(self.form_spec("melee_stab", 34), **self.form_box("34"))
        self.fails("attacks.max_hit: 33 -> 34", self.form_spec("melee_stab", 33), **self.form_box("34"))

    def test_a_form_without_a_max_hit_for_the_style_is_red(self):
        """A form's version labels other styles only, or gives no max hit at all: red, never a silent pass."""
        why = "gives no max hit for it"
        self.fails(why, self.form_spec("melee_stab", 34), **self.form_box("40 ([[Magic]])"))
        self.fails(why, self.form_spec("melee_stab", 34), **self.form_box("Unknown"))
        # The same spec with the style's own label passes (the cases above are not dead).
        self.passes(self.form_spec("melee_stab", 34), **self.form_box("34 ([[Melee]]), 40 ([[Magic]])"))

    def test_a_forms_max_hits_by_other_labels_bound_the_attack(self):
        """The Alchemical Hydra's forms: "35 (default), 52 (empowered)", labels that are no style. Vet'ion's enraged form:
        one "44" for Slash and Magic. Neither pins a style, so the attack may hit no more than the highest; more is red,
        and a typeless hit (no Infobox style) is not compared."""
        box = self.form_box("35 (default), 52 (empowered)", "[[Ranged]], [[Magic]]")
        self.passes(self.form_spec("ranged", 35), **box)
        self.passes(self.form_spec("ranged", 52), **box)
        self.fails("53 is above the Infobox's version 2 highest", self.form_spec("ranged", 53), **box)
        self.passes(self.form_spec("typeless", 99), **box)
        two = self.form_box("44", "[[Slash]], [[Magic]]")
        self.passes(self.form_spec("melee_stab", 35), **two)
        self.fails("45 is above the Infobox's version 2 highest", self.form_spec("melee_stab", 45), **two)

    def test_two_hits_of_seven(self):
        """Karamel's box: "20 (Ranged), 7x2 (Magic)" was read as 2."""
        box = dict(styles="[[Magic]], [[Ranged]]", max_hit="20 ([[Ranged]]), 7x2 ([[Magic]])")
        self.passes(self.attack("magic", 7), **box)
        self.fails("attacks.max_hit: 8 -> 7", self.attack("magic", 8), **box)

    def test_two_hits_with_the_times_sign(self):
        """The Dagannoth mother's box: "12×2 (Ranged)" reads as "12x2 (Ranged)" does, two hits of 12; it was read as 2."""
        for sign in ("x", "×"):
            box = dict(styles="[[Melee]], [[Ranged]]", max_hit="9 ([[Melee]]), 12%s2 ([[Ranged]])" % sign)
            self.passes(self.attack("ranged", 12), **box)
            self.fails("attacks.max_hit: 2 -> 12", self.attack("ranged", 2), **box)
            self.fails("attacks.max_hit: 24 -> 12", self.attack("ranged", 24), **box)

    def test_one_value_for_two_styles(self):
        """The Gelatinnoth Mother's box: the second value was skipped, so any number passed."""
        box = dict(styles="[[Ranged]], [[Magic]], [[Stab]]", max_hit="9 (melee), 20x2 (ranged/magic)")
        self.passes(self.attack("ranged", 20), **box)
        self.fails("attacks.max_hit: 19 -> 20", self.attack("ranged", 19), **box)
        self.fails("attacks.max_hit: 19 -> 20", self.attack("magic", 19), **box)
        # A special's value still isn't a style's.
        self.passes(self.attack("magic", 30), styles="[[Magic]]", max_hit="30 (Magic), 120 (Magic Bomb/Special)")

    def speed(self, ticks):
        return self.attack("magic", 7) + "speed = %d\n" % ticks

    def test_version_with_the_npcs_id(self):
        """Kolodion's box has a version for each form: every one was read as the first. The spec's npc has id 1."""
        speeds = "|attack speed1 = 7\n|attack speed2 = 4\n"
        second = dict(more=speeds + "|id1 = 21\n|id2 = 1\n")
        self.passes(self.speed(4), **second)
        self.fails("attacks.speed: 7 -> 4", self.speed(7), **second)
        self.passes(self.speed(7), more=speeds + "|id1 = 1\n|id2 = 21\n")

    def test_version_with_a_list_of_ids(self):
        """"1605,1603,1604": the whole id counts, anywhere in the list."""
        speeds = "|attack speed1 = 7\n|attack speed2 = 4\n"
        self.passes(self.speed(4), more=speeds + "|id1 = 21,11\n|id2 = 22, 1,23\n")
        self.fails("attacks.speed: 7 -> 4", self.speed(7), more=speeds + "|id1 = 21,11\n|id2 = 22, 1,23\n")

    def test_first_version_if_no_id_matches(self):
        speeds = "|attack speed1 = 7\n|attack speed2 = 4\n"
        ok, said = self.check(self.speed(7), more=speeds + "|id1 = 21\n|id2 = 22\n")
        self.assertTrue(ok, said)
        self.assertIn("version 1 is used", said)
        self.fails("attacks.speed: 4 -> 7", self.speed(4), more=speeds + "|id1 = 21\n|id2 = 22\n")
        # Nothing to say about a page without versions, or with the right id.
        self.assertNotIn("version 1", self.check(self.speed(7), more="|attack speed = 7\n|id = 21\n")[1])
        self.assertNotIn("version 1", self.check(self.speed(7), more=speeds + "|id1 = 1\n|id2 = 22\n")[1])

    def test_first_attack_may_be_any_listed_style(self):
        """Flambeed's box lists Crush first, and his spec the spell: that was drift."""
        box = dict(styles="[[Crush]], [[Magic]]", max_hit="25")
        self.passes(self.attack("magic", 25), **box)
        self.fails('attacks.style: "ranged" -> "melee_crush"', self.attack("ranged", 25), **box)
        self.fails('attacks.style: "melee_stab" -> "melee_crush"', self.attack("melee_stab", 25), **box)

    def test_quest_boss_has_nothing_of_a_listed_one(self):
        self.passes(self.QUEST + self.NPC)
        self.fails("index does nothing for a quest_boss", "index = 3\n" + self.QUEST + self.NPC)
        self.fails("kc_key does nothing for a quest_boss", 'kc_key = "jelly"\n' + self.QUEST + self.NPC)
        self.fails("tips does nothing for a quest_boss", self.QUEST + self.NPC + "[tips]\nlines = []\n")
        # [stats.solo] scales a listed boss's fight (the toolkit's); a quest runs its own.
        self.fails("stats.solo does nothing for a quest_boss", self.QUEST + self.NPC + "[stats.solo]\nhp_percent = 30\n")
        # [top_damage_reward] is the toolkit's (BossTopDamage starts only for listed bosses).
        self.fails(
            "top_damage_reward does nothing for a quest_boss",
            self.QUEST + self.NPC + '[top_damage_reward]\ncount = 16\nremains = "x"\nticks = 150\n',
        )

    def test_listed_boss_needs_index_and_kc_key(self):
        self.passes(self.LISTED + self.NPC)
        self.fails("missing index", self.LISTED.replace("index = 3\n", "") + self.NPC)
        self.fails("missing kc_key", self.LISTED.replace('kc_key = "jelly"\n', "") + self.NPC)

    def test_effect_or_effects(self):
        start = self.QUEST + self.NPC
        self.passes(start + self.EFFECTS)
        self.passes(start + '[[specials]]\nname = "s"\neffect = "hits"\n')
        both = self.EFFECTS.replace('name = "s"\n', 'name = "s"\neffect = "hits"\n')
        self.fails("special 's': either effect (with params) or effects", start + both)
        self.fails("special 's': either effect (with params) or effects", start + '[[specials]]\nname = "s"\n')

    def test_inside_effects(self):
        start = self.QUEST + self.NPC
        self.fails("'freze' not in", start + self.EFFECTS.replace('"freeze"', '"freze"'))
        self.fails("unknown key", start + self.EFFECTS.replace("params", "parms"))


def wiki_row_suite(module=None):
    """Exactly the six Wiki tests of this file (WIKI_TESTS), for the laptop's Wiki row."""
    loader = unittest.TestLoader()
    every = []

    def walk(s):
        for x in s:
            walk(x) if isinstance(x, unittest.TestSuite) else every.append(x)
    walk(loader.loadTestsFromModule(module or sys.modules[__name__]))
    return unittest.TestSuite([x for x in every if x.id().rsplit(".", 1)[-1] in WIKI_TESTS])


def wiki_row_result(res):
    """(ok, line) of a --wiki-row run: all six ran, none skipped, none failed."""
    ran, skipped, failed = res.testsRun, len(res.skipped), len(res.failures) + len(res.errors)
    ok = ran == len(WIKI_TESTS) and not skipped and not failed
    return ok, f"SPEC-TOOLS-WIKI-ROW ran={ran} of {len(WIKI_TESTS)} skipped={skipped} failed={failed + (0 if ok else 1)}"


if __name__ == "__main__" and "--wiki-row" in sys.argv:
    res = unittest.TextTestRunner(verbosity=1).run(wiki_row_suite())
    for t, why in res.skipped:
        print(f"SPEC-TOOLS-WIKI-ROW skipped {t.id().rsplit('.', 1)[-1]}: {why}")
    ok, line = wiki_row_result(res)
    print(line)
    sys.exit(0 if ok else 1)

if __name__ == "__main__":
    res = unittest.main(verbosity=1, exit=False).result
    skipped = [(t.id().rsplit(".", 1)[-1], str(why)) for t, why in res.skipped]
    here = wiki_here()
    ws = sorted(n for n, _ in skipped if n in WIKI_TESTS)
    wp = wiki_skip_problems(skipped, here) if res.testsRun > len(WIKI_TESTS) else []  # a filtered run (-k) is not judged
    print(f"SPEC-TOOLS-WIKI here={'yes' if here else 'no'} skipped={len(ws)} of {len(WIKI_TESTS)}: {', '.join(ws) or 'none'}")
    for p in wp:
        print("SPEC-TOOLS-WIKI RED " + p)
    # The Batch boot signal for the rail's gate -> fixture row (stdout; unittest writes to stderr).
    print(f"SPEC-TOOLS-FIXTURES cases={res.testsRun} failed={len(res.failures) + len(res.errors) + len(wp)}")
    sys.exit(0 if res.wasSuccessful() and not wp else 1)
