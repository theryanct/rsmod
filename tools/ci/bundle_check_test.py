#!/usr/bin/env python3
"""Fixtures for tools/ci/bundle_check.py (must-fail and must-pass, option B), run in Batch boot.

Builds a scratch git repo per case (main + feature branches + an integ bundle), fake review
records, a fake bundle run, a fake rail and fake JUnit counts. One case per condition: (a)
merges-only, (b) main merges skipped, (i) the recorded SHIP and its fixed header (sha, scope), (ii) the rail,
(iii) scenario classes in the bundle XML, (iv) the bundle run, (v) clean merges, (vi) records on
the exact sha. Prints BUNDLE-CHECK-FIXTURES cases=N ok=K; exit 1 when any case decides wrongly.
Usage: python3 -I tools/ci/bundle_check_test.py
"""
import hashlib
import os
import shutil
import subprocess
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bundle_check  # noqa: E402
import bundle_shape  # noqa: E402

ENV = dict(os.environ, GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@t", GIT_COMMITTER_NAME="t",
           GIT_COMMITTER_EMAIL="t@t", GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")
SCENARIO = "org.rsmod.content.x.XTest"


def hdr(sha, scope="full", body="looks right\n"):
    return f"Verdict SHIP\nsha: {sha}\nscope: {scope}\n{body}"


def ship(text):
    return {"review": {"verdict": "SHIP", "ship_text": text,
                       "ship_sha256": hashlib.sha256(text.encode("utf-8")).hexdigest()}}


def GOOD(sha):  # a full-scope SHIP recorded on `sha` (recs values may be callables of the sha)
    return ship(hdr(sha))


def delta_of(base):
    return lambda sha: ship(hdr(sha, f"delta {base}"))
INFO = {"databaseId": 7, "status": "completed", "conclusion": "success", "event": "push", "headBranch": "integ/b1"}
JOBS = [("scope", "success"), ("boot", "success"), ("integ / shard 1", "success"), ("integ / shard 2", "success"),
        ("integ / report", "success"), ("rail-gate", "success")]
BOOT = ["BOOT OK after 40s", "op_coverage: 0 gaps in area all (types 0, rows 0)"]
RUN = (INFO, JOBS, BOOT)


def ok_rail(item, text, base, head):
    return [], {}


def g(repo, *a):
    return subprocess.run(["git", "-C", repo, *a], capture_output=True, text=True, check=True, env=ENV).stdout.strip()


def g_rc(repo, *a):
    return subprocess.run(["git", "-C", repo, *a], capture_output=True, text=True, env=ENV).returncode


def commit(repo, name, content=None):
    with open(os.path.join(repo, name), "w") as f:
        f.write(content if content is not None else name)
    g(repo, "add", name)
    g(repo, "commit", "-q", "-m", name)
    return g(repo, "rev-parse", "HEAD")


def feature(repo, name, file=None, content=None):
    g(repo, "checkout", "-q", "-b", name, "main")
    sha = commit(repo, file or name.replace("/", "_"), content)
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", f"Merge {name}", name)
    return sha


def scratch():
    repo = tempfile.mkdtemp(prefix="bct-")
    g(repo, "init", "-q", "-b", "main")
    commit(repo, "m0")
    g(repo, "branch", "integ/b1")
    return repo


def one(repo, rec=GOOD):
    return {"recs": {feature(repo, "feat/a"): rec}}


# --- (a) / (b) ---------------------------------------------------------------------------------
def case_good(repo):
    return one(repo)


def case_main_merged_in(repo):
    out = one(repo)
    g(repo, "checkout", "-q", "main")
    commit(repo, "m1")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge main", "main")
    return out


def case_non_merge(repo):
    out = one(repo)
    commit(repo, "fixup")
    return out


def case_octopus(repo):
    g(repo, "checkout", "-q", "-b", "feat/a", "main"); a = commit(repo, "fa")
    g(repo, "checkout", "-q", "-b", "feat/b", "main"); b = commit(repo, "fb")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Octopus", "feat/a", "feat/b")
    return {"recs": {a: GOOD, b: GOOD}}


def case_rename_subject(repo):
    out = one(repo)
    g(repo, "commit", "-q", "--amend", "-m", "Merge feat/a ← \u0081 bytes")
    return out


def case_empty(repo):
    return {"recs": {}}


def case_one_bad_of_two(repo):
    a = feature(repo, "feat/a")
    feature(repo, "feat/b")  # no record at all
    return {"recs": {a: GOOD}}


# --- (i) the recorded SHIP ---------------------------------------------------------------------
def case_fixes(repo):
    return one(repo, {"review": {"verdict": "FIXES"}})


def case_old_record(repo):  # check_record.py review: verdict + summary only
    return one(repo, {"review": {"verdict": "SHIP", "summary": "Verdict SHIP looks right"}})


def case_hash_mismatch(repo):
    def rec(sha):
        r = GOOD(sha)
        r["review"]["ship_text"] += "edited after recording\n"
        return r
    return one(repo, rec)


def case_header_names_other_sha(repo):
    return one(repo, ship(hdr("a" * 40)))


def case_no_header(repo):  # the pre-header form: scope undeclared
    return one(repo, lambda sha: ship(f"Verdict SHIP\nlooks right\nsha: {sha}\n"))


def case_header_out_of_order(repo):
    return one(repo, lambda sha: ship(f"Verdict SHIP\nscope: full\nsha: {sha}\n"))


def case_header_markdown(repo):
    return one(repo, lambda sha: ship(f"Verdict SHIP\n- **sha:** {sha}\nscope: full\n"))


def case_header_short_sha(repo):
    return one(repo, lambda sha: ship(hdr(sha[:9])))


def case_header_uppercase(repo):
    return one(repo, lambda sha: ship(f"Verdict SHIP\nSHA: {sha}\nScope: full\n"))


def case_header_scope_missing(repo):
    return one(repo, lambda sha: ship(f"Verdict SHIP\nsha: {sha}\nlooks right\n"))


def case_scope_delta_short_base(repo):
    first, item = two_commits(repo)
    return {"recs": {first: GOOD, item: delta_of(first[:9])}}


def case_text_not_ship(repo):  # a hand-made record whose text is not a SHIP
    return one(repo, lambda sha: ship(f"Verdict NO-SHIP\nsha: {sha}\nscope: full\n"))


def case_prose_ignored(repo):  # prose naming shas / deltas below the header never changes scope
    body = ("- CI evidence: run 1 passed with headSha " + "a" * 40 + ", the reviewed sha.\n"
            "Delta base: " + "b" * 40 + "\ndelta: " + "c" * 40 + "\nsha: " + "d" * 40 + "\n")
    return one(repo, lambda sha: ship(hdr(sha, body=body)))


def two_commits(repo):
    g(repo, "checkout", "-q", "-b", "feat/a", "main")
    first = commit(repo, "fa")
    item = commit(repo, "fa_fix")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/a", "feat/a")
    return first, item


def case_delta_good(repo):
    first, item = two_commits(repo)
    return {"recs": {first: GOOD, item: delta_of(first)}}


def case_delta_chain_good(repo):
    g(repo, "checkout", "-q", "-b", "feat/a", "main")
    c1 = commit(repo, "fa")
    c2 = commit(repo, "fa_fix")
    c3 = commit(repo, "fa_fix2")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/a", "feat/a")
    return {"recs": {c1: GOOD, c2: delta_of(c1), c3: delta_of(c2)}}


def case_delta_chain_broken(repo):
    g(repo, "checkout", "-q", "-b", "feat/a", "main")
    c1 = commit(repo, "fa")
    c2 = commit(repo, "fa_fix")
    c3 = commit(repo, "fa_fix2")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/a", "feat/a")
    return {"recs": {c2: delta_of(c1), c3: delta_of(c2)}}  # c1 never reviewed


def case_delta_base_in_main(repo):
    base = g(repo, "rev-parse", "main")
    return one(repo, delta_of(base))


def case_delta_base_unreviewed(repo):
    first, item = two_commits(repo)
    return {"recs": {item: delta_of(first)}}


def case_delta_base_fixes(repo):
    first, item = two_commits(repo)
    return {"recs": {first: {"review": {"verdict": "FIXES"}}, item: delta_of(first)}}


def case_delta_of_itself(repo):
    return one(repo, lambda sha: ship(hdr(sha, f"delta {sha}")))


def case_delta_not_ancestor(repo):
    g(repo, "checkout", "-q", "-b", "other", "main")
    elsewhere = commit(repo, "elsewhere")
    return dict(one(repo, delta_of(elsewhere)), extra={elsewhere: GOOD})


def case_record_on_old_sha(repo):  # (vi): the item was amended after its review
    g(repo, "checkout", "-q", "-b", "feat/a", "main")
    old = commit(repo, "fa")
    g(repo, "commit", "-q", "--amend", "-m", "fa amended")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/a", "feat/a")
    return {"recs": {old: GOOD}}


# --- (ii) / (iii) ------------------------------------------------------------------------------
def case_rail_red(repo):
    return dict(one(repo), rail=lambda i, t, b, h: (["ratchet-guard: baseline grew without a reason"], {}))


def scenario_rail(item, text, base, head):
    return [], {"content/x": [SCENARIO]}


def case_scenario_ran(repo):
    return dict(one(repo), rail=scenario_rail, counts={SCENARIO: (3, 0)})


def case_scenario_missing(repo):
    return dict(one(repo), rail=scenario_rail, counts={"org.rsmod.other.YTest": (3, 0)})


def case_scenario_no_xml(repo):
    return dict(one(repo), rail=scenario_rail, counts=None)


# A short release: its run has no in-game XML, so verify.py's bundle row takes the counts from the
# ticket's focused runs (verify_logic.short_focused + merge_focused, #371). The rules stay bundle_check's.
def short_case(*per_run, ticket=None, trees=None):
    import verify_logic as vl  # noqa: PLC0415
    tk = ticket or {"sha": "f" * 40, "ok": True, "focused": [i for i, _, _ in per_run]}
    runs = {i: {"databaseId": i, "status": "completed", "conclusion": "success", "headSha": "a" * 40,
                "tree": (trees or {}).get(i, "e" * 40)} for i, _, _ in per_run}
    ids, _ = vl.short_focused(tk, "f" * 40, "e" * 40, runs)
    counts = vl.merge_focused([r for r in per_run if r[0] in ids])[0] if ids else None
    return lambda repo: dict(one(repo), rail=scenario_rail, counts=counts)


# --- (iv) the bundle run -----------------------------------------------------------------------
def run_case(info=None, jobs=None, boot=None, drop=False, early=False):
    def build(repo):
        return dict(one(repo), run=None if drop else (dict(INFO, **(info or {})), jobs or JOBS, boot or BOOT), early=early)
    return build


OWN_BASE = [("integ / base", "skipped")]
CALLER_BASE = [("base / static", "success"), ("base / unit", "success"), ("base / ingame", "success"), ("base / verdict", "success")]
NO_SUITE = [j for j in JOBS if not j[0].startswith("integ / ")] + [("integ", "skipped"), ("full", "skipped")]
PICKED = ["mode=affected (decided in scope)"] + BOOT
SHORT = ["mode=short (decided in scope)"] + BOOT
# 3.6 writer: the early route reads the release's early/** run as a short one
EARLY = ["mode=early (decided in scope)"] + BOOT
EARLY_INFO = {"headBranch": "early/rel"}
EARLY_JOBS = NO_SUITE + CALLER_BASE[:2] + CALLER_BASE[3:] + [("base / ingame", "skipped")]


def jobs_with(name, conclusion):
    return [(n, conclusion if n == name else c) for n, c in JOBS]


# --- (v) clean merges --------------------------------------------------------------------------
def conflicted(repo):
    a = feature(repo, "feat/a", file="shared", content="a\n")
    g(repo, "checkout", "-q", "-b", "feat/b", "main")
    b = commit(repo, "shared", "b\n")
    g(repo, "checkout", "-q", "integ/b1")
    assert g_rc(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/b", "feat/b") != 0
    with open(os.path.join(repo, "shared"), "w") as f:
        f.write("a\nb\n")
    g(repo, "add", "shared")
    g(repo, "commit", "-q", "--no-edit")
    return a, b, g(repo, "rev-parse", "HEAD")


def case_conflict_unreviewed(repo):
    a, b, _ = conflicted(repo)
    return {"recs": {a: GOOD, b: GOOD}}


def case_conflict_reviewed(repo):
    a, b, m = conflicted(repo)
    return {"recs": {a: GOOD, b: GOOD, m: GOOD}}


def case_conflict_self_delta(repo):
    a, b, m = conflicted(repo)
    return {"recs": {a: GOOD, b: GOOD, m: lambda sha: ship(hdr(sha, f"delta {sha}"))}}


def case_conflict_delta_first_parent(repo):  # p1 is a merge on the line with no record of its own
    a, b, m = conflicted(repo)
    p1 = g(repo, "rev-parse", f"{m}^1")
    return {"recs": {a: GOOD, b: GOOD, m: delta_of(p1)}}


def case_conflict_delta_reviewed_first_parent(repo):  # p1's own full SHIP + the delta cover it all
    a, b, m = conflicted(repo)
    p1 = g(repo, "rev-parse", f"{m}^1")
    return {"recs": {a: GOOD, b: GOOD, p1: GOOD, m: delta_of(p1)}}


def case_main_merge_with_edit(repo):  # (b) must not hide an edit made inside the main merge
    out = one(repo)
    g(repo, "checkout", "-q", "main")
    commit(repo, "m1")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "--no-commit", "main")
    with open(os.path.join(repo, "sneaked"), "w") as f:
        f.write("edit hidden in the main merge")
    g(repo, "add", "sneaked")
    g(repo, "commit", "-q", "-m", "Merge main")
    return out


def strict_rail_case(repo):  # (ii): the rail must get (second parent, its own SHIP text, p1, merge)
    item = feature(repo, "feat/a")
    text = hdr(item, body="ratchet-guard: grew for a reason\n")
    merge = g(repo, "rev-parse", "HEAD")
    p1 = g(repo, "rev-parse", "HEAD^1")

    def rail(sha, ship_text, base, head):
        if sha != item or ship_text != text or base != p1 or head != merge:
            return [f"rail called with {sha[:9]} {base[:9]}..{head[:9]} / wrong text"], {}
        return [], {}
    return {"recs": {item: ship(text)}, "rail": rail}


# (ii) on real git ranges: a stand-in for ratchet-guard that reads the range bundle_check passes.
BASELINE = "baseline.txt"


def growth_rail(repo):
    """ratchet-guard in miniature: lines the range adds to BASELINE need `ratchet-guard:` in the SHIP."""
    def rail(item, text, base, head):
        stat = g(repo, "diff", "--numstat", base, head, "--", BASELINE)
        added = int(stat.split()[0]) if stat else 0
        if added and "ratchet-guard:" not in text:
            return [f"ratchet-guard: {BASELINE} +{added} without a reason"], {}
        return [], {}
    return rail


def grow_baseline(repo, lines, top=False):
    path = os.path.join(repo, BASELINE)
    with open(path) as f:
        old = f.read()
    new = "".join(f"{x}\n" for x in lines)
    commit(repo, BASELINE, new + old if top else old + new)


def stacked(repo, b_grows):
    """feat/a grows the baseline (with its reason) and merges; feat/b then branches off the batch
    line, so main..feat/b holds feat/a's growth too, and merges after it. The baseline starts on
    main (merged into the bundle first, a skipped main merge)."""
    g(repo, "checkout", "-q", "main")
    commit(repo, BASELINE, "base\n")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge main", "main")
    g(repo, "checkout", "-q", "-b", "feat/a", "main")
    grow_baseline(repo, ["a1", "a2", "a3"])
    a = g(repo, "rev-parse", "HEAD")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/a", "feat/a")
    g(repo, "checkout", "-q", "-b", "feat/b", "integ/b1")
    if b_grows:
        grow_baseline(repo, ["b1"])
    else:
        commit(repo, "fb")
    b = g(repo, "rev-parse", "HEAD")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/b", "feat/b")
    reason = lambda sha: ship(hdr(sha, body="ratchet-guard: a's three rows, sourced\n"))
    return {"recs": {a: reason, b: GOOD}, "rail": growth_rail(repo)}


def case_stacked_clean(repo):  # feat/b adds no rows: feat/a's growth is not charged to it
    return stacked(repo, b_grows=False)


def case_stacked_grows(repo):  # must-fail: feat/b's own new row still needs its reason
    return stacked(repo, b_grows=True)


def off_stage(repo, c_grows):
    """feat/a grows the baseline and merges; feat/c branches off main (not the batch line)."""
    out = stacked(repo, b_grows=False)
    g(repo, "checkout", "-q", "-b", "feat/c", "main")
    if c_grows:
        grow_baseline(repo, ["c1"], top=True)  # at the top: merges cleanly beside feat/a's rows
    else:
        commit(repo, "fc")
    c = g(repo, "rev-parse", "HEAD")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/c", "feat/c")
    out["recs"][c] = GOOD
    return out


def case_off_stage_clean(repo):
    return off_stage(repo, c_grows=False)


def case_off_stage_grows(repo):  # must-fail: an off-main item's own growth without a reason
    return off_stage(repo, c_grows=True)


def case_edit_in_merge(repo):
    g(repo, "checkout", "-q", "-b", "feat/a", "main")
    a = commit(repo, "fa")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "--no-commit", "feat/a")
    with open(os.path.join(repo, "sneaked"), "w") as f:
        f.write("not in any constituent")
    g(repo, "add", "sneaked")
    g(repo, "commit", "-q", "-m", "Merge feat/a")
    return {"recs": {a: GOOD}}


CASES = [  # (name, builder, expected ok)
    ("pass: one gated constituent, green run", case_good, True),
    ("pass (b): main merged into the bundle", case_main_merged_in, True),
    ("pass: non-ASCII merge subject decodes", case_rename_subject, True),
    ("fail (a): non-merge commit on the bundle line", case_non_merge, False),
    ("fail (a): octopus merge on the bundle line", case_octopus, False),
    ("fail: bundle with no constituents", case_empty, False),
    ("fail (i): second constituent has no record", case_one_bad_of_two, False),
    ("fail (i): review verdict FIXES", case_fixes, False),
    ("fail (i): SHIP recorded without its file (old command)", case_old_record, False),
    ("fail (i): SHIP text does not match its sha256", case_hash_mismatch, False),
    ("fail (i): header names another sha", case_header_names_other_sha, False),
    ("fail (i): no header (scope undeclared)", case_no_header, False),
    ("fail (i): header lines out of order", case_header_out_of_order, False),
    ("fail (i): header line in markdown", case_header_markdown, False),
    ("fail (i): header with a short sha", case_header_short_sha, False),
    ("fail (i): header keys in upper case", case_header_uppercase, False),
    ("fail (i): header without a scope line", case_header_scope_missing, False),
    ("fail (i): scope delta with a short base", case_scope_delta_short_base, False),
    ("fail (i): recorded text is not a SHIP", case_text_not_ship, False),
    ("pass (i): sha/delta prose below the header is never parsed", case_prose_ignored, True),
    ("pass (i): delta onto a reviewed ancestor", case_delta_good, True),
    ("pass (i): delta chain onto a full review", case_delta_chain_good, True),
    ("pass (i): delta onto a base already in main", case_delta_base_in_main, True),
    ("fail (i): delta chain whose root was never reviewed", case_delta_chain_broken, False),
    ("fail (i): delta base never reviewed", case_delta_base_unreviewed, False),
    ("fail (i): delta base reviewed FIXES", case_delta_base_fixes, False),
    ("fail (i): delta of the sha itself", case_delta_of_itself, False),
    ("fail (i): delta base not an ancestor", case_delta_not_ancestor, False),
    ("fail (vi): SHIP recorded on the item's pre-amend sha", case_record_on_old_sha, False),
    ("fail (ii): constituent rail row red", case_rail_red, False),
    ("pass (ii): rail gets the second parent and its SHIP text", strict_rail_case, True),
    ("pass (iii): scenario class ran in the bundle XML", case_scenario_ran, True),
    ("fail (iii): scenario class absent from the bundle XML", case_scenario_missing, False),
    ("fail (iii): no bundle XML for scenario classes (full mode without XML still fails)", case_scenario_no_xml, False),
    ("pass (iii) short: the scenario class ran green in the ticket's focused run",
     short_case((5, "focused-xml-a-1", {SCENARIO: (3, 0)})), True),
    ("pass (iii) short: two focused runs, the class in the second",
     short_case((5, "focused-xml-a-1", {"org.rsmod.other.YTest": (2, 0)}), (7, "focused-xml-a-2", {SCENARIO: (1, 0)})), True),
    ("fail (iii) short: the class is not in the focused run",
     short_case((5, "focused-xml-a-1", {"org.rsmod.other.YTest": (3, 0)})), False),
    ("fail (iii) short: the class is red in the focused run", short_case((5, "focused-xml-a-1", {SCENARIO: (3, 1)})), False),
    ("fail (iii) short: the class has only skipped tests", short_case((5, "focused-xml-a-1", {SCENARIO: (0, 0)})), False),
    ("fail (iii) short: a focused run has no artifact", short_case((5, None, {})), False),
    ("fail (iii) short: no ticket for this sha",
     short_case((5, "focused-xml-a-1", {SCENARIO: (3, 0)}), ticket={"sha": "b" * 40, "ok": True, "focused": [5]}), False),
    ("fail (iii) short: the focused run is on another tree",
     short_case((5, "focused-xml-a-1", {SCENARIO: (3, 0)}), trees={5: "d" * 40}), False),
    ("fail (iv): no bundle run", run_case(drop=True), False),
    ("fail (iv): bundle run red", run_case(info={"conclusion": "failure"}), False),
    ("fail (iv): bundle run cancelled", run_case(info={"conclusion": "cancelled"}), False),
    ("fail (iv): bundle run still in progress", run_case(info={"status": "in_progress", "conclusion": None}), False),
    ("fail (iv): dispatched run", run_case(info={"event": "workflow_dispatch"}), False),
    ("fail (iv): run from a non-integ branch", run_case(info={"headBranch": "feat/a"}), False),
    ("fail (iv): an integ shard red", run_case(jobs=jobs_with("integ / shard 2", "failure")), False),
    ("pass (iv): the suite's own base skipped, Batch boot's green", run_case(jobs=JOBS + OWN_BASE + CALLER_BASE), True),
    ("fail (iv): the suite's own base red beside Batch boot's green one", run_case(jobs=JOBS + [("integ / base", "failure")] + CALLER_BASE), False),
    ("fail (iv): the suite's own base skipped, Batch boot's missing", run_case(jobs=JOBS + OWN_BASE), False),
    ("fail (iv): the suite's own base skipped, Batch boot's red", run_case(jobs=JOBS + OWN_BASE + CALLER_BASE[:2] + CALLER_BASE[3:] + [("base / ingame", "failure")]), False),
    ("pass (iv): the suite's own base skipped, Batch boot left the in-game tests to the suite", run_case(jobs=JOBS + OWN_BASE + CALLER_BASE[:2] + CALLER_BASE[3:] + [("base / ingame", "skipped")]), True),
    ("fail (iv): the same without base's verdict", run_case(jobs=JOBS + OWN_BASE + CALLER_BASE[:2] + [("base / ingame", "skipped")]), False),
    ("pass (iv): only the picked tests, all of base green", run_case(jobs=NO_SUITE + CALLER_BASE, boot=PICKED), True),
    ("fail (iv): only the picked tests, and they were skipped", run_case(jobs=NO_SUITE + CALLER_BASE[:2] + CALLER_BASE[3:] + [("base / ingame", "skipped")], boot=PICKED), False),
    ("fail (iv): only the picked tests, and they are red", run_case(jobs=NO_SUITE + CALLER_BASE[:2] + CALLER_BASE[3:] + [("base / ingame", "failure")], boot=PICKED), False),
    ("fail (iv): only the picked tests, and base is missing", run_case(jobs=NO_SUITE, boot=PICKED), False),
    ("fail (iv): the picked tests ran, but the run does not say so", run_case(jobs=NO_SUITE + CALLER_BASE), False),
    ("fail (iv): the picked tests and the whole suite both ran", run_case(jobs=JOBS + CALLER_BASE, boot=PICKED), False),
    ("fail (iv): a later mode line says the whole suite, and it did not run", run_case(jobs=NO_SUITE + CALLER_BASE, boot=PICKED + ["mode=full (decided in scope)"]), False),
    ("fail (iv): mode=full without the suite, base green", run_case(jobs=NO_SUITE + CALLER_BASE, boot=["mode=full (decided in scope)"] + BOOT), False),
    ("pass (iv): a short release, static checks and unit tests green, no in-game tests",
     run_case(jobs=NO_SUITE + CALLER_BASE[:2] + CALLER_BASE[3:] + [("base / ingame", "skipped")], boot=SHORT), True),
    ("fail (iv): a short release whose in-game tests ran anyway, or whose suite ran", run_case(jobs=NO_SUITE + CALLER_BASE, boot=SHORT), False),
    ("fail (iv): a short release with the whole suite", run_case(jobs=JOBS + CALLER_BASE[:2] + CALLER_BASE[3:] + [("base / ingame", "skipped")], boot=SHORT), False),
    ("fail (iv): a short release with a red unit test, or without base's verdict", run_case(
        jobs=NO_SUITE + [("base / static", "success"), ("base / unit", "failure"), ("base / ingame", "skipped"), ("base / verdict", "failure")], boot=SHORT), False),
    ("fail (iv): a short release without base at all", run_case(jobs=NO_SUITE, boot=SHORT), False),
    ("pass (iv) early: the early/** run, mode=early, static checks and unit tests green, no in-game tests",
     run_case(info=EARLY_INFO, jobs=EARLY_JOBS, boot=EARLY, early=True), True),
    ("fail (iv) early: an early-route release whose run is on integ/**",
     run_case(jobs=EARLY_JOBS, boot=EARLY, early=True), False),
    ("fail (iv) early: the early run's plan says short, not early",
     run_case(info=EARLY_INFO, jobs=EARLY_JOBS, boot=SHORT, early=True), False),
    ("fail (iv) early: no mode line at all", run_case(info=EARLY_INFO, jobs=EARLY_JOBS, early=True), False),
    ("fail (iv) early: an early run outside the early route (needs integ/**)",
     run_case(info=EARLY_INFO, jobs=EARLY_JOBS, boot=EARLY), False),
    ("fail (iv) early: its in-game tests ran", run_case(info=EARLY_INFO, jobs=NO_SUITE + CALLER_BASE, boot=EARLY, early=True),
     False),
    ("fail (iv) early: an integ shard ran", run_case(info=EARLY_INFO, jobs=EARLY_JOBS + [("integ / shard 1", "success")],
                                                    boot=EARLY, early=True), False),
    ("fail (iv) early: the early run red", run_case(info=dict(EARLY_INFO, conclusion="failure"), jobs=EARLY_JOBS, boot=EARLY,
                                                   early=True), False),
    ("fail (iv) early: a red unit test", run_case(info=EARLY_INFO, jobs=[(n, "failure" if n == "base / unit" else c)
                                                                         for n, c in EARLY_JOBS], boot=EARLY, early=True), False),
    ("fail (iv): the suite's own base skipped, Batch boot's skipped", run_case(jobs=JOBS + OWN_BASE + [("base", "skipped")]), False),
    ("fail (iv): a shard skipped", run_case(jobs=JOBS + OWN_BASE + CALLER_BASE + [("integ / shard 9", "skipped")]), False),
    ("fail (iv): no integ report job", run_case(jobs=[j for j in JOBS if j[0] != "integ / report"]), False),
    ("fail (iv): boot red", run_case(jobs=jobs_with("boot", "failure")), False),
    ("fail (iv): rail-gate red", run_case(jobs=jobs_with("rail-gate", "failure")), False),
    ("fail (iv): no C1 line in boot", run_case(boot=["BOOT OK after 40s"]), False),
    ("fail (iv): C1 FAIL line", run_case(boot=["op_coverage: FAIL no runtime dump in x"]), False),
    ("fail (v): conflicted merge without its own SHIP", case_conflict_unreviewed, False),
    ("pass (v): conflicted merge with its own SHIP", case_conflict_reviewed, True),
    ("fail (v): an edit inside a merge commit", case_edit_in_merge, False),
    ("fail (v): conflicted merge whose SHIP is a delta of itself", case_conflict_self_delta, False),
    ("fail (v): conflicted merge's delta onto an unreviewed first parent", case_conflict_delta_first_parent, False),
    ("pass (v): conflicted merge's delta onto a first parent with its own SHIP", case_conflict_delta_reviewed_first_parent, True),
    ("fail (b)+(v): an edit inside a main merge", case_main_merge_with_edit, False),
    ("pass (ii): item stacked on the batch line is not charged earlier items' rows", case_stacked_clean, True),
    ("fail (ii): item stacked on the batch line, its own row without a reason", case_stacked_grows, False),
    ("pass (ii): item off main after a growing item", case_off_stage_clean, True),
    ("fail (ii): item off main, its own row without a reason", case_off_stage_grows, False),
]


SHA = "b" * 40
BASE = "c" * 40  # reviewed full; an ancestor of SHA, not in main
# SHA already has a full SHIP: re-recording it as `delta <itself>` must still refuse (base == sha),
# not pass through the recursion into its own earlier record.
RECORD_RECS = {BASE: ship(hdr(BASE)), SHA: ship(hdr(SHA)), "e" * 40: {"review": {"verdict": "FIXES"}}}


def rec_is_ancestor(a, b):  # like git: a commit is its own ancestor, so `base == sha` must refuse
    return b is not None


RECORD_CASES = [  # tools/ci/record_ship.py refusal(): (name, text, may record)
    ("record: full header", hdr(SHA), True),
    ("record: delta onto a reviewed ancestor", hdr(SHA, f"delta {BASE}"), True),
    ("record: prose naming other shas below the header",
     hdr(SHA, body=f"- CI evidence: passed with headSha {'a' * 40}, the reviewed sha.\nDelta base: {'a' * 40}\n"), True),
    ("record: trailing spaces on header lines", f"Verdict SHIP  \nsha: {SHA} \nscope: full\t\n", True),
    ("record refuses: no header", "Verdict SHIP\nfine\n", False),
    ("record refuses: FIXES", f"Verdict FIXES\nsha: {SHA}\nscope: full\n", False),
    ("record refuses: header names another sha", hdr("a" * 40), False),
    ("record refuses: short header sha", hdr(SHA[:9]), False),
    ("record refuses: bold header key", f"Verdict SHIP\n**sha:** {SHA}\nscope: full\n", False),
    ("record refuses: scope missing", f"Verdict SHIP\nsha: {SHA}\n", False),
    ("record refuses: unknown scope", f"Verdict SHIP\nsha: {SHA}\nscope: partial\n", False),
    ("record refuses: delta of itself", hdr(SHA, f"delta {SHA}"), False),
    ("record refuses: delta base never reviewed", hdr(SHA, f"delta {'f' * 40}"), False),
    ("record refuses: delta base reviewed FIXES", hdr(SHA, f"delta {'e' * 40}"), False),
    ("record refuses: delta with a short base", hdr(SHA, "delta ccccccccc"), False),
    ("record refuses: full-width header (no normalising)", f"Verdict SHIP\n\uff53ha: {SHA}\nscope: full\n", False),
]


def shape_cases():
    """bundle_shape.py: the same decision before the run."""
    def tried(build, rail=ok_rail):
        repo = scratch()
        try:
            g(repo, "checkout", "-q", "integ/b1")
            recs = build(repo)
            sha = g(repo, "rev-parse", "HEAD")
            ok, out = bundle_shape.shape(repo, sha, lambda s: recs[s](s) if s in recs else None, rail, "main")
            return len(bundle_shape.brought_in(repo, sha, "main")), ok, "\n".join(out)
        finally:
            shutil.rmtree(repo, ignore_errors=True)

    def two(repo):
        return {feature(repo, "feat/a"): GOOD, feature(repo, "feat/b"): GOOD}

    def fix_on_top(repo):
        recs = two(repo)
        recs[commit(repo, "fix")] = GOOD
        return recs

    def fix_merged(repo):
        recs = two(repo)
        g(repo, "checkout", "-q", "-b", "fix")
        recs[commit(repo, "fix")] = GOOD
        g(repo, "checkout", "-q", "integ/b1")
        g(repo, "merge", "-q", "--no-ff", "-m", "Merge fix", "fix")
        return recs

    def conflict(repo, unreviewed=False):
        a, b = feature(repo, "feat/a"), None
        g(repo, "checkout", "-q", "-b", "feat/b", "main")
        b = commit(repo, "feat_a", "other words")
        g(repo, "checkout", "-q", "integ/b1")
        g_rc(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/b", "feat/b")
        commit(repo, "feat_a", "both")
        return {a: GOOD} if unreviewed else {a: GOOD, b: GOOD}

    def main_merged(repo):
        return case_main_merged_in(repo)["recs"]

    n, ok, out = tried(two)
    yield "shape: two reviewed branches are accepted, and it says the run is assumed", n == 2 and ok and "assumed green" in out
    n, ok, out = tried(fix_on_top)
    yield "shape: a reviewed fix directly on the line is refused before the run", n == 2 and not ok and "not a merge" in out and "REFUSED" in out
    n, ok, out = tried(fix_merged)
    yield "shape: the same fix as a merge is accepted", n == 3 and ok
    n, ok, out = tried(lambda repo: {list(two(repo))[0]: GOOD})
    yield "shape: a branch without its SHIP is refused", not ok
    n, ok, out = tried(two, lambda *a: (["ci-rail: no reason"], {}))
    yield "shape: a red rail row is refused", not ok and "ci-rail" in out
    n, ok, out = tried(conflict)
    yield "shape: a last merge with a conflict only still needs its own SHIP", ok and "still needed: a SHIP" in out
    n, ok, out = tried(lambda repo: conflict(repo, True))
    yield "shape: that excuses nothing else", not ok
    n, ok, out = tried(two, lambda *a: ([], {"content/x": [SCENARIO]}))
    yield "shape: names the tests the run must contain", ok and SCENARIO in out
    yield "shape: a branch that only took main in is no release line", tried(main_merged)[0] == 1


def main():
    import record_ship  # noqa: PLC0415

    ok = 0
    for name, text, want in RECORD_CASES:
        got = record_ship.refusal(SHA, text, rec_is_ancestor, RECORD_RECS.get) is None
        good = got == want
        ok += good
        print(f"{'ok  ' if good else 'BAD '} {name}: {'records' if got else 'refuses'}")
    # Release events (12-23): a recorded SHIP is then posted as the commit status, and its result is the exit code; a
    # refused text returns before the post. Read from the source: main() writes the real record store.
    import inspect  # noqa: PLC0415
    body = inspect.getsource(record_ship.main)
    post = "return ship_status.write(sha, ship_status.Gh(), ship_status.load_record(sha))"
    good = post in body and body.index("if why:") < body.index("check_record.write_section") < body.index(post)
    ok += good
    print(f"{'ok  ' if good else 'BAD '} record_ship posts the SHIP status after the record, never after a refusal")
    for name, build, want in CASES:
        repo = scratch()
        try:
            g(repo, "checkout", "-q", "integ/b1")
            spec = build(repo)
            recs = dict(spec.get("extra", {}), **spec["recs"])

            def load(sha, recs=recs):
                v = recs.get(sha)
                return v(sha) if callable(v) else v
            got, lines, detail = bundle_check.check(
                repo, g(repo, "rev-parse", "HEAD"), load, main_ref="main",
                run=spec.get("run", RUN), rail=spec.get("rail", ok_rail), counts=spec.get("counts", {}),
                early=spec.get("early", False))
        finally:
            shutil.rmtree(repo, ignore_errors=True)
        good = got == want
        ok += good
        print(f"{'ok  ' if good else 'BAD '} {name}: got {'pass' if got else 'fail'} ({detail})")
        if not good:
            print("\n".join("     " + l for l in lines))
    shapes = list(shape_cases())
    for name, good in shapes:
        ok += bool(good)
        print(f"{'ok  ' if good else 'BAD '} {name}")
    total = len(CASES) + len(RECORD_CASES) + 1 + len(shapes)  # + 1: record_ship's status post
    print(f"BUNDLE-CHECK-FIXTURES cases={total} ok={ok}")
    return 0 if ok == total else 1


if __name__ == "__main__":
    sys.exit(main())
