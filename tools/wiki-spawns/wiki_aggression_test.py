"""wiki_aggression.py's style_of on raw Infobox Monster `attack style` fields (no network).

Run: python -I tools/wiki-spawns/wiki_aggression_test.py
"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import wiki_aggression as W  # noqa: E402


class StyleOfTest(unittest.TestCase):
    def test_a_typed_melee_beside_its_plain_style_hunts_at_range(self):
        # Wiki Drake.
        self.assertEqual("ranged", W.style_of("[[Ranged]], [[Ranged melee]], [[Dragonfire]]"))

    def test_a_typed_melee_alone_hunts_as_melee(self):
        # Wiki Dust devil, Bloodveld.
        self.assertEqual("melee", W.style_of("[[Ranged melee]]"))
        self.assertEqual("melee", W.style_of("[[Magical melee]]"))

    def test_plain_styles_as_before(self):
        self.assertEqual("ranged", W.style_of("[[Magic]]"))
        self.assertEqual("melee", W.style_of("[[Magic]], [[Melee]]"))
        self.assertEqual("melee", W.style_of("[[Crush]]"))
        self.assertEqual("melee", W.style_of(""))


if __name__ == "__main__":
    unittest.main()
