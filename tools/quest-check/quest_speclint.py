#!/usr/bin/env python3
"""Quest spec lint (stream C). Stdlib only, no gradle, runs in about a second.

    python quest_speclint.py <spec.toml> [--repo DIR] [--wiki DIR]
    python quest_speclint.py --all [--repo DIR]          # every content/quests/specs/*.toml
    python quest_speclint.py --all --wiki-only [--repo DIR] [--wiki DIR]
        only the Wiki checks (wiki_page, no_silent_talk, with the dump.npc names): the laptop's speclint_wiki
        row (12-24). No Wiki cache = red (never skipped). Without the cache the full lint skips exactly these.

Prints ONE JSON object per spec on stdout (with --all: one per line, then a summary object):
    {"tool":"speclint","quest":"<key>","pass":bool,"score":null,
     "findings":[{"severity":"error|warn","rule":"...","where":"section/key","msg":"..."}]}
Exit 0 = every spec passed (no error findings).

The loader (framework/spec/QuestSpec.kt, stream A) is fail-closed; this lint mirrors it so the
same errors show pre-push instead of at boot. Its BUILT_* sets are read from QuestSpec.kt itself,
so the lint follows the loader as vocabulary is switched on. On top of the loader it checks what
binds late and so escapes symcheck/testsyms:
  - every cache name against .data/symbols/<kind>.sym (right kind: an obj named as an npc fails);
  - talk sections / dialogue cond / option labels against the quest's .dialogue file;
  - the progress var, QH key, complete value and set_state values against Quest Helper data;
  - the journal file exists for the quest's list row;
  - no silent talk: every [[talk]] npc speaks in the quest's Transcript page, or a
    Transcript_<npc> page exists (wiki-cache; skipped with a warning when the cache is absent, as
    in CI).
The accepted schema_version range (MIN_SCHEMA_VERSION..SCHEMA_VERSION) and BUILT_KEYS are read
from QuestSpec.kt too; [quest].hooks names must be registered (hooks.action/predicate("name"))
by Kotlin in the anchor's package (QuestSpecHooks, checked at bind otherwise).
Rules are stable ids (skilling's loop keys on them): toml, schema_version, built_table,
built_key, required_key, key_filename, progress_var, built_predicate, built_action, built_mood,
item_set, expr_shape, rule_shape, follower_key, spawn_key, duplicate_key, diary_task,
hook_declared, hook_unregistered, hook_unused, requirements_start, requirements_built, sym_missing, sym_kind,
dialogue_file, dialogue_section, dialogue_cond, dialogue_option, qh_key, qh_complete,
state_range, journal_file, journal_step, no_silent_talk, wiki_page, test_start, rewards.
"""
import argparse
import glob
import json
import os
import re
import subprocess
import sys
import tomllib

SPEC_DIR = "content/quests/specs"
SPEC_KT = "content/quests/src/main/kotlin/org/rsmod/content/quests/framework/spec/QuestSpec.kt"
RES = "content/quests/src/main/resources/org/rsmod/content/quests"
JOURNALS = RES + "/framework/journals"
SYMS = ".data/symbols"
QH_STEPS = "tools/quest-check/qh_steps.tsv"
QH_STATES = "tools/quest-check/qh_state_values.tsv"
FAMILIES = "tools/quest-check/npc_multinpc_families.tsv"
SYM_KINDS = ("npc", "obj", "loc", "varp", "varbit", "stat", "seq", "inv")
# Fallbacks if QuestSpec.kt can't be read (e.g. run against an old checkout).
DEFAULT_BUILT = {
    "BUILT_PREDICATES": {"state", "started", "complete", "not_started", "carries", "carries_all", "carries_any", "carries_none"},
    "BUILT_ACTIONS": {"set_state", "take", "take_all", "give", "section", "complete", "mes"},
    "BUILT_MOODS": {"neutral", "happy", "sad", "angry", "confused", "shocked", "laugh"},
    "BUILT_TABLES": {"schema_version", "quest", "requirements", "items", "journal", "talk", "rewards", "test", "item_sources", "specplayer"},
}
NPC_SUFFIXES = re.compile(r"(_(quest|post|pre|multinpc|multi|child|base|vis|visible|cutscene|follower|\d+))+$")


DUMPS = os.environ.get("QUEST_DUMPS", os.path.expanduser("~/code/wiki-cache/osrs-dumps/rev243"))
CLIENT_SHARED = "tools/quest-check/client_shared_vars.txt"
KOTLIN_TALK = "tools/quest-check/kotlin_talk_allow.tsv"
_NAMES = {}


def cache_names(kind):
    """{sym: lower-case cache display name} from <DUMPS>/dump.<kind> (npc/obj/loc); {} when absent (CI)."""
    if kind not in _NAMES:
        out, cur = {}, None
        p = os.path.join(DUMPS, "dump." + kind)
        if os.path.isfile(p):
            with open(p, encoding="utf-8", errors="replace") as fh:
                for line in fh:
                    if line.startswith("["):
                        cur = line.strip()[1:-1]
                    elif cur and line.startswith("name="):
                        out[cur] = line[5:].strip().lower()
        _NAMES[kind] = out
    return _NAMES[kind]


def kotlin_talk_allow(repo):
    """quest key -> hooks that may own a whole talk (a [[talk]] rule that runs only hook: actions)."""
    out = {}
    p = os.path.join(repo, KOTLIN_TALK)
    if not os.path.isfile(p):
        return out
    with open(p, encoding="utf-8") as fh:
        for line in fh:
            if not line.strip() or line.startswith("#"):
                continue
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 3 and len(parts[2].strip()) >= 10:
                out.setdefault(parts[0], set()).add(parts[1])
    return out


def client_shared_vars(repo):
    """Varps the client writes (clientcode, option_*/settings_*) and the varbits packed into them:
    a quest var there is wiped by Esc/keybinds/settings (#27). From client_shared_vars.txt
    (regenerate: quest_speclint.py --regen-client-shared, needs the rev243 dumps)."""
    p = os.path.join(repo, CLIENT_SHARED)
    if not os.path.isfile(p):
        return set()
    return {l.split("\t")[1].strip() for l in open(p, encoding="utf-8") if l.strip() and not l.startswith("#") and "\t" in l}


def regen_client_shared(repo):
    varps, cur = set(), None
    for line in open(os.path.join(DUMPS, "dump.varp"), encoding="utf-8", errors="replace"):
        if line.startswith("["):
            cur = line.strip()[1:-1]
            if re.match(r"(option_|settings_)", cur):
                varps.add(cur)
        elif cur and line.startswith("clientcode="):
            varps.add(cur)
    bits, cur = [], None
    for line in open(os.path.join(DUMPS, "dump.varbit"), encoding="utf-8", errors="replace"):
        if line.startswith("["):
            cur = line.strip()[1:-1]
        elif cur and line.startswith("basevar=") and line.strip()[8:] in varps:
            bits.append(cur)
    with open(os.path.join(repo, CLIENT_SHARED), "w", encoding="utf-8", newline="\n") as fh:
        fh.write("# Client-shared vars (quest_speclint client_shared_var): varps with clientcode or named\n"
                 "# option_*/settings_*, and every varbit packed into them (rev243 dumps). kind<TAB>name\n")
        for v in sorted(varps):
            fh.write(f"varp\t{v}\n")
        for b in sorted(bits):
            fh.write(f"varbit\t{b}\n")
    return len(varps), len(bits)


class Lint:
    def __init__(self, key):
        self.key = key
        self.findings = []

    def err(self, rule, where, msg):
        self.findings.append({"severity": "error", "rule": rule, "where": where, "msg": msg})

    def warn(self, rule, where, msg):
        self.findings.append({"severity": "warn", "rule": rule, "where": where, "msg": msg})

    def result(self):
        ok = not any(f["severity"] == "error" for f in self.findings)
        return {"tool": "speclint", "quest": self.key, "pass": ok, "score": None, "findings": self.findings}


def repo_root(start):
    d = os.path.abspath(start if os.path.isdir(start) else os.path.dirname(start))
    try:
        out = subprocess.run(["git", "-C", d, "rev-parse", "--show-toplevel"], capture_output=True, text=True)
        if out.returncode == 0 and out.stdout.strip():
            return out.stdout.strip()
    except OSError:
        pass
    while d != os.path.dirname(d):
        if os.path.isdir(os.path.join(d, SPEC_DIR)):
            return d
        d = os.path.dirname(d)
    return os.getcwd()


def read_built(repo):
    built = {k: set(v) for k, v in DEFAULT_BUILT.items()}
    p = os.path.join(repo, SPEC_KT)
    if not os.path.isfile(p):
        return built
    src = open(p, encoding="utf-8").read()
    for name in built:
        m = re.search(name + r"[^=]*=\s*setOf\(([^)]*)\)", src, re.S)
        if m:
            built[name] = set(re.findall(r'"([^"]+)"', m.group(1)))
    return built


def read_versions(repo):
    """(MIN_SCHEMA_VERSION, SCHEMA_VERSION) from QuestSpec.kt (v1 loaders have no MIN: min = max)."""
    p = os.path.join(repo, SPEC_KT)
    src = open(p, encoding="utf-8").read() if os.path.isfile(p) else ""
    mx = re.search(r"\bSCHEMA_VERSION:\s*Int\s*=\s*(\d+)", src)
    mn = re.search(r"\bMIN_SCHEMA_VERSION:\s*Int\s*=\s*(\d+)", src)
    hi = int(mx.group(1)) if mx else 1
    return (int(mn.group(1)) if mn else hi), hi


def read_keys(repo):
    """BUILT_KEYS (table -> keys the loader reads) from QuestSpec.kt; empty on a v1 loader."""
    p = os.path.join(repo, SPEC_KT)
    src = open(p, encoding="utf-8").read() if os.path.isfile(p) else ""
    m = re.search(r"BUILT_KEYS\s*=\s*mapOf\((.*?)\n\s*\)", src, re.S)
    out = {}
    for t, body in re.findall(r'"(\w+)"\s+to\s+setOf\(([^)]*)\)', m.group(1) if m else ""):
        out[t] = set(re.findall(r'"([^"]+)"', body))
    return out


def read_diary(repo):
    """DiaryTask entry names (api/diaries AchievementDiaries.kt); empty when not found."""
    p = os.path.join(repo, "api/diaries/src/main/kotlin/org/rsmod/api/diaries/AchievementDiaries.kt")
    if not os.path.isfile(p):
        return set()
    src = open(p, encoding="utf-8").read()
    return set(re.findall(r"^\s+([A-Z][A-Za-z0-9_]*)\(DiaryRegion\.", src, re.M))


def read_syms(repo):
    syms = {}
    for kind in SYM_KINDS:
        p = os.path.join(repo, SYMS, kind + ".sym")
        names = set()
        if os.path.isfile(p):
            for line in open(p, encoding="utf-8", errors="replace"):
                parts = line.rstrip("\n").split("\t")
                if len(parts) >= 2:
                    names.add(parts[1])
        syms[kind] = names
    return syms


def strs(v):
    if v is None:
        return []
    if isinstance(v, str):
        return [v]
    if isinstance(v, list):
        return [str(x) for x in v]
    return [str(v)]


def pred_name(p):
    bare = p[1:] if p.startswith("!") else p
    return re.split(r"[:=<>]| in ", bare, maxsplit=1)[0].strip(), bare


def dialogue_index(repo, name):
    """(path, sections, conds, options, speakers) of <name>.dialogue under the quests resources."""
    hits = glob.glob(os.path.join(repo, RES, "**", name + ".dialogue"), recursive=True)
    if not hits:
        return None
    path = hits[0]
    sections, conds, options, speakers = set(), set(), set(), set()
    for line in open(path, encoding="utf-8", errors="replace"):
        parts = line.rstrip("\n").split("\t")
        if len(parts) < 3:
            continue
        kind = parts[1]
        if kind == "section":
            title = parts[2].strip()
            n, t = 2, title
            while t in sections:  # QuestDialogue.parse: repeated headings become "Title (2)", "Title (3)", ...
                t = f"{title} ({n})"
                n += 1
            sections.add(t)
        elif kind == "cond":
            conds.add(parts[2].strip())
        elif kind == "option":
            options.add(parts[2].strip())
        elif kind == "line" and len(parts) >= 4:
            speakers.add(parts[2].strip().lower())
    return os.path.relpath(path, repo).replace("\\", "/"), sections, conds, options, speakers


_WIKI_INDEX = {}


def wiki_key(name):
    '''Cache lookup key: url-unquoted, case-folded, spaces/underscores and apostrophes unified.'''
    from urllib.parse import unquote
    n = unquote(name).replace(" ", "_").replace("\u2019", "'").replace("'", "_").replace("&", "_").lower()
    return re.sub(r"_+", "_", n)


def wiki_text(path):
    """Text of a cached page: .wiki/.md as is, .json (API parse) -> its wikitext."""
    raw = open(path, encoding="utf-8", errors="replace").read()
    if path.endswith(".json"):
        try:
            j = json.loads(raw)
            return j.get("parse", {}).get("wikitext", {}).get("*", "") or ""
        except ValueError:
            return ""
    return raw


def wiki_find(wiki, name, exts=(".wiki", ".md", ".json")):
    '''Path of page [name] in wiki-cache (first of [exts] found), or None. The cache mixes
    .md/.wiki, spaces/underscores, %28-style escapes and apostrophes (quest_spec_gen.Cache).'''
    if wiki not in _WIKI_INDEX:
        idx = {}
        # Root first, then transcripts/ and journals/ (Lunar Diplomacy's page is journals/"Lunar Diplomacy.wiki").
        for sub in ("", "transcripts", "journals"):
            d = os.path.join(wiki, sub) if wiki else ""
            for f in (sorted(os.listdir(d)) if d and os.path.isdir(d) else []):
                stem, ext = os.path.splitext(f)
                if ext in (".wiki", ".md", ".json"):
                    idx.setdefault((wiki_key(stem), ext), os.path.join(d, f))
                    idx.setdefault(("~" + squash_key(stem), ext), os.path.join(d, f))
        _WIKI_INDEX[wiki] = idx
    # C11: the cache spells punctuation every which way (Olaf_s/Olafs, Contact!/Contact,
    # "Fairytale_I_-_Growing_Pains"/"Fairytale_I_Growing_Pains"): fall back to an all-alnum key.
    keys = [wiki_key(name), wiki_key(name.replace("’", "").replace("'", ""))]
    for ext in exts:
        for k in keys:
            hit = _WIKI_INDEX[wiki].get((k, ext))
            if hit:
                return hit
    sq = squash_key(name)
    for ext in exts:
        hit = _WIKI_INDEX[wiki].get(("~" + sq, ext))
        if hit:
            return hit
    return None


def squash_key(name):
    """Page name with every non-alnum char dropped (lower-case, %xx decoded, & as "and" dropped)."""
    from urllib.parse import unquote
    return re.sub(r"[^a-z0-9]", "", unquote(name).lower())


def transcript_speakers(wiki, page):
    '''Lower-case speaker names in Transcript_<page> (.md or .wiki), or None when it isn't cached.'''
    p = wiki_find(wiki, "Transcript_" + page, (".md", ".wiki", ".json"))
    if not p:
        return None
    text = wiki_text(p)
    names = {m.strip().lower() for m in re.findall(r"'''([^':]+):'''", text)}
    for lst in re.findall(r"\{\{Transcript list\|([^}]*)\}\}", text):
        names |= {n.strip().lower() for n in lst.split("|") if n.strip()}
    return names


def npc_display_names(npc, families):
    """Candidate display names for an internal npc name: its cache name (dump.npc name=, e.g.
    grim_sylas = "sylas"), cache name families, then the name itself."""
    out = set(families.get(npc, set()))
    if cache_names("npc").get(npc):
        out.add(cache_names("npc")[npc])
    base = NPC_SUFFIXES.sub("", npc)
    out.add(base.replace("_", " ").lower())
    out.add(npc.replace("_", " ").lower())
    return {n for n in out if n}


def read_families(repo):
    fam = {}
    p = os.path.join(repo, FAMILIES)
    if not os.path.isfile(p):
        return fam
    for line in open(p, encoding="utf-8", errors="replace"):
        parts = line.rstrip("\n").split("\t")
        if len(parts) >= 3 and parts[0] == "name":
            for n in parts[2].split(","):
                fam.setdefault(n.strip(), set()).add(parts[1].strip().lower())
    return fam


def qh_data(repo):
    keys = set()
    p = os.path.join(repo, QH_STEPS)
    if os.path.isfile(p):
        for line in open(p, encoding="utf-8", errors="replace"):
            if line.startswith("#"):
                continue
            keys.add(line.split("\t", 1)[0])
    states = {}
    p = os.path.join(repo, QH_STATES)
    if os.path.isfile(p):
        for line in open(p, encoding="utf-8", errors="replace"):
            if line.startswith("#"):
                continue
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 2:
                vals = states.setdefault(parts[0], set())
                for v in re.findall(r"-?\d+", "\t".join(parts[1:])):
                    vals.add(int(v))
    return keys, states


def list_row(name):
    return "quest_" + re.sub(r"[^a-z0-9]", "", name.lower())


ROMAN = {"i": "1", "ii": "2", "iii": "3", "iv": "4", "v": "5", "vi": "6"}


def list_row_candidates(name):
    """quest_<name> and its roman-numeral-as-digit form ("Elemental Workshop I" -> ...workshop1)."""
    words = name.split()
    out = [list_row(name)]
    if words and words[-1].lower() in ROMAN:
        out.append(list_row(" ".join(words[:-1]) + " " + ROMAN[words[-1].lower()]))
    return out


def questdef_list_row(repo, name):
    """listRow = "x" of the QuestDef(name = "<name>") in the repo's quest Kotlin, or None."""
    out = subprocess.run(["git", "-C", repo, "grep", "-l", "-F", f'"{name}"', "--", QUESTS_KT + "/*.kt"],
                         capture_output=True, text=True).stdout.split()
    for f in out:
        src = open(os.path.join(repo, f), encoding="utf-8", errors="replace").read()
        for m in re.finditer(r"QuestDef\(", src):
            body = src[m.end():m.end() + 1200]
            if re.search(r'\bname\s*=\s*"' + re.escape(name) + '"', body):
                lr = re.search(r'\blistRow\s*=\s*"([^"]+)"', body)
                if lr:
                    return lr.group(1)
    return None


def def_name(q):
    """The QuestDef's name: [quest].def_name when the def differs from the Wiki page (RFD subquests,
    checker 12-09), else [quest].name."""
    return q.get("def_name") or q.get("name", "")


def resolve_row(repo, spec_path, q):
    """The quest's journal/list row (C10, checker 12-08)."""
    if q.get("list_row"):
        return q["list_row"]
    name = def_name(q)
    lr = questdef_list_row(repo, name) if name else None
    if lr:
        return lr
    for cand in list_row_candidates(name):
        if os.path.isfile(journal_path(repo, spec_path, cand)):
            return cand
    return list_row(name)


QUESTS_KT = "content/quests/src/main/kotlin/org/rsmod/content/quests"
BUILT_QUESTS_KT = QUESTS_KT + "/framework/QuestList.kt"


def anchor_pkg(repo, dpath):
    """Kotlin package dir of the quest's anchor: the .dialogue's resource dir mirrored under kotlin/."""
    rel = os.path.relpath(os.path.dirname(os.path.join(repo, dpath)), os.path.join(repo, RES))
    return os.path.join(repo, QUESTS_KT, rel)


def spec_anchor_pkg(repo, key):
    """The package dir of the Kotlin that loads spec <key> (`QuestSpecs.load("<key>")` or `SPEC = "<key>"`), or None."""
    pat = re.compile(r'(QuestSpecs\.load\(|SPEC\s*=\s*)"' + re.escape(key) + '"')
    for p in glob.glob(os.path.join(repo, QUESTS_KT, "**", "*.kt"), recursive=True):
        with open(p, encoding="utf-8", errors="replace") as fh:
            if pat.search(fh.read()):
                return os.path.dirname(p)
    return None


def pkg_source(pkg):
    return "".join(open(p, encoding="utf-8", errors="replace").read()
                   for p in glob.glob(os.path.join(pkg, "**", "*.kt"), recursive=True))


def built_quests(repo):
    """Constant names listed in BuiltQuests.all (QuestList.kt), or None when not found."""
    p = os.path.join(repo, BUILT_QUESTS_KT)
    if not os.path.isfile(p):
        return None
    src = open(p, encoding="utf-8").read()
    m = re.search(r"object BuiltQuests\s*\{.*?listOf\((.*?)\)", src, re.S)
    return set(re.findall(r"\b([A-Z][A-Z0-9_]+)\b", m.group(1))) if m else None


def slug(name):
    """QuestSpecRunner.slug: lower-case, non-alnum runs -> "_", trimmed."""
    return re.sub(r"[^a-z0-9]+", "_", name.lower()).strip("_")


def built_quest_names(repo):
    """{exact QuestDef name, slug(name)} of the quests in BuiltQuests.all: what QuestSpecRunner.questDef
    resolves [requirements].quests against ("no built quest 'x'" at boot otherwise). None when
    BuiltQuests isn't found. Spec-driven QuestDefs (name = spec.name) take the spec's [quest].name."""
    consts = built_quests(repo)
    if consts is None:
        return None
    names = set()
    for f in glob.glob(os.path.join(repo, QUESTS_KT, "**", "*.kt"), recursive=True):
        src = open(f, encoding="utf-8", errors="replace").read()
        for m in re.finditer(r"\bval\s+([A-Z][A-Z0-9_]+)\s*(?::\s*QuestDef)?\s*=", src):
            if m.group(1) not in consts:
                continue
            body = src[m.end():m.end() + 1500]
            nm = re.search(r"\bname\s*=\s*\"((?:[^\"\\]|\\.)*)\"", body)
            if nm:
                names.add(nm.group(1).replace("\\", ""))
                continue
            sk = re.search(r'QuestSpecs\.load\(\s*(?:"([^"]+)"|(\w+))', src)
            key = sk and (sk.group(1) or (re.search(r'const val ' + sk.group(2) + r'\s*=\s*"([^"]+)"', src) or [None, None])[1])
            sp = os.path.join(repo, SPEC_DIR, f"{key}.toml") if key else None
            if sp and os.path.isfile(sp):
                try:
                    qq = tomllib.load(open(sp, "rb")).get("quest", {})
                    names.update(n for n in (qq.get("name", ""), qq.get("def_name", "")) if n)
                except (OSError, tomllib.TOMLDecodeError):
                    pass
    names.discard("")
    return names | {slug(n) for n in names}


def sym_dups(syms_dir):
    """{kind: [names listed twice]} over .data/symbols (keep-both resolves duplicate lines)."""
    out = {}
    for f in glob.glob(os.path.join(syms_dir, "*.sym")):
        seen, dup = set(), set()
        for line in open(f, encoding="utf-8", errors="replace"):
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 2:
                (dup if parts[1] in seen else seen).add(parts[1])
        if dup:
            out[os.path.splitext(os.path.basename(f))[0]] = sorted(dup)
    return out


def spec_bindings(repo):
    """{('talk', npc) | ('interact', loc/npc, op/use): [spec keys]} over every spec (one op handler per id)."""
    out = {}
    for path in glob.glob(os.path.join(repo, SPEC_DIR, "*.toml")):
        k = os.path.splitext(os.path.basename(path))[0]
        try:
            data = tomllib.load(open(path, "rb"))
        except (OSError, tomllib.TOMLDecodeError):
            continue
        for t in data.get("talk", []) or []:
            for n in strs(t.get("npcs")):
                out.setdefault(("talk", n), []).append(k)
                if t.get("default") is True:
                    out.setdefault(("default", n), []).append(k)
        for it in data.get("interact", []) or []:
            for ik in interact_keys(it):
                out.setdefault(ik, []).append(k)
    return out


def interact_keys(it):
    """Binding keys of one [[interact]]: (interact, loc/npc, op|use:..), or for v4 item-on-item
    (interact, obj-pair, sorted pair) per use obj (either order is the same handler)."""
    if it.get("obj"):
        return [("interact", "obj", tuple(sorted((it["obj"], u)))) for u in strs(it.get("use"))]
    tgt = it.get("loc") or it.get("npc")
    how = it.get("op") or ("use:" + ",".join(strs(it.get("use"))))
    return [("interact", tgt, str(how).lower())]


def QG_transitions(data):
    """The grader's transition walk (quest_grade.transitions), imported lazily to avoid a cycle."""
    import sys
    here = os.path.dirname(os.path.abspath(__file__))
    if here not in sys.path:  # python -I leaves the script's directory off sys.path
        sys.path.insert(0, here)
    import quest_grade
    return quest_grade.transitions(data)


def owner_source(repo, owner):
    """Source of the .kt file declaring `class|object <owner>` (git grep), or None."""
    out = subprocess.run(["git", "-C", repo, "grep", "-l", "-E", r"(class|object)\s+" + re.escape(owner) + r"\b", "--", "*.kt"],
                         capture_output=True, text=True).stdout.split()
    if not out:
        return None
    return "".join(open(os.path.join(repo, f), encoding="utf-8", errors="replace").read() for f in out)


def hook_owned_ids(src):
    """Ids a quest's hooks Kotlin owns: names in a "HOOK-owned locs:" / "HOOK-owned npcs:" comment
    block, plus every loc/npc it registers with onOpLoc*/onOpNpc* (find("x") directly or through a
    `val f = find("x")` field). A spec [[interact]]/[[talk]] on one of them is a second handler."""
    owned = set()
    lines = src.splitlines()
    for i, line in enumerate(lines):
        m = re.search(r"HOOK-owned (?:locs|npcs|ids)\s*:(.*)$", line)
        if not m:
            continue
        # The header line, then continuation comment lines that hold only ids (", " separated).
        chunk = [m.group(1)]
        for nxt in lines[i + 1:]:
            body = re.sub(r"^\s*(//|\*)\s?", "", nxt).strip()
            if not re.fullmatch(r"[a-z][a-z0-9_]*(\s*,\s*[a-z][a-z0-9_]*)*\s*,?", body):
                break
            chunk.append(body)
        for c in chunk:
            owned |= set(re.findall(r"\b([a-z][a-z0-9_]*)\b", c.split("(")[0]))
    fields = dict(re.findall(r"\bval\s+(\w+)\s*(?::\s*[\w.<>?]+)?\s*=\s*find\(\s*\"([^\"]+)\"", src))
    # onOpLoc1(x) / onOpLocU(x, obj) / onOpNpc2(..) / onLocOpLabel(locTypes, x, "Open") / onNpcOpLabel(..)
    for m in re.finditer(r"\bon(?:Op(?:Loc|Npc)\w*|(?:Loc|Npc)OpLabel)\(\s*(?:\w+Types\s*,\s*)?(?:find\(\s*\"([^\"]+)\"|(?:\w+\.)?(\w+))", src):
        if m.group(1):
            owned.add(m.group(1))
        elif m.group(2) in fields:
            owned.add(fields[m.group(2)])
    return owned


def kotlin_npc_refs(repo, names, exclude_pkg):
    """{npc: [files]} for Kotlin outside [exclude_pkg] naming the npc in a string literal (git grep)."""
    if not names:
        return {}
    args = ["git", "-C", repo, "grep", "-n", "-F"]
    for n in names:
        args += ["-e", f'"{n}"']
    args += ["--", "content/*.kt", "content/**/*.kt"]
    try:
        out = subprocess.run(args, capture_output=True, text=True, encoding="utf-8", errors="replace").stdout
    except OSError:
        return {}
    ex = os.path.relpath(exclude_pkg, repo).replace("\\", "/") + "/" if exclude_pkg else None
    refs = {}
    for line in out.splitlines():
        f = line.split(":", 1)[0]
        if ex and f.startswith(ex):
            continue
        if "/integration/" in f or "/test/" in f:
            continue
        for n in names:
            if f'"{n}"' in line:
                refs.setdefault(n, set()).add(f)
    return {n: sorted(v) for n, v in refs.items()}


def speaker_names(data, repo):
    """npc -> lower-case transcript names the spec's [speakers] gives it, spread over each npc's multinpc family
    (a speaker mapped to a _vis child names its base and siblings too)."""
    out = {}
    for name, npc in (data.get("speakers") or {}).items():
        for m in family_of(str(npc), repo):
            out.setdefault(m, set()).add(str(name).strip().lower())
    return out


def family_of(npc, repo):
    """npc plus every multinpc relative (npc_multinpc_families.tsv 'multi' rows)."""
    fam = {npc}
    p = os.path.join(repo, FAMILIES)
    if os.path.isfile(p):
        for line in open(p, encoding="utf-8", errors="replace"):
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 3 and parts[0] == "multi":
                members = {x.strip() for x in parts[2].split(",")} | {parts[1].strip()}
                if npc in members:
                    fam |= members
    return fam


SPAWN_TOLERANCE = 2


def npc_spawns(repo):
    """{npc: [(x, z, level)]} from every [[spawn]] row of the content npcs.toml files (git ls-files)."""
    try:
        files = subprocess.run(["git", "-C", repo, "ls-files", "*npcs*.toml"], capture_output=True, text=True).stdout.split()
    except OSError:
        files = []
    out = {}
    for f in files:
        if "cache-enricher" in f:
            continue
        try:
            data = tomllib.load(open(os.path.join(repo, f), "rb"))
        except (OSError, tomllib.TOMLDecodeError):
            continue
        for row in data.get("spawn", []) or []:
            c = str(row.get("coords", "")).split("_")
            if row.get("npc") and len(c) == 5 and all(x.lstrip("-").isdigit() for x in c):
                lv, mx, mz, lx, lz = map(int, c)
                out.setdefault(row["npc"], []).append((mx * 64 + lx, mz * 64 + lz, lv))
    return out


_FIND_INDEX = {}


def find_index(repo):
    """{name: {files}} for every `find("name"` in content/**/*.kt: ONE git grep per repo, shared by
    every npc_handlers call (one grep per npc cost about 0.3 s each, 16 s of a one-spec lint). Same
    matches as the per-npc `git grep -l -F 'find("<npc>"'`. None when git cannot run. The index lives
    for one process (keyed by repo path): a caller that edits the repo's Kotlin mid-process must pop
    _FIND_INDEX[repo]."""
    if repo not in _FIND_INDEX:
        try:
            r = subprocess.run(["git", "-C", repo, "grep", "-o", "-E", r'find\("[^"]*"', "--", "content/**/*.kt"],
                               capture_output=True, text=True, encoding="utf-8", errors="replace")
        except OSError:
            _FIND_INDEX[repo] = None
            return None
        idx = {}
        for line in r.stdout.splitlines():
            path, sep, rest = line.partition(':find("')
            if sep:
                idx.setdefault(rest[:-1], set()).add(path)
        _FIND_INDEX[repo] = idx
    return _FIND_INDEX[repo]


def npc_handlers(repo, npc, exclude_pkg):
    """How Kotlin outside [exclude_pkg] binds Talk-to on [npc]: {"raw": [files], "default": [files],
    "shared": [files]}. Per package that declares the npc (`val x = find("npc"...)`, typed or not),
    its handlers are matched by the declared property name: onOpNpc1(...x) = a raw Talk-to handler
    (bypasses QuestTalk: the spec's block never runs, or the boot fails on two handlers);
    QuestTalk.default(...x...) = the npc's standard dialogue; QuestTalk.register / want = shared."""
    out = {"raw": [], "default": [], "shared": []}
    index = find_index(repo)
    if index is None:
        return out
    hits = sorted(index.get(npc, ()))
    ex = os.path.relpath(exclude_pkg, repo).replace("\\", "/") + "/" if exclude_pkg else None
    seen_pkgs = set()
    for f in hits:
        if (ex and f.startswith(ex)) or "/integration/" in f or "/test/" in f:
            continue
        src_f = open(os.path.join(repo, f), encoding="utf-8", errors="replace").read()
        props = set(re.findall(r"\bval\s+(\w+)\s*(?::\s*\w+)?\s*=\s*find\(\s*\"" + re.escape(npc) + r"\"", src_f))
        if not props:
            continue
        # The package root: the module's kotlin dir subtree that holds the refs file's package.
        pkg = os.path.dirname(os.path.dirname(f)) if os.path.basename(os.path.dirname(f)) in ("configs", "refs") else os.path.dirname(f)
        if pkg in seen_pkgs:
            continue
        seen_pkgs.add(pkg)
        files = glob.glob(os.path.join(repo, pkg, "**", "*.kt"), recursive=True)
        for kt in files:
            src = open(kt, encoding="utf-8", errors="replace").read()
            rel = os.path.relpath(kt, repo).replace("\\", "/")
            for prop in props:
                pr = r"[\w.]*\b" + re.escape(prop) + r"\b"
                if re.search(r"onOpNpc1\(\s*" + pr, src):
                    out["raw"].append(rel)
                if re.search(r"\bdefault\(\s*(?:[^()]|\([^()]*\))*?\b" + re.escape(prop) + r"\b", src, re.S):
                    out["default"].append(rel)
                if re.search(r"\b(register|want|wants)\(\s*(?:[^()]|\([^()]*\))*?\b" + re.escape(prop) + r"\b", src, re.S):
                    out["shared"].append(rel)
    return {k: sorted(set(v)) for k, v in out.items()}


def registered_hooks(src, kinds=("action", "predicate")):
    """Hook names a package registers with QuestSpecHooks: `hooks.action("x")`, `action("x")`
    inside `QuestSpecHooks().apply { }`, or `action(HAM_BUSH)` with `const val HAM_BUSH = "x"`.
    kinds=("leave",): the [quest].leave_hooks ones, `leave("x")`, which are no action or predicate."""
    consts = dict(re.findall(r"\bconst\s+val\s+(\w+)\s*(?::\s*String)?\s*=\s*\"([^\"]+)\"", src))
    names = set()
    call = "(?:" + "|".join(kinds) + ")"
    for arg in re.findall(r"(?:^|[^\w])" + call + r"\(\s*([\"\w.]+)", src, re.M):
        if arg.startswith('"'):
            names.add(arg.strip('"'))
        else:
            c = arg.split(".")[-1]
            if c in consts:
                names.add(consts[c])
    for arg in re.findall(r"(?:^|[^\w])" + call + r"\(\s*\"([^\"]+)\"", src, re.M):
        names.add(arg)
    return names


def leave_hook_findings(hooks, leave_hooks, regs, leaves, others=()):
    """[quest].leave_hooks against the package's registrations, as (severity, rule, msg): a leave hook needs a
    `leave("x")` (an action or predicate of the name doesn't count); every other hook an action or predicate;
    a `leave("x")` that neither the spec's leave_hooks nor [others] (another spec of the package) names is red,
    as the loader's bind refuses it."""
    out = []
    for h in sorted(hooks):
        if h in leave_hooks:
            if h not in leaves:
                out.append(("error", "hook_unregistered", f"leave hook '{h}' is not registered (hooks.leave(\"{h}\"))"))
        elif h not in regs:
            out.append(("error", "hook_unregistered", f"hook '{h}' is not registered (hooks.action/predicate(\"{h}\"))"))
    for h in sorted(set(leaves) - set(leave_hooks) - set(others)):
        out.append(("error", "leave_hooks", f"leave(\"{h}\") is registered but [quest].leave_hooks doesn't name it"))
    return out


def package_leave_hooks(repo, pkg):
    """Every [quest].leave_hooks name of the specs whose anchor is package [pkg] (a package may bind more than one)."""
    names = set()
    for p in sorted(glob.glob(os.path.join(repo, SPEC_DIR, "*.toml"))):
        try:
            with open(p, "rb") as fh:
                q = tomllib.load(fh).get("quest", {}) or {}
        except (OSError, tomllib.TOMLDecodeError):
            continue
        lh = q.get("leave_hooks")
        if not isinstance(lh, dict) or not lh:
            continue
        di = dialogue_index(repo, q["dialogue"]) if q.get("dialogue") else None
        other = anchor_pkg(repo, di[0]) if di else spec_anchor_pkg(repo, q.get("key", ""))
        if other and os.path.normcase(os.path.abspath(other)) == os.path.normcase(os.path.abspath(pkg)):
            names |= set(lh)
    return names


def leave_hook_run_as_hook(leave_hooks, hooks_used):
    """The leave hooks a rule, option or condition also runs as `hook:<name>` (the loader refuses them at bind)."""
    return set(leave_hooks) & set(hooks_used)


def leave_hook_shape(q):
    """[quest].leave_hooks' own refusals (the loader's): (msg, where) for an empty or non-table value, a name not in
    [quest].hooks, an empty list, and a condition that isn't a stage (state=.., state in a..b)."""
    if "leave_hooks" not in q:
        return []
    lh = q.get("leave_hooks")
    if not isinstance(lh, dict):
        return [("must be a table: hook name = [stage conditions]", "quest.leave_hooks")]
    if not lh:
        return [("is empty: leave the key out", "quest.leave_hooks")]
    hooks = set(strs(q.get("hooks")))
    out = []
    for name, conds in lh.items():
        w = f"quest.leave_hooks.{name}"
        if name not in hooks:
            out.append(("no such hook in [quest] hooks", w))
        if not strs(conds):
            out.append(("an empty list (it needs the stages it runs in)", w))
        for c in strs(conds):
            if re.split(r"[=<> ]", str(c), maxsplit=1)[0] != "state":
                out.append((f"'{c}' is not a stage condition (state=.., state in a..b)", w))
    return out


def journal_path(repo, spec_path, row):
    """The quest's .journal: beside the spec first (the generator writes the pinned one there),
    else the repo's framework/journals copy."""
    side = os.path.join(os.path.dirname(os.path.abspath(spec_path)), row + ".journal")
    return side if os.path.isfile(side) else os.path.join(repo, JOURNALS, row + ".journal")


def lint_spec(path, repo, wiki, ctx):
    key = os.path.splitext(os.path.basename(path))[0]
    L = Lint(key)
    try:
        with open(path, "rb") as f:
            data = tomllib.load(f)
    except (OSError, tomllib.TOMLDecodeError) as e:
        L.err("toml", "file", f"cannot parse: {e}")
        return L.result()
    built, syms, fam = ctx["built"], ctx["syms"], ctx["families"]
    vmin, vmax = ctx["versions"]

    def sym(kind, name, where):
        kinds = kind if isinstance(kind, tuple) else (kind,)
        if not name or any(name in syms.get(k, ()) for k in kinds):
            return
        other = [k for k in SYM_KINDS if k not in kinds and name in syms.get(k, ())]
        want = "/".join(kinds)
        if other:
            L.err("sym_kind", where, f"'{name}' is {'an' if other[0][0] in 'aeiou' else 'a'} {other[0]}, not {want} (.data/symbols)")
        else:
            L.err("sym_missing", where, f"'{name}' is not in .data/symbols/{want}.sym")

    # Loader rules (QuestSpecs.parse).
    v = data.get("schema_version")
    if not isinstance(v, int) or not (vmin <= v <= vmax):
        L.err("schema_version", "schema_version", f"schema_version is {v!r}; the loader reads {vmin}..{vmax} (QUEST_SCHEMA.md)")
    for table in data:
        if table not in built["BUILT_TABLES"]:
            L.err("built_table", f"[{table}]", f"[{table}] is not built yet (QUEST_SCHEMA.md 'Built so far')")
    for table, keys in ctx["keys"].items():
        rows = data.get(table)
        rows = rows if isinstance(rows, list) else ([rows] if rows is not None else [])
        for row in rows:
            for k in (row if isinstance(row, dict) else {}):
                if k not in keys:
                    L.err("built_key", f"[{table}].{k}", f"[{table}] key '{k}' is not built yet")
    q = data.get("quest", {}) or {}
    for k, t in (("key", str), ("name", str), ("wiki_page", str), ("complete", int), ("quest_points", int), ("scroll_obj", str), ("dialogue", str)):
        if not isinstance(q.get(k), t):
            L.err("required_key", f"[quest].{k}", f"missing {t.__name__} '{k}'")
    if "def_name" in q and not (isinstance(q["def_name"], str) and q["def_name"].strip()):
        L.err("required_key", "[quest].def_name", "def_name must be a non-empty string (the QuestDef's name)")
    if q.get("key") and q.get("key") != key:
        L.err("key_filename", "[quest].key", f"key '{q.get('key')}' does not match the file name '{key}.toml'")
    if ("varp" in q) == ("varbit" in q):
        L.err("progress_var", "[quest]", "needs exactly one of varp / varbit")
    items = {k: strs(v) for k, v in (data.get("items", {}) or {}).items()}
    hooks = set(strs(q.get("hooks")))
    spawn_keys = [s.get("key") for s in data.get("spawns", []) or [] if isinstance(s, dict)]
    spawn_npcs = {s.get("npc") for s in data.get("spawns", []) or [] if isinstance(s, dict)}
    follower_keys = [s.get("key") for s in data.get("followers", []) or [] if isinstance(s, dict)]
    hand_in_keys = [h.get("key") for h in data.get("hand_ins", []) or [] if isinstance(h, dict)]
    sections_used, set_states, hooks_used = [], [], set()
    OPS = r"(>=|<=|=|<|>)-?\d+"

    def predicate(p, where):
        name, bare = pred_name(p)
        if name not in built["BUILT_PREDICATES"]:
            L.err("built_predicate", where, f"predicate '{p}' is not built yet")
            return
        arg = bare.split(":", 1)[1] if ":" in bare else ""
        if name in ("handed", "can_hand_in") and arg.split(":")[0] not in hand_in_keys:
            L.err("hand_in_key", where, f"'{p}' names no [[hand_ins]] key")
        if name in ("carries_all", "carries_any", "carries_none") and arg not in items:
            L.err("item_set", where, f"'{p}' names no [items] set")
        elif name == "carries" and arg:
            sym("obj", arg.split(":")[0], where)
        elif name in ("flag", "not_flag"):
            sym("varbit", arg, where)
        elif name in ("skill", "base", "var"):
            m = re.fullmatch(r"([a-z0-9_]+)" + OPS, arg)
            if not m:
                L.err("expr_shape", where, f"'{p}' needs <name><op><n>")
            else:
                sym("stat" if name != "var" else ("varp", "varbit"), m.group(1), where)
        elif name == "follower" and arg not in follower_keys:
            L.err("follower_key", where, f"'{p}' names no [[followers]] key")
        elif name == "hook":
            hooks_used.add(arg)
            if arg not in hooks:
                L.err("hook_declared", where, f"'{p}' is not in [quest] hooks")

    def action(a, where):
        name = a.split(":", 1)[0]
        arg = a.split(":", 1)[1] if ":" in a else ""
        if name not in built["BUILT_ACTIONS"]:
            L.err("built_action", where, f"action '{a}' is not built yet")
            return
        if name == "take_all" and arg not in items:
            L.err("item_set", where, f"'{a}' names no [items] set")
        elif name in ("take", "give") and arg:
            sym("obj", arg.split(":")[0], where)
        elif name == "section":
            sections_used.append((arg, where))
        elif name == "hand_in" and arg not in hand_in_keys:
            L.err("hand_in_key", where, f"'{a}' names no [[hand_ins]] key")
        elif name == "set_state":
            try:
                set_states.append((int(arg), where))
            except ValueError:
                L.err("expr_shape", where, f"'{a}': set_state needs an int")
        elif name in ("set_flag", "clear_flag"):
            sym("varbit", arg, where)
        elif name == "set_var":
            m = re.fullmatch(r"([a-z0-9_]+)=-?\d+", arg)
            if not m:
                L.err("expr_shape", where, f"'{a}' needs set_var:<var>=<n>")
            else:
                sym(("varp", "varbit"), m.group(1), where)
        elif name in ("spawn", "despawn") and arg not in spawn_keys:
            L.err("spawn_key", where, f"'{a}' names no [[spawns]] key")
        elif name in ("follow", "unfollow") and arg not in follower_keys:
            L.err("follower_key", where, f"'{a}' names no [[followers]] key")
        elif name == "tele" and not re.fullmatch(r"\s*\d+\s*,\s*\d+\s*,\s*\d+\s*", arg):
            L.err("expr_shape", where, f"'{a}' needs tele:x,z,level")
        elif name == "xp":
            parts = arg.split(":")
            if len(parts) != 2 or not re.fullmatch(r"\d+(\.\d+)?", parts[1]):
                L.err("expr_shape", where, f"'{a}' needs xp:<stat>:<amount>")
            else:
                sym("stat", parts[0], where)
        elif name == "diary" and ctx["diary"] and arg not in ctx["diary"]:
            L.err("diary_task", where, f"'{a}' names no DiaryTask (api/diaries AchievementDiaries.kt)")
        elif name == "hook":
            hooks_used.add(arg)
            if arg not in hooks:
                L.err("hook_declared", where, f"'{a}' is not in [quest] hooks")

    any_start = []

    def rules(rs, where0, section_optional):
        all_authored = bool(rs)
        for r, rule in enumerate(rs or []):
            where = f"{where0}.rules[{r}]"
            for p in strs(rule.get("when")):
                predicate(p, where + ".when")
            for a in strs(rule.get("then")):
                action(a, where + ".then")
            for a_i, aft in enumerate(rule.get("after", []) or []):
                for p in strs(aft.get("if")):
                    predicate(p, f"{where}.after[{a_i}].if")
                for a in strs(aft.get("do")):
                    action(a, f"{where}.after[{a_i}].do")
            has_section, auth = "section" in rule, rule.get("authored")
            if has_section and auth is not None:
                L.err("rule_shape", where, "section and authored both set")
            runs_hand_in = any(str(a).startswith("hand_in:") for a in strs(rule.get("then")))
            # A talk rule whose whole conversation is Kotlin (a quiz, a hand-over the transcript has no section
            # for): `then` is hook: actions only, each hook named for this quest in kotlin_talk_allow.tsv (opt-in,
            # with the reason), in [quest] hooks and registered in the quest's package (hook_declared,
            # hook_unregistered). It counts as a real talk for no_silent_talk: the npc must speak in a transcript.
            then = strs(rule.get("then"))
            hook_only = (not section_optional and not has_section and auth is None and bool(then)
                         and all(str(a).startswith("hook:") for a in then))
            if hook_only:
                allowed = (ctx.get("kotlin_talk") or {}).get(key, set())
                for a in then:
                    if str(a)[5:] not in allowed:
                        L.err("rule_shape", where, f"'{a}' owns the talk: needs a {KOTLIN_TALK} row ({key}, hook, reason)")
            if not section_optional and not has_section and auth is None and not runs_hand_in and not hook_only:
                L.err("rule_shape", where, "needs section or authored")
            if has_section or hook_only:
                all_authored = False
            if has_section:
                sections_used.append((rule["section"], where + ".section"))
            if isinstance(auth, dict) and auth.get("mood") not in built["BUILT_MOODS"]:
                L.err("built_mood", where + ".authored", f"mood '{auth.get('mood')}' is not built yet")
            if rule.get("start"):
                any_start.append(where)
        return all_authored

    def cond_opts(t, where):
        for _text, p in (t.get("conditions", {}) or {}).items():
            predicate(str(p), f"{where}.conditions")
        for _label, acts in (t.get("options", {}) or {}).items():
            for a in strs(acts):
                action(a, f"{where}.options")
        for _label, p in (t.get("visible", {}) or {}).items():
            predicate(str(p), f"{where}.visible")

    for i, j in enumerate(data.get("journal", []) or []):
        for p in strs(j.get("when")):
            predicate(p, f"journal[{i}].when")
        if not isinstance(j.get("step"), int):
            L.err("required_key", f"journal[{i}].step", "missing int 'step'")
    talk_npcs, dialogue_users = [], []
    for t, talk in enumerate(data.get("talk", []) or []):
        npcs = strs(talk.get("npcs"))
        if not npcs:
            L.err("rule_shape", f"talk[{t}]", "no npcs")
        for n in npcs:
            sym("npc", n, f"talk[{t}].npcs")
        for u in strs(talk.get("use_items")):
            if u not in items:
                sym("obj", u, f"talk[{t}].use_items")
        all_authored = rules(talk.get("rules"), f"talk[{t}]", False)
        cond_opts(talk, f"talk[{t}]")
        # [[talk]] wants (opt-in): when the quest wants the player in a shared npc's menu; all must hold. Absent: any rule.
        if "wants" in talk:
            wants = talk.get("wants")
            if not isinstance(wants, list) or not wants or not all(isinstance(w, str) and w.strip() for w in wants):
                L.err("rule_shape", f"talk[{t}].wants", "wants must be a non-empty list of predicates")
            else:
                for w in wants:
                    predicate(w, f"talk[{t}].wants")
        talk_npcs.append((t, npcs, all_authored))
        dialogue_users.append((f"talk[{t}]", talk))
    for i, it in enumerate(data.get("interact", []) or []):
        where = f"interact[{i}]"
        if sum(k in it for k in ("loc", "npc", "obj")) != 1:
            L.err("rule_shape", where, "needs exactly one of loc / npc / obj")
        if "obj" in it:
            if "op" in it or not strs(it.get("use")):
                L.err("rule_shape", where, "obj takes use, not op")
        elif ("op" in it) == bool(strs(it.get("use"))):
            L.err("rule_shape", where, "needs exactly one of op / use")
        if "npc" in it and str(it.get("op", "")).lower() == "talk-to":
            L.err("rule_shape", where, "Talk-to belongs in [[talk]]")
        if "loc" in it:
            sym("loc", it["loc"], where + ".loc")
        if "npc" in it:
            sym("npc", it["npc"], where + ".npc")
        if "obj" in it and it["obj"] not in items:
            sym("obj", it["obj"], where + ".obj")
        for u in strs(it.get("use")):
            if u not in items:
                sym("obj", u, where + ".use")
        rules(it.get("rules"), where, True)
        if "npc" not in it and any("authored" in r for r in it.get("rules", []) or []):
            L.err("rule_shape", where, "authored lines need an npc")
        cond_opts(it, where)
        dialogue_users.append((where, it))
    for i, s in enumerate(data.get("spawns", []) or []):
        sym("npc", s.get("npc"), f"spawns[{i}].npc")
        at = s.get("at")
        if not (isinstance(at, list) and len(at) == 3 and all(isinstance(n, int) for n in at)):
            L.err("expr_shape", f"spawns[{i}].at", "at needs [x, z, level]")
    for i, fl in enumerate(data.get("followers", []) or []):
        sym("npc", fl.get("npc"), f"followers[{i}].npc")
        for p in strs(fl.get("when")):
            predicate(p, f"followers[{i}].when")
    for i, d in enumerate(data.get("drops", []) or []):
        sym("npc", d.get("npc"), f"drops[{i}].npc")
        sym("obj", d.get("obj"), f"drops[{i}].obj")
        for p in strs(d.get("when")):
            predicate(p, f"drops[{i}].when")
    # [quest.hook_states]: the states each named hook can set (grader progression check).
    hs = (data.get("quest", {}) or {}).get("hook_states", {}) or {}
    if not isinstance(hs, dict):
        L.err("rule_shape", "quest.hook_states", "must be a table: hook name = [states]")
        hs = {}
    used_hooks = set()
    for _g, acts in QG_transitions(data):
        used_hooks |= {a[5:] for a in acts if a.startswith("hook:")}
    comp = (data.get("quest", {}) or {}).get("complete")
    def progress_value(x):
        return x == "complete" or (x.isdigit() and not (isinstance(comp, int) and int(x) > comp))

    for name, vals in hs.items():
        kotlin = str(name).startswith("kotlin:")
        if not kotlin and name not in used_hooks:
            L.err("hook_states", f"quest.hook_states.{name}", f"no hook:{name} action anywhere in the spec")
        for v in strs(vals):
            v = str(v).strip()
            m = re.match(r"^(\w+)\s*->\s*(\w+)$", v)
            if kotlin and m:
                if not (progress_value(m.group(1)) and progress_value(m.group(2))):
                    L.err("hook_states", f"quest.hook_states.{name}", f"'{v}' needs progress values 0..complete")
                continue
            if not progress_value(v):
                L.err("hook_states", f"quest.hook_states.{name}", f"'{v}' is not a progress value 0..complete")
    for i, h in enumerate(data.get("hand_ins", []) or []):
        w = f"hand_ins[{i}]"
        if not h.get("key"):
            L.err("rule_shape", w, "needs a key")
        its = h.get("items", []) or []
        if not its:
            L.err("rule_shape", w + ".items", "needs at least one item")
        for j, it in enumerate(its):
            sym("obj", it.get("obj"), f"{w}.items[{j}].obj")
            mark = str(it.get("mark", ""))
            if not mark:
                L.err("rule_shape", f"{w}.items[{j}]", "needs a mark (varbit/varp or <var>:<bit>)")
            else:
                sym(("varbit", "varp"), re.split(r"[:=]", mark)[0], f"{w}.items[{j}].mark")
            if it.get("section"):
                sections_used.append((it["section"], f"{w}.items[{j}].section"))
        for k in ("last", "another"):
            if h.get(k):
                sections_used.append((h[k], f"{w}.{k}"))
        for a in strs(h.get("then")):
            action(a, f"{w}.then")
    # v5 (extension 3, 12-09) [specplayer] pins: reason required, value an int, never the quest's own state.
    pins = (data.get("specplayer") or {}).get("pins") or {}
    own = {q.get("varp"), q.get("varbit")} - {None}
    for var, pin in pins.items():
        w = f"[specplayer].pins.{var}"
        if not isinstance(pin, dict) or not str(pin.get("reason") or "").strip():
            L.err("pin", w, f"pin '{var}' needs a non-empty reason")
        if not isinstance(pin, dict) or not isinstance(pin.get("value"), int):
            L.err("pin", w, f"pin '{var}' needs value = <n>")
        if var in own:
            L.err("pin", w, f"pin '{var}' is the quest's own state: never pinnable")
        else:
            sym(("varbit", "varp"), var, w)

    # [speakers] (v5 extension 12-22): dialogue speaker name -> npc sym (QuestSpecRunner.bind also refuses a name
    # that says no line in the quest's .dialogue).
    for name, npc in (data.get("speakers") or {}).items():
        sym("npc", str(npc), f"[speakers].{name}")

    # v5 (extension 12-09) [item_sources]: obj -> "shop:<npc>" | "drop:<npc>@x,z,l" | "spawn:x,z,l" | "locker:<loc>[/<op>]@x,z,l"
    # (SpecPlayer walks it; same grammar as QuestSpec.ItemSource.parse).
    for obj, src in (data.get("item_sources", {}) or {}).items():
        w = f"item_sources.{obj}"
        sym("obj", obj, w)
        m = re.match(r"^(shop|drop|spawn|locker|supply|make):([^@/]*)(?:/([^@]+))?(?:@(-?\d+),(-?\d+),(\d+))?$", str(src).strip())
        if not m:
            L.err("item_source", w, f"bad source '{src}' (shop:<npc> | drop:<npc>@x,z,l | spawn:x,z,l | locker:<loc>[/<op>]@x,z,l | make:<used>><target>)")
            continue
        kind, target, op, at = m.group(1), m.group(2), m.group(3), m.group(4)
        if kind == "shop" and (not target or op):
            L.err("item_source", w, f"'{src}' needs shop:<npc>[@x,z,level]")
        elif kind == "drop" and (not target or not at or op):
            L.err("item_source", w, f"'{src}' needs drop:<npc>@x,z,level")
        elif kind == "spawn" and (not re.match(r"^-?\d+,-?\d+,\d+$", target) or op):
            L.err("item_source", w, f"'{src}' needs spawn:x,z,level")
        elif kind == "supply" and (target or at or op):
            L.err("item_source", w, f"'{src}' is plain supply: (a Wiki Quest details item)")
        elif kind == "locker" and (not target or not at):
            L.err("item_source", w, f"'{src}' needs locker:<loc>[/<op>]@x,z,level")
        elif kind == "make":
            mk = re.match(r"^(\w+)>(\w+)$", target)
            if not mk or at or op:
                L.err("item_source", w, f"'{src}' needs make:<used>><target> (two obj names)")
            else:
                used, tgt = mk.group(1), mk.group(2)
                inter = [i for i in data.get("interact", []) or [] if isinstance(i, dict)]
                gives = lambda i: f"give:{obj}" in json.dumps(i.get("rules", []))
                # v5 ext 5: <used> may be a loc: an [[interact]] loc=<used> use=[<target>] giving <obj>,
                # placed by [test].loc_at (SpecPlayer walks there to use it).
                on_loc = [i for i in inter if i.get("loc") == used and tgt in strs(i.get("use", []))]
                if on_loc:
                    sym("loc", used, w)
                    sym("obj", tgt, w)
                    if not any(gives(i) for i in on_loc):
                        L.err("item_source", w, f"'{src}': [[interact]] loc={used} use={tgt} does not give {obj}")
                    if used not in ((data.get("test", {}) or {}).get("loc_at", {}) or {}):
                        L.err("item_source", w, f"'{src}': loc {used} needs a [test].loc_at tile")
                else:
                    sym("obj", used, w)
                    sym("obj", tgt, w)
                    # v5 ext 4: the spec must say what the use does: an [[interact]] obj=<used> use=[<target>]
                    # (either way round) whose rule gives <obj>.
                    ok = any({i.get("obj")} | set(strs(i.get("use", []))) >= {used, tgt} and gives(i) for i in inter)
                    if not ok:
                        L.err("item_source", w, f"'{src}': no [[interact]] obj/use of {used} and {tgt} gives {obj}")
        if kind in ("shop", "drop") and target:
            sym("npc", target, w)
        elif kind == "locker" and target:
            sym("loc", target, w)
    for i, e in enumerate(data.get("external", []) or []):
        w = f"external[{i}]"
        if ("loc" in e) == ("npc" in e):
            L.err("rule_shape", w, "needs exactly one of loc / npc")
        kind = "loc" if "loc" in e else "npc"
        sym(kind, e.get(kind), f"{w}.{kind}")
        owner = e.get("owner")
        if not owner:
            L.err("rule_shape", w, "needs an owner (the Kotlin class that binds it)")
        elif ctx.get("kotlin_refs", True):
            src = owner_source(repo, owner)
            if src is None:
                L.err("external_owner", f"{w}.owner", f"no Kotlin class '{owner}' in the repo")
            elif e.get(kind) not in hook_owned_ids(src):
                L.err("external_owner", f"{w}.owner", f"'{owner}' registers no onOp{kind.title()}/HOOK-owned entry for '{e.get(kind)}'")
        if any((it.get("loc") or it.get("npc")) == e.get(kind) for it in data.get("interact", []) or []):
            L.err("op_handler_dup", w, f"'{e.get(kind)}' is external (bound by {owner}) and also in [[interact]]")
    for label, ks in (("spawns", spawn_keys), ("followers", follower_keys), ("hand_ins", hand_in_keys)):
        dups = sorted({k for k in ks if ks.count(k) > 1 and k})
        if dups:
            L.err("duplicate_key", f"[[{label}]]", f"duplicate keys {dups}")

    # Requirements (built in v2: checked only on start = true rules).
    req = data.get("requirements", {}) or {}
    req_set = bool(strs(req.get("quests")) or req.get("skills") or req.get("qp"))
    # Landmine (12-08, ASH): a required quest must be in BuiltQuests, or the boot fails with
    # "no built quest 'x'" (Death to the Dorgeshuun was listed but not built).
    built_names = ctx.get("built_names") if "built_names" in ctx else built_quest_names(repo)
    if built_names is not None:
        for qn in strs(req.get("quests")):
            if qn not in built_names and slug(qn) not in built_names:
                L.err("requirements_built", "[requirements].quests",
                      f"'{qn}' is not a built quest (BuiltQuests.all): boot fails with \"no built quest\"; build it first or drop the requirement")
    for i, s in enumerate(req.get("skills", []) or []):
        if isinstance(s, dict):
            sym("stat", s.get("stat"), f"[requirements].skills[{i}]")
            if not isinstance(s.get("level"), int):
                L.err("required_key", f"[requirements].skills[{i}]", "missing int 'level'")
    if req.get("refuse") and not any_start:
        L.err("requirements_start", "[requirements].refuse", "refuse is set but no rule has start = true")
    if req_set and not any_start:
        L.err("requirements_start", "[requirements]", "set but no rule has start = true (they would never be checked)")
    for w in any_start:
        if not req_set:
            L.err("requirements_start", w, "start = true but [requirements] is empty")

    # Cache names.
    if "varp" in q:
        sym("varp", q.get("varp"), "[quest].varp")
    if "varbit" in q:
        sym("varbit", q.get("varbit"), "[quest].varbit")
    sym("obj", q.get("scroll_obj"), "[quest].scroll_obj")
    for s, objs in items.items():
        for o in objs:
            sym("obj", o, f"[items].{s}")
    rw = data.get("rewards", {}) or {}
    if not strs(rw.get("lines")):
        L.warn("rewards", "[rewards].lines", "no reward lines (the scroll will be empty)")
    for i, x in enumerate(rw.get("xp", []) or []):
        sym("stat", x.get("stat"), f"[rewards].xp[{i}]")
    for i, it in enumerate(rw.get("items", []) or []):
        sym("obj", it.get("obj"), f"[rewards].items[{i}]")
    test = data.get("test", {}) or {}
    if not isinstance(test.get("start"), list) or len(test.get("start", [])) != 3:
        L.warn("test_start", "[test].start", "no [test].start = [x,z,level]; the generated playthrough needs one")
    for n in (test.get("npc_at", {}) or {}):
        sym("npc", n, "[test].npc_at")
    # v5 ext 4: [test].loc_at = { <loc> = [x, z, level] } (SpecPlayer walks to it for that loc's interact).
    for n, at in (test.get("loc_at", {}) or {}).items():
        sym("loc", n, "[test].loc_at")
        if not (isinstance(at, list) and len(at) == 3 and all(isinstance(v, int) for v in at)):
            L.err("expr_shape", f"[test].loc_at.{n}", "needs [x, z, level]")

    # worldNpc snaps to the real spawn (DttD goblin reds): [test].npc_at must be a real npcs.toml
    # spawn tile of the npc (or a multinpc relative), not a made-up one 12 tiles off.
    spawns = ctx.get("spawns")
    if spawns is not None:
        for n, at in (test.get("npc_at", {}) or {}).items():
            if not (isinstance(at, list) and len(at) == 3):
                L.err("expr_shape", f"[test].npc_at.{n}", "needs [x, z, level]")
                continue
            tiles = [t for m in family_of(n, repo) for t in spawns.get(m, [])]
            if not tiles:
                if n not in spawn_npcs:
                    L.warn("npc_at_spawn", f"[test].npc_at.{n}", f"'{n}' has no static spawn in any npcs.toml (spawned by the quest? use [[spawns]])")
                continue
            same = [t for t in tiles if t[2] == at[2]] or tiles
            best = min(same, key=lambda t: max(abs(t[0] - at[0]), abs(t[1] - at[1])) + (0 if t[2] == at[2] else 99))
            d = max(abs(best[0] - at[0]), abs(best[1] - at[1]))
            if best[2] != at[2] or d > SPAWN_TOLERANCE:
                L.err("npc_at_spawn", f"[test].npc_at.{n}", f"{at} is not a real spawn of '{n}'; nearest is {list(best)} ({d} tiles)")

    # Client-shared vars (#27 Esc/keybinds wipe): the quest var and every flag/var the spec writes.
    shared = ctx.get("client_shared") or set()
    if shared:
        targets = [(q.get("varp"), "[quest].varp"), (q.get("varbit"), "[quest].varbit")]
        blob = json.dumps(data)
        targets += [(m, "expr") for m in re.findall(r'"(?:set_flag|clear_flag):([a-z0-9_]+)"', blob)]
        targets += [(m, "expr") for m in re.findall(r'"set_var:([a-z0-9_]+)=', blob)]
        for name, where in targets:
            if name and name in shared:
                L.err("client_shared_var", where, f"'{name}' is (in) a client-shared varp ({CLIENT_SHARED}): the client's settings/keybind scripts overwrite it")

    # Dialogue file.
    dname = q.get("dialogue")
    di = dialogue_index(repo, dname) if dname else None
    if dname and di is None:
        L.err("dialogue_file", "[quest].dialogue", f"no {dname}.dialogue under {RES}")
    if di:
        dpath, sections, conds, options, _ = di
        for title, where in sections_used:
            if title.strip() not in sections:
                L.err("dialogue_section", where, f"section '{title}' is not in {dpath}")
        for where, t in dialogue_users:
            for text in (t.get("conditions", {}) or {}):
                if text.strip() not in conds:
                    L.err("dialogue_cond", f"{where}.conditions", f"cond '{text}' is not in {dpath}")
            for tbl in ("options", "visible"):
                for label in (t.get(tbl, {}) or {}):
                    if label.strip() not in options:
                        L.err("dialogue_option", f"{where}.{tbl}", f"option '{label}' is not in {dpath}")
    # Hooks: every [quest].hooks name is registered by Kotlin in the anchor's package (from the .dialogue's
    # resource dir, else the package whose Kotlin loads this spec); no anchor found is an error too.
    if hooks:
        pkg = anchor_pkg(repo, di[0]) if di else spec_anchor_pkg(repo, key)
        if pkg is None:
            L.err("hook_unregistered", "[quest].hooks", f"no anchor loads spec '{key}': its hooks can't be registered")
        else:
            src = pkg_source(pkg)
            lh = q.get("leave_hooks") if isinstance(q.get("leave_hooks"), dict) else {}
            leaves = registered_hooks(src, ("leave",))
            # A leave() the package registers for another spec it binds is that spec's, not unnamed here.
            others = package_leave_hooks(repo, pkg) if leaves - set(lh) else set()
            for sev, rule, msg in leave_hook_findings(hooks, lh, registered_hooks(src), leaves, others):
                (L.err if sev == "error" else L.warn)(rule, "[quest].hooks", f"{msg} in {os.path.relpath(pkg, repo)}")
    for msg, where in leave_hook_shape(q):
        L.err("leave_hooks", where, msg)
    if isinstance(q.get("leave_hooks"), dict):
        for h in sorted(leave_hook_run_as_hook(q["leave_hooks"], hooks_used)):
            L.err("leave_hooks", f"quest.leave_hooks.{h}", f"run as hook:{h}: a leave hook only runs on leaving")
        hooks_used |= set(q["leave_hooks"]) & hooks  # run on a logout, a login or a death, never as hook:
    for h in sorted(hooks - hooks_used):
        L.warn("hook_unused", "[quest].hooks", f"hook '{h}' is declared but no hook: expression uses it")

    # Quest Helper + state values.
    complete = q.get("complete") if isinstance(q.get("complete"), int) else None
    qh = q.get("qh")
    qh_keys, qh_states = ctx["qh"]
    if qh:
        if qh_keys and qh not in qh_keys:
            L.err("qh_key", "[quest].qh", f"Quest Helper key '{qh}' is not in {QH_STEPS}")
        vals = qh_states.get(qh)
        if vals and complete is not None and complete not in vals and complete < max(vals):
            L.warn("qh_complete", "[quest].complete", f"complete={complete} is not a Quest Helper stage value ({sorted(vals)[:12]})")
    else:
        L.warn("qh_key", "[quest].qh", "no Quest Helper key; QH stage checks skipped")
    for val, where in set_states:
        if complete is not None and not (0 <= val < complete):
            L.err("state_range", where, f"set_state:{val} is outside 0..{complete - 1} (use 'complete' to finish)")
    blocks = (data.get("talk", []) or []) + (data.get("interact", []) or [])
    acts = [a for t in blocks for r in t.get("rules", []) or []
            for a in strs(r.get("then")) + [x for aft in r.get("after", []) or [] for x in strs(aft.get("do"))]]
    acts += [a for t in blocks for v in (t.get("options", {}) or {}).values() for a in strs(v)]
    if "complete" not in acts and not hooks:
        L.warn("state_range", "[[talk]]", "no rule runs 'complete'; the quest can't finish from the spec alone")

    # Journal. Gated on name (always required); the row itself comes from def_name() when set.
    if isinstance(q.get("name"), str):
        row = resolve_row(repo, path, q)
        jp = journal_path(repo, path, row)
        if not os.path.isfile(jp):
            L.err("journal_file", "[quest].name", f"no journal {JOURNALS}/{row}.journal")
        else:
            steps = {int(m) for m in re.findall(r"^step\s*(\d+)", open(jp, encoding="utf-8", errors="replace").read(), re.M)}
            for i, j in enumerate(data.get("journal", []) or []):
                s = j.get("step")
                if steps and isinstance(s, int) and s not in steps and complete is not None and s > complete:
                    L.warn("journal_step", f"journal[{i}].step", f"step {s} is past complete={complete}")

    # Landmines (rsmod-quest-lessons.md "Known landmines").
    pkg = anchor_pkg(repo, di[0]) if di else None
    src = pkg_source(pkg) if pkg else ""
    # BuiltQuests membership (EoG uncompletable, b202): the anchor's QuestDef constant is listed.
    bq = ctx.get("built_quests")
    if src and bq is not None:
        consts = re.findall(r"\bval\s+([A-Z][A-Z0-9_]+)\s*:\s*QuestDef\b", src)
        if consts and not any(c in bq for c in consts):
            L.err("built_quests", "[quest]", f"{consts[0]} is not in BuiltQuests.all ({BUILT_QUESTS_KT}); the quest can't be completed or listed")
    # Journal coverage (EoG red, QuestJournalCoverageTest): before/done text, every step pinned in
    # 1..complete-1 and never going down, and every state the spec sets has a step at or below it.
    if isinstance(q.get("name"), str) and complete is not None:
        row = resolve_row(repo, path, q)
        jp = journal_path(repo, path, row)
        if os.path.isfile(jp):
            kinds, pins = set(), []
            for line in open(jp, encoding="utf-8", errors="replace"):
                parts = line.rstrip("\n").split("\t")
                if parts and parts[0] in ("before", "done", "line", "step"):
                    if len(parts) > 1 and parts[1].strip():
                        kinds.add(parts[0])
                    if parts[0] == "step":
                        pins.append(int(parts[2]) if len(parts) > 2 and parts[2].strip().isdigit() else None)
            for kind in ("before", "done"):
                if kind not in kinds:
                    L.err("journal_coverage", f"{row}.journal", f"no '{kind}' text: the journal is empty in that state")
            if any(x is None or not (1 <= x < complete) for x in pins):
                L.err("journal_coverage", f"{row}.journal", f"every step needs a stage pin in 1..{complete - 1}, got {pins}")
            elif pins != sorted(pins):
                L.err("journal_coverage", f"{row}.journal", f"step pins go down: {pins}")
            for val, where in set_states:
                if 1 <= val < complete and pins and all(x is not None and x > val for x in pins):
                    L.err("journal_coverage", where, f"state {val} has no journal step (lowest pin {min(pins)})")
    # One op handler per id across specs (boot crash), and cross-quest npcs (Hazelmere/Grand Tree,
    # Ur-tag): a talk npc another spec or another package's Kotlin already handles.
    binds = ctx.get("bindings") or {}
    v3 = vmax >= 3
    for t, npcs, _a in talk_npcs:
        talk = (data.get("talk", []) or [])[t]
        for n in npcs:
            others = [k for k in binds.get(("talk", n), []) if k != key]
            if others and not v3:
                L.err("op_handler_dup", f"talk[{t}].npcs", f"'{n}' Talk-to is also bound by spec(s) {others}")
            dflt = [k for k in binds.get(("default", n), []) if k != key]
            if talk.get("default") is True and dflt:
                L.err("op_handler_dup", f"talk[{t}].default", f"'{n}' already has default = true in spec(s) {dflt} (one QuestTalk.default per npc)")
    for i, it in enumerate(data.get("interact", []) or []):
        for ik in interact_keys(it):
            others = [k for k in binds.get(ik, []) if k != key]
            if others:
                L.err("op_handler_dup", f"interact[{i}]", f"'{ik[1] if ik[1] != 'obj' else ' + '.join(ik[2])}' {ik[2] if ik[1] != 'obj' else 'use'} is also bound by spec(s) {others}")
    # Hook vs spec (12-08): ids the quest's hooks Kotlin owns ("HOOK-owned locs:" block or its own
    # onOpLoc/onOpNpc) must not also be bound by the spec.
    psrc = pkg_source(pkg) if pkg and os.path.isdir(pkg) else ""
    # Only when the package RUNS the spec (QuestSpecRunner.bind): a hand-built quest's Kotlin is its
    # implementation and the spec mirrors it (golden set), so its own handlers aren't a second binding.
    if psrc and re.search(r"QuestSpecRunner|\bspec\.bind\(|\bbind\(\s*\w+\s*,\s*SPEC\b", psrc):
        owned = hook_owned_ids(psrc)
        for i, it in enumerate(data.get("interact", []) or []):
            tgt = it.get("loc") or it.get("npc")
            if tgt and tgt in owned:
                L.err("op_handler_dup", f"interact[{i}]", f"'{tgt}' is hook-owned (the quest's Kotlin handles it): drop the [[interact]] or the hook")
        for t, npcs, _a in talk_npcs:
            for n in npcs:
                if n in owned:
                    L.err("op_handler_dup", f"talk[{t}].npcs", f"'{n}' is hook-owned (the quest's Kotlin registers its op): one handler per id")
    if ctx.get("kotlin_refs", True):
        # Cross-quest npcs (Hazelmere/Grand Tree, Ur-tag). v3 shares Talk-to through QuestTalk, so
        # another quest's register/want is fine; a raw onOpNpc1 handler (bypasses QuestTalk) or a
        # second QuestTalk.default (when the spec says default = true) is not.
        for t, npcs, _a in talk_npcs:
            talk = (data.get("talk", []) or [])[t]
            for n in npcs:
                for m in sorted(family_of(n, repo)):
                    h = npc_handlers(repo, m, pkg)
                    if h["raw"]:
                        msg = f"'{m}' has a raw onOpNpc1 handler in {h['raw'][:3]}: move it to QuestTalk.register/default so the spec's talk can run"
                        (L.err if v3 else L.warn)("cross_quest_npc", f"talk[{t}].npcs", msg)
                    if talk.get("default") is True and h["default"]:
                        L.err("cross_quest_npc", f"talk[{t}].default", f"'{m}' already has a QuestTalk.default in {h['default'][:3]} (one per npc; boot fails)")
    # Duplicate .sym names the spec uses (keep-both resolves).
    dups = ctx.get("sym_dups") or {}
    for kind, names in dups.items():
        hit = [n for n in names if f'"{n}"' in json.dumps(data) or f":{n}" in json.dumps(data)]
        if hit:
            L.err("sym_dup", f".data/symbols/{kind}.sym", f"listed twice: {hit[:8]}")

    # Wiki: page + no silent talk.
    if wiki is None:
        L.warn("wiki_page", "[quest].wiki_page", "wiki-cache not found; transcript checks skipped")
    else:
        page = q.get("wiki_page") or ""
        if page and not wiki_find(wiki, page):
            L.warn("wiki_page", "[quest].wiki_page", f"'{page}' is not in wiki-cache")
        speakers = transcript_speakers(wiki, page) if page else None
        if di:
            speakers = (speakers or set()) | di[4]
        named = speaker_names(data, repo)
        for t, npcs, all_authored in talk_npcs:
            for n in npcs:
                # [speakers] maps a transcript name to this npc (or one of its multinpc family): that name counts as
                # the npc's, but only where the quest's transcript names it as a speaker. The "own Transcript page"
                # check below stays on the npc's real names, so a mapped name that speaks nowhere isn't let through.
                cands = npc_display_names(n, fam)
                if speakers and (cands | named.get(n, set())) & speakers:
                    continue
                if any(transcript_speakers(wiki, c.title().replace(" ", "_")) is not None for c in cands):
                    continue
                shown = cache_names("npc").get(n) or sorted(cands)[0]
                msg = f"npc '{n}' (as {shown!r}) speaks in neither Transcript:{page} nor its own Transcript page"
                if all_authored:
                    L.warn("no_silent_talk", f"talk[{t}].npcs", msg + " (all rules authored)")
                else:
                    L.err("no_silent_talk", f"talk[{t}].npcs", msg)
    return L.result()


_CTX = {}


def make_ctx(repo):
    """Everything lint_spec reads from the repo, built once per repo."""
    if repo not in _CTX:
        _CTX[repo] = {"built": read_built(repo), "syms": read_syms(repo), "families": read_families(repo), "qh": qh_data(repo),
                       "versions": read_versions(repo), "keys": read_keys(repo), "diary": read_diary(repo),
                       "built_quests": built_quests(repo), "bindings": spec_bindings(repo),
                       "sym_dups": sym_dups(os.path.join(repo, SYMS)), "spawns": npc_spawns(repo),
                       "client_shared": client_shared_vars(repo), "kotlin_talk": kotlin_talk_allow(repo)}
    return _CTX[repo]


# The checks that read the Wiki cache (and the dump.npc names they print): what the lint skips without it (CI, and
# ticket_checks.py clears WIKI_CACHE for content_steps so the laptop and a runner give one answer), and all --wiki-only reports.
WIKI_RULES = ("wiki_page", "no_silent_talk")


def wiki_part(r):
    """A lint_spec result cut to its Wiki findings; pass = none of them is an error."""
    f = [x for x in r["findings"] if x["rule"] in WIKI_RULES]
    return r | {"pass": not any(x["severity"] == "error" for x in f), "findings": f, "wiki_only": True}


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("spec", nargs="?")
    ap.add_argument("--all", action="store_true", help="lint every content/quests/specs/*.toml")
    ap.add_argument("--repo")
    ap.add_argument("--regen-client-shared", action="store_true", help="rewrite client_shared_vars.txt from the dumps")
    ap.add_argument("--wiki", default=os.environ.get("WIKI_CACHE", os.path.expanduser("~/code/wiki-cache")))
    ap.add_argument("--wiki-only", action="store_true", help="only the Wiki checks; no Wiki cache = red")
    a = ap.parse_args()
    if a.regen_client_shared:
        print(regen_client_shared(a.repo or repo_root(os.getcwd())))
        return
    if not a.spec and not a.all:
        ap.error("give a spec path or --all")
    repo = a.repo or repo_root(a.spec or os.getcwd())
    wiki = a.wiki if a.wiki and os.path.isdir(a.wiki) else None
    if a.wiki_only and wiki is None:
        print(json.dumps({"tool": "speclint", "quest": "*", "pass": False, "score": None, "findings": [
            {"severity": "error", "rule": "wiki_page", "where": "--wiki", "msg": f"no Wiki cache at {a.wiki!r}: the Wiki checks can't run"}]}))
        sys.exit(1)
    ctx = make_ctx(repo)
    specs = sorted(glob.glob(os.path.join(repo, SPEC_DIR, "*.toml"))) if a.all else [a.spec]
    ok = True
    for s in specs:
        r = lint_spec(s, repo, wiki, ctx)
        if a.wiki_only:
            r = wiki_part(r)
        ok &= r["pass"]
        print(json.dumps(r, ensure_ascii=False))
    if a.all and a.wiki_only:
        print(json.dumps({"tool": "speclint", "quest": "*", "pass": ok, "score": None, "findings": [], "specs": len(specs),
                          "wiki_only": True}))
    elif a.all:
        dupf = [{"severity": "error", "rule": "sym_dup", "where": f".data/symbols/{k}.sym", "msg": f"listed twice: {v[:8]}"}
                for k, v in ctx["sym_dups"].items()]
        ok &= not dupf
        print(json.dumps({"tool": "speclint", "quest": "*", "pass": ok, "score": None, "findings": dupf,
                          "specs": len(specs)}))
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
