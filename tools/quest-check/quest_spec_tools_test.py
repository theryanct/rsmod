#!/usr/bin/env python3
"""Regression fixtures for quest_speclint.py / quest_grade.py (stdlib unittest, about a second).

    python tools/quest-check/quest_spec_tools_test.py      # from a worktree root

Each test pins a checker bug the ASH / Lunar Diplomacy loops hit on 2026-12-08.
"""
import os
import shutil
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import quest_grade as G  # noqa: E402
import quest_speclint as SL  # noqa: E402

REPO = SL.repo_root(HERE)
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

    def test_schema_range(self):
        lo, hi = SL.read_versions(REPO)
        text = open(IMP, encoding="utf-8").read().replace("schema_version = 1", f"schema_version = {hi + 1}")
        r = SL.lint_spec(self.spec(text), REPO, None, ctx())
        self.assertIn("schema_version", {f["rule"] for f in r["findings"]})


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
        self.assertEqual(["A", "B", "C"], G.transcript_sections("==Part 1==\n===A===\n===B===\n==Part 2==\n===C===\n"))

    def test_hooks_apply_block_and_consts(self):
        # ASH: QuestSpecHooks().apply { action(HAM_BUSH) { } } with const val HAM_BUSH = "ham_bush".
        src = 'const val HAM_BUSH = "ham_bush"\nval h = QuestSpecHooks().apply {\n    action(HAM_BUSH) { }\n    predicate("sigmund") { true }\n}\nhooks.action("swamp") { }\n'
        self.assertEqual({"ham_bush", "sigmund", "swamp"}, SL.registered_hooks(src))

    def test_quick_guide_prep_and_option_drift(self):
        self.assertEqual([], G.chat_options("Ensure that you have 2 empty inventory slots."))
        self.assertEqual([], G.links("Ensure that you have 2 empty inventory slots."))


if __name__ == "__main__":
    unittest.main(verbosity=1)
