"""How food_to_tsv.py reads the Wiki "Food/All food" table's heal cell (#1543).

A cell is one number ("20"), bites ("6 x 2": 6 a bite, 2 bites), or something no one number can hold: a range
("8 – 12"), a share of the Hitpoints level ("3 + 7%"), a formula ("3 - 22"). Those keep their first number (the lowest
heal) and are marked `rule`: the game's FoodRules gives their real heal, and every `rule` obj must have one there.
"""
import re

# The obj names that are never food rows (placeholders, notes, minigame copies). `trail_sweets` (purple sweets) is food,
# though `trail_` marks clue-trail items otherwise.
BAD = re.compile(r"placeholder|cert_|_cert|dummy|fake|league|deadman|br_|trail_(?!sweets$)|tut|^keg_|^brutal_")

# Bites: "6 × 2" (the multiplication sign; one row writes the letter x).
_BITES = re.compile("^(\\d+)\\s*[x\u00d7]\\s*(\\d+)\\s*$")
_ONE = re.compile(r"^(\d+)\s*$")
_FIRST = re.compile(r"^(\d+)")


def heal_cell(cell):
    """(heal a bite, bites, rule) for a heal cell, or None when it starts with no number."""
    cell = re.sub(r"data-sort-value=[^|]*\|", "", cell).strip()
    m = _BITES.match(cell)
    if m:
        return int(m.group(1)), int(m.group(2)), False
    m = _ONE.match(cell)
    if m:
        return int(m.group(1)), 1, False
    m = _FIRST.match(cell)
    if m:
        return int(m.group(1)), 1, True
    return None
