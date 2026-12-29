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
     TRACE-JOURNAL  report-only: the journal's current text at `after` (journalLine; an old trace's single
                    last dark-blue line is widened to its snapshot's whole current block from the journal
                    file) vs QH's leaves at `after` (all texts + target/item names as words, stemmed):
                    flagged when it names an npc QH points at only at other values and none QH has at
                    `after` (unless >= 50% of its words are QH's; a Wiki/QH step-order difference can trip
                    it: Biohazard meets Omart at 2, QH's Omart step is 4), or when it names nothing QH's
                    `after` names and fits QH's neighbouring value >= 50% and twice as well (a step
                    behind/ahead: Biohazard a5ae5d771^ at 3 "Use bird feed on the watchtower fence", 75% at
                    2), or when < 20% of its words (best of whole / without (notes) / first sentence)
                    appear in QH's. Quests on
                    their own numbers are skipped here too (`after` is not QH's value), and journals that
                    are the Wiki's transcript of the OSRS journal (narrative, "I spoke to ...": OSRS's words).
   Identical lines are deduped; the allow TSV applies (key as printed). Quests still on their own numbers
   (see MEANING) skip TRACE-MEANING/TRACE-COORD (real_state_values.py backlog); TRANSLATED quests (a
   `fun real(stage)` mapping) skip only the static MEANING check, their traces read the real varp.
   Names relate across multinpc/variant tokens (_multi, _vis, _parent/_child, _afflicted, _Nop(s), digits).
   Field 9 (optional, newer runners): the player's tile BEFORE the step (x,z,level); 8-field lines still parse.
   TRACE noise rules (each counted on the "noise filters" summary lines):
     NPC-FAMILY (MEANING + TRACE-MEANING, `family`): npc names linked by one cache multinpc table under ANY var
                (base<->child, sibling children) or by one display name shared by 2..8 npc types
                (npc_multinpc_families.tsv, --regen-npc-families): gardenoftranquillity 10->20 wom_multi =
                wise_old_man; magearena 2->3 kologre = arenamage2 (both "Kolodion"); porcine 20->25
                slayer_master_9 -> porcine_spria. Exact members (or a member's stem) only, no prefix rule.
     ALIAS (MEANING + TRACE-MEANING, `alias`): names equal after dropping _vis/_multi*/_1op/_Nops/_levelN/digits,
                mood tokens (_happy/_sad/..) and a double door's l/r half: touristtrap 27->30
                tourtrap_qip_irena_multi_sad = tourtrap_qip_irena_happy; shadesofmortton 15->20 shade_level1 ->
                shadeshadow_level1 (prefix). Then the coord check runs on the matched step.
     QH-TEXT (`qhtext`): every significant word (>= 4 chars, >= one of 5; not generic: door/house/..; the
                helper's quest prefix favour_/zogre_ dropped) of a trace target is in QH's step texts/step vars
                at `before`, ids or not: zogre 10->12 zogre_slash_bash ("kill Slash Bash"), onesmallfavour
                177->180 favour_weathervane_broken. (`text` above only looks at QH steps with no ids.)
     QH-EMPTY: never skipped. A `before` whose QH steps name no ids at all is not comparable: counted on the
                report-only UNVERIFIABLE line (not in trace=), as are TRACE-MEANING lines where a target-less
                QH step at `before` may be the trigger (enlightenedjourney 70->80 talkToAugusteWithDye).
     TRACE-COORD (`TRACE-COORD noise filters` line), in this order:
       instance  D: the trace tile is in a quest instance range (qh_trace_instances.tsv): forgettabletale
                 100->105 forget_train_cart (story-train area 1860-1915, 4950-4985);
       before    E: a travel step (TRAVEL_NAME target: a voyage/teleport talk, ladder/rope/boat loc) or a
                 tile > FAR whose step moved the player > 10 tiles: the BEFORE tile (field 9) is compared
                 instead: pandemonium 0->20 sailing_intro_will_sarim, depthsofdespair 6->7
                 hosidiusquest_rope_top; never min(before, after) for other steps;
       wander    B: npc kinds (NpcOp/Kill*/NpcKilled/UseOnNpc): dist <= TRACE_RADIUS + the npc type's wander
                 range (world-spawns wander_ranges.tsv, else the engine default 5; the spawn TOMLs carry
                 none). NB: the brief's "wander + 5, default 0" would be stricter than the old radius 10 and
                 change nothing; this is TRACE_RADIUS + wander: onesmallfavour 5->10 jungleforester_m (11),
                 coldwar 90->100 peng_kgp_tie (12);
       multisite C: a loc type placed more than once (qh_loc_sites.tsv, --regen-loc-sites; 2..24 instances
                 > 10 apart, multiloc children under their placed base): QH's point is within 5 of one
                 instance and the trace tile within 10 of another: waterfall 5->10 chalice (copy at
                 2565,9911 L1), shadesofmortton 70->75 temple_pyre_logs (another Mort'ton pyre).
     Not implemented on purpose: "no QH value strictly between before and after is fine" (it would hide
     Biohazard 2->3, Omart before the watchtower).
   SPLIT-VAR: QH helpers keyed on another var than our QuestDef (qh_helper_vars.tsv, written by --regen from
   QuestHelperQuest.java; Shield of Arrav's Phoenix/Black Arm helpers on varps phoenixgang/blackarmgang vs our
   quest-list varbit shieldofarrav). qh_steps.tsv also holds each such class alone as <dir>@<var>; the runner
   traces changes of those vars as `Quest Name@var`, compared on that class's keys (key prefix `var@`; no
   journal check, the journal follows the quest-list var); the quest-list-var lines of such quests are skipped
   entirely (counted: their values are not QH's keys). Fenkenstrain's fenk_quest is kept equal to our varbit,
   so its `@fenk_quest` lines carry the same checks under the helper's own var.

5. END-STATE (every quest dir, Quest Helper match or not): each QuestDef(complete = X) must equal the
   cache's quest:endstate (dbtable `quest` column 19) of its listRow (default `quest_` + lowercased name),
   and its varp/varbit must be the var cs2 [proc,quest_progress_get] reads for that row (the client's
   quest list, [proc,quest_status_get], shows complete when that var >= endstate). Keys: <row>:complete,
   <row>:var, <row>:row (listRow not in the table). Source: the committed quest_end_states.tsv.

6. MULTIVAR (every quest dir): the cache's multinpc/multiloc tables keyed on the quest's progress var (QuestDef
   varp/varbit, or the cache row's var) say which npc/loc child shows at each value (kids[v], else the
   default or nothing; a child with no ops counts as not shown). For each trigger whose targets (npcs/locs of
   the quest's own refs, list fields expanded) are in such a table, at every stage V it acts on (the guard
   values around its state writes, followed into callees like MEANING, plus `if (state != X) { ..return }`,
   and a `wants = { state == A || state in B until C }` lambda; open-ended wants like `state < COMPLETE`
   are skipped) the cache must show one of the targets at V. A base target must show a child with ops; a
   child target must be shown by one of its bases. When a child sits under several bases (Drezel: cell and
   mausoleum) and a function on the call chain is named for one base's ref field (talkDrezelMausoleum ->
   drezel_mausoleum), only that base counts. TRANSLATED quests map V through `fun real(stage)`. Key
   <name>@<stored V>. Skipped (counted): children also in a table on another var or spawned on their own
   (content npc TOMLs); a write at V that another trigger whose target shows at V also reaches (shared
   helper). Writers here are wider than MEANING's (any local fun passing its Int on to a writer, Obj.CONST).
   MULTIVAR-GAP (report-only): a child our code uses that a table shows only at values we never store
   (a cache stage we skip); key <base>:<child>. Source: the committed quest_multivars.tsv.

Offline by default: the checks read the committed qh_steps.tsv, quest_end_states.tsv and quest_multivars.tsv
(CI has no Quest Helper checkout or cache) and never rewrite them. --regen re-parses Quest Helper (--qh PATH)
and rewrites qh_steps.tsv first; --regen-endstates re-reads the vanilla cache (--cache DIR) and rewrites
quest_end_states.tsv; --regen-multivars re-reads the cache's npc/loc configs and rewrites quest_multivars.tsv
(run it after --regen-endstates, it reads the quest vars from that file). --regen also rewrites qh_helper_vars.tsv
(SPLIT-VAR); --regen-npc-families rewrites npc_multinpc_families.tsv; --regen-loc-sites rewrites qh_loc_sites.tsv
(run it after --regen: it keeps the loc types qh_steps.tsv targets). qh_trace_instances.tsv is hand-kept.

Usage (repo root):
  python -I tools/quest-check/qh_semantic.py [--quest DIR ...] [--trace DIR] [--out PATH] [--strict]
  python -I tools/quest-check/qh_semantic.py --regen [--qh ~/code/quest-helper]
  python -I tools/quest-check/qh_semantic.py --regen-endstates [--cache ~/code/rsmod/.data/cache/vanilla]
  python -I tools/quest-check/qh_semantic.py --regen-multivars [--cache ~/code/rsmod/.data/cache/vanilla]
  python -I tools/quest-check/qh_semantic.py --regen-npc-families --regen-loc-sites [--cache DIR]
  --quests ROOT: read quest dirs from ROOT instead (e.g. a scratch copy of an old revision's quest files).
  --strict: exit 1 on any unsuppressed COORD/MEANING/TRACE-MEANING/TRACE-COORD/END-STATE/MULTIVAR line
  (TRACE-JOURNAL and MULTIVAR-GAP never fail). Report TSV: --out (default .data/quest-check/qh_semantic.tsv).
  Last line, for the CI gate:
  QH-SEMANTIC quests=<n> coord=<n> meaning=<n> trace=<n> unchecked=<n> journal=<n> endstate=<n> multivar=<n>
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
ID_RE = re.compile(r'\b(?:NpcID|ObjectID|ItemID|QHObjectID|NullObjectID|NullNpcID)\.(_?[A-Z0-9][A-Z0-9_]*)\b')
TODO_RE = re.compile(r'\b\d+\s*/\*\s*TODO\b[^*]*\*/')  # QH's `1 /* TODO */` id placeholder: never an id
STEP_ID_KIND = (('NpcStep', 'npc'), ('ObjectStep', 'loc'))  # step classes whose 2nd argument is the target id
STEPS_ID_ALLOW = os.path.join(HERE, 'qh_steps_id_allow.tsv')


def gamevals(text):
    """Lowercased gameval names in text; QH escapes a name that starts with a digit (NpcID._0_39_54_X)."""
    return {x[1:].lower() if x.startswith('_') else x.lower() for x in ID_RE.findall(text)}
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


ALIAS_TOK = re.compile(r'^(multi\w*|vis|visible|noop|\d*ops?|level\d+|\d+|happy|sad|angry|upset|worried|scared|'
                       r'cutscene|normal|default|active|inactive|fake)$')
DOOR_HALF = re.compile(r'^(.*(?:door|gate)\w*?)_?[lr]$')


def alias_stem(n):
    """ALIAS: the name without variant/mood tokens (_vis, _multi*, _1op/_2ops, _level1, _happy/_sad, digits) and
    without a double door's l/r half: tourtrap_qip_irena_multi_sad = tourtrap_qip_irena_happy; shade_level1 ->
    shade (prefix of shadeshadow_level1 -> shadeshadow)."""
    n = '_'.join(t for t in n.split('_') if not ALIAS_TOK.match(t))
    m = DOOR_HALF.match(n)
    return m.group(1) if m and len(m.group(1)) >= 6 else n


def alias_related(a, b):
    sa, sb = alias_stem(a), alias_stem(b)
    if (sa, sb) == (a, b) or len(sa) < 4 or len(sb) < 4:
        return False
    # a one-word leftover (swan_multioutside -> swan) would contain-match every swan_* name: both one word, or neither
    if ('_' in sa) != ('_' in sb):
        return False
    return related(sa, sb)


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
    SYMS = {}  # 'npc'/'loc' -> {id: name}: maps QH's raw int ids (--regen sets it from .data/symbols)

    def __init__(self, d, files=None):
        self.dir = os.path.basename(d)
        files = files or sorted(glob.glob(os.path.join(d, '*.java')))
        src = '\n'.join(strip_comments(TODO_RE.sub('QH_TODO', read(f))) for f in files)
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
            out |= gamevals(rhs)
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
                found = gamevals(body)
                kind = next((k for c, k in STEP_ID_KIND if cls.endswith(c)), None)
                idarg = args[1].strip() if kind and len(args) > 1 else ''
                if idarg:
                    found |= self.arg_ids(idarg, kind)
                targets = sorted(found)
                pts = [tuple(map(int, p)) for p in WP_RE.findall(body)]
                txt = STR_RE.findall(body)
                items = set()
                for a in args[1:]:
                    if re.fullmatch(r'[a-z]\w*', a) and a in self.assigns:
                        items |= self.req_items(a)
                out.append({'var': var, 'cls': cls, 'targets': targets, 'points': pts,
                            'text': txt[0] if txt else '', 'items': sorted(items - set(targets)),
                            'idarg': idarg})
            for cm in re.finditer(r'\.\s*(addStep|addAlternateNpcs|addAlternateObjects)\s*\(', chain):
                k = cm.end() - 1
                a = split_args(chain[k + 1:match_close(chain, k)])
                if cm.group(1) == 'addStep' and a:
                    out += self.leaves(a[-1], '(inline)', depth + 1, seen)
                elif out:
                    out[0]['targets'] = sorted(set(out[0]['targets']) | gamevals(','.join(a)))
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
                            lf['targets'] = sorted(set(lf['targets']) | gamevals(a))
            return out
        return []

    def arg_ids(self, a, kind, depth=0):
        """Target names behind a step's id argument: gamevals, raw ints / int[] literals (via SYMS), or a
        local/field var holding either (up to 3 hops). Unresolvable (QH_TODO, an outside enum) -> empty."""
        a = a.strip()
        out = gamevals(a)
        if re.fullmatch(r'\d+|new\s+int\s*\[\s*\]\s*\{[\d\s,]*\}', a):
            syms = self.SYMS.get(kind, {})
            out |= {syms[n] for n in re.findall(r'\d+', a) if n in syms}
        elif depth < 3 and re.fullmatch(r'[A-Za-z_]\w*', a) and a in self.assigns:
            for rhs in self.assigns[a]:
                if rhs != a:
                    out |= self.arg_ids(rhs, kind, depth + 1)
        return out

    def lost_ids(self):
        """(step var, id argument) of every step that names a target id QH-side but kept none."""
        leaves = [lf for lfs in self.by_value().values() for lf in lfs] + self.all_steps()
        return {(lf['var'], lf['idarg']) for lf in leaves if lf.get('idarg') and not lf['targets']}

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
            raw = {}
            for p in parts[1:]:
                fm = re.match(r'(\w+)', p)
                names = re.findall(r'find\(\s*"([^"]+)"', p)
                if fm and names:
                    fields[fm.group(1)] = (REF_KIND[m.group(2)], names)
                    raw[fm.group(1)] = p[fm.end():]
            # listOf(malcolm, find("x")): a bare sibling field inside a list field adds its names
            for fld, text in raw.items():
                for sib in re.findall(r'(?<![."\w])([a-z]\w*)\b(?!\s*\()', text):
                    if sib != fld and sib in fields:
                        fields[fld][1].extend(n for n in fields[sib][1] if n not in fields[fld][1])
            refs.setdefault(d, {}).setdefault(m.group(1), {}).update(fields)
    return refs


class OurQuest:
    def __init__(self, path, refs_all):
        self.dir = os.path.basename(path)
        self.files = sorted(glob.glob(os.path.join(path, '**', '*.kt'), recursive=True))
        self.srcs = {f: re.sub(r'//[^\n]*', '', read(f)) for f in self.files}
        local = refs_all.get(self.dir, {})
        self.local_refs = local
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
    """(label, targets, file, body_start, body_end, args) for each trigger with a trailing lambda."""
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
            out.append((label, sorted(set(targets)), f, k, e, args))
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
    for label, targets, f, b, e, _ in triggers(q):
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
            if any(family_related(t, x) for t in targets for x in qt):
                stats['family'] += 1
                continue
            if any(alias_related(t, x) for t in targets for x in qt):
                stats['alias'] += 1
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


HELPER_VARS_TSV = os.path.join(HERE, 'qh_helper_vars.tsv')
HELPER_VARS_HEADER = [
    '# Quest Helper helpers whose progress var (QuestHelperQuest.java: QuestVarPlayer / QuestVarbits, mapped to our .sym',
    "# names by id or VarbitID/VarPlayerID gameval) differs from our QuestDef's var. qh_steps.tsv keeps each such helper",
    '# class under <helper_dir>@<var> as well; PlaythroughRunner traces changes of these vars as `Quest Name@var` and',
    '# qh_semantic.py compares those lines on that helper (SPLIT-VAR). Read by the runner as a repo file (CI offline).',
    '# Regenerate: python -I tools/quest-check/qh_semantic.py --regen --qh ~/code/quest-helper',
    '# our_dir\tour QuestDef name (the runner matches its quest by it)\tour_var\thelper_dir\thelper_class\tqh_var',
]


def qh_helper_vars(qh_path, symdir):
    """QuestHelperQuest.java enum -> [(helper_dir, class, 'varp:x'|'varbit:x', java file)] for quest helpers."""
    base = os.path.join(os.path.expanduser(qh_path), 'src/main/java/com/questhelper')
    src = read(os.path.join(base, 'questinfo', 'QuestHelperQuest.java'))
    consts = {}
    for kind, fn in (('varp', 'QuestVarPlayer.java'), ('varbit', 'QuestVarbits.java')):
        syms = _sym(kind, symdir)
        for m in re.finditer(r'^\s*([A-Z][A-Z0-9_]*)\(\s*(?:(\d+)|(?:VarbitID|VarPlayerID)\.([A-Z0-9_]+))\s*\)',
                             read(os.path.join(base, 'questinfo', fn)), re.M):
            # A gameval can't start with a digit in Java: VarbitID._100GOBLIN is our 100goblin.
            name = syms.get(m.group(2)) if m.group(2) else re.sub(r'^_(?=\d)', '', m.group(3).lower())
            if name:
                consts[(kind, m.group(1))] = f'{kind}:{name}'
    files = {os.path.splitext(f)[0]: os.path.join(r, f) for r, _, fs in os.walk(os.path.join(base, 'helpers'))
             for f in fs if f.endswith('.java')}
    out = []
    for m in re.finditer(r'^\s*[A-Z][A-Z0-9_]*\(\s*new\s+(\w+)\(\)(.*?)\)\s*[,;]\s*$', src, re.M):
        v = re.search(r'\b(QuestVarPlayer|QuestVarbits)\.([A-Z0-9_]+)', m.group(2))
        f = files.get(m.group(1))
        if v and f and (('varp' if v.group(1) == 'QuestVarPlayer' else 'varbit'), v.group(2)) in consts:
            var = consts[('varp' if v.group(1) == 'QuestVarPlayer' else 'varbit', v.group(2))]
            out.append((os.path.basename(os.path.dirname(f)), m.group(1), var, f))
    return out


def regen_helper_vars(qh_path):
    """HELPER_VARS_TSV: helpers whose var is not our QuestDef's (Shield of Arrav's gang helpers: varps phoenixgang /
    blackarmgang vs our quest-list varbit shieldofarrav) -> [(helper_dir, class, var, file)] to split."""
    symdir = os.path.join(ROOT, '.data', 'symbols')
    if not os.path.exists(os.path.join(symdir, 'varp.sym')):
        symdir = os.path.expanduser('~/code/rsmod/.data/symbols')
    hv = qh_helper_vars(qh_path, symdir)
    steps = load_steps() if os.path.exists(STEPS_TSV) else {}
    qh_names = sorted({h for h, *_ in hv} | set(steps))
    rows, split = [], []
    dirs = [d for d in sorted(os.listdir(QUESTS)) if os.path.isdir(os.path.join(QUESTS, d)) and d != 'framework']
    all_defs = {d: [(n, v) for n, v, _, _ in quest_defs(os.path.join(QUESTS, d)) if v] for d in dirs}
    for d in dirs:
        defs = all_defs[d]
        ours = {v for _, v in defs}
        others = {v for o in dirs if o != d for _, v in all_defs[o]}  # dragonslayer2 is not on Dragon Slayer I's var
        qd = qd_for(d, {h: 1 for h in qh_names})
        for h, cls, var, f in hv:
            if h == qd and ours and var not in ours | others:
                rows.append((d, defs[0][0], ','.join(sorted(ours)), h, cls, var))
                split.append((h, cls, var, f))
            # Several quests of ours in one dir, each on its own var (Recipe for Disaster's parts): each class alone
            # too, or one part's step hides another's wrong number. Rows only, read by RfdProgressTest.
            elif h == qd and len(ours) > 1 and var in ours:
                split.append((h, cls, var, f))
    with open(HELPER_VARS_TSV, 'w', encoding='utf-8', newline='\n') as w:
        w.write('\n'.join(HELPER_VARS_HEADER) + '\n')
        for r in rows:
            w.write('\t'.join(r) + '\n')
    print(f'qh_semantic: wrote {os.path.relpath(HELPER_VARS_TSV)} ({len(rows)} helper classes on another var than ours, '
          f'of {len(hv)} quest helpers)')
    return split


def load_helper_vars():
    """-> {our_dir: {var name: helper_dir@var}} (qh_helper_vars.tsv)."""
    out = {}
    if os.path.exists(HELPER_VARS_TSV):
        for line in open(HELPER_VARS_TSV, encoding='utf-8'):
            if line.startswith('#') or not line.strip():
                continue
            d, _, _, h, _, var = line.rstrip('\n').split('\t')[:6]
            out.setdefault(d, {})[var.split(':')[1]] = f'{h}@{var.split(":")[1]}'
    return out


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
    split = regen_helper_vars(qh_path)
    symdir = os.path.join(ROOT, '.data', 'symbols')
    if not os.path.exists(os.path.join(symdir, 'npc.sym')):
        symdir = os.path.expanduser('~/code/rsmod/.data/symbols')
    QHHelper.SYMS = {'npc': _sym('npc', symdir), 'loc': _sym('loc', symdir)}
    allow = load_steps_id_allow()
    lost = set()
    n = 0
    tmp = STEPS_TSV + '.tmp'
    with open(tmp, 'w', encoding='utf-8', newline='\n') as w:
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
            lost |= {(qd, var, a) for var, a in qh.lost_ids()}
            written = set()
            for v in sorted(byv):
                for lf in byv[v]:
                    row(qd, v, lf)
                    written.add((lf['var'], tuple(lf['targets']), tuple(lf['points'])))
            for lf in qh.all_steps():  # definitions not already listed under a value
                if (lf['var'], tuple(lf['targets']), tuple(lf['points'])) not in written:
                    row(qd, '-', lf)
            del qh
        for qd, cls, var, f in split:  # SPLIT-VAR: the helper class alone, keyed on its own var
            qh = QHHelper(os.path.dirname(f), [f])
            byv = qh.by_value()
            for v in sorted(byv):
                for lf in byv[v]:
                    row(f'{qd}@{var.split(":")[1]}', v, lf)
    # Must-fail: a QH step that names a target id must keep one (117 rows lost theirs unseen until 12-12).
    bad = sorted(x for x in lost if x[:2] not in allow)
    stale = sorted(k for k in allow if k not in {x[:2] for x in lost})
    if bad or stale:
        os.remove(tmp)
        for qd, var, a in bad:
            print(f'qh_semantic: LOST-ID {qd} {var}: QH names {a[:60]!r} but no target resolved')
        for qd, var in stale:
            print(f'qh_semantic: STALE-ALLOW {qd} {var}: resolves now; drop it from {os.path.relpath(STEPS_ID_ALLOW)}')
        sys.exit(f'qh_semantic: --regen refused ({len(bad)} lost id(s), {len(stale)} stale allow row(s)); '
                 f'{os.path.relpath(STEPS_TSV)} left unchanged')
    os.replace(tmp, STEPS_TSV)
    print(f'qh_semantic: wrote {os.path.relpath(STEPS_TSV)} ({n} helpers with steps, {len(qh_dirs)} dirs, '
          f'{len(split)} split-var helper classes, {len(lost)} allowed unresolved id(s))')


def load_steps_id_allow():
    """STEPS_ID_ALLOW: (helper_dir, step var) -> reason, for QH steps whose id cannot resolve."""
    out = {}
    if os.path.exists(STEPS_ID_ALLOW):
        for line in open(STEPS_ID_ALLOW, encoding='utf-8'):
            p = line.rstrip('\n').split('\t')
            if line.startswith('#') or len(p) < 3 or not p[2].strip():
                continue
            out[(p[0], p[1])] = p[2]
    return out


SPLIT_STEPS = {}  # helper_dir@var -> (byv, []) for SPLIT-VAR helper classes


def load_steps():
    """{helper_dir: (byv {value: [leaf]}, steps [leaf with points])}; helpers without steps map to None."""
    out = {}
    SPLIT_STEPS.clear()
    for line in open(STEPS_TSV, encoding='utf-8'):
        if line.startswith('#') or not line.strip():
            continue
        p = line.rstrip('\n').split('\t')
        p += [''] * (8 - len(p))
        qd, v = p[0], p[1]
        if '@' in qd:  # SPLIT-VAR: one helper class on its own var (qh_helper_vars.tsv), kept apart from name matching
            if v.isdigit():
                lf = {'var': p[2], 'cls': p[3], 'targets': [t for t in p[4].split(',') if t],
                      'points': [tuple(map(int, x.split(','))) for x in p[5].split(';') if x],
                      'text': p[6], 'items': [t for t in p[7].split(',') if t]}
                SPLIT_STEPS.setdefault(qd, ({}, []))[0].setdefault(int(v), []).append(lf)
            continue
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

SKIP_KINDS = re.compile(r'^(Give|StandAt|Expect\w*|Server|SetVar\w*|ForceState)$')
TRACE_RADIUS = 10
JOURNAL_MIN = 0.2
JOURNAL_NAMED_OK = 0.5  # names an npc of another value: flagged unless half its words are QH's at `after`
JSTOP = set('''that this with your have from then they them their there what when where will into about after
before again must need needs should would could just more some also been were said tell told talk speak find
make take give back over only very well like know get got going'''.split())


JOURNALS = 'content/quests/src/main/resources/org/rsmod/content/quests/framework/journals'
JOURNAL_NOISE = re.compile(r'File:\S+\.png|\b\w+=\w+\b')  # Wiki template leftovers in the quick guides


def jstem(w):
    """Light stemmer: searched/searching/searches -> search, bodies -> body, used/use -> us."""
    w = w.lower().replace("'", '')
    for suf, rep, keep in (('ies', 'y', 4), ('ing', '', 5), ('ed', '', 5), ('es', '', 5), ('s', '', 4)):
        if w.endswith(suf) and len(w) >= keep and not w.endswith('ss'):
            w = w[:len(w) - len(suf)] + rep
            break
    return w.rstrip('e') if len(w) > 4 else w


def jtokens(t):
    t = JOURNAL_NOISE.sub(' ', re.sub(r'<[^>]+>', ' ', t))
    return {jstem(w) for w in re.findall(r"[a-z][a-z']{3,}", t.lower()) if w not in JSTOP} - JSTOP


def qh_tokens(leaves):
    """QH's words at one value: every leaf's text plus its target/item names as words
    (omart_vis -> omart, jericoscupboardopen -> jericoscupboard, gasmask -> gasmask)."""
    out = jtokens(' '.join(lf['text'] for lf in leaves))
    for lf in leaves:
        for n in lf['targets'] + lf['items']:
            out |= {jstem(w) for w in vstem(n).split('_') if len(w) >= 4 and not VARIANT_TOK.match(w)}
    return out


def npc_words(leaves):
    """The npcs QH's NpcSteps at one value point at, as words (elena2_vis -> elena)."""
    return {jstem(w) for lf in leaves if lf['cls'] == 'NpcStep' for n in lf['targets']
            for w in vstem(n).split('_') if len(w) >= 4 and not VARIANT_TOK.match(w)}


def proper_nouns(t):
    """Capitalised words not starting a sentence (Razmire, Lazim, Duke Horacio), stemmed: the names in a line."""
    t = JOURNAL_NOISE.sub(' ', re.sub(r'<[^>]+>', ' ', t))
    out = set()
    for sent in re.split(r'(?<=[.!?:;])\s+|\(|\)', t):
        for w in re.findall(r"[A-Za-z][A-Za-z']*", sent)[1:]:
            if w[0].isupper() and len(w) >= 4 and w.lower() not in JSTOP:
                out.add(jstem(w))
    return out


NPC_WORD_QUESTS = {}  # npc word -> how many QH helpers have it; in >= 3 it's generic (captain, white wolf, kharid)


def count_npc_words(qh_all):
    NPC_WORD_QUESTS.clear()
    for ent in qh_all.values():
        if ent:
            for w in set().union(*(npc_words(lv) for lv in ent[0].values())):
                NPC_WORD_QUESTS[w] = NPC_WORD_QUESTS.get(w, 0) + 1


def journal_score(journal, byv, a):
    """(score, journal words, why) for the journal's current text at QH value `a`. Names are the line's
    capitalised words (proper_nouns); npcs are QH NpcStep target words at any value (npc_words).
    - it names an npc QH points at at another value (a word of < 3 helpers' npcs, not white/wolf/captain) and
      no npc QH has at `a` (by target or text), and under half its words are QH's at `a`: 0.0 (a step behind/ahead;
      also trips on Wiki/QH step-order differences: Biohazard meets Omart at 2, QH's Omart step is 4);
    - else it names anything QH's steps at `a` name (npc, place, item): 1.0;
    - else it fits QH's neighbouring value (the one before or after `a`) >= 50% and at least twice as well
      as `a`: 0.0 (a step behind/ahead: Biohazard a5ae5d771^ at 3 "Use bird feed on the watchtower
      fence", QH 3 = open the pigeon cage; 25% at 3, 75% at 2);
    - else the share of its words QH says at `a` (text + target/item names, stemmed), best of the whole
      text, the text without its (notes) and its first sentence (the quick guide's action; the rest is advice)."""
    leaves = byv[a]
    qtok = qh_tokens(leaves)
    here = npc_words(leaves) | qtok
    npcs = {w for w in set().union(*(npc_words(lv) for lv in byv.values())) if NPC_WORD_QUESTS.get(w, 0) < 3}
    full = jtokens(journal)
    bare = re.sub(r'\([^()]*\)', ' ', journal)
    proper = proper_nouns(bare)  # not the (notes): "(By the ... Arceuus spell location.)"
    parts = (full, jtokens(bare), jtokens(re.split(r'(?<=[.!?:])\s', bare.strip(), 1)[0]))

    def overlap(tok):
        sc = [len(jt & tok) / len(jt) for jt in parts if len(jt) >= 2 and tok]
        return max(sc) if sc else None
    score = overlap(qtok)
    elsewhere = (proper & npcs) - here
    if elsewhere and not (proper & npcs & here) and (score is None or score < JOURNAL_NAMED_OK):
        return 0.0, full, 'names ' + ','.join(sorted(elsewhere)) + ' (QH: other values)'
    if proper & here:
        return 1.0, full, ''
    if score is not None and score < JOURNAL_NAMED_OK:
        keys = sorted(byv)
        i = keys.index(a) if a in keys else -1
        for v in (keys[i - 1] if i > 0 else None, keys[i + 1] if 0 <= i < len(keys) - 1 else None):
            fit = overlap(qh_tokens(byv[v])) if v is not None else None
            if fit is not None and fit >= JOURNAL_NAMED_OK and fit >= 2 * score:
                return 0.0, full, f'fits QH {v} ({fit:.0%}) not {a} ({score:.0%})'
    return score, full, ''


_journal_cache = {}


def journal_steps(row):
    """quest_<row>.journal -> [(pin|None, [line])] (the in-progress snapshots)."""
    if row not in _journal_cache:
        steps = []
        path = os.path.join(JOURNALS, row + '.journal')
        if os.path.exists(path):
            for raw in open(path, encoding='utf-8'):
                p = raw.rstrip('\n').split('\t')
                if p[0] == 'step':
                    pin = p[2] if len(p) > 2 else ''
                    steps.append((int(pin) if pin.isdigit() else None, []))
                elif p[0] == 'line' and steps:
                    steps[-1][1].append(p[1] if len(p) > 1 else '')
        _journal_cache[row] = steps
    return _journal_cache[row]


def journal_is_transcript(row):
    """The journal file is the Wiki's transcript of the OSRS journal (narrative: "I spoke to Reldo..."),
    not a quick guide (instructions, QH-like): word overlap with QH means nothing there."""
    path = os.path.join(JOURNALS, row + '.journal')
    if not os.path.exists(path):
        return False
    with open(path, encoding='utf-8') as fh:
        return '"Transcript:' in fh.readline()


def plain(line):
    return re.sub(r'\s+', ' ', re.sub(r'<[^>]+>', '', line)).strip()


_rows_cache = {}


def rows_for(d):
    """Our quest dir -> its QuestDefs' list rows (the journal file names)."""
    if d not in _rows_cache:
        qdir = os.path.join(QUESTS, d)
        _rows_cache[d] = [r for _, _, _, r in quest_defs(qdir)] if os.path.isdir(qdir) else []
    return _rows_cache[d]


def journal_block(rows, text, hooked=False):
    """The traced journal line (the snapshot's LAST dark-blue line, PlaythroughRunner before the capture fix)
    -> that snapshot's whole current block (every unstruck dark-blue line), from the journal files; for a
    quest without a JournalStages hook also the current lines of earlier steps pinned to the same stage
    (the renderer keeps them current: JournalBook.linesFor)."""
    t = plain(text)
    for row in rows:
        steps = journal_steps(row)
        for i, (pin, lines) in enumerate(steps):
            blue = [plain(x) for x in lines if x.startswith('<col=000080>')]
            if t in blue:
                first = i
                while not hooked and pin is not None and pin > 1 and first > 0 and steps[first - 1][0] == pin:  # not the start group
                    first -= 1
                same = [plain(x) for _, ls in steps[first:i] for x in ls if x.startswith('<col=000080>')]
                return ' '.join(same + blue)
    return text


def journal_hooked(d):
    """The quest picks its journal snapshot in code (JournalStages.register)."""
    if d not in _hook_cache:
        src = ''
        for f in glob.glob(os.path.join(QUESTS, d, '**', '*.kt'), recursive=True):
            src += read(f)
        _hook_cache[d] = 'JournalStages.register(' in src
    return _hook_cache[d]


_hook_cache = {}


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
                        if len(f) >= 7:  # 8 fields, or 9 with the runner's beforeTile appended
                            f += [''] * (9 - len(f))
                            yield f[1:9]


TRACE_FILTER_ORDER = ('family', 'alias', 'multi', 'door', 'merged', 'text', 'qhtext')
TRACE_FILTERS = {'multi', 'door', 'merged', 'text', 'qhtext'}
# QH-TEXT: words too generic to name the thing (every quest has "the door of the house")
QHTEXT_STOP = {'house', 'chest', 'door', 'doors', 'stairs', 'ladder', 'gate', 'quest', 'north', 'south', 'east',
               'west', 'small', 'large', 'empty', 'closed', 'broken', 'normal', 'inside', 'outside', 'upper', 'lower'}  # all on; drop one to measure it (triage)
WRITTEN = {}  # our quest dir -> the progress values its code stores (main loop; translated: real(stage) values)
_mv_cache, _qvar_cache = [], {}


def quest_vars(d):
    """Our quest dir's progress vars ('varp:x' / 'varbit:x'), from its QuestDefs."""
    if d not in _qvar_cache:
        qdir = os.path.join(QUESTS, d)
        _qvar_cache[d] = {v for _, v, _, _ in quest_defs(qdir) if v} if os.path.isdir(qdir) else set()
    return _qvar_cache[d]


def mv_shown(d, name, v):
    """The child a multinpc/multiloc `name` keyed on quest d's progress var shows at value v (cache), else None."""
    if not _mv_cache:
        _mv_cache.append(load_multivars())
    mv = _mv_cache[0]
    for kind in ('npc', 'loc'):
        ent = mv.get((kind, name))
        if ent and ent[0] in quest_vars(d):
            return mv_at(ent[1], v)[0]
    return None


def door_half(x, y):
    """The two leaves of one double door/gate: names equal but for a trailing l/r (priestperiltempledoorl/r)."""
    m = re.compile(r'^(.*(?:door|gate)\w*?)_?[lr]$')
    mx, my = m.match(stem(x)), m.match(stem(y))
    return bool(mx and my and mx.group(1) == my.group(1) and len(mx.group(1)) >= 6)


def trace_filters(d, b, a, tg, leaves, byv):
    """Noise filters for a trace action that names none of QH's targets at `b` -> (matching leaves, why):
    multi   a multinpc/multiloc keyed on the quest's var: the child the cache shows at `b` (either side:
            our base vs QH's child, or QH's base vs our child) relates (myarm_multi_kitchen -> myarm_fixed);
    door    the other leaf of a double door/gate (priestperiltempledoorl vs QH ..doorr);
    merged  one playthrough step wrote several values (b -> v -> a): the action relates to QH's step at a
            value v strictly between b and a that our code stores (QH values we never store still flag:
            skipped stages; values >= a never count, they'd hide an off-by-one);
    text    QH's step at `b` has no ids (DetailedQuestStep, or an NpcStep whose id QH builds elsewhere) and
            its text or step var (talkToPicklenose) names the action's target (a token >= 5 chars, not the
            quest's name prefix: dogq_, elem_, ikov_)."""
    def rel(t, x):
        return related(t, x) or ('door' in TRACE_FILTERS and door_half(t, x))

    def hits(names, lvs):
        return [lf for lf in lvs if any(rel(t, x) for t in names for x in lf['targets'] + lf['items'])]
    if 'multi' in TRACE_FILTERS:
        ours = [c for c in (mv_shown(d, t, b) for t in tg) if c]
        m = hits(ours, leaves) if ours else []
        if not m:
            m = [lf for lf in leaves if any(rel(t, c) for x in lf['targets']
                                            for c in [mv_shown(d, x, b)] if c for t in tg)]
        if m:
            return m, 'multi'
    if 'door' in TRACE_FILTERS:
        m = hits(tg, leaves)
        if m:
            return m, 'door'
    if 'merged' in TRACE_FILTERS and d in WRITTEN:
        for v in sorted(byv):
            if b < v < a and v in WRITTEN[d] and hits(tg, byv[v]):
                return [], 'merged'  # QH's point there belongs to another value: no coord check
    if 'text' in TRACE_FILTERS:
        bare = [lf for lf in leaves if not lf['targets'] and (lf['text'] or lf['var'] != '(inline)')]
        if bare:  # text + the step var's words (talkToPicklenose: an NpcStep whose id QH builds elsewhere)
            text = ' '.join(lf['text'].lower() + ' ' + re.sub(r'([a-z])([A-Z])', r'\1 \2', lf['var']).lower()
                            for lf in bare)
            for t in tg:
                toks = vstem(t).split('_')
                toks = toks[1:] if len(toks) > 1 else toks  # quest prefix (dogq_, mm_, ikov_)
                if any(len(w) >= 5 and re.search(r'\b' + re.escape(w), text) for w in toks):
                    return [], 'text'
    if 'qhtext' in TRACE_FILTERS:  # G: the same words test on every leaf at `b`, ids or not
        text = ' '.join(lf['text'].lower() + ' ' + re.sub(r'([a-z])([A-Z])', r'\1 \2', lf['var']).lower()
                        for lf in leaves)
        firsts = {}
        for v in byv:
            for lf in byv[v]:
                for x in lf['targets']:
                    firsts.setdefault(x.split('_')[0], set()).add(x)
        for t in tg:
            toks = vstem(t).split('_')
            # a quest prefix (favour_, zogre_, elem_) is the first token of >= 2 of the helper's targets
            if len(toks) > 1 and len(firsts.get(toks[0], ())) >= 2:
                toks = toks[1:]
            sig = [w for w in toks if len(w) >= 4 and w not in QHTEXT_STOP and not w.isdigit()]
            # every significant word (duke_of_lumbridge: duke AND lumbridge; a place name alone is no match)
            if any(len(w) >= 5 for w in sig) and all(re.search(r'\b' + re.escape(w), text) for w in sig):
                return [], 'qhtext'
    return [], None


WANDER_TSV = os.path.join(ROOT, 'content/areas/misc/world-spawns/src/main/resources/org/rsmod/content/areas/misc/'
                          'worldspawns/wander_ranges.tsv')
DEFAULT_WANDER = 5  # NpcTypeBuilder.DEFAULT_WANDER_RANGE: the vanilla cache has no wander op (206), so 5 unless overridden
NPC_KINDS = re.compile(r'^(NpcOp\w*|Kill\w*|NpcKilled|UseOnNpc|Interrupt)$')
INSTANCES_TSV = os.path.join(HERE, 'qh_trace_instances.tsv')
LOC_SITES_TSV = os.path.join(HERE, 'qh_loc_sites.tsv')
LOC_SITES_MAX = 24
LOC_SITES_HEADER = [
    '# Map instances of the loc types Quest Helper steps target that the map places more than once (vanilla cache',
    '# archive 5 loc files; multiloc children listed under their placed base too), for qh_semantic.py MULTISITE.',
    '# Only types with 2..24 instances, two of them > 10 tiles apart or on different levels (generic ladders/doors out).',
    '# Regenerate: python -I tools/quest-check/qh_semantic.py --regen-loc-sites [--cache ~/code/rsmod/.data/cache/vanilla]',
    '# loc\tx,z,level;...',
]
TRAVEL_NAME = re.compile(r'ladder|rope|stair|boat|ship|gangplank|trapdoor|portal|sail|voyage|ferry|charter|captain|'
                         r'boatman|balloon|basket|cart_driver|conductor|teleport|hole|tunnel|cave_?entrance')
_trace_data = {}


def _tsv_rows(path):
    if os.path.exists(path):
        for line in open(path, encoding='utf-8'):
            if line.strip() and not line.startswith('#'):
                yield line.rstrip('\n').split('\t')


def wander_range(npc):
    """B: the npc type's runtime wander range: world-spawns wander_ranges.tsv (the Wiki import applied at startup),
    else the engine default 5."""
    if 'wander' not in _trace_data:
        _trace_data['wander'] = {r[0]: int(r[1]) for r in _tsv_rows(WANDER_TSV) if len(r) > 1 and r[1].isdigit()}
    return _trace_data['wander'].get(npc, DEFAULT_WANDER)


def in_instance(d, c):
    """D: the tile is inside a quest instance range (qh_trace_instances.tsv: quest, x0-x1, z0-z1, reason)."""
    if 'inst' not in _trace_data:
        out = []
        for r in _tsv_rows(INSTANCES_TSV):
            (x0, x1), (z0, z1) = (tuple(map(int, v.split('-'))) for v in r[1:3])
            out.append((r[0], x0, x1, z0, z1))
        _trace_data['inst'] = out
    return any(q in (d, '*') and x0 <= c[0] <= x1 and z0 <= c[1] <= z1 for q, x0, x1, z0, z1 in _trace_data['inst'])


def loc_sites(name):
    """C: every map instance of loc type `name` (qh_loc_sites.tsv), [] when placed once / not at all."""
    if 'sites' not in _trace_data:
        _trace_data['sites'] = {r[0]: [tuple(map(int, x.split(','))) for x in r[1].split(';') if x]
                                for r in _tsv_rows(LOC_SITES_TSV) if len(r) > 1}
    return _trace_data['sites'].get(name, [])


def parse_tile(t):
    m = re.match(r'\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)', t or '')
    return tuple(map(int, m.groups())) if m else None


def coord_filter(d, kind, tg, targets, match, c, pts, dist, before_tile, stats):
    """TRACE-COORD noise filters for a trace tile `dist` (> TRACE_RADIUS) from QH's nearest point -> reason or None.
    instance  D: the trace tile is inside a known quest instance range (qh_trace_instances.tsv);
    before    E: travel steps (a voyage/teleport talk, a ladder/rope/boat loc: TRAVEL_NAME) or a post-step tile > FAR:
              the tile BEFORE the step (the runner's 9th field) is compared instead (pandemonium 0->20 Will);
    wander    B: npc kinds: dist <= TRACE_RADIUS + the npc type's wander range (onesmallfavour jungleforester_m 11);
    multisite C: a loc target placed more than once: some map instance of QH's/our loc type is within RADIUS of QH's
              point and the trace tile is within TRACE_RADIUS of another instance (waterfall chalice, Mort'ton pyres)."""
    if in_instance(d, c):
        return 'instance'
    if before_tile and chebyshev(before_tile, c) > TRACE_RADIUS and (
            dist > FAR or any(TRAVEL_NAME.search(t) for t in tg)):
        if min(chebyshev(before_tile, p) for p in pts) <= TRACE_RADIUS:
            return 'before'
    if dist > FAR:
        return 'far'
    npcs = [t.split('>')[-1] for t in targets.split(',')] if kind == 'UseOnNpc' else tg  # not the used obj
    if NPC_KINDS.match(kind) and npcs and dist <= TRACE_RADIUS + max(wander_range(t) for t in npcs):
        return 'wander'
    if not NPC_KINDS.match(kind):
        names = set(tg) | {x for lf in match for x in lf['targets']}
        for n in names:
            sites = loc_sites(n)
            if len(sites) > 1 and min(chebyshev(x, p) for x in sites for p in pts) <= RADIUS \
                    and min(chebyshev(x, c) for x in sites) <= TRACE_RADIUS:
                return 'multisite'
    return None


def check_traces(trace_dir, qh_all, our_dirs, alias, emit_for, stats, own_dirs=(), only=None):
    seen = set()
    count_npc_words(qh_all)
    split = load_helper_vars()
    for quest, before, after, kind, targets, tile, journal, before_tile in read_traces(trace_dir):
        stats['trace-lines'] += 1
        quest, _, svar = quest.partition('@')  # SPLIT-VAR: `Quest Name@var` = a change of that var (qh_helper_vars.tsv)
        k = norm(quest)
        d = our_dir(k, our_dirs) or k
        if only is not None and d not in only:
            continue  # --quest: own-number status is only known for the quests checked
        if svar:
            qd = split.get(d, {}).get(svar)
            ent = SPLIT_STEPS.get(qd) if qd else None
            journal = ''  # the journal follows the quest-list var
            if ent:
                stats['trace-split'] += 1
        elif d in split:
            stats['trace-split-main'] += 1  # QH keys this quest on other vars: its `@var` lines are compared
            continue
        else:
            qd = qd_for(d, qh_all, alias) if d in our_dirs else (best(k, list(qh_all)) or None)
            ent = qh_all.get(qd) if qd else None
        if not ent or not before.strip().isdigit() or not after.strip().isdigit():
            stats['trace-unmatched'] += 1
            continue
        byv = ent[0]
        b, a = int(before), int(after)
        tg = [t.strip() for t in re.split(r'[>,]', targets) if t.strip()]
        emit = emit_for(d)
        sig = (d, svar, b, a, kind, targets)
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
            if not qt:  # H: QH's steps at `b` name no ids: nothing to compare (report-only UNVERIFIABLE)
                stats.setdefault('unverifiable', []).append(f'{d} {b}->{a}:{kind}:{targets}')
            if qt:
                stats['trace-checked'] += 1
                match = [lf for lf in leaves if any(related(t, x) for t in tg for x in lf['targets'] + lf['items'])]
                why = None
                if not match:
                    match = [lf for lf in leaves if any(family_related(t, x) for t in tg for x in lf['targets'] + lf['items'])]
                    if match:
                        stats['trace-f-family'] = stats.get('trace-f-family', 0) + 1
                if not match:
                    match = [lf for lf in leaves if any(alias_related(t, x) for t in tg for x in lf['targets'] + lf['items'])]
                    if match:
                        stats['trace-f-alias'] = stats.get('trace-f-alias', 0) + 1
                if not match:
                    match, why = trace_filters(d, b, a, tg, leaves, byv)
                    if why:
                        stats['trace-f-' + why] = stats.get('trace-f-' + why, 0) + 1
                if not match and not why:
                    if any(not lf['targets'] for lf in leaves):  # H: a target-less QH step at `b` may be this one
                        stats.setdefault('unverifiable-partial', []).append(f'{d} {b}->{a}:{kind}:{targets}')
                    emit('TRACE-MEANING', f'{svar + "@" if svar else ""}{b}->{a}:{kind}:{targets}',
                         f'{b}->{a} {kind} on {targets}; QH {b} targets {",".join(sorted(qt))[:120]}')
                elif match:
                    pts = [p for lf in match for p in lf['points']]
                    c = parse_tile(tile)
                    if pts and c:
                        dist, p = min((chebyshev(c, p), p) for p in pts)
                        bt = parse_tile(before_tile)
                        cf = coord_filter(d, kind, tg, targets, match, c, pts, dist, bt, stats) if dist > TRACE_RADIUS else None
                        if cf == 'far':
                            stats['trace-far'] += 1  # instance copy / underground counterpart / post-travel tile
                        elif cf:
                            stats['trace-c-' + cf] = stats.get('trace-c-' + cf, 0) + 1
                        elif dist > TRACE_RADIUS:
                            emit('TRACE-COORD', f'{svar + "@" if svar else ""}{b}->{a}:{kind}:{targets}',
                                 f'{b}->{a} {kind} on {targets} at {c[0]},{c[1]},{c[2]} vs QH {p[0]},{p[1]},{p[2]} '
                                 f'({dist} tiles)')
        if d in own_dirs and a in byv and journal.strip():
            stats['trace-journal-own'] += 1  # `after` is our own number: QH's text there is another step
        elif a in byv and journal.strip() and any(journal_is_transcript(r) for r in rows_for(d)):
            stats['trace-journal-transcript'] += 1  # OSRS's own narrative journal: its words are not QH's
        elif a in byv and journal.strip():
            journal = journal_block(rows_for(d), journal, journal_hooked(d))
            qtext = ' '.join(lf['text'] for lf in byv[a])
            score, jt, why = journal_score(journal, byv, a)
            if len(jt) >= 3 and score is not None:
                if score < JOURNAL_MIN:
                    emit('TRACE-JOURNAL', f'{a}:{clean(journal, 40)}',
                         f'at {a} journal "{clean(journal, 80)}" vs QH "{clean(qtext, 100)}" ({why or f"overlap {score:.0%}"})')


def check_journal_blocks(d, byv, emit, stats):
    """JOURNAL-BLOCK (report-only): steps that share one pin P form a block the renderer keeps current at P
    (same-stage rule), so the block's FIRST step stays shown at P. Flag a first step whose line fits QH's value
    just BEFORE P better (the action that writes P: already done at P). Real case: Grand Tree step 8 "Talk to
    Glough and wait to be arrested" pinned 70 with Charlie/King (fixed: 60)."""
    keys = sorted(byv)
    for row in rows_for(d):
        if journal_is_transcript(row):
            continue
        steps = journal_steps(row)
        for i, (pin, lines) in enumerate(steps):
            if pin is None or pin <= 1 or pin not in byv or i == 0 or steps[i - 1][0] == pin:
                continue
            if i + 1 >= len(steps) or steps[i + 1][0] != pin:
                continue  # one step at this stage: no block (TRACE-JOURNAL covers it)
            blue = [plain(x) for x in lines if x.startswith('<col=000080>')]
            prev = [k for k in keys if k < pin]
            if not blue or not prev:
                continue
            stats['jblock-checked'] = stats.get('jblock-checked', 0) + 1
            first = blue[-1]
            jt = jtokens(first)
            if len(jt) < 3:
                continue
            # Direct fit, no name shortcut: an npc QH names at both values (Glough at 60 and 70) decides nothing.
            at = len(jt & qh_tokens(byv[pin])) / len(jt)
            before = len(jt & qh_tokens(byv[prev[-1]])) / len(jt)
            if before >= JOURNAL_NAMED_OK and before >= 2 * at:
                emit('JOURNAL-BLOCK', f'{row}:{i + 1}',
                     f'step {i + 1} pinned {pin} starts a same-stage block but reads as QH {prev[-1]} '
                     f'({before:.0%} vs {at:.0%} at {pin}): "{clean(first, 80)}"; pin it {prev[-1]}?')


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


# ---------------------------------------------------------------- END-STATE: QuestDef.complete vs the cache

ENDSTATES_TSV = os.path.join(HERE, 'quest_end_states.tsv')
QUEST_TABLE = 0          # dbtable `quest` (miniquest_* rows live in it too)
COL_UNSTARTED, COL_END = 18, 19  # quest:unstartedstate (dbtable default 0), quest:endstate
PROGRESS_PROC = 'quest_progress_get'  # cs2 proc: switch(dbrow) { case row: return(%varp / %varbit) }
ENDSTATE_HEADER = [
    '# Each OSRS quest dbrow\'s progress var and end/unstarted state, from the vanilla cache (offline copy for CI).',
    '# end = dbtable quest column 19 quest:endstate; unstarted = column 18 quest:unstartedstate (dbtable default 0).',
    '# var = what cs2 [proc,quest_progress_get] returns for the row (push_varp / push_varbit in its switch on the',
    '# dbrow); [proc,quest_status_get] calls it and reports complete when progress >= endstate.',
    '# Regenerate: python -I tools/quest-check/qh_semantic.py --regen-endstates [--cache ~/code/rsmod/.data/cache/vanilla]',
    '# base = for a varbit, the varp and bits holding it (varp:name:lsb-msb, config group 14).',
    '# dbrow\tquest_id\tvar\tend\tunstarted\tbase',
]


def _sym(kind, symdir):
    out = {}
    for line in open(os.path.join(symdir, kind + '.sym'), encoding='utf-8'):
        p = line.rstrip('\n').split('\t')
        if len(p) >= 2:
            out[p[0]] = p[1]
    return out


def regen_endstates(cache_dir, symdir):
    """Decode dbtable `quest` rows (config group 38) and cs2 quest_progress_get (index 12) -> ENDSTATES_TSV."""
    import io
    import struct
    sys.path.insert(0, os.path.join(ROOT, 'tools', 'npc-anims'))
    from jagcache import Cache
    cache = Cache(os.path.expanduser(cache_dir))

    def usmart(b):
        x = b.read(1)[0]
        return x if x < 128 else ((x << 8) | b.read(1)[0]) - 32768

    def varint(b):
        v = 0
        while True:
            x = b.read(1)[0]
            v = (v << 7) | (x & 0x7f)
            if x < 128:
                return v

    def cstr(b):
        s = bytearray()
        while (c := b.read(1)[0]) != 0:
            s.append(c)
        return s.decode('latin-1')

    def dbrow(data):
        b, cols, table = io.BytesIO(data), {}, None
        while (op := b.read(1)) and op[0] != 0:
            if op[0] == 3:
                b.read(1)
                while (c := b.read(1)[0]) != 255:
                    types = [usmart(b) for _ in range(b.read(1)[0])]
                    vals = []
                    for _ in range(usmart(b)):
                        vals += [cstr(b) if t == 36 else struct.unpack('>i', b.read(4))[0] for t in types]
                    cols[c] = vals
            elif op[0] == 4:
                table = varint(b)
            else:
                raise IOError(f'dbrow opcode {op[0]}')
        return table, cols

    def cs2(data):
        swlen = struct.unpack('>H', data[-2:])[0]
        end = len(data) - 2 - swlen - 16  # header: int ops, short locals int/str, args int/str
        sw = io.BytesIO(data[len(data) - 2 - swlen:len(data) - 2])
        tabs = []
        for _ in range(sw.read(1)[0] if swlen else 0):
            n = struct.unpack('>H', sw.read(2))[0]
            tabs.append([struct.unpack('>ii', sw.read(8)) for _ in range(n)])
        b = io.BytesIO(data)
        cstr(b)  # script name (empty)
        ins = []
        while b.tell() < end:
            op = struct.unpack('>H', b.read(2))[0]
            if op == 3:
                a = cstr(b)
            elif op >= 100 or op in (21, 38, 39):
                a = b.read(1)[0]
            else:
                a = struct.unpack('>i', b.read(4))[0]
            ins.append((op, a))
        return ins, tabs

    rows, varps, varbits = _sym('dbrow', symdir), _sym('varp', symdir), _sym('varbit', symdir)
    procs = {v: k for k, v in _sym('clientscript', symdir).items()}
    pid = int(procs[f'[proc,{PROGRESS_PROC}]'])
    ins, tabs = cs2(next(iter(cache.group_files(12, pid).values())))
    sw = [i for i, (op, _) in enumerate(ins) if op == 60]
    if len(sw) != 1 or len(tabs) != 1:
        sys.exit(f'qh_semantic: {PROGRESS_PROC} is no longer one switch ({len(sw)} switches); update regen_endstates')
    vb_files = cache.group_files(2, 14)

    def varbit_base(vid):
        b = vb_files.get(vid, b'')
        if len(b) >= 5 and b[0] == 1:
            base = (b[1] << 8) | b[2]
            return f'varp:{varps.get(str(base), base)}:{b[3]}-{b[4]}'
        return '?'

    var_of = {}
    for key, off in tabs[0]:
        (op, arg), (op2, _) = ins[sw[0] + 1 + off], ins[sw[0] + 2 + off]
        if op == 1 and op2 == 21:
            var_of[key] = (f'varp:{varps.get(str(arg), arg)}', '')
        elif op == 25 and op2 == 21:
            var_of[key] = (f'varbit:{varbits.get(str(arg), arg)}', varbit_base(arg))
        else:
            var_of[key] = ('complex', '')
    out = []
    for fid, data in sorted(cache.group_files(2, 38).items()):
        table, cols = dbrow(data)
        if table != QUEST_TABLE:
            continue
        end = cols.get(COL_END, [''])[0]
        unst = cols.get(COL_UNSTARTED, [0])[0]
        var, base = var_of.get(fid, ('none', ''))
        out.append((rows.get(str(fid), str(fid)), cols.get(0, [''])[0], var, end, unst, base))
    with open(ENDSTATES_TSV, 'w', encoding='utf-8', newline='\n') as w:
        w.write('\n'.join(ENDSTATE_HEADER) + '\n')
        for r in sorted(out):
            w.write('\t'.join(str(x) for x in r) + '\n')
    print(f'qh_semantic: wrote {os.path.relpath(ENDSTATES_TSV)} ({len(out)} quest rows, '
          f'{sum(1 for r in out if r[2] not in ("none", "complex"))} with a plain progress var)')


def load_endstates():
    out = {}
    if os.path.exists(ENDSTATES_TSV):
        for line in open(ENDSTATES_TSV, encoding='utf-8'):
            if line.startswith('#') or not line.strip():
                continue
            row, qid, var, end, unst, base = (line.rstrip('\n').split('\t') + [''])[:6]
            out[row] = (var, int(end) if end.lstrip('-').isdigit() else None, unst, base)
    return out


SPECS = 'content/quests/specs'


def spec_quest(src):
    """[quest] table of the spec a spec-driven anchor loads (`QuestSpecs.load(SPEC)` with
    `const val SPEC = "key"`, or a literal key): QuestDef(name = spec.name, complete = spec.complete)
    has no literals for the parser. {} when there is none."""
    m = re.search(r'QuestSpecs\.load\(\s*(?:"([^"]+)"|(\w+))\s*\)', src)
    if not m:
        return {}
    key = m.group(1)
    if not key:
        cm = re.search(r'const val ' + m.group(2) + r'\s*=\s*"([^"]+)"', src)
        key = cm.group(1) if cm else None
    path = os.path.join(SPECS, f'{key}.toml') if key else None
    if not path or not os.path.isfile(path):
        return {}
    try:
        import tomllib
        with open(path, 'rb') as fh:
            return tomllib.load(fh).get('quest', {}) or {}
    except Exception:
        return {}


def quest_defs(qdir):
    """Our QuestDef(..) calls in a quest dir -> [(name, 'varp:x'|'varbit:x'|None, complete|token|None, listRow)].
    `complete = CONST` resolves in the QuestDef's own file first, then anywhere in the dir."""
    files = sorted(glob.glob(os.path.join(qdir, '**', '*.kt'), recursive=True))
    srcs = [re.sub(r'//[^\n]*', '', read(f)) for f in files]
    alls = '\n'.join(srcs)

    def consts_of(text):
        c = {}
        for m in re.finditer(r'const val ([A-Z_0-9]+)(?::\s*Int)?\s*=\s*(\d+)\b', text):
            c.setdefault(m.group(1), int(m.group(2)))
        return c
    dir_consts = consts_of(alls)

    def var_name(obj, field, depth=0):
        """Obj.field -> its find("name"), following `val field get() = Other.f` / `val field = Other.f`."""
        om = re.search(r'object\s+' + obj + r'\b', alls)
        if not om or depth > 3:
            return field
        fm = re.search(r'\bval\s+' + field + r'\b\s*(?::\s*[\w.<>?]+\s*)?(?:get\(\)\s*)?=\s*'
                       r'(?:find\(\s*"([^"]+)"|(\w+)\.(\w+))', alls[om.end():])
        if not fm:
            return field
        return fm.group(1) if fm.group(1) else var_name(fm.group(2), fm.group(3), depth + 1)

    out = []
    for src in srcs:
        file_consts = consts_of(src)
        for m in re.finditer(r'\bQuestDef\(', src):
            args = src[m.end():match_close(src, m.end() - 1)]
            kv = {}
            for a in split_args(args):
                mm = re.match(r'\s*(\w+)\s*=\s*(.*)$', a, re.S)
                if mm:
                    kv[mm.group(1)] = mm.group(2).strip()
            spec = spec_quest(src) if kv.get('name', '').startswith('spec.') else {}
            name = re.match(r'"((?:[^"\\]|\\.)*)"', kv.get('name', ''))
            if not name and not spec.get('name'):
                continue
            name = name.group(1).replace('\\', '') if name else spec['name']
            tok = kv.get('complete', '').split('.')[-1]
            if kv.get('complete', '').startswith('spec.') and isinstance(spec.get('complete'), int):
                comp = spec['complete']
            else:
                comp = int(tok) if tok.isdigit() else file_consts.get(tok, dir_consts.get(tok, tok or None))
            var = None
            for kind in ('varp', 'varbit'):
                vm = re.match(r'\{\s*(\w+)\.(\w+)\s*\}', kv.get(kind, ''))
                if vm:
                    var = f'{kind}:{var_name(vm.group(1), vm.group(2))}'
            lr = re.match(r'"([^"]+)"', kv.get('listRow', ''))
            row = lr.group(1) if lr else 'quest_' + ''.join(c for c in name.lower() if c.isalnum())
            out.append((name, var, comp, row))
    return out


def check_endstates(d, cache, emit, stats):
    for name, var, comp, row in quest_defs(os.path.join(QUESTS, d)):
        stats['end-defs'] += 1
        ent = cache.get(row)
        if not ent:
            emit('END-STATE', f'{row}:row', f'ours listRow {row} vs cache: no dbtable quest row ({name})')
            continue
        cvar, cend, _, base = ent
        if not isinstance(comp, int):
            emit('END-STATE', f'{row}:complete', f'ours {comp} (unresolved) vs cache {cend} ({name}, {row})')
        elif comp != cend:
            emit('END-STATE', f'{row}:complete', f'ours {comp} vs cache {cend} ({name}, {row}; ours {var}, cache {cvar})')
        else:
            stats['end-ok'] += 1
        if cvar not in ('none', 'complex') and var and var != cvar:
            why = ''
            if base.count(':') == 2 and var == 'varp:' + base.split(':')[1]:
                why = f'; the cache varbit is bits {base.split(":")[2]} of our varp'
            emit('END-STATE', f'{row}:var', f'ours {var} vs cache {cvar} ({name}, {row}{why})')


# ---------------------------------------------------------------- MULTIVAR: our stages vs the cache's multinpc/multiloc

MULTIVARS_TSV = os.path.join(HERE, 'quest_multivars.tsv')
MULTIVAR_HEADER = [
    '# multinpc/multiloc tables keyed on each quest progress var, from the vanilla cache (offline copy for CI).',
    '# npc config op 106/118, loc op 77/92/97/98: the shown child is kids[value] for value 0..n, else the default',
    '# (op 118/92/98) or nothing (106/77/97). child = the shown npc/loc, hidden = none; noop = the child has no ops.',
    '# hi empty = open-ended (value lo and up). var = a quest progress var (quest_end_states.tsv var column or',
    '# our QuestDef varp/varbit); rows with another var are other tables (any var) holding one of those children,',
    '# kept so the check knows a child can show by another var (it then skips that child).',
    '# Regenerate: python -I tools/quest-check/qh_semantic.py --regen-multivars [--cache ~/code/rsmod/.data/cache/vanilla]',
    '# var\tkind\tbase\tlo\thi\tchild\tnoop',
]


def _cfg_decoders():
    """Npc/loc config decoders (ported from rsmod-build-scripts/qvar.py): -> {'ops': [..], 'multi': (vb, vp, dflt, kids)}."""
    import struct

    class R:
        def __init__(s, b):
            s.b, s.i = b, 0

        def u8(s):
            s.i += 1
            return s.b[s.i - 1]

        def u16(s):
            s.i += 2
            return (s.b[s.i - 2] << 8) | s.b[s.i - 1]

        def u24(s):
            s.i += 3
            return int.from_bytes(s.b[s.i - 3:s.i], 'big')

        def i32(s):
            s.i += 4
            return struct.unpack('>i', s.b[s.i - 4:s.i])[0]

        def st(s):
            e = s.b.index(0, s.i)
            v = s.b[s.i:e].decode('latin1')
            s.i = e + 1
            return v

        def params(s):
            for _ in range(s.u8()):
                isstr = s.u8()
                s.u24()
                s.st() if isstr else s.i32()

        def subop(s):
            s.u8(); s.u8(); s.st()

        def condop(s):
            s.u8(); s.u16(); s.u16(); s.i32(); s.i32(); s.st()

        def condsub(s):
            s.u8(); s.u16(); s.u16(); s.u16(); s.i32(); s.i32(); s.st()

        def nsmart(s):
            s.i += 4 if s.b[s.i] & 0x80 else 2

        def smallsmart(s):
            s.i += 1 if s.b[s.i] < 128 else 2

    def multi(r, op, wide_dflt, wide_kids, has_dflt):
        vb, vp = r.u16(), r.u16()
        d = (r.u24() if wide_dflt else r.u16()) if has_dflt else None
        n = r.u8()
        kids = [r.u24() if wide_kids else r.u16() for _ in range(n + 1)]
        return (vb, vp, d, kids)

    def npc(b):
        r, out = R(b), {'ops': [None] * 5}
        while r.i < len(b):
            op = r.u8()
            if op == 0:
                break
            if op in (1, 60): [r.u16() for _ in range(r.u8())]
            elif op in (61, 62): [r.i32() for _ in range(r.u8())]
            elif op in (2, 3): out['name' if op == 2 else 'desc'] = r.st()
            elif op == 12: r.u8()
            elif op in (13, 14, 15, 16, 18): r.u16()
            elif op == 17: [r.u16() for _ in range(4)]
            elif 30 <= op < 35:
                o = r.st()
                out['ops'][op - 30] = None if o.lower() == 'hidden' else o
            elif op in (40, 41): [r.u16() for _ in range(2 * r.u8())]
            elif 74 <= op <= 79: r.u16()
            elif op in (93, 99, 107, 109, 111, 122, 123, 129, 130, 145, 147): pass
            elif op in (95, 97, 98, 103, 114, 124, 126, 146): r.u16()
            elif op in (100, 101, 125, 128): r.u8()
            elif op == 102:
                bits = r.u8(); t = bits; k = 0
                while t:
                    if bits & (1 << k):
                        r.nsmart(); r.smallsmart()
                    t >>= 1; k += 1
            elif op in (106, 118): out['multi'] = multi(r, op, False, False, op == 118)
            elif op in (115, 117): [r.u16() for _ in range(4)]
            elif op == 116: r.u16()
            elif op == 249: r.params()
            elif op == 251: r.subop()
            elif op == 252: r.condop()
            elif op == 253: r.condsub()
            else:
                out['stop'] = op
                break
        return out

    def loc(b):
        r, out = R(b), {'ops': [None] * 5}
        while r.i < len(b):
            op = r.u8()
            if op == 0:
                break
            if op == 1: [(r.u16(), r.u8()) for _ in range(r.u8())]
            elif op == 5: [r.u16() for _ in range(r.u8())]
            elif op == 6: [(r.i32(), r.u8()) for _ in range(r.u8())]
            elif op == 7: [r.i32() for _ in range(r.u8())]
            elif op in (2, 3): out['name' if op == 2 else 'desc'] = r.st()
            elif op in (14, 15, 19, 28, 29, 39, 69, 75, 81, 91, 95, 96): r.u8()
            elif op in (17, 18, 21, 22, 23, 27, 62, 64, 73, 74, 89, 90, 94): pass
            elif op in (24, 61, 65, 66, 67, 68, 70, 71, 72, 82, 200): r.u16()
            elif 30 <= op < 35:
                o = r.st()
                out['ops'][op - 30] = None if o.lower() == 'hidden' else o
            elif op in (40, 41): [r.u16() for _ in range(2 * r.u8())]
            elif op in (77, 92): out['multi'] = multi(r, op, False, False, op == 92)
            elif op in (97, 98): out['multi'] = multi(r, op, True, True, op == 98)
            elif op == 78: r.u16(); r.u8(); r.u8()
            elif op == 79: r.u16(); r.u16(); r.u8(); r.u8(); [r.u16() for _ in range(r.u8())]
            elif op == 93: r.u8(); r.u16(); r.u8(); r.u16()
            elif op == 100: r.subop()
            elif op == 101: r.condop()
            elif op == 102: r.condsub()
            elif op == 249: r.params()
            else:
                out['stop'] = op
                break
        return out
    return npc, loc


def regen_multivars(cache_dir, symdir):
    """Every npc (config group 9) / loc (group 6) multi keyed on a quest progress var -> MULTIVARS_TSV."""
    sys.path.insert(0, os.path.join(ROOT, 'tools', 'npc-anims'))
    from jagcache import Cache
    cache = Cache(os.path.expanduser(cache_dir))
    npc_dec, loc_dec = _cfg_decoders()
    varps, varbits = _sym('varp', symdir), _sym('varbit', symdir)
    quest_vars = {v for v, *_ in load_endstates().values() if v.startswith(('varp:', 'varbit:'))}
    for d in os.listdir(QUESTS):
        if os.path.isdir(os.path.join(QUESTS, d)) and d != 'framework':
            quest_vars |= {var for _, var, _, _ in quest_defs(os.path.join(QUESTS, d)) if var}
    out, stops, tables = [], 0, []
    for kind, grp, dec in (('npc', 9, npc_dec), ('loc', 6, loc_dec)):
        names = _sym(kind, symdir)
        cfg = {}
        for fid, data in cache.group_files(2, grp).items():
            try:
                cfg[fid] = dec(data)
            except Exception:
                cfg[fid] = {'ops': [], 'stop': -1}
            stops += 'stop' in cfg[fid]
        none = 0xFFFFFF if kind == 'loc' else 0xFFFF
        for fid, c in sorted(cfg.items()):
            m = c.get('multi')
            if not m:
                continue
            vb, vp, dflt, kids = m
            var = f'varbit:{varbits.get(str(vb), vb)}' if vb != 0xFFFF else f'varp:{varps.get(str(vp), vp)}'
            full = kids + [dflt if dflt is not None else none]

            def child(i):
                if i in (none, 0xFFFF, 0xFFFFFF, -1) or i not in cfg:
                    return 'hidden', ''
                return names.get(str(i), str(i)), '' if any(cfg[i].get('ops') or []) else 'noop'
            ranges = []
            for v, k in enumerate(full):
                ch = child(k)
                if ranges and ranges[-1][2] == ch:
                    ranges[-1][1] = v
                else:
                    ranges.append([v, v, ch])
            ranges[-1][1] = None  # the last entry (default / none) holds for every value above n
            tables.append((var, kind, names.get(str(fid), str(fid)), ranges))
    quest_children = {r[2][0] for var, _, _, rs in tables if var in quest_vars for r in rs}
    for var, kind, base, ranges in tables:
        mine = var in quest_vars
        if not mine and not any(r[2][0] in quest_children for r in ranges if r[2][0] != 'hidden'):
            continue
        for lo, hi, (ch, noop) in ranges:
            out.append((0 if mine else 1, var, kind, base, lo, '' if hi is None else hi, ch, noop))
    with open(MULTIVARS_TSV, 'w', encoding='utf-8', newline='\n') as w:
        w.write('\n'.join(MULTIVAR_HEADER) + '\n')
        for r in sorted(out, key=lambda r: (r[0], r[1], r[2], r[3], r[4])):
            w.write('\t'.join(str(x) for x in r[1:]) + '\n')
    nq = len({(r[1], r[2], r[3]) for r in out if r[0] == 0})
    print(f'qh_semantic: wrote {os.path.relpath(MULTIVARS_TSV)} ({nq} tables on {len(quest_vars)} quest vars, '
          f'{len(out)} rows; {stops} configs hit an unknown opcode)')


FAMILIES_TSV = os.path.join(HERE, 'npc_multinpc_families.tsv')
FAMILY_MAX = 12  # a family (one table / one display name) bigger than this relates too much (generic tables)
FAMILY_HEADER = [
    '# npc families from the vanilla cache (offline copy for CI), for qh_semantic.py NPC-FAMILY:',
    '# multi = one multinpc table (npc config op 106/118) under ANY var: its base and every child (no closure);',
    '# name  = npc types sharing one display name (op 2) when 2..8 types have it (Kolodion: arenamage2 + his',
    '#         kol* forms); members are relatives of each other. Families of 1 or > ' + str(FAMILY_MAX) + ' are dropped.',
    '# Regenerate: python -I tools/quest-check/qh_semantic.py --regen-npc-families [--cache ~/code/rsmod/.data/cache/vanilla]',
    '# kind\tkey\tmembers',
]
NAME_FAMILY_MAX = 8


def regen_npc_families(cache_dir, symdir):
    sys.path.insert(0, os.path.join(ROOT, 'tools', 'npc-anims'))
    from jagcache import Cache
    cache = Cache(os.path.expanduser(cache_dir))
    npc_dec, _ = _cfg_decoders()
    names = _sym('npc', symdir)
    rows, byname = [], {}
    for fid, data in sorted(cache.group_files(2, 9).items()):
        try:
            c = npc_dec(data)
        except Exception:
            continue
        me = names.get(str(fid))
        if not me:
            continue
        if c.get('name') and c['name'] != 'null':
            byname.setdefault(c['name'].lower(), set()).add(me)
        m = c.get('multi')
        if m:
            vb, vp, dflt, kids = m
            mem = {names[str(k)] for k in kids + ([dflt] if dflt is not None else []) if str(k) in names} | {me}
            if 2 <= len(mem) <= FAMILY_MAX:
                rows.append(('multi', me, sorted(mem)))
    for n, mem in sorted(byname.items()):
        if 2 <= len(mem) <= NAME_FAMILY_MAX:
            rows.append(('name', n, sorted(mem)))
    with open(FAMILIES_TSV, 'w', encoding='utf-8', newline='\n') as w:
        w.write('\n'.join(FAMILY_HEADER) + '\n')
        for kind, key, mem in rows:
            w.write(f'{kind}\t{key}\t{",".join(mem)}\n')
    print(f'qh_semantic: wrote {os.path.relpath(FAMILIES_TSV)} ({sum(r[0] == "multi" for r in rows)} multinpc, '
          f'{sum(r[0] == "name" for r in rows)} display-name families)')


def _map_locs(buf):
    """(loc id, local x, local z, level) of one map square's loc file (archive 5 file 1)."""
    p = 0

    def us():
        nonlocal p
        if buf[p] < 128:
            p += 1
            return buf[p - 1]
        p += 2
        return ((buf[p - 2] << 8) | buf[p - 1]) - 32768
    lid = -1
    while True:
        d, t = us(), 0
        while d == 32767:
            t += 32767
            d = us()
        d += t
        if d == 0:
            return
        lid += d
        pos = 0
        while True:
            dp = us()
            if dp == 0:
                break
            pos += dp - 1
            p += 1  # shape/rotation byte
            yield lid, (pos >> 6) & 63, pos & 63, pos >> 12


def regen_loc_sites(cache_dir, symdir):
    """C MULTISITE: map instances of every loc type QH steps target that is placed more than once -> LOC_SITES_TSV."""
    sys.path.insert(0, os.path.join(ROOT, 'tools', 'npc-anims'))
    from jagcache import Cache
    cache = Cache(os.path.expanduser(cache_dir))
    _, loc_dec = _cfg_decoders()
    names = _sym('loc', symdir)
    wanted = set()
    for ent in load_steps().values():
        if ent:
            for lfs in list(ent[0].values()) + [ent[1]]:
                for lf in lfs:
                    wanted |= set(lf['targets'])
    kids = {}
    for fid, data in cache.group_files(2, 6).items():
        try:
            m = loc_dec(data).get('multi')
        except Exception:
            continue
        if m:
            kids[fid] = {k for k in m[3] + ([m[2]] if m[2] is not None else []) if k not in (0xFFFF, 0xFFFFFF, -1)}
    pos, bad = {}, 0
    for mx in range(100):
        for mz in range(256):
            try:
                buf = (cache.group_files(5, (mx << 8) | mz) or {}).get(1)
            except Exception:
                continue
            if not buf:
                continue
            try:
                got = list(_map_locs(buf))
            except IndexError:
                bad += 1
                continue
            for lid, lx, lz, lv in got:
                for i in {lid} | kids.get(lid, set()):
                    n = names.get(str(i))
                    if n in wanted:
                        pos.setdefault(n, set()).add((mx * 64 + lx, mz * 64 + lz, lv))
    def spread(cs):  # sites, not one multi-tile loc / door pair: two instances > TRACE_RADIUS apart
        return any(chebyshev(x, y) > TRACE_RADIUS or x[2] != y[2] for x in cs for y in cs)
    # > LOC_SITES_MAX instances is a generic type (ladder, door): its nearest copy would hide a wrong one
    rows = sorted((n, sorted(c)) for n, c in pos.items() if 1 < len(c) <= LOC_SITES_MAX and spread(c))
    with open(LOC_SITES_TSV, 'w', encoding='utf-8', newline='\n') as w:
        w.write('\n'.join(LOC_SITES_HEADER) + '\n')
        for n, cs in rows:
            w.write(n + '\t' + ';'.join(f'{x},{z},{lv}' for x, z, lv in cs) + '\n')
    print(f'qh_semantic: wrote {os.path.relpath(LOC_SITES_TSV)} ({len(rows)} multi-site loc types of {len(wanted)} '
          f'QH targets; {bad} unreadable map squares)')


_fam_cache = {}


def npc_family(n):
    """NPC-FAMILY: the npc names one cache multinpc table (any var) or one shared display name links to n."""
    if not _fam_cache:
        _fam_cache[None] = set()
        if os.path.exists(FAMILIES_TSV):
            for line in open(FAMILIES_TSV, encoding='utf-8'):
                if line.startswith('#') or not line.strip():
                    continue
                kind, key, mem = line.rstrip('\n').split('\t')[:3]
                mem = mem.split(',')
                for x in mem:
                    _fam_cache.setdefault(x, set()).update(mem)
    return _fam_cache.get(n, ())


def family_related(a, b):
    """b is in a cache family of a, or shares a stem with a member (wom_multi -> wise_old_man; kologre ->
    arenamage2). Exact members only, no prefix rule: a loose member (myarm) would relate everything myarm_*."""
    fa = npc_family(a)
    if not fa or a == b:
        return False
    sb = stem(b)
    return b in fa or any(m != a and stem(m) == sb for m in fa)


def load_multivars():
    """-> {(kind, base): (var, [(lo, hi|None, child|None, noop)])}"""
    out = {}
    if os.path.exists(MULTIVARS_TSV):
        for line in open(MULTIVARS_TSV, encoding='utf-8'):
            if line.startswith('#') or not line.strip():
                continue
            var, kind, base, lo, hi, ch, noop = (line.rstrip('\n').split('\t') + [''])[:7]
            ent = out.setdefault((kind, base), (var, []))
            ent[1].append((int(lo), int(hi) if hi else None, None if ch == 'hidden' else ch, noop == 'noop'))
    return out


def mv_at(ranges, v):
    for lo, hi, ch, noop in ranges:
        if v >= lo and (hi is None or v <= hi):
            return ch, noop
    return None, False


def mv_ranges_of(ranges, name):
    return ','.join(f'{lo}' + ('-' if hi is None else '' if hi == lo else f'-{hi}')
                    for lo, hi, ch, _ in ranges if ch == name) or 'never'


def real_map(q):
    """`fun real(stage: Int): Int = when (stage) { A, B -> 20 ... else -> stage }` -> {logical: stored}."""
    for src in q.srcs.values():
        m = re.search(r'\bfun\s+(?:\w+\.)?real\s*\([^)]*\)[^{=]*=?\s*(?:\{\s*return\s+)?when\s*\(\s*\w+\s*\)\s*\{', src)
        if not m:
            continue
        body = src[m.end():match_close(src, m.end() - 1, '{', '}')]
        out = {}
        for am in re.finditer(r'^\s*([A-Z0-9_][\w\s,]*?)\s*->\s*(\d+|[A-Z][A-Z_0-9]*)\s*$', body, re.M):
            to = q.val(am.group(2))
            for t in am.group(1).split(','):
                v = q.val(t.strip())
                if v is not None and to is not None:
                    out[v] = to
        return out
    return None


EARLY_RETURN = re.compile(r'if\s*\(\s*' + STATE_VAR + r'\s*!=\s*([A-Z][A-Z_0-9]*|\d+)\s*\)\s*\{(?:[^{}]|\{[^{}]*\})*?\breturn\b(?:[^{}]|\{[^{}]*\})*\}')


def guard_mv(q, src, start, pos):
    """find_guard, plus `if (state != X) { ..; return }` blocks earlier in the function (MULTIVAR only)."""
    g = find_guard(q, src, start, pos)
    if g:
        return g
    ms = list(EARLY_RETURN.finditer(src, start, pos))
    if ms and q.val(ms[-1].group(1)) is not None:
        return [q.val(ms[-1].group(1))]
    return None


def writes_chain(q, f, start, end, inherited, depth, chain, out):
    """writes_from, keeping the call chain (function names) to each write: [(guard, to, chain, (file, pos))]."""
    src = q.srcs[f]
    for m in q.write_re.finditer(src, start, end):
        to = q.val(m.group(1))
        if to is None:
            continue
        out.append((guard_mv(q, src, start, m.start()) or inherited, to, tuple(chain), (f, m.start())))
    if depth >= 4:
        return
    for m in re.finditer(r'(?<![.\w])([a-z]\w*)\s*\(', src[start:end]):
        name = m.group(1)
        if name in q.funcs and name not in chain and name not in q.writers:
            g = guard_mv(q, src, start, start + m.start()) or inherited
            for (ff, _, b, e) in q.funcs[name]:
                writes_chain(q, ff, b, e, g, depth + 1, chain + [name], out)


WANTS_TERM = re.compile(STATE_VAR + r'\s*(?:==\s*([A-Z][A-Z_0-9]*|\d+)|in\s+([A-Z][A-Z_0-9]*|\d+)\s*(until|\.\.)\s*([A-Z][A-Z_0-9]*|\d+))\s*$')


def wants_values(q, expr):
    """`wants = { state == A || state in B until C }` -> logical values, or None (open-ended or other forms)."""
    vals = []
    for term in re.split(r'\|\|', expr):
        m = WANTS_TERM.match(term.strip().strip('()').strip())
        if not m:
            return None
        if m.group(1):
            v = q.val(m.group(1))
            if v is None:
                return None
            vals.append(v)
        else:
            a, b = q.val(m.group(2)), q.val(m.group(4))
            if a is None or b is None:
                return None
            vals += range(a, b if m.group(3) == 'until' else b + 1)
    return vals


def npc_spawn_names():
    """npc names spawned directly by a content spawn TOML (a child spawned on its own is always shown)."""
    out = set()
    for f in glob.glob(os.path.join(ROOT, 'content', '**', '*.toml'), recursive=True):
        if 'npc' in os.path.basename(f):
            out |= set(re.findall(r"^npc\s*=\s*'([^']+)'", read(f), re.M))
    return out


def check_multivars(q, defs, endstates, mv, spawned, emit, stats):
    """MULTIVAR: at each stage our handler acts on an npc/loc, the cache must show it (keyed on the quest var).
    MULTIVAR-GAP (report-only): a range of such a table that no value we store ever reaches."""
    qvars, ends = set(), []
    for name, var, comp, row in defs:
        if var:
            qvars.add(var)
        ent = endstates.get(row)
        if ent:
            if ent[0].startswith(('varp:', 'varbit:')):
                qvars.add(ent[0])
            if ent[1] is not None:
                ends.append(ent[1])
        if isinstance(comp, int):
            ends.append(comp)
    tables = {kb: t for kb, t in mv.items() if t[0] in qvars}
    if not tables:
        stats['mv-novar'] += 1
        return
    as_child = {}
    for (kind, base), (var, rs) in mv.items():
        for r in rs:
            if r[2]:
                as_child.setdefault(r[2], set()).add((kind, base))
    # our refs to names in these tables (field -> names); the quest's own dir only
    fields = {}
    for obj, fl in q.local_refs.items():
        for fld, (kind, names) in fl.items():
            for n in names:
                if (kind, n) in tables or any(kb in tables for kb in as_child.get(n, ())):
                    fields.setdefault(n, set()).add(fld)
    if not fields:
        stats['mv-noref'] += 1
        return
    stats['mv-quests'] += 1
    rm = real_map(q)
    real = (lambda v: rm.get(v, v)) if rm is not None else (lambda v: v)
    # writers, wider than MEANING's: any local function that passes its argument on to a writer
    # (raiseState(v) { if (state < v) setState(v) }), and Obj.CONST arguments
    grew = True
    while grew:
        grew = False
        for fn, lst in q.funcs.items():
            if fn in q.writers:
                continue
            for (ff, _, b, e) in lst:
                hm = re.match(r'\s*\(\s*(\w+)\s*:\s*Int\s*\)', q.srcs[ff][q.srcs[ff].find('(', _):b])
                if hm and re.search(r'\b(?:' + '|'.join(sorted(q.writers)) + r')\(\s*(?:[^,()\n]+,\s*)?'
                                    + hm.group(1) + r'\s*\)', q.srcs[ff][b:e]):
                    q.writers.add(fn)
                    grew = True
                    break
    q.write_re = re.compile(r'\b(?:' + '|'.join(sorted(q.writers)) + r')\(\s*(?:[^,()\n]+,\s*)?'
                            r'(?:[A-Z]\w*\.)?([A-Z][A-Z_0-9]*|\d+)\s*\)')
    alls = '\n'.join(q.srcs.values())
    written = {q.val(t) for t in q.write_re.findall(alls)} - {None}
    logical = written | {0}
    stored = {real(v) for v in logical} | {v for _, _, c, _ in defs if isinstance(c, int) for v in [c]}
    inv_const = {}
    for k, v in q.consts.items():
        inv_const.setdefault(v, k)

    def show(v):
        return f'{real(v)}' + (f' ({inv_const[v]}={v})' if rm is not None and real(v) != v and v in inv_const
                               else f' ({inv_const[v]})' if v in inv_const else '')

    def look(t, sv, chain):
        """-> None (shown, or can't tell) or (key, why) when the cache doesn't show t at stored value sv."""
        kind = 'loc' if ('loc', t) in tables or any(k == 'loc' for k, _ in as_child.get(t, ())) else 'npc'
        if (kind, t) in tables:  # a base: what does it show at sv?
            ch, noop = mv_at(tables[(kind, t)][1], sv)
            if ch is None or noop:
                return f'{t}@{sv}', f'{t} shows {"hidden" if ch is None else ch + " (no ops)"}'
            return None
        bases = as_child.get(t, set())
        if any(kb not in tables for kb in bases) or (kind == 'npc' and t in spawned):
            stats['mv-elsewhere'] += 1  # shown by a table on another var, or spawned on its own
            return None
        bases = sorted(bases)
        pick = None
        # a handler shared by several bases (forwardBase): the chain function named for one base picks it
        if len(bases) > 1:
            btok = {kb: {w for fld in fields.get(kb[1], ()) for w in words(fld)} for kb in bases}
            common = set.intersection(*btok.values())
            for fn in reversed(chain):
                hit = [kb for kb, tk in btok.items() if (tk - common) & set(words(fn))]
                if len(hit) == 1:
                    pick = hit[0]
                    break
        use = [pick] if pick else bases
        if any(mv_at(tables[kb][1], sv)[0] == t for kb in use):
            return None
        shown = '; '.join(f'{b} shows {mv_at(tables[(k, b)][1], sv)[0] or "hidden"} ({t} at '
                          f'{mv_ranges_of(tables[(k, b)][1], t)})' for k, b in use)
        return f'{use[0][1] if pick else t}@{sv}', (f'via {chain[-1]}: ' if pick else '') + shown

    def check(tg, v, chain):
        """The trigger's targets are alternatives (one handler over a list of variants): None when one shows,
        else [(target, (key, why))]."""
        bad = []
        for t in tg:
            r = look(t, real(v), chain)
            if r is None:
                return None
            bad.append((t, r))
        return bad

    names = set(fields)
    var = next(iter(tables.values()))[0]
    found, ok_sites = [], set()
    for label, targets, f, b, e, args in triggers(q):
        if not targets:
            continue
        tg = [t for t in targets if t in names]
        lab = label.split('(')[0]
        wm = re.search(r'\bwants\s*=\s*\{(.*?)\}\s*(?:,|$)', args, re.S)
        if wm and tg:
            wv = wants_values(q, wm.group(1))
            if wv is None:
                stats['mv-wants-open'] += 1
            else:
                for v in sorted(set(wv) & logical):
                    stats['mv-checked'] += 1
                    bad = check(tg, v, ())
                    if bad:
                        found.append((lab, v, 'wants', None, bad))
        ws = []
        writes_chain(q, f, b, e, None, 0, [], ws)
        for g, to, chain, site in ws:
            if g is None:
                continue
            for v in sorted(set(g) & logical):
                if v == to:
                    continue
                bad = check(tg, v, chain) if tg else None
                stats['mv-checked'] += bool(tg)
                if bad:
                    found.append((lab, v, f'guard -> {real(to)}', (site, v), bad))
                else:
                    ok_sites.add((site, v))  # this trigger's npc/loc shows when it reaches the write at v
    for lab, v, how, site, bad in found:
        if site in ok_sites:
            stats['mv-shared'] += 1  # a shared helper: another trigger whose target shows reaches it at v
            continue
        emit('MULTIVAR', bad[0][1][0], f'{lab} acts on {"/".join(t for t, _ in bad)[:80]} at {show(v)} ({how}); '
             f'cache {var}: ' + ' | '.join(r[1] for _, r in bad)[:300])
    # GAP: a range (child switch) of a table we use that no stored value reaches
    end = max(ends) if ends else max(stored)
    used = set()
    for n in names:
        for kind in ('npc', 'loc'):
            if (kind, n) in tables:
                used.add((kind, n))
        used |= {kb for kb in as_child.get(n, ()) if kb in tables}
    for kb in sorted(used):
        var, rs = tables[kb]
        shown, miss = set(), {}
        for lo, hi, ch, noop in rs:
            if ch not in names or lo > end:
                continue  # only a child our code uses, within the quest's values
            top = end if hi is None else min(hi, end)
            if any(lo <= v <= top for v in stored):
                shown.add(ch)
            else:
                miss.setdefault(ch, []).append((lo, top, noop))
        for ch, rr in miss.items():
            if ch in shown:
                continue  # shown at some value we store: the other ranges are the cache's per-value variants
            stats['mv-gap'] += 1
            at = ','.join(f'{lo}' if lo == top else f'{lo}-{top}' for lo, top, _ in rr)[:80]
            emit('MULTIVAR-GAP', f'{kb[1]}:{ch}', f'{kb[1]} ({var}) shows {ch}{" (no ops)" if rr[0][2] else ""} '
                 f'only at {at}; we store no value there, so this {ch} (our code uses it) never shows here '
                 f'(ours: {",".join(str(v) for v in sorted(stored))[:80]})')

GATING = ('COORD-MISMATCH', 'MEANING-MISMATCH', 'TRACE-MEANING', 'TRACE-COORD', 'END-STATE', 'MULTIVAR')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--qh', default='~/code/quest-helper', help='Quest Helper checkout (only read with --regen)')
    ap.add_argument('--regen', action='store_true', help='re-parse Quest Helper and rewrite qh_steps.tsv')
    ap.add_argument('--quest', action='append', help='limit to our quest dir(s)')
    ap.add_argument('--trace', help='dir of JUnit XML (TEST-*.xml) with QH-TRACE stdout lines')
    ap.add_argument('--out', default=REPORT_TSV, help='report TSV path')
    ap.add_argument('--strict', action='store_true')
    ap.add_argument('--regen-endstates', action='store_true',
                    help='re-read quest end states from the cache and rewrite quest_end_states.tsv')
    ap.add_argument('--cache', default='~/code/rsmod/.data/cache/vanilla', help='vanilla cache (--regen-endstates)')
    ap.add_argument('--symbols', default=None, help='symbol dir (--regen-endstates/--regen-multivars; default .data/symbols)')
    ap.add_argument('--regen-multivars', action='store_true',
                    help='re-read the multinpc/multiloc tables keyed on quest vars from the cache; rewrite quest_multivars.tsv')
    ap.add_argument('--regen-npc-families', action='store_true',
                    help='re-read every multinpc table + shared display name from the cache; rewrite npc_multinpc_families.tsv')
    ap.add_argument('--regen-loc-sites', action='store_true',
                    help='re-read the cache map: instances of loc types QH targets placed > once; rewrite qh_loc_sites.tsv')
    ap.add_argument('--quests', default=None, help='quest source root (default: this repo); e.g. a scratch copy of old revisions')
    a = ap.parse_args()
    # QUESTS, SPECS and JOURNALS are repo-relative: run from the repo root wherever this was started (#1273),
    # with the caller's own path arguments resolved first.
    for k in ('qh', 'trace', 'out', 'cache', 'symbols', 'quests'):
        v = getattr(a, k)
        if v:
            setattr(a, k, os.path.abspath(os.path.expanduser(v)))
    os.chdir(ROOT)
    global QUESTS
    if a.quests:
        QUESTS = a.quests
    if not os.path.isdir(QUESTS) or not any(
            os.path.isdir(os.path.join(QUESTS, d)) and d != 'framework' for d in os.listdir(QUESTS)):
        sys.exit(f'qh_semantic: no quest folder under {QUESTS}: refusing to run (or regenerate) on nothing')
    t0 = time.time()
    if a.regen:
        regen(a.qh)
    if a.regen_endstates or a.regen_multivars or a.regen_npc_families or a.regen_loc_sites:
        symdir = a.symbols or os.path.join(ROOT, '.data', 'symbols')
        if not os.path.exists(os.path.join(symdir, 'dbrow.sym')):
            symdir = os.path.expanduser('~/code/rsmod/.data/symbols')
        if a.regen_endstates:
            regen_endstates(a.cache, os.path.expanduser(symdir))
        if a.regen_multivars:
            regen_multivars(a.cache, os.path.expanduser(symdir))
        if a.regen_npc_families:
            regen_npc_families(a.cache, os.path.expanduser(symdir))
        if a.regen_loc_sites:
            regen_loc_sites(a.cache, os.path.expanduser(symdir))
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
             'far-only': 0, 'trace-lines': 0, 'trace-unmatched': 0, 'trace-checked': 0, 'trace-own': 0, 'trace-far': 0, 'trace-journal-own': 0, 'trace-journal-transcript': 0,
             'end-defs': 0, 'end-ok': 0, 'mv-novar': 0, 'mv-noref': 0, 'mv-quests': 0, 'mv-checked': 0,
             'mv-elsewhere': 0, 'mv-wants-open': 0, 'mv-gap': 0, 'mv-shared': 0, 'family': 0, 'alias': 0,
             'trace-split': 0, 'trace-split-main': 0}
    endstates = load_endstates()
    multivars = load_multivars()
    spawned = npc_spawn_names() if multivars else set()
    own_numbers, translated = [], []
    counts = {c: 0 for c in GATING + ('TRACE-JOURNAL', 'MULTIVAR-GAP', 'JOURNAL-BLOCK')}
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
        if endstates:
            check_endstates(d, endstates, emit_for(d), stats)
        if multivars:  # cache-only, like END-STATE: every quest dir, Quest Helper match or not
            mq = OurQuest(os.path.join(QUESTS, d), refs_all)
            check_multivars(mq, quest_defs(os.path.join(QUESTS, d)), endstates, multivars, spawned, emit_for(d), stats)
            del mq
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
        rmap = real_map(q) if re.search(r'\bfun\s+(?:\w+\.)?real\s*\(', alls) else None
        WRITTEN[d] = {(rmap or {}).get(v, v) for v in written}  # stored values (TRACE merged-step filter)
        if re.search(r'\bfun\s+(?:\w+\.)?real\s*\(', alls):
            translated.append(d)  # stage names stored through real(stage): constants are not varp values
        elif own:
            own_numbers.append(f'{d}{own[:6]}'.replace(' ', ''))
        else:
            check_meaning(q, byv, emit, stats)
        if not own and not journal_hooked(d):
            check_journal_blocks(d, byv, emit, stats)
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
          f'{stats["no-qh-target"]} QH steps without targets, {stats["dispatcher"]} dispatcher triggers; NPC-FAMILY matched {stats["family"]}, ALIAS {stats["alias"]})')
    if translated:
        print('  MEANING not checked (TRANSLATED: fun real(stage) maps stage names to QH values; TRACE still '
              'checks them): ' + ' '.join(translated))
    if own_numbers:
        print('  MEANING not checked (own numbers, see real_state_values.py): ' + ' '.join(own_numbers))
    if a.trace:
        print(f'  TRACE: {stats["trace-lines"]} QH-TRACE lines ({stats["trace-unmatched"]} unmatched quest/value), '
              f'{stats["trace-checked"]} checked ({stats["trace-own"]} on own numbers skipped, {stats["trace-far"]} TRACE-COORD > {FAR} tiles skipped), {counts["TRACE-MEANING"]} TRACE-MEANING, '
              f'{counts["TRACE-COORD"]} TRACE-COORD, {counts["TRACE-JOURNAL"]} TRACE-JOURNAL (report-only; {stats["trace-journal-own"]} on own numbers, '
              f'{stats["trace-journal-transcript"]} on OSRS journal transcripts skipped)')
        print('    TRACE-MEANING noise filters: ' + ', '.join(
            f'{f} {stats.get("trace-f-" + f, 0)}' for f in TRACE_FILTER_ORDER))
        print(f'    SPLIT-VAR: {stats["trace-split"]} `Quest@var` lines compared on their QH helper class, '
              f'{stats["trace-split-main"]} quest-list-var lines of those quests skipped (qh_helper_vars.tsv)')
        print('    TRACE-COORD noise filters: ' + ', '.join(
            f'{f} {stats.get("trace-c-" + f, 0)}' for f in ('instance', 'before', 'wander', 'multisite')))
        un, part = stats.get('unverifiable', []), stats.get('unverifiable-partial', [])
        print(f'  UNVERIFIABLE (report-only, not in trace=): {len(un)} trace actions at a value whose QH steps name no ids'
              f'{": " + "; ".join(un[:8]) if un else ""}; {len(part)} TRACE-MEANING lines where a target-less QH step '
              f'at `before` may be the trigger{": " + "; ".join(part[:8]) if part else ""}')
    if endstates:
        print(f'  END-STATE: {stats["end-defs"]} QuestDefs vs {os.path.relpath(ENDSTATES_TSV)}, {stats["end-ok"]} complete '
              f'values match, {counts["END-STATE"]} END-STATE (complete value, listRow or progress var differs)')
    else:
        print(f'  END-STATE: skipped, {os.path.relpath(ENDSTATES_TSV)} missing (run --regen-endstates)')
    if multivars:
        print(f'  MULTIVAR: {stats["mv-quests"]} quests use a multinpc/multiloc on their progress var, '
              f'{stats["mv-checked"]} (handler, stage) visibility checks, {counts["MULTIVAR"]} MULTIVAR, '
              f'{counts["MULTIVAR-GAP"]} MULTIVAR-GAP (report-only) (skipped: {stats["mv-novar"]} no table on the var, '
              f'{stats["mv-noref"]} no ref to one, {stats["mv-elsewhere"]} children also shown by another var/spawn, '
              f'{stats["mv-wants-open"]} open-ended wants, {stats["mv-shared"]} shared-helper writes a shown handler reaches)')
    else:
        print(f'  MULTIVAR: skipped, {os.path.relpath(MULTIVARS_TSV)} missing (run --regen-multivars)')
    print(f'  suppressed by qh_semantic_allow.tsv: {suppressed}; per-line report: {os.path.relpath(a.out)}')
    for ln in lines:
        print(ln)
    if unchecked:
        print('  UNCHECKED: ' + ' '.join(unchecked))
    trace = counts['TRACE-MEANING'] + counts['TRACE-COORD']
    print(f'QH-SEMANTIC quests={compared} coord={counts["COORD-MISMATCH"]} meaning={counts["MEANING-MISMATCH"]} '
          f'trace={trace} unchecked={len(unchecked)} journal={counts["TRACE-JOURNAL"]} endstate={counts["END-STATE"]} multivar={counts["MULTIVAR"]} jblock={counts["JOURNAL-BLOCK"]}')
    return 1 if a.strict and any(counts[c] for c in GATING) else 0


if __name__ == '__main__':
    sys.exit(main())
