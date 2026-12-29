#!/usr/bin/env python3
"""Must-pass and must-fail cases for base_checks.py, and for the wiring that makes base come first."""
import os
import re
import subprocess
import sys
import tempfile
import textwrap

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import base_checks as b  # noqa: E402

GOOD = "QH-SEMANTIC quests=150 coord=0 meaning=0 trace=9 endstate=0 multivar=45\n"
SKRACH = "QH-SEMANTIC quests=150 coord=2 meaning=11 trace=0 endstate=2 multivar=45\n"  # f4cf72ff3


def wf(name):
    return open(os.path.join(HERE, "..", "..", ".github", "workflows", name), encoding="utf-8").read().replace("\r\n", "\n")


def job(text, name):
    m = re.search(rf"^  {name}:\n(.*?)(?=^  [\w-]+:\n|\Z)", text, re.M | re.S)
    return m.group(1) if m else ""


def needs(text, name):
    m = re.search(r"^    needs: (.*)$", job(text, name), re.M)
    return set(re.findall(r"[\w-]+", m.group(1))) if m else set()


def condition(text, name):
    m = re.search(r"^    if: (.*)$", job(text, name), re.M)
    return m.group(1).strip('"') if m else ""


def gate(ref, code, mode, base, full, integ, boot="success", reuse="", reused="success", errors=False):
    """Run rail-gate's own script on these results: does it pass? errors: (passed?, its ::error:: lines)."""
    script = textwrap.dedent(job(bb, "rail-gate").split("      - name: Rail gate\n")[1].split("        run: |\n")[1])
    env = dict(os.environ, SCOPE="success", CODE=code, BOOT=boot, MODE=mode, BASE=base, FULL=full, INTEG=integ, REF="refs/heads/" + ref,
               REUSE=reuse, REUSED=reused)
    r = subprocess.run([b.local_check.find_bash(), "-e", "-c", script], env=env, capture_output=True, text=True)
    return (r.returncode == 0, [x for x in r.stdout.splitlines() if x.startswith("::error::")]) if errors else r.returncode == 0


def ci_docs_only(event, files, base="good"):
    """core-ci.yml's own changed-files step on a made-up repo: does it call the PR docs-only (no build)?
    files: the paths the PR's commit adds; base: 'good', or 'bad' for a base sha git can't read."""
    script = textwrap.dedent(wf("core-ci.yml").split("      - name: Changed files\n")[1].split("        run: |\n", 1)[1]
                             .split("\n      - name:")[0])
    with tempfile.TemporaryDirectory() as d:
        def git(*a):
            return subprocess.run(["git", "-C", d, "-c", "user.name=t", "-c", "user.email=t@t", *a], capture_output=True, text=True,
                                  check=True).stdout.strip()
        git("init", "-q")
        open(os.path.join(d, "README.md"), "w").write("x\n")
        git("add", "-A")
        git("commit", "-q", "-m", "base")
        sha = git("rev-parse", "HEAD")
        for f in files:
            os.makedirs(os.path.dirname(os.path.join(d, f)) or d, exist_ok=True)
            open(os.path.join(d, f), "w").write("y\n")
        if files:
            git("add", "-A")
            git("commit", "-q", "-m", "change")
        out = os.path.join(d, "out.txt")
        env = dict(os.environ, EVENT=event, BASE_SHA=sha if base == "good" else "f" * 40, GITHUB_OUTPUT=out)
        r = subprocess.run([b.local_check.find_bash(), "-e", "-c", script], cwd=d, env=env, capture_output=True, text=True)
        return r.returncode == 0 and open(out).read().strip() == "docs=true"


GRAPH_BUILDS = {  # a made-up build: who compiles against api/combat?
    "api/combat": "",
    "api/testing": "api(projects.api.combat)",           # passes it on to every in-game test (the convention)
    "content/x": "implementation(projects.api.combat)",  # uses it directly
    "content/y": "implementation(projects.content.x)",   # uses x, which keeps combat to itself: not affected
    "content/w": "api(projects.api.combat)",             # passes it on ...
    "content/z": "implementation(projects.content.w)",   # ... so z compiles against it
    "content/q": "",                                     # in-game tests only: api/testing by the convention
    "content/u": "implementation(projects.content.y)",
}


def compile_graph(changed):
    has = {m + "/src/" + ("integration" if m == "content/q" else "test") for m in GRAPH_BUILDS}
    return b.compile_tasks(changed, lambda d: d.replace("\\", "/") in has, graph=b.module_graph(GRAPH_BUILDS, {"content/q"}))


_REAL = []


def real_graph():
    if not _REAL:
        root = os.path.join(HERE, "..", "..")
        builds = b.read_builds(root)
        _REAL.append(b.module_graph(builds, {m for m in builds if os.path.isdir(os.path.join(root, m, "src", "integration"))}))
    return _REAL[0]


def verdict(mode, static, unit, ingame):
    """Run base.yml's closing job on these results: does it pass?"""
    script = textwrap.dedent(job(base, "verdict").split("        run: |\n")[1])
    env = dict(os.environ, MODE=mode, STATIC=static, UNIT=unit, INGAME=ingame)
    return subprocess.run([b.local_check.find_bash(), "-e", "-c", script], env=env, capture_output=True).returncode == 0


def questlints(code, heavy=False, lint="progress_tests", where="tools/quest-check", **env):
    """questlints.sh in an empty tree whose only lint, progress_tests.py by default, exits with `code` -> (exit code, output). heavy: with
    a stand-in for rsmod-build-scripts/heavy.py beside the tree."""
    with tempfile.TemporaryDirectory() as outer:
        d = os.path.join(outer, "repo")
        if heavy:
            os.makedirs(os.path.join(outer, "rsmod-build-scripts"))
            with open(os.path.join(outer, "rsmod-build-scripts", "heavy.py"), "w", encoding="utf-8") as f:
                f.write("import os, subprocess, sys\nprint('HEAVY', *sys.argv[1:4], flush=True)\n"
                        "sys.exit(subprocess.run([os.environ['STUB_BASH'], *sys.argv[4:]], env=dict(os.environ, HEAVY_HELD='1')).returncode)\n")
        env = {**{k: v for k, v in os.environ.items() if k != "HEAVY_HELD"}, "STUB_BASH": b.local_check.find_bash(), **env}
        os.makedirs(os.path.join(d, where))
        if where != "tools/quest-check":  # a git checkout with an origin/main, as in CI
            for c in (["init", "-q"], ["-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "t"],
                      ["update-ref", "refs/remotes/origin/main", "HEAD"]):
                subprocess.run(["git", *c], cwd=d, check=True, capture_output=True)
        with open(os.path.join(d, f"{where}/{lint}.py"), "w", encoding="utf-8") as f:
            f.write(f"print('lint says {code}')\nraise SystemExit({code})\n")
        script = os.path.abspath(os.path.join(HERE, "../rail/questlints.sh")).replace(os.sep, "/")
        r = subprocess.run([b.local_check.find_bash(), script], cwd=d, capture_output=True, text=True, env=env)
        return r.returncode, r.stdout


SETUP = "uses: ./.github/actions/rsmod-install"
SHARED_CACHE = ("GRADLE_BUILD_ACTION_CACHE_KEY_JOB: build", "GRADLE_BUILD_ACTION_CACHE_KEY_JOB_INSTANCE: b8a35c2f917259958c9abe8f2ff1b5ff",
                "cache-read-only: true")


def own_downloads(name, text):
    """Jobs that set up RS Mod without the shared Gradle cache: each downloads every library, and Maven Central then refuses some."""
    jobs = re.findall(r"^  ([\w-]+):\n(.*?)(?=^  [\w-]+:\n|\Z)", text.split("\njobs:\n")[-1], re.M | re.S)
    return [f"{name}: {j}" for j, body in jobs
            if SETUP in body and not set(SHARED_CACHE) <= {x.strip() for x in body.splitlines()}]


def put_scripts(d):
    os.makedirs(os.path.join(d, "tools/ci"))
    for n in ("gradle_tests.sh", "gradle_retry.sh"):
        with open(os.path.join(HERE, n), encoding="utf-8") as f, open(os.path.join(d, "tools/ci", n), "w", encoding="utf-8", newline="\n") as g:
            g.write(f.read().replace("sleep $((45 * try))", "true"))
    os.makedirs(os.path.join(d, LOGS))
    with open(os.path.join(d, LOGS, "logback.novice.xml"), "w", encoding="utf-8") as f:
        f.write("novice")


LOGS = "server/logging/src/main/resources"


def logging_settings(own=None, there=True):
    """What the first Gradle call finds as logging settings. own: those already there; there: is the template? -> (exit, text)"""
    with tempfile.TemporaryDirectory() as d:
        put_scripts(d)
        if own:
            with open(os.path.join(d, LOGS, "logback.xml"), "w", encoding="utf-8") as f:
                f.write(own)
        if not there:
            os.remove(os.path.join(d, LOGS, "logback.novice.xml"))
        with open(os.path.join(d, "gradlew"), "w", encoding="utf-8", newline="\n") as f:
            f.write(f"#!/bin/bash\ncat {LOGS}/logback.xml\n")
        os.chmod(os.path.join(d, "gradlew"), 0o755)
        r = subprocess.run([b.local_check.find_bash(), "tools/ci/gradle_tests.sh", ":a:integration"], cwd=d,
                           env=dict(os.environ, RSMOD_INSTALL_WITH_TESTS="1"), capture_output=True, text=True)
    return r.returncode, "novice" in r.stdout, "own" in r.stdout


def one_call(gradlew, with_tests="1"):
    """gradle_tests.sh with a stand-in for gradlew -> (exit code, how often it was called, its first arguments)."""
    with tempfile.TemporaryDirectory() as d:
        put_scripts(d)
        with open(os.path.join(d, "gradlew"), "w", encoding="utf-8", newline="\n") as f:
            f.write("#!/bin/bash\necho \"$*\" >> calls\n" + gradlew)
        os.chmod(os.path.join(d, "gradlew"), 0o755)
        r = subprocess.run([b.local_check.find_bash(), "tools/ci/gradle_tests.sh", ":a:integration"], cwd=d,
                           env=dict(os.environ, RSMOD_INSTALL_WITH_TESTS=with_tests), capture_output=True, text=True)
        calls = open(os.path.join(d, "calls"), encoding="utf-8").read().splitlines() if os.path.exists(os.path.join(d, "calls")) else []
        path = os.path.join(d, ".data/with-tests.init.gradle")
        init = open(path, encoding="utf-8").read() if os.path.exists(path) else ""
    return r.returncode, len(calls), calls[0] if calls else "", init


def focused_command(modules, tests, game="false"):
    """What focused-integ.yml's own script hands to Gradle, run with a stand-in for gradlew that prints its arguments."""
    step = job(focused, "focused").split("- name: Run focused tests\n")[1].split("\n      - name:")[0]
    script = textwrap.dedent(step.split("        run: |\n")[1].split("\n\n")[0])
    with tempfile.TemporaryDirectory() as d:
        with open(os.path.join(d, "gradlew"), "w", encoding="utf-8", newline="\n") as f:
            f.write("#!/bin/bash\nprintf 'ARG %s\\n' \"$@\"\n")
        os.chmod(os.path.join(d, "gradlew"), 0o755)
        put_scripts(d)
        env = dict(os.environ, MODULES=modules, TESTS=tests, GAME=game, RSMOD_INSTALL_WITH_TESTS="1", RUNNER_TEMP=d.replace(os.sep, "/"))
        r = subprocess.run([b.local_check.find_bash(), "-e", "-c", script], cwd=d, env=env, capture_output=True, text=True)
    return [x[4:] for x in r.stdout.splitlines() if x.startswith("ARG ")]


PLAN3 = "LOCAL-CHECK-PLAN run A\nLOCAL-CHECK-PLAN run B\nLOCAL-CHECK-PLAN run C\nLOCAL-CHECK-PLAN skip D   [CI action]\n"
SUMMARY = "LOCAL-CHECK steps=4 ran={ran} red={red} skipped=1 scoped={scoped} unclassified={uncl} secs=1 wall=1 budget=60\n"
PREPUSH = open(os.path.join(HERE, "..", "rail", "prepush.sh"), encoding="utf-8").read()


def boot_static_run(verdict):
    """`base_checks.py boot-static` in a made-up checkout whose tools/ci/local_check.py plans 3 steps and runs them,
    one of them RED when verdict == "RED"; verdict == "rc": the counts all green but local_check exits 3
    -> (exit code, printed BOOT-STATIC RED?)."""
    red = 1 if verdict == "RED" else 0
    code = 3 if verdict == "rc" else red
    with tempfile.TemporaryDirectory() as d:
        os.makedirs(os.path.join(d, "tools", "ci"))
        with open(os.path.join(d, "tools", "ci", "local_check.py"), "w", encoding="utf-8") as f:
            f.write("import sys\n"
                    f"if '--list' in sys.argv:\n    print({PLAN3!r}, end='')\n    sys.exit(0)\n"
                    + ("print('LOCAL-CHECK RED rc=1 0.1s Quest check (static)')\n" if red else "")
                    + f"print({SUMMARY.format(ran=3, red=red, scoped=0, uncl=0)!r}, end='')\nsys.exit({code})\n")
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "base_checks.py"), "boot-static"], cwd=d,
                           capture_output=True, text=True)
    return r.returncode, "FOCUSED-BOOT-STATIC 3/3 RED" in r.stdout


BOOT_STATIC_JOB = """  boot-static:
    runs-on: ubuntu-latest
    timeout-minutes: 20
    permissions:
      contents: read
    defaults:
      run:
        shell: bash
    steps:
      - name: Checkout sources
        uses: actions/checkout@v4
        with:
          fetch-depth: 0
      - name: Tested tree
        run: echo "TESTED-TREE $(git rev-parse 'HEAD^{tree}')"
      - name: Game cache key
        id: keys
        uses: ./.github/actions/game-cache-keys
      - name: Restore downloaded game cache
        id: vanilla
        uses: actions/cache/restore@v4
        with:
          path: |
            .data/cache/vanilla
            .data/cache/xteas.json
          key: ${{ steps.keys.outputs.vanilla }}
      - name: Set up Java (no cached game cache)
        if: steps.vanilla.outputs.cache-hit != 'true'
        uses: actions/setup-java@v4
        with:
          java-version: '21'
          distribution: 'temurin'
      - name: Set up Gradle (no cached game cache)
        if: steps.vanilla.outputs.cache-hit != 'true'
        uses: gradle/actions/setup-gradle@ed408507eac070d1f99cc633dbcf757c94c7933a # v4.4.3
        env:
          GRADLE_BUILD_ACTION_CACHE_KEY_JOB: build
          GRADLE_BUILD_ACTION_CACHE_KEY_JOB_INSTANCE: b8a35c2f917259958c9abe8f2ff1b5ff
        with:
          validate-wrappers: true
          cache-read-only: true
      - name: Set up RS Mod (no cached game cache)
        if: steps.vanilla.outputs.cache-hit != 'true'
        uses: ./.github/actions/rsmod-install
      - name: Boot static steps
        run: python3 -I tools/ci/base_checks.py boot-static
"""


def bare_job(text, name):
    """A job's lines without comment lines or blank lines, as one text: any key, condition, permission or command added,
    taken away or changed shows as a difference (needs, if, || true, concurrency, contents: write, actions/cache, ...)."""
    m = re.search(rf"^  {re.escape(name)}:\n(?:(?:    .*|\s*)\n)*", text, re.M)
    return "" if not m else "".join(x + "\n" for x in m.group(0).splitlines() if x.strip() and not x.lstrip().startswith("#"))


FAKE_JAVA = """#!/bin/bash
# ktfmt stand-in: a copy holding "broken(" is a parse error; FAKE_JAVA=fail: java refuses its options, names no file.
[ "$FAKE_JAVA" = fail ] && { echo "Unrecognized option: --kotlinlang-style"; exit 1; }
rc=0
for a in "$@"; do case "$a" in *.kt) if grep -q 'broken(' "$a"; then echo "$a:3:12: error: Expecting ')'"; rc=1; fi ;; esac; done
exit $rc
"""


def prepush_case(files, base="base", dirty=False, job=True, java="ok"):
    """tools/rail/prepush.sh in a made-up repo: branch `base`, then one commit with `files`. dirty: an uncommitted change
    to a tracked file; job: HEAD's focused-integ.yml has a boot-static job; java: ok | fail | None (no ktfmt jar).
    -> (exit code, output)."""
    bash = b.local_check.find_bash()
    with tempfile.TemporaryDirectory() as d:
        repo, binp, gh = (os.path.join(d, x) for x in ("repo", "bin", "gh"))
        for p in (os.path.join(repo, ".github", "workflows"), os.path.join(repo, "tools", "lint"), binp):
            os.makedirs(p)
        with open(os.path.join(repo, ".github", "workflows", "focused-integ.yml"), "w", encoding="utf-8") as f:
            f.write("jobs:\n" + ("  boot-static:\n    runs-on: x\n" if job else "  static:\n    runs-on: x\n"))
        with open(os.path.join(HERE, "..", "lint", "import_scan.py"), encoding="utf-8") as s, \
                open(os.path.join(repo, "tools", "lint", "import_scan.py"), "w", encoding="utf-8") as t:
            t.write(s.read())
        with open(os.path.join(repo, "README"), "w", encoding="utf-8") as f:
            f.write("x\n")
        with open(os.path.join(binp, "java"), "w", encoding="utf-8", newline="\n") as f:
            f.write(FAKE_JAVA)
        with open(os.path.join(binp, "python"), "w", encoding="utf-8", newline="\n") as f:
            f.write(f'#!/bin/bash\nexec "{sys.executable.replace(os.sep, "/")}" "$@"\n')
        for x in ("java", "python"):  # Linux runs a stand-in on PATH only when it is executable (Windows does not ask)
            os.chmod(os.path.join(binp, x), 0o755)
        if java:
            os.makedirs(os.path.join(gh, "caches", "modules-2", "files-2.1", "com.facebook", "ktfmt", "0.53", "h"))
            open(os.path.join(gh, "caches", "modules-2", "files-2.1", "com.facebook", "ktfmt", "0.53", "h", "ktfmt-0.53.jar"), "w").close()
        git = ["git", "-C", repo, "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false"]
        subprocess.run(["git", "init", "-q", "-b", "base", repo], check=True)
        subprocess.run(git + ["add", "-A"], check=True)
        subprocess.run(git + ["commit", "-qm", "base"], check=True)
        subprocess.run(git + ["switch", "-qc", "work"], check=True)
        for path, text in files.items():
            os.makedirs(os.path.dirname(os.path.join(repo, path)), exist_ok=True)
            with open(os.path.join(repo, path), "w", encoding="utf-8") as f:
                f.write(text)
        subprocess.run(git + ["add", "-A"], check=True)
        subprocess.run(git + ["commit", "-qm", "work"], check=True)
        if dirty:
            with open(os.path.join(repo, "README"), "a", encoding="utf-8") as f:
                f.write("y\n")
        env = {**os.environ, "GRADLE_USER_HOME": gh.replace(os.sep, "/"), "FAKE_JAVA": java or "ok", "PATH": binp + os.pathsep + os.environ["PATH"]}
        script = f'PATH="{binp.replace(os.sep, "/")}:$PATH" exec bash "{os.path.join(HERE, "..", "rail", "prepush.sh").replace(os.sep, "/")}" {base}'
        r = subprocess.run([bash, "-c", script], cwd=repo, env=env, capture_output=True, text=True)
    return r.returncode, r.stdout + r.stderr


GOOD_KT = "package x\n\nfun good(): Int = 1\n"
BROKEN_KT = "package x\n\nfun broken( {\n"


def filters(args):
    """Gradle's reading of that command: a --tests belongs to the task before it -> {task: [patterns]}."""
    out, task = {}, None
    for i, a in enumerate(args):
        if a.startswith(":"):
            task = a
            out[task] = []
        elif a == "--tests":
            out.setdefault(task, []).append(args[i + 1])
    return out


XML = {  # what a focused run over these two modules leaves behind
    "content/bosses/build/test-results/integration/TEST-a.xml": '<testcase name="obor dies()" classname="org.rsmod.content.bosses.OborFightTest" time="1"/>',
    "content/quests/build/test-results/test/TEST-b.xml":
        '<testcase name="[1] 5" classname="org.rsmod.content.quests.GolemRulesTest"/>'
        '<testcase name="off()" classname="org.rsmod.content.quests.OffTest"><skipped/></testcase>',
}
BOTH = ":content:bosses:integration :content:quests:test"
SWITCHED_XML = {  # a quest run where StrictQuestReportTest is switched off, as in CI (STRICT_QUESTS unset)
    "content/quests/build/test-results/integration/TEST-g.xml":
        '<testcase name="golem()" classname="org.rsmod.content.quests.playthrough.GolemFightTest" time="1"/>',
    "content/quests/build/test-results/integration/TEST-org.rsmod.content.quests.playthrough.StrictQuestReportTest.xml":
        '<testcase name="strict quest report(GameTestState)" classname="org.rsmod.content.quests.playthrough.StrictQuestReportTest"'
        ' time="0.007"><skipped/></testcase>',
}


def ran(modules, tests, xml=None, count="1"):
    """focused-integ.yml's "Tests actually ran" step on made-up results -> (passed?, output). count: the run's parts."""
    step = job(focused, "focused").split("- name: Tests actually ran\n")[1].split("\n      - name:")[0]
    script = textwrap.dedent(step.split("        run: |\n")[1].split("\n\n")[0])
    with tempfile.TemporaryDirectory() as d:
        for path, cases in (XML if xml is None else xml).items():
            os.makedirs(os.path.dirname(os.path.join(d, path)), exist_ok=True)
            with open(os.path.join(d, path), "w", encoding="utf-8") as f:
                f.write(f"<testsuite>{cases}</testsuite>")
        with open(os.path.join(d, "python3"), "w", encoding="utf-8", newline="\n") as f:  # this Python, this checkout's tools
            f.write(f"""#!/bin/bash\nexec "{sys.executable.replace(os.sep, "/")}" -I "{HERE.replace(os.sep, "/")}/base_checks.py" "${{@:3}}"\n""")
        os.chmod(os.path.join(d, "python3"), 0o755)
        env = dict(os.environ, MODULES=modules, TESTS=tests, COUNT=count)
        r = subprocess.run([b.local_check.find_bash(), "-e", "-c", 'PATH="$PWD:$PATH"\n' + script], cwd=d, env=env, capture_output=True, text=True)
    return r.returncode == 0, r.stdout + r.stderr


def merged_ran(modules, tests, xml):
    """`merge`'s check on the parts' results under one folder (as download-artifact merges them) -> passed?"""
    with tempfile.TemporaryDirectory() as d:
        for path, cases in xml.items():
            os.makedirs(os.path.dirname(os.path.join(d, "parts", path)), exist_ok=True)
            with open(os.path.join(d, "parts", path), "w", encoding="utf-8") as f:
                f.write(f"<testsuite>{cases}</testsuite>")
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "base_checks.py"), "ran", modules, tests, os.path.join(d, "parts")],
                           capture_output=True, text=True)
    return r.returncode == 0


TIMES = {"Long": 200.0, "Mid": 120.0, "Short": 30.0, "Tiny": 5.0}


REAL = os.path.join(HERE, "fixtures", "focused_51518701506")  # run 51518701506 (12-24): one class in two parts


def real_split():
    """The run's split inputs and the parts the old split made -> (modules, tests, [parts])."""
    rows = dict(x.rstrip("\n").split("\t", 1) for x in open(os.path.join(REAL, "split.tsv"), encoding="utf-8") if not x.startswith("#"))
    return rows["modules"], rows["tests"], [rows[f"part{i}"] for i in range(1, 4)]


def real_copy(n):
    """The run's own copy, LF as GitHub wrote it: a CRLF checkout (the laptop's ticket copy) folds back to the same bytes
    (12-24 review: a length check went red there)."""
    with open(os.path.join(REAL, f"part{n}_QuestGatedTransportsTest.xml"), "rb") as f:
        return f.read().replace(b"\r\n", b"\n")


QGT = "content/quests/build/test-results/integration/TEST-org.rsmod.content.quests.framework.test.QuestGatedTransportsTest.xml"
GT = "content/generic/generic-locs/build/test-results/integration/TEST-org.rsmod.content.generic.locs.transports.test.GatedTransportsTest.xml"
SHA = "8525de5e265cfa751dd2e7a7c730be19512fc813"
GREEN = b'<testsuite><testcase classname="org.x.A" name="a"/></testsuite>'
RED = b'<testsuite><testcase classname="org.x.A" name="a"><failure message="no"/></testcase></testsuite>'


ERR = b'<testsuite><testcase classname="org.x.A" name="a"><error message="boom"/></testcase></testsuite>'
LT = {"Long": 300, "XLong": 300, "Mid": 300}  # the review's times: *Long and *XLong are one group


def suite(*names, skip=False):
    return ("<testsuite>" + "".join(f'<testcase classname="org.x.A" name="{n}">' + ("<skipped/>" if skip else "") + "</testcase>"
                                    for n in names) + "</testsuite>").encode()


A3, A4 = suite("a", "b", "c"), suite("a", "b", "c", "d")


def overwritten():
    """The one-folder merge's file: the 10103-byte copy, then the 2270-byte one written over its start (run 51518701506)."""
    short, long_ = real_copy(2), real_copy(3)
    return short + long_[len(short):]


def merge_case(parts, count=None, attempt=None, dst_has=None, cli=False):
    """merge_parts on part folders {folder: {path: bytes}} -> (problems, lines, {path: bytes} merged). cli: through main()."""
    with tempfile.TemporaryDirectory() as d:
        for folder, files in parts.items():
            for path, data in files.items():
                p = os.path.join(d, "src", folder, *path.split("/"))
                os.makedirs(os.path.dirname(p), exist_ok=True)
                with open(p, "wb") as f:
                    f.write(data)
        dst = os.path.join(d, "dst")
        if dst_has:
            os.makedirs(dst)
            with open(os.path.join(dst, "x"), "w") as f:
                f.write("x")
        if cli:
            args = [os.path.join(d, "src"), dst] + ([str(count), str(attempt)] if count is not None else [])
            r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "base_checks.py"), "merge-parts", *args],
                               capture_output=True, text=True)
            errs = [x for x in r.stdout.splitlines() if x.startswith("::error::")]
            # 12-24 review: the workflow reads the exit code alone: red is exit 1 with an ::error:: line, green exit 0 with none
            bad = errs + ([f"exit {r.returncode}, not 1"] if errs and r.returncode != 1 else [])
            bad = bad or ([f"exit {r.returncode} with no ::error:: line"] if r.returncode else [])
            lines = [x for x in r.stdout.splitlines() if not x.startswith("::error::")] + [f"EXIT {r.returncode}"]
        else:
            bad, lines = b.merge_parts(os.path.join(d, "src"), dst, count, attempt)
        got = {}
        for dirpath, _dirs, files in os.walk(dst):
            for fn in files:
                p = os.path.join(dirpath, fn)
                with open(p, "rb") as f:
                    got[os.path.relpath(p, dst).replace(os.sep, "/")] = f.read()
    return bad, lines, got


def part(a, n):
    return f"focused-part-xml-{SHA}-{a}-{n}"


def real_parts():
    """The run's two copies under parts 2 and 3, plus GatedTransportsTest (part 2) and a part 1 report."""
    return {part(1, 1): {"content/a/build/test-results/integration/TEST-org.x.A.xml": GREEN},
            part(1, 2): {QGT: real_copy(2), GT: GREEN}, part(1, 3): {QGT: real_copy(3)}}


def ran_on(modules, tests, files):
    """base_checks.py ran on a merged folder {path: bytes} -> passed?"""
    with tempfile.TemporaryDirectory() as d:
        for path, data in files.items():
            p = os.path.join(d, *path.split("/"))
            os.makedirs(os.path.dirname(p), exist_ok=True)
            with open(p, "wb") as f:
                f.write(data)
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "base_checks.py"), "ran", modules, tests, d],
                           capture_output=True, text=True)
    return r.returncode == 0


def split_merge_cases():
    mods, tests, old = real_split()
    times = b.test_times()
    new = b.split_parts(mods, tests, times)
    where = {x: i for i, p in enumerate(new) for x in p.split(",")}
    bad_ow, _l, _g = merge_case({part(1, 1): {QGT: overwritten()}}, 1, 1)
    dup_bad, dup_lines, dup_got = merge_case(real_parts(), 3, 1)
    red_bad, _rl, red_got = merge_case({part(1, 1): {"r/TEST-org.x.A.xml": GREEN}, part(1, 2): {"r/TEST-org.x.A.xml": RED}}, 2, 1)
    red2_bad, _r2, red2_got = merge_case({part(1, 1): {"r/TEST-org.x.A.xml": RED}, part(1, 2): {"r/TEST-org.x.A.xml": GREEN}}, 2, 1)
    return [
        ("split (12-24, run 51518701506): the real inputs (122 patterns) keep *GatedTransportsTest and"
         " *QuestGatedTransportsTest in one part; still 3 parts, none empty, the split check clean",
         len(new) == 3 and all(new) and where["*GatedTransportsTest"] == where["*QuestGatedTransportsTest"]
         and not b.parts_problems(tests, new, times)),
        ("split must-fail (12-24): the parts the old split made for that run are refused, naming the two patterns",
         (lambda bad: len(bad) == 1 and "*GatedTransportsTest (part 2)" in bad[0] and "*QuestGatedTransportsTest (part 3)" in bad[0])(
             b.parts_problems(tests, old, times))),
        ("split: overlaps: a suffix that selects the longer name, `pkg.Name` and `*Name`, a method or inner star (can't"
         " tell: overlaps); two distinct names don't",
         [b.overlaps(*x, times) for x in (("*GatedTransportsTest", "*QuestGatedTransportsTest"), ("org.x.Long", "*Long"),
                                         ("*Long*.one test", "*Mid*"), ("*Lo*ng", "*Mid"), ("*Long", "*Mid"),
                                         ("*QuestGatedTransportsTest", "*GatedTransportsTest"))]
         == [True, True, True, True, False, True]),
        ("split: overlapping patterns go to one part even when the times would deal them apart; the rest still split",
         (lambda p: len(p) == 3 and any("*Long" in x.split(",") and "*XLong" in x.split(",") for x in p)
          and not b.parts_problems("*Long,*XLong,*Mid,*Short", p, {"Long": 200, "XLong": 200, "Mid": 200, "Short": 200}))(
             b.split_parts(":a:integration", "*Long,*XLong,*Mid,*Short", {"Long": 200, "XLong": 200, "Mid": 200, "Short": 200}))),
        ("split: overlaps through a class only the run knows (neither pattern's own name is selected by the other)",
         b.overlaps("*Gated*", "*Transports*", {"QuestGatedTransportsTest": 1}) and not b.overlaps("*Gated*", "*Transports*", {})),
        ("split: overlap groups chain: *XBar and *YBar never share a class, but each shares one with *Bar: one group",
         b.overlap_groups(["*XBar", "*YBar", "*Bar"]) == [["*XBar", "*YBar", "*Bar"]]),
        ("split: all patterns overlapping (one group): one part, not an empty one",
         b.split_parts(":a:integration", "*Long,*XLong,*XXLong", {"Long": 300, "XLong": 300, "XXLong": 300}) == ["*Long,*XLong,*XXLong"]),
        ("merge must-fail (12-24): the one-folder merge's file (the 2270-byte copy over the 10103-byte one) is not"
         " silently accepted: red, named not well-formed",
         (len(real_copy(2)), len(real_copy(3))) == (2270, 10103) and overwritten()[:len(real_copy(2))] == real_copy(2) and overwritten()[len(real_copy(2)):] == real_copy(3)[len(real_copy(2)):]
         and any(QGT in x and "not well-formed" in x for x in bad_ow)),
        ("merge (12-24): the run's real artifacts: each copy whole, QuestGatedTransportsTest counted once, green; the kept"
         " copy parses and `ran` passes on the merged folder",
         not dup_bad and any(x.startswith(f"FOCUSED-DUP {QGT} parts={part(1, 2)},{part(1, 3)} tests=4,4 red=none") for x in dup_lines)
         and any("reports=3 copies=4 dups=1 bad=0" in x for x in dup_lines) and dup_got.get(QGT) in (real_copy(2), real_copy(3))
         and ran_on(":content:quests:integration :content:generic:generic-locs:integration",
                    "*GatedTransportsTest,*QuestGatedTransportsTest", dup_got)),
        ("merge: the same class in two parts, one copy red: red, and the red copy is the one kept (either order)",
         bool(red_bad) and bool(red2_bad) and red_got["r/TEST-org.x.A.xml"] == RED and red2_got["r/TEST-org.x.A.xml"] == RED),
        ("merge (12-24, job 159221928003): a merge-only rerun (attempt 2) finds attempt 1's parts; mixed attempts take each"
         " part's newest (attempt 2's part 2, not attempt 1's); a later attempt's folder is not read",
         (lambda a, m, c: not a[0] and any("1=1 2=1 3=1" in x for x in a[1])
          and not m[0] and any("1=1 2=2 3=1" in x for x in m[1]) and m[2]["r/TEST-org.x.A.xml"] == GREEN.replace(b'"a"', b'"new"')
          and not c[0] and c[2] == {"r/TEST-org.x.A.xml": GREEN})(
             merge_case({part(1, n): {f"r{n}/TEST-org.x.A{n}.xml": GREEN} for n in (1, 2, 3)}, 3, 2),
             merge_case({part(1, 1): {"r1/TEST-org.x.B.xml": GREEN}, part(1, 2): {"r/TEST-org.x.A.xml": GREEN},
                         part(2, 2): {"r/TEST-org.x.A.xml": GREEN.replace(b'"a"', b'"new"')},
                         part(1, 3): {"r3/TEST-org.x.C.xml": GREEN}}, 3, 2),
             merge_case({part(1, 1): {"r/TEST-org.x.A.xml": GREEN}, part(3, 1): {"r/TEST-org.x.A.xml": RED}}, 1, 2))),
        ("merge must-fail: a part missing from every attempt, a part over the count, a folder of another name, zero part"
         " folders, a merge folder already holding files",
         all(bad for bad, _l, _g in (
             merge_case({part(1, 1): {"a/TEST-x.xml": GREEN}, part(1, 3): {"a/TEST-y.xml": GREEN}}, 3, 1),
             merge_case({part(1, n): {f"a/TEST-x{n}.xml": GREEN} for n in (1, 2, 3)}, 2, 1),
             merge_case({part(1, 1): {"a/TEST-x.xml": GREEN}, "other": {"a/TEST-y.xml": GREEN}}, 1, 1),
             merge_case({}, 2, 1),
             merge_case({part(1, 1): {"a/TEST-x.xml": GREEN}}, 1, 1, dst_has=True)))),
        ("merge: through main(): the real artifacts green, exit 0, with the FOCUSED-DUP line; the overwritten file, count and"
         " attempt not numbers, a part missing, an attempt not yet made, no count at all: each red with exit 1 exactly",
         (lambda g, reds: not g[0] and "EXIT 0" in g[1] and any(x.startswith("FOCUSED-DUP ") for x in g[1])
          and all(r[0] and "EXIT 1" in r[1] and all(not x.startswith("exit ") for x in r[0]) for r in reds))(
             merge_case(real_parts(), 3, 1, cli=True),
             [merge_case({part(1, 1): {QGT: overwritten()}}, 1, 1, cli=True), merge_case(real_parts(), "three", 1, cli=True),
              merge_case(real_parts(), 3, "x", cli=True), merge_case(real_parts(), 4, 1, cli=True),
              merge_case({part(2, 1): {"a/TEST-x.xml": GREEN}}, 1, 1, cli=True),
              merge_case(real_parts(), None, None, cli=True)])),
        ("merge must-fail (12-24 review): two green copies that disagree on what ran: 3 tests against 4 (either order),"
         " other test names, all skipped behind a copy that ran: each red, naming both counts",
         (lambda cases: all(any("disagree" in x and "3 tests" in x and "4 tests" in x for x in cases[i][0]) for i in (0, 1))
          and all(any("disagree" in x for x in c[0]) for c in cases[2:]))(
             [merge_case({part(1, 1): {"r/TEST-org.x.A.xml": A3}, part(1, 2): {"r/TEST-org.x.A.xml": A4}}, 2, 1),
              merge_case({part(1, 1): {"r/TEST-org.x.A.xml": A4}, part(1, 2): {"r/TEST-org.x.A.xml": A3}}, 2, 1),
              merge_case({part(1, 1): {"r/TEST-org.x.A.xml": suite("x1", "x2")}, part(1, 2): {"r/TEST-org.x.A.xml": suite("y1", "y2")}}, 2, 1),
              merge_case({part(1, 1): {"r/TEST-org.x.A.xml": suite("a", "b")}, part(1, 2): {"r/TEST-org.x.A.xml": suite("a", "b", skip=True)}}, 2, 1),
              # the same test names under another class (12-24 delta review: the class name alone was never compared)
              merge_case({part(1, 1): {"r/TEST-org.x.A.xml": suite("a", "b")},
                          part(1, 2): {"r/TEST-org.x.A.xml": suite("a", "b").replace(b"org.x.A", b"org.x.B")}}, 2, 1)])),
        ("merge: copies that agree but differ in output (the run's real two, 2270 and 10103 bytes) are one class counted once:"
         " the DUP line gives each copy's count, 4 and 4",
         any(f"tests=4,4 red=none" in x for x in dup_lines)),
        ("merge must-fail: an <error> copy of a duplicate is red like a <failure> one, and is the copy kept (a single red"
         " copy is judged by `ran`, as before)",
         (lambda r: any("red in" in x for x in r[0]) and r[2]["r/TEST-org.x.A.xml"] == ERR)(
             merge_case({part(1, 1): {"r/TEST-org.x.A.xml": GREEN}, part(1, 2): {"r/TEST-org.x.A.xml": ERR}}, 2, 1))),
        ("merge (CRLF checkout): copies with CRLF line ends parse and agree with the LF ones: green, counted once",
         (lambda r: not r[0] and any("tests=4,4" in x for x in r[1]))(
             merge_case({part(1, 1): {QGT: real_copy(2).replace(b"\n", b"\r\n")}, part(1, 2): {QGT: real_copy(3)}}, 2, 1))),
        ("split (12-24 review): one group, the input as given: spaces, a trailing comma, a repeat; the split check clean",
         [(lambda t: (b.split_parts(":a:integration", t, LT), b.parts_problems(t, b.split_parts(":a:integration", t, LT), LT)))(t)
          for t in ("*Long, *XLong", "*Long,*XLong,", "*Long,*XLong,*Long")]
         == [(["*Long, *XLong"], []), (["*Long,*XLong,"], []), (["*Long,*XLong,*Long"], [])]),
        ("split (12-24 review S2): a star and a lower-case name is a method pattern: it can't be told, so it overlaps",
         b.selects(["*shouldWalk", "*FooTest"])["*shouldWalk"] is None and b.overlaps("*shouldWalk", "*FooTest")),
        ("split (S3): a pattern whose classes can't be told is named on stderr, not on the job's output",
         (lambda r: r.returncode == 0 and "SPLIT-UNREAD *Long*.one test" in r.stderr and "SPLIT-UNREAD" not in r.stdout)(
             subprocess.run([sys.executable, "-I", "-c", "import sys; sys.path.insert(0, sys.argv[1]); import base_checks as b;"
                             " b.test_times = lambda: {'Long': 300, 'Mid': 300};"
                             " sys.exit(b.main(['split', ':a:integration', '*Long*.one test,*Mid*']))", HERE],
                            capture_output=True, text=True))),
        ("split: on equal time the tie goes to the part with fewer patterns, a group of two counting two: *D joins *C,"
         " not the *B,*XB group",
         b.split_parts(":a:integration", "*A,*B,*XB,*C,*D", {"A": 500, "B": 0, "XB": 0, "C": 0, "D": 0})
         == ["*A", "*B,*XB", "*C,*D"]),
    ]


SPLIT_MERGE_CASES = split_merge_cases()


def refused(name, modules, tests, xml=None):
    """The step is red and its error names `name`."""
    ok, out = ran(modules, tests, xml)
    return not ok and any(x.startswith("::error::") and name in x for x in out.splitlines())


def affected(changed):
    """affected_tests.py on a small made-up repository in which only `changed` differs from the base -> {task: [classes]}."""
    quests, tests = b.QUESTS + "/src/main/kotlin/org/rsmod/content/quests/", b.PLAYTHROUGHS
    files = {
        "content/bosses/specs/flambeed.toml": 'key = "flambeed"\n',
        "content/bosses/specs/obor.toml": 'key = "obor"\n',
        "content/bosses/specs/SCHEMA.md": "words\n",
        "content/bosses/src/main/kotlin/Engine.kt": "package org.rsmod.content.bosses.toolkit\n",
        "content/bosses/src/integration/kotlin/OborFightTest.kt": "package org.rsmod.content.bosses\nclass OborFightTest {\n    @Test\n    fun works() {}\n}\n",
        quests + "finale/Flambeed.kt": 'package org.rsmod.content.quests.finale\nval fight = QuestBossFight("flambeed")\n',
        quests + "golem/Golem.kt": "package org.rsmod.content.quests.golem\n",
        tests + "FinaleTest.kt": "package org.rsmod.content.quests.playthrough\nimport org.rsmod.content.quests.finale.Flambeed\nclass FinaleTest {\n    @Test\n    fun works() {}\n}\n",
        tests + "GolemTest.kt": "package org.rsmod.content.quests.playthrough\nimport org.rsmod.content.quests.golem.Golem\nclass GolemTest {\n    @Test\n    fun works() {}\n}\n",
    }
    with tempfile.TemporaryDirectory() as d:
        def git(*a):
            subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "-c", "core.autocrlf=false", *a],
                           cwd=d, check=True, capture_output=True)

        def write(path, text):
            os.makedirs(os.path.dirname(os.path.join(d, path)), exist_ok=True)
            with open(os.path.join(d, path), "w", encoding="utf-8", newline="\n") as f:
                f.write(text)

        for path, text in files.items():
            write(path, text)
        git("init", "-q", "-b", "base")
        git("add", "-A")
        git("commit", "-q", "-m", "base")
        git("checkout", "-q", "-b", "work")
        write(changed, files[changed] + "# changed\n")
        git("commit", "-q", "-a", "-m", "change")
        subprocess.run([sys.executable, "-I", os.path.join(HERE, "affected_tests.py"), "base"], cwd=d, check=True, capture_output=True)
        with open(os.path.join(d, ".data/ci/affected-tests.txt"), encoding="utf-8") as f:
            return {x.split()[0]: [c.split(".")[-1] for c in x.split()[2::2]] for x in f if x.strip()}


S, K, F, C = "success", "skipped", "failure", "cancelled"
BASE_USES = "    uses: ./.github/workflows/base.yml"
Q = ["org.rsmod.content.quests.playthrough." + c + "PlaythroughTest" for c in ("Biohazard", "RfdSkrach", "DemonSlayer", "Dwarf", "Golem", "Haunted", "Priest")]
has = {"api/player", "content/skills/cooking"}.__contains__
row = ["content/quests/src/integration/kotlin/x/FooTest.kt", "x.FooTest", "MISSING", "0"]
slow = ["content/quests/src/integration/kotlin/x/InterruptionTest.kt", "x.InterruptionTest", "MISSING", "0"]
far = ["content/bosses/src/integration/kotlin/x/BarTest.kt", "x.BarTest", "MISSING", "0"]
def want_foo():
    """What `split :a:integration *Foo*` must print on this checkout: must_pick.tsv's additions for its own diff. Needs a
    git checkout with origin/main (it says so, never a traceback)."""
    try:
        changed = b.must_changed()
    except (OSError, subprocess.CalledProcessError) as e:
        return ("this case needs a git checkout with origin/main, and here git can't diff origin/main...HEAD: "
                + ((getattr(e, "stderr", "") or str(e)).strip()[-120:]), "")
    return b.must_add(":a:integration", "*Foo*", changed, b.must_rows(open(b.MUST_PICK, encoding="utf-8").read())[0],
                      b.test_task)[:2]


WANT_FOO = want_foo()
if WANT_FOO[0].startswith("this case needs"):
    print("NOTE " + WANT_FOO[0])


bb, full, strict, focused, base = (wf(x) for x in ("batch-boot.yml", "nightly-ci.yml", "strict-quests.yml", "focused-integ.yml", "base.yml"))
WORKFLOWS = {n: wf(n) for n in sorted(os.listdir(os.path.join(HERE, "..", "..", ".github", "workflows"))) if n.endswith((".yml", ".yaml"))}
CASES = [
    ("rail-gate (12-23): every failed row in one list before it is red; a pass prints none",
     [gate("feat/x", "true", "full", "failure", "skipped", "skipped", "failure", errors=True),
      gate("integ/r", "true", "short", "success", "failure", "skipped", "skipped", "51", "failure", errors=True),
      gate("feat/x", "true", "full", "success", "success", "skipped", errors=True)] == [
         (False, ["::error::rail-gate: boot failure", "::error::rail-gate: mode=full: base failure, not success",
                  "::error::rail-gate: mode=full: full skipped, not success"]),
         (False, ["::error::rail-gate: reused failure, boot skipped, base success", "::error::rail-gate: full failure, integ skipped"]),
         (True, [])]),
    # release-10min part 3 (12-23): a release commit boots early; its short release run may reuse that
    ("rail-gate: an early run (early/**) passes with boot and base; a reuse only on a short release, boot and base skipped", [
        gate("early/x", "true", "early", "success", "skipped", "skipped"), gate("early/x", "true", "early", "skipped", "skipped", "skipped"),
        gate("integ/r", "true", "short", "skipped", "skipped", "skipped", "skipped", "51", "success"),
        gate("integ/r", "true", "short", "skipped", "skipped", "skipped", "skipped", "51", "failure"),
        gate("integ/r", "true", "short", "success", "skipped", "skipped", "skipped", "51", "success"),
        gate("integ/r", "true", "short", "skipped", "skipped", "skipped", "success", "51", "success"),
        gate("integ/r", "true", "affected", "skipped", "skipped", "skipped", "skipped", "51", "success"),
        gate("item/x", "true", "short", "skipped", "skipped", "skipped", "skipped", "51", "success"),
        gate("integ/r", "true", "short", "success", "skipped", "skipped", "success", "", "skipped"),
        gate("integ/r", "true", "short", "success", "skipped", "skipped", "success", "", "failure"),
        gate("integ/r", "true", "short", "success", "skipped", "skipped")]
     == [True, False, True, False, False, False, False, False, False, False, True] and not gate("feat/x", "true", "early", "success", "skipped", "skipped")),
    ("CI (12-23, build is required): a docs-only PR skips the build; code, a push, an empty diff or an unreadable base: real build",
     [ci_docs_only("pull_request", ["docs/a.txt", "x/notes.md"]), ci_docs_only("pull_request", ["docs/a.txt", "src/A.kt"]),
      ci_docs_only("push", ["docs/a.txt"]), ci_docs_only("pull_request", []), ci_docs_only("pull_request", ["a.md"], base="bad")]
     == [True, False, False, False, False]),
    ("CI wiring: no paths-ignore; every build step waits on the changed-files answer; konsist and doc tests off the PR path,"
     " each its own step, on main's push and the daily run",
     "paths-ignore:" not in WORKFLOWS["core-ci.yml"] and "schedule:" not in WORKFLOWS["core-ci.yml"] and "schedule:" in WORKFLOWS["meta-daily.yml"]
     and "konsistTest --rerun --continue" in WORKFLOWS["meta-daily.yml"] and "workflow_call" not in WORKFLOWS["meta-daily.yml"]
     and "meta:" not in WORKFLOWS["nightly-ci.yml"]
     and all(f"      - name: {n}\n        if: steps.changed.outputs.docs != 'true'" in WORKFLOWS["core-ci.yml"]
             for n in ("Set up Java", "Set up Gradle", "Build with Gradle Wrapper", "Run Unit Tests"))
     and all(f"      - name: {n}\n        if: github.event_name != 'pull_request'\n        continue-on-error: true\n"
             f"        timeout-minutes: {m}\n        run: ./gradlew {t}"
             in WORKFLOWS["core-ci.yml"] for n, m, t in (("Konsist tests (report only)", 20, ":api:meta:konsistTest --rerun --continue --console=plain"),
                                                         ("Doc tests (report only)", 10, "docTest --continue --console=plain")))
     and "if: always()\n" not in WORKFLOWS["core-ci.yml"]),
    ("CI wiring (12-24, run 51528088644): the build job has a bound, so a hung step can't hold main's CI for 6 h",
     re.search(r"^  build:\n(?:.*\n)*?    timeout-minutes: (\d+)\n", WORKFLOWS["core-ci.yml"], re.M) is not None
     and int(re.search(r"^  build:\n(?:.*\n)*?    timeout-minutes: (\d+)\n", WORKFLOWS["core-ci.yml"], re.M).group(1)) <= 60
     and WORKFLOWS["core-ci.yml"].index("    timeout-minutes:") < WORKFLOWS["core-ci.yml"].index("    steps:")),
    ("CI wiring (release-reuse): a PR asks main's tree_reuse.py ci; a reuse skips every gradle step and summary; main's"
     " push also compiles the in-game tests for the cache; base / unit runs the very command tree_reuse.py looks for",
     "if: github.event_name == 'pull_request' && steps.changed.outputs.docs != 'true'" in WORKFLOWS["core-ci.yml"]
     and 'python3 -I "$main_ci/tools/ci/tree_reuse.py" ci "$HEAD_SHA" "$EVENT" >> "$GITHUB_OUTPUT"' in WORKFLOWS["core-ci.yml"]
     and "git archive origin/main tools/ci" in WORKFLOWS["core-ci.yml"]
     and WORKFLOWS["core-ci.yml"].count("steps.changed.outputs.docs != 'true' && steps.reuse.outputs.reuse == ''") == 8
     and all(f"      - name: {n}\n        if: steps.changed.outputs.docs != 'true' && steps.reuse.outputs.reuse == ''\n"
             in WORKFLOWS["core-ci.yml"] for n in ("Set up Java", "Set up Gradle", "Build with Gradle Wrapper", "Run Unit Tests"))
     and "      - name: Compile the in-game tests (cache)\n        if: github.event_name == 'push'\n        continue-on-error: true\n"
         "        run: ./gradlew integrationClasses --continue --console=plain" in WORKFLOWS["core-ci.yml"]
     and __import__("tree_reuse").UNIT_CMD + " --console=plain 2>&1 | tee unit.log" in WORKFLOWS["base.yml"]),
    ("rail-gate (release-reuse): main may reuse the release run of its tree, boot and base skipped; not with another mode",
     [gate("main", "true", "main", "skipped", "skipped", "skipped", "skipped", "77", "success"),
      gate("main", "true", "main", "skipped", "skipped", "skipped", "success", "77", "success"),
      gate("main", "true", "main", "skipped", "skipped", "skipped", "skipped", "77", "failure"),
      gate("main", "true", "full", "skipped", "skipped", "skipped", "skipped", "77", "success"),
      gate("main", "true", "main", "skipped", "skipped", "skipped", "success")] == [True, False, False, False, True]),
    ("wiring (release-reuse): main asks tree_reuse.py only on a push of mode main, copies R's install under its own name,"
     " says REUSED-TREE, and rail-gate asks again",
     "if: github.event_name == 'push' && github.ref == 'refs/heads/main' && steps.plan.outputs.mode == 'main'" in job(bb, "scope")
     and 'tools/ci/tree_reuse.py find "$GITHUB_SHA" >> "$GITHUB_OUTPUT"' in job(bb, "scope")
     and "reuse: ${{ steps.reuse.outputs.reuse || steps.tree.outputs.reuse }}" in job(bb, "scope")
     and "reuse_sha: ${{ steps.tree.outputs.reuse_sha || github.sha }}" in job(bb, "scope")
     and "name: server-install-${{ needs.scope.outputs.reuse_sha }}" in job(bb, "reused")
     and 'echo "REUSED-TREE run=$REUSE sha=$REUSE_SHA"' in job(bb, "reused")
     and 'tools/ci/tree_reuse.py check "$GITHUB_SHA" "$REUSE"' in job(bb, "rail-gate")
     and "needs.scope.outputs.reuse != '' && github.ref == 'refs/heads/main'" in job(bb, "rail-gate")),
    ("wiring: an early run boots and runs base without in-game tests; only a short release reuses one, checked again at the end",
     condition(bb, "boot") == "needs.scope.outputs.code == 'true' && needs.scope.outputs.reuse == ''"
     and "mode: ${{ needs.scope.outputs.mode == 'early' && 'short' || needs.scope.outputs.mode }}" in job(bb, "base")
     and condition(bb, "reused") == "needs.scope.outputs.code == 'true'" and 'if [ -z "$REUSE" ]; then echo "REUSE none: this run boots itself"; exit 0; fi' in job(bb, "reused")
     and job(bb, "reused").count("if: needs.scope.outputs.reuse != ''") == 2 and needs(bb, "reused") == {"scope"}
     and "reused" in needs(bb, "rail-gate")
     and "if: steps.plan.outputs.mode == 'short' && startsWith(github.ref, 'refs/heads/integ/')" in job(bb, "scope")
     and 'early_boot.py" find "$GITHUB_SHA"' in job(bb, "scope") and 'early_boot.py" check "$GITHUB_SHA"' in job(bb, "rail-gate")
     and "name: early-${{ github.sha }}-${{ steps.early.outputs.main }}" in job(bb, "scope")
     and "if: steps.scope.outputs.code == 'true' && startsWith(github.ref, 'refs/heads/early/')" in job(bb, "scope")
     and "      - 'early/**'\n" in bb and "inputs.early" not in bb
     and "run-id: ${{ needs.scope.outputs.reuse }}" in job(bb, "reused") and "name: server-install-${{ github.sha }}" in job(bb, "reused")
     and 'echo "REUSED-BOOT run=$REUSE"' in job(bb, "reused") and 'echo "mode=$MODE (decided in scope)"' in job(bb, "reused")
     and "needs.scope.outputs.reuse == ''" in condition(bb, "failures")),
    # release-10min part 2 (12-23): one focused run, two machines when its in-game tests come to over 5 minutes
    ("split: under 5 minutes, unit tests, one pattern or the whole module: one machine, the patterns as given", [
        b.split_parts(":a:integration", "*Short*,*Tiny*", TIMES), b.split_parts(":a:test", "*Long*,*Mid*", TIMES),
        b.split_parts(":a:integration", "*Long*", TIMES), b.split_parts(":a:integration", "", TIMES)]
     == [["*Short*,*Tiny*"], ["*Long*,*Mid*"], ["*Long*"], [""]]),
    ("split: over 5 minutes (x1.3 a slow runner): two parts of about equal time, every pattern in exactly one, in its order",
     b.split_parts(":a:integration :b:test", "*Tiny*,*Long*,*Mid*,*Short*", TIMES) == ["*Long*", "*Tiny*,*Mid*,*Short*"]),
    ("split (12-23 review): a pattern given twice counts once, so no part is ever empty (an empty one runs its whole module)",
     [b.split_parts(":a:integration", "*Big*,*Big*", {"Big": 300}), all(b.split_parts(":a:integration", "*Long*,*Mid*,*Long*", TIMES))]
     == [["*Big*,*Big*"], True]),
    # sub-10 (12-23): one machine per 5 minutes of in-game tests started, at most 4, never more than patterns
    ("split: the part count follows the selection's size (2 up to 10 min, 3 up to 15, 4 above; never above the patterns)",
     [b.part_count(s, p) for s, p in ((301, 9), (600, 9), (601, 9), (900, 9), (901, 9), (5000, 9), (5000, 3), (5000, 1))]
     == [2, 2, 3, 3, 4, 4, 3, 1]),
    # rsmod-backlog#1529: one per 5 minutes STARTED, so a fraction over a step is the next machine (int() made it 2)
    ("split: 600.4 s and 600.6 s are three machines, 600.0 two; 900.01 four",
     [b.part_count(s, 9) for s in (600.0, 600.4, 600.6, 900.0, 900.01)] == [2, 3, 3, 3, 4]),
    ("split: the 600.6 s selection of release 2's entry check (16 classes) splits in three, none empty",
     (lambda p: len(p) == 3 and all(p) and not b.parts_problems(",".join(f"*C{i}*" for i in range(16)), p))(
         b.split_parts(":a:integration", ",".join(f"*C{i}*" for i in range(16)),
                       {f"C{i}": 600.6 / 16 / b.SLOW_RUNNER for i in range(16)}))),
    # 12-23 review (latent): zero-time classes all went to the lowest-index part with load 0, leaving the others empty
    ("split: one giant known class and three zero-time ones in 4 parts: every part gets one, none empty",
     (lambda p: p == ["*Big*", "*Z1*", "*Z2*", "*Z3*"] and not b.parts_problems("*Big*,*Z1*,*Z2*,*Z3*", p))(
         b.split_parts(":a:integration", "*Big*,*Z1*,*Z2*,*Z3*", {"Big": 1000, "Z1": 0.0, "Z2": 0.0, "Z3": 0.0}))),
    ("split: two big known classes and many zero-time ones in 3 parts: the zeros spread, none empty",
     (lambda t: (lambda p: len(p) == 3 and all(p) and not b.parts_problems(t, p))(
         b.split_parts(":a:integration", t, dict({"A": 300, "B": 250}, **{f"Z{i}": 0.0 for i in range(6)}))))(
         "*A*,*B*," + ",".join(f"*Z{i}*" for i in range(6)))),
    ("split: 3 and 4 parts of about equal time, the longest first, every pattern once, none empty, in the given order",
     (lambda big: [b.split_parts(":a:integration", "*A*,*B*,*C*,*D*", dict(big, A=250, B=150, C=120, D=100)),
                   b.split_parts(":a:integration", "*A*,*B*,*C*,*D*,*E*", dict(big, A=400, B=300, C=250, D=200, E=150))])({})
     == [["*A*", "*B*", "*C*,*D*"], ["*A*", "*B*", "*C*", "*D*,*E*"]]),
    ("split (must-fail): an empty part, a pattern in two parts, one in none, one never asked for, 5 parts, a one-part run"
     " that isn't the input: each refused, the right splits pass", [
        bool(b.parts_problems("*A*,*B*", ["*A*,*B*", ""])), bool(b.parts_problems("*A*,*B*", ["*A*,*B*", "*B*"])),
        bool(b.parts_problems("*A*,*B*,*C*", ["*A*", "*B*"])), bool(b.parts_problems("*A*,*B*", ["*A*", "*B*,*Z*"])),
        bool(b.parts_problems("*A*,*B*,*C*,*D*,*E*", ["*A*", "*B*", "*C*", "*D*", "*E*"])),
        bool(b.parts_problems("*A*,*B*", ["*A*"])),
        b.parts_problems("*A*,*B*,*C*", ["*A*", "*B*,*C*"]), b.parts_problems("*A*,*A*", ["*A*,*A*"])]
     == [True, True, True, True, True, True, [], []]),
    ("split (must-fail): the job refuses a wrong split before any machine starts (exit 1, no parts= line)",
     (lambda bc: (lambda r: r.returncode == 1 and "parts=" not in r.stdout and "::error::split: part 2 is empty" in r.stdout)(
         subprocess.run([sys.executable, "-I", "-c", "import sys; sys.path.insert(0, sys.argv[1]); import base_checks as b;"
                         " b.split_parts = lambda *a: ['*A*,*B*', '']; b.test_times = lambda: {};"
                         " sys.exit(b.main(['split', ':a:integration', '*A*,*B*']))", HERE],
                        capture_output=True, text=True)))(None)),
    ("wiring (12-23 review, 12-24): the merge takes every attempt's parts, each in its own folder, and merge-parts checks"
     " parts 1..count before the tests-ran check",
     (lambda m: "merge-multiple" not in m and "pattern: focused-part-xml-${{ github.sha }}-*\n" in m
      and "run_attempt }}-*" not in m and "path: part-dirs" in m
      and 'base_checks.py merge-parts part-dirs parts "$COUNT" "$ATTEMPT"' in m
      and "ATTEMPT: ${{ github.run_attempt }}" in m and "COUNT: ${{ needs.split.outputs.count }}" in m
      and m.index("merge-parts") < m.index("Tests actually ran (all parts together)")
      # S4: a part whose newest attempt failed never passes on an older copy: the part jobs' result is judged, and as the
      # LAST step with always(), so a red run still merges and uploads its textshots and JUnit XML (12-24 delta review)
      and "PARTS: ${{ needs.focused.result }}" in m
      # the red branch really ends the job red (12-24 SHIP should-fix: the `exit 1` was pinned by no case)
      and 'if [ "$PARTS" != "success" ]; then echo "::error::merge: the part jobs are $PARTS, not success"; exit 1; fi\n' in m
      and m.index("needs.focused.result") > m.index("name: Upload JUnit XML")
      and m.index("needs.focused.result") > m.index("base_checks.py merge-parts")
      and "- name: Every part green at its newest attempt\n        if: always()\n" in m
      and m.rstrip().endswith('echo "FOCUSED-PART-JOBS success"'))(job(focused, "merge"))),
    *SPLIT_MERGE_CASES,
    ("split: a class with no time, or a pattern that isn't one class, counts 12 s", [b.pattern_seconds(x, TIMES) for x in
     ("*Nope*", "Long", "*Long*.one test", "*Long*", "*Nope", "*Lo*ng", "*Long.one", "org.x.Nope")] == [12, 12, 12, 260.0, 12, 12, 12, 12]),
    # 12-23: the selection writes `*Name`; those counted 12 s each, so the 4 parts were dealt by count
    ("split: `*Name` (what the selection writes) and `pkg.Name` weigh by their measured time, like `*Name*`",
     [b.pattern_seconds(x, TIMES) for x in ("*Long", "org.rsmod.x.Long", "*Long*")] == [260.0, 260.0, 260.0]),
    ("split: tonight's 122 classes (focused run 51457339408) by test_times.tsv (609 s: 3 machines, not 4): the longest part at most 1.3 x the mean,"
     " InterruptionTest and DialogueTreeWalkTest in different parts",
     (lambda pats, times: (lambda parts: (lambda cost: len(parts) == 3 and not b.parts_problems(",".join(pats), parts)
                                          and max(cost) <= 1.3 * sum(cost) / len(cost)
                                          and [i for i, q in enumerate(parts) if "*InterruptionTest" in q.split(",")]
                                          != [i for i, q in enumerate(parts) if "*DialogueTreeWalkTest" in q.split(",")])(
         [sum(b.pattern_seconds(x, times) for x in q.split(",")) for q in parts]))(
         b.split_parts(":content:quests:integration", ",".join(pats), times)))(
         open(os.path.join(HERE, "fixtures", "focused_51457339408_tests.txt"), encoding="utf-8").read().split(), b.test_times())),
    ("split: test_times.tsv reads, the slowest of two same-named classes", (lambda d: (open(d + "/t.tsv", "w").write(
        "# h\nc/a\tx.ATest\t10.5\nc/b\ty.ATest\t20\nbad\nc/c\tz.BTest\tn/a\n"), b.test_times(d + "/t.tsv"))[1])(tempfile.mkdtemp())
     == {"ATest": 20.0}),
    ("split: the job prints both parts' patterns and their count, then the modules and tests the parts run",
     # The checkout's own diff decides what must_pick.tsv adds (a release that changed pets.tsv adds its test).
     (lambda r, want: r.returncode == 0 and r.stdout.splitlines()[-3:] == ["count=1", "modules=" + want[0], "tests=" + want[1]]
      and r.stdout.startswith('parts=[{"n": 1, "tests": "*Foo*'))(
        subprocess.run([sys.executable, "-I", os.path.join(HERE, "base_checks.py"), "split", ":a:integration", "*Foo*"], capture_output=True, text=True),
        WANT_FOO)),
    ("split: a part checks its own patterns only; every module, and every pattern, are judged on all parts together", [
        ran(BOTH, "*OborFightTest*", {k: v for k, v in XML.items() if "bosses" in k}, "2")[0],
        ran(BOTH, "*OborFightTest*", {k: v for k, v in XML.items() if "bosses" in k})[0],
        ran(BOTH, "*GolemRulesTest*", {k: v for k, v in XML.items() if "bosses" in k}, "2")[0],
        merged_ran(BOTH, "*OborFightTest*,*GolemRulesTest*", XML),
        merged_ran(BOTH, "*OborFightTest*,*GolemRulesTest*", {k: v for k, v in XML.items() if "bosses" in k}),
        merged_ran(BOTH + " :content:skills:test", "*OborFightTest*,*GolemRulesTest*", XML)] == [True, False, False, True, False, False]),
    ("wiring: the parts run the part's patterns; merge judges all and uploads under the run's usual names, a part under its own",
     "matrix:\n        part: ${{ fromJSON(needs.split.outputs.parts) }}" in job(focused, "focused")
     and job(focused, "focused").count("TESTS: ${{ matrix.part.tests }}") == 3 and "inputs.tests" not in job(focused, "focused").split("steps:")[1]
     and "fail-fast: false" in job(focused, "focused")
     and "format('focused-part-xml-{0}-{1}-{2}', github.sha, github.run_attempt, matrix.part.n)" in job(focused, "focused")
     and needs(focused, "merge") == {"split", "focused"}
     and condition(focused, "merge") == "always() && needs.split.result == 'success' && needs.split.outputs.count != '1'"
     and 'base_checks.py ran "$MODULES" "$TESTS" parts' in job(focused, "merge") and "TESTS: ${{ needs.split.outputs.tests }}" in job(focused, "merge")
     and "name: focused-xml-${{ github.sha }}-${{ github.run_attempt }}" in job(focused, "merge")
     and "name: focused-textshots-${{ github.sha }}-${{ github.run_attempt }}" in job(focused, "merge")
     and "if-no-files-found: error" in job(focused, "merge")
     and job(focused, "focused").count("needs.split.outputs.count == '1'") == 3),
    ("pass: clean Quest Helper result", b.qh_problems(GOOD) == []),
    ("fail: Skrach's step numbers", len(b.qh_problems(SKRACH)) == 3),
    ("fail: no result line", b.qh_problems("boom") != []),
    ("fail: a category is missing", b.qh_problems(GOOD.replace("meaning=0 ", "")) != []),
    ("fail: nothing compared", b.qh_problems(GOOD.replace("150", "0")) != []),
    ("fail: too few traces", b.qh_problems(GOOD, 2000) != []),
    ("pass: enough traces", b.qh_problems(GOOD, 2001) == []),
    ("focused filter: names are fine", all(b.scope_problems(":a:integration", x, Q) == [] for x in ("*Rfd*", "BiohazardPlaythroughTest,Golem*", Q[0], "*RfdSkrach*.some test", ""))),
    ("focused filter: reaching most classes is refused",
     all(b.scope_problems(":a:integration", x, Q) for x in (",", " ", "*", "*Test", "*quests*", "org.rsmod*", "*s*Test", "*.*", "Rfd*,*", "*Test.*a*", "*.*Test.some test", "Golem*,*Test.A*", "* playthrough", "* *", "golem, * p*", "*the*", "Golem*,*in*", "*playthrough", "*Test*a*", "*Test*e*", "*T*the*", "*Playthrough*a*"))),
    ("focused filter: one class by its short form, or one of its methods, is fine",
     all(b.scope_problems(":a:integration", x, Q) == [] for x in ("*.BiohazardPlaythroughTest", "*.Golem*", "*BiohazardPlaythroughTest.*a*", "*RfdSkrach*a*"))),
    ("strict filter: names are fine", all(b.scope_problems("", x, Q, True) == [] for x in ("Rfd", "Rfd,Golem", "Rfd,"))),
    # #1462: the strict run scans the playthrough package only, so a spec/ class alone plays nothing there.
    ("strict filter: naming only a playthrough/spec/ class is refused",
     bool(b.scope_problems("", "ValeTotemsSpec", Q + ["org.rsmod.content.quests.playthrough.spec.ValeTotemsSpecPlaythroughTest"], True))
     and b.scope_problems("", "Rfd", Q + ["org.rsmod.content.quests.playthrough.spec.ValeTotemsSpecPlaythroughTest"], True) == []),
    ("strict filter: reaching most classes is refused", all(b.scope_problems("", x, Q, True) for x in (",", "Test", "test", "playthrough", "PLAY", "a", "Play"))),
    ("focused tasks: only spelled-out module tests", all(b.scope_problems(x, "*Rfd*", Q) for x in ("integration", "content:quests:integration", ":a:build", ":a:test --rerun"))),
    ("focused tasks: a shortened module name is refused, real ones are not", len(b.unknown_modules(":content:quest:integration :c:q:integration", {"content/quests"}.__contains__)) == 2
     and b.unknown_modules(":content:quests:integration :content:quests:test", {"content/quests"}.__contains__) == []),
    ("wiring: the focused command asks for real module names", "bad += unknown_modules(argv[1])" in open(os.path.join(HERE, "base_checks.py"), encoding="utf-8").read()),
    ("focused command: every module gets every pattern, a test name with spaces too",
     filters(focused_command(":a:integration :b:c:integration", "*Foo*, *Bar*.some test")) == {t: ["*Foo*", "*Bar*.some test"] for t in (":a:integration", ":b:c:integration")}),
    ("focused command: one module, and whole modules without a filter", filters(focused_command(":a:integration", "*Foo*")) == {":a:integration": ["*Foo*"]}
     and filters(focused_command(":a:integration :b:test", "")) == {":a:integration": [], ":b:test": []}),
    ("focused command: in-game tests get the setup in the same call, unit tests alone don't", "install" in focused_command(":a:integration", "*Foo*", "true")
     and filters(focused_command(":a:integration", "*Foo*", "true")) == {":a:integration": ["*Foo*"]} and "install" not in focused_command(":a:test", "*Foo*")),
    ("one call: the setup first, then the tests", one_call("exit 0\n")[:3] == (0, 1, "-I .data/with-tests.init.gradle install :a:integration")),
    ("one call: every test task waits for the setup and says when it starts", all(x in one_call("exit 0\n")[3] for x in ("tasks.withType(Test)", "dependsOn ':install'", "tests-started').createNewFile()"))),
    ("one call: a red test is never run again, also when its text names a timeout", one_call("touch .data/tests-started; echo 'timeout after 5 m'; exit 1\n")[:2] == (1, 1)),
    ("one call: a refused download before the first test is tried three times", one_call("echo 'status code 429'; exit 1\n")[:2] == (1, 3)),
    ("one call: a download that works the second time goes on", one_call("[ $(wc -l < calls) -ge 2 ] && exit 0; echo 'status code 429'; exit 1\n")[:2] == (0, 2)),
    ("one call: any other failure before the first test is red at once", one_call("echo 'Unresolved reference'; exit 1\n")[:2] == (1, 1)),
    ("one call: a compile error is red at once, also next to a warning that names a timeout",
     one_call("echo 'w: timeout is deprecated'; echo 'e: file:///x/A.kt:1:1 Unresolved reference'; exit 1\n")[:2] == (1, 1)),
    ("one call: the logging settings are there before Gradle starts, own ones stay, and without any it refuses",
     [logging_settings(), logging_settings("own"), logging_settings(there=False)] == [(0, True, False), (0, False, True), (2, False, False)]),
    ("the failure report is a display: it can't turn a focused run red, and a red test or a missing report still does", "uses: test-summary" not in focused + full
     and "- name: Failure report\n        if: always()\n        continue-on-error: true\n" in focused
     and focused.count("continue-on-error") == 1 and focused.index("- name: Tests actually ran") < focused.index("- name: Failure report") < focused.index("cp {} focused-xml/")),
    ("switched off: a class of verify_logic.SWITCHED_OFF in the results with nothing run is no 'matched no test'",
     ran(":content:quests:integration", "*GolemFightTest,*StrictQuestReportTest", SWITCHED_XML)[0]),
    ("switched off: a misspelled name is still red", refused("StrictQuestRepotTest", ":content:quests:integration",
                                                            "*GolemFightTest,*StrictQuestRepotTest", SWITCHED_XML)),
    ("switched off: a listed class absent from the results is still red", refused(
        "StrictQuestReportTest", ":content:quests:integration", "*GolemFightTest,*StrictQuestReportTest",
        {k: v for k, v in SWITCHED_XML.items() if "Strict" not in k})),
    ("switched off: a class off the list with nothing run is still red", refused(
        "OffQuestTest", ":content:quests:integration", "*GolemFightTest,*OffQuestTest", {**SWITCHED_XML,
        "content/quests/build/test-results/integration/TEST-o.xml":
            '<testcase name="off()" classname="org.rsmod.content.quests.OffQuestTest"><skipped/></testcase>'})),
    ("switched off: the exemption reads verify_logic's one list, not a copy",
     "verify_logic.SWITCHED_OFF" in open(os.path.join(HERE, "base_checks.py"), encoding="utf-8").read()
     and "StrictQuestReportTest" not in open(os.path.join(HERE, "base_checks.py"), encoding="utf-8").read().split(
         "def switched_off_idle")[1].split("def ran_problems")[0]),
    ("focused result: a cut-off report is red", not ran(":a:test", "", {"a/build/test-results/test/TEST-x.xml": "<testcase classname='x' name='y'/><system-out>cut"})[0]),
    ("one call: without the action's preparation it refuses", one_call("exit 0\n", "")[:2] == (2, 0)),
    ("wiring: where the setup is left to the tests' call, that call does it", all(
        t.count("with_tests: 'true'") == 1 and "gradle_tests.sh" in t for t in (focused, base)) and not any("with_tests" in WORKFLOWS[n] for n in WORKFLOWS if n not in ("focused-integ.yml", "base.yml"))),
    ("focused command: a pattern without a match in one module is no failure there", "-I" in focused_command(":a:test :b:test", "*Foo*")
     and "filter.failOnNoMatchingTests = false" in job(focused, "focused")),
    ("focused result: every pattern found a test and every module ran one", all(ran(BOTH, x)[0] for x in (
        "*OborFightTest*,*GolemRulesTest*", "OborFightTest, org.rsmod.content.quests.Golem*", "*Obor*.obor dies,*GolemRulesTest.some name", ""))),
    ("focused result: a misspelled pattern among good ones is refused", refused("*OborFigthTest*", BOTH, "*OborFightTest*,*GolemRulesTest*,*OborFigthTest*")),
    ("focused result: a misspelled test of a class that ran is refused", refused("OborFightTest.obor flies", BOTH, "OborFightTest.obor flies,*Golem*,*Obor*")),
    ("focused result: a module in which nothing ran is refused", refused(":content:skills:test", BOTH + " :content:skills:test", "*OborFightTest*,*GolemRulesTest*")
     and refused(":content:bosses:test", ":content:bosses:test :content:quests:test", "*Golem*")),
    ("focused result: a switched-off test did not run", refused("*OffTest*", BOTH, "*Obor*,*Golem*,*OffTest*")),
    ("focused result: no test at all is refused, with and without a filter", refused("*Foo*", ":a:test", "*Foo*", {}) and refused(":a:test", ":a:test", "", {})),
    ("affected: a quest boss's spec runs the boss tests and that quest's, no other quest's",
     affected("content/bosses/specs/flambeed.toml") == {":content:bosses:integration": ["OborFightTest"], ":content:quests:integration": ["FinaleTest"]}),
    ("affected: any other boss's spec runs the boss tests", affected("content/bosses/specs/obor.toml") == {":content:bosses:integration": ["OborFightTest"]}),
    ("affected: the specs' documentation runs nothing", affected("content/bosses/specs/SCHEMA.md") == {}),
    ("tasks: a changed boss spec runs the boss tests in base", b.tasks(["content/bosses/specs/obor.toml"], {"content/bosses"}.__contains__)
     == [":content:quests:integration", ":content:bosses:integration"]),
    ("tasks: docs or CI change still runs the quests", b.tasks([".github/workflows/x.yml", "README.md"], has) == [":content:quests:integration"]),
    ("tasks: changed modules with tests", b.tasks(["api/player/src/main/A.kt", "content/skills/cooking/build.gradle.kts", "api/none/src/main/B.kt", "content/quests/src/main/C.kt"], has)
     == [":content:quests:integration", ":api:player:integration", ":content:skills:cooking:integration"]),
    ("evidence: a class without a result fails", len(b.evidence_problems([row], {"content/quests"})) == 1),
    ("evidence: sweeps and modules that were not asked to run do not", b.evidence_problems([slow, far], {"content/quests"}) == []),
    ("sweeps: all left out when nothing of theirs changed", b.left_out(["README.md", b.PLAYTHROUGHS + "FooTest.kt"], lambda c: "") == list(b.SLOW)),
    ("sweeps: one whose own file changed runs", "InterruptionTest" not in b.left_out([b.PLAYTHROUGHS + "InterruptionTest.kt"], lambda c: "")),
    ("sweeps: one whose data file changed runs",
     set(b.SLOW) - set(b.left_out(["content/quests/src/integration/resources/menu.txt"], lambda c: '"/menu.txt"' if c == "SharedNpcTalkTest" else "")) == {"SharedNpcTalkTest"}),
    ("evidence: a sweep that had to run but did not fails", len(b.evidence_problems([slow], {"content/quests"}, [])) == 1),
    ("the sweeps exist (a renamed one would run in base unnoticed)",
     all(os.path.exists(os.path.join(HERE, "../../content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough", c + ".kt")) for c in b.SLOW)),
    ("wiring: batch boot's full and integ wait for base, not boot (12-24: the parts take nothing from it), rail-gate needs boot",
     all("base" in needs(bb, j) and "boot" not in needs(bb, j) for j in ("full", "integ")) and "boot" in needs(bb, "rail-gate")),
    ("wiring: rail-gate reads base", "base" in needs(bb, "rail-gate") and "needs.base.result" in job(bb, "rail-gate")),
    ("wiring: shards, strict and whole-module runs wait for base",
     all("base" in needs(t, j) for t, j in ((full, "shard"), (strict, "strict"), (focused, "focused")))),
    ("wiring: only the same run again replaces a focused or strict run, each strict part by itself",
     not any(re.search(r"^concurrency:", t, re.M) for t in (focused, strict)) and all("key" in needs(t, j) for t, j in ((focused, "focused"), (strict, "strict")))
     and "group: focused-integ-${{ github.ref }}-${{ needs.key.outputs.id || github.run_id }}-${{ matrix.part.n }}\n" in job(focused, "focused")
     and "group: strict-${{ github.ref }}-${{ needs.key.outputs.id || github.run_id }}-${{ matrix.shard }}\n" in job(strict, "strict")
     and 'WHAT: "${{ inputs.module }}|${{ inputs.tests }}"' in job(focused, "key")
     and 'WHAT: "' + "|".join("${{ inputs.%s }}" % x for x in ("filter", "warm_up", "order_seed", "ambient_seed")) + '"' in job(strict, "key")),
    ("wiring: who may start without base", [condition(full, "shard"), condition(strict, "strict"), condition(focused, "focused")] == [
        "!cancelled() && (needs.base.result == 'success' || github.event_name == 'schedule' || inputs.base_done)",
        "!cancelled() && (needs.base.result == 'success' || github.event_name == 'schedule' || inputs.filter != '')",
        "!cancelled() && needs.split.result == 'success' && (needs.base.result == 'success' || inputs.tests != '' || !contains(inputs.module, ':content:quests:integration'))"]),
    ("wiring: when base runs", [condition(t, "base") for t in (bb, full, strict, focused)] == [
        "needs.scope.outputs.code == 'true' && needs.scope.outputs.mode != 'main' && needs.scope.outputs.reuse == ''",
        "github.event_name != 'schedule' && !inputs.base_done", "github.event_name != 'schedule' && inputs.filter == ''",
        "inputs.tests == '' && contains(inputs.module, ':content:quests:integration')"]
     and all(BASE_USES in job(t, "base") for t in (bb, full, strict, focused))),
    ("wiring: base_done is off unless the caller says so", "default: false" in full.split("base_done:")[1].split("concurrency:")[0]
     and all("      base_done: true" in job(bb, j) for j in ("full", "integ"))),
    ("wiring: scope asks release_plan.py once, and base, the parts and rail-gate all follow that answer",
     bb.count("release_plan.py \"$GITHUB_REF\" origin/main") == 1 and "mode: ${{ steps.plan.outputs.mode || steps.early.outputs.mode }}" in job(bb, "scope")
     and "actions: read" in job(bb, "scope") and "      mode: ${{ needs.scope.outputs.mode == 'early' && 'short' || needs.scope.outputs.mode }}" in job(bb, "base")
     and "MODE: ${{ needs.scope.outputs.mode }}" in job(bb, "rail-gate") and "affected_tests.py" not in bb),
    ("wiring: a run of the whole suite started by hand leaves the in-game tests to its parts", "      mode: full\n" in job(full, "base")),
    ("wiring: the picked tests are the ones scope chose, all in one call that goes on after a failure",
     "name: selection-${{ github.sha }}-${{ github.run_id }}" in job(bb, "scope") and "name: selection-${{ github.sha }}-${{ github.run_id }}" in job(base, "ingame")
     and "bash tools/ci/gradle_tests.sh --continue --console=plain $(cat .data/ci/affected-tests.txt) " in job(base, "ingame")),
    ("wiring: a red step piped into tee stays red", all("set -o pipefail" in s for t in WORKFLOWS.values() for s in re.split(r"\n      - ", t) if "| tee " in s and "2>&1 | tee" in s)),
    ("wiring: the parts are compared for classes that ran twice, their number the matrix's own (12-24, ten parts step 1)",
     "ran_once.py list ci-xml ci-xml/.data/integ/ran-part-${{ matrix.shard }}.tsv" in job(full, "shard")
     and "RAN_ONCE_TOTAL: ${{ strategy.job-total }}" in job(full, "shard")
     and "ran_once.py check ci-xml/.data/integ\n" in job(full, "report") and "steps.once.outcome == 'failure'" in job(full, "report")),
    ("base verdict: green only with the in-game tests where they belong", [verdict(*x) for x in (("", S, S, S), ("affected", S, S, S), ("full", S, S, K), ("none", S, S, K))] == [True] * 4
     and not any(verdict(*x) for x in (("affected", S, S, K), ("", S, S, K), ("affected", S, S, F), ("full", S, S, S), ("full", F, S, K), ("affected", S, F, S), ("affected", K, S, S), ("odd", S, S, S)))),
    ("wiring: base really runs its checks", "base_checks.py static 2>&1" in job(base, "static") and "./gradlew test " in job(base, "unit")
     and "base_checks.py xml ci-xml 2>&1" in job(base, "ingame") and "base_checks.py picked ci-xml 2>&1" in job(base, "ingame")
     and "--console=plain $tasks 2>&1" in job(base, "ingame") and needs(base, "verdict") == {"static", "unit", "ingame"}
     and condition(base, "verdict") == "always()"
     # only the hand-over of compiled classes may fail unseen (the parts then compile for themselves), never the compiling
     and [s.split("\n")[0] for s in re.split(r"\n      - name: ", base) if "continue-on-error" in s] == ["Pack the compiled classes", "Upload the compiled classes"]
     and "gradle_retry.sh integrationClasses --continue --console=plain 2>&1 | tee -a unit.log" in job(base, "unit")
     and "if: ${{ !cancelled() && inputs.mode == 'full' }}" in job(base, "unit")
     and '[ "$cases" -ge 1 ] || { echo "::error::no unit test ran"; exit 1; }' in job(base, "unit")),
    ("wiring: the static job has the history the progress-test lint compares with",
     "fetch-depth: 0" in job(base, "static").split("- name: Base fixtures")[0]),
    ("questlints: runs the progress-test lint, green", [questlints(0)[0], "[0] progress_tests.py: lint says 0" in questlints(0)[1]] == [0, True]),
    ("questlints: a red lint is named with what it said, a green one isn't", b.red_lints(
        "[0] a.py: fine\n[1] progress_tests.py: PROGRESS-TESTS bad=1\n    PROGRESS-TEST magearena: missing [1, 2]\n    PROGRESS-TESTS bad=1\n[2] b.py: broke\n[0] c.py: ok\n")
     == ["progress_tests.py: PROGRESS-TEST magearena: missing [1, 2]\n    PROGRESS-TESTS bad=1", "b.py: broke"]),
    ("wiring: a focused run that has no base runs the same static checks next to its tests",
     condition(focused, "static") == "inputs.tests != '' || !contains(inputs.module, ':content:quests:integration')"
     and "base_checks.py static\n" in job(focused, "static") and "fetch-depth: 0" in job(focused, "static")
     and needs(focused, "focused") == {"base", "key", "split"}),
    ("questlints: takes its turn through heavy.py beside the checkout, once, and passes the exit on", [
        (rc, out.count("HEAVY --wait 900 bash"), out.count("[1] progress_tests.py: ")) for rc, out in (
            questlints(1, heavy=True), questlints(1, heavy=True, HEAVY_HELD="1"), questlints(1))] == [(1, 1, 1), (1, 0, 1), (1, 0, 1)]),
    # A bosses release (12-20) had an out-of-date row in quest_check's list, and only the ticket for its full run said so.
    ("questlints: runs the static quest check, so a focused run shows an out-of-date row in its list",
     [questlints(1, lint="quest_check")[0], "[1] quest_check.py: lint says 1" in questlints(1, lint="quest_check")[1], questlints(0, lint="quest_check")[0]] == [1, True, 0]),
    # #357 (12-20) added a row to op_coverage_baseline.tsv without saying why; only the ticket for its full run noticed.
    ("questlints: runs the baseline ratchet, so a grown exception list is red before the push",
     [questlints(1, lint="baseline_ratchet", where="tools/ci")[0],
      "[1] baseline_ratchet.py: lint says 1" in questlints(1, lint="baseline_ratchet", where="tools/ci")[1],
      questlints(0, lint="baseline_ratchet", where="tools/ci")[0]] == [1, True, 0]),
    ("questlints: runs the @InternalApi call scan, so a main-source call without the opt-in is red before the push (#1382)",
     [questlints(1, lint="internal_api_scan", where="tools/ci")[0],
      "[1] internal_api_scan.py: lint says 1" in questlints(1, lint="internal_api_scan", where="tools/ci")[1],
      questlints(0, lint="internal_api_scan", where="tools/ci")[0]] == [1, True, 0]),
    ("questlints: runs the @InternalApi scan's own fixtures, so a broken scanner is red before it is trusted (#1382)",
     [questlints(1, lint="internal_api_scan_test", where="tools/ci")[0],
      "[1] internal_api_scan_test.py: lint says 1" in questlints(1, lint="internal_api_scan_test", where="tools/ci")[1],
      questlints(0, lint="internal_api_scan_test", where="tools/ci")[0]] == [1, True, 0]),
    ("questlints: a red progress-test lint is red", [questlints(1)[0], "[1] progress_tests.py: lint says 1" in questlints(1)[1]] == [1, True]),
    # GitHub takes a skipped required check as passed, so rail-gate must always run.
    ("wiring: rail-gate always runs and reads every job, and the full runs start when due",
     [condition(bb, j) for j in ("rail-gate", "full", "integ")] == ["always()",
        "needs.scope.outputs.mode == 'full' && github.ref != 'refs/heads/main' && !startsWith(github.ref, 'refs/heads/integ/')",
        "needs.scope.outputs.mode == 'full' && startsWith(github.ref, 'refs/heads/integ/')"]
     and needs(bb, "rail-gate") == {"scope", "boot", "base", "full", "integ", "reused"}),
    ("wiring: focused and strict refuse a disguised full run", 'base_checks.py focused "$MODULES" "$TESTS"' in job(focused, "focused")
     and 'base_checks.py strict "$FILTER"' in job(strict, "strict")),
    ("wiring: every job that sets up RS Mod uses the shared Gradle cache", sum(SETUP in t for t in WORKFLOWS.values()) >= 5
     and [x for n, t in WORKFLOWS.items() for x in own_downloads(n, t)] == []),
    ("wiring: such a job without any one of the three lines is found", all(
        own_downloads("x", strict.replace(line, "# " + line)) == ["x: strict"] for line in SHARED_CACHE)),
    ("rail-gate passes: main, docs, ordinary branch, full branch, whole bundle, bundle with picked tests", all((
        gate("main", "true", "main", K, K, K), gate("item/x", "false", "", K, K, K, K), gate("item/x", "true", "none", S, K, K),
        gate("item/x", "true", "affected", S, K, K), gate("ci/x", "true", "full", S, S, K), gate("integ/b1", "true", "full", S, K, S),
        gate("integ/b1", "true", "affected", S, K, K)))),
    ("rail-gate fails: base or the full run red, skipped or cancelled when one is due", not any(
        gate("ci/x", "true", "full", r, S, K) or gate("ci/x", "true", "full", S, r, K) or gate("integ/b1", "true", "full", r, K, S)
        or gate("integ/b1", "true", "full", S, K, r) or gate("integ/b1", "true", "affected", r, K, K) or gate("item/x", "true", "affected", r, K, K)
        for r in (K, F, C))),
    ("rail-gate fails: a release without a plan, or with one for documents only", not any(gate("integ/b1", "true", m, S, K, i) for m in ("", "none", "main") for i in (S, K))),
    ("rail-gate fails: no plan, a plan of main's elsewhere, or another plan on main", not any(
        (gate("item/x", "true", "", S, K, K), gate("item/x", "true", "main", K, K, K), gate("main", "true", "affected", S, K, K), gate("main", "true", "", K, K, K)))),
    ("rail-gate fails: the picked tests and the whole suite both ran", not gate("integ/b1", "true", "affected", S, K, S)),
    ("rail-gate fails: a red server start", not gate("integ/b1", "true", "affected", S, K, K, F)),
    ("rail-gate fails: the whole suite green but the server start red, cancelled or skipped (12-24: the parts no longer wait"
     " for boot, so this state is reachable), on a release and on a worker branch", not any(
        gate("integ/b1", "true", "full", S, K, S, r) or gate("ci/x", "true", "full", S, S, K, r) for r in (F, C, K))),
    ("compile: every test source set of each touched module, unit and in-game (boss release 50691325937)",
     b.compile_tasks(["content/quests/src/main/kotlin/x/Spec.kt", "content/quests/src/integration/kotlin/x/A.kt", "content/skills/x/src/main/X.kt",
                      "tools/ci/x.py", "README.md"], lambda d: d.replace("\\", "/") in {
                          "content/quests/src/test", "content/quests/src/integration", "content/skills/x/src/integration"},
                     graph={"content/quests": set(), "content/skills/x": set()})
     == [":content:quests:integrationClasses", ":content:quests:testClasses", ":content:skills:x:integrationClasses"]),
    ("compile: a change outside any module compiles nothing", b.compile_tasks(["tools/ci/x.py", "docs/a.md"], lambda d: True, graph={}) == []),
    ("compile: the break sits in a module that uses the changed one: its tests are compiled too, through api(...) chains and the"
     " in-game convention, but not past an implementation(...) edge", compile_graph(["api/combat/src/main/X.kt"]) == [
         ":api:combat:testClasses", ":api:testing:testClasses", ":content:q:integrationClasses", ":content:w:testClasses",
         ":content:x:testClasses", ":content:z:testClasses"]),
    ("compile: a build file that names a module nobody knows, or no graph at all, compiles every test set", [
        b.module_graph({"content/a": "implementation(projects.content.gone)"}), b.compile_tasks(["content/a/src/main/A.kt"], lambda d: True, graph=None)]
     == [None, ["integrationClasses", "testClasses"]]),
    ("compile: a group reference (server/shared takes every plugin) means every module under it, and kebab names map to accessors",
     b.module_graph({"server/shared": 'fun p() = project(":content").subprojects', "content/a": "", "content/b-c": "implementation(projects.content.a)"})
     == {"server/shared": {("content/a", False), ("content/b-c", False)}, "content/a": set(), "content/b-c": {("content/a", False)}}),
    ("compile: the real build files read whole; a change to the combat scripts compiles the quests' unit tests",
     real_graph() is not None and ":content:quests:testClasses" in b.compile_tasks(["api/combat/combat-scripts/src/main/kotlin/X.kt"], graph=real_graph())
     and len(b.compile_tasks(["content/skills/fishing/src/main/X.kt"], graph=real_graph())) < 20),
    ("wiring: the focused run compiles those tests before its own, against main, and a red compile is a red run",
     "python3 -I tools/ci/base_checks.py compile origin/main" in job(focused, "focused")
     and job(focused, "focused").index("Compile the tests of the touched modules") < job(focused, "focused").index("- name: Run focused tests")
     and "fetch-depth: 0" in job(focused, "focused").split("- name: What to run")[0]
     and '[ -z "$tasks" ] || ./gradlew $tasks --continue --console=plain' in job(focused, "focused")
     and "continue-on-error" not in job(focused, "focused").split("Compile the tests of the touched modules")[1].split("- name:")[0]),
    ("rail-gate, short release: passes with base green and no in-game tests, on a release only", gate("integ/b1", "true", "short", S, K, K)
     and not any((gate("item/x", "true", "short", S, K, K), gate("main", "true", "short", K, K, K)))),
    ("rail-gate, short release: fails when base is not green, or the whole suite ran", not any(
        [gate("integ/b1", "true", "short", r, K, K) for r in (K, F, C)] + [gate("integ/b1", "true", "short", S, K, S), gate("integ/b1", "true", "short", S, S, K)])),
    ("rail-gate, short release: checks the short runs again before it passes, with main's copy of tools/ci (R3)", "if: needs.scope.outputs.mode == 'short'" in job(bb, "rail-gate")
     and 'python3 -I "$main_ci/tools/ci/short_release.py" HEAD origin/main' in job(bb, "rail-gate")
     and "python3 -I tools/ci/short_release.py" not in job(bb, "rail-gate")
     and 'git archive origin/main tools/ci | tar -x -C "$main_ci"' in job(bb, "rail-gate")
     and "actions: read" in job(bb, "rail-gate") and "fetch-depth: 0" in job(bb, "rail-gate")),
    ("base verdict, short release: static and unit tests green, the in-game part skipped",
     verdict("short", S, S, K) and not any((verdict("short", S, S, S), verdict("short", F, S, K), verdict("short", S, F, K)))),
    ("boot-static: all planned steps ran green -> green", b.boot_static_problems(PLAN3, SUMMARY.format(ran=3, red=0, scoped=0, uncl=0), 0)
     == (3, 3, [])),
    ("boot-static: a seeded static mistake (one RED step) is red", b.boot_static_problems(
        PLAN3, "LOCAL-CHECK RED rc=1 0.4s Quest check (static)\n" + SUMMARY.format(ran=3, red=1, scoped=0, uncl=0), 1)[2]
     == ["boot static steps: red=1 scoped=0 unclassified=0"]),
    ("boot-static: a step that did not run, a scoped one, an unclassified one, no summary, no plan: each red", all(
        b.boot_static_problems(p, r, rc)[2] for p, r, rc in (
            (PLAN3, SUMMARY.format(ran=2, red=0, scoped=0, uncl=0), 0),
            (PLAN3, SUMMARY.format(ran=3, red=0, scoped=1, uncl=0), 0),
            (PLAN3, SUMMARY.format(ran=3, red=0, scoped=0, uncl=1), 1),
            (PLAN3, "Traceback (most recent call last):\n", 1),
            ("", SUMMARY.format(ran=0, red=0, scoped=0, uncl=0), 0),
            (PLAN3, SUMMARY.format(ran=3, red=0, scoped=0, uncl=0), 2)))),
    ("boot-static: the mode itself, on a checkout whose local_check.py reports a red step, exits 1 with FOCUSED-BOOT-STATIC RED",
     boot_static_run("RED") == (1, True) and boot_static_run("ok") == (0, False)),
    ("boot-static: the mode passes local_check's exit code on: green counts with exit 3 are red",
     boot_static_run("rc") == (1, True)),
    ("boot-static wiring: its own job in the focused run, every time, never allowed to fail, whole (no --changed)",
     job(focused, "boot-static") != "" and condition(focused, "boot-static") == ""
     and "continue-on-error" not in job(focused, "boot-static")
     and "run: python3 -I tools/ci/base_checks.py boot-static" in job(focused, "boot-static")
     and "--changed" not in job(focused, "boot-static") and "fetch-depth: 0" in job(focused, "boot-static")),
    ("boot-static wiring: the game cache is restored under rsmod-install's own key; the full install only on a miss; nothing uploaded",
     "key: ${{ steps.keys.outputs.vanilla }}" in job(focused, "boot-static")
     # One source for the key (12-23): the keys action rsmod-install uses too (game_cache_test pins that nothing else
     # spells a key).
     and "uses: ./.github/actions/game-cache-keys" in job(focused, "boot-static")
     and "uses: ./.github/actions/game-cache-keys"
     in open(os.path.join(HERE, "..", "..", ".github", "actions", "rsmod-install", "action.yml"), encoding="utf-8").read()
     and job(focused, "boot-static").count("if: steps.vanilla.outputs.cache-hit != 'true'") == 3
     and "upload-artifact" not in job(focused, "boot-static") and "cache/save" not in job(focused, "boot-static")),
    ("boot-static wiring: the job is exactly the pinned one (no needs, no if, no || true, no concurrency, read-only, restore only)",
     bare_job(focused, "boot-static") == BOOT_STATIC_JOB),
    ("boot-static wiring: each seeded change to the job is caught", all(
        bare_job(focused.replace(old, new, 1), "boot-static") != BOOT_STATIC_JOB for old, new in (
            ("  boot-static:\n    runs-on", "  boot-static:\n    needs: [base]\n    runs-on"),
            ("        run: python3 -I tools/ci/base_checks.py boot-static",
             "        if: steps.vanilla.outputs.cache-hit == 'true'\n        run: python3 -I tools/ci/base_checks.py boot-static"),
            ("base_checks.py boot-static\n", "base_checks.py boot-static || true\n"),
            ("base_checks.py boot-static\n", "base_checks.py boot-static --changed\n"),
            ("    timeout-minutes: 20\n", "    timeout-minutes: 20\n    concurrency:\n      group: x\n      cancel-in-progress: true\n"),
            ("      contents: read\n    defaults", "      contents: write\n    defaults"),
            ("uses: actions/cache/restore@v4", "uses: actions/cache@v4")))),
    ("prepush: a good change -> clean; a broken file among good ones -> that file alone named, ISSUES", (lambda g, k: (
        g[0] == 0 and "prepush: clean" in g[1]
        and k[0] == 1 and "KTFMT content/Mid.kt:" in k[1] and "KTFMT content/Good" not in k[1] and "prepush: ISSUES" in k[1]))(
        prepush_case({"content/Good.kt": GOOD_KT}),
        prepush_case({**{f"content/Good{i}.kt": GOOD_KT for i in range(5)}, "content/Mid.kt": BROKEN_KT}))),
    ("prepush: ktfmt groups of 100 check every file: a broken 100th and 101st file are both named", (lambda r: (
        r[0] == 1 and "KTFMT content/G099.kt:" in r[1] and "KTFMT content/G100.kt:" in r[1]
        and "KTFMT content/G098.kt:" not in r[1]))(
        prepush_case({f"content/G{i:03}.kt": BROKEN_KT if i in (99, 100) else GOOD_KT for i in range(101)}))),
    ("prepush: import_scan's red is an issue (an unresolved name in an otherwise good file)", (lambda r: (
        r[0] == 1 and "prepush: ISSUES" in r[1] and "Nowhere" in r[1]))(
        prepush_case({"content/Uses.kt": "package x\n\nfun uses(): Int = Nowhere.value\n"}))),
    ("prepush: a committed conflict marker is an issue, in any changed file", (lambda r: (
        r[0] == 1 and "CONFLICT-MARKERS content/notes.txt:" in r[1] and "prepush: ISSUES" in r[1]))(
        prepush_case({"content/notes.txt": "a\n<<<<<<< HEAD\nb\n=======\nc\n>>>>>>> other\n"}))),
    ("prepush: a broken file whose path has a space is named", (lambda r: r[0] == 1 and "KTFMT content/Two words.kt:" in r[1])(
        prepush_case({"content/Two words.kt": BROKEN_KT}))),
    ("prepush refuses: a base that does not resolve, uncommitted changes, a branch without the boot-static job", all(
        r[0] == 1 and want in r[1] and "prepush: clean" not in r[1] for r, want in (
            (prepush_case({"content/Two.kt": BROKEN_KT}, base="no-such-branch"), "does not resolve"),
            (prepush_case({"content/Two.kt": GOOD_KT}, dirty=True), "not committed"),
            (prepush_case({"content/Two.kt": GOOD_KT}, job=False), "merge origin/main first")))),
    ("prepush: ktfmt that did not run is no 'clean' (no java/jar, or java refused to start, naming no file)", all(
        r[0] == 1 and want in r[1] and "prepush: clean" not in r[1] for r, want in (
            (prepush_case({"content/Two.kt": GOOD_KT}, java=None), "KTFMT not run"),
            (prepush_case({"content/Two.kt": GOOD_KT}, java="fail"), "no file named")))),
    ("prepush: only the quick checks; it starts no boot static run (that is the focused run's boot-static job now)",
     not any(x in PREPUSH for x in ("check.sh --", "local_check.py", "heavy.py"))
     # every script it starts from tools/rail ($RAIL/<name>) is one of the quick checks
     and set(re.findall(r'\$RAIL/([\w.-]+)', PREPUSH)) == {"internal_api_scan.py"}),
    ("wiring: the same Quest Helper categories as the full run", re.search(r"QH_FAIL_ON: (.*)", full).group(1).split() == list(b.QH_ZERO)),
]


# must_pick.tsv in the focused round (release run 51823390774: pets.tsv changed, MinigamePetsTest was in no round).
PETS = "content/other/pets/src/main/resources/org/rsmod/content/other/pets/pets.tsv"
MPT = "org.rsmod.content.other.pets.MinigamePetsTest"
ROW = (PETS, MPT, "run 51823390774")
TASK_OF = {MPT: ":content:other:pets:integration", "org.rsmod.content.quests.playthrough.XPlaythroughTest":
           ":content:quests:integration"}.get
BOSSES = ":content:bosses:integration"
REAL_ROWS, REAL_BAD = b.must_rows(open(b.MUST_PICK, encoding="utf-8").read())
CASES += [
    ("must_pick: a changed file with a row adds its module and its class to a run with patterns, and says why",
     b.must_add(BOSSES, "*HesporiFightTest", [PETS], [ROW], TASK_OF)
     == (BOSSES + " :content:other:pets:integration", "*HesporiFightTest," + MPT,
         [f"MUST-PICK added task :content:other:pets:integration and tests {MPT}: {PETS} changed (run 51823390774)"], [])),
    ("must_pick: it only adds; every module and pattern given stays, in its order",
     (lambda r: r[0].split()[:2] == [BOSSES, ":content:quests:integration"] and r[1].split(",")[:2] == ["*A", "*B"])(
         b.must_add(BOSSES + " :content:quests:integration", "*A,*B", [PETS], [ROW], TASK_OF))),
    ("must_pick: a module already named gets only the class; a class already named changes nothing",
     b.must_add(":content:other:pets:integration", "*X", [PETS], [ROW], TASK_OF)[:2] == (":content:other:pets:integration", "*X," + MPT)
     and b.must_add(":content:other:pets:integration", "*X," + MPT, [PETS], [ROW], TASK_OF)[:2]
     == (":content:other:pets:integration", "*X," + MPT)),
    ("must_pick: a run without patterns gets the module whole (nothing narrowed)",
     b.must_add(BOSSES, "", [PETS], [ROW], TASK_OF)[:2] == (BOSSES + " :content:other:pets:integration", "")),
    ("must_pick: no changed file with a row: the run exactly as given (spacing kept)",
     b.must_add(BOSSES, " *A , *B", ["content/x.kt"], [ROW], TASK_OF) == (BOSSES, " *A , *B", [], [])),
    ("must_pick: a folder row (ending in /) takes every file under it",
     b.must_add(BOSSES, "*A", [PETS], [("content/other/pets/", MPT, "x")], TASK_OF)[1] == "*A," + MPT
     and b.must_add(BOSSES, "*A", ["content/other/petsx/a.tsv"], [("content/other/pets/", MPT, "x")], TASK_OF)[1] == "*A"),
    ("must_pick must-fail: a class no test source has is a problem, not skipped",
     b.must_add(BOSSES, "*A", [PETS], [(PETS, "org.x.NoSuchTest", "x")], TASK_OF)[3]
     == ["must_pick.tsv: org.x.NoSuchTest: no one test source of that name under api, content, engine, server"]),
    ("must_pick must-fail: the whole quest module added to a run without patterns is refused (a full run needs base)",
     (lambda r: r[0] == BOSSES and "whole quest module" in r[3][0])(b.must_add(
         BOSSES, "", [PETS], [(PETS, "org.rsmod.content.quests.playthrough.XPlaythroughTest", "x")], TASK_OF))),
    ("must_pick must-fail: a row that is not three cells, has no package, or no reason is a problem",
     [len(b.must_rows(t)[1]) for t in (PETS + "\t" + MPT, PETS + "\tMinigamePetsTest\tx", PETS + "\t" + MPT + "\t ",
                                       " " + PETS + "\t" + MPT + "\tx", PETS + "\t" + MPT + "\tx\ty")] == [1] * 5
     and b.must_rows("# c\n\n" + PETS + "\t" + MPT + "\tx\n") == ([(PETS, MPT, "x")], [])),
    ("must_pick: the real list reads, has the pets.tsv row, and each class has exactly one test source here",
     not REAL_BAD and ROW[:2] in [r[:2] for r in REAL_ROWS]
     and all(b.test_task(c, os.path.join(HERE, "..", "..")) for _, c, _ in REAL_ROWS)
     and b.test_task(MPT, os.path.join(HERE, "..", "..")) == ":content:other:pets:integration"),
    ("split must-fail: a line break in the modules or the tests input stops red and prints no parts= or count= line", all(
        r.returncode == 1 and "holds a line break" in r.stderr and "parts=" not in r.stdout and "count=" not in r.stdout
        for r in (subprocess.run([sys.executable, "-I", os.path.join(HERE, "base_checks.py"), "split", m, t],
                                 capture_output=True, text=True)
                  for m, t in ((":a:integration\ncount=9", "*Foo*"), (":a:integration", "*Foo*\nparts=[]"),
                               (":a:integration\r", "*Foo*"), (":a:integration", "*Foo*\r"))))),
    ("split must-fail: outside a git checkout (a plain export) split stops red and says it needs origin/main",
     (lambda d: (lambda r: r.returncode == 1 and "needs a checkout with origin/main" in r.stderr and "Traceback" not in r.stderr)(
         subprocess.run([sys.executable, "-I", os.path.join(HERE, "base_checks.py"), "split", ":a:integration", "*Foo*"],
                        capture_output=True, text=True, cwd=d,
                        env=dict(os.environ, GIT_CEILING_DIRECTORIES=os.path.dirname(d)))))(tempfile.mkdtemp())),
    ("must_pick: a renamed file meets its row by its old path (--no-renames)", (lambda d: (
        [subprocess.run(["git", *a], cwd=d, capture_output=True, check=True) for a in (
            ["init", "-q", "-b", "main"], ["config", "user.email", "t@t"], ["config", "user.name", "t"])],
        os.makedirs(os.path.join(d, "a")), open(os.path.join(d, "a", "pets.tsv"), "w").write("x\ny\nz\n"),
        [subprocess.run(["git", *a], cwd=d, capture_output=True, check=True) for a in (
            ["add", "-A"], ["commit", "-q", "-m", "base"], ["update-ref", "refs/remotes/origin/main", "HEAD"],
            ["mv", "a/pets.tsv", "a/pets2.tsv"], ["commit", "-q", "-m", "rename"])],
        subprocess.run([sys.executable, "-I", "-c", "import sys; sys.path.insert(0, sys.argv[1]); import base_checks as b;"
                        " print(sorted(b.must_changed()))", HERE], cwd=d, capture_output=True, text=True).stdout.strip())[-1]
     == "['a/pets.tsv', 'a/pets2.tsv']")(tempfile.mkdtemp())),
    ("must_pick wiring: split sees origin/main (full checkout), and every later step runs the split's modules and tests",
     "fetch-depth: 0" in job(focused, "split") and "modules: ${{ steps.split.outputs.modules }}" in job(focused, "split")
     and "tests: ${{ steps.split.outputs.tests }}" in job(focused, "split")
     and job(focused, "focused").count("MODULES: ${{ needs.split.outputs.modules }}") == 3
     and "MODULES: ${{ inputs.module }}" not in job(focused, "focused") + job(focused, "merge")
     and "TESTS: ${{ needs.split.outputs.tests }}" in job(focused, "merge") and "inputs.tests }}" not in job(focused, "merge")),
]


def main():
    bad = [n for n, ok in CASES if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"BASE-CHECKS-FIXTURES cases={len(CASES)} ok={len(CASES) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
