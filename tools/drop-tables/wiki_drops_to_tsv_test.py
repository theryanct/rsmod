"""Fixture cases for wiki_drops_to_tsv.py: the `rolls N` directive, per-line rolls, the logged Konar-only line and
the hand-built pages' blocks kept through a regeneration.

Run: python -I tools/drop-tables/wiki_drops_to_tsv_test.py  (from anywhere; it runs the generator
from the repo root like the real run).
"""
import json
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))

PAGE = """{{Infobox Monster|name=%s|id=%d}}
==Drops==
===Main===
{{DropsTableHead}}
{{DropsLine|name=Bones|quantity=1|rarity=Always}}
%s
{{DropsTableBottom}}
===Tertiary===
{{DropsTableHead}}
{{DropsLine|name=Brimstone key|quantity=1|rarity={{Brimstone rarity|732}}|raritynotes=<ref group="d">Only on a Konar task.</ref>}}
{{DropsTableBottom}}
"""


def generate(pages, existing=None):
    with tempfile.TemporaryDirectory() as d:
        def w(name, data):
            path = os.path.join(d, name)
            with open(path, "w", encoding="utf-8") as f:
                f.write(data)
            return path
        shared = {"Gem drop table": "", "Rare drop table": "", "Drop table": ""}
        pages_json = w("pages.json", json.dumps({**shared, **pages}))
        ids = w("item_ids.json", json.dumps({"Bones": [526], "Coins": [995], "Fire rune": [554], "Super attack(3)": [145],
                                              "Super strength(3)": [157]}))
        objs = w("obj.sym", "526\tbones\n995\tcoins\n554\tfire_rune\n145\t3dose2attack\n157\t3dose2strength\n")
        npcs = w("npc.sym", "9001\tallrolls\n9002\tmixedrolls\n9003\tonce\n9004\tgemrolls\n9005\ttogether\n9006\tapart\n9007\trefn\n9008\tsection\n9009\tbelow\n9010\thandbuilt\n")
        spawns = w("spawns.toml", "npc = 'allrolls'\nnpc = 'mixedrolls'\nnpc = 'once'\nnpc = 'gemrolls'\n"
                   "npc = 'together'\nnpc = 'apart'\nnpc = 'refn'\nnpc = 'section'\nnpc = 'below'\nnpc = 'handbuilt'\n")
        out, log = os.path.join(d, "out.tsv"), os.path.join(d, "log.tsv")
        if existing is not None:
            w("out.tsv", existing)
        subprocess.run(
            [sys.executable, "-I", os.path.join(HERE, "wiki_drops_to_tsv.py"), pages_json, ids, objs, npcs, out, log, spawns],
            cwd=ROOT, check=True, capture_output=True,
        )
        with open(out, encoding="utf-8") as fo, open(log, encoding="utf-8") as fl:
            return fo.read(), fl.read()


def block(out, npc_id):
    """The lines of the table block for [npc_id]."""
    lines = out.split("\n")
    start = next(i for i, l in enumerate(lines) if l.startswith("table\t" + str(npc_id)))
    end = next((i for i in range(start + 1, len(lines)) if lines[i].startswith(("table\t", "shared\t"))), len(lines))
    return lines[start:end]


class RollsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        two = "{{DropsLine|name=Coins|quantity=5|rarity=1/10|rolls=2}}\n{{DropsLine|name=Fire rune|quantity=5|rarity=1/10|rolls=2}}"
        mixed = "{{DropsLine|name=Coins|quantity=5|rarity=1/10|rolls=2}}\n{{DropsLine|name=Fire rune|quantity=5|rarity=1/10}}"
        one = "{{DropsLine|name=Coins|quantity=5|rarity=1/10}}"
        # Grimy Lizard-style {{GemDropTable|4/128|rolls=2}} beside single-roll lines, and a
        # tertiary line with rolls=3.
        gem = (
            "{{DropsLine|name=Coins|quantity=5|rarity=1/10}}\n{{DropsTableBottom}}\n===Gem drop table===\n"
            "{{GemDropTable|1/128|rolls=2}}\n===Tertiary===\n{{DropsTableHead}}\n"
            "{{DropsLine|name=Fire rune|quantity=1|rarity=1/50|rolls=3}}"
        )
        cls.out, cls.log = generate(
            {
                "Allrolls": PAGE % ("Allrolls", 9001, two),
                "Mixedrolls": PAGE % ("Mixedrolls", 9002, mixed),
                "Once": PAGE % ("Once", 9003, one),
                "Gemrolls": PAGE % ("Gemrolls", 9004, gem),
            }
        )

    def test_every_main_line_rolls_twice_gives_a_rolls_directive(self):
        lines = block(self.out, 9001)
        self.assertIn("rolls\t2", lines)
        self.assertEqual(lines[1], "rolls\t2")  # right after the table line

    def test_mixed_rolls_become_per_line_rolls(self):
        lines = block(self.out, 9002)
        self.assertFalse(any(l.startswith("rolls") for l in lines))  # no table-level directive
        self.assertIn("main\t995\t5\t5\t0\t1\t10\t2\t# coins", lines)  # Coins: rolls=2 column
        self.assertIn("main\t554\t5\t5\t0\t1\t10\t# fire_rune", lines)  # Fire rune: no column
        self.assertIn("main lines disagree on rolls [1, 2]; per-line rolls", self.log)

    def test_uniform_rolls_keep_lines_without_a_column(self):
        self.assertIn("main\t995\t5\t5\t0\t1\t10\t# coins", block(self.out, 9001))

    def test_shared_table_rolls_in_a_mixed_table(self):
        lines = block(self.out, 9004)
        self.assertIn("sharedref\tgem\t1\t128\t2", lines)
        self.assertIn("main\t995\t5\t5\t0\t1\t10\t# coins", lines)
        self.assertIn("shared table rolls=2: N independent rolls", self.log)

    def test_tertiary_rolls_column(self):
        self.assertIn("tertiary\t554\t1\t1\t0\t1\t50\t3\t# fire_rune", block(self.out, 9004))

    def test_a_single_roll_table_has_no_directive(self):
        self.assertFalse(any(l.startswith("rolls") for l in block(self.out, 9003)))

    def test_konar_only_line_is_logged_as_conditional(self):
        self.assertIn("conditional (Konar task only): not modelled", self.log)


class TogetherTest(unittest.TestCase):
    """K'ril Tsutsaroth's shape: a pair the page notes as "always dropped together" is one slot (a main line and a
    `with` line), so his exact slots add up to 84/127 and nothing is scaled. Equal rates without the note stay apart."""

    @classmethod
    def setUpClass(cls):
        pair = (
            '{{DropsLine|name=Super attack(3)|quantity=3|rarity=8/127|raritynotes=<ref group="d" name="supatkstr">Super attack '
            'and Super strength potions are always dropped together.</ref>}}\n'
            '{{DropsLine|name=Super strength(3)|quantity=3|rarity=8/127|raritynotes=<ref group="d" name="supatkstr"/>}}\n'
        )
        rest = (
            "{{DropsLine|name=Fire rune|quantity=5|rarity=76/127}}\n"
            '{{DropsLine|name=Coins|quantity=5|rarity=36.7/127|raritynotes=<ref group="d">Coins come from rolls on all loot '
            'tables.</ref>}}'
        )
        apart = "{{DropsLine|name=Super attack(3)|quantity=3|rarity=8/127}}\n{{DropsLine|name=Super strength(3)|quantity=3|rarity=8/127}}"
        # Ancient zygomite's form: {{Refn|text|group=d|name=x}}, cited again by {{NamedRef|x|group=d}}.
        refn = (
            "{{DropsLine|name=Super attack(3)|quantity=3|rarity=8/127|raritynotes={{Refn|Super attack and Super strength are "
            "dropped together.|group=d|name=pair}}}}\n"
            "{{DropsLine|name=Super strength(3)|quantity=3|rarity=8/127|raritynotes={{NamedRef|pair|group=d}}}}"
        )
        cls.out, cls.log = generate(
            {"Together": PAGE % ("Together", 9005, pair + rest), "Apart": PAGE % ("Apart", 9006, apart),
             "Refn": PAGE % ("Refn", 9007, refn)}
        )

    def test_the_pair_is_one_slot_with_both_items(self):
        lines = block(self.out, 9005)
        i = lines.index("main\t145\t3\t3\t0\t8\t127\t# 3dose2attack")
        self.assertEqual("with\t157\t3\t3\t0\t# 3dose2strength", lines[i + 1])
        self.assertFalse(any(l.startswith("main\t157\t") for l in lines))
        self.assertIn("dropped together with 3dose2attack (the page's note): a with line", self.log)

    def test_the_exact_slots_add_up_to_84_of_127_and_nothing_is_scaled(self):
        lines = block(self.out, 9005)
        exact = [l for l in lines if l.startswith("main\t") and "# coins" not in l]
        self.assertEqual(84, sum(int(l.split("\t")[5]) for l in exact if l.split("\t")[6] == "127"))
        self.assertTrue(all(l.split("\t")[6] == "127" for l in exact))
        self.assertIn("main\t995\t5\t5\t0\t367\t1270\t# coins", lines)
        self.assertNotIn("Together\t\tmain table sums", self.log)

    def test_the_refn_form_pairs_too(self):
        lines = block(self.out, 9007)
        i = lines.index("main\t145\t3\t3\t0\t8\t127\t# 3dose2attack")
        self.assertEqual("with\t157\t3\t3\t0\t# 3dose2strength", lines[i + 1])

    def test_equal_rates_without_the_note_stay_two_slots(self):
        lines = block(self.out, 9006)
        self.assertIn("main\t145\t3\t3\t0\t8\t127\t# 3dose2attack", lines)
        self.assertIn("main\t157\t3\t3\t0\t8\t127\t# 3dose2strength", lines)
        self.assertFalse(any(l.startswith("with\t") for l in lines))


class SectionTogetherTest(unittest.TestCase):
    """Vardorvis's shape: ===Supplies=== with ''These supplies are all dropped together.'' directly under the heading
    is one slot. The same line anywhere else (here below the section's table) pairs nothing."""

    @classmethod
    def setUpClass(cls):
        rows = "{{DropsLine|name=Fire rune|quantity=5|rarity=1/5}}\n{{DropsLine|name=Coins|quantity=10|rarity=1/5}}\n"
        note = "''These supplies are all dropped together.''\n"
        under = "{{DropsTableBottom}}\n===Supplies===\n" + note + "{{DropsTableHead}}\n" + rows
        below = "{{DropsTableBottom}}\n===Supplies===\n{{DropsTableHead}}\n" + rows + "{{DropsTableBottom}}\n" + note + "{{DropsTableHead}}"
        cls.out, cls.log = generate({"Section": PAGE % ("Section", 9008, under), "Below": PAGE % ("Below", 9009, below)})

    def test_a_line_under_the_heading_makes_the_section_one_slot(self):
        lines = block(self.out, 9008)
        i = lines.index("main\t554\t5\t5\t0\t1\t5\t# fire_rune")
        self.assertEqual("with\t995\t10\t10\t0\t# coins", lines[i + 1])
        self.assertIn("dropped together with fire_rune (the page's note): a with line", self.log)

    def test_the_line_anywhere_else_pairs_nothing(self):
        lines = block(self.out, 9009)
        self.assertIn("main\t554\t5\t5\t0\t1\t5\t# fire_rune", lines)
        self.assertIn("main\t995\t10\t10\t0\t1\t5\t# coins", lines)
        self.assertFalse(any(l.startswith("with\t") for l in lines))


HAND_BLOCK = [
    "# A hand-built note,",
    "# two lines long.",
    "table\t9010\t# Cyclops / Roof, hand-built",
    "always\t526\t1\t1\t0\t# bones",
    "main\t995\t3\t102\t0\t31\t100\t# coins",
]


class HandBuiltTest(unittest.TestCase):
    """HAND_BUILT pages: no generated table; their blocks (with the comments above) copied from the existing output."""

    PAGES = {
        "Cyclops": PAGE % ("Cyclops", 9010, "{{DropsLine|name=Fire rune|quantity=5|rarity=1/10}}"),
        "Once": PAGE % ("Once", 9003, "{{DropsLine|name=Coins|quantity=5|rarity=1/10}}"),
    }

    def test_the_block_is_kept_as_it_was(self):
        existing = "# header\n\ntable\t9003\t# Once\nalways\t526\t1\t1\t0\t# bones\n\n" + "\n".join(HAND_BLOCK) + "\n"
        out, log = generate(self.PAGES, existing)
        self.assertIn("\n".join(HAND_BLOCK) + "\n", out)
        self.assertEqual(1, out.count("table\t9010"), "the page's own table is not generated as well")
        self.assertNotIn("554", "\n".join(block(out, 9010)), "the Wiki's fire rune line is not in the kept block")
        self.assertIn("hand-built: its block is copied from the existing output", log)
        self.assertIn("main\t995\t5\t5\t0\t1\t10\t# coins", block(out, 9003), "other pages are generated as before")

    def test_no_existing_block_gives_no_table_and_a_log_line(self):
        out, log = generate(self.PAGES)
        self.assertNotIn("table\t9010", out)
        self.assertIn("hand-built page with no block in the existing output: it gets no table", log)


if __name__ == "__main__":
    unittest.main()
