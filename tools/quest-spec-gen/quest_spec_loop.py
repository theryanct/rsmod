#!/usr/bin/env python3
"""quest_spec_loop.py: evaluator-optimizer driver for quest specs (stream B; Ryan approved 2026-12-08).

INNER loop (local, no gradle, no push), at most 5 rounds per quest:
  round 1   quest_spec_gen.py drafts the spec into the quest's work dir (never the repo)
  each round: run the checkers, record the round in <work>/<key>/state.json, print failures
  between rounds: the session revises <key>.toml ONLY (a subagent; never tests/lints/grader/dialogue)
  pass      every checker exit 0 + "pass": true -> "INNER PASS"; then the OUTER loop (push once,
            focused-integ.yml for that quest's playthrough, max 2 CI rounds) is run by the session.
  cap       round 5 still failing -> hand off to world with failures.log

Checkers (manager contract): each prints ONE JSON object on stdout, exit 0 = pass:
  {"tool": "speclint|grade|playthrough", "quest": "...", "pass": bool, "score": 0-100|null,
   "findings": [{"severity": "error|warn", "rule": "...", "where": "...", "msg": "..."}]}
  python ~/code/rsmod-build-scripts/quest_speclint.py <spec.toml>   (devops)
  python ~/code/rsmod-build-scripts/quest_grade.py <spec.toml>      (devops)
Until devops lands one, the built-in stub below stands in for it (same contract, tool name
suffixed "-stub", and the round is marked stub=true so the metrics show it).

Metrics: one row per finished quest appended to ~/code/rsmod-quest-loop-metrics.csv (devops' grader logs each run to rsmod-quest-metrics.csv) (header only when the
file is new): quest, key, result, rounds, wall_s, per-round "errors/warns" per tool, final grade score.

Usage:
  quest_spec_loop.py start "<Wiki quest name>" [--fetch-missing]   draft + round 1
  quest_spec_loop.py round <key>      re-check after a revision (next round)
  quest_spec_loop.py status <key>
  quest_spec_loop.py finish <key> --result inner-pass|handoff|outer-pass|outer-fail [--note ...]
"""
import argparse
import csv
import json
import os
import re
import subprocess
import sys
import time
import tomllib
from collections import defaultdict

HOME = os.path.expanduser("~")
SCRIPTS = os.path.dirname(os.path.abspath(__file__))
WORK = os.path.join(HOME, "code", "quest-spec-work")
# The grader appends per-run rows to rsmod-quest-metrics.csv (its own header); loop summaries go here.
METRICS = os.path.join(HOME, "code", "rsmod-quest-loop-metrics.csv")
MAX_ROUNDS = 5
DEFAULT_REPO = os.path.join(HOME, "code", "rsmod-skilling-specgen")
CHECKERS = [("speclint", "quest_speclint.py"), ("grade", "quest_grade.py")]

BUILT_TABLES = {"schema_version", "quest", "requirements", "items", "journal", "talk", "rewards", "test"}
BUILT_PREDICATES = {"state", "started", "complete", "not_started", "carries", "carries_all", "carries_any", "carries_none"}
BUILT_ACTIONS = {"set_state", "take", "take_all", "give", "section", "complete", "mes"}
BUILT_MOODS = {"neutral", "happy", "sad", "angry", "confused", "shocked", "laugh"}


# ---------------------------------------------------------------- stub checker (contract-shaped)


def stub_check(tool, spec_path):
    """Stand-in until devops' checker exists: the loader's fail-closed rules (QuestSpec.kt) and
    QuestSpecsTest's transcript checks, plus draft hygiene. Grade = 100 - 10*errors - min(30, warns)."""
    f = []
    err = lambda rule, where, msg: f.append({"severity": "error", "rule": rule, "where": where, "msg": msg})
    warn = lambda rule, where, msg: f.append({"severity": "warn", "rule": rule, "where": where, "msg": msg})
    text = open(spec_path, encoding="utf-8").read()
    try:
        data = tomllib.loads(text)
    except tomllib.TOMLDecodeError as e:
        err("toml", "file", str(e))
        return {"tool": tool + "-stub", "quest": os.path.basename(spec_path)[:-5], "pass": False, "score": 0, "findings": f}
    key = data.get("quest", {}).get("key", os.path.basename(spec_path)[:-5])
    if data.get("schema_version") != 1:
        err("schema_version", "top", "schema_version must be 1")
    for t in data:
        if t not in BUILT_TABLES:
            err("not_built", f"[{t}]", "table not built yet")
    qd = data.get("quest", {})
    for k in ("key", "name", "complete", "dialogue"):
        if k not in qd:
            err("quest_key", f"quest.{k}", "missing")
    if ("varp" in qd) == ("varbit" in qd):
        err("quest_var", "quest", "exactly one of varp/varbit")
    for k, v in qd.items():
        if v == "TODO":
            err("todo", f"quest.{k}", "TODO value")
    req = data.get("requirements", {})
    if req.get("quests") or req.get("skills"):
        err("not_built", "requirements", "quests/skills not built yet")
    sets = data.get("items", {})
    dialogue = find_dialogue(spec_path, qd.get("dialogue", key))
    sections, conds, options = set(), set(), set()
    if dialogue:
        for line in open(dialogue, encoding="utf-8"):
            c = line.rstrip("\n").split("\t")
            if len(c) > 2:
                {"section": sections, "cond": conds, "option": options}.get(c[1], set()).add(c[2])
    else:
        err("dialogue", "quest.dialogue", f"no {qd.get('dialogue')}.dialogue next to the spec or in the repo")

    def preds(where, ps):
        for p in ([ps] if isinstance(ps, str) else ps or []):
            b = p.lstrip("!")
            name = "state" if re.match(r"state\s*(=|<|>|in\s)", b) else b.split(":", 1)[0]
            if name not in BUILT_PREDICATES:
                err("not_built", where, f"predicate '{p}'")
            elif name in ("carries_all", "carries_any", "carries_none") and b.split(":", 1)[1] not in sets:
                err("unknown_set", where, f"'{p}' names no [items] set")

    def actions(where, acts):
        for a in ([acts] if isinstance(acts, str) else acts or []):
            if a.split(":", 1)[0] not in BUILT_ACTIONS:
                err("not_built", where, f"action '{a}'")
            if a.startswith("section:") and dialogue and a[8:] not in sections:
                err("no_section", where, f"no section '{a[8:]}' in the .dialogue")

    talks = data.get("talk", [])
    if not talks:
        warn("no_talk", "talk", "no [[talk]] block")
    for i, t in enumerate(talks):
        w = f"talk[{i}] {','.join(t.get('npcs', []))}"
        if not t.get("npcs"):
            err("talk_npcs", w, "no npcs")
        rules = t.get("rules", [])
        if not rules:
            err("no_rules", w, "no rules")
        for j, r in enumerate(rules):
            rw = f"{w} rule[{j}]"
            preds(rw, r.get("when"))
            actions(rw, r.get("then"))
            for a in r.get("after", []):
                preds(rw + " after", a.get("if"))
                actions(rw + " after", a.get("do"))
            if "section" in r and dialogue and r["section"] not in sections:
                err("no_section", rw, f"no section '{r['section']}' in the .dialogue")
            if "section" not in r and "authored" not in r:
                err("rule_body", rw, "neither section nor authored")
            if "authored" in r:
                if r["authored"].get("mood") not in BUILT_MOODS:
                    err("not_built", rw, f"mood '{r['authored'].get('mood')}'")
                if r.get("when") not in (["complete"], "complete"):
                    err("authored_scope", rw, "authored lines are post-quest only")
        for c, p in t.get("conditions", {}).items():
            if dialogue and c not in conds:
                err("no_cond", w, f"no cond '{c}' in the .dialogue")
            preds(f"{w} cond", p)
        for o, a in t.get("options", {}).items():
            if dialogue and o not in options:
                err("no_option", w, f"no option '{o}' in the .dialogue")
            actions(f"{w} option", a)
    # Draft hygiene: open TODOs and unmapped transcript conds the npc's sections contain.
    for n, line in enumerate(text.splitlines(), 1):
        if re.match(r"\s*# TODO no predicate", line):
            warn("unmapped_cond", f"line {n}", line.strip()[2:])
        if re.match(r"\s*# NOT BUILT", line):
            warn("not_built_commented", f"line {n}", line.strip()[:120])
    if tool == "grade":
        # The generator's flags: an npc with no Wiki dialogue is an error (no silent talk); the rest warn.
        fl = os.path.join(os.path.dirname(spec_path), key + ".flags.txt")
        if os.path.exists(fl):
            for line in open(fl, encoding="utf-8"):
                line = line.strip()
                if line.startswith("FLAG "):
                    err("flag_no_transcript", "flags", line)
                elif line and not line.startswith(("not built:", "existing:")):
                    warn("flag", "flags", line[:160])
        if not any(r.get("when") in (["state=0"], "state=0") for t in talks for r in t.get("rules", [])):
            warn("no_start_rule", "talk", "no state=0 start rule")
        if not any("complete" in (r.get("then") or []) or any("complete" in a.get("do", []) for a in r.get("after", []))
                   for t in talks for r in t.get("rules", [])):
            err("no_completion", "talk", "no rule ever runs 'complete'")
        if not data.get("rewards", {}).get("lines"):
            warn("no_reward_lines", "rewards", "no scroll lines")
    errors = sum(1 for x in f if x["severity"] == "error")
    warns = len(f) - errors
    score = max(0, 100 - 10 * errors - min(30, warns)) if tool == "grade" else None
    return {"tool": tool + "-stub", "quest": key, "pass": errors == 0, "score": score, "findings": f}


def find_dialogue(spec_path, name):
    here = os.path.join(os.path.dirname(spec_path), name + ".dialogue")
    if os.path.exists(here):
        return here
    root = os.path.join(DEFAULT_REPO, "content", "quests", "src", "main", "resources")
    for dp, _, fns in os.walk(root):
        if name + ".dialogue" in fns:
            return os.path.join(dp, name + ".dialogue")
    return None


def stage_dialogue(st):
    """speclint finds the .dialogue under the repo's quest resources only: a new quest's generated file
    is copied there (uncommitted, in the generator's own worktree) if no file of that name exists."""
    work = os.path.join(WORK, st["key"])
    js = os.path.join(work, "gen.json")
    pkg = json.load(open(js, encoding="utf-8")).get("pkg") if os.path.exists(js) else None
    jdir = os.path.join(st.get("repo", DEFAULT_REPO), "content", "quests", "src", "main", "resources", "org", "rsmod",
                        "content", "quests", "framework", "journals")
    for fn in os.listdir(work):
        if fn.endswith(".journal"):
            # The generator's pinned journal replaces the worktree copy (uncommitted; `git checkout` restores).
            dst = os.path.join(jdir, fn)
            new = open(os.path.join(work, fn), encoding="utf-8").read()
            old = open(dst, encoding="utf-8").read() if os.path.exists(dst) else None
            if old != new:
                with open(dst, "w", encoding="utf-8", newline="\n") as b:
                    b.write(new)
                st.setdefault("staged", []).append(dst)
                print(f"staged {fn} -> {jdir} (uncommitted)")
            continue
        if not fn.endswith(".dialogue"):
            continue
        res = os.path.join(st.get("repo", DEFAULT_REPO), "content", "quests", "src", "main", "resources", "org", "rsmod", "content", "quests")
        hits = [dp for dp, _, fns in os.walk(res) if fn in fns]
        if hits:
            continue
        dst = os.path.join(res, (pkg or st["key"].replace("_", "")).replace(".", os.sep))
        os.makedirs(dst, exist_ok=True)
        with open(os.path.join(work, fn), encoding="utf-8") as a, open(os.path.join(dst, fn), "w", encoding="utf-8", newline="\n") as b:
            b.write(a.read())
        st.setdefault("staged", []).append(os.path.join(dst, fn))
        print(f"staged {fn} -> {dst} (uncommitted)")


def run_checker(tool, script, spec, repo):
    path = os.path.join(SCRIPTS, script)
    if not os.path.exists(path):
        return stub_check(tool, spec), True
    extra = ["--repo", repo]
    p = subprocess.run([sys.executable, "-I", path, spec] + extra, capture_output=True, text=True, timeout=600)
    try:
        res = json.loads(p.stdout.strip().splitlines()[-1])
    except (json.JSONDecodeError, IndexError):
        res = {"tool": tool, "pass": False, "score": None,
               "findings": [{"severity": "error", "rule": "contract", "where": script, "msg": (p.stdout + p.stderr)[-500:]}]}
    if p.returncode != 0:
        res["pass"] = False
    return res, False


# ---------------------------------------------------------------- state + metrics


def state_path(key):
    return os.path.join(WORK, key, "state.json")


def load_state(key):
    with open(state_path(key), encoding="utf-8") as f:
        return json.load(f)


def save_state(st):
    with open(state_path(st["key"]), "w", encoding="utf-8") as f:
        json.dump(st, f, indent=1)


def do_round(st):
    spec = os.path.join(WORK, st["key"], st["key"] + ".toml")
    n = len(st["rounds"]) + 1
    rnd = {"n": n, "at": time.time(), "results": {}, "stub": False}
    stage_dialogue(st)
    for tool, script in CHECKERS:
        res, stub = run_checker(tool, script, spec, st.get("repo", DEFAULT_REPO))
        rnd["results"][tool] = res
        rnd["stub"] |= stub
    rnd["pass"] = all(r["pass"] for r in rnd["results"].values())
    st["rounds"].append(rnd)
    st["wall_s"] = round(time.time() - st["started"], 1)
    save_state(st)
    with open(os.path.join(WORK, st["key"], "failures.log"), "a", encoding="utf-8") as log:
        log.write(f"== round {n} ({'PASS' if rnd['pass'] else 'FAIL'}{', stub checkers' if rnd['stub'] else ''})\n")
        for tool, r in rnd["results"].items():
            for x in r["findings"]:
                log.write(f"{tool}\t{x['severity']}\t{x['rule']}\t{x['where']}\t{x['msg']}\n")
    report(st, rnd)
    if rnd["pass"]:
        print(f"INNER PASS {st['key']} in {n} round(s). Next: the outer loop (push once, focused-integ.yml), then finish.")
        return 0
    if n >= MAX_ROUNDS:
        print(f"CAP {st['key']}: {MAX_ROUNDS} rounds still failing. Hand off to world with {os.path.join(WORK, st['key'], 'failures.log')}, then finish --result handoff.")
        return 3
    print(f"REVISE {st['key']}: edit only {spec} against the findings above, then: quest_spec_loop.py round {st['key']}")
    return 2


def report(st, rnd):
    for tool, r in rnd["results"].items():
        e = [x for x in r["findings"] if x["severity"] == "error"]
        print(f"[{st['key']} r{rnd['n']}] {r.get('tool', tool)}: pass={r['pass']} score={r.get('score')} errors={len(e)} warns={len(r['findings']) - len(e)}")
        for x in r["findings"]:
            print(f"    {x['severity']:5} {x['rule']:20} {x['where']}: {x['msg']}")


# ---------------------------------------------------------------- learn step (Ryan 12-08)

LESSONS = os.path.join(HOME, "code", "rsmod-quest-lessons.md")
CLASSES = ["generator bug", "checker bug", "schema gap", "harness gap", "real quest issue"]
OWNER = {"generator bug": "skilling", "checker bug": "devops", "schema gap": "world", "harness gap": "devops",
         "real quest issue": "world"}
FIX_KIND = {"generator bug": "generator rule", "checker bug": "checker rule + regression fixture",
            "schema gap": "schema feature", "harness gap": "harness default", "real quest issue": "spec/quest fix"}
# Default class per stable checker rule id; a finish --class rule=class overrides, and rules not
# listed must be classified by the session before finish (no silent default).
DEFAULT_CLASS = {
    "hook_unregistered": "schema gap", "built_key": "schema gap", "built_table": "schema gap",
    "built_predicate": "schema gap", "built_action": "schema gap", "built_requirements": "schema gap",
    "sym_missing": "generator bug", "npc_at_spawn": "generator bug", "toml": "generator bug",
    "required_key": "generator bug", "journal_coverage": "generator bug", "requirements_start": "generator bug",
    "no_section": "generator bug", "no_cond": "generator bug", "no_option": "generator bug",
    "progress_var": "generator bug", "key_filename": "generator bug", "unknown_set": "generator bug",
    "op_handler_dup": "generator bug", "contract": "checker bug",
}


def all_findings(st):
    """(tool, rule, where, msg, first round) per distinct (tool, rule), errors only, all rounds."""
    seen = {}
    for rnd in st["rounds"]:
        for tool, r in rnd["results"].items():
            for x in r["findings"]:
                if x["severity"] != "error":
                    continue
                seen.setdefault((tool, x["rule"]), (tool, x["rule"], x["where"], x["msg"], rnd["n"]))
    return list(seen.values())


def lesson_rows():
    """Dated rows of the lessons table as dicts (date, quest, kind, finding, fix, fixture, sha)."""
    rows = []
    if not os.path.exists(LESSONS):
        return rows
    for ln in open(LESSONS, encoding="utf-8"):
        if not ln.startswith("| 2026-") and not re.match(r"\| \d{4}-\d\d-\d\d ", ln):
            continue
        c = [x.strip() for x in ln.strip().strip("|").split("|")]
        if len(c) >= 7:
            rows.append(dict(zip(["date", "quest", "kind", "finding", "fix", "fixture", "sha"], c[:7])))
    return rows


def is_open(row):
    return not re.match(r"^[0-9a-f]{7,40}$", row["sha"].split()[0] if row["sha"] else "")


def append_lessons(new_rows):
    """Insert rows at the end of the dated (top) lessons table, before the landmines section."""
    if not new_rows:
        return
    text = open(LESSONS, encoding="utf-8").read() if os.path.exists(LESSONS) else \
        "# Quest loop lessons\n\n| date | quest | kind | finding | fix | fixture | sha |\n|---|---|---|---|---|---|---|\n"
    lines = text.split("\n")
    cut = next((i for i, l in enumerate(lines) if l.startswith("## ")), len(lines))
    last = max((i for i, l in enumerate(lines[:cut]) if l.startswith("|")), default=cut - 1)
    lines[last + 1:last + 1] = new_rows
    with open(LESSONS, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines))


def cell(s_):
    return str(s_).replace("|", "/").replace("\n", " ")[:220]


def learn(st, overrides, quest_issue_ok):
    """Classify every error finding of every round; each non-quest class gets an owner + fix row in
    the lessons file (open until a sha lands). Returns (ok, recurring) - ok False when a finding has
    no class (the session must pass --class rule=<class>)."""
    findings = all_findings(st)
    existing = lesson_rows()
    have = {(r["quest"], r["finding"].split(":", 1)[0]) for r in existing}
    rows, unclassified, recurring = [], [], []
    for tool, rule, where, msg, n in findings:
        cls = overrides.get(rule) or DEFAULT_CLASS.get(rule)
        if cls not in CLASSES:
            unclassified.append(f"{tool}:{rule} ({where}: {msg[:100]})")
            continue
        others = sorted({r["quest"] for r in existing if r["finding"].split(":", 1)[0] == rule and r["quest"] != st["key"]})
        if others:
            recurring.append(f"{rule} ({cls}) also in {', '.join(others)}")
        if (st["key"], rule) in have:
            continue
        fix = f"{FIX_KIND[cls]} ({OWNER[cls]})"
        rows.append(f"| {time.strftime('%Y-%m-%d')} | {st['key']} | {cls} | {cell(rule + ': ' + where + ' ' + msg)} "
                    f"| {fix} | {'regression fixture' if cls == 'checker bug' else '—'} | open (round {n}) |")
    if unclassified:
        print("learn: classify these before finish (--class rule=<" + "|".join(CLASSES) + ">):")
        for u in unclassified:
            print("  " + u)
        return False, recurring
    append_lessons(rows)
    print(f"learn: {len(findings)} finding kinds, {len(rows)} new lessons rows -> {LESSONS}")
    for r in recurring:
        print(f"RECURRING (tell the manager): {r}")
    return True, recurring


def open_lessons(prefix="start"):
    """Open lessons rows grouped by owner, printed at each quest's start."""
    rows = [r for r in lesson_rows() if is_open(r)]
    if not rows:
        return
    by = defaultdict(list)
    for r in rows:
        m = re.search(r"\((\w+)\)", r["fix"])
        by[m.group(1) if m else r["kind"]].append(r)
    print(f"{prefix}: {len(rows)} open lessons rows in {LESSONS}:")
    for owner, rs in sorted(by.items()):
        print(f"  {owner}: {len(rs)}")
        for r in rs[:6]:
            print(f"    {r['date']} {r['quest']}: {r['finding'][:110]}")


def counts(rnd, tool):
    r = rnd["results"].get(tool, {"findings": []})
    e = sum(1 for x in r["findings"] if x["severity"] == "error")
    return f"{e}/{len(r['findings']) - e}"


def finish(st, result, note, overrides=None, snapshot=False):
    if not snapshot:
        ok, recurring = learn(st, overrides or {}, True)
        if not ok:
            return False
        st["recurring"] = recurring
    new = not os.path.exists(METRICS)
    rounds = st["rounds"]
    row = {
        "date": time.strftime("%Y-%m-%d %H:%M"),
        "quest": st["quest"], "key": st["key"], "result": result, "rounds": len(rounds),
        "wall_s": st.get("wall_s", 0),
        "speclint_e/w_per_round": ";".join(counts(r, "speclint") for r in rounds),
        "grade_e/w_per_round": ";".join(counts(r, "grade") for r in rounds),
        "grade_score": rounds[-1]["results"].get("grade", {}).get("score") if rounds else None,
        "stub_checkers": any(r["stub"] for r in rounds), "ci_rounds": st.get("ci_rounds", 0), "note": note or "",
    }
    with open(METRICS, "a", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=list(row))
        if new:
            w.writeheader()
        w.writerow(row)
    if not snapshot:
        st["finished"] = result
    save_state(st)
    print(f"metrics: {st['key']} {result}{' (snapshot)' if snapshot else ''} -> {METRICS}")
    return True


def main():
    # Redirected stdout on Windows is cp1252; lessons rows carry arrows etc.
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("start")
    s.add_argument("quest")
    s.add_argument("--key")
    s.add_argument("--fetch-missing", action="store_true")
    s.add_argument("--hooks", help="QuestSpecHooks names world registered, comma list")
    s.add_argument("--repo", default=DEFAULT_REPO)
    for c in ("round", "status"):
        sub.add_parser(c).add_argument("key")
    f = sub.add_parser("finish")
    f.add_argument("key")
    f.add_argument("--result", required=True, choices=["inner-pass", "handoff", "outer-pass", "outer-fail", "in-progress"])
    f.add_argument("--class", dest="classes", action="append", default=[], help="rule=<class> (repeatable)")
    f.add_argument("--ci-rounds", type=int)
    f.add_argument("--note")
    a = ap.parse_args()

    if a.cmd == "start":
        open_lessons()
        gen = [sys.executable, "-I", os.path.join(SCRIPTS, "quest_spec_gen.py"), a.quest, "--repo", a.repo]
        if a.key:
            gen += ["--key", a.key]
        if a.fetch_missing:
            gen.append("--fetch-missing")
        if a.hooks:
            gen += ["--hooks", a.hooks]
        t0 = time.time()
        js = os.path.join(WORK, "_last.json")
        os.makedirs(WORK, exist_ok=True)
        p = subprocess.run(gen + ["--json", js, "--out", os.path.join(WORK, "_new")], capture_output=True, text=True)
        if p.returncode != 0:
            print(p.stdout + p.stderr)
            return 1
        key = json.load(open(js, encoding="utf-8"))["key"]
        d = os.path.join(WORK, key)
        if os.path.exists(state_path(key)):
            print(f"{key}: state exists ({d}); use round/status, or remove the dir to restart")
            return 1
        os.makedirs(d, exist_ok=True)
        for fn in os.listdir(os.path.join(WORK, "_new")):
            src = os.path.join(WORK, "_new", fn)
            if fn and os.path.isfile(src):
                os.replace(src, os.path.join(d, fn))
        os.replace(js, os.path.join(d, "gen.json"))
        st = {"quest": a.quest, "key": key, "started": t0, "rounds": [], "repo": a.repo}
        save_state(st)
        print(p.stdout.strip())
        return do_round(st)
    st = load_state(a.key)
    if a.cmd == "round":
        if st.get("finished"):
            print(f"{a.key}: already finished ({st['finished']})")
            return 1
        if len(st["rounds"]) >= MAX_ROUNDS:
            print(f"{a.key}: at the {MAX_ROUNDS}-round cap; finish --result handoff")
            return 3
        return do_round(st)
    if a.cmd == "status":
        for r in st["rounds"]:
            print(f"r{r['n']} pass={r['pass']} speclint={counts(r, 'speclint')} grade={counts(r, 'grade')} "
                  f"score={r['results'].get('grade', {}).get('score')} stub={r['stub']}")
        return 0
    if a.cmd == "finish":
        if a.ci_rounds is not None:
            st["ci_rounds"] = a.ci_rounds
        overrides = dict(c.split("=", 1) for c in a.classes)
        # in-progress = a summary snapshot row (no learn gate, not finished).
        return 0 if finish(st, a.result, a.note, overrides, snapshot=a.result == "in-progress") else 4


if __name__ == "__main__":
    sys.exit(main())
