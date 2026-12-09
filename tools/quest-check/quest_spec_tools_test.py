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
    return {"built": SL.read_built(REPO), "syms": SL.read_syms(REPO), "families": SL.read_families(REPO),
            "qh": SL.qh_data(REPO), "versions": SL.read_versions(REPO), "keys": SL.read_keys(REPO),
            "diary": SL.read_diary(REPO)}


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


if __name__ == "__main__":
    unittest.main(verbosity=1)
