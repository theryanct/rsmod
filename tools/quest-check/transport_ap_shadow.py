"""Fail when a generic loc_transports(_gated).tsv row targets a loc a quest binds with an ap trigger.

The transport binds an op trigger, which takes precedence over the quest's onApLoc* (use from
range), so the engine walks to the loc and says "I can't reach that!" (Underground Pass guide
rope, 2026-11-30). Run: python -I tools/quest-check/transport_ap_shadow.py
"""
import glob, os, re, sys

sym = {}
for line in open('.data/symbols/loc.sym', encoding='utf-8'):
    p = line.rstrip('\n').split('\t')
    if len(p) >= 2:
        sym[p[1]] = p[0]
D = 'content/generic/generic-locs/src/main/resources/org/rsmod/content/generic/locs/transports/'
rows = {}
for T in ('loc_transports.tsv', 'loc_transports_gated.tsv', 'loc_transports_open.tsv'):
    for n, line in enumerate(open(D + T, encoding='utf-8'), 1):
        p = line.split('\t')
        if p and p[0].isdigit():
            rows.setdefault(p[0], []).append(f'{T}:{n}')
bad = []
for f in glob.glob('content/quests/src/main/kotlin/**/*.kt', recursive=True):
    s = open(f, encoding='utf-8').read()
    finds = dict(re.findall(r'val (\w+)\s*=\s*find\("([a-z0-9_]+)"\)', s))
    for m in re.finditer(r'onApLoc[1-5T]?\((?:\w+Locs\.)?(\w+)', s):
        name = finds.get(m.group(1), m.group(1))
        lid = sym.get(name)
        if lid in rows:
            bad.append(f'{os.path.basename(f)}: {name} ({lid}) ap-bound but transport rows {rows[lid]}')
for b in sorted(set(bad)):
    print(b)
sys.exit(1 if bad else 0)
