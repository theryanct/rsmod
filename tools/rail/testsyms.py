"""Checks quoted sym names in playthrough tests (give/talk/locOp/...) exist in .data/symbols.
Usage (from a worktree root): python -I testsyms.py <Test.kt>..."""
import re, sys
syms = {}
for k in ["obj", "npc", "loc", "varbit", "varp"]:
    syms[k] = {l.split("\t")[1].strip() for l in open(f".data/symbols/{k}.sym", encoding="utf-8") if "\t" in l}
kinds = {"give": "obj", "expectCarrying": "obj", "wear": "obj", "talk": "npc", "locOp": "loc", "placeLoc": "loc",
         "useOnLoc": "obj", "setVarbit": "varbit", "expectVarbit": "varbit", "heldOp": "obj", "useOnHeld": "obj"}
bad = 0
for path in sys.argv[1:]:
    s = open(path, encoding="utf-8").read()
    for fn, k in kinds.items():
        for m in re.finditer(r"\b" + fn + r'\(\s*"([^"$]+)"', s):
            if m[1] not in syms[k]:
                print(f"MISSING {path}: {fn} {k} {m[1]}"); bad += 1
    for m in re.finditer(r'useOn(?:Loc|Held)\(\s*"[^"]+",\s*"([^"$]+)"', s):
        if m[1] not in syms["loc"] and m[1] not in syms["obj"]:
            print(f"MISSING {path}: use target {m[1]}"); bad += 1
print(f"testsyms: {bad} missing")
sys.exit(1 if bad else 0)
