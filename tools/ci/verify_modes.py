#!/usr/bin/env python3
"""Mode decisions for tools/ci/verify.py (manager's reviewed answers Q5/Q6, 2026-12-12). Pure
functions, so tools/ci/verify_modes_test.py can pin them in Batch boot.

Q5 pick_run: the strictest mode across the sha's Batch boot push runs. If any run is on integ/**,
   the sha is a bundle: use the latest integ run (a bundle sha hand-pushed to feat/ would otherwise
   skip the bundle row).
Q6 plan: a docs-only worker head. Only off main/integ and outside bundle mode, when verify's own
   diff (merge-base with origin/main, --no-renames) is non-empty and every path is *.md or docs/**,
   and CI did not run boot anyway. Then the only row is `docs-only` (docs_row). If CI's scope said
   code=false but verify's diff has code, that row FAILS ("mismatch").
"""


def is_docs(path):
    return path.endswith(".md") or path.startswith("docs/")


def is_docs_only(paths):
    return bool(paths) and all(is_docs(p) for p in paths)


def pick_run(runs):
    """runs: newest first, each with headBranch. -> (run or None, bundle?)"""
    integ = [r for r in runs if (r.get("headBranch") or "").startswith("integ/")]
    if integ:
        return integ[0], True
    return (runs[0] if runs else None), False


def pick_early(runs):
    """3.6 writer: the newest push run of the sha on early/** (runs newest first), or None. Only asked when the sha has no
    integ/** run: a release with one is verified as that bundle, as before."""
    return next((r for r in runs if (r.get("headBranch") or "").startswith("early/")), None)


# 3.6 D5: a release that changes anything here is never early (gate_eval.EARLY_SHUT_PATHS; verify_modes_test pins both).
EARLY_SHUT_PATHS = ("tools/", ".github/")


def early_open(paths_nr, gate_version, own_version):
    """-> None when verify may write the early route for this diff, else why not. gate_version: EARLY_ROUTE of the gate_eval
    the owner installed (None: none, or unreadable); own_version: the record format this verify writes."""
    if gate_version is None or gate_version != own_version:
        return f"the installed gate_eval reads early record version {gate_version!r}, this verify writes {own_version}"
    if not paths_nr:
        return "an empty diff"
    shut = sorted(p for p in paths_nr if p.startswith(EARLY_SHUT_PATHS))
    if shut:
        return "the release changes " + ", ".join(shut[:3]) + " (never early: integ route)"
    return None


def plan(branch, bundle, paths_nr, boot_ran, scope_said_docs, early=False):
    """-> "normal" | "docs" | "mismatch" | "empty" | "early". early: early_open() said yes for a run on early/**."""
    if bundle or branch == "main" or branch.startswith("integ/"):
        return "normal"
    if early and branch.startswith("early/"):
        return "early"
    if not paths_nr:  # worker head with nothing since the merge base: no record may vouch for it
        return "empty"
    docs = is_docs_only(paths_nr)
    if docs and not boot_ran:
        return "docs"
    if scope_said_docs and not docs:
        return "mismatch"
    return "normal"


RATCHET = "BASELINE-RATCHET "


def row_signals(row, signals, mode):
    """Signals a ci-run row must find. On main the Baseline ratchet step is off
    (batch-boot.yml: `if: github.ref != 'refs/heads/main'`), so its line can never appear there."""
    if mode == "main" and row == "static-gates":
        return [s for s in signals if s != RATCHET]
    return list(signals)


def signal_hit(signal, text):
    """One log line satisfies a signal ("a|b" = either); echo source lines don't count.
    verify.Run.signals uses this too, so the fixtures test the matcher the rows really use."""
    return any(x in text for x in signal.split("|")) and "echo" not in text


def missing_signals(signals, texts):
    """Signals with no log text satisfying them."""
    return [s for s in signals if not any(signal_hit(s, t) for t in texts)]


def docs_row(paths_nr, run_done, run_ok, scope_ok, scope_said_docs, gate_ok):
    """-> (ok, detail) for the `docs-only` row."""
    code = [p for p in paths_nr if not is_docs(p)]
    problems = []
    if code:
        problems.append(f"CI scope said code=false but the diff has code: {code[:5]}")
    if not run_done:
        problems.append("run not finished")
    elif not run_ok:
        problems.append("run not successful")
    if not scope_ok:
        problems.append("scope job did not succeed")
    if not scope_said_docs:
        problems.append("no `SCOPE code=false` in the scope log")
    if not gate_ok:
        problems.append("rail-gate did not succeed")
    if not problems:
        return True, f"docs only ({len(paths_nr)} file(s)); scope code=false; rail-gate success"
    return False, "; ".join(problems)
