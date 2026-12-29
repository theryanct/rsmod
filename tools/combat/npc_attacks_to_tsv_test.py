"""npc_attacks_to_tsv.py's style rule (no network: the fetch only runs from main).

Run: python -I tools/combat/npc_attacks_to_tsv_test.py
"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import npc_attacks_to_tsv as G  # noqa: E402


class StyleTest(unittest.TestCase):
    def test_a_typed_melee_beside_its_plain_style_is_left_out(self):
        # Wiki Drake, Guardian Drake.
        self.assertEqual("ranged", G.style_of(["Ranged", "Ranged melee", "Dragonfire"]))
        self.assertEqual("ranged", G.style_of(["Ranged melee", "Ranged"]))
        self.assertEqual("magic", G.style_of(["Magic", "Magical melee"]))

    def test_a_typed_melee_alone_is_still_melee(self):
        # Wiki Dust devil, Bloodveld.
        self.assertIsNone(G.style_of(["Ranged melee"]))
        self.assertIsNone(G.style_of(["Magical melee"]))

    def test_a_plain_melee_beside_a_style_is_melee(self):
        # Wiki Basilisk Sentinel: "Magic", "Melee" are two styles.
        self.assertIsNone(G.style_of(["Magic", "Melee"]))
        self.assertIsNone(G.style_of(["Crush", "Ranged"]))

    def test_a_typed_melee_of_the_other_type_stays(self):
        # Wiki Kree'arra: no plain Magic, so "Magical melee" is kept and he stays melee.
        self.assertIsNone(G.style_of(["Ranged", "Ranged magic", "Magical melee"]))

    def test_plain_styles_as_before(self):
        self.assertEqual("ranged", G.style_of(["Ranged"]))
        self.assertEqual("magic", G.style_of(["Magic"]))
        self.assertEqual("skip", G.style_of(["Ranged", "Magic"]))
        self.assertIsNone(G.style_of([]))


if __name__ == "__main__":
    unittest.main()
