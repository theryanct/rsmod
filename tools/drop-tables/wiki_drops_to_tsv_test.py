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
        ids = w("item_ids.json", json.dumps({"Bones": [526], "Coins": [995], "Fire rune": [554], "Shark lure": [30900]}))
        objs = w("obj.sym", "526\tbones\n995\tcoins\n554\tfire_rune\n30900\tshark_lure\n")
        npcs = w("npc.sym", "9001\tallrolls\n9002\tmixedrolls\n9003\tonce\n9004\tgemrolls\n9005\tsteps\n9006\tsteprolls\n9007\thandbuilt\n")
        spawns = w(
            "spawns.toml",
            "npc = 'allrolls'\nnpc = 'mixedrolls'\nnpc = 'once'\nnpc = 'gemrolls'\nnpc = 'steps'\nnpc = 'steprolls'\nnpc = 'handbuilt'\n",
        )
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
        # Count steps (#1241): Vorkath's even-only shark lures, Drake's "8;10;12", an even-only note on odd ends.
        even = "|quantitynotes={{Refn|group=d|Only even-numbered quantities are dropped.}}"
        steps = (
            "{{DropsLine|name=Shark lure|quantity=70-110|rarity=1/10" + even + "}}\n"
            "{{DropsLine|name=Coins|quantity=8;10;12|rarity=1/10}}\n"
            "{{DropsLine|name=Fire rune|quantity=5-10|rarity=1/10" + even + "}}"
        )
        steprolls = "{{DropsLine|name=Coins|quantity=8;10;12|rarity=1/10|rolls=2}}\n{{DropsLine|name=Fire rune|quantity=5|rarity=1/10}}"
        cls.out, cls.log = generate(
            {
                "Allrolls": PAGE % ("Allrolls", 9001, two),
                "Mixedrolls": PAGE % ("Mixedrolls", 9002, mixed),
                "Once": PAGE % ("Once", 9003, one),
                "Gemrolls": PAGE % ("Gemrolls", 9004, gem),
                "Steps": PAGE % ("Steps", 9005, steps),
                "Steprolls": PAGE % ("Steprolls", 9006, steprolls),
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

    def test_even_only_note_gives_a_step_2_column(self):
        self.assertIn("main\t30900\t70\t110\t0\t1\t10\t\t2\t# shark_lure", block(self.out, 9005))

    def test_evenly_spaced_counts_give_their_step(self):
        self.assertIn("main\t995\t8\t12\t0\t1\t10\t\t2\t# coins", block(self.out, 9005))

    def test_even_only_note_on_odd_ends_is_a_plain_range_and_logged(self):
        self.assertIn("main\t554\t5\t10\t0\t1\t10\t# fire_rune", block(self.out, 9005))
        self.assertIn("even-only note on 5-10: odd ends, plain range", self.log)

    def test_a_step_follows_the_line_rolls_column(self):
        lines = block(self.out, 9006)
        self.assertIn("main\t995\t8\t12\t0\t1\t10\t2\t2\t# coins", lines)
        self.assertIn("main\t554\t5\t5\t0\t1\t10\t# fire_rune", lines)


HAND_BLOCK = [
    "# A hand-built note,",
    "# two lines long.",
    "table\t9007\t# Cyclops / Roof, hand-built",
    "always\t526\t1\t1\t0\t# bones",
    "main\t995\t3\t102\t0\t31\t100\t# coins",
]


class HandBuiltTest(unittest.TestCase):
    """HAND_BUILT pages: no generated table; their blocks (with the comments above) copied from the existing output."""

    PAGES = {
        "Cyclops": PAGE % ("Cyclops", 9007, "{{DropsLine|name=Fire rune|quantity=5|rarity=1/10}}"),
        "Once": PAGE % ("Once", 9003, "{{DropsLine|name=Coins|quantity=5|rarity=1/10}}"),
    }

    def test_the_block_is_kept_as_it_was(self):
        existing = "# header\n\ntable\t9003\t# Once\nalways\t526\t1\t1\t0\t# bones\n\n" + "\n".join(HAND_BLOCK) + "\n"
        out, log = generate(self.PAGES, existing)
        self.assertIn("\n".join(HAND_BLOCK) + "\n", out)
        self.assertEqual(1, out.count("table\t9007"), "the page's own table is not generated as well")
        self.assertNotIn("554", "\n".join(block(out, 9007)), "the Wiki's fire rune line is not in the kept block")
        self.assertIn("hand-built: its block is copied from the existing output", log)
        self.assertIn("main\t995\t5\t5\t0\t1\t10\t# coins", block(out, 9003), "other pages are generated as before")

    def test_no_existing_block_gives_no_table_and_a_log_line(self):
        out, log = generate(self.PAGES)
        self.assertNotIn("table\t9007", out)
        self.assertIn("hand-built page with no block in the existing output: it gets no table", log)


if __name__ == "__main__":
    unittest.main()
