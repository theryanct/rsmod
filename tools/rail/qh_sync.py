"""Per-quest Quest Helper sync table for one owner's quests (prep for the semantic cut-over).

Usage: python -I qh_sync.py <rsmod checkout> <quest-helper checkout> <out.md> <owner>
<owner> is a value from the owner column of tools/quest-check/quest_owners.tsv.
Reads both trees read-only.
"""
import glob
import os
import re
import sys

if len(sys.argv) < 5:
    sys.exit(__doc__)
ROOT, QH, OUT = (os.path.expanduser(a) for a in sys.argv[1:4])
OWNER = sys.argv[4]
QUESTS = os.path.join(ROOT, 'content/quests/src/main/kotlin/org/rsmod/content/quests')
JOURNALS = os.path.join(ROOT, 'content/quests/src/main/resources/org/rsmod/content/quests/framework/journals')
QHQ = os.path.join(QH, 'src/main/java/com/questhelper/helpers')


def norm(s):
    s = s.lower().replace('(minigame)', '').replace('miniquest', '')
    s = re.sub(r'^the', '', re.sub(r'[^a-z0-9]', '', s))
    return s


def owned():
    out = []
    for line in open(os.path.join(ROOT, 'tools/quest-check/quest_owners.tsv'), encoding='utf-8'):
        if line.startswith('#') or '\t' not in line:
            continue
        name, owner = line.rstrip('\n').split('\t')[:2]
        if owner.strip() == OWNER:
            out.append(name)
    return out


def best(key, cands):
    exact = [c for c in cands if norm(c) == key]
    if exact:
        return exact[0]
    pre = [c for c in cands if norm(c).startswith(key[:10]) or key.startswith(norm(c)[:10])]
    return min(pre, key=lambda c: abs(len(norm(c)) - len(key))) if pre else None


OUR_DIRS = [d for d in os.listdir(QUESTS) if os.path.isdir(os.path.join(QUESTS, d)) and d != 'framework']
QH_DIRS = {}
for kind in ('quests', 'miniquests', 'mischelpers'):
    p = os.path.join(QHQ, kind)
    if os.path.isdir(p):
        for d in os.listdir(p):
            QH_DIRS[d] = os.path.join(p, d)
JOURNAL_FILES = [f[:-8] for f in os.listdir(JOURNALS) if f.endswith('.journal')]


def strip_tags(s):
    return re.sub(r'<[^>]+>', '', s).strip()


def qh_steps(d):
    src = '\n'.join(open(f, encoding='utf-8', errors='replace').read() for f in glob.glob(os.path.join(d, '*.java')))
    defs = {}
    for m in re.finditer(r'(\w+)\s*=\s*new\s+(\w*Step)\s*\(\s*this\s*,(.*?)\);', src, re.S):
        name, kind, body = m.group(1), m.group(2), m.group(3)
        wp = re.search(r'new WorldPoint\((\d+),\s*(\d+),\s*(\d+)\)', body)
        target = re.match(r'\s*((?:NpcID|ObjectID|ItemID)\.\w+)', body)
        text = re.search(r'"((?:[^"\\]|\\.)*)"', body)
        if kind == 'ConditionalStep':
            first = re.match(r'\s*(\w+)', body)
            defs[name] = ('cond', first.group(1) if first else None, None, None)
        else:
            defs[name] = (kind, target.group(1) if target else '', wp.groups() if wp else None, text.group(1) if text else '')
    puts = [(int(m.group(1)), m.group(2)) for m in re.finditer(r'steps\.put\(\s*(\d+)\s*,\s*(?:new \w*Step\(this,\s*)?(\w+)', src)]
    wps = {tuple(int(v) for v in m.groups()) for m in re.finditer(r'new WorldPoint\((\d+),\s*(\d+),\s*(\d+)\)', src)}

    def resolve(n, depth=0):
        d = defs.get(n)
        if d is None or depth > 5:
            return ('?', '', None, n)
        if d[0] == 'cond':
            return resolve(d[1], depth + 1)
        return d

    return [(v, n, resolve(n)) for v, n in puts], wps


def ours(path):
    src = '\n'.join(open(f, encoding='utf-8', errors='replace').read() for f in glob.glob(os.path.join(path, '*.kt')))
    consts = {}
    for m in re.finditer(r'const val ([A-Z_0-9]+)(?::\s*Int)?\s*=\s*(\d+)\b', src):
        consts.setdefault(m.group(1), int(m.group(2)))
    CALL = r'(?:\bset\w*(?:Stage|State)\(|\badvance(?:To)?\(|\bstage\s*=\s*)(?:[^,()\n]+,\s*)?'
    used = set(re.findall(CALL + r'([A-Z][A-Z_0-9]+)\b', src))
    vals = {}
    for u in used:
        if u in consts:
            vals.setdefault(consts[u], []).append(u)
    for x in re.findall(CALL + r'(\d+)\b', src):
        vals.setdefault(int(x), []).append('(literal)')
    coords = set()
    for m in re.finditer(r'CoordGrid\((\d{3,5}),\s*(\d{3,5})(?:,\s*(\d))?\)', src):
        coords.add((int(m.group(1)), int(m.group(2)), int(m.group(3) or 0)))
    for m in re.finditer(r'CoordGrid\((\d),\s*(\d+),\s*(\d+),\s*(\d+),\s*(\d+)\)', src):
        lv, mx, mz, lx, lz = (int(v) for v in m.groups())
        coords.add((mx * 64 + lx, mz * 64 + lz, lv))
    migr = 'QuestStateMigrations' in src
    return vals, coords, migr


def journal(name):
    path = os.path.join(JOURNALS, name + '.journal')
    steps = []
    cur = None
    for raw in open(path, encoding='utf-8'):
        p = raw.rstrip('\n').split('\t')
        if p[0] == 'step':
            cur = [p[1], p[2], p[3] if len(p) > 3 else '', '']
            steps.append(cur)
        elif p[0] == 'line' and cur is not None and len(p) > 1 and p[1].strip() and not p[1].startswith('<str>'):
            cur[3] = strip_tags(p[1])
    return steps


def main():
    migr_src = open(os.path.join(QUESTS, 'framework/QuestStateMigrations.kt'), encoding='utf-8', errors='replace').read()
    out = [f'# Quest Helper sync prep: {OWNER}-owned quests',
           '',
           'Generated by qh_sync.py (read-only over the rsmod and Quest Helper checkouts). Per quest: our',
           'progress values (setState) beside Quest Helper steps.put keys with the step\'s target, WorldPoint',
           'and text, our journal snapshots, and auto flags. MEANING column = manual review (`?` = not yet).',
           '']
    summary = []
    for name in owned():
        key = norm(name)
        if 'Mage Training Arena' in name:
            continue  # a minigame, not a quest: no progress values
        alias = {'fairytaleiicureaqueen': ('fairytale2', 'fairytaleii'), 'birdsandthewasps': ('birdsandwasps', 'thebirdsandthewasps'), 'aruffsituation': ('ruffsituation', 'aruffsituation'), 'creatureoffenkenstrain': ('fenkenstrain', 'creatureoffenkenstrain')}
        od, qd = alias.get(key, (best(key, OUR_DIRS), best(key, list(QH_DIRS))))
        jn = best(key, [j.replace('quest_', '').replace('miniquest_', '') for j in JOURNAL_FILES])
        jf = next((j for j in JOURNAL_FILES if j.endswith(jn)), None) if jn else None
        out.append(f'## {name}')
        out.append(f'ours: `{od}` | QH: `{qd}` | journal: `{jf}`')
        flags = []
        if not od:
            flags.append('no quest dir found')
            out += ['FLAGS: ' + '; '.join(flags), '']
            summary.append((name, flags))
            continue
        vals, coords, _ = ours(os.path.join(QUESTS, od))
        steps, wps = qh_steps(QH_DIRS[qd]) if qd else ([], set())
        qkeys = sorted({v for v, _, _ in steps})
        if not qd:
            flags.append('no Quest Helper helper (unchecked)')
        else:
            own = sorted(v for v in vals if qkeys and v <= max(qkeys) and v not in qkeys)
            missing = [v for v in qkeys if v not in vals and v != 0]
            if own:
                flags.append(f'OWN NUMBERS {own}')
            if missing:
                flags.append(f'QH values we never set {missing}')
        if od and re.search(r'\b' + re.escape(od) + r'\b', migr_src, re.I) is None and any('OWN' in f for f in flags):
            flags.append('no QuestStateMigrations entry')
        # coords: ours within 40 tiles of a QH WorldPoint but more than 2 off it (watchtower class)
        off = []
        for c in sorted(coords):
            near = [w for w in wps if w[2] == c[2] and max(abs(w[0] - c[0]), abs(w[1] - c[1])) <= 40]
            if not near:
                continue
            w = min(near, key=lambda w: max(abs(w[0] - c[0]), abs(w[1] - c[1])))
            dist = max(abs(w[0] - c[0]), abs(w[1] - c[1]))
            if dist > 2:
                off.append(f'{c[0]},{c[1]},{c[2]} (nearest QH {w[0]},{w[1]},{w[2]}: {dist} off)')
        if off:
            flags.append(f'{len(off)} coords >2 off nearest QH point')
        js = journal(jf) if jf else []
        pinned = {s[1]: s for s in js if s[1] != '-'}
        out.append('')
        out.append('| value | ours (const) | QH step | QH target | QH WorldPoint | QH text | journal (pinned) | MEANING |')
        out.append('|---|---|---|---|---|---|---|---|')
        allv = sorted(set(vals) | set(qkeys))
        byv = {}
        for v, n, d in steps:
            byv.setdefault(v, (n, d))
        for v in allv:
            n, d = byv.get(v, ('', ('', '', None, '')))
            wp = ','.join(d[2]) if d[2] else ''
            text = (d[3] or '').replace('|', '/')[:90]
            j = pinned.get(str(v))
            jt = (j[2] + ': ' + j[3])[:70].replace('|', '/') if j else ''
            o = ', '.join(sorted(set(vals.get(v, []))))
            out.append(f'| {v} | {o} | {n} | {d[1]} | {wp} | {text} | {jt} | ? |')
        if js and not pinned:
            out.append('')
            out.append(f'journal: {len(js)} snapshots, none pinned (spread evenly over our states) -> pin each to its QH value.')
        if off:
            out.append('')
            out.append('coords to check: ' + '; '.join(off[:12]) + (' ...' if len(off) > 12 else ''))
        out.append('')
        out.append('FLAGS: ' + ('; '.join(flags) if flags else 'none (value set matches)'))
        out.append('')
        summary.append((name, flags))
    head = ['## Summary', '', '| quest | flags |', '|---|---|']
    for n, f in summary:
        head.append(f'| {n} | {"; ".join(f) if f else "ok"} |')
    out[6:6] = head + ['']
    open(OUT, 'w', encoding='utf-8', newline='\n').write('\n'.join(out) + '\n')
    print(f'{len(summary)} quests -> {OUT}')


main()
