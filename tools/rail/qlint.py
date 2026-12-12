"""Lint a quest's kt against its dialogue: section titles and hook keys. Args: kt dialogue"""
import re
import sys

kt = open(sys.argv[1], encoding="utf-8").read()
lines = open(sys.argv[2], encoding="utf-8").read().splitlines()
seen = set()
texts = set()
for line in lines:
    if not line or line.startswith("#"):
        continue
    p = line.split("\t")
    if len(p) < 3:
        continue
    if p[1] == "section":
        t, c = p[2], 2
        while t in seen:
            t = f"{p[2]} ({c})"
            c += 1
        seen.add(t)
    elif p[1] in ("cond", "box", "option", "action", "select"):
        texts.add(p[2])

STR = r'"((?:[^"\\]|\\.)*)"'
bad = []
for m in re.finditer(r"runQuestSection\(\s*[^,()]+(?:\([^()]*\))?,\s*dialogue,\s*" + STR, kt):
    t = m.group(1).replace('\\"', '"')
    if "$" in t:
        bad.append(("DYNAMIC", t))
    elif t not in seen:
        bad.append(("NO SECTION", t))
for m in re.finditer(r"dialogue\.section\(" + STR + r"\)", kt):
    if m.group(1) not in seen:
        bad.append(("NO SECTION", m.group(1)))
# Section names chosen in when/if branches: any long capitalised literal that is a known prefix.
for m in re.finditer(STR, kt):
    t = m.group(1).replace('\\"', '"')
    if "$" in t or len(t) < 8 or t in seen or t in texts:
        continue
    if re.match(r"^(Talking|Returning|Searching|Opening|Entering|Using|Prodding|Investigat|Inspecting|Attempting|Trying|Climbing|Speaking|Reporting|When |Upon |After |Re-entering|Reading|Throwing|Blowing|Ringing|Taking|Finishing|Completing|Dropping)", t):
        bad.append(("SECTION?", t))
for m in re.finditer(STR + r"\s+to\s*\{", kt):
    t = m.group(1).replace('\\"', '"')
    if t not in texts and t not in seen:
        bad.append(("NO HOOK TEXT", t))
for kind, t in bad:
    print(f"  {kind}: {t}")
