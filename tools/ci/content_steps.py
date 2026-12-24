"""v27 ticket rows content_steps + cache_lints, run in a checkout of the sha (cwd), one process, one cache copy.

content_steps: every step of Batch boot's boot job that this checkout's own tools/ci/local_check.plan() runs, EXCEPT
  the steps named in tools/ci/local_check_inputs.tsv AS ON origin/main (fixture steps reviewed to read no real
  content). Never the branch's own copy: a branch can't take its checks out by adding a row. List missing, unreadable
  or empty = nothing is excluded. A listed name that is no step is ignored. A new step is included by itself.
  Unclassified = red.
cache_lints: the six lints that need the game cache, by name. Each must exist; a lint no kept step runs is run here
  the way questlints.sh runs it. No complete cache = red (questlints.sh skips them without a word when it is missing).
Prints one JSON object on the last line: {"content_steps": [ok, msg], "cache_lints": [ok, msg], "steps": {name: secs}}.
  python -I content_steps.py [--list]      (RSMOD_CACHE = a complete game cache to copy from, once)
"""
import json
import os
import re
import subprocess
import sys
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor

Q = "tools/quest-check"
CACHE_LINTS = {  # name -> how questlints.sh runs it (path, args)
    "completion_vars": (f"{Q}/completion_vars.py", []),
    "varbit_width": (f"{Q}/varbit_width.py", []),
    "npc_placeholder_models": (f"{Q}/npc_placeholder_models.py", []),
    "npc_anim_skeletons": (f"{Q}/npc_anim_skeletons.py", []),
    "loc_clickable_check": (f"{Q}/loc_clickable_check.py", [".data/cache/vanilla"]),
    "arrival_floors": ("tools/ci/arrival_floors.py", []),
}
WORKERS = 3


INPUTS = "tools/ci/local_check_inputs.tsv"


def main_list(root):
    """Step names of local_check_inputs.tsv on origin/main; an empty set when it can't be read (= exclude nothing)."""
    r = subprocess.run(["git", "show", "origin/main:" + INPUTS], cwd=root, capture_output=True, text=True,
                       encoding="utf-8", errors="replace")
    if r.returncode:
        return set()
    return {ln.split("\t", 1)[0].strip() for ln in r.stdout.splitlines()
            if ln.strip() and not ln.startswith("#") and "\t" in ln}


def split(rows, excluded_names):
    """-> (kept run rows, excluded names, other rows)."""
    kept, excluded, other = [], [], []
    for name, kind, payload in rows:
        if kind != "run":
            other.append((name, kind, payload))
        elif name in excluded_names:
            excluded.append(name)
        else:
            kept.append((name, payload))
    return kept, excluded, other


def where(kept):
    """cache lint name -> the kept step that runs it, or None."""
    return {n: next((s for s, (script, _) in kept if re.search(r"\b" + re.escape(n) + r"\.py\b", script)), None)
            for n in CACHE_LINTS}


# 12-24 (A1): one answer on the laptop and a runner. The Wiki checks of quest_speclint (wiki_page, no_silent_talk, the
# dump.npc names) read ~/code/wiki-cache by default: the laptop's run held them, a runner's skipped them. Here they
# never run (WIKI_CACHE cleared, QUEST_DUMPS a path that is not there); the laptop's speclint_wiki row runs exactly
# them (quest_speclint.py --wiki-only). PYTHONNOUSERSITE: no step's python reads a home folder's site-packages.
NO_WIKI = {"WIKI_CACHE": "", "PYTHONNOUSERSITE": "1"}
WIKI_MARK = "Wiki checks: speclint_wiki"  # in every message: the count tells this copy's records from an older one's


def clear_wiki(environ):
    environ.update(NO_WIKI)
    environ["QUEST_DUMPS"] = os.path.join(tempfile.mkdtemp(prefix="content-steps-"), "no-dumps")


def main(argv):
    clear_wiki(os.environ)
    root = os.getcwd()
    sys.path.insert(0, os.path.join(root, "tools", "ci"))
    import local_check as lc  # the repo's own reader of batch-boot.yml
    rows, problems = lc.plan(root)
    kept, excluded, other = split(rows, main_list(root))
    home = where(kept)
    if "--list" in argv:
        for s, _ in kept:
            print(f"KEEP {s}")
        for s in excluded:
            print(f"EXCLUDED {s}")
        for s, k, p in other:
            print(f"{k.upper()} {s}   [{p}]")
        for n, s in home.items():
            print(f"CACHE-LINT {n}: " + (f"in step '{s}'" if s else "run by cache_lints itself"))
        for p in problems:
            print(f"UNCLASSIFIED {p}")
        return 0
    secs, red, out = {}, [], {}
    missing = [n for n, (p, _) in CACHE_LINTS.items() if not os.path.isfile(os.path.join(root, p))]
    why = lc.prepare_cache(root)
    if why:
        res = {"content_steps": [False, f"({WIKI_MARK}) no game cache: " + why], "cache_lints": [False, "no game cache: " + why]}
        print(json.dumps(res | {"steps": {}}))
        return 1
    jobs = [(s, script, env) for s, (script, env) in kept]
    jobs += [(f"cache lint {n}", "python3 -I " + " ".join([CACHE_LINTS[n][0]] + CACHE_LINTS[n][1]), {})
             for n, s in home.items() if s is None and n not in missing]
    t0 = time.time()
    with ThreadPoolExecutor(WORKERS) as ex:
        for (s, _, _), (rc, text, t) in zip(jobs, ex.map(lambda j: lc.run_step(root, j[1], j[2]), jobs)):
            secs[s] = round(t, 1)
            if rc:
                red.append(s)
                out[s] = text.rstrip().split("\n")[-6:]
    steps_red = [s for s, _ in kept if s in red]
    lint_red = [n for n, s in home.items() if (s or f"cache lint {n}") in red]
    cs_ok = not steps_red and not problems and len(kept) >= 20
    cs_msg = ("; ".join([f"RED {s}: {' / '.join(out[s])[-160:]}" for s in steps_red] + [f"UNCLASSIFIED {p}" for p in problems])
              or f"{len(kept)} steps green ({len(excluded)} fixture steps of main's {INPUTS} left to Batch boot), {time.time() - t0:.0f} s")
    cl_ok = not missing and not lint_red
    cl_msg = ("; ".join([f"missing {CACHE_LINTS[n][0]}" for n in missing] + [f"RED {n}" for n in lint_red])
              or "6 green: " + ", ".join(f"{n} ({'step' if s else 'own'})" for n, s in home.items()))
    print(json.dumps({"content_steps": [cs_ok, f"({WIKI_MARK}) " + cs_msg[:560]], "cache_lints": [cl_ok, cl_msg[:400]], "steps": secs}))
    return 0 if cs_ok and cl_ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
