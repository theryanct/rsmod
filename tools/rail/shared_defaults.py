"""List QuestTalk.default bindings in a quest package on npcs other quests also register on.

Such a default is only reached when no quest wants the npc, so that quest's start can be hidden
behind another quest's in-progress conversation (Priest in Peril vs Shield of Arrav, King Roald).
"""
import glob, os, re

files = glob.glob('content/**/src/main/kotlin/**/*.kt', recursive=True)
reg, dfl, names = {}, [], {}
for f in files:
    s = open(f, encoding='utf-8').read()
    for v, n in re.findall(r'val (\w+)\s*=\s*find\("([a-z0-9_]+)"\)', s):
        names.setdefault(v, set()).add(n)
    for m in re.finditer(r'register\(\s*npcTypes,\s*([\w.]+),\s*(\w+)', s):
        reg.setdefault(m.group(1).split('.')[-1], set()).add((m.group(2), os.path.basename(f)))
    for m in re.finditer(r'default\(\s*npcTypes,\s*([\w.]+)\s*\)', s):
        dfl.append((m.group(1).split('.')[-1], f.replace(os.sep, '/')))
byname = {}
for v, qs in reg.items():
    for n in names.get(v, {v}):
        byname.setdefault(n, set()).update(qs)
for v, f in sorted(dfl):
    if '/quests/' not in f or '/framework/' in f:
        continue
    for n in sorted(names.get(v, {v})):
        if n in byname:
            others = sorted(q for q, src in byname[n] if src != os.path.basename(f))
            if others:
                print(f'{n}\tdefault in {os.path.basename(f)}\tregistered by {others}')
