#!/usr/bin/env python3
"""What does this push run? One decision, made once in Batch boot's `scope` job (Ryan 2026-12-19).

  main          the server start and its checks. The release ran its tests before the merge; the daily run does all of them.
  affected      static checks, unit tests, server start, and the in-game tests affected_tests.py picked (base.yml).
  full          the same, with the six parts of the whole suite instead of the picks (nightly-ci.yml). No test runs twice.
  none          a worker branch that changes documents only.
  short         a release (integ/**) whose short runs passed (short_release.py): static checks, unit tests and the server
                start, no in-game tests (Ryan 2026-12-20). The daily run on main stays the safety net.
A release (integ/**) also follows the daily run on main: see daily.py. Prints `mode=<...> (why)`; the picks are in .data/ci.
Anything that goes wrong here ends with an error, never with a smaller plan.
Usage: python3 -I tools/ci/release_plan.py <git ref> [base, default origin/main]
"""
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import daily  # noqa: E402
import ran_once  # noqa: E402
import short_release  # noqa: E402

PICKS, TABLE = os.path.join(".data", "ci", "affected-tests.txt"), os.path.join(".data", "ci", "selection.tsv")


def decide(ref, first, daily_rule, in_source, short_rule=lambda: (False, [])):
    """-> (mode, why, extra [(module, class, why)]). first: the selector's first line. daily_rule() is asked for releases only.
    in_source() -> {(module, class)} of every test file: a red test that is gone or renamed can't be picked, so everything runs.
    short_rule() -> (short, reasons), short_release.py: a release whose short runs passed skips its release run."""
    mode, why, extra = plan_of(ref, first, daily_rule, in_source)
    if mode in ("affected", "full") and ref.startswith("refs/heads/integ/"):
        short, reasons = short_rule()
        for r in reasons:
            print("  not short: " + r)
        if short:
            return "short", "every merge clean, no harness, CI or gate file, every item and the release commit green in " \
                            "focused and strict runs, the daily run green", []
    return mode, why, extra


def plan_of(ref, first, daily_rule, in_source):
    if ref == "refs/heads/main":
        return "main", "the release ran its tests before the merge", []
    m = re.match(r"mode=(full|affected|none)\b ?(.*)", first)
    if not m:
        raise ValueError(f"the selector gave no mode: {first[:200]!r}")
    mode, why = m.groups()
    if not ref.startswith("refs/heads/integ/"):
        return mode, why, []
    if mode == "none":
        return "full", "a release whose changes lead to no test", []
    if mode == "full":
        return mode, why, []
    kind, text, classes = daily_rule()
    if kind == "full":
        return "full", text, []
    gone = sorted(set(classes) - in_source()) if classes else []
    if gone:
        return "full", f"{gone[0][1]} was red in the {text.split(',')[0]} and is not in the source under that name", []
    return mode, f"{why}; {text}", [(mod, cls, f"red in the {text.split(',')[0]}") for mod, cls in classes]


def read_table(path=TABLE):
    with open(path, encoding="utf-8") as f:
        return [tuple(x.rstrip("\n").split("\t")) for x in f][1:]


def write_picks(rows):
    """Both files from one list, so what runs and what the report expects can't differ."""
    by = {}
    for module, cls, _ in rows:
        by.setdefault(module, set()).add(cls)
    with open(PICKS, "w", encoding="utf-8", newline="\n") as f:
        f.writelines(":" + m.replace("/", ":") + ":integration" + "".join(f" --tests {c}" for c in sorted(cs)) + "\n" for m, cs in sorted(by.items()))
    with open(TABLE, "w", encoding="utf-8", newline="\n") as f:
        f.write("module\tclass\twhy\n" + "".join("\t".join(r) + "\n" for r in sorted(rows)))


def main(argv):
    ref, base = argv[0], argv[1] if len(argv) > 1 else "origin/main"
    first = ""
    if ref != "refs/heads/main":
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "affected_tests.py"), base], capture_output=True, text=True, encoding="utf-8", errors="replace")
        if r.returncode:
            print(r.stdout + r.stderr)
            return 1
        first, _, rest = r.stdout.partition("\n")
        print("\n".join("  " + x for x in rest.splitlines()))
    mode, why, extra = decide(ref, first, daily.fetch, ran_once.expected, lambda: short_release.check("HEAD", base))
    if mode == "affected":
        have = read_table()
        known = {(m, c) for m, c, _ in have}
        write_picks(have + [x for x in extra if x[:2] not in known])
        print("PICKED " + " ".join(sorted(c.split(".")[-1] for _, c, _ in read_table())))
    print(f"mode={mode} ({why})" if not why.startswith("(") else f"mode={mode} {why}")
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
            f.write(f"mode={mode}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
