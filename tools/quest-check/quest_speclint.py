#!/usr/bin/env python3
"""Quest spec lint (stream C). Stdlib only, no gradle, runs in about a second.

    python quest_speclint.py <spec.toml> [--repo DIR] [--wiki DIR]
    python quest_speclint.py --all [--repo DIR]          # every content/quests/specs/*.toml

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
Rules are stable ids (skilling's loop keys on them): schema_version, built_table,
built_requirements, required_key, key_filename, progress_var, built_predicate, built_action,
built_mood, item_set, rule_shape, sym_missing, sym_kind, dialogue_file, dialogue_section,
dialogue_cond, dialogue_option, qh_key, qh_complete, state_range, journal_file, journal_step,
no_silent_talk, wiki_page, test_start, rewards.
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
    "BUILT_TABLES": {"schema_version", "quest", "requirements", "items", "journal", "talk", "rewards", "test"},
}
NPC_SUFFIXES = re.compile(r"(_(quest|post|pre|multinpc|multi|child|base|vis|visible|cutscene|follower|\d+))+$")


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
            sections.add(parts[2].strip())
        elif kind == "cond":
            conds.add(parts[2].strip())
        elif kind == "option":
            options.add(parts[2].strip())
        elif kind == "line" and len(parts) >= 4:
            speakers.add(parts[2].strip().lower())
    return os.path.relpath(path, repo).replace("\\", "/"), sections, conds, options, speakers


def transcript_speakers(wiki, page):
    """Lower-case speaker names in Transcript_<page>.md, or None when the page isn't cached."""
    for cand in (f"Transcript_{page}.md", f"Transcript_{page.replace(' ', '_')}.md", f"Transcript {page.replace('_', ' ')}.md"):
        p = os.path.join(wiki, cand)
        if os.path.isfile(p):
            text = open(p, encoding="utf-8", errors="replace").read()
            names = {m.strip().lower() for m in re.findall(r"'''([^':]+):'''", text)}
            for lst in re.findall(r"\{\{Transcript list\|([^}]*)\}\}", text):
                names |= {n.strip().lower() for n in lst.split("|") if n.strip()}
            return names
    return None


def npc_display_names(npc, families):
    """Candidate display names for an internal npc name: cache name families, then the name itself."""
    out = set(families.get(npc, set()))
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

    def sym(kind, name, where):
        if not name:
            return
        if name in syms.get(kind, ()):
            return
        other = [k for k in SYM_KINDS if k != kind and name in syms.get(k, ())]
        if other:
            L.err("sym_kind", where, f"'{name}' is {'an' if other[0][0] in 'aeiou' else 'a'} {other[0]}, not {'an' if kind[0] in 'aeiou' else 'a'} {kind} (.data/symbols/{kind}.sym)")
        else:
            L.err("sym_missing", where, f"'{name}' is not in .data/symbols/{kind}.sym")

    # Loader rules (QuestSpec.parse).
    v = data.get("schema_version")
    if v != 1:
        L.err("schema_version", "schema_version", f"schema_version is {v!r}; the loader reads 1 (QUEST_SCHEMA.md)")
    for table in data:
        if table not in built["BUILT_TABLES"]:
            L.err("built_table", f"[{table}]", f"[{table}] is not built yet (QUEST_SCHEMA.md 'Built so far')")
    req = data.get("requirements", {}) or {}
    if strs(req.get("quests")) or req.get("skills"):
        L.err("built_requirements", "[requirements]", "[requirements] quests/skills are not built yet")
    q = data.get("quest", {}) or {}
    for k, t in (("key", str), ("name", str), ("wiki_page", str), ("complete", int), ("quest_points", int), ("scroll_obj", str), ("dialogue", str)):
        if not isinstance(q.get(k), t):
            L.err("required_key", f"[quest].{k}", f"missing {t.__name__} '{k}'")
    if q.get("key") and q.get("key") != key:
        L.err("key_filename", "[quest].key", f"key '{q.get('key')}' does not match the file name '{key}.toml'")
    if ("varp" in q) == ("varbit" in q):
        L.err("progress_var", "[quest]", "needs exactly one of varp / varbit")
    items = {k: strs(v) for k, v in (data.get("items", {}) or {}).items()}
    sections_used, set_states = [], []

    def predicate(p, where):
        name, bare = pred_name(p)
        if name not in built["BUILT_PREDICATES"]:
            L.err("built_predicate", where, f"predicate '{p}' is not built yet")
            return
        arg = bare.split(":", 1)[1] if ":" in bare else ""
        if name in ("carries_all", "carries_any", "carries_none") and arg not in items:
            L.err("item_set", where, f"'{p}' names no [items] set")
        if name == "carries" and arg:
            sym("obj", arg.split(":")[0], where)

    def action(a, where):
        name = a.split(":", 1)[0]
        arg = a.split(":", 1)[1] if ":" in a else ""
        if name not in built["BUILT_ACTIONS"]:
            L.err("built_action", where, f"action '{a}' is not built yet")
            return
        if name == "take_all" and arg not in items:
            L.err("item_set", where, f"'{a}' names no [items] set")
        if name in ("take", "give") and arg:
            sym("obj", arg.split(":")[0], where)
        if name == "section":
            sections_used.append((arg, where))
        if name == "set_state":
            try:
                set_states.append((int(arg), where))
            except ValueError:
                L.err("built_action", where, f"'{a}': set_state needs an int")

    for i, j in enumerate(data.get("journal", []) or []):
        for p in strs(j.get("when")):
            predicate(p, f"journal[{i}].when")
        if not isinstance(j.get("step"), int):
            L.err("required_key", f"journal[{i}].step", "missing int 'step'")
    talk_npcs = []
    for t, talk in enumerate(data.get("talk", []) or []):
        npcs = strs(talk.get("npcs"))
        if not npcs:
            L.err("rule_shape", f"talk[{t}]", "no npcs")
        for n in npcs:
            sym("npc", n, f"talk[{t}].npcs")
        use = talk.get("use_items")
        for u in strs(use):
            if u not in items:
                sym("obj", u, f"talk[{t}].use_items")
        all_authored = True
        for r, rule in enumerate(talk.get("rules", []) or []):
            where = f"talk[{t}].rules[{r}]"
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
            if has_section == (auth is not None):
                L.err("rule_shape", where, "needs exactly one of section / authored")
            if has_section:
                all_authored = False
                sections_used.append((rule["section"], where + ".section"))
            if isinstance(auth, dict) and auth.get("mood") not in built["BUILT_MOODS"]:
                L.err("built_mood", where + ".authored", f"mood '{auth.get('mood')}' is not built yet")
        for text, p in (talk.get("conditions", {}) or {}).items():
            predicate(str(p), f"talk[{t}].conditions")
        for label, acts in (talk.get("options", {}) or {}).items():
            for a in strs(acts):
                action(a, f"talk[{t}].options")
        talk_npcs.append((t, npcs, all_authored, talk))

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
        for t, _npcs, _a, talk in talk_npcs:
            for text in (talk.get("conditions", {}) or {}):
                if text.strip() not in conds:
                    L.err("dialogue_cond", f"talk[{t}].conditions", f"cond '{text}' is not in {dpath}")
            for label in (talk.get("options", {}) or {}):
                if label.strip() not in options:
                    L.err("dialogue_option", f"talk[{t}].options", f"option '{label}' is not in {dpath}")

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
    has_complete = any(a == "complete" for t in data.get("talk", []) or [] for r in t.get("rules", []) or []
                       for a in strs(r.get("then")) + [x for aft in r.get("after", []) or [] for x in strs(aft.get("do"))]) or \
        any("complete" in strs(acts) for t in data.get("talk", []) or [] for acts in (t.get("options", {}) or {}).values())
    if not has_complete and not q.get("hooks"):
        L.warn("state_range", "[[talk]]", "no rule runs 'complete'; the quest can't finish from the spec alone")

    # Journal.
    if isinstance(q.get("name"), str):
        row = q.get("list_row") or list_row(q["name"])
        jp = os.path.join(repo, JOURNALS, row + ".journal")
        if not os.path.isfile(jp):
            L.err("journal_file", "[quest].name", f"no journal {JOURNALS}/{row}.journal (set [quest].list_row if the dbrow differs)")
        else:
            steps = {int(m) for m in re.findall(r"^step\s*(\d+)", open(jp, encoding="utf-8", errors="replace").read(), re.M)}
            for i, j in enumerate(data.get("journal", []) or []):
                s = j.get("step")
                if steps and isinstance(s, int) and s not in steps and complete is not None and s > complete:
                    L.warn("journal_step", f"journal[{i}].step", f"step {s} is past complete={complete}")

    # Wiki: page + no silent talk.
    if wiki is None:
        L.warn("wiki_page", "[quest].wiki_page", "wiki-cache not found; transcript checks skipped")
    else:
        page = q.get("wiki_page") or ""
        if page and not any(os.path.isfile(os.path.join(wiki, page + ext)) for ext in (".wiki", ".md")):
            L.warn("wiki_page", "[quest].wiki_page", f"'{page}' is not in wiki-cache")
        speakers = transcript_speakers(wiki, page) if page else None
        if di:
            speakers = (speakers or set()) | di[4]
        for t, npcs, all_authored, _talk in talk_npcs:
            for n in npcs:
                cands = npc_display_names(n, fam)
                if speakers and cands & speakers:
                    continue
                own = [c for c in cands if transcript_speakers(wiki, c.title().replace(" ", "_")) is not None]
                if own:
                    continue
                msg = f"npc '{n}' (as {sorted(cands)[0]!r}) speaks in neither Transcript:{page} nor its own Transcript page"
                if all_authored:
                    L.warn("no_silent_talk", f"talk[{t}].npcs", msg + " (all rules authored)")
                else:
                    L.err("no_silent_talk", f"talk[{t}].npcs", msg)
    return L.result()


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("spec", nargs="?")
    ap.add_argument("--all", action="store_true", help="lint every content/quests/specs/*.toml")
    ap.add_argument("--repo")
    ap.add_argument("--wiki", default=os.environ.get("WIKI_CACHE", os.path.expanduser("~/code/wiki-cache")))
    a = ap.parse_args()
    if not a.spec and not a.all:
        ap.error("give a spec path or --all")
    repo = a.repo or repo_root(a.spec or os.getcwd())
    wiki = a.wiki if a.wiki and os.path.isdir(a.wiki) else None
    ctx = {"built": read_built(repo), "syms": read_syms(repo), "families": read_families(repo), "qh": qh_data(repo)}
    specs = sorted(glob.glob(os.path.join(repo, SPEC_DIR, "*.toml"))) if a.all else [a.spec]
    ok = True
    for s in specs:
        r = lint_spec(s, repo, wiki, ctx)
        ok &= r["pass"]
        print(json.dumps(r, ensure_ascii=False))
    if a.all:
        print(json.dumps({"tool": "speclint", "quest": "*", "pass": ok, "score": None, "findings": [],
                          "specs": len(specs)}))
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
