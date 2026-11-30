"""Quest Helper semantic sync check (report-only): do our quests mean the same thing as RuneLite Quest
Helper (https://github.com/Zoinkwiz/quest-helper, BSD-2-Clause) at each progress value?

real_state_values.py checks that we use QH's numbers; this checks what the numbers MEAN.

1. QH parse -> qh_steps.tsv: every steps.put(N, X) resolved to its leaf steps (local/field assignments,
   ConditionalStep default + .addStep chains and `x.addStep(..)` statements, nested, PuzzleWrapperStep)
   with class, target gamevals (NpcID/ObjectID/ItemID names lowercased == our .sym names, ~99.9%),
   WorldPoints, text, and the ItemIDs of requirement vars the step takes (req_items).
2. COORDS: our CoordGrid(x, z[, level]) / CoordGrid(level, mx, mz, lx, lz) / coords("L_mx_mz_lx_lz")
   constants are linked to QH steps BY IDENTITY, never by nearest point:
     name link: a constant-name token (WATCHTOWER) == a QH step-var token (investigateWatchtower) or is
                a substring of the step's target name (biowatchtower_op);
     ref link:  (only when there is no name link) the npc/loc refs used in the same function as the
                constant (teleport destinations excluded), or on the same line as an inline literal.
   Flag COORD-MISMATCH when every linked QH point is > 5 tiles away (Chebyshev) or on another plane.
3. MEANING: for each state write (setState/setQuestState/setStage/advance..(CONST)) reachable from a
   trigger (QuestTalk register, on*(..) handlers with a trailing lambda, onEvent<..>), followed into
   called functions of the same quest dir (depth 4), the "from" value is the guard around the write
   (`state == X ->`, `if (state == X)`, `state in A until B`, `when (state) { X -> }`,
   `if (state != X) return`), inherited from the call site when the callee has none. The trigger's
   targets (ref fields -> find("name")) must relate (same name, or same stem after stripping _vis/_op/
   shut/open/digits, or prefix >= 5 chars) to a target or req item of QH's steps at `from`.
   Otherwise MEANING-MISMATCH.

Known blind spots (heuristic, by design):
  - writes with no recognisable guard (counted as unguarded, not checked); `from` taken from the
    innermost guard only, so writes under a flag-only `if` inherit the outer state guard;
  - triggers routed through framework dispatchers (questTalk(.., X), QuestTalk dialogue hooks keyed
    by strings) or other dirs are not followed; kill events use every npc ref of the handler;
  - QH steps that are DetailedQuestStep/ItemStep with no ids, or QH values whose steps have no targets,
    are skipped (counted as no-QH-target); QH steps built in helper methods/other classes are opaque;
  - item/loc relatives are only found by stem/prefix (e.g. a cage loc vs the pigeons obj is missed);
  - coords whose names share no token with QH step vars/targets and have no ref link are unchecked.
Noise filters (each counted in the summary):
  - COORDS: named tiles whose every use is a destination (telejump*/teleport*/walk*/nearestWalkable/
    moveTo; boat/sail/climbTo/pullLever/leaveBy*/bindLoc, camLookAt/camMoveTo, returnTo=/coords=/
    spawnCoords=, `val dest =`) are skipped (QH marks the thing you click, not where you land); linked QH points > 400
    tiles away are other places sharing the noun (FAR; also hides underground/surface counterparts
    ~6400 apart); the same tile on another plane counts as a match (top/bottom of stairs/ladders);
    NpcStep points get a 10-tile radius (npcs wander), everything else 5.
  - MEANING: a trigger reaching writes under >= 5 distinct guards is a dispatcher and skipped; a quest
    still on its own numbers (writes a value <= QH's max that QH doesn't have) is skipped entirely
    (real_state_values.py territory); lines merge per from->to (all triggers' targets joined).
  - Writers: setState/setQuestState/setStage/advance/advanceTo plus local set*Stage/set*State/advance*
    wrappers that call set(Quest)State (wider than real_state_values.py, which only sees the first two).

Suppress a known-OK line in qh_semantic_allow.tsv: quest<TAB>check<TAB>key<TAB>note (key as printed).

4. TRACE (--trace DIR): JUnit XML (TEST-*.xml, recursive) from the playthrough runner carries stdout lines
   QH-TRACE<TAB>questName<TAB>before<TAB>after<TAB>stepKind<TAB>targets<TAB>x,z,level<TAB>journalLine
   (targets: a name, or obj>loc / obj>npc for use-on; possibly XML-escaped). Per before->after:
     TRACE-MEANING  no trace target relates to QH steps.put(before)'s targets/req items (kinds Give,
                    StandAt, Expect*, Server, SetVar* skipped);
     TRACE-COORD    the trace tile is > 10 (and <= 400, FAR) tiles from every WorldPoint of QH's matching
                    step at `before` (farther = an instance copy, underground counterpart or post-travel tile);
     TRACE-JOURNAL  report-only: < 20% of the journal line's words appear in QH's step text at `after`.
   Identical lines are deduped; the allow TSV applies (key as printed). Quests still on their own numbers
   (see MEANING) skip TRACE-MEANING/TRACE-COORD (real_state_values.py backlog); TRANSLATED quests (a
   `fun real(stage)` mapping) skip only the static MEANING check, their traces read the real varp.
   Names relate across multinpc/variant tokens (_multi, _vis, _parent/_child, _afflicted, _Nop(s), digits).

Offline by default: the checks read the committed qh_steps.tsv (CI has no Quest Helper checkout) and never
rewrite it. --regen re-parses Quest Helper (--qh PATH) and rewrites qh_steps.tsv first.

Usage (repo root):
  python -I tools/quest-check/qh_semantic.py [--quest DIR ...] [--trace DIR] [--out PATH] [--strict]
  python -I tools/quest-check/qh_semantic.py --regen [--qh ~/code/quest-helper]
  --strict: exit 1 on any unsuppressed COORD/MEANING/TRACE-MEANING/TRACE-COORD line (TRACE-JOURNAL never
  fails). Report TSV: --out (default .data/quest-check/qh_semantic.tsv). Last line, for the CI gate:
  QH-SEMANTIC quests=<n> coord=<n> meaning=<n> trace=<n> unchecked=<n> journal=<n>
"""
import argparse
import glob
import html
import os
import re
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
QUESTS = 'content/quests/src/main/kotlin/org/rsmod/content/quests'
STEPS_TSV = os.path.join(HERE, 'qh_steps.tsv')
ROOT = os.path.dirname(os.path.dirname(HERE))
REPORT_TSV = os.path.join(ROOT, '.data', 'quest-check', 'qh_semantic.tsv')
ALLOW = os.path.join(HERE, 'qh_semantic_allow.tsv')
OWNERS = os.path.join(HERE, 'quest_owners.tsv')
HEADER = [
    '# Quest Helper steps per progress value: steps.put(N, ...) resolved to leaf steps, from RuneLite Quest Helper',
    '# (https://github.com/Zoinkwiz/quest-helper, BSD-2-Clause, Copyright (c) Zoinkwiz and contributors).',
    '# Regenerate: python -I tools/quest-check/qh_semantic.py --regen --qh ~/code/quest-helper',
    '# value N = a leaf of steps.put(N, ..); value - = any other step definition with a WorldPoint;',
    '# value none = a helper with no parseable steps.put (kept so name matching sees it).',
    '# helper_dir\tvalue\tstep_var\tclass\ttargets\tpoints\ttext\treq_items',
]
RADIUS = 5
NPC_RADIUS = 10  # npcs wander; QH's point is roughly their spawn
FAR = 400
DISPATCH = 5  # a trigger reaching writes under >= this many guards is a dispatcher: skipped
ID_RE = re.compile(r'\b(?:NpcID|ObjectID|ItemID|QHObjectID|NullObjectID|NullNpcID)\.([A-Z][A-Z0-9_]*)\b')
WP_RE = re.compile(r'new\s+WorldPoint\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*\)')
STR_RE = re.compile(r'"((?:[^"\\]|\\.)*)"')


# ---------------------------------------------------------------- shared helpers (mirrors skilling's qh_sync.py)

def norm(s):
    s = s.lower().replace('(minigame)', '').replace('miniquest', '')
    return re.sub(r'^the', '', re.sub(r'[^a-z0-9]', '', s))


def best(key, cands):
    exact = [c for c in cands if norm(c) == key]
    if exact:
        return exact[0]
    pre = [c for c in cands if norm(c).startswith(key[:10]) or key.startswith(norm(c)[:10])]
    return min(pre, key=lambda c: abs(len(norm(c)) - len(key))) if pre else None


def read(path):
    return open(path, encoding='utf-8', errors='replace').read()


def strip_comments(src):
    return re.sub(r'"(?:\\.|[^"\\\n])*"|//[^\n]*|/\*.*?\*/',
                  lambda m: m.group(0) if m.group(0).startswith('"') else ' ' * 0, src, flags=re.S)


def match_close(s, i, o='(', c=')'):
    """s[i] == o; index of its matching c (strings skipped), or len(s)."""
    depth, n, j = 0, len(s), i
    while j < n:
        ch = s[j]
        if ch == '"':
            j += 1
            while j < n and s[j] != '"':
                j += 2 if s[j] == '\\' else 1
        elif ch == o:
            depth += 1
        elif ch == c:
            depth -= 1
            if depth == 0:
                return j
        j += 1
    return n


def split_args(s):
    out, depth, cur, j, n = [], 0, [], 0, len(s)
    while j < n:
        ch = s[j]
        if ch == '"':
            k = j + 1
            while k < n and s[k] != '"':
                k += 2 if s[k] == '\\' else 1
            cur.append(s[j:k + 1])
            j = k + 1
            continue
        if ch in '([{':
            depth += 1
        elif ch in ')]}':
            depth -= 1
        if ch == ',' and depth == 0:
            out.append(''.join(cur).strip())
            cur = []
        else:
            cur.append(ch)
        j += 1
    if ''.join(cur).strip():
        out.append(''.join(cur).strip())
    return out


def words(name):
    """WATCHTOWER_RANGE / investigateWatchtower / biowatchtower_op -> lowercase word tokens."""
    parts = re.sub(r'([a-z0-9])([A-Z])', r'\1 \2', name).replace('_', ' ').split()
    return [p.lower() for p in parts]


def stem(n):
    prev = None
    while prev != n:
        prev = n
        n = re.sub(r'(_vis|_op|_multi|_noop|_inactive|_active|_closed|_open|_shut|shut|open|closed|_?\d+)$', '', n)
    return n


# multinpc/variant tokens: dwarfrock_multi_dondakan = dwarfrock_dondakan, grandtree_narnode_2ops = _1op,
# tote_persten_alkharid_parent = _child, anma_ghost_farmer_multi = anma_ghost_farmer
VARIANT_TOK = re.compile(r'^(multi|vis|visible|noop|parent|child|afflicted|\d+ops?|\d+)$')


def vstem(n):
    return '_'.join(t for t in stem(n).split('_') if not VARIANT_TOK.match(t))


def related(a, b):
    if a == b:
        return True
    sa, sb = stem(a), stem(b)
    if sa == sb and len(sa) >= 3:
        return True
    va, vb = vstem(a), vstem(b)
    if va == vb and len(va) >= 5:
        return True
    sa, sb = va or sa, vb or sb
    lo, hi = sorted((sa, sb), key=len)
    if len(lo) >= 5 and hi.startswith(lo):
        return True
    # multinpc/variant naming: irena vs tourtrap_qip_irena_happy (whole-token containment)
    return len(lo) >= 4 and '_' not in lo and lo in stem(hi).split('_')


# ---------------------------------------------------------------- Quest Helper parsing

class QHHelper:
    def __init__(self, d):
        self.dir = os.path.basename(d)
        src = '\n'.join(strip_comments(read(f)) for f in sorted(glob.glob(os.path.join(d, '*.java'))))
        self.src = src
        self.assigns = {}   # var -> [rhs]
        self.calls = {}     # var -> [(method, argstring)]
        self.puts = []      # (value, expr)
        for m in re.finditer(r'(?<![\w.=!<>+\-*/&|^%])(\w+)\s*=(?!=)\s*', src):
            end = self._stmt_end(m.end())
            self.assigns.setdefault(m.group(1), []).append(src[m.end():end].strip())
        for m in re.finditer(r'(?:^|[;{}])\s*(\w+)\s*\.\s*(addStep|addAlternateNpcs|addAlternateObjects|addAlternateItems)\s*\(',
                             src, re.M):
            i = m.end() - 1
            j = match_close(src, i)
            self.calls.setdefault(m.group(1), []).append((m.group(2), src[i + 1:j]))
        for m in re.finditer(r'(?:\bsteps|^\s*)\.put(\()\s*(\d+)\s*,', src, re.M):  # steps.put / ImmutableMap .put
            i = m.start(1)
            j = match_close(src, i)
            args = split_args(src[i + 1:j])
            if len(args) == 2 and not args[1].isdigit():
                self.puts.append((int(m.group(2)), args[1]))
        self._req = {}

    def _stmt_end(self, i):
        depth, n, j, s = 0, len(self.src), i, self.src
        while j < n:
            ch = s[j]
            if ch == '"':
                j += 1
                while j < n and s[j] != '"':
                    j += 2 if s[j] == '\\' else 1
            elif ch in '([{':
                depth += 1
            elif ch in ')]}':
                if depth == 0:
                    return j
                depth -= 1
            elif ch == ';' and depth == 0:
                return j
            j += 1
        return n

    def req_items(self, var, depth=0):
        """ID names behind a requirement var (ItemRequirement(.., ItemID.X), combos, .highlighted())."""
        if var in self._req:
            return self._req[var]
        self._req[var] = set()
        out = set()
        for rhs in self.assigns.get(var, [])[:6]:
            if re.match(r'new\s+\w*Step\b', rhs):
                continue
            out |= {x.lower() for x in ID_RE.findall(rhs)}
            if depth < 3:
                for ident in set(re.findall(r'\b([a-z]\w*)\b', rhs)) - {var, 'new', 'this', 'true', 'false', 'null'}:
                    if ident in self.assigns:
                        out |= self.req_items(ident, depth + 1)
        self._req[var] = out
        return out

    def leaves(self, expr, var='(inline)', depth=0, seen=None):
        seen = set() if seen is None else seen
        expr = expr.strip()
        if depth > 12:
            return []
        m = re.match(r'new\s+(\w+)\s*(?:<[^>]*>)?\s*\(', expr)
        if m:
            cls = m.group(1)
            i = m.end() - 1
            j = match_close(expr, i)
            args = split_args(expr[i + 1:j])
            chain = expr[j + 1:]
            out = []
            if 'ConditionalStep' in cls or cls in ('PuzzleWrapperStep', 'ConditionalStepCombined'):
                if len(args) > 1:
                    out += self.leaves(args[1], '(inline)', depth + 1, seen)
            else:
                body = expr[i + 1:j]
                targets = sorted({x.lower() for x in ID_RE.findall(body)})
                pts = [tuple(map(int, p)) for p in WP_RE.findall(body)]
                txt = STR_RE.findall(body)
                items = set()
                for a in args[1:]:
                    if re.fullmatch(r'[a-z]\w*', a) and a in self.assigns:
                        items |= self.req_items(a)
                out.append({'var': var, 'cls': cls, 'targets': targets, 'points': pts,
                            'text': txt[0] if txt else '', 'items': sorted(items - set(targets))})
            for cm in re.finditer(r'\.\s*(addStep|addAlternateNpcs|addAlternateObjects)\s*\(', chain):
                k = cm.end() - 1
                a = split_args(chain[k + 1:match_close(chain, k)])
                if cm.group(1) == 'addStep' and a:
                    out += self.leaves(a[-1], '(inline)', depth + 1, seen)
                elif out:
                    out[0]['targets'] = sorted(set(out[0]['targets']) | {x.lower() for x in ID_RE.findall(','.join(a))})
            return out
        m = re.fullmatch(r'(\w+)(?:\s*\.\s*\w+\s*\(.*\))?', expr, re.S)
        if m and m.group(1) in self.assigns and m.group(1) not in seen:
            v = m.group(1)
            seen.add(v)
            out = []
            for rhs in self.assigns[v]:
                if rhs == v:
                    continue
                out += self.leaves(rhs, v, depth + 1, seen)
            for meth, a in self.calls.get(v, []):
                args = split_args(a)
                if meth == 'addStep' and args:
                    out += self.leaves(args[-1], '(inline)', depth + 1, seen)
                else:
                    for lf in out:
                        if lf['var'] == v:
                            lf['targets'] = sorted(set(lf['targets']) | {x.lower() for x in ID_RE.findall(a)})
            return out
        return []

    def by_value(self):
        res = {}
        for v, expr in self.puts:
            lst = res.setdefault(v, [])
            have = {(l['var'], tuple(l['targets']), tuple(l['points'])) for l in lst}
            for lf in self.leaves(expr):
                k = (lf['var'], tuple(lf['targets']), tuple(lf['points']))
                if k not in have:
                    have.add(k)
                    lst.append(lf)
        return res

    def all_steps(self):
        """Every step definition with a WorldPoint (reachable from steps.put or not)."""
        out = []
        for var, rhss in self.assigns.items():
            for rhs in rhss:
                if re.match(r'new\s+\w*Step\b', rhs) and 'ConditionalStep' not in rhs[:30]:
                    for lf in self.leaves(rhs, var, 0, {var}):
                        if lf['points'] and lf['var'] == var:
                            out.append(lf)
        return out


# ---------------------------------------------------------------- our quests (Kotlin)

REF_KIND = {'Npc': 'npc', 'Loc': 'loc', 'Obj': 'obj'}
API_REF = {'npcs': 'npc', 'locs': 'loc', 'objs': 'obj'}


def load_refs(quest_root):
    """object Name : NpcReferences() { val f = find("x") } -> {dir: {Obj: {field: (kind, [names])}}}"""
    refs = {}
    for f in glob.glob(os.path.join(quest_root, '**', '*.kt'), recursive=True):
        src = read(f)
        d = os.path.relpath(f, quest_root).replace('\\', '/').split('/')[0]
        for m in re.finditer(r'object\s+(\w+)\s*:\s*(?:[\w.]+\.)?(Npc|Loc|Obj)References\(\)\s*\{', src):
            i = m.end() - 1
            body = src[i + 1:match_close(src, i, '{', '}')]
            fields = {}
            parts = re.split(r'\n\s*(?:(?:private|internal)\s+)?val\s+', '\n' + body)
            for p in parts[1:]:
                fm = re.match(r'(\w+)', p)
                names = re.findall(r'find\(\s*"([^"]+)"', p)
                if fm and names:
                    fields[fm.group(1)] = (REF_KIND[m.group(2)], names)
            refs.setdefault(d, {}).setdefault(m.group(1), {}).update(fields)
    return refs


class OurQuest:
    def __init__(self, path, refs_all):
        self.dir = os.path.basename(path)
        self.files = sorted(glob.glob(os.path.join(path, '**', '*.kt'), recursive=True))
        self.srcs = {f: re.sub(r'//[^\n]*', '', read(f)) for f in self.files}
        local = refs_all.get(self.dir, {})
        self.refs = {}
        for d, objs in refs_all.items():
            for o, fl in objs.items():
                if d == self.dir or o not in self.refs:
                    self.refs[o] = fl
        self.refs.update(local)
        alls = '\n'.join(self.srcs.values())
        self.consts = {}
        for m in re.finditer(r'const val ([A-Z_0-9]+)(?::\s*Int)?\s*=\s*(\d+)\b', alls):
            self.consts.setdefault(m.group(1), int(m.group(2)))
        self.funcs = {}
        self.writers = set(BASE_WRITERS)
        for f, src in self.srcs.items():
            for m in re.finditer(r'\bfun\s+(?:<[^>]*>\s*)?(?:[\w.<>?]+\.)?(\w+)\s*\(', src):
                i = m.end() - 1
                j = match_close(src, i)
                k = j + 1
                mm = re.match(r'\s*(?::\s*[\w.<>?, ]+)?\s*([{=])', src[k:])
                if not mm:
                    continue
                b = k + mm.end() - 1
                e = match_close(src, b, '{', '}') if mm.group(1) == '{' else src.find('\n\n', b)
                e = e if e > 0 else len(src)
                self.funcs.setdefault(m.group(1), []).append((f, m.start(), b, e))
                if re.match(r'set\w*(Stage|State)$|advance\w*$', m.group(1)) and re.search(r'\bset(Quest)?State\(', src[b:e]):
                    self.writers.add(m.group(1))
        self.write_re = write_re(self.writers)

    def val(self, tok):
        if tok.isdigit():
            return int(tok)
        return self.consts.get(tok)

    def ref_names(self, text, kinds=('npc', 'loc', 'obj')):
        out = []
        for m in re.finditer(r'\b([A-Z]\w*)\.(\w+)', text):
            fl = self.refs.get(m.group(1), {}).get(m.group(2))
            if fl and fl[0] in kinds:
                out += fl[1]
        for m in re.finditer(r'\b(npcs|locs|objs)\.(\w+)', text):
            if API_REF[m.group(1)] in kinds:
                out.append(m.group(2))
        return out


STATE_VAR = r'(?:\bstate|\bstage|\b\w+State|\b\w+Stage)(?:\(\))?'
GUARD_PATTERNS = [
    (re.compile(STATE_VAR + r'\s*==\s*([A-Z][A-Z_0-9]*|\d+)\b'), 'eq'),
    (re.compile(STATE_VAR + r'\s+in\s+([A-Z][A-Z_0-9]*|\d+)\s*(until|\.\.)\s*([A-Z][A-Z_0-9]*|\d+)'), 'range'),
]
BASE_WRITERS = {'setState', 'setQuestState', 'setStage', 'advance', 'advanceTo'}


def write_re(writers):
    return re.compile(r'\b(?:' + '|'.join(sorted(writers)) + r')\(\s*(?:[^,()\n]+,\s*)?([A-Z][A-Z_0-9]*|\d+)\s*\)')


def guard_in(q, text):
    for rx, kind in GUARD_PATTERNS:
        ms = list(rx.finditer(text))
        if not ms:
            continue
        m = ms[-1]
        if kind == 'eq':
            v = q.val(m.group(1))
            return None if v is None else [v]
        a, b = q.val(m.group(1)), q.val(m.group(3))
        if a is None or b is None:
            return None
        return list(range(a, b if m.group(2) == 'until' else b + 1))
    return None


def find_guard(q, src, start, pos):
    """Innermost state guard around src[pos] within function body src[start:...]."""
    seg = src[start:pos]
    line0 = max(seg.rfind('\n'), seg.rfind(';'), seg.rfind('{'))
    g = guard_in(q, seg[line0 + 1:])
    if g:
        return g
    # enclosing braces, innermost first
    stack, j, n = [], 0, len(seg)
    while j < n:
        ch = seg[j]
        if ch == '"':
            j += 1
            while j < n and seg[j] != '"':
                j += 2 if seg[j] == '\\' else 1
        elif ch == '{':
            stack.append(j)
        elif ch == '}' and stack:
            stack.pop()
        j += 1
    for idx in range(len(stack) - 1, -1, -1):
        b = stack[idx]
        hs = seg.rfind('\n', 0, b)
        header = seg[hs + 1:b]
        g = guard_in(q, header)
        if g:
            return g
        wm = re.match(r'\s*((?:[A-Z][A-Z_0-9]*|\d+)(?:\s*,\s*(?:[A-Z][A-Z_0-9]*|\d+))*)\s*->\s*$', header)
        ob = stack[idx - 1] if idx > 0 else None
        if wm and ob is not None and re.search(r'when\s*\(\s*' + STATE_VAR + r'\s*\)\s*$',
                                                seg[seg.rfind('\n', 0, ob) + 1:ob]):
            vals = [q.val(t.strip()) for t in wm.group(1).split(',')]
            if all(v is not None for v in vals):
                return vals
    m = re.search(r'if\s*\(\s*' + STATE_VAR + r'\s*!=\s*([A-Z][A-Z_0-9]*|\d+)\s*\)\s*return', seg)
    if m and q.val(m.group(1)) is not None:
        return [q.val(m.group(1))]
    return None


def writes_from(q, f, start, end, inherited, depth, seen, out):
    src = q.srcs[f]
    for m in q.write_re.finditer(src, start, end):
        to = q.val(m.group(1))
        if to is None:
            continue
        g = find_guard(q, src, start, m.start()) or inherited
        out.append((g, to))
    if depth >= 4:
        return
    for m in re.finditer(r'(?<![.\w])([a-z]\w*)\s*\(', src[start:end]):
        name = m.group(1)
        if name in q.funcs and name not in seen and name not in q.writers:
            g = find_guard(q, src, start, start + m.start()) or inherited
            seen.add(name)
            for (ff, _, b, e) in q.funcs[name]:
                writes_from(q, ff, b, e, g, depth + 1, seen, out)
            seen.discard(name)


TRIGGER_RE = re.compile(r'\b(on[A-Z]\w*(?:<[\w.]+>)?|register)\s*\(')
TELEPORT_RE = re.compile(r'\b(telejump\w*|teleport\w*|tele|moveTo|jumpTo|nearestWalkable|walk\w*)\s*\(')
# wider destination test, only for the COORDS "every use is a destination" skip: travel/lever/climb wrappers,
# camera targets, a cutscene's returnTo, coords/spawnCoords assignment and `val dest = ..` pickers
DEST_RE = re.compile(TELEPORT_RE.pattern + r'|\b(boat|sail|climbTo|pullLever|leaveBy\w*|bindLoc|cam(?:LookAt|MoveTo))\s*\('
                     r'|\b(returnTo|spawnCoords|coords)\s*=(?!=)|\bval\s+dest\s*=')


def triggers(q):
    """(label, targets, file, body_start, body_end) for each trigger with a trailing lambda."""
    out = []
    for f, src in q.srcs.items():
        for m in TRIGGER_RE.finditer(src):
            i = m.end() - 1
            j = match_close(src, i)
            k = j + 1
            while k < len(src) and src[k] in ' \t':
                k += 1
            if k >= len(src) or src[k] != '{':
                if m.group(1).startswith('onEvent') and src[i:j + 1].strip('() ') == '':
                    pass
                continue
            e = match_close(src, k, '{', '}')
            args = src[i + 1:j]
            argtxt = re.sub(r'\{[^{}]*\}', '', args)
            targets = q.ref_names(argtxt, ('npc', 'loc', 'obj'))
            for a in split_args(argtxt):
                if re.fullmatch(r'[a-z]\w*(?:\.(?:first|second))?', a):
                    lv = a.split('.')[0]
                    bm = None
                    for bm in re.finditer(r'for\s*\(\s*\(?[\w\s,]*\b' + lv + r'\b[\w\s,]*\)?\s+in\s+([A-Z]\w*\.\w+)', src[max(0, m.start() - 600):m.start()]):
                        pass
                    if bm:
                        targets += q.ref_names(bm.group(1))
            body = src[k:e]
            if m.group(1).startswith('onEvent') and not targets:
                targets = q.ref_names(body, ('npc',))
                for cm in re.finditer(r'(?<![.\w])([a-z]\w*)\s*\(', body):
                    for (ff, _, b, ee) in q.funcs.get(cm.group(1), []):
                        targets += q.ref_names(q.srcs[ff][b:ee], ('npc',))
            label = m.group(1) + '(' + ','.join(sorted(set(targets)))[:60] + ')'
            out.append((label, sorted(set(targets)), f, k, e))
    return out


def coord_consts(q):
    """(name|None, (x,z,l), file, pos, line) for named constants and inline literals."""
    out = []
    pat = re.compile(r'CoordGrid\(\s*(\d+)\s*,\s*(\d+)\s*(?:,\s*(\d+)\s*)?(?:,\s*(\d+)\s*,\s*(\d+)\s*)?\)'
                     r'|coords\(\s*"(\d+)_(\d+)_(\d+)_(\d+)_(\d+)"\s*\)')
    for f, src in q.srcs.items():
        for m in pat.finditer(src):
            g = m.groups()
            if g[5] is not None:
                l, mx, mz, lx, lz = map(int, g[5:10])
                c = (mx * 64 + lx, mz * 64 + lz, l)
            elif g[3] is not None:
                l, mx, mz, lx, lz = map(int, g[:5])
                c = (mx * 64 + lx, mz * 64 + lz, l)
            else:
                c = (int(g[0]), int(g[1]), int(g[2] or 0))
            if c[0] < 1000:
                continue
            ls = src.rfind('\n', 0, m.start()) + 1
            le = src.find('\n', m.end())
            line = src[ls:le if le > 0 else len(src)]
            nm = re.search(r'\bval\s+(\w+)\s*(?::\s*CoordGrid)?\s*=\s*$', src[ls:m.start()])
            out.append((nm.group(1) if nm else None, c, f, m.start(), line))
    return out


STOP = set('''north south east west near tile tiles spot stand pos coord coords grid inside outside entry exit
start end dest from back front side centre center middle area room floor level upper lower top bottom left right
drop safe return land landing base point player here there spawn location range radius walk path step steps
outer inner first second third last next prev the and with jump arrive arrival tele teleport target home'''.split())


def name_tokens(name):
    return {t.rstrip('s') if len(t) > 4 else t for t in words(name) if len(t) >= 4 and t not in STOP}


def chebyshev(a, b):
    return max(abs(a[0] - b[0]), abs(a[1] - b[1]))


def check_coords(q, steps, emit, stats):
    for s in steps:
        s['tok'] = {t.rstrip('s') if len(t) > 4 else t for t in words(s['var'])}
    used_names = {}
    for f, src in q.srcs.items():
        for fn, lst in q.funcs.items():
            for (ff, _, b, e) in lst:
                if ff == f:
                    used_names.setdefault((f, b, e), fn)
    n_linked = 0
    by_ident = {}
    for src in q.srcs.values():
        for ln in src.split('\n'):
            for ident in set(re.findall(r'\b[A-Z][A-Z0-9_]+\b', ln)):
                by_ident.setdefault(ident, []).append(ln)
    for name, c, f, pos, line in coord_consts(q):
        links, how = [], ''
        if name:
            uses = [ln for ln in by_ident.get(name, []) if not re.search(r'\bval\s+' + name + r'\b', ln)]
            if uses and all(DEST_RE.search(ln) for ln in uses):
                stats['dest'] += 1
                continue  # a destination/spawn tile: QH points at the thing you click, not where you land
            toks = name_tokens(name)
            for s in steps:
                if toks & s['tok'] or any(t in tn for t in toks for tn in s['targets']):
                    links.append(s)
            how = 'name'
        if not links:
            refs = []
            if name:
                for (ff, b, e), fn in used_names.items():
                    body = q.srcs[ff][b:e]
                    for um in re.finditer(r'\b' + name + r'\b', body):
                        ls = body.rfind('\n', 0, um.start()) + 1
                        le = body.find('\n', um.end())
                        if not TELEPORT_RE.search(body[ls:le if le > 0 else len(body)]):
                            refs += q.ref_names(body, ('npc', 'loc'))
                            break
            elif not TELEPORT_RE.search(line):
                refs = q.ref_names(line, ('npc', 'loc'))
            refs = set(refs)
            if refs:
                links = [s for s in steps if any(related(r, t) for r in refs for t in s['targets'])]
                how = 'ref'
        if not links:
            continue
        n_linked += 1
        bestp, bests, bd = None, None, None
        for s in links:
            for p in s['points']:
                d = chebyshev(c, p)
                if d > FAR:
                    continue  # another place sharing the noun (a different shipyard/cave): not this thing
                # same spot on another plane = top/bottom of the same stairs/ladder: QH marks the object
                rank = (d, p[2] != c[2])
                if bd is None or rank < bd:
                    bd, bestp, bests = rank, p, s
        if bd is None:
            stats['far-only'] += 1
            continue
        bd = bd[0]
        if bd > (NPC_RADIUS if bests['cls'] == 'NpcStep' else RADIUS):
            key = name or f'{c[0]},{c[1]},{c[2]}'
            dist = f'{bd} tiles' + (', other plane' if bestp[2] != c[2] else '')
            emit('COORD-MISMATCH', key,
                 f'{key} {c[0]},{c[1]},{c[2]} vs QH {bests["var"]} {bestp[0]},{bestp[1]},{bestp[2]} ({dist}, {how} link, {len(links)} linked)')
    return n_linked


def check_meaning(q, byv, emit, stats):
    bad = {}
    for label, targets, f, b, e in triggers(q):
        if not targets:
            continue
        ws = []
        writes_from(q, f, b, e, None, 0, set(), ws)
        if len({tuple(g) for g, _ in ws if g}) >= DISPATCH:
            stats['dispatcher'] += 1
            continue
        for g, to in ws:
            if g is None:
                stats['unguarded'] += 1
                continue
            froms = [v for v in g if v in byv and v != to]
            if not froms:
                stats['from-not-qh'] += 1
                continue
            qt = set()
            for v in froms:
                for lf in byv[v]:
                    qt |= set(lf['targets']) | set(lf['items'])
            if not qt:
                stats['no-qh-target'] += 1
                continue
            stats['checked'] += 1
            if any(related(t, x) for t in targets for x in qt):
                continue
            fr = froms[0] if len(froms) == 1 else f'{froms[0]}..{froms[-1]}'
            ent = bad.setdefault(f'{fr}->{to}', [set(), set(), qt])
            ent[0] |= set(targets)
            ent[1].add(label.split('(')[0])
    for key, (tg, via, qt) in sorted(bad.items(), key=lambda kv: int(re.match(r'\d+', kv[0]).group(0))):
        fr = key.split('->')[0]
        emit('MEANING-MISMATCH', key,
             f'{key} via {"/".join(sorted(via))} on {"/".join(sorted(tg))[:90]}; '
             f'QH {fr} targets {",".join(sorted(qt))[:120]}')


# ---------------------------------------------------------------- qh_steps.tsv (regen / offline load)

def clean(t, n=200):
    return re.sub(r'\s+', ' ', t).strip()[:n]


def regen(qh_path):
    qhroot = os.path.join(os.path.expanduser(qh_path), 'src/main/java/com/questhelper/helpers')
    qh_dirs = {}
    for kind in ('quests', 'miniquests', 'mischelpers'):
        p = os.path.join(qhroot, kind)
        if os.path.isdir(p):
            for d in sorted(os.listdir(p)):
                if os.path.isdir(os.path.join(p, d)):
                    qh_dirs.setdefault(d, os.path.join(p, d))
    if not qh_dirs:
        sys.exit(f'qh_semantic: no Quest Helper helpers under {qhroot}')
    n = 0
    with open(STEPS_TSV, 'w', encoding='utf-8', newline='\n') as w:
        w.write('\n'.join(HEADER) + '\n')

        def row(qd, v, lf):
            pts = ';'.join(f'{x},{z},{p}' for x, z, p in lf['points'])
            w.write(f"{qd}\t{v}\t{lf['var']}\t{lf['cls']}\t{','.join(lf['targets'])}\t{pts}\t"
                    f"{clean(lf['text'])}\t{','.join(lf['items'])}\n")

        for qd in sorted(qh_dirs):
            qh = QHHelper(qh_dirs[qd])
            byv = qh.by_value()
            if not byv:
                w.write(f'{qd}\tnone\t\t\t\t\t\t\n')
                continue
            n += 1
            written = set()
            for v in sorted(byv):
                for lf in byv[v]:
                    row(qd, v, lf)
                    written.add((lf['var'], tuple(lf['targets']), tuple(lf['points'])))
            for lf in qh.all_steps():  # definitions not already listed under a value
                if (lf['var'], tuple(lf['targets']), tuple(lf['points'])) not in written:
                    row(qd, '-', lf)
            del qh
    print(f'qh_semantic: wrote {os.path.relpath(STEPS_TSV)} ({n} helpers with steps, {len(qh_dirs)} dirs)')


def load_steps():
    """{helper_dir: (byv {value: [leaf]}, steps [leaf with points])}; helpers without steps map to None."""
    out = {}
    for line in open(STEPS_TSV, encoding='utf-8'):
        if line.startswith('#') or not line.strip():
            continue
        p = line.rstrip('\n').split('\t')
        p += [''] * (8 - len(p))
        qd, v = p[0], p[1]
        if v == 'none':
            out.setdefault(qd, None)
            continue
        ent = out.get(qd)
        if ent is None:
            ent = out[qd] = ({}, [])
        lf = {'var': p[2], 'cls': p[3], 'targets': [t for t in p[4].split(',') if t],
              'points': [tuple(map(int, x.split(','))) for x in p[5].split(';') if x],
              'text': p[6], 'items': [t for t in p[7].split(',') if t]}
        if v == '-':
            ent[1].append(lf)
        else:
            ent[0].setdefault(int(v), []).append(lf)
    for ent in out.values():  # coords linking sees every step with a point: listed ones + definitions
        if ent:
            have, extra = set(), []
            for v in sorted(ent[0]):
                for lf in ent[0][v]:
                    k = (lf['var'], tuple(lf['targets']), tuple(lf['points']))
                    if lf['points'] and lf['var'] != '(inline)' and k not in have:
                        have.add(k)
                        extra.append(dict(lf))
            ent[1][:0] = extra
    return out


# ---------------------------------------------------------------- trace mode

SKIP_KINDS = re.compile(r'^(Give|StandAt|Expect\w*|Server|SetVar\w*)$')
TRACE_RADIUS = 10
JOURNAL_MIN = 0.2
JSTOP = set('''that this with your have from then they them their there what when where will into about after
before again must need needs should would could just more some also been were said tell told talk speak find
make take give back over only very well like know get got going'''.split())


def jtokens(t):
    t = re.sub(r'<[^>]+>', ' ', t)
    return {w.rstrip('s') for w in re.findall(r'[a-z]{4,}', t.lower()) if w not in JSTOP}


def read_traces(trace_dir):
    for root, _, files in os.walk(trace_dir):
        for fn in sorted(files):
            if not (fn.startswith('TEST-') and fn.endswith('.xml')):
                continue
            with open(os.path.join(root, fn), encoding='utf-8', errors='replace') as fh:
                for raw in fh:
                    if 'QH-TRACE' not in raw:
                        continue
                    for seg in html.unescape(raw).split('\n'):
                        i = seg.find('QH-TRACE\t')
                        if i < 0:
                            continue
                        f = seg[i:].rstrip('\r').split('\t')
                        if len(f) >= 7:
                            f += [''] * (8 - len(f))
                            yield f[1:8]


def check_traces(trace_dir, qh_all, our_dirs, alias, emit_for, stats, own_dirs=(), only=None):
    seen = set()
    for quest, before, after, kind, targets, tile, journal in read_traces(trace_dir):
        stats['trace-lines'] += 1
        k = norm(quest)
        d = our_dir(k, our_dirs) or k
        if only is not None and d not in only:
            continue  # --quest: own-number status is only known for the quests checked
        qd = qd_for(d, qh_all, alias) if d in our_dirs else (best(k, list(qh_all)) or None)
        ent = qh_all.get(qd) if qd else None
        if not ent or not before.strip().isdigit() or not after.strip().isdigit():
            stats['trace-unmatched'] += 1
            continue
        byv = ent[0]
        b, a = int(before), int(after)
        tg = [t.strip() for t in re.split(r'[>,]', targets) if t.strip()]
        emit = emit_for(d)
        sig = (d, b, a, kind, targets)
        if sig in seen:
            continue
        seen.add(sig)
        if d in own_dirs:  # still on our own numbers: real_state_values.py backlog, not a meaning diff
            stats['trace-own'] += 1
        elif b in byv and tg and not SKIP_KINDS.match(kind):
            leaves = byv[b]
            qt = set()
            for lf in leaves:
                qt |= set(lf['targets']) | set(lf['items'])
            if qt:
                stats['trace-checked'] += 1
                match = [lf for lf in leaves if any(related(t, x) for t in tg for x in lf['targets'] + lf['items'])]
                if not match:
                    emit('TRACE-MEANING', f'{b}->{a}:{kind}:{targets}',
                         f'{b}->{a} {kind} on {targets}; QH {b} targets {",".join(sorted(qt))[:120]}')
                else:
                    pts = [p for lf in match for p in lf['points']]
                    m = re.match(r'\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)', tile)
                    if pts and m:
                        c = tuple(map(int, m.groups()))
                        dist, p = min((chebyshev(c, p), p) for p in pts)
                        if dist > FAR:
                            stats['trace-far'] += 1  # instance copy / underground counterpart / post-travel tile
                        elif dist > TRACE_RADIUS:
                            emit('TRACE-COORD', f'{b}->{a}:{kind}:{targets}',
                                 f'{b}->{a} {kind} on {targets} at {c[0]},{c[1]},{c[2]} vs QH {p[0]},{p[1]},{p[2]} '
                                 f'({dist} tiles)')
        if a in byv and journal.strip():
            jt = jtokens(journal)
            qtext = ' '.join(lf['text'] for lf in byv[a])
            qtok = jtokens(qtext)
            if len(jt) >= 3 and qtok:
                score = len(jt & qtok) / len(jt)
                if score < JOURNAL_MIN:
                    emit('TRACE-JOURNAL', f'{a}:{clean(journal, 40)}',
                         f'at {a} journal "{clean(journal, 80)}" vs QH "{clean(qtext, 100)}" (overlap {score:.0%})')


# ---------------------------------------------------------------- main

def load_allow():
    allow = set()
    if os.path.exists(ALLOW):
        for line in open(ALLOW, encoding='utf-8'):
            if line.startswith('#') or not line.strip():
                continue
            p = line.rstrip('\n').split('\t')
            if len(p) >= 3:
                allow.add((p[0], p[1], p[2]))
    return allow


def our_dir(n, dirs):
    """Quest name (normed) -> our dir. ALIAS first (longest QH-name prefix): best() alone lands "Elemental
    Workshop II" on elementalworkshop1, "Fairytale II - Cure a Queen" on fairytale1, misses fenkenstrain."""
    al = sorted(((len(v), k) for k, v in ALIAS.items() if k in dirs and n.startswith(v)), reverse=True)
    return al[0][1] if al else best(n, dirs)


def load_owners(dirs):
    own = {}
    if os.path.exists(OWNERS):
        for line in open(OWNERS, encoding='utf-8'):
            if line.startswith('#') or '\t' not in line:
                continue
            name, owner = line.rstrip('\n').split('\t')[:2]
            d = our_dir(norm(name), dirs)
            if d:
                own.setdefault(d, owner.strip())
    return own


ALIAS = {'fairytale1': 'fairytalei', 'fairytale2': 'fairytaleii', 'elementalworkshop1': 'elementalworkshopi',
         'elementalworkshop2': 'elementalworkshopii', 'porcine': 'aporcineofinterest',
         'ruffsituation': 'aruffsituation', 'soulsbane': 'asoulsbane', 'romeojuliet': 'romeoandjuliet',
         'fenkenstrain': 'creatureoffenkenstrain', 'barcrawl': 'alfredgrimhandsbarcrawl',
         'birdsandwasps': 'thebirdsandthewasps'}


def qd_for(d, qh_all, alias=ALIAS):
    k = norm(d)
    return alias.get(k) if alias.get(k) in qh_all else best(k, list(qh_all))


GATING = ('COORD-MISMATCH', 'MEANING-MISMATCH', 'TRACE-MEANING', 'TRACE-COORD')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--qh', default='~/code/quest-helper', help='Quest Helper checkout (only read with --regen)')
    ap.add_argument('--regen', action='store_true', help='re-parse Quest Helper and rewrite qh_steps.tsv')
    ap.add_argument('--quest', action='append', help='limit to our quest dir(s)')
    ap.add_argument('--trace', help='dir of JUnit XML (TEST-*.xml) with QH-TRACE stdout lines')
    ap.add_argument('--out', default=REPORT_TSV, help='report TSV path')
    ap.add_argument('--strict', action='store_true')
    a = ap.parse_args()
    t0 = time.time()
    if a.regen:
        regen(a.qh)
    if not os.path.exists(STEPS_TSV):
        sys.exit(f'qh_semantic: {STEPS_TSV} missing; run with --regen --qh <quest-helper checkout>')
    qh_all = load_steps()
    ours = sorted(d for d in os.listdir(QUESTS) if os.path.isdir(os.path.join(QUESTS, d)) and d != 'framework')
    all_ours = list(ours)
    if a.quest:
        ours = [d for d in ours if d in a.quest]
    owners = load_owners(all_ours)
    refs_all = load_refs(QUESTS)
    allow = load_allow()
    stats = {'checked': 0, 'unguarded': 0, 'from-not-qh': 0, 'no-qh-target': 0, 'dispatcher': 0, 'dest': 0,
             'far-only': 0, 'trace-lines': 0, 'trace-unmatched': 0, 'trace-checked': 0, 'trace-own': 0, 'trace-far': 0}
    own_numbers, translated = [], []
    counts = {c: 0 for c in GATING + ('TRACE-JOURNAL',)}
    suppressed, compared, unchecked, coords_linked = 0, 0, [], 0
    os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    rep = open(a.out, 'w', encoding='utf-8', newline='\n')
    rep.write('# qh_semantic.py report: quest\towner\tcheck\tkey\tdetail\n')
    lines, emitted = [], set()

    def emit_for(d):
        owner = owners.get(d, 'world')

        def emit(check, key, detail):
            nonlocal suppressed
            if (d, check, key) in emitted:
                return
            emitted.add((d, check, key))
            if (d, check, key) in allow:
                suppressed += 1
                return
            counts[check] += 1
            rep.write(f'{d}\t{owner}\t{check}\t{key}\t{detail}\n')
            lines.append(f'  {check} {d}: {detail}')
        return emit

    for d in ours:
        qd = qd_for(d, qh_all)
        ent = qh_all.get(qd) if qd else None
        if not ent or not ent[0]:
            unchecked.append(d)
            continue
        byv, steps = ent
        compared += 1
        q = OurQuest(os.path.join(QUESTS, d), refs_all)
        emit = emit_for(d)
        coords_linked += check_coords(q, steps, emit, stats)
        alls = '\n'.join(q.srcs.values())
        written = {q.val(t) for t in q.write_re.findall(alls)} - {None}
        own = sorted(v for v in written if v <= max(byv) and v not in byv)
        if re.search(r'\bfun\s+(?:\w+\.)?real\s*\(', alls):
            translated.append(d)  # stage names stored through real(stage): constants are not varp values
        elif own:
            own_numbers.append(f'{d}{own[:6]}'.replace(' ', ''))
        else:
            check_meaning(q, byv, emit, stats)
        del q
    if a.trace:
        own_dirs = {o.split('[')[0] for o in own_numbers}
        check_traces(a.trace, qh_all, all_ours, ALIAS, emit_for, stats, own_dirs, set(ours) if a.quest else None)
    rep.close()
    print(f'qh_semantic: {compared} quests compared, {len(unchecked)} UNCHECKED (no Quest Helper match), '
          f'{time.time() - t0:.1f}s')
    print(f'  COORDS: {coords_linked} identity-linked coords, {counts["COORD-MISMATCH"]} COORD-MISMATCH '
          f'(skipped: {stats["dest"]} destination-only tiles, {stats["far-only"]} linked only to far namesakes)')
    print(f'  MEANING: {stats["checked"]} writes checked, {counts["MEANING-MISMATCH"]} MEANING-MISMATCH '
          f'(skipped: {stats["unguarded"]} unguarded, {stats["from-not-qh"]} from-value not a QH key, '
          f'{stats["no-qh-target"]} QH steps without targets, {stats["dispatcher"]} dispatcher triggers)')
    if translated:
        print('  MEANING not checked (TRANSLATED: fun real(stage) maps stage names to QH values; TRACE still '
              'checks them): ' + ' '.join(translated))
    if own_numbers:
        print('  MEANING not checked (own numbers, see real_state_values.py): ' + ' '.join(own_numbers))
    if a.trace:
        print(f'  TRACE: {stats["trace-lines"]} QH-TRACE lines ({stats["trace-unmatched"]} unmatched quest/value), '
              f'{stats["trace-checked"]} checked ({stats["trace-own"]} on own numbers skipped, {stats["trace-far"]} TRACE-COORD > {FAR} tiles skipped), {counts["TRACE-MEANING"]} TRACE-MEANING, '
              f'{counts["TRACE-COORD"]} TRACE-COORD, {counts["TRACE-JOURNAL"]} TRACE-JOURNAL (report-only)')
    print(f'  suppressed by qh_semantic_allow.tsv: {suppressed}; per-line report: {os.path.relpath(a.out)}')
    for ln in lines:
        print(ln)
    if unchecked:
        print('  UNCHECKED: ' + ' '.join(unchecked))
    trace = counts['TRACE-MEANING'] + counts['TRACE-COORD']
    print(f'QH-SEMANTIC quests={compared} coord={counts["COORD-MISMATCH"]} meaning={counts["MEANING-MISMATCH"]} '
          f'trace={trace} unchecked={len(unchecked)} journal={counts["TRACE-JOURNAL"]}')
    return 1 if a.strict and any(counts[c] for c in GATING) else 0


if __name__ == '__main__':
    sys.exit(main())
