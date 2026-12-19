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
          Parts are compared with their own group (`dir@var` rows) when the table has them; the output
          names the dirs where it hasn't and the merged table was used.
  TARGET  such a part again: who or what, as qh_semantic does for single quests, with the neighbour rule.

Not seen: the number written (only the one it is written at); a number two steps off; a guard serving several
numbers of which only some are right; writes whose guard or target can't be read (a computed number, a copy of
the state in a local); numbers where target, items, action and place are equal on both sides of the step; item
lists Quest Helper leaves out. Also writes and guards that name a constant with its object (`Demo.GEARED`),
talks registered with `default(..)` or a quest's own `bind..` wrapper, and the whole quest when one of its numbers
is not in Quest Helper's or it translates them with a `real(..)` ("own numbers"). A quest of several parts needs its `dir@var` rows: with the merged table
Pirate Pete's old dive at 30 passes. A clean result is not proof.

Can be wrong on right code (so never a merge gate as it is): a guard inside a range guard that it can't read, or
whose item belongs to one number only, and another quest's state (`questState(OTHER) == 30`), read as this one's.

The last line counts: `writes` it recognises in the code, `compared` with a step, and `telling`, where at least one
of the two neighbouring numbers would have looked different (a slip the other way can stay quiet): 56 of 1154 on main 2026-12-19, so quiet mostly means "can't tell".

Usage (from the repo root): python -I tools/quest-check/qh_whole_step.py [--quest DIR ...] [--out TSV]
                            [--steps TSV] [--strict]
  --strict: exit 1 on any finding. Last line: QH-WHOLE-STEP quests=<n> writes=<n> ... findings=<n> ...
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
GIVES = re.compile(r'\b(handOut|invAdd|invAddOrDrop|give\w*|reward\w*|addOrDrop|objRepo\.add)\s*\(')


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


VAL = r'([A-Z][A-Z_0-9]*|\d+)'
OWNER = r'(?:[\w.]+\.)?'
STATE = r'(?:\bquestState\(\w+\)|' + qs.STATE_VAR + ')'
CMP = re.compile(OWNER + STATE + r'\s*(==|!=|<=|>=|<|>)\s*' + VAL)
CMP_REV = re.compile(VAL + r'\s*(==|!=)\s*' + OWNER + STATE)
IN = re.compile(r'(?:' + OWNER + STATE + r'\s*)?(!?)\bin\s+' + VAL + r'\s*(until|\.\.<|\.\.)\s*' + VAL)
TEST = {'==': lambda v, x: v == x, '!=': lambda v, x: v != x, '<': lambda v, x: v < x, '<=': lambda v, x: v <= x,
        '>': lambda v, x: v > x, '>=': lambda v, x: v >= x}


def plain(src):
    """src, same length, without block comments."""
    def blank(m):
        return re.sub(r'[^\n]', ' ', m.group(0)) if m.group(0)[0] != '"' else m.group(0)
    return re.sub(r'"(?:\\.|[^"\\\n])*"|/\*.*?\*/', blank, src, flags=re.S)


def split_top(text, sep):
    out, depth, cur, j = [], 0, 0, 0
    while j < len(text):
        if text[j] == '"':
            j += 1
            while j < len(text) and text[j] != '"':
                j += 2 if text[j] == '\\' else 1
        elif text[j] in '([{':
            depth += 1
        elif text[j] in ')]}':
            depth -= 1
        elif depth == 0 and text.startswith(sep, j):
            out.append(text[cur:j])
            j += len(sep)
            cur = j
            continue
        j += 1
    return out + [text[cur:]]


class Cond:
    """Boolean conditions as two sets of progress numbers: (surely true at, possibly true at)."""

    def __init__(self, q, top):
        self.q, self.all = q, frozenset(range(top + 1))

    def unknown(self):
        return frozenset(), self.all

    def where(self, test):
        at = frozenset(v for v in self.all if test(v))
        return at, at

    def no(self, c):
        return self.all - c[1], self.all - c[0]

    def read(self, text, on_state=False):
        """on_state: an arm of `when (state)`, where a bare value or range means the state's."""
        text = text.strip()
        while text.startswith('(') and qs.match_close(text, 0) == len(text) - 1:
            text = text[1:-1].strip()
        for sep, join in ((',', frozenset.union),) if on_state else (('||', frozenset.union), ('&&', frozenset.intersection)):
            parts = split_top(text, sep)
            if len(parts) > 1:
                cs = [self.read(x, on_state) for x in parts if x.strip()]
                return join(*[c[0] for c in cs]), join(*[c[1] for c in cs])
        m = IN.fullmatch(text)
        if m and (on_state or not re.match(r'!?in\b', text)):
            a, b = self.q.val(m.group(2)), self.q.val(m.group(4))
            if a is None or b is None:
                return self.unknown()
            c = self.where(lambda v: a <= v <= b if m.group(3) == '..' else a <= v < b)
            return self.no(c) if m.group(1) else c
        if on_state:
            x = self.q.val(text) if re.fullmatch(VAL, text) else None
            return self.unknown() if x is None else self.where(lambda v: v == x)
        if text.startswith('!'):
            return self.no(self.read(text[1:]))
        m, r = CMP.fullmatch(text), CMP_REV.fullmatch(text)
        op, x = (m.group(1), self.q.val(m.group(2))) if m else (r.group(2), self.q.val(r.group(1))) if r else (None, None)
        return self.unknown() if x is None else self.where(lambda v: TEST[op](v, x))


def open_paren(src, start, close):
    """Offset of the '(' that the ')' at close belongs to, or None."""
    j = src.rfind('(', start, close)
    while j >= 0:
        if qs.match_close(src, j) == close:
            return j
        j = src.rfind('(', start, j)
    return None


def if_before(c, src, start, b):
    """The condition that holds in the block opened at b: (condition, its offset), or None.
    Reads `if (..) {`, `else if (..) {`, `else {` and a `register(.., wants = { .. }) {`."""
    k = len(src[start:b].rstrip()) + start
    cond = at = None
    if src[k - 1:k] == ')':
        o = open_paren(src, start, k - 1)
        word = re.search(r'(\w+)\s*$', src[start:o]) if o is not None else None
        if not word:
            return None
        if word.group(1) != 'if':
            w = re.search(r'\bwants\s*=\s*\{', src[o:k])
            if not w:
                return None
            x = o + w.end() - 1
            return c.read(src[x + 1:qs.match_close(src, x, '{', '}')]), x
        cond, at = c.read(src[o + 1:k - 1]), o
        k = len(src[start:start + word.start(1)].rstrip()) + start
    if src[max(start, k - 4):k] != 'else':
        return (cond, at) if cond else None
    k = len(src[start:k - 4].rstrip()) + start  # else: none of the conditions before it
    if src[k - 1:k] == '}':
        prev = next((j for j in reversed(match_open(src, start, k - 1)) if qs.match_close(src, j, '{', '}') == k - 1), None)
        before = if_before(c, src, start, prev) if prev is not None else None
        taken = before[0] if before else c.unknown()
    else:  # `if (..) one() else {`
        ifs = list(re.finditer(r'\bif\s*\(', src[src.rfind('\n', start, k) + 1:k]))
        base = src.rfind('\n', start, k) + 1
        taken = c.read(src[base + ifs[-1].end():qs.match_close(src, base + ifs[-1].end() - 1)]) if ifs else c.unknown()
    rest = c.no(taken)
    if cond is None:
        return rest, b
    return (cond[0] & rest[0], cond[1] & rest[1]), at


def guards(c, src, start, pos):
    """The conditions around pos, innermost first: [(condition, region start, region end)]; no region for a
    one-line `if` and for an early return, which hold for what follows them."""
    out, stack = [], match_open(src, start, pos)
    line = max(src.rfind('\n', start, pos) + 1, start)
    for m in reversed(list(re.finditer(r'\bif\s*\(', src[line:pos]))):
        e = qs.match_close(src, line + m.end() - 1)
        between = src[e + 1:pos]
        if e < pos and not between.lstrip().startswith('{') and between.count('}') <= between.count('{') and ';' not in between:
            got = c.read(src[line + m.end():e])
            out.append((c.no(got) if re.search(r'\belse\b', between) else got, None, None))
    for n in range(len(stack) - 1, -1, -1):
        b = stack[n]
        e = qs.match_close(src, b, '{', '}')
        when = re.search(r'\bwhen\s*(\([^\n]*\))?\s*$', src[src.rfind('\n', 0, b) + 1:b])
        if when:
            on_state = bool(re.fullmatch(r'\(\s*' + OWNER + STATE + r'\s*\)', when.group(1) or ''))
            before = c.all
            for text, s, t in arms(src, b, e) if on_state or not when.group(1) else []:
                cond = (c.all, c.all) if text.strip() == 'else' else c.read(text, on_state)
                if s <= pos < t:
                    out.append(((cond[0] & before, cond[1] & before), s - 2 - len(text), t))
                    break
                before -= cond[0]
        else:  # early returns earlier in this block
            for m in re.finditer(r'\bif\s*\(', src[b + 1:pos]):
                at = b + 1 + m.start()
                if match_open(src, b, at) != [b]:
                    continue
                x = qs.match_close(src, b + m.end())
                body = re.match(r'\s*(?:return\b|\{)', src[x + 1:pos])
                if body and body.group(0).endswith('{'):
                    shut = qs.match_close(src, x + body.end(), '{', '}')
                    body = shut < pos and re.search(r'\breturn\b[^\n]*\s*$', src[x + 1 + body.end():shut]) \
                        and not re.match(r'\s*else\b', src[shut + 1:pos])
                if body:
                    out.append((c.no(c.read(src[b + 1 + m.end():x])), None, None))
            got = if_before(c, src, start, b)
            if got:
                out.append((got[0], got[1], e))
    return [g for g in out if g[0][1] != c.all]


def context(c, src, start, end, pos):
    """(allowed numbers, region) at pos; None, None without a readable guard. An outer condition that shares no
    number with the inner one was true before the state moved on: it is left out, and so is its region."""
    now = region = None
    for cond, s, e in guards(c, src, start, pos):
        both = cond[1] if now is None else now & cond[1]
        if not both:
            break
        now = both
        if s is not None and region is None:
            region = (s, e)
    return now, region


def walk(q, c, f, start, end, inherited, texts, depth, seen, out):
    """out += (values, to, [(file, region start, region end)], place) for every progress write reachable here."""
    src = q.srcs[f]

    def at(pos):
        now, region = context(c, src, start, end, pos)
        if now is None:
            return inherited, texts + [(f, start, end)]
        if inherited and len(now) > 1:  # only the numbers the caller allows too
            now &= inherited
        if region:
            return now, [(f, *region)]
        # `if (state == X) setState(Y)`: the whole function, when it is about that number only
        text = src[start:end]
        alone = not re.search(r'\bwhen\s*\(\s*' + OWNER + STATE, text) and len(
            {m.group(0) for r in (CMP, CMP_REV) for m in r.finditer(text)}
            | {m.group(0) for m in IN.finditer(text) if re.search(STATE, m.group(0))}) == 1
        return now, ([(f, start, end)] if alone else []) + (texts if inherited == now else [])

    for m in q.write_re.finditer(src, start, end):
        to = q.val(m.group(1))
        if to is not None:
            vals, where = at(m.start())
            out.append((vals if vals is None else sorted(vals), to, where, (f, m.start())))
    if depth >= 4:
        return
    for m in re.finditer(r'(?<![.\w])([a-z]\w*)\s*\(', src[start:end]):
        name = m.group(1)
        if name in q.funcs and name not in seen and name not in q.writers:
            if any(re.search(r'\bonKilled\s*=\s*$', src[start:j]) for j in match_open(src, start, start + m.start())):
                continue  # runs at the kill, at whatever number that is by then
            vals, where = at(start + m.start())
            for ff, _, b, e in q.funcs[name] if vals is None or vals else []:
                walk(q, c, ff, b, e, vals, where, depth + 1, seen | {name}, out)


def items_in(q, regions):
    """Objs our branch takes or checks; what it hands out is the next step's business."""
    out, given = set(), set()
    for f, s, e in regions:
        text = q.srcs[f][s:e]
        for m in re.finditer(r'(?<![.\w])([a-z]\w*)\s*\(', text):  # hasGear(), wearsGear(): one level, no writers
            for ff, _, b, x in q.funcs.get(m.group(1), []):
                if x - b < 600 and not q.write_re.search(q.srcs[ff], b, x):
                    text += '\n' + q.srcs[ff][b:x]
        while m := GIVES.search(text):  # the whole call, also over several lines
            close = qs.match_close(text, m.end() - 1)
            line = text.rfind('\n', 0, m.start()) + 1
            if re.search(r'\bif\s*\(', text[line:m.start()]):  # `if (!carries(x)) give(x)`: a lost one replaced
                text = text[:line] + text[close + 1:]
                continue
            given |= set(q.ref_names(text[m.start():close], ('obj',)))
            text = text[:m.start()] + text[close + 1:]
        out |= set(q.ref_names(text, ('obj',)))
    return {x for x in out if not any(rel(x, g) for g in given)}


def tiles_in(q, regions, coords):
    out = {}
    for f, s, e in regions:
        for ln in q.srcs[f][s:e].split('\n'):
            if not qs.DEST_RE.search(ln) and 'spawn' not in ln.lower():  # where we put an npc isn't where you talk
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


def check(d, q, merged, groups, emit, stats, seen):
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
        c = Cond(q, max([*byv, *(n for n in q.consts.values() if n <= 1000)]) + 1)
        wants = if_before(c, q.srcs[f], 0, b)  # register(.., wants = { state in A until B }) { .. }
        wants = wants[0][1] if wants and wants[0][1] != c.all else None
        walk(q, c, f, b, e, wants, [], 0, frozenset(), out)
        if len({tuple(v) for v, *_ in out if v}) >= 2 * qs.DISPATCH:
            stats['dispatcher'] += 1
            continue
        action = 'kill' if 'Kill' in label else 'talk' if re.match(r'register|onOpNpc', label) else None
        for vals, to, where, place in out:
            # a range guard: its first number, and its last when it is a short one (the number it ends on)
            known = [w for w in vals or [] if w in byv]
            last = known[-1] if 0 < len(known) <= SHORT else None
            for v in dict.fromkeys((vals or [])[:1] + ([last] if last is not None else [])):
                if var and v not in byv and v < max(byv) and len(vals) == 1:
                    seen['telling'].add((d, *place))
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
                            seen['telling'].add((d, *place))
                            emit('TARGET', var, v, to, targets, f'Quest Helper has that at {n} '
                                 f'({"/".join(lf["var"] for lf in there)}), and at {v} '
                                 f'{"/".join(lf["var"] for lf in byv[v])}')
                            break
                    continue
                seen['compared'].add((d, *place))
                ours = {'ITEM': items_in(q, where), 'ACTION': action, 'PLACE': tiles_in(q, where, coords)}
                if any(mine and fit(feature, mine, here) is not None
                       and any(fit(feature, mine, near_n) not in (None, fit(feature, mine, here))
                               for near_n in (same_target(targets, byv[n]) for n in near) if near_n)
                       for feature, mine in ours.items()):
                    seen['telling'].add((d, *place))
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
    seen, skipped, no_helper, merged_parts = collections.defaultdict(set), [], [], []
    unknown = [d for d in a.quest or [] if not os.path.isdir(os.path.join(qs.QUESTS, d))]
    if unknown:
        sys.exit(f'qh_whole_step: no such quest dir: {" ".join(unknown)}')
    for d in sorted(os.listdir(qs.QUESTS)):
        if not os.path.isdir(os.path.join(qs.QUESTS, d)) or d == 'framework' or (a.quest and d not in a.quest):
            continue
        qd = qs.qd_for(d, qh)
        ent = qh.get(qd) if qd else None
        if not ent or not ent[0]:
            stats['no-helper'] += 1
            no_helper.append(d)
            continue
        q = qs.OurQuest(os.path.join(qs.QUESTS, d), refs)
        q.srcs = {f: plain(src) for f, src in q.srcs.items()}
        groups = groups_of(d, q, split)
        alls = '\n'.join(q.srcs.values())
        written = {q.val(t) for t in q.write_re.findall(alls)} - {None}
        if re.search(r'\bfun\s+(?:\w+\.)?real\s*\(', alls) or (
                not groups and any(v <= max(ent[0]) and v not in ent[0] for v in written)):
            stats['own-numbers'] += 1
            skipped.append(d)
            continue
        quests += 1
        stats['writes'] += len(q.write_re.findall(alls))
        if not groups and len({v for _, v, _, _ in qs.quest_defs(os.path.join(qs.QUESTS, d)) if v}) > 1:
            merged_parts.append(d)

        def emit(feature, var, v, to, targets, why, d=d):
            rows.setdefault((d, var or '', v, to, feature), f'{"/".join(targets)[:80]}: {why}')
        check(d, q, ent[0], groups, emit, stats, seen)
    judged = (f'Of the {stats["writes"]} progress writes this check can read, it could judge {len(seen["telling"])}, many of them '
              'in one direction only. About the others, and the quests it skips, it says nothing: no finding does not '
              'mean the numbers are right.')
    skips = [('skipped, own numbers', skipped), ('skipped, no Quest Helper steps', no_helper),
             ('several parts compared as one (no `dir@var` rows)', merged_parts)]
    os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    with open(a.out, 'w', encoding='utf-8', newline='\n') as w:
        w.write('# qh_whole_step.py report, each line a question: quest\tpart var\tfrom\tto\tfeature\tdetail\n')
        w.write(f'# {judged}\n')
        for label, names in skips:
            w.write(f'# {label}: {" ".join(names) or "-"}\n')
        for k in sorted(rows):
            w.write('\t'.join(map(str, k)) + f'\t{rows[k]}\n')
    for k in sorted(rows):
        print(f'  {k[4]} {k[0]}{"@" + k[1] if k[1] else ""} {k[2]}->{k[3]}: {rows[k]}')
    for label, names in skips:
        print(f'{label}: {" ".join(names) or "-"}')
    print(judged)
    print(f'QH-WHOLE-STEP quests={quests} writes={stats["writes"]} compared={len(seen["compared"])} '
          f'telling={len(seen["telling"])} findings={len(rows)} '
          f'in-quests={len({k[0] for k in rows})} own-numbers={stats["own-numbers"]} '
          f'no-helper={stats["no-helper"]} dispatchers={stats["dispatcher"]}')
    return 1 if a.strict and rows else 0


if __name__ == '__main__':
    sys.exit(main())
