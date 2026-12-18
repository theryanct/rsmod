"""Fixture cases for wiki_drops_to_tsv.py: the `rolls N` directive and the logged Konar-only line.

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


def generate(pages):
    with tempfile.TemporaryDirectory() as d:
        def w(name, data):
            path = os.path.join(d, name)
            with open(path, "w", encoding="utf-8") as f:
                f.write(data)
            return path
        shared = {"Gem drop table": "", "Rare drop table": "", "Drop table": ""}
        pages_json = w("pages.json", json.dumps({**shared, **pages}))
        ids = w("item_ids.json", json.dumps({"Bones": [526], "Coins": [995], "Fire rune": [554]}))
        objs = w("obj.sym", "526\tbones\n995\tcoins\n554\tfire_rune\n")
        npcs = w("npc.sym", "9001\tallrolls\n9002\tmixedrolls\n9003\tonce\n")
        spawns = w("spawns.toml", "npc = 'allrolls'\nnpc = 'mixedrolls'\nnpc = 'once'\n")
        out, log = os.path.join(d, "out.tsv"), os.path.join(d, "log.tsv")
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
    end = next((i for i in range(start + 1, len(lines)) if lines[i].startswith(("table", "shared"))), len(lines))
    return lines[start:end]


class RollsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        two = "{{DropsLine|name=Coins|quantity=5|rarity=1/10|rolls=2}}\n{{DropsLine|name=Fire rune|quantity=5|rarity=1/10|rolls=2}}"
        mixed = "{{DropsLine|name=Coins|quantity=5|rarity=1/10|rolls=2}}\n{{DropsLine|name=Fire rune|quantity=5|rarity=1/10}}"
        one = "{{DropsLine|name=Coins|quantity=5|rarity=1/10}}"
        cls.out, cls.log = generate(
            {
                "Allrolls": PAGE % ("Allrolls", 9001, two),
                "Mixedrolls": PAGE % ("Mixedrolls", 9002, mixed),
                "Once": PAGE % ("Once", 9003, one),
            }
        )

    def test_every_main_line_rolls_twice_gives_a_rolls_directive(self):
        lines = block(self.out, 9001)
        self.assertIn("rolls\t2", lines)
        self.assertEqual(lines[1], "rolls\t2")  # right after the table line

    def test_mixed_rolls_stay_at_one_and_are_logged(self):
        self.assertNotIn("rolls\t2", block(self.out, 9002))
        self.assertIn("main lines disagree on rolls [1, 2]; left at 1", self.log)

    def test_a_single_roll_table_has_no_directive(self):
        self.assertFalse(any(l.startswith("rolls") for l in block(self.out, 9003)))

    def test_konar_only_line_is_logged_as_conditional(self):
        self.assertIn("conditional (Konar task only): not modelled", self.log)


if __name__ == "__main__":
    unittest.main()
