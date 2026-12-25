"""Regression check: gathering products go through invAddGathered (the "Noted gathering" toggle).

Ryan, 2026-11-28: essence-mine essence came out unnoted with the toggle on. Each entry below is a
gathering function that must call invAddGathered, and must not add its product with a raw invAdd.
Run: python tools/skills/test_noted_gathering.py (from the repo root).
"""
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SK = os.path.join(ROOT, "content", "skills")

# (file under content/skills, function name, product expression that must not be added raw)
CHECKS = [
    ("runecraft/src/main/kotlin/org/rsmod/content/skills/runecraft/Runecraft.kt", "mineEssence", "essence"),
    ("mining/src/main/kotlin/org/rsmod/content/skills/mining/scripts/Motherlode.kt", None, "inv, type)"),
    ("farming/src/main/kotlin/org/rsmod/content/skills/farming/Farming.kt", None, "FarmingObjs.weeds"),
    ("farming/src/main/kotlin/org/rsmod/content/skills/farming/Farming.kt", None, "FarmingObjs.willow_branch"),
    ("hunter/src/main/kotlin/org/rsmod/content/skills/hunter/Birdhouses.kt", None, "inv, nest)"),
    ("hunter/src/main/kotlin/org/rsmod/content/skills/hunter/Implings.kt", None, "ImplingObjs.jars["),
    ("fishing/src/main/kotlin/org/rsmod/content/skills/fishing/scripts/BarbarianGutting.kt", None, "inv, eggs)"),
]


def body(text, fn):
    m = re.search(r"fun ProtectedAccess\." + fn + r"\(", text)
    if not m:
        return None
    depth, i = 0, text.index("{", m.end())
    for j in range(i, len(text)):
        depth += {"{": 1, "}": -1}.get(text[j], 0)
        if depth == 0:
            return text[i : j + 1]
    return None


# invAddGatheredOrDrop (api/player/.../NotedGathering.kt) adds through invAddGathered, then drops what doesn't fit.
GATHERED = re.compile(r"\binvAddGathered(?:OrDrop)?\(")


def gathered(scope):
    return GATHERED.search(scope) is not None


# The reader itself: both calls count, a raw invAdd or a name that only looks alike does not.
assert gathered("invAddGathered(ore)") and gathered("invAddGatheredOrDrop(objTypes, objRepo, nest)")
assert not gathered("invAdd(inv, nest)") and not gathered("invAddGatheredLater(nest)")

failed = 0
for rel, fn, product in CHECKS:
    text = open(os.path.join(SK, rel), encoding="utf-8").read()
    scope = body(text, fn) if fn else text
    if scope is None:
        print(f"FAIL {rel}: function {fn} not found")
        failed += 1
        continue
    raw = [l.strip() for l in scope.splitlines() if "invAdd(" in l and product in l]
    if raw or not gathered(scope):
        print(f"FAIL {rel}{'::' + fn if fn else ''}: raw invAdd of {product!r}: {raw}")
        failed += 1
print(f"noted gathering: {len(CHECKS) - failed}/{len(CHECKS)} ok")
sys.exit(1 if failed else 0)
