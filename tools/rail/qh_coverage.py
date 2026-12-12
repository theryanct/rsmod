"""Playthrough coverage from a CI run's QH-TRACE lines (JUnit XML dir), per quest dir and owner.

Usage: python -I qh_coverage.py <rsmod checkout> <junit xml dir> [--out-prefix PATH]
Writes <prefix>-hooked.tsv (JournalStages quests: QH values traced / never traced although we write them /
QH values we never write). Prints the X/N hooked count. Trace quest names are matched to quest dirs by
each QuestDef's display name (no fuzzy matching: "The Birds and the Wasps" -> birdsandwasps).
"""
import importlib.util
import os
import re
import sys

args = [a for a in sys.argv[1:] if not a.startswith('--')]
if len(args) < 2:
    sys.exit(__doc__)
ROOT, TRACE = os.path.abspath(os.path.expanduser(args[0])), os.path.expanduser(args[1])
PREFIX = sys.argv[sys.argv.index('--out-prefix') + 1] if '--out-prefix' in sys.argv else os.path.join(ROOT, os.environ.get('OUT_DIR', '.data/rail'), 'qh-coverage')
os.makedirs(os.path.dirname(os.path.abspath(PREFIX)), exist_ok=True)
sys.argv = ['qh_semantic']
os.chdir(ROOT)
spec = importlib.util.spec_from_file_location('qs', os.path.join(ROOT, 'tools/quest-check/qh_semantic.py'))
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)


def key(name):
    return re.sub(r'[^a-z0-9]', '', name.lower())


ours = [d for d in sorted(os.listdir(m.QUESTS)) if os.path.isdir(os.path.join(m.QUESTS, d)) and d != 'framework']
defs = {d: m.quest_defs(os.path.join(m.QUESTS, d)) for d in ours}
by_name = {}
for d, qs in defs.items():
    for name, var, comp, row in qs:
        by_name[key(name)] = (d, comp)
trace, unknown = {}, set()
for rec in m.read_traces(TRACE):
    quest, b, a, kind = rec[0], rec[1], rec[2], rec[3]  # newer traces add a before-tile field
    if '@' in quest:
        continue  # split-var lines (Quest@var) track QH's helper var, not the QuestDef var

    hit = by_name.get(key(quest))
    if not hit:
        unknown.add(quest)
        continue
    if b.strip().isdigit() and a.strip().isdigit():
        trace.setdefault(hit[0], []).append((int(b), int(a), kind))
owners = m.load_owners(ours)

# Full-runner gaps: use tools/ci/full_runner.py (the DoD rule: one unbroken chain 0 -> complete in ONE test
# class); this script's old looser count (any test starts, any test finishes) under-reported.

qh = m.load_steps()
refs = m.load_refs(m.QUESTS)
full, hooked = 0, 0
with open(PREFIX + '-hooked.tsv', 'w', encoding='utf-8', newline='\n') as out:
    out.write('quest\towner\ttraced\tRUNNER_GAP(we write, never traced)\tSKIPPED(QH value we never write)\n')
    for d in ours:
        if not m.journal_hooked(d):
            continue
        qd = m.qd_for(d, qh)
        ent = qh.get(qd) if qd else None
        if not ent or not ent[0]:
            continue
        hooked += 1
        q = m.OurQuest(os.path.join(m.QUESTS, d), refs)
        alls = '\n'.join(q.srcs.values())
        static = {q.val(t) for t in q.write_re.findall(alls)} - {None}
        keys = sorted(k for k in ent[0] if k > 0)
        got = {a for b, a, k in trace.get(d, [])} | {b for b, a, k in trace.get(d, []) if k != 'ForceState'}
        # Stored values = what the runtime trace saw (wrapper writes, real() translations) plus the static
        # writes; a translated quest's constants are logical stages, not stored values, so they don't count.
        translated = re.search(r'\bfun\s+(?:\w+\.)?real\s*\(', alls) is not None
        written = got | (set() if translated else static)
        gap = 'n/a (real())' if translated else [k for k in keys if k in static and k not in got]
        skip = [k for k in keys if k not in written]
        if not skip and (translated or not gap):
            full += 1
        out.write(f'{d}\t{owners.get(d, "?")}\t{len([k for k in keys if k in got])}/{len(keys)}\t{gap}\t{skip}\n')
print(f'hooked journals with every QH value traced: {full}/{hooked} -> {PREFIX}-hooked.tsv')
if unknown:
    print('trace quests with no QuestDef name match:', sorted(unknown)[:10])
