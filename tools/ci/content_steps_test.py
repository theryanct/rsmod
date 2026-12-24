"""Cases for content_steps.py, with a stand-in local_check (no game cache, no real steps). Run: python content_steps_test.py"""
import contextlib
import io
import json
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import content_steps as cs  # noqa: E402

results = []

# A stand-in for the repo's tools/ci/local_check.py: plan() gives the rows, run_step() runs nothing.
FAKE_LC = '''
import json, os
CFG = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "fake.json"), encoding="utf-8"))
def plan(root):
    return [tuple(r) for r in CFG["rows"]], CFG["problems"]
def prepare_cache(root):
    return CFG["cache"]
def run_step(root, script, env):
    if "envcheck" in script:  # what a step's process gets: no Wiki cache, no dumps, no user site-packages
        e = os.environ
        ok = e.get("WIKI_CACHE") == "" and e.get("PYTHONNOUSERSITE") == "1" and bool(e.get("QUEST_DUMPS")) \\
            and not os.path.exists(e["QUEST_DUMPS"]) and "wiki-cache" not in e["QUEST_DUMPS"]
        return (0, "fine\\n", 0.1) if ok else (1, "env " + repr({k: e.get(k) for k in ("WIKI_CACHE", "QUEST_DUMPS", "PYTHONNOUSERSITE")}) + "\\n", 0.1)
    return (1, "boom\\n", 0.1) if any(r in script for r in CFG["red"]) else (0, "fine\\n", 0.1)
'''


def check(name, ok):
    print(("ok   " if ok else "FAIL ") + name)
    results.append(ok)


def git(d, *a):
    return subprocess.run(["git", "-C", d, "-c", "user.name=t", "-c", "user.email=t@t", *a], capture_output=True,
                          text=True, check=True).stdout.strip()


def repo(d, rows, problems=(), red=(), cache=None, lints=True, inputs_main=None, inputs_branch=None):
    """A checkout with the stand-in local_check, origin/main holding [inputs_main] as local_check_inputs.tsv."""
    os.makedirs(os.path.join(d, "tools", "ci"), exist_ok=True)
    os.makedirs(os.path.join(d, "tools", "quest-check"), exist_ok=True)
    with open(os.path.join(d, "tools", "ci", "local_check.py"), "w", encoding="utf-8") as f:
        f.write(FAKE_LC)
    with open(os.path.join(d, "tools", "ci", "fake.json"), "w", encoding="utf-8") as f:
        json.dump({"rows": rows, "problems": list(problems), "red": list(red), "cache": cache}, f)
    if lints:
        for p, _ in cs.CACHE_LINTS.values():
            os.makedirs(os.path.dirname(os.path.join(d, p)), exist_ok=True)
            open(os.path.join(d, p), "w").close()
    git(d, "init", "-q", "-b", "main")
    if inputs_main is not None:
        with open(os.path.join(d, cs.INPUTS), "w", encoding="utf-8") as f:
            f.write(inputs_main)
    git(d, "add", "-A")
    git(d, "commit", "-q", "--allow-empty", "-m", "main")
    git(d, "update-ref", "refs/remotes/origin/main", "HEAD")
    if inputs_branch is not None:
        with open(os.path.join(d, cs.INPUTS), "w", encoding="utf-8") as f:
            f.write(inputs_branch)
        git(d, "commit", "-q", "-am", "branch")


def run_main(d):
    """(exit, {row: [ok, msg]}) of content_steps.main in [d], with a fresh import of the stand-in."""
    sys.modules.pop("local_check", None)
    out, cwd, path = io.StringIO(), os.getcwd(), list(sys.path)
    try:
        os.chdir(d)
        with contextlib.redirect_stdout(out):
            rc = cs.main([])
    finally:
        os.chdir(cwd)
        sys.path[:] = path
        sys.modules.pop("local_check", None)
    return rc, json.loads(out.getvalue().strip().splitlines()[-1])


def steps(n, extra=()):
    return [[f"Step {i}", "run", [f"python3 -I tools/ci/s{i}.py", {}]] for i in range(n)] + [list(x) for x in extra]


LINT_STEP = ["Varbit width", "run", ["python3 -I tools/quest-check/varbit_width.py", {}]]


def case(name, want_rc, want_cs, want_cl, msg_has=None, **kw):
    with tempfile.TemporaryDirectory() as d:
        repo(d, **kw)
        rc, res = run_main(d)
    ok = rc == want_rc and res["content_steps"][0] is want_cs and res["cache_lints"][0] is want_cl
    if msg_has:
        ok = ok and msg_has in json.dumps(res)
    check(f"{name}: exit {rc}, content_steps {res['content_steps'][0]}, cache_lints {res['cache_lints'][0]}", ok)


# Pure parts.
kept, excluded, other = cs.split([("A", "run", ("a", {})), ("B", "run", ("b", {})), ("C", "skip", "why")], {"B"})
check("split: a listed step is excluded, a non-run row is other", kept == [("A", ("a", {}))] and excluded == ["B"]
      and other == [("C", "skip", "why")])
home = cs.where([("Varbit width", ("python3 -I tools/quest-check/varbit_width.py", {}))])
check("where: a lint a kept step runs is that step's; the rest are run by the row",
      home["varbit_width"] == "Varbit width" and all(v is None for k, v in home.items() if k != "varbit_width"))

# main(): green, must-fail and edge cases.
case("must-pass: 20 green steps", 0, True, True, rows=steps(20))
case("must-fail: one red step", 1, False, True, msg_has="RED Step 3", rows=steps(20), red=["s3.py"])
case("must-fail: fewer than 20 steps is not a content check", 1, False, True, rows=steps(19))
case("must-fail: an unclassified step", 1, False, True, msg_has="UNCLASSIFIED", rows=steps(20),
     problems=["Mystery step: runs gradle"])
case("must-fail: no game cache = both rows red", 1, False, False, msg_has="no game cache", rows=steps(20),
     cache="no cache here")
case("must-fail: a missing cache lint file", 1, True, False, msg_has="missing tools/quest-check/", rows=steps(20),
     lints=False)
case("must-fail: a red cache lint inside a kept step", 1, False, False, rows=steps(20, [LINT_STEP]),
     red=["varbit_width.py"])
case("must-fail: a red cache lint run by the row itself", 1, True, False, msg_has="RED varbit_width", rows=steps(20),
     red=["varbit_width.py"])
case("main's input list excludes its step", 0, True, True, msg_has="1 fixture steps", rows=steps(21),
     inputs_main="Step 20\ttools/*\n")
case("must-fail: a row added only on the branch excludes nothing", 1, False, True, rows=steps(20), red=["s5.py"],
     inputs_main="", inputs_branch="Step 5\ttools/*\n")

# 12-24 (A1): one answer on the laptop and a runner: the Wiki checks are cleared for every step (speclint_wiki runs them)
os.environ.update({"WIKI_CACHE": os.path.expanduser("~/code/wiki-cache"), "QUEST_DUMPS": os.path.expanduser(
    "~/code/wiki-cache/osrs-dumps/rev243"), "PYTHONNOUSERSITE": ""})
case("every step runs with the Wiki cache cleared, no dumps and no user site-packages, whatever the caller had", 0,
     True, True, rows=steps(20, [["Spec lint", "run", ["envcheck quest_speclint.py --all", {}]]]))
for name, kw in (("green", {}), ("red", {"red": ["s3.py"]}), ("no cache", {"cache": "none"})):
    with tempfile.TemporaryDirectory() as d:
        repo(d, rows=steps(20), **kw)
        _rc, res = run_main(d)
    check(f"every content_steps message says the Wiki checks are speclint_wiki's ({name})",
          res["content_steps"][1].startswith(f"({cs.WIKI_MARK}) "))
check("the mark names the row", cs.WIKI_MARK == "Wiki checks: speclint_wiki")
WIKI_PATHS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "speclint_wiki_paths.txt")
with open(WIKI_PATHS, encoding="utf-8") as fh:
    prefixes = [x.strip() for x in fh if x.strip() and not x.lstrip().startswith("#")]
check("speclint_wiki_paths.txt (the hook's touched list, read from main) holds exactly content/quests/ and tools/quest-check/",
      prefixes == ["content/quests/", "tools/quest-check/"])
check("every prefix the Wiki checks read from is in the list: the specs, the quests' resources, the npc families",
      all(any(p.startswith(x) for x in prefixes) for p in ("content/quests/specs/a.toml",
          "content/quests/src/main/resources/org/rsmod/content/quests/a.dialogue",
          "tools/quest-check/npc_multinpc_families.tsv", "tools/quest-check/quest_speclint.py")))

print(f"CONTENT-STEPS-FIXTURES cases={len(results)} passed={sum(results)}")
sys.exit(0 if all(results) else 1)
