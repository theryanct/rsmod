"""Real OSRS quest values rule (Ryan 2026-11-29): a quest's progress uses the values the cache and
Quest Helper use, never our own numbers.

For each quest dir under content/quests/.../quests/, the values its code writes (setState(X) /
setQuestState(.., X), resolving `const val`) that are at or below Quest Helper's last step and
aren't one of Quest Helper's values (qh_state_values.tsv) are "own numbers". A quest with own
numbers must be in real_state_values_baseline.tsv (the migration backlog: it only shrinks);
anything else fails. Quests with no Quest Helper match are listed as UNCHECKED (not a failure).

Usage (repo root): python -I tools/quest-check/real_state_values.py
       python -I tools/quest-check/real_state_values.py --regen <quest-helper checkout>
"""
import glob
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
QUESTS = 'content/quests/src/main/kotlin/org/rsmod/content/quests'
TABLE = os.path.join(HERE, 'qh_state_values.tsv')
BASELINE = os.path.join(HERE, 'real_state_values_baseline.tsv')
HEADER = [
    '# Real OSRS quest progress values per quest: the steps.put(N, ...) keys of RuneLite Quest Helper',
    '# (https://github.com/Zoinkwiz/quest-helper, BSD-2-Clause, Copyright (c) Zoinkwiz and contributors).',
    '# Regenerate: python -I tools/quest-check/real_state_values.py --regen ~/code/quest-helper',
    '# helper_dir\tvalues',
]


def norm(s):
    return re.sub(r'[^a-z0-9]', '', s.lower())


def regen(root):
    base = os.path.join(root, 'src/main/java/com/questhelper/helpers/quests')
    rows = []
    for d in sorted(os.listdir(base)):
        keys = set()
        for f in glob.glob(os.path.join(base, d, '*.java')):
            text = open(f, encoding='utf-8', errors='replace').read()
            keys |= {int(x) for x in re.findall(r'steps\.put\(\s*(\d+)', text)}
        if keys:
            rows.append(f"{d}\t{','.join(map(str, sorted(keys)))}")
    open(TABLE, 'w', encoding='utf-8', newline='\n').write('\n'.join(HEADER + rows) + '\n')
    print(f'real_state_values: wrote {len(rows)} quests')


def load_table():
    qh = {}
    for line in open(TABLE, encoding='utf-8'):
        if line.startswith('#') or not line.strip():
            continue
        d, vals = line.rstrip('\n').split('\t')
        qh[norm(d)] = {int(v) for v in vals.split(',')}
    return qh


def ours(path):
    src = '\n'.join(open(f, encoding='utf-8', errors='replace').read() for f in glob.glob(os.path.join(path, '*.kt')))
    consts = {m.group(1): int(m.group(2)) for m in re.finditer(r'const val ([A-Z_0-9]+) = (\d+)\b', src)}
    used = set(re.findall(r'set(?:Quest)?State\((?:[^,()]+,\s*)?([A-Z_0-9]+)\)', src))
    vals = {consts[u] for u in used if u in consts}
    vals |= {int(x) for x in re.findall(r'set(?:Quest)?State\((?:[^,()]+,\s*)?(\d+)\)', src)}
    return vals


def translated_stages(path):
    src = '\n'.join(open(f, encoding='utf-8', errors='replace').read() for f in glob.glob(os.path.join(path, '*.kt')))
    return re.search(r'fun real\(stage: Int\): Int', src) is not None


def main():
    if len(sys.argv) > 2 and sys.argv[1] == '--regen':
        regen(os.path.expanduser(sys.argv[2]))
        return 0
    qh = load_table()
    base = {}
    if os.path.exists(BASELINE):
        for line in open(BASELINE, encoding='utf-8'):
            if line.startswith('#') or not line.strip():
                continue
            p = line.rstrip('\n').split('\t')
            base[p[0]] = p[1] if len(p) > 1 else ''
    new, fixed, unchecked, translated = [], [], [], []
    seen = set()
    for d in sorted(os.listdir(QUESTS)):
        path = os.path.join(QUESTS, d)
        if not os.path.isdir(path) or d == 'framework':
            continue
        vals = ours(path)
        if not vals:
            continue
        if translated_stages(path):
            # QH sync: the quest keeps its own stage names and stores Quest Helper's value via
            # real() (the exact stage in a server varp), so its consts aren't stored values.
            translated.append(d)
            continue
        k = norm(d)
        cand = [q for q in qh if q == k or q.startswith(k) or k.startswith(q)]
        if not cand:
            unchecked.append(d)
            continue
        keys = qh[cand[0]]
        own = sorted(v for v in vals if v <= max(keys) and v not in keys)
        if own:
            seen.add(d)
            if d not in base:
                new.append(f'{d}\town values {own} (Quest Helper: {sorted(keys)})')
        elif d in base:
            fixed.append(d)
    stale = sorted(set(base) - seen - set(fixed))
    print(f'real_state_values: {len(seen)} quests on own numbers ({len(base)} baselined), '
          f'{len(unchecked)} unchecked (no Quest Helper match)')
    for d in fixed + stale:
        print(f'  FIXED (remove from real_state_values_baseline.tsv): {d}')
    for row in new:
        print(f'  NEW: {row}')
    if translated:
        print('  TRANSLATED (stored via real()): ' + ' '.join(translated))
    if unchecked:
        print('  UNCHECKED: ' + ' '.join(unchecked))
    return 1 if new else 0


if __name__ == '__main__':
    sys.exit(main())
