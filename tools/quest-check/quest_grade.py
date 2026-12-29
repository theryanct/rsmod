#!/usr/bin/env python3
"""Quest spec grader (stream C). Stdlib only, no gradle, about a second per spec.

    python quest_grade.py <spec.toml> [--repo DIR] [--wiki DIR] [--notes FILE] [--metrics CSV] [--no-metrics]

Grades a spec against the OSRS Wiki cache (~/code/wiki-cache) and prints ONE JSON object:
    {"tool":"grade","quest":"<key>","pass":bool,"score":0-100,"findings":[...],"rubric":{...}}
Exit 0 = pass = score >= 90 and no `missing_step` / `wrong_reward` error.

Independence: the grade is run by a fresh agent that did not write the spec. That agent reads the
JSON, checks the Wiki pages itself, and may add judgment findings with --notes (a JSON list of
finding objects; each error costs 5 points, each warn 1). The rubric (points):
  quick_guide 25  every Quick guide checklist step is covered: its npcs are talked to (and its
                  chat options exist), or its items are named in the spec (`missing_step` error)
  transcript  25  share of the quest's Transcript sections the spec runs (`missing_section` warn)
  rewards     20  QP, every {{SCP}} xp reward and every reward item match [rewards]
                  (`wrong_reward` error); reward lines cover the Wiki bullets (warn)
  items       10  Quest details items are named in the spec (`missing_item` warn)
  requirements 10 Quest details quest/skill requirements: the spec carries them (v1 can't, so a
                  quest with requirements loses these points until [requirements] is built)
  journal     10  the journal file exists and every [[journal]] step is one of its steps
Each run is appended to ~/code/rsmod-quest-metrics.csv (time, quest, tool, score, pass, errors,
warns, spec sha) unless --no-metrics.
"""
import argparse
import csv
import datetime
import hashlib
import json
import os
import re
import sys
import tomllib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import quest_speclint as SL  # noqa: E402

PASS_SCORE = 90
# Prep/advice steps (not actions a spec performs): notes, preparation, optional detours, banking.
PREP = re.compile(r"^\s*(note|notes|prepare|preparation|you can|you may|you might|optional|optionally|if you|it is|"
                  r"recommended|it's|make sure|ensure|bank|withdraw|take [^.]*? from (your|the) bank|bring|tip|warning)\b"
                  # Two-player steps (Shield of Arrav's certificate trade with a partner): no spec action.
                  r"|^[^.]*\b(your partner|another player|other player)\b", re.I)
# Talk steps: the only Quick guide steps the spec vocabulary must cover (missing_step = gate error).
TALK_STEP = re.compile(r"^\s*(talk|speak|ask|tell|return to|go back to|report)\b", re.I)
# Reward bullets that are unlocks, not inventory items (POH builds, permissions, access).
UNLOCK = re.compile(r"\bafter the quest\b|\bunlock|\baccess to\b|\bability\b|\buse of\b|\bpermission\b|\bable to\b|\bquest hall\b|\bcan be built\b|\bbuild\b|\bplayer.owned house\b|\bpoh\b|\bdisplay", re.I)
TRAVEL = re.compile(r"^\s*(travel|teleport|go|head|run|walk|return|sail|fly|make your way)\b[^.]*?\bto\b", re.I)
GATE_RULES = {"missing_step", "wrong_reward"}
RULE_CAT = {"uncovered_step": "quick_guide", "unresolved_step": "quick_guide", "missing_step": "quick_guide", "progression": "quick_guide", "chat_option": "quick_guide", "travel_step": "quick_guide", "interceptor_step": "quick_guide", "hook_npc_step": "quick_guide", "external_step": "quick_guide", "prose_step": "quick_guide", "prep_step": "quick_guide", "quick_guide": "quick_guide", "missing_section": "transcript",
            "wrong_reward": "rewards", "reward_lines": "rewards", "missing_item": "items",
            "missing_requirement": "requirements", "journal_step": "journal", "journal_file": "journal"}
WEIGHTS = {"quick_guide": 25, "transcript": 25, "rewards": 20, "items": 10, "requirements": 10, "journal": 10}


def norm(s):
    # {{SCP|Mining|3,000|link=yes}} -> "3000 mining" (reward bullets); other templates drop.
    s = re.sub(r"\{\{SCP\|([A-Za-z ]+)\|([\d,]+)[^}]*\}\}", lambda m: m.group(2).replace(",", "") + " " + m.group(1), s)
    s = re.sub(r"\{\{SCP\|([A-Za-z ]+)[^}]*\}\}", r"\1", s)
    s = re.sub(r"\{\{[^{}]*\}\}", " ", s)
    s = re.sub(r"\[\[([^|\]]*\|)?([^\]]*)\]\]", r"\2", s)
    s = re.sub(r"[^a-z0-9 ]", "", s.lower().replace("_", " ").replace("-", " "))
    s = re.sub(r"\s+", " ", s).strip()
    return re.sub(r"^(the|a|an) ", "", s)


def same_thing(a, b):
    """Equal, one contains the other, or every word of one is in the other ("ancient mace" vs
    ancient_goblin_mace)."""
    if not a or not b:
        return False
    ta, tb = set(a.split()), set(b.split())
    return a == b or a in b or b in a or ta <= tb or tb <= ta


def links(text):
    return [norm(m.split("|")[0]) for m in re.findall(r"\[\[([^\]]+)\]\]", text)]


def obj_syms(repo):
    """{obj sym: id} from .data/symbols/obj.sym (None-safe: {} when absent)."""
    if repo not in obj_syms.cache:
        out = {}
        pth = os.path.join(repo, ".data", "symbols", "obj.sym")
        if os.path.isfile(pth):
            for line in open(pth, encoding="utf-8", errors="replace"):
                parts = line.rstrip("\n").split("\t")
                if len(parts) >= 2 and parts[0].isdigit():
                    out[parts[1]] = int(parts[0])
        obj_syms.cache[repo] = out
    return obj_syms.cache[repo]


obj_syms.cache = {}


def initials(title):
    """Sym prefixes a quest title abbreviates to: Romeo & Juliet -> rj, raj, randj; A Kingdom
    Divided -> akd, kd."""
    words = [w for w in re.split(r"[^a-z0-9&]+", title.lower()) if w]
    out = set()
    for drop_articles in (False, True):
        ws = [w for w in words if not (drop_articles and w in ("a", "an", "the", "of"))]
        out.add("".join("and" if w in ("&", "and") else w[0] for w in ws))
        out.add("".join(w[0] for w in ws if w not in ("&", "and")))
        out.add("".join("a" if w in ("&", "and") else w[0] for w in ws))
    return {x for x in out if len(x) >= 2}


def reward_obj_matches(o, wiki_text, wiki, repo):
    """True when spec reward obj [o] is the obj a Wiki reward link names. A disambiguated link
    ([[Antique lamp (Romeo & Juliet)|..]]) names ONE obj: its item page's |id when cached, else the
    obj whose sym prefix abbreviates the disambiguator (randj_lamp, not A Kingdom Divided's
    akd_lamp, though both are "Antique lamp")."""
    syms = obj_syms(repo)
    names = obj_names(o)
    for m in re.findall(r"\[\[([^\]|]+)(?:\|[^\]]*)?\]\]", wiki_text):
        target = m.strip()
        dm = re.match(r"(.*?)\s*\(([^)]+)\)\s*$", target)
        base = norm(dm.group(1)) if dm else norm(target)
        if not any(same_thing(n, base) or same_thing(n, norm(target)) for n in names):
            continue
        if not dm:
            return True
        page = read(wiki, target.replace(" ", "_"), (".wiki", ".json")) if wiki else None
        ids = {int(x) for x in re.findall(r"^\|\s*id\d*\s*=\s*(\d+)", page or "", re.M)}
        if ids and o in syms:
            if syms[o] in ids:
                return True
            continue
        pref = initials(dm.group(2))
        if any(o.startswith(p + "_") for p in pref):
            return True
        # Another obj with the same name carries the disambiguator's prefix: [o] is the wrong one.
        rivals = [x for x in syms if x != o and any(x.startswith(p + "_") for p in pref)
                  and any(same_thing(n, base) for n in obj_names(x))]
        if rivals:
            continue
        return True  # nothing better to compare: accept the name match
    return False


IMPERATIVE = set("""talk speak ask tell use go head climb enter exit leave kill attack defeat fight slay
pick take grab get search open close read give hand bring return walk run travel teleport cross push pull
operate equip wear wield dig fill light cut chop mine fish cook craft make smith fletch pray bury burn
squeeze jump swim board sail ride follow find collect obtain buy sell trade show put place drop insert
pay unlock lock investigate inspect examine check repair fix build mix grind smash break kick ring knock
offer agree accept continue proceed escape lure kneel cast feed""".split())


def is_action_step(step):
    """True when some clause of the Quick-guide step starts with an imperative verb ("Go inside",
    "As soon as the cut scene ends, turn on protect from melee and attack Tarn"). Tips and cutscene
    prose ("Entrance is the same cave...", "He can attack with...", Tarn's Lair) are not steps."""
    raw = re.sub(r"\{\{[^{}]*\}\}", " ", step)
    raw = re.sub(r"\[\[([^|\]]*\|)?([^\]]*)\]\]", r"\2", raw)
    raw = re.sub(r"\bcut[\s-]+scene", "cutscene", raw, flags=re.I)  # not the verb "cut"
    for clause in re.split(r"[.;:!?()]|,|\bthen\b|\band\b|\bor\b", raw, flags=re.I):
        w = re.findall(r"[a-z]+", clause.lower())
        while w and w[0] in ("then", "also", "now", "next", "finally", "first", "simply", "just", "please", "immediately"):
            w = w[1:]
        if w and w[0] in IMPERATIVE:
            return True
    return False


TALK_LABELS = {"Talk-to", "Talk"}


def strip_kotlin_comments(src):
    """Source without // and /* */ comments (string literals kept: a "//" inside quotes stays)."""
    out, i, n = [], 0, len(src)
    while i < n:
        c = src[i]
        if c == '"':
            j = i + 1
            while j < n and src[j] != '"':
                j += 2 if src[j] == "\\" else 1
            out.append(src[i:j + 1])
            i = j + 1
        elif src.startswith("//", i):
            j = src.find("\n", i)
            i = n if j < 0 else j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            i = n if j < 0 else j + 2
        else:
            out.append(c)
            i += 1
    return "".join(out)


def hook_npc_handlers(src):
    """Npc syms with a TALK handler registered in src (checker 12-09): onOpNpc1(x) or
    onNpcOpLabel(npcTypes, x, "Talk-to"/"Talk"); other ops (attack, pickpocket) don't cover a talk
    step, and commented-out code doesn't count. x is find("sym") or a `val x = find("sym")` field,
    resolved as Object.x when the call is qualified (two objects may share a field name), else by
    the bare name."""
    src = strip_kotlin_comments(src)
    find_val = r"\bval\s+(\w+)\s*(?::\s*[\w.<>?]+)?\s*=\s*find\(\s*\"([^\"]+)\""
    qualified, bare = {}, {}
    decls = list(re.finditer(r"\b(?:object|class)\s+(\w+)", src))
    for k, d in enumerate(decls):
        end = decls[k + 1].start() if k + 1 < len(decls) else len(src)
        for name, sym in re.findall(find_val, src[d.end():end]):
            qualified[f"{d.group(1)}.{name}"] = sym
    for name, sym in re.findall(find_val, src):
        bare.setdefault(name, sym)
    out = set()
    target = r"(?:find\(\s*\"([^\"]+)\"\s*\)|((?:\w+\.)?\w+))"
    calls = [(m, None) for m in re.finditer(r"\bonOpNpc1\(\s*" + target, src)]
    calls += [(m, m.group(3)) for m in re.finditer(
        r"\bonNpcOpLabel\(\s*(?:\w+Types\s*,\s*)?" + target + r"\s*,\s*\"([^\"]+)\"", src)]
    for m, label in calls:
        if label is not None and label not in TALK_LABELS:
            continue
        if m.group(1):
            out.add(m.group(1))
            continue
        ref = m.group(2)
        sym = qualified.get(ref) if "." in ref else None
        sym = sym or bare.get(ref.split(".")[-1])
        if sym:
            out.add(sym)
    return out


def req_quest_met(wiki_link, have_q):
    """A Wiki quest requirement is in the spec's [requirements].quests (normalised names); a subquest
    page link ("Recipe for Disaster/Another Cook's Quest") also matches its def name (12-09)."""
    return any(same_thing(wiki_link, h) or same_thing(norm(wiki_link.split("/")[-1]), h) for h in have_q)


def interceptor_covers(npc_names, src):
    """A talk step on a generic npc ("talk to a shopkeeper") is run by the quest's own Kotlin when it
    registers an npc op interceptor (OpInterceptors.NpcOp, claims(..)) whose code names that kind of
    npc (DttD: isShop(npc) -> tourShop). Matches a 4+ letter stem of the name ("shop" in shopkeeper)
    against identifiers in the interceptor source."""
    if not src or not re.search(r"OpInterceptors\.NpcOp|fun\s+claims\(", src):
        return False
    idents = {w.lower() for w in re.findall(r"[A-Za-z]{4,}", src)}
    camel = {p.lower() for w in re.findall(r"[A-Za-z]+", src) for p in re.findall(r"[A-Z]?[a-z]{3,}", w)}
    for n in npc_names:
        for word in n.split():
            for k in range(len(word), 3, -1):
                stem = word[:k]
                if stem in camel or stem in idents:
                    return True
    return False


def link_names(text):
    """Every name a [[link]] offers: target, target without its "(disambiguator)", piped text.
    [[Antique lamp (Romeo & Juliet)|antique lamp]] -> antique lamp (romeo and juliet), antique lamp."""
    out = set()
    for m in re.findall(r"\[\[([^\]]+)\]\]", text):
        parts = m.split("|")
        out.add(norm(parts[0]))
        out.add(norm(re.sub(r"\s*\([^)]*\)\s*$", "", parts[0])))
        if len(parts) > 1:
            out.add(norm(parts[-1]))
    return out - {""}


def template_field(text, template, field):
    """|field = value (up to the next |field or }}) inside {{template ...}}."""
    m = re.search(r"\{\{" + template + r"\b(.*?)\n\}\}", text, re.S | re.I)
    if not m:
        return None
    body = m.group(1)
    f = re.search(r"^\|\s*" + field + r"\s*=(.*?)(?=^\|\s*\w+\s*=|\Z)", body, re.S | re.M)
    if not f:
        # Fields packed on one line: {{Quest rewards|name=Romeo & Juliet|image=..|qp=5|rewards=
        # (top-level "|" only: skip [[a|b]] and {{x|y}} pipes).
        depth, start, fields = 0, 0, []
        for i, ch in enumerate(body + "|"):
            if body[i:i + 2] in ("[[", "{{"):
                depth += 1
            elif body[i:i + 2] in ("]]", "}}"):
                depth -= 1
            elif ch == "|" and depth <= 0:
                fields.append(body[start:i])
                start = i + 1
        for part in fields:
            fm = re.match(r"\s*" + field + r"\s*=(.*)$", part, re.S)
            if fm:
                return fm.group(1).strip()
    return f.group(1).strip() if f else None


def read(wiki, name, exts=(".wiki", ".md", ".json")):
    p = SL.wiki_find(wiki, name, exts)
    return SL.wiki_text(p) if p else None


def quick_guide_steps(text):
    """Top-level checklist bullets of EVERY {{Checklist}} block (brace-matched: steps carry nested
    {{Chat option}} etc.; Legends' Quest has 7 blocks), sub-bullets folded in. No checklist: the
    Walkthrough section's bullets."""
    bodies, i = [], 0
    while True:
        i = text.find("{{Checklist|", i)
        if i < 0:
            break
        depth, j = 0, i
        while j < len(text):
            if text.startswith("{{", j):
                depth += 1
                j += 2
            elif text.startswith("}}", j):
                depth -= 1
                j += 2
                if depth == 0:
                    break
            else:
                j += 1
        bodies.append(text[i + len("{{Checklist|"):j - 2])
        i = j
    if not bodies:
        m = re.search(r"==Walkthrough==(.*?)(\n==[^=]|\Z)", text, re.S)
        bodies = [m.group(1)] if m else []
    steps = []
    for line in "\n".join(bodies).splitlines():
        line = line.strip()
        if re.match(r"^\*[^*]", line):
            steps.append(line[1:].strip())
        elif line.startswith("**") and steps:
            steps[-1] += " " + line.lstrip("*").strip()
    return [s for s in steps if "quest complete" not in s.lower()]


def same_skill(a, b):
    """Wiki skill vs stat.sym name: Runecraft = runecrafting, Hitpoints = hitpoints, ..."""
    return a == b or a.startswith(b) or b.startswith(a)


ORDINALS = {"first": 1, "second": 2, "third": 3, "fourth": 4, "fifth": 5, "sixth": 6}
PRONOUN = __import__("re").compile(r"\b(talk|speak) to (him|her|them)\b", __import__("re").I)


def step_text(step):
    """Normalised step text padded with spaces, plus "<name> N" for each ordinal ("the third
    tracker gnome" also reads as "tracker gnome 3", Tree Gnome Village's tracker3)."""
    t = norm(step)
    extra = []
    for m in re.finditer(r"\b(first|second|third|fourth|fifth|sixth) ((?:[a-z]+ ){0,2}[a-z]+)", t):
        words = m.group(2).split()
        for k in range(1, len(words) + 1):
            extra.append(" ".join(words[:k]) + f" {ORDINALS[m.group(1)]}")
    return " " + t + " " + " ".join(extra) + " "


def chat_options(step):
    """Normalised {{Chat option|...}} labels of a Quick guide step. Each label carries its menu
    position, with or without a space ("1 Yes." in Imp Catcher, "3Can I speak..." in Legends')."""
    step = re.split(r",?\s+or\s+(?=\{\{Chat option)", step)[0]  # alternatives ("..., or {{Chat option}} if ...") not required
    raw = [o for m in re.findall(r"\{\{Chat option\|([^}]*)\}\}", step) for o in m.split("|")]
    return [n for n in (norm(re.sub(r"^\s*\d+\s*", "", o)) for o in raw) if n]


def transcript_sections(text):
    """Leaf headings (any level, ==..====) of a Transcript page: the dialogue sections a spec runs.
    Imp Catcher nests them under == parts (===); Cook's Assistant has only == sections."""
    ms = list(re.finditer(r"^(={2,5})\s*([^=].*?)\s*\1\s*$", text, re.M))
    heads = [(len(m.group(1)), m.group(2).strip()) for m in ms]
    out, seen = [], {}
    for i, (lv, h) in enumerate(heads):
        if i + 1 < len(heads) and heads[i + 1][0] > lv:
            continue  # a parent heading
        body = text[ms[i].end():ms[i + 1].start() if i + 1 < len(ms) else len(text)]
        if not re.search(r"\w", re.sub(r"<!--.*?-->", "", body, flags=re.S)):
            continue  # empty header (Dream Mentor "Health"): nothing to run
        h = re.sub(r"\s*<!--.*?-->\s*", "", h).strip()
        seen[h] = seen.get(h, 0) + 1
        out.append(h if seen[h] == 1 else f"{h} ({seen[h]})")  # QuestDialogue.parse naming
    return out


def obj_display(o):
    return norm(re.sub(r"_\d+$", "", o))


def obj_names(o):
    """Display names of obj sym [o]: its cache name (dump.obj, grim_wear_helmet = "dwarven helmet")
    and the sym name itself."""
    out = {obj_display(o)}
    if SL.cache_names("obj").get(o):
        out.add(norm(SL.cache_names("obj")[o]))
    return out


def reward_entries(rw):
    """[rewards] objs a Wiki reward bullet can name: `items`, `choice` and `keep` (QuestRewards.keepItems: a quest item
    the player keeps at the end, e.g. Dragon Slayer II's locator orb, which the Wiki lists as a reward)."""
    return [i for k in ("items", "choice", "keep") for i in (rw.get(k, []) or [])]


def known_obj(name):
    """True when [name] is some obj's cache name (so a reward bullet naming it is an item)."""
    names = SL.cache_names("obj")
    if not names:
        return True
    if not hasattr(known_obj, "idx"):
        known_obj.idx = {norm(v) for v in names.values()}
    return name in known_obj.idx


ACTION_RE = re.compile(r"^(set_state:|complete$|hook:)")
SPEC_DRIVEN_RE = r"QuestSpecRunner|\bspec\.bind\(|\bbind\(\s*\w+\s*,\s*SPEC\b"
GUARD_KEYS = ("when", "if")


def transitions(data):
    """Every action list in the spec with the guards that enclose it: [(guards, actions)].
    A generic walk, so new tables (interact, hand_ins, spawns, drops, options) are covered without
    listing them: a list of strings holding a set_state:/complete/hook: action is an action list,
    and every when/if on the way down to it guards it."""
    out = []

    def walk(node, guards):
        if isinstance(node, dict):
            g = guards + [str(x) for k in GUARD_KEYS for x in SL.strs(node.get(k))]
            for k, v in node.items():
                if k in GUARD_KEYS:
                    continue
                walk(v, g)
        elif isinstance(node, list):
            if node and all(isinstance(x, str) for x in node):
                acts = [x for x in node if ACTION_RE.match(x)]
                if acts:
                    out.append((guards, acts))
            else:
                for x in node:
                    walk(x, guards)
        elif isinstance(node, str) and ACTION_RE.match(node):
            out.append((guards, [node]))

    walk({k: v for k, v in data.items() if k not in ("quest", "requirements", "rewards")}, [])
    return out


def guard_ok(expr, state, complete):
    """Can a state predicate hold at progress value `state`? Non-state predicates (items, flags,
    vars, hooks) are assumed satisfiable: the check is about the state graph, not item logic."""
    e = expr.strip()
    if e.startswith("!"):
        inner = e[1:].strip()
        if re.match(r"^(state\b|started$|complete$|not_started$)", inner):
            return not guard_ok(inner, state, complete)
        return True

    def num(x):
        x = x.strip()
        return complete if x == "complete" else int(x)

    if e == "started":
        return state > 0
    if e == "complete":
        return state >= complete
    if e == "not_started":
        return state == 0
    m = re.match(r"^state\s+in\s+(\w+)\s*\.\.\s*(\w+)$", e)
    if m:
        return num(m.group(1)) <= state <= num(m.group(2))
    m = re.match(r"^state\s*(<=|>=|!=|=|<|>)\s*(\w+)$", e)
    if m:
        op, n = m.group(1), num(m.group(2))
        return {"<=": state <= n, ">=": state >= n, "!=": state != n, "=": state == n,
                "<": state < n, ">": state > n}[op]
    return True


def progression(data):
    """(reachable states, complete value, missing hook declarations). Starts at 0; an action list
    fires from a state where all its guards can hold. set_state:N goes to N, complete to the
    completion value, hook:<name> to the states declared in [quest.hook_states] (none if undeclared)."""
    q = data.get("quest", {}) or {}
    complete = q.get("complete")
    if not isinstance(complete, int):
        return None, None, []
    hook_states = q.get("hook_states", {}) or {}
    edges = transitions(data)
    # Transitions Kotlin makes without any spec action (an onOpNpcU feed, a loc handler):
    # hook_states."kotlin:<name>" = ["2->4", "4->10"] (edge from A to B) or [N] (from any state).
    for name, vals in hook_states.items():
        if not str(name).startswith("kotlin:"):
            continue
        for v in SL.strs(vals):
            m = re.match(r"^\s*(\w+)\s*->\s*(\w+)\s*$", str(v))
            if m:
                a, b = (complete if x == "complete" else int(x) for x in m.groups())
                edges.append(([f"state={a}"], [f"set_state:{b}"]))
            elif str(v) == "complete" or str(v).isdigit():
                edges.append(([], [f"set_state:{v}"]))
    undeclared = set()
    seen, todo = {0}, [0]
    while todo:
        st = todo.pop()
        for guards, acts in edges:
            if not all(guard_ok(g, st, complete) for g in guards):
                continue
            for a in acts:
                targets = []
                if a.startswith("set_state:"):
                    v = a[10:].strip()
                    targets = [complete if v == "complete" else int(v)] if v == "complete" or v.isdigit() else []
                elif a == "complete":
                    targets = [complete]
                elif a.startswith("hook:"):
                    name = a[5:]
                    if name in hook_states:
                        targets = [complete if str(x) == "complete" else int(x) for x in SL.strs(hook_states[name])
                                   if str(x) == "complete" or str(x).isdigit()]
                    else:
                        undeclared.add(name)
                for t in targets:
                    if t not in seen:
                        seen.add(t)
                        todo.append(t)
    return seen, complete, sorted(undeclared)


def grade(path, repo, wiki, notes):
    key = os.path.splitext(os.path.basename(path))[0]
    findings, rubric = [], {}

    def f(sev, rule, where, msg):
        findings.append({"severity": sev, "rule": rule, "where": where, "msg": msg})

    try:
        data = tomllib.load(open(path, "rb"))
    except (OSError, tomllib.TOMLDecodeError) as e:
        return {"tool": "grade", "quest": key, "pass": False, "score": 0,
                "findings": [{"severity": "error", "rule": "toml", "where": "file", "msg": str(e)}], "rubric": {}}
    q = data.get("quest", {}) or {}
    page = q.get("wiki_page") or ""
    main = read(wiki, page, (".wiki", ".md", ".json")) if page else None
    if main is None:
        return {"tool": "grade", "quest": key, "pass": False, "score": 0,
                "findings": [{"severity": "error", "rule": "wiki_page", "where": "[quest].wiki_page",
                              "msg": f"'{page}' is not in {wiki}; nothing to grade against"}], "rubric": {}}
    qg = read(wiki, page + "_Quick_guide", (".wiki", ".json")) or main
    tr = read(wiki, f"Transcript_{page}", (".md", ".wiki", ".json")) or ""
    families = SL.read_families(repo)

    # What the spec says, normalised.
    items = {k: SL.strs(v) for k, v in (data.get("items", {}) or {}).items()}
    talks = data.get("talk", []) or []
    talk_names = set()
    for t in talks:
        for n in SL.strs(t.get("npcs")):
            talk_names |= {norm(x) for x in SL.npc_display_names(n, families)}
    options = {norm(o) for t in talks for o in (t.get("options", {}) or {})}
    di = SL.dialogue_index(repo, q.get("dialogue") or "")
    if di:
        options |= {norm(o) for o in di[3]}
    objs = {o for s in items.values() for o in s}
    exprs = []
    for t in talks:
        exprs += SL.strs(t.get("use_items"))
        for r in t.get("rules", []) or []:
            exprs += SL.strs(r.get("then")) + SL.strs(r.get("when"))
            for a in r.get("after", []) or []:
                exprs += SL.strs(a.get("do")) + SL.strs(a.get("if"))
        exprs += [p for p in (t.get("conditions", {}) or {}).values()]
    for e in exprs:
        m = re.match(r"!?(carries|take|give):([a-z0-9_]+)", str(e))
        if m:
            objs.add(m.group(2))
    rw = data.get("rewards", {}) or {}
    objs_disp = {n for o in objs for n in obj_names(o)}
    # Category items ("a light source", "equipment"): an [items] set whose KEY names the category
    # (light_source = ["lantern", "candle", ...]) covers it; speclint checks the members are objs.
    for k, v in (data.get("items", {}) or {}).items():
        if isinstance(v, list) and v:
            objs_disp.add(norm(k))
    sections_used = set()
    # [[interact]] rules run sections too (section = / then section:).
    for it in data.get("interact", []) or []:
        for r in it.get("rules", []) or []:
            if r.get("section"):
                sections_used.add(norm(r["section"]))
            for a in SL.strs(r.get("then")) + [x for af in r.get("after", []) or [] for x in SL.strs(af.get("do"))]:
                if a.startswith("section:"):
                    sections_used.add(norm(a[8:]))
    # v5 [[hand_ins]]: items[].section, last, another and then section: actions.
    for h in data.get("hand_ins", []) or []:
        for it in h.get("items", []) or []:
            if it.get("section"):
                sections_used.add(norm(it["section"]))
            if it.get("obj"):
                objs.add(it["obj"])
        for k in ("last", "another"):
            if h.get(k):
                sections_used.add(norm(h[k]))
        for a in SL.strs(h.get("then")):
            if a.startswith("section:"):
                sections_used.add(norm(a[8:]))
    objs_disp |= {n for o in objs for n in obj_names(o)}
    # Hooks: a section title quoted in the anchor package's Kotlin is run by its hook code.
    hook_src = ""
    try:
        dn = (data.get("quest", {}) or {}).get("dialogue")
        di = SL.dialogue_index(repo, dn) if dn else None
        if di:
            # dialogue_index returns a repo-relative path (absolute only on old copies): relpath against
            # repo resolved it from the cwd (skilling 12-08: hook sections "never run" outside the repo).
            dp = os.path.relpath(di[0], repo) if os.path.isabs(di[0]) else di[0]
            hook_src = SL.pkg_source(SL.anchor_pkg(repo, dp))
    except Exception:
        hook_src = ""
    hook_strings = {norm(x) for x in re.findall(r'"((?:[^"\\]|\\.)*)"', hook_src)}
    # Npcs the quest's Kotlin really handles (an onOpNpc*/onNpcOpLabel registration, not just a
    # "HOOK-owned" comment): talk steps for them are covered (skilling/manager 12-09, LD dream npcs).
    hook_npc_names = set()
    for sym in hook_npc_handlers(hook_src):
        hook_npc_names |= {norm(x) for x in SL.npc_display_names(sym, families)}
    for t in talks:
        for r in t.get("rules", []) or []:
            if r.get("section"):
                sections_used.add(norm(r["section"]))
        for e in exprs:
            if str(e).startswith("section:"):
                sections_used.add(norm(str(e)[8:]))

    # Progression (manager 12-09, Lunar Diplomacy graded 96 but only ever set state 10): the spec's
    # transitions must reach [quest].complete from 0. Coverage alone can't see a dead end.
    reach, comp, undeclared = progression(data)
    if comp is not None and comp not in reach:
        hint = f"; hooks with no [quest.hook_states] entry: {', '.join(undeclared)}" if undeclared else ""
        msg = f"no path from state 0 to complete={comp}: reachable states {sorted(reach)}{hint}"
        # Gate only when the spec drives the quest (its package binds through QuestSpecRunner, or there
        # is no Kotlin anchor). A golden/draft spec over a hand-written Kotlin quest leaves progression
        # to that Kotlin: warn, so the gap is visible without failing quests that complete in game.
        spec_driven = not hook_src or re.search(SPEC_DRIVEN_RE, hook_src)
        if spec_driven:
            f("error", "missing_step", "progression", msg)
        else:
            f("warn", "progression", "progression", msg + " (Kotlin-driven quest: not gated)")

    # v5 (extension 12-09) [item_sources]: an item a guard needs the player to carry (carries / carries_all / carries_any,
    # handing:, can_hand_in:) with no source, no [[drops]] row and no spec give: action is one SpecPlayer
    # has to grant (a gap there). Warn only: the source may be a hand-written step or a shop.
    sources = data.get("item_sources", {}) or {}
    dropped = {d.get("obj") for d in data.get("drops", []) or [] if isinstance(d, dict)}
    spec_text = json.dumps({k: v for k, v in data.items() if k != "item_sources"})
    given = set(re.findall(r'"give:([\w+]+)', spec_text))
    sets = {k: SL.strs(v) for k, v in (data.get("items", {}) or {}).items()}
    hand_items = {h.get("key"): [it.get("obj") for it in h.get("items", []) or []]
                  for h in data.get("hand_ins", []) or [] if isinstance(h, dict)}
    needed = set()
    for g in re.findall(r'"(carries(?:_all|_any)?:[\w+]+|handing:[\w+]+|can_hand_in:[\w+]+)', spec_text):
        kind, _, arg = g.partition(":")
        if kind == "can_hand_in":
            needed.update(hand_items.get(arg, []))
        elif kind in ("carries_all", "carries_any"):
            needed.update(sets.get(arg, [arg]))
        else:
            needed.add(arg)
    no_source = sorted(o for o in needed if o and o not in sources and o not in dropped and o not in given)
    if no_source:
        f("warn", "item_source", "item_sources",
          f"{len(no_source)} needed item(s) with no source (SpecPlayer grants them = gap): {', '.join(no_source[:12])}")

    # Quick guide. Talk steps must be covered by a [[talk]] (missing_step: gate error). Loc, kill,
    # use and item steps are covered when the spec names the target ([[interact]], spawns, drops,
    # items) and otherwise only cost points (uncovered_step warn): hooks and the playthrough own
    # them. Travel/prep steps aren't graded.
    targets = set()
    for it in data.get("interact", []) or []:
        if it.get("loc"):
            targets.add(obj_display(it["loc"]))
            if SL.cache_names("loc").get(it["loc"]):
                targets.add(norm(SL.cache_names("loc")[it["loc"]]))
        if it.get("npc"):
            targets |= {norm(x) for x in SL.npc_display_names(it["npc"], families)}
    for tbl in ("spawns", "drops", "followers"):
        for row in data.get(tbl, []) or []:
            if row.get("npc"):
                targets |= {norm(x) for x in SL.npc_display_names(row["npc"], families)}
    # v5 [[external]]: another class binds the loc/npc (Roving Elves on Waterfall's locs).
    externals = set()
    for e in data.get("external", []) or []:
        if e.get("loc"):
            externals.add(obj_display(e["loc"]))
            if SL.cache_names("loc").get(e["loc"]):
                externals.add(norm(SL.cache_names("loc")[e["loc"]]))
        if e.get("npc"):
            externals |= {norm(x) for x in SL.npc_display_names(e["npc"], families)}
    hook_actions = {str(e)[5:] for e in exprs if str(e).startswith("hook:")}
    for it in data.get("interact", []) or []:
        for r in it.get("rules", []) or []:
            hook_actions |= {a[5:] for a in SL.strs(r.get("then")) if a.startswith("hook:")}
    steps = quick_guide_steps(qg)
    covered = 0
    counted = 0
    prev_npcs = set()
    for i, s in enumerate(steps):
        names = set(links(s))
        opts = chat_options(s)
        text = step_text(s)
        npc_hits = (names & talk_names) | {n for n in talk_names if len(n) >= 3 and f" {n} " in text}
        if not npc_hits and PRONOUN.search(s):
            npc_hits = set(prev_npcs)  # "Talk to him again" / "talk to him a third time": the previous step's npc
        prev_npcs = npc_hits or prev_npcs
        item_hits = {n for n in names if any(same_thing(n, o) for o in objs_disp)}
        tgt_hits = {n for n in targets if len(n) > 3 and f" {n} " in text} | (names & targets)
        if not names and not opts and not npc_hits:
            continue  # preparation advice ("Ensure that you have 2 empty inventory slots"): nothing to cover
        if not npc_hits and not opts and not item_hits and not tgt_hits and not is_action_step(s):
            f("warn", "prose_step", f"quick_guide[{i}]", f"tip/description, not an action step: {norm(s)[:100]}")
            continue
        if not npc_hits and not opts and not item_hits and not tgt_hits and PREP.match(s):
            f("warn", "prep_step", f"quick_guide[{i}]", f"prep/advice step not graded: {norm(s)[:100]}")
            continue
        if not npc_hits and not opts and not item_hits and not tgt_hits and TRAVEL.match(s):
            # Travel/prep ("Travel to [[Port Phasmatys]] (take a [[charter ship]]...)"): places and
            # transports only, nothing a spec covers (Cabin Fever, Roving Elves, Dream Mentor).
            f("warn", "travel_step", f"quick_guide[{i}]", f"travel step not graded: {norm(s)[:100]}")
            continue
        counted += 1
        if npc_hits:
            missing = [o for o in opts if o not in options]
            if missing:
                # The Quick guide's option wording drifts from the transcript's ("The Demon Slayer
                # Quest" vs "Talk about Demon Slayer."): the npc is talked to, so not a missing step.
                f("warn", "chat_option", f"quick_guide[{i}]", f"chat option(s) {missing} not in [talk.options] or the dialogue")
            covered += 1
        elif item_hits or tgt_hits:
            covered += 1
        elif opts and all(o in options for o in opts):
            covered += 1  # the conversation exists (npc described, not named: "Talk to the fallen man")
        elif (TALK_STEP.match(s) or opts) and names - {"quest"} and interceptor_covers(names - {"quest"}, hook_src):
            covered += 1
            f("warn", "interceptor_step", f"quick_guide[{i}]",
              f"assumed covered by a generic npc interceptor in the quest's Kotlin: {norm(s)[:110]}")
        elif (TALK_STEP.match(s) or opts) and names - {"quest"} and (names & hook_npc_names):
            covered += 1
            f("warn", "hook_npc_step", f"quick_guide[{i}]",
              f"covered by an npc op handler in the quest's Kotlin (one handler per id): {norm(s)[:110]}")
        elif (TALK_STEP.match(s) or opts) and names - {"quest"}:
            f("error", "missing_step", f"quick_guide[{i}]", f"talk step with no [[talk]] for its npc: {norm(s)[:140]}")
        elif TALK_STEP.match(s) or opts:
            f("warn", "unresolved_step", f"quick_guide[{i}]", f"talk step names no npc the grader can resolve: {norm(s)[:120]}")
        elif {n for n in externals if len(n) > 3 and f" {n} " in text} | (names & externals):
            covered += 1
            f("warn", "external_step", f"quick_guide[{i}]", f"covered by an [[external]] binding: {norm(s)[:110]}")
        elif hook_actions:
            f("warn", "uncovered_step", f"quick_guide[{i}]",
              f"assumed covered by hook(s) {sorted(hook_actions)[:4]}: {norm(s)[:110]}")
        else:
            f("error", "missing_step", f"quick_guide[{i}]",
              f"no talk/interact/spawn/drop/item/hook in the spec covers: {norm(s)[:120]}")
    rubric["quick_guide"] = (covered / counted) if counted else 1.0
    if not steps:
        f("warn", "quick_guide", "wiki", "no Quick guide checklist found; step check skipped")

    # Transcript sections.
    secs = transcript_sections(tr)
    if secs:
        missing = [s for s in secs if norm(s) not in sections_used and norm(s) not in hook_strings]
        rubric["transcript"] = 1 - len(missing) / len(secs)
        for s in missing:
            f("warn", "missing_section", "[[talk]]", f"Transcript section '{s}' is never run")
    else:
        rubric["transcript"] = 0.0
        f("warn", "missing_section", "wiki", f"no Transcript:{page} sections cached")

    # Rewards.
    qr = template_field(main, "Quest rewards", "rewards") or ""
    qp = template_field(main, "Quest rewards", "qp")
    parts, bad = 0, 0
    if qp is not None:
        parts += 1
        try:
            if int(re.sub(r"[^0-9]", "", qp) or -1) != q.get("quest_points"):
                bad += 1
                f("error", "wrong_reward", "[quest].quest_points", f"Wiki QP {qp}, spec {q.get('quest_points')}")
        except ValueError:
            pass
    spec_xp = {norm(x.get("stat", "")): x.get("amount") for x in rw.get("xp", []) or []}
    for skill, amt in re.findall(r"\{\{SCP\|([A-Za-z]+)\|([\d,]+)", qr):
        parts += 1
        want = int(amt.replace(",", ""))
        got = next((v for k, v in spec_xp.items() if same_skill(k, norm(skill))), None)
        if got is None or int(got) != want:
            bad += 1
            f("error", "wrong_reward", "[rewards].xp", f"Wiki {want} {skill} xp, spec {got}")
    # A `keep` obj is never granted by the ending (QuestRewards.keepItems), so it counts as a delivered Wiki reward only
    # when the spec itself gives it (a give: action or a [[drops]] row). One given by Kotlin isn't seen here: warned.
    spec_gives = set(re.findall(r'"give:([\w+]+)', json.dumps({k: v for k, v in data.items()
                                                                if k not in ("item_sources", "test", "rewards")})))
    spec_gives |= {d.get("obj") for d in data.get("drops", []) or [] if isinstance(d, dict)}
    given_entries = []
    for i in reward_entries(rw):
        o = i.get("obj", "")
        if i in (rw.get("keep", []) or []) and o not in spec_gives:
            f("warn", "keep_not_given", "[rewards].keep",
              f"'{o}' is kept but no give: or [[drops]] row in the spec gives it: not counted as a Wiki reward")
            continue
        given_entries.append(i)
    reward_objs = {n for i in given_entries for n in obj_names(i.get("obj", ""))}
    bullets = [b.strip() for b in re.findall(r"^\*(.*)$", qr, re.M)]
    for b in bullets:
        if "SCP" in b or UNLOCK.search(b):
            continue
        # Only bullets that name an item: permissions/unlocks/minigame access are not [rewards].items.
        lk = [l for l in links(b) if l not in ("experience",) and known_obj(l)]
        if not lk:
            continue
        parts += 1
        if not any(same_thing(l, r) for l in lk for r in reward_objs):
            bad += 1
            f("error", "wrong_reward", "[rewards].items", f"Wiki reward '{norm(b)[:80]}' has no matching [rewards].items obj")
    wiki_reward_links = set(links(qr)) | link_names(qr)
    # Given rewards only: a `keep` item is one got mid-quest and kept (QUEST_SCHEMA.md), on the Wiki's reward list or not.
    for it in [i for k in ("items", "choice") for i in (rw.get(k, []) or [])]:
        o = it.get("obj", "")
        if o and not reward_obj_matches(o, qr, wiki, repo):
            parts += 1
            bad += 1
            f("error", "wrong_reward", "[rewards].items", f"'{o}' x{it.get('count', 1)} is not a Wiki reward")
    lines = [norm(l) for l in SL.strs(rw.get("lines"))]
    for b in bullets:
        nb = norm(b)
        if "SCP" not in b and not any(known_obj(l) for l in links(b)) or UNLOCK.search(b):
            continue  # prose (post-quest notes, NMZ/kudos access): not a scroll line the spec must carry
        if not any(set(l.split()) & set(nb.split()) - {"the", "a", "of", "and", "xp", "experience"} for l in lines):
            f("warn", "reward_lines", "[rewards].lines", f"no scroll line for Wiki reward '{nb[:80]}'")
    rubric["rewards"] = 1 - bad / parts if parts else 1.0

    # Items needed.
    itext = template_field(main, "Quest details", "items") or ""
    need = []
    for b in re.split(r"^\s*\*+", itext, flags=re.M):
        lk = [l for l in links(b) if not re.match(r"(noted|coins?|file|image)\b", l)]
        if lk and lk[0] not in need:
            need.append(lk[0])
    need = [n for n in need if n and n not in ("none",)]
    hit = [n for n in need if any(same_thing(n, o) for o in objs_disp)]
    for n in need:
        if n not in hit:
            f("warn", "missing_item", "[items]", f"Quest details item '{n}' is not named in the spec")
    rubric["items"] = len(hit) / len(need) if need else 1.0

    # Requirements: quests (links to quest pages), skills ({{SCP}}), QP. Combat level and other
    # non-quest links aren't quests (Dream Mentor's "Combat level 85"); v3 can't carry combat, so
    # it is a warn that costs nothing.
    reqtext = template_field(main, "Quest details", "requirements") or ""
    req = data.get("requirements", {}) or {}
    req_wo_scp = re.sub(r"\{\{SCP\|[^}]*\}\}", " ", reqtext)
    wiki_quests = []
    for l in links(req_wo_scp):
        if l in talk_names or re.search(r"combat|quest point|skill|level", l):
            continue
        pg = read(wiki, l, (".wiki", ".json"))
        if pg and "{{Infobox Quest" in pg and l not in wiki_quests:
            wiki_quests.append(l)
    wiki_skills = [(sk, lv) for sk, lv in re.findall(r"\{\{SCP\|([A-Za-z]+)\|(\d+)", reqtext) if sk.lower() != "combat"]
    have_q = {norm(x) for x in SL.strs(req.get("quests"))}
    have_q |= {norm(x.replace("_", " ")) for x in SL.strs(req.get("quests"))}
    have_s = {norm(x.get("stat", "")) for x in req.get("skills", []) or [] if isinstance(x, dict)}
    # A subquest requirement links its page ("Recipe for Disaster/Another Cook's Quest"); the spec
    # names the QuestDef ("Another Cook's Quest"): match on the page's last segment too (12-09).
    miss_q = [x for x in wiki_quests if not req_quest_met(x, have_q)]
    miss_s = [f"{sk} {lv}" for sk, lv in wiki_skills if not any(same_skill(h, norm(sk)) for h in have_s)]
    total = len(wiki_quests) + len(wiki_skills)
    rubric["requirements"] = 1 - (len(miss_q) + len(miss_s)) / total if total else 1.0
    if miss_q or miss_s:
        f("warn", "missing_requirement", "[requirements]", f"spec lacks Wiki requirements: skills {miss_s or '-'} / quests {miss_q[:8] or '-'}")
    m = re.search(r"combat level\D{0,20}(\d+)|\{\{Combat level\|(\d+)|\{\{SCP\|Combat\|(\d+)", reqtext, re.I)
    if m:
        f("warn", "requirement_unsupported", "[requirements]", f"combat level {m.group(1) or m.group(2) or m.group(3)} (v3 [requirements] has no combat key)")

    # Journal.
    row = SL.resolve_row(repo, path, q)
    jp = SL.journal_path(repo, path, row)
    if os.path.isfile(jp):
        jt = open(jp, encoding="utf-8", errors="replace").read()
        steps_j = {int(m) for m in re.findall(r"^step\t(\d+)", jt, re.M)}
        bad_j = [j.get("step") for j in data.get("journal", []) or [] if steps_j and j.get("step") not in steps_j]
        rubric["journal"] = 0.5 if bad_j else 1.0
        for s in bad_j:
            f("warn", "journal_step", "[[journal]]", f"step {s} is not a step in {row}.journal")
    else:
        rubric["journal"] = 0.0
        f("error", "journal_file", "[quest]", f"no {row}.journal")

    score = sum(WEIGHTS[k] * rubric.get(k, 0) for k in WEIGHTS)
    for n in notes:
        n = dict(n)
        n.setdefault("rule", "agent_note")
        n.setdefault("where", "-")
        n["agent"] = True
        findings.append(n)
        score -= 5 if n.get("severity") == "error" else 1
    score = max(0, round(score))
    gate = [x for x in findings if x["severity"] == "error" and x["rule"] in GATE_RULES]
    ok = score >= PASS_SCORE and not gate
    return {"tool": "grade", "quest": key, "pass": ok, "score": score, "findings": findings,
            "rubric": {k: round(WEIGHTS[k] * v, 1) for k, v in rubric.items()},
            # Where the points went (pass needs >= 90): category -> points lost + the findings behind it.
            "lost": {k: {"points": round(WEIGHTS[k] * (1 - rubric.get(k, 0)), 1),
                         "findings": [x["msg"] for x in findings if RULE_CAT.get(x["rule"]) == k][:6]}
                     for k in WEIGHTS if rubric.get(k, 0) < 1}}


def record(csv_path, path, r):
    sha = hashlib.sha1(open(path, "rb").read()).hexdigest()[:10] if os.path.isfile(path) else ""
    new = not os.path.isfile(csv_path)
    with open(csv_path, "a", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        if new:
            w.writerow(["time", "quest", "tool", "score", "pass", "errors", "warns", "spec_sha"])
        errs = sum(1 for x in r["findings"] if x["severity"] == "error")
        w.writerow([datetime.datetime.now().isoformat(timespec="seconds"), r["quest"], r["tool"], r["score"],
                    int(r["pass"]), errs, len(r["findings"]) - errs, sha])


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("spec")
    ap.add_argument("--repo")
    ap.add_argument("--wiki", default=os.environ.get("WIKI_CACHE", os.path.expanduser("~/code/wiki-cache")))
    ap.add_argument("--notes", help="JSON list of extra findings from the grading agent")
    ap.add_argument("--metrics", default=os.path.expanduser("~/code/rsmod-quest-metrics.csv"))
    ap.add_argument("--no-metrics", action="store_true")
    a = ap.parse_args()
    repo = a.repo or SL.repo_root(a.spec)
    notes = json.load(open(a.notes, encoding="utf-8")) if a.notes else []
    r = grade(a.spec, repo, a.wiki, notes)
    print(json.dumps(r, ensure_ascii=False))
    if not a.no_metrics:
        try:
            record(a.metrics, a.spec, r)
        except OSError:
            pass
    sys.exit(0 if r["pass"] else 1)


if __name__ == "__main__":
    main()
