"""Whole-step check (report-only; every line is a question, not a bug): does a progress number sit one Quest
Helper step early or late?

qh_semantic.py's MEANING compares WHO a step talks to or clicks. One npc often has steps at neighbouring
numbers, so a number one step off passes (Recipe for Disaster's Pirate Pete, rsmod-backlog#1264: Murphy at 30
wants the fishbowl, at 40 he takes you diving; our 30 was the dive). This compares the rest of the step.

For each progress write in our quest code, guarded by number v, its trigger's target is looked up among Quest
Helper's steps at v (qh_steps.tsv). Of the steps there with the same target, compare what both sides state:
  ITEM    the items our guarded branch takes or checks, against the step's required items;
  ACTION  talk or kill;
  PLACE   tiles our branch names (teleport destinations left out), against the step's points.
A finding needs a better fit elsewhere: nothing fits at v, and the same target's step at the next or previous
Quest Helper number does. Without such a neighbour it says nothing (Quest Helper's item lists are incomplete).
  GROUP   several quests in one dir, each on its own var: a number that the part's own helper doesn't have.
          Parts are compared with their own group (`dir@var` rows), never with the merged table.
  TARGET  such a part again: who or what, as qh_semantic does for single quests, with the neighbour rule.

Not seen: a range guard wrong only between its first and last number, or wrong at its first; writes whose guard or target can't be read; numbers where target, items, action and place are equal
on both sides of the step; item lists Quest Helper leaves out. A clean result is not proof.

Usage (from the repo root): python -I tools/quest-check/qh_whole_step.py [--quest DIR ...] [--out TSV]
                            [--steps TSV] [--strict]
  --strict: exit 1 on any finding. Last line: QH-WHOLE-STEP quests=<n> writes=<n> findings=<n> ...
"""
import argparse
import collections
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import qh_semantic as qs  # noqa: E402

PLACE_NEAR, PLACE_FAR = 8, 20
SHORT = 6  # Quest Helper numbers in a range guard whose last one is compared too; a longer one is a whole quest phase
KILL = re.compile(r'\b(kill|defeat|fight|slay)\b', re.I)
WARNING = re.compile(r'\b(be|get|come)?\s*(prepared?|ready)\s+(to|for)\s+(a\s+)?fight\b', re.I)  # not the step itself
TALK = re.compile(r'^\W*(talk|speak|ask|return|tell|go talk|go back|bring|give|show|deliver|report)\b', re.I)
GIVES = re.compile(r'\b(invAdd|invAddOrDrop|give\w*|reward\w*|addOrDrop|objRepo\.add)\s*\(')


def match_open(src, start, pos):
    """Offsets of the braces still open at pos, outermost first (strings skipped)."""
    stack, j = [], start
    while j < pos:
        ch = src[j]
        if ch == '"':
            j += 1
            while j < pos and src[j] != '"':
                j += 2 if src[j] == '\\' else 1
        elif ch == '{':
            stack.append(j)
        elif ch == '}' and stack:
            stack.pop()
        j += 1
    return stack


def arms(src, b, e):
    """The arms of the `when` block src[b..e]: [(condition text, body start, body end)]."""
    heads, depth, j, line = [], 0, b + 1, b + 1
    while j < e:
        ch = src[j]
        if ch == '"':
            j += 1
            while j < e and src[j] != '"':
                j += 2 if src[j] == '\\' else 1
        elif ch in '({[':
            depth += 1
        elif ch in ')}]':
            depth -= 1
        elif ch == '\n' and depth == 0 and not re.search(r'(&&|\|\||,)\s*$', src[line:j]):
            line = j + 1
        elif ch == '-' and depth == 0 and src[j:j + 2] == '->':
            heads.append((line, j))
            line = j + 2
        j += 1
    return [(src[a:b2], b2 + 2, heads[i + 1][0] if i + 1 < len(heads) else e) for i, (a, b2) in enumerate(heads)]


BELOW = re.compile(qs.STATE_VAR + r'\s*(<=?)\s*([A-Z][A-Z_0-9]*|\d+)\b')


def guard_in(q, text):
    """qh_semantic's guard (`==`, `in A..B`), or `state < X` / `state <= X` as the numbers up to it."""
    vals = qs.guard_in(q, text)
    m = None if vals or '||' in text else BELOW.search(text)
    top = q.val(m.group(2)) if m else None
    return vals if top is None else list(range(0, top + (m.group(1) == '<='))) or None


def guard_region(q, src, start, end, pos):
    """(values, region start, region end) of the innermost state guard around pos, or None."""
    line = src.rfind('\n', start, pos) + 1
    seg = src[max(line, start):pos]
    same = guard_in(q, seg)
    for b in reversed(match_open(src, start, pos)):
        e = qs.match_close(src, b, '{', '}')
        head = src[src.rfind('\n', 0, b) + 1:b]
        if re.search(r'\bwhen\s*(\([^\n]*\))?\s*$', head):
            on_state = re.search(r'when\s*\(\s*' + qs.STATE_VAR + r'\s*\)\s*$', head)
            for cond, s, t in arms(src, b, e):
                if s <= pos < t:
                    vals = guard_in(q, cond)
                    if not vals and on_state:
                        vals = [q.val(x) for x in re.findall(r'[A-Z][A-Z_0-9]*|\d+', cond)]
                    if vals and all(v is not None for v in vals):
                        return same or vals, s, t
        vals = guard_in(q, head)
        if vals:
            return same or vals, b, e
    return (same, None, None) if same else None


def walk(q, f, start, end, inherited, texts, depth, seen, out):
    """out += (values, to, [(file, region start, region end)]) for every progress write reachable here."""
    src = q.srcs[f]

    def context(pos):
        g = guard_region(q, src, start, end, pos)
        if not g:
            return inherited, texts + [(f, start, end)]
        if inherited and len(g[0]) > 1:  # a range inside the caller's guard: only the numbers both allow
            g = ([v for v in g[0] if v in inherited], g[1], g[2])
            if not g[0]:
                return [], []
        if g[1] is None:  # `if (state == X) setState(Y)`: the whole function, when it is about that number only
            others = {tuple(v) for v in (guard_in(q, ln) for ln in src[start:end].split('\n')) if v}
            return g[0], ([(f, start, end)] if len(others) == 1 else []) + (texts if inherited == g[0] else [])
        return g[0], [(f, g[1], g[2])]

    for m in q.write_re.finditer(src, start, end):
        to = q.val(m.group(1))
        if to is not None:
            vals, where = context(m.start())
            if vals != []:  # []: can't run under the caller's guard
                out.append((vals, to, where))
    if depth >= 4:
        return
    for m in re.finditer(r'(?<![.\w])([a-z]\w*)\s*\(', src[start:end]):
        name = m.group(1)
        if name in q.funcs and name not in seen and name not in q.writers:
            vals, where = context(start + m.start())
            for ff, _, b, e in q.funcs[name] if vals != [] else []:
                walk(q, ff, b, e, vals, where, depth + 1, seen | {name}, out)


def items_in(q, regions):
    """Objs our branch takes or checks; what it hands out is the next step's business."""
    out = set()
    for f, s, e in regions:
        text = q.srcs[f][s:e]
        for m in re.finditer(r'(?<![.\w])([a-z]\w*)\s*\(', text):  # hasGear(), wearsGear(): one level, no writers
            for ff, _, b, x in q.funcs.get(m.group(1), []):
                if x - b < 600 and not q.write_re.search(q.srcs[ff], b, x):
                    text += '\n' + q.srcs[ff][b:x]
        for ln in text.split('\n'):
            if not GIVES.search(ln):
                out |= set(q.ref_names(ln, ('obj',)))
    return out


def tiles_in(q, regions, coords):
    out = {}
    for f, s, e in regions:
        for ln in q.srcs[f][s:e].split('\n'):
            if not qs.DEST_RE.search(ln):
                out.update({n: coords[n] for n in re.findall(r'\b[A-Z][A-Z_0-9]+\b', ln) if n in coords})
    return out


def rel(a, b):
    return qs.related(a, b) or qs.family_related(a, b) or qs.alias_related(a, b)


def same_target(targets, leaves):
    return [lf for lf in leaves if any(rel(t, x) for t in targets for x in lf['targets'])]


def kind_of(leaf):
    return 'kill' if KILL.search(WARNING.sub('', leaf['text'])) else 'talk' if TALK.search(leaf['text']) else None


def fit(feature, ours, leaves):
    """True/False, or None when Quest Helper's steps state nothing to compare."""
    if feature == 'ITEM':
        return any(rel(a, b) for lf in leaves for a in ours for b in lf['items'])
    if feature == 'ACTION':
        kinds = {kind_of(lf) for lf in leaves}
        return None if None in kinds or not kinds else ours in kinds
    pts = [p for lf in leaves for p in lf['points']]
    if not pts:
        return None
    near = min(qs.chebyshev(a, p) for a in ours.values() for p in pts)
    return True if near <= PLACE_NEAR else False if near > PLACE_FAR else None


def groups_of(d, q, split):
    """file -> its part's own `dir@var` table, when the dir holds several quests on their own vars."""
    defs = [(n, v.split(':')[1]) for n, v, _, _ in qs.quest_defs(os.path.join(qs.QUESTS, d)) if v]
    if len({v for _, v in defs}) < 2:
        return {}
    qd = qs.qd_for(d, split['dirs'])
    by_folder = collections.defaultdict(set)
    for f, src in q.srcs.items():
        for n, v in defs:
            if f'"{n}"' in src and 'QuestDef(' in src:
                by_folder[os.path.dirname(f)].add(v)
    return {f: (next(iter(vs)), split['steps'][f'{qd}@{next(iter(vs))}'][0])
            for f in q.srcs for vs in [by_folder[os.path.dirname(f)]]
            if len(vs) == 1 and f'{qd}@{next(iter(vs))}' in split['steps']}


def check(d, q, merged, groups, emit, stats):
    coords = {n: c for n, c, *_ in qs.coord_consts(q) if n}
    dir_consts = q.consts
    file_consts = {f: {n: int(v) for n, v in re.findall(r'const val ([A-Z_0-9]+)(?::\s*Int)?\s*=\s*(\d+)\b', src)}
                   for f, src in q.srcs.items()}
    for label, targets, f, b, e, _ in qs.triggers(q):
        if not targets:
            continue
        q.consts = {**dir_consts, **file_consts[f]}  # parts reuse names (TOLD, COOKED): the trigger's own file first
        var, byv = groups.get(f, (None, merged))
        order = sorted(byv)
        out = []
        walk(q, f, b, e, None, [], 0, frozenset(), out)
        if len({tuple(v) for v, _, _ in out if v}) >= 2 * qs.DISPATCH:
            stats['dispatcher'] += 1
            continue
        action = 'kill' if 'Kill' in label else 'talk' if re.match(r'register|onOpNpc', label) else None
        for vals, to, where in out:
            # a range guard: its first number, and its last when it is a short one (the number it ends on)
            known = [w for w in vals or [] if w in byv]
            last = known[-1] if 0 < len(known) <= SHORT else None
            for v in dict.fromkeys((vals or [])[:1] + ([last] if last is not None else [])):
                if var and v not in byv and v < max(byv):
                    emit('GROUP', var, v, to, targets, f'{v} is not a number in this part\'s own helper')
                    continue
                if v not in byv or v == to:
                    continue
                here = same_target(targets, byv[v])
                i = order.index(v)
                near = [n for n in order[i + 1:i + 2] + order[max(0, i - 1):i]]
                if not here:  # another target altogether: qh_semantic's MEANING, which merges a dir's parts
                    for n in near if var and all(lf['targets'] for lf in byv[v]) else []:
                        there = same_target(targets, byv[n])
                        if there:
                            emit('TARGET', var, v, to, targets, f'Quest Helper has that at {n} '
                                 f'({"/".join(lf["var"] for lf in there)}), and at {v} '
                                 f'{"/".join(lf["var"] for lf in byv[v])}')
                            break
                    continue
                stats['writes'] += 1
                ours = {'ITEM': items_in(q, where), 'ACTION': action, 'PLACE': tiles_in(q, where, coords)}
                for feature, mine in ours.items():
                    if not mine or fit(feature, mine, here) is not False:
                        continue
                    if v != last and any(
                            fit(feature, mine, same_target(targets, byv[w])) for w in vals if w in byv):
                        continue  # `state in A..B`: the branch serves several numbers, and one of them has it
                    for n in near:
                        there = same_target(targets, byv[n])
                        if there and fit(feature, mine, there):
                            say = {'ITEM': lambda: 'we use ' + ','.join(sorted(
                                a for a in mine if any(rel(a, x) for lf in there for x in lf['items']))),
                                   'ACTION': lambda: f'we {mine}', 'PLACE': lambda: 'we name ' + ','.join(mine)}
                            emit(feature, var, v, to, targets,
                                 f'{say[feature]()}; Quest Helper has that at {n} ({"/".join(lf["var"] for lf in there)}), '
                                 f'and at {v} {"/".join(lf["var"] for lf in here)}')
                            break
    q.consts = dir_consts


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--quest', action='append')
    ap.add_argument('--out', default=os.path.join('.data', 'quest-check', 'qh_whole_step.tsv'))
    ap.add_argument('--steps', default=None, help='another qh_steps.tsv')
    ap.add_argument('--strict', action='store_true')
    a = ap.parse_args()
    if a.steps:
        qs.STEPS_TSV = os.path.abspath(a.steps)
    if not os.path.isdir(qs.QUESTS):
        sys.exit(f'qh_whole_step: no {qs.QUESTS} here; run from the repo root')
    qh = qs.load_steps()
    split = {'dirs': qh, 'steps': dict(qs.SPLIT_STEPS)}
    refs = qs.load_refs(qs.QUESTS)
    stats, rows, quests = collections.Counter(), {}, 0
    for d in sorted(os.listdir(qs.QUESTS)):
        if not os.path.isdir(os.path.join(qs.QUESTS, d)) or d == 'framework' or (a.quest and d not in a.quest):
            continue
        qd = qs.qd_for(d, qh)
        ent = qh.get(qd) if qd else None
        if not ent or not ent[0]:
            stats['no-helper'] += 1
            continue
        q = qs.OurQuest(os.path.join(qs.QUESTS, d), refs)
        groups = groups_of(d, q, split)
        alls = '\n'.join(q.srcs.values())
        written = {q.val(t) for t in q.write_re.findall(alls)} - {None}
        if re.search(r'\bfun\s+(?:\w+\.)?real\s*\(', alls) or (
                not groups and any(v <= max(ent[0]) and v not in ent[0] for v in written)):
            stats['own-numbers'] += 1
            continue
        quests += 1

        def emit(feature, var, v, to, targets, why, d=d):
            rows.setdefault((d, var or '', v, to, feature), f'{"/".join(targets)[:80]}: {why}')
        check(d, q, ent[0], groups, emit, stats)
    os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    with open(a.out, 'w', encoding='utf-8', newline='\n') as w:
        w.write('# qh_whole_step.py report, each line a question: quest\tpart var\tfrom\tto\tfeature\tdetail\n')
        for k in sorted(rows):
            w.write('\t'.join(map(str, k)) + f'\t{rows[k]}\n')
    for k in sorted(rows):
        print(f'  {k[4]} {k[0]}{"@" + k[1] if k[1] else ""} {k[2]}->{k[3]}: {rows[k]}')
    print(f'QH-WHOLE-STEP quests={quests} writes={stats["writes"]} findings={len(rows)} '
          f'in-quests={len({k[0] for k in rows})} own-numbers={stats["own-numbers"]} '
          f'no-helper={stats["no-helper"]} dispatchers={stats["dispatcher"]}')
    return 1 if a.strict and rows else 0


if __name__ == '__main__':
    sys.exit(main())
