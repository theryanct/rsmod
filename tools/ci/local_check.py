#!/usr/bin/env python3
"""LOCAL CHECK (S1): run Batch boot's static gates on this machine, no gradle.

The step list is READ FROM .github/workflows/batch-boot.yml (the `boot` job), so it cannot drift
from CI. Every boot step is classified:
  static   a `run:` whose every command is a known, build-free one (python3, ls, [, echo, for/if...)
           and that uses no `${{ }}` expression and no unknown key -> run here, exactly as CI runs it
           (bash -eo pipefail, repo root as cwd, the step's own env);
  allowed  listed in tools/ci/local_check_skip_allow.tsv (step name<TAB>reason): not run here,
           printed as SKIP with the reason. That file is shrink-only (ratchet-guard).
Anything else (a step neither static nor allowed, an unknown `if:`, an allow row with no reason
or naming no step) FAILS: a new CI step is never silently left out of the local check.

Every step runs to the end (no stop at the first red); each child's exit status is collected and
any non-zero (including 127, command not found) is red. Output, one line per step:
  LOCAL-CHECK <RED|ok|SKIP|COND-SKIP> rc=<n> <secs>s <step name>   [reason]
and a last line:
  LOCAL-CHECK steps=N ran=R red=K skipped=S secs=T budget=60 [OVER]
CI doesn't run this file: boot runs the steps themselves, each also after a red one, and tools/ci/failures.py names the
red ones. COND-SKIP = with GITHUB_REF=refs/heads/main, a step whose `if:` skips it on main; locally
such a step always runs. A step running longer than STEP_TIMEOUT is red (rc=124).

Game cache: the cache gates read <root>/.data/cache/vanilla. It must be a real directory (not a link
or junction) and complete: main_file_cache.dat2 and idx255 non-empty, and an idx<N> for every archive
idx255 lists. If the directory is missing, it is COPIED (never linked) from $RSMOD_CACHE, which must be
set and complete too. A present but empty or partial directory fails; it is never deleted or repaired.
The workflow reader fails closed on YAML it does not model (folded scalars, escapes in double quotes,
flow / anchor values, job `defaults:`, job env with expressions).

Extra local steps (not in CI): the kotlin.test import check, and the Wiki grade of each quest spec changed against
origin/main (the cache: $WIKI_CACHE, else ~/code/wiki-cache; allowlisted when there is none, since CI has no Wiki copy,
with a warning line naming the changed specs left ungraded).

--changed [BASE] (laptop only; CI and a plain run stay full): the changed files are `git diff BASE...HEAD`
(BASE defaults to origin/main) plus the working tree and untracked files. A step listed in
tools/ci/local_check_inputs.tsv (step name<TAB>space-separated globs) runs only when a changed file
matches one of its globs, else it prints SCOPED. A step with no row always runs, so the file can only
narrow what it names. Everything runs when a changed file matches RUN_ALL (the workflow, this checker
and its lists, shared tool modules, symbols, cache types and configs) or when the diff cannot be read.

Usage: python3 -I tools/ci/local_check.py [--root DIR] [--list] [--no-cache] [--changed [BASE]]
  --list      classify only (no runs, no cache): the anti-drift check
  --no-cache  skip the cache preparation (fixtures with no cache steps)
  --cache     only check that the game cache is complete (Batch boot runs this)
Exit 0 only when no step is red and nothing is unclassified.
"""
import fnmatch
import os
import re
import shlex
import shutil
import stat
import subprocess
import sys
import time

WORKFLOW = ".github/workflows/batch-boot.yml"
ALLOW = "tools/ci/local_check_skip_allow.tsv"
INPUTS = "tools/ci/local_check_inputs.tsv"
# A change matching any of these runs every step under --changed (many gates read these).
RUN_ALL = [".github/**", "tools/ci/*", "tools/quest-check/*", "tools/rail/**", ".data/**", "*.sym",
           "api/**", "engine/**", "*/configs/*", "*gameval*", "*/type/*", "build.gradle.kts",
           "settings.gradle.kts", "gradle/**", "gradle.properties", "build-logic/**", "server/**",
           "scripts/**"]
JOB = "boot"
BUDGET = 60
STATIC_CMDS = {"python3", "python", "ls", "echo", "exit", "continue", "break", "true", "false", "test", "[",
               "basename", "dirname"}
KEYWORDS = {"if", "then", "else", "elif", "fi", "do", "done", "while", "until", "!", "{", "}"}
PUNCT = ";&|()<>"
SEPS = {"\n"}
STEP_TIMEOUT = 900  # seconds; a hung step is red (rc=124), never a hang of the whole check
STEP_KEYS = {"name", "run", "if", "env", "id", "uses", "with"}
# The two conditions a static step may have: go on after a red step, and the same but not on main.
GOES_ON = "${{ !cancelled() && steps.install.outcome == 'success' }}"
NOT_ON_MAIN = "${{ !cancelled() && steps.install.outcome == 'success' && github.ref != 'refs/heads/main' }}"
# The same two in Batch boot, standing down when the tree's boot-static twin is named (tree_reuse.py twins, 12-23):
# here, and in focused-integ.yml's boot-static job, there is no twin, so each runs as its plain form.
TWIN = " && needs.scope.outputs.bootstatic == '' }}"
GOES_ON_TWIN, NOT_ON_MAIN_TWIN = GOES_ON[:-3] + TWIN, NOT_ON_MAIN[:-3] + TWIN
KNOWN_IFS = {GOES_ON, NOT_ON_MAIN, GOES_ON_TWIN, NOT_ON_MAIN_TWIN}


def not_on_main(cond):
    """A step main skips: NOT_ON_MAIN, with or without the twin."""
    return cond in (NOT_ON_MAIN, NOT_ON_MAIN_TWIN)
EXTRA = [
    ("kotlin.test imports (local)",
     # git grep: 1 = no match (green), 0 = a match (red), >1 = git error (red, never masked).
     "rc=0; git grep -n '^import kotlin.test' -- 'content/**/integration/**/*.kt' 'api/**/integration/**/*.kt' "
     "|| rc=$?; [ \"$rc\" -eq 1 ]"),
    # rsmod-backlog#1440 (manager 12-28): the specs changed against origin/main, each graded; any one below the bar is red
    # (rc kept over the loop, not only the last spec's). $WIKI_DIR: wiki_dir(). The six specs failing on main: #1694.
    ("Quest spec Wiki grade (local)",
     'rc=0; for spec in $(git diff --name-only --diff-filter=AMR origin/main -- "content/quests/specs/*.toml"); do '
     '[ -f "$spec" ] || continue; '
     'python3 -I tools/quest-check/quest_grade.py "$spec" --repo . --wiki "$WIKI_DIR" || rc=1; done; exit $rc'),
]
NEEDS_WIKI = {"Quest spec Wiki grade (local)"}


def wiki_dir():
    """The Wiki cache the grade reads (#1440): $WIKI_CACHE when set (set but empty = off, as ticket_checks.py sets it),
    else ~/code/wiki-cache ($HOME first, so a run with an empty home has none). None: no such directory."""
    if "WIKI_CACHE" in os.environ:
        d = os.environ["WIKI_CACHE"]
    else:
        d = os.path.join(os.environ.get("HOME") or os.path.expanduser("~"), "code", "wiki-cache")
    return d if d and os.path.isdir(d) else None


def changed_specs(root):
    """Quest specs changed against origin/main (None: origin/main unreadable)."""
    r = subprocess.run(["git", "-C", root, "diff", "--name-only", "--diff-filter=AMR", "origin/main", "--",
                        "content/quests/specs/*.toml"], capture_output=True, text=True, encoding="utf-8")
    return r.stdout.split() if r.returncode == 0 else None
PRELUDE = 'if ! python3 -c "" >/dev/null 2>&1; then python3() { python "$@"; }; fi\n'


def parse_steps(text):
    """The boot job's steps as [{key: value}] (env/with as dicts). Raises ValueError on a shape this
    reader does not know (fails closed rather than guess)."""
    lines = text.replace("\r\n", "\n").split("\n")
    n = len(lines)

    def env_block(i, indent, where):
        """The `env:` mapping whose entries sit at `indent` spaces, from line i; (dict, next i)."""
        env = {}
        # A comment may sit at any indent inside the mapping: it must not end the block early.
        while i < n and (not lines[i].strip() or lines[i].lstrip().startswith("#")
                         or lines[i].startswith(" " * indent)):
            t = lines[i].strip()
            i += 1
            if not t or t.startswith("#"):
                continue
            mm = re.match(r"^([A-Za-z0-9_.-]+):\s*(.*)$", t)
            if not mm or "${{" in mm.group(2):
                raise ValueError(f"{where} env: entry this check cannot apply: {t[:60]}")
            env[mm.group(1)] = scalar(mm.group(2))
        return env, i

    # Workflow-level env applies to every job (under the job's own); workflow defaults are refused
    # like the job's. Any env: / defaults: line in another form (flow, inline value) fails closed.
    wf_env = {}
    i = 0
    while i < n:
        if re.match(r"^defaults:", lines[i]):
            raise ValueError("workflow sets defaults: (shell / working-directory), which this check does not apply")
        if re.match(r"^env:", lines[i]):
            if not re.fullmatch(r"env:\s*(#.*)?", lines[i]):
                raise ValueError(f"workflow env: in a form this check cannot read: {lines[i][:60]}")
            wf_env, i = env_block(i + 1, 2, "workflow")
            continue
        i += 1
    i = 0
    while i < n and lines[i] != f"  {JOB}:":
        i += 1
    if i == n:
        raise ValueError(f"no `{JOB}:` job")
    i += 1
    job_env = dict(wf_env)
    while i < n and lines[i] != "    steps:":
        if lines[i].strip() and not lines[i].startswith("    "):
            raise ValueError(f"`{JOB}` job has no steps:")
        if lines[i:i + 3] == ["    defaults:", "      run:", "        shell: bash"] and lines[i + 3].startswith("    steps:"):
            i += 3  # exactly what run_step does: bash --noprofile --norc -eo pipefail
            continue
        if re.match(r"^    defaults:", lines[i]):
            raise ValueError(f"`{JOB}` job sets defaults: (shell / working-directory), which this check does not apply")
        if re.match(r"^    env:", lines[i]):
            if not re.fullmatch(r"    env:\s*(#.*)?", lines[i]):
                raise ValueError(f"`{JOB}` job env: in a form this check cannot read: {lines[i].strip()[:60]}")
            more, i = env_block(i + 1, 6, f"`{JOB}` job")
            job_env.update(more)
            continue
        i += 1
    i += 1
    steps = []
    while i < n:
        line = lines[i]
        s = line.strip()
        if not s or s.startswith("#"):
            i += 1
            continue
        ind = len(line) - len(line.lstrip(" "))
        if ind <= 4:
            break  # next job key / next top-level section
        if ind == 6 and line[6:8] == "- ":
            steps.append({})
            line = " " * 8 + line[8:]
            ind = 8
        if not steps or ind != 8:
            raise ValueError(f"line {i + 1}: unexpected indent {ind}: {s[:60]}")
        m = re.match(r"^ {8}([A-Za-z_-]+):(?:\s+(.*))?$", line)
        if not m:
            raise ValueError(f"line {i + 1}: not a step key: {s[:60]}")
        key, val = m.group(1), (m.group(2) or "").strip()
        i += 1
        if val.startswith(">"):
            raise ValueError(f"line {i}: folded scalar ({val}) for {key}: use a `|` block")
        if val in ("|", "|-"):
            body = []
            while i < n and (not lines[i].strip() or len(lines[i]) - len(lines[i].lstrip(" ")) > 8):
                body.append(lines[i][10:] if lines[i].strip() else "")
                i += 1
            while body and not body[-1]:
                body.pop()
            val = "\n".join(body) + "\n"
        elif val == "":
            sub = {}
            while i < n and (not lines[i].strip() or len(lines[i]) - len(lines[i].lstrip(" ")) > 8):
                t = lines[i].strip()
                i += 1
                if not t or t.startswith("#"):
                    continue
                mm = re.match(r"^([A-Za-z0-9_.-]+):\s*(.*)$", t)
                if mm:
                    sub[mm.group(1)] = scalar(mm.group(2))
                else:
                    sub.setdefault("__raw__", []).append(t)
            val = sub
        else:
            val = scalar(val)
        steps[-1][key] = val
    if not steps:
        raise ValueError(f"`{JOB}` job: no steps parsed")
    for k, st in enumerate(steps):
        if "name" not in st:
            raise ValueError(f"step {k + 1} has no name")
        if job_env and isinstance(st.get("env", {}), dict):
            st["env"] = {**job_env, **(st.get("env") or {})}  # CI: job env, then the step's own
    return steps


def scalar(v):
    """A one-line YAML scalar as CI sees it: quotes removed ('' escapes ' inside single quotes), or an
    unquoted value with its trailing ` # comment` dropped. Anything fancier fails closed."""
    v = v.strip()
    if len(v) >= 2 and v[0] == "'" and v.endswith("'"):
        return v[1:-1].replace("''", "'")
    if len(v) >= 2 and v[0] == '"' and v.endswith('"'):
        if "\\" in v:
            raise ValueError(f"double-quoted scalar with escapes: {v[:60]}")
        return v[1:-1]
    if v[:1] in ("'", '"'):
        m = re.match(r"^(['\"])(.*?)\1\s+#.*$", v)
        if not m or "\\" in m.group(2):
            raise ValueError(f"quoted scalar this check cannot read: {v[:60]}")
        return m.group(2).replace("''", "'") if m.group(1) == "'" else m.group(2)
    if v[:1] in ("[", "{", "&", "*", "!"):
        raise ValueError(f"flow / anchor / tag scalar: {v[:60]}")
    return re.sub(r"\s+#.*$", "", v)


def command_heads(script):
    """Every command word at a command position in a bash snippet (shlex, punctuation split)."""
    lex = shlex.shlex(script.replace("\\\n", " "), posix=True, punctuation_chars=PUNCT)
    lex.whitespace = " \t\r"
    lex.wordchars += "$-./:=@%+,[]!{}~^*?#"
    heads, cmdpos, in_for = [], True, False
    for tok in lex:
        if in_for:
            if tok == "do":
                in_for, cmdpos = False, True
            continue
        if tok in SEPS:
            cmdpos = True
            continue
        if tok and all(c in PUNCT for c in tok):
            # shlex merges runs of punctuation ("a;(", "||(", ")|", "|&", "<(", ">("): a ; | or ( in the
            # run, or an & that is not part of a redirection (>&, &>, <&), starts a new command.
            if any(c in ";|(" for c in tok) or ("&" in tok and not any(c in "<>" for c in tok)):
                cmdpos = True
            elif tok == ")":
                cmdpos = False
            continue
        if not cmdpos:
            continue
        if tok in KEYWORDS:
            cmdpos = tok not in ("fi", "done", "}")
            continue
        if tok == "for":
            in_for = True
            continue
        if re.match(r"^[A-Za-z_][A-Za-z0-9_]*=", tok):
            continue  # assignment prefix
        heads.append(tok)
        cmdpos = False
    # Command substitutions inside quotes are one shlex token: their commands count too.
    heads += re.findall(r"\$\(\s*([^\s()\"';|&]+)", script)
    heads += re.findall(r"`\s*([^\s`\"';|&]+)", script)
    return heads


def classify(step):
    """-> ('static', None) or ('other', why)."""
    extra = set(step) - STEP_KEYS
    if extra:
        return "other", f"unknown step key(s) {sorted(extra)}"
    if "uses" in step or "with" in step:
        return "other", "a `uses:` action"
    run = step.get("run")
    if not isinstance(run, str) or not run.strip():
        return "other", "no run: script"
    if "${{" in run or any("${{" in str(v) for v in (step.get("env") or {}).values()):
        return "other", "uses a ${{ }} expression"
    if not isinstance(step.get("env", {}), dict) or "__raw__" in step.get("env", {}):
        return "other", "env: not a plain mapping"
    try:
        heads = command_heads(run)
    except ValueError as e:
        return "other", f"unparseable shell ({e})"
    bad = sorted({h for h in heads if h not in STATIC_CMDS})
    if bad:
        return "other", f"runs {', '.join(bad)}"
    return "static", None


def load_allow(root):
    """{step name: reason}, [problems]."""
    out, problems = {}, []
    p = os.path.join(root, ALLOW)
    if not os.path.exists(p):
        return out, problems
    for k, line in enumerate(open(p, encoding="utf-8"), 1):
        line = line.rstrip("\r\n")
        if not line.strip() or line.startswith("#"):
            continue
        f = line.split("\t")
        if len(f) < 2 or not f[1].strip():
            problems.append(f"{ALLOW}:{k}: allow row without a reason: {f[0]}")
            continue
        out[f[0]] = f[1].strip()
    return out, problems


def cache_problem(d):
    """None if d is a complete JS5 disk cache, else why not."""
    if not os.path.isdir(d):
        return f"{d}: no such directory"
    dat, i255 = os.path.join(d, "main_file_cache.dat2"), os.path.join(d, "main_file_cache.idx255")
    for f in (dat, i255):
        if not os.path.isfile(f) or os.path.getsize(f) == 0:
            return f"{d}: {os.path.basename(f)} missing or empty"
    raw = open(i255, "rb").read()
    if len(raw) % 6:
        return f"{d}: idx255 size {len(raw)} is not a multiple of 6"
    for a in range(len(raw) // 6):
        size = int.from_bytes(raw[a * 6:a * 6 + 3], "big")
        f = os.path.join(d, f"main_file_cache.idx{a}")
        if size and (not os.path.isfile(f) or os.path.getsize(f) == 0):
            return f"{d}: archive {a} is listed in idx255 but idx{a} is missing or empty"
    return None


def is_link(p):
    """A symlink, or (Windows) a junction: removing a worktree can follow either into the real cache.
    os.path.isjunction is 3.12+; on Windows any reparse point counts too, so an older Python still
    sees a junction instead of reading it as a plain directory."""
    if os.path.islink(p) or bool(getattr(os.path, "isjunction", lambda _: False)(p)):
        return True
    if os.name == "nt":
        try:
            attrs = getattr(os.lstat(p), "st_file_attributes", 0)
        except OSError:
            return False
        return bool(attrs & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x400))
    return False


def prepare_cache(root):
    """None on success, else the reason the check cannot run."""
    dst = os.path.join(root, ".data", "cache", "vanilla")
    if is_link(dst):
        return f"{dst} is a link or junction; it must be a real copy (remove the link by hand, not its target)"
    if os.path.lexists(dst):
        why = cache_problem(dst)
        return None if why is None else f"cache present but incomplete ({why}); fix or remove it by hand"
    src = os.environ.get("RSMOD_CACHE")
    if not src:
        return f"no cache at {dst}: set RSMOD_CACHE to a complete game cache to copy from"
    why = cache_problem(src)
    if why:
        return f"no cache at {dst}, and RSMOD_CACHE is not a complete cache ({why})"
    print(f"LOCAL-CHECK copying the game cache from {src} (once per checkout, never a link)", flush=True)
    shutil.copytree(src, dst)
    why = cache_problem(dst)
    return None if why is None else f"cache copy incomplete ({why})"


def plan(root):
    """-> (rows, problems). rows: (name, kind, payload) with kind run|skip|cond-skip."""
    problems = []
    try:
        text = open(os.path.join(root, WORKFLOW), encoding="utf-8").read()
        steps = parse_steps(text)
    except (OSError, ValueError) as e:
        return [], [f"cannot read the boot job's steps from {WORKFLOW}: {e}"]
    allow, aprob = load_allow(root)
    problems += aprob
    names = [s["name"] for s in steps] + [n for n, _ in EXTRA]
    for n in sorted(set(allow) - set(names)):
        problems.append(f"{ALLOW}: allow row names no step: {n}")
    dup = sorted({n for n in names if names.count(n) > 1})
    if dup:
        problems.append(f"duplicate step names: {dup}")
    rows = []
    for st in steps:
        name = st["name"]
        if name in allow:
            rows.append((name, "skip", allow[name]))
            continue
        kind, why = classify(st)
        if kind != "static":
            problems.append(f"step not runnable locally and not in {ALLOW}: {name} ({why})")
            continue
        cond = st.get("if")
        if cond is not None and cond not in KNOWN_IFS:
            problems.append(f"step has an if: this check cannot evaluate: {name} (if: {cond})")
            continue
        # Only CI (GITHUB_REF set) skips a main-only-skipped step; locally it always runs, so unpushed
        # commits on a local main are still checked.
        if not_on_main(cond) and os.environ.get("GITHUB_REF") == "refs/heads/main":
            rows.append((name, "cond-skip", f"if: {cond}"))
            continue
        rows.append((name, "run", (st["run"], st.get("env") or {})))
    for name, script in EXTRA:
        env = {}
        if name in NEEDS_WIKI:
            wiki = wiki_dir()
            if wiki is None:
                if name in allow:
                    rows.append((name, "skip", allow[name]))
                    changed = changed_specs(root)
                    if changed:
                        # CI has no Wiki copy: no red there, but a changed spec is said out loud (#1440).
                        print(f"::warning::{name}: {len(changed)} changed quest spec(s) not graded (no Wiki cache): "
                              + ", ".join(changed), flush=True)
                else:
                    problems.append(f"{name}: needs WIKI_CACHE and is not in {ALLOW}")
                continue
            env = {"WIKI_DIR": wiki}
        rows.append((name, "run", (script, env)))
    return rows, problems


def load_inputs(root, names):
    """{step name: [globs]}, [problems]. A row naming no step, or with no globs, is a problem."""
    out, problems = {}, []
    p = os.path.join(root, INPUTS)
    if not os.path.exists(p):
        return out, problems
    for k, line in enumerate(open(p, encoding="utf-8"), 1):
        line = line.rstrip("\r\n")
        if not line.strip() or line.startswith("#"):
            continue
        f = line.split("\t")
        globs = f[1].split() if len(f) > 1 else []
        if not globs:
            problems.append(f"{INPUTS}:{k}: inputs row without globs: {f[0]}")
        elif f[0] not in names:
            problems.append(f"{INPUTS}:{k}: inputs row names no step: {f[0]}")
        else:
            out[f[0]] = globs
    return out, problems


def matches(path, globs):
    """fnmatch, where `*` also crosses `/` (a glob can only match more, never less)."""
    return any(fnmatch.fnmatchcase(path, g) for g in globs)


def changed_files(root, base):
    """Paths changed vs BASE (merge base...HEAD), in the working tree, or untracked; None if git fails.
    --no-renames lists both sides of a move (a .sym moved away still triggers RUN_ALL); quotePath off
    keeps non-ASCII paths matchable."""
    out = set()
    for cmd in (["diff", "--no-renames", "--name-only", f"{base}...HEAD"], ["diff", "--no-renames", "--name-only", "HEAD"],
                ["ls-files", "--others", "--exclude-standard"]):
        r = subprocess.run(["git", "-c", "core.quotePath=false", "-C", root] + cmd, capture_output=True, text=True,
                           encoding="utf-8", errors="replace")
        if r.returncode != 0:
            return None
        out |= {p.strip() for p in r.stdout.splitlines() if p.strip()}
    return sorted(out)


def scope(rows, inputs, changed):
    """Rows with kind 'scoped' for run steps none of whose inputs changed. -> (rows, why_all or None)."""
    if changed is None:
        return rows, "the diff could not be read"
    trigger = next((p for p in changed if matches(p, RUN_ALL)), None)
    if trigger:
        return rows, f"{trigger} changed"
    out = []
    for name, kind, payload in rows:
        if kind == "run" and name in inputs and not any(matches(p, inputs[name]) for p in changed):
            out.append((name, "scoped", "no input changed"))
        else:
            out.append((name, kind, payload))
    return out, None


def find_bash():
    """An absolute path to bash: $LOCAL_CHECK_BASH, else (Windows) Git for Windows' bin/bash.exe found
    above git.exe, else `bash` on PATH. Never a bare "bash": on Windows that resolves to System32's WSL
    launcher before PATH, which runs the steps in another OS against the wrong git.
    Only a path that exists as a file counts. On Windows an MSYS path such as /usr/bin/bash (what
    check.sh's $BASH is when MSYS_NO_PATHCONV=1 stops Git Bash converting it) cannot be started by
    Windows Python, so it is passed over for Git's own bash.exe. None usable -> exit with what was tried."""
    cands, tried = [], []
    if os.environ.get("LOCAL_CHECK_BASH"):
        cands.append(os.environ["LOCAL_CHECK_BASH"])
    if os.name == "nt":
        git = shutil.which("git")
        d = os.path.dirname(git) if git else ""
        for _ in range(3):
            d = os.path.dirname(d)
            if d:
                cands.append(os.path.join(d, "bin", "bash.exe"))
    found = shutil.which("bash")
    if found and not (os.name == "nt" and "system32" in found.lower()):
        cands.append(found)
    for c in cands:
        if os.name == "nt" and c.startswith("/"):
            tried.append(f"{c} (an MSYS path Windows cannot start)")
        elif os.path.isfile(c) or (os.name == "nt" and os.path.isfile(c + ".exe")):
            return c
        else:
            tried.append(c)
    raise SystemExit("local_check: no usable bash found (tried: " + (", ".join(tried) or "nothing") +
                     "); set LOCAL_CHECK_BASH to bash's full path, e.g. C:/Program Files/Git/bin/bash.exe")


FEATURES = "tools/ci/features.toml"
SIGNAL_MAX = 20  # signal lines printed per step at most


def signals_of(root):
    """Every signal a static step makes that verify reads in job boot: features.toml's static-gates signals and every
    [fixtures] signal (not the boot row's: no static step makes them). An unreadable file gives none (verify then finds
    them missing: red, never a pass)."""
    try:
        import tomllib
        with open(os.path.join(root, FEATURES), "rb") as f:
            t = tomllib.load(f)
    except (OSError, ValueError, ImportError):
        return []
    feats = t.get("feature") or {}
    sig = list((feats.get("static-gates") or {}).get("signals") or [])
    sig += [v for v in (t.get("fixtures") or {}).values() if isinstance(v, str)]
    return sorted({s for s in sig if isinstance(s, str) and s.strip()})


def signal_lines(out, signals):
    """The lines of a green step's output that carry a signal verify reads (12-25: a short release's boot steps stand
    down on a twin, so verify reads them from the twin's boot-static log). The same matcher as verify_modes.signal_hit:
    "a|b" is either, and an echo line never counts."""
    hits = []
    for line in out.splitlines():
        t = line.strip()
        if t and "echo" not in t and any(x in t for s in signals for x in s.split("|")):
            hits.append(t)
    return hits[:SIGNAL_MAX]


def run_step(root, script, env):
    e = dict(os.environ)
    e.update({k: str(v) for k, v in env.items()})
    bash = find_bash()
    t = time.time()
    try:
        r = subprocess.run([bash, "--noprofile", "--norc", "-eo", "pipefail", "-c", PRELUDE + script],
                           cwd=root, env=e, capture_output=True, text=True, errors="replace", timeout=STEP_TIMEOUT)
        rc, out = r.returncode, (r.stdout or "") + (r.stderr or "")
    except subprocess.TimeoutExpired:
        rc, out = 124, f"timed out after {STEP_TIMEOUT}s"
    except OSError as ex:
        rc, out = 127, f"cannot start {bash}: {ex}"
    return rc, out, time.time() - t


def main(argv):
    root = os.path.abspath(argv[argv.index("--root") + 1]) if "--root" in argv else os.getcwd()
    if "--cache" in argv:
        why = prepare_cache(root)
        print(f"::error::game cache: {why}" if why else "GAME-CACHE complete")
        return 1 if why else 0
    t_wall = time.time()
    rows, problems = plan(root)
    names = {n for n, _, _ in rows}
    inputs, iprob = load_inputs(root, names)
    problems += iprob
    scoped_note = ""
    if "--changed" in argv:
        i = argv.index("--changed")
        base = argv[i + 1] if i + 1 < len(argv) and not argv[i + 1].startswith("--") else "origin/main"
        changed = changed_files(root, base)
        rows, why_all = scope(rows, inputs, changed)
        scoped_note = f" changed={'?' if changed is None else len(changed)} base={base}" + (
            f" all=[{why_all}]" if why_all else "")
    if "--list" in argv:
        for name, kind, payload in rows:
            print(f"LOCAL-CHECK-PLAN {kind} {name}" + (f"   [{payload}]" if kind != "run" else ""))
        for p in problems:
            print(f"LOCAL-CHECK UNCLASSIFIED {p}")
        print(f"LOCAL-CHECK-PLAN steps={len(rows)} unclassified={len(problems)}")
        return 1 if problems else 0
    t0, red, ran, skipped, nscoped = time.time(), 0, 0, 0, 0  # the total includes a first-run cache copy
    signals = signals_of(root)
    if "--no-cache" not in argv and any(k == "run" for _, k, _ in rows):
        why = prepare_cache(root)
        if why:
            problems.append(f"game cache: {why}")
            rows = []  # nothing runs without a valid cache: a partial cache is a red, not a pass
    for name, kind, payload in rows:
        if kind == "scoped":
            nscoped += 1
            print(f"LOCAL-CHECK SCOPED rc=- 0.0s {name}   [{payload}]", flush=True)
            continue
        if kind != "run":
            skipped += 1
            print(f"LOCAL-CHECK {'SKIP' if kind == 'skip' else 'COND-SKIP'} rc=- 0.0s {name}   [{payload}]", flush=True)
            continue
        rc, out, secs = run_step(root, *payload)
        ran += 1
        if rc:
            red += 1
            print(f"LOCAL-CHECK RED rc={rc} {secs:.1f}s {name}", flush=True)
            for line in out.rstrip().split("\n")[-15:]:
                print(f"    {line}")
        else:
            print(f"LOCAL-CHECK ok rc=0 {secs:.1f}s {name}", flush=True)
            for t in signal_lines(out, signals):
                print(f"LOCAL-CHECK-SIGNAL {name}: {t}", flush=True)
    for p in problems:
        print(f"LOCAL-CHECK UNCLASSIFIED {p}")
    total = time.time() - t0
    wall = time.time() - t_wall
    print(f"LOCAL-CHECK steps={ran + skipped + nscoped} ran={ran} red={red} skipped={skipped} scoped={nscoped} "
          f"unclassified={len(problems)} secs={total:.0f} wall={wall:.0f} budget={BUDGET}"
          + (" OVER" if wall > BUDGET else "") + scoped_note)
    return 1 if red or problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
