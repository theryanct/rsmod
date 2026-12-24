#!/usr/bin/env python3
"""Fixtures for tools/ci/verify_modes.py (must-fail and must-pass), run in Batch boot.
Prints VERIFY-MODES-FIXTURES cases=N ok=K; exit 1 when any case decides wrongly.
Usage: python3 -I tools/ci/verify_modes_test.py
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import verify_modes as vm  # noqa: E402
import gate_eval as ge  # noqa: E402

CONTENT = ["content/quests/specs/x.toml", "content/quests/src/main/kotlin/X.kt"]
DOCS = ["docs/a.md", "README.md"]
MIXED = ["docs/a.md", "content/x/src/main/kotlin/X.kt"]
SG = ["questcheck: ", "oplabel-miss: ", "BASELINE-RATCHET ", "STRICT-GATE-FIXTURES cases="]
NO_RATCHET_LOG = ["questcheck: 155 quests", "oplabel-miss: 0", "STRICT-GATE-FIXTURES cases=57 ok=57"]
GREEN = dict(run_done=True, run_ok=True, scope_ok=True, scope_said_docs=True, gate_ok=True)


def row(paths, **over):
    return vm.docs_row(paths, **dict(GREEN, **over))[0]


CASES = [  # (name, got, want)
    # Q6 must-fail
    ("fail: code file in a 'docs' diff is not docs-only", vm.is_docs_only(MIXED), False),
    ("fail: code file in a 'docs' diff -> docs row fails", row(MIXED), False),
    ("fail: CI code=false but verify finds code -> mismatch",
     vm.plan("fix/x", False, MIXED, boot_ran=False, scope_said_docs=True), "mismatch"),
    ("fail: docs row without SCOPE code=false", row(DOCS, scope_said_docs=False), False),
    ("fail: docs row with rail-gate failed", row(DOCS, gate_ok=False), False),
    ("fail: docs row with scope failed", row(DOCS, scope_ok=False), False),
    ("fail: docs row on an unfinished run", row(DOCS, run_done=False), False),
    ("fail: empty diff is not docs-only", vm.is_docs_only([]), False),
    # Q6 must-pass / routing
    ("pass: docs-only head -> docs row passes", row(DOCS), True),
    ("route: docs-only head -> docs", vm.plan("fix/x", False, DOCS, boot_ran=False, scope_said_docs=True), "docs"),
    ("route: docs-only but CI ran boot -> normal", vm.plan("fix/x", False, DOCS, boot_ran=True, scope_said_docs=False), "normal"),
    ("route: docs on integ/** -> normal", vm.plan("integ/b1", False, DOCS, boot_ran=False, scope_said_docs=False), "normal"),
    ("route: docs on main -> normal", vm.plan("main", False, DOCS, boot_ran=False, scope_said_docs=False), "normal"),
    ("route: docs in bundle mode -> normal", vm.plan("feat/x", True, DOCS, boot_ran=False, scope_said_docs=True), "normal"),
    ("route: code head -> normal", vm.plan("fix/x", False, MIXED, boot_ran=True, scope_said_docs=False), "normal"),
    # Q5
    ("fail-safe: bundle sha also pushed to feat/ -> bundle mode",
     vm.pick_run([{"headBranch": "feat/x", "databaseId": 2}, {"headBranch": "integ/b9", "databaseId": 1}]),
     ({"headBranch": "integ/b9", "databaseId": 1}, True)),
    ("pick: latest integ run of several",
     vm.pick_run([{"headBranch": "integ/b9", "databaseId": 3}, {"headBranch": "integ/b8", "databaseId": 1}])[0]["databaseId"], 3),
    ("pick: worker sha -> latest run, not bundle",
     vm.pick_run([{"headBranch": "fix/a", "databaseId": 5}, {"headBranch": "fix/b", "databaseId": 4}]),
     ({"headBranch": "fix/a", "databaseId": 5}, False)),
    ("pick: no runs", vm.pick_run([]), (None, False)),
    # main-mode static-gates: the ratchet step is off on main
    ("pass: main, no ratchet line -> static-gates complete",
     vm.missing_signals(vm.row_signals("static-gates", SG, "main"), NO_RATCHET_LOG), []),
    ("fail: worker, no ratchet line -> ratchet signal missing",
     vm.missing_signals(vm.row_signals("static-gates", SG, "full"), NO_RATCHET_LOG), ["BASELINE-RATCHET "]),
    ("fail: main, another gate silent -> still missing",
     vm.missing_signals(vm.row_signals("static-gates", SG, "main"), NO_RATCHET_LOG[1:]), ["questcheck: "]),
    # empty worker diff (round-2 follow-up)
    ("route: empty worker diff -> empty", vm.plan("feat/x", False, [], False, False), "empty"),
    ("route: empty diff on main -> normal", vm.plan("main", False, [], True, False), "normal"),
    ("route: empty diff on a bundle sha -> normal", vm.plan("feat/x", True, [], True, False), "normal"),
    # the shared matcher Run.signals uses
    ("match: alternation", vm.signal_hit("A |B ", "x B y"), True),
    ("match: echo source line never counts", vm.signal_hit("SCOPE code=", 'echo "SCOPE code=false"'), False),
    ("keep: boot row signals unchanged on main", vm.row_signals("boot", ["BOOT OK after "], "main"), ["BOOT OK after "]),
    # 3.6 writer: the early route opens only on an early/** run, for a diff outside tools/ and .github/, when the installed
    # gate_eval reads this record version
    ("pin: EARLY_SHUT_PATHS equals gate_eval's", vm.EARLY_SHUT_PATHS, ge.EARLY_SHUT_PATHS),
    ("pick_early: the newest early/** run", vm.pick_early([{"headBranch": "feat/x", "databaseId": 9},
                                                           {"headBranch": "early/r", "databaseId": 8},
                                                           {"headBranch": "early/r", "databaseId": 7}])["databaseId"], 8),
    ("pick_early: none", vm.pick_early([{"headBranch": "feat/x", "databaseId": 9}]), None),
    ("early_open: content diff, gate reads version 1 -> open", vm.early_open(CONTENT, 1, 1), None),
    ("must-fail early_open: a tools/ path", "tools/ci/x.py" in (vm.early_open(CONTENT + ["tools/ci/x.py"], 1, 1) or ""), True),
    ("must-fail early_open: a .github/ path", ".github/" in (vm.early_open(CONTENT + [".github/workflows/a.yml"], 1, 1) or ""),
     True),
    ("must-fail early_open: no gate_eval installed (or no EARLY_ROUTE)", vm.early_open(CONTENT, None, 1) is None, False),
    ("must-fail early_open: the gate reads another version", vm.early_open(CONTENT, 2, 1) is None, False),
    ("must-fail early_open: an empty diff", vm.early_open([], 1, 1) is None, False),
    ("route: early on early/** -> early", vm.plan("early/r", False, CONTENT, True, False, early=True), "early"),
    ("route: early shut on early/** -> normal", vm.plan("early/r", False, CONTENT, True, False, early=False), "normal"),
    ("must-fail route: early never on a bundle", vm.plan("early/r", True, CONTENT, True, False, early=True), "normal"),
    ("must-fail route: early never off early/**", vm.plan("feat/x", False, CONTENT, True, False, early=True), "normal"),
    ("must-fail route: early never on integ/**", vm.plan("integ/b", False, CONTENT, True, False, early=True), "normal"),
]


def main():
    ok = 0
    for name, got, want in CASES:
        good = got == want
        ok += good
        print(f"{'ok  ' if good else 'BAD '} {name}" + ("" if good else f": got {got!r}, want {want!r}"))
    print(f"VERIFY-MODES-FIXTURES cases={len(CASES)} ok={ok}")
    return 0 if ok == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
