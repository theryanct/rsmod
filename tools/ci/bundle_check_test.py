#!/usr/bin/env python3
"""Fixtures for tools/ci/bundle_check.py (must-fail and must-pass, option B), run in Batch boot.

Builds a scratch git repo per case (main + feature branches + an integ bundle), fake review
records, a fake bundle run, a fake rail and fake JUnit counts. One case per condition: (a)
merges-only, (b) main merges skipped, (i) the recorded SHIP and its delta lines, (ii) the rail,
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

ENV = dict(os.environ, GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@t", GIT_COMMITTER_NAME="t",
           GIT_COMMITTER_EMAIL="t@t", GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")
SCENARIO = "org.rsmod.content.x.XTest"


def ship(text="Verdict SHIP\nlooks right\n"):
    return {"review": {"verdict": "SHIP", "ship_text": text,
                       "ship_sha256": hashlib.sha256(text.encode("utf-8")).hexdigest()}}


GOOD = ship()
INFO = {"databaseId": 7, "status": "completed", "conclusion": "success", "event": "push", "headBranch": "integ/b1"}
JOBS = [("scope", "success"), ("boot", "success"), ("integ / shard 1", "success"), ("integ / shard 2", "success"),
        ("integ / report", "success"), ("rail-gate", "success")]
BOOT = ["BOOT OK after 40s", "op_coverage: 0 gaps in area all (types 0, rows 0)"]
RUN = (INFO, JOBS, BOOT)


def ok_rail(item, text):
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
    rec = ship()
    rec["review"]["ship_text"] += "edited after recording\n"
    return one(repo, rec)


def case_names_other_sha(repo):
    return one(repo, ship("Verdict SHIP\nsha: " + "a" * 40 + "\n"))


def two_commits(repo):
    g(repo, "checkout", "-q", "-b", "feat/a", "main")
    first = commit(repo, "fa")
    item = commit(repo, "fa_fix")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/a", "feat/a")
    return first, item


def case_delta_good(repo):
    first, item = two_commits(repo)
    return {"recs": {first: GOOD, item: ship(f"Verdict SHIP\ndelta: {first}\nsha: {item}\n")}}


def case_delta_markdown_good(repo):
    first, item = two_commits(repo)
    return {"recs": {first: GOOD, item: ship(f"Verdict SHIP\n- **Delta:** `{first}`\n- **SHA:** {item}\n")}}


def case_delta_base_unreviewed(repo):
    first, item = two_commits(repo)
    return {"recs": {item: ship(f"Verdict SHIP\ndelta: {first}\nsha: {item}\n")}}


def case_delta_base_fixes(repo):
    first, item = two_commits(repo)
    return {"recs": {first: {"review": {"verdict": "FIXES"}}, item: ship(f"Verdict SHIP\ndelta: {first}\nsha: {item}\n")}}


def case_delta_of_itself(repo):
    item = feature(repo, "feat/a")
    return {"recs": {item: ship(f"Verdict SHIP\ndelta: {item}\nsha: {item}\n")}}


def case_capitalised_delta_unreviewed_base(repo):  # `Delta:` / `Sha:` must still be a delta
    first, item = two_commits(repo)
    return {"recs": {item: ship(f"Verdict SHIP\nDelta: {first}\nSha: {item}\n")}}


def case_bullet_names_other_sha(repo):
    return one(repo, ship("Verdict SHIP\n- **sha:** " + "a" * 40 + "\n"))


def case_two_sha_lines(repo):
    item = feature(repo, "feat/a")
    return {"recs": {item: ship(f"Verdict SHIP\nsha: {item}\nsha: {'a' * 40}\n")}}


def case_short_sha_line(repo):
    item = feature(repo, "feat/a")
    return {"recs": {item: ship(f"Verdict SHIP\nsha: {item[:9]}\n")}}


def case_delta_base_spelled_loosely(repo):  # `Delta base:` must not turn a delta into a full review
    first, item = two_commits(repo)
    return {"recs": {item: ship(f"Verdict SHIP\nDelta base: {first}\nsha: {item}\n")}}


def case_numbered_delta(repo):
    first, item = two_commits(repo)
    return {"recs": {item: ship(f"Verdict SHIP\n1. delta: {first}\n2. sha: {item}\n")}}


def case_text_not_ship(repo):  # S1: a hand-made record whose text is not a SHIP
    return one(repo, ship("Verdict NO-SHIP\nmust: lots\n"))


def case_delta_no_sha(repo):
    g(repo, "checkout", "-q", "-b", "feat/a", "main")
    first = commit(repo, "fa")
    item = commit(repo, "fa_fix")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/a", "feat/a")
    return {"recs": {item: ship(f"Verdict SHIP\ndelta: {first}\n")}}


def case_delta_not_ancestor(repo):
    g(repo, "checkout", "-q", "-b", "other", "main")
    elsewhere = commit(repo, "elsewhere")
    item = feature(repo, "feat/a")
    return {"recs": {item: ship(f"Verdict SHIP\ndelta: {elsewhere}\nsha: {item}\n")}}


def case_record_on_old_sha(repo):  # (vi): the item was amended after its review
    g(repo, "checkout", "-q", "-b", "feat/a", "main")
    old = commit(repo, "fa")
    g(repo, "commit", "-q", "--amend", "-m", "fa amended")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge feat/a", "feat/a")
    return {"recs": {old: GOOD}}


# --- (ii) / (iii) ------------------------------------------------------------------------------
def case_rail_red(repo):
    return dict(one(repo), rail=lambda i, t: (["ratchet-guard: baseline grew without a reason"], {}))


def scenario_rail(item, text):
    return [], {"content/x": [SCENARIO]}


def case_scenario_ran(repo):
    return dict(one(repo), rail=scenario_rail, counts={SCENARIO: (3, 0)})


def case_scenario_missing(repo):
    return dict(one(repo), rail=scenario_rail, counts={"org.rsmod.other.YTest": (3, 0)})


def case_scenario_no_xml(repo):
    return dict(one(repo), rail=scenario_rail, counts=None)


# --- (iv) the bundle run -----------------------------------------------------------------------
def run_case(info=None, jobs=None, boot=None, drop=False):
    def build(repo):
        return dict(one(repo), run=None if drop else (dict(INFO, **(info or {})), jobs or JOBS, boot or BOOT))
    return build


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
    return {"recs": {a: GOOD, b: GOOD, m: ship()}}


def case_conflict_self_delta(repo):
    a, b, m = conflicted(repo)
    return {"recs": {a: GOOD, b: GOOD, m: ship(f"Verdict SHIP\ndelta: {m}\nsha: {m}\n")}}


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


def strict_rail_case(repo):  # (ii): the rail must get (second parent, its own SHIP text)
    text = "Verdict SHIP\nratchet-guard: grew for a reason\n"
    item = feature(repo, "feat/a")

    def rail(sha, ship_text):
        if sha != item or ship_text != text:
            return [f"rail called with {sha[:9]} / wrong text"], {}
        return [], {}
    return {"recs": {item: ship(text)}, "rail": rail}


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
    ("fail (i): SHIP file names another sha", case_names_other_sha, False),
    ("pass (i): delta review naming its sha and an ancestor base", case_delta_good, True),
    ("fail (i): delta review without a sha line", case_delta_no_sha, False),
    ("fail (i): delta base not an ancestor", case_delta_not_ancestor, False),
    ("pass (i): delta lines in markdown, any case", case_delta_markdown_good, True),
    ("fail (i): delta base never reviewed", case_delta_base_unreviewed, False),
    ("fail (i): delta base reviewed FIXES", case_delta_base_fixes, False),
    ("fail (i): delta of the sha itself", case_delta_of_itself, False),
    ("fail (i): capitalised Delta:/Sha: with an unreviewed base", case_capitalised_delta_unreviewed_base, False),
    ("fail (i): bulleted bold sha: line names another sha", case_bullet_names_other_sha, False),
    ("fail (i): two sha: lines naming different shas", case_two_sha_lines, False),
    ("fail (i): sha: line with a short sha", case_short_sha_line, False),
    ("fail (i): recorded text is not a SHIP", case_text_not_ship, False),
    ("fail (i): `Delta base:` line with an unreviewed base", case_delta_base_spelled_loosely, False),
    ("fail (i): numbered `1. delta:` line", case_numbered_delta, False),
    ("pass (ii): rail gets the second parent and its SHIP text", strict_rail_case, True),
    ("fail (vi): SHIP recorded on the item's pre-amend sha", case_record_on_old_sha, False),
    ("fail (ii): constituent rail row red", case_rail_red, False),
    ("pass (iii): scenario class ran in the bundle XML", case_scenario_ran, True),
    ("fail (iii): scenario class absent from the bundle XML", case_scenario_missing, False),
    ("fail (iii): no bundle XML for scenario classes", case_scenario_no_xml, False),
    ("fail (iv): no bundle run", run_case(drop=True), False),
    ("fail (iv): bundle run red", run_case(info={"conclusion": "failure"}), False),
    ("fail (iv): bundle run cancelled", run_case(info={"conclusion": "cancelled"}), False),
    ("fail (iv): bundle run still in progress", run_case(info={"status": "in_progress", "conclusion": None}), False),
    ("fail (iv): dispatched run", run_case(info={"event": "workflow_dispatch"}), False),
    ("fail (iv): run from a non-integ branch", run_case(info={"headBranch": "feat/a"}), False),
    ("fail (iv): an integ shard red", run_case(jobs=jobs_with("integ / shard 2", "failure")), False),
    ("fail (iv): no integ report job", run_case(jobs=[j for j in JOBS if j[0] != "integ / report"]), False),
    ("fail (iv): boot red", run_case(jobs=jobs_with("boot", "failure")), False),
    ("fail (iv): rail-gate red", run_case(jobs=jobs_with("rail-gate", "failure")), False),
    ("fail (iv): no C1 line in boot", run_case(boot=["BOOT OK after 40s"]), False),
    ("fail (iv): C1 FAIL line", run_case(boot=["op_coverage: FAIL no runtime dump in x"]), False),
    ("fail (v): conflicted merge without its own SHIP", case_conflict_unreviewed, False),
    ("pass (v): conflicted merge with its own SHIP", case_conflict_reviewed, True),
    ("fail (v): an edit inside a merge commit", case_edit_in_merge, False),
    ("fail (v): conflicted merge whose SHIP is a delta of itself", case_conflict_self_delta, False),
    ("fail (b)+(v): an edit inside a main merge", case_main_merge_with_edit, False),
]


SHA = "b" * 40
RECORD_CASES = [  # tools/ci/record_ship.py refusal(): (name, text, may record)
    ("record: plain SHIP", "Verdict SHIP\nfine\n", True),
    ("record: SHIP naming its own sha", f"Verdict SHIP\nsha: {SHA}\n", True),
    ("record: delta with its sha", f"Verdict SHIP\ndelta: {'c' * 40}\nsha: {SHA}\n", True),
    ("record refuses: first line not Verdict SHIP", "Review\nVerdict SHIP\n", False),
    ("record refuses: FIXES", "Verdict FIXES\n", False),
    ("record refuses: names another sha", f"Verdict SHIP\nsha: {'a' * 40}\n", False),
    ("record refuses: delta without a sha line", f"Verdict SHIP\ndelta: {'c' * 40}\n", False),
    ("record refuses: bulleted bold sha of another commit", f"Verdict SHIP\n- **sha:** {'a' * 40}\n", False),
    ("record refuses: SHA: of another commit", f"Verdict SHIP\nSHA: {'a' * 40}\n", False),
    ("record refuses: two different sha lines", f"Verdict SHIP\nsha: {SHA}\nsha: {'a' * 40}\n", False),
    ("record refuses: delta of itself", f"Verdict SHIP\ndelta: {SHA}\nsha: {SHA}\n", False),
    ("record refuses: short sha line", "Verdict SHIP\nsha: bbbbbbbbb\n", False),
    ("record refuses: numbered sha of another commit", f"Verdict SHIP\n1. sha: {'a' * 40}\n", False),
    ("record refuses: heading delta", f"Verdict SHIP\n## Delta: {'c' * 40}\n", False),
    ("record refuses: Reviewed sha of another commit", f"Verdict SHIP\nReviewed sha: {'a' * 40}\n", False),
    ("record refuses: delta = form", f"Verdict SHIP\ndelta = {'c' * 40}\n", False),
    ("record refuses: __sha__ of another commit", f"Verdict SHIP\n__sha__: {'a' * 40}\n", False),
    ("record: prose naming a full sha after `headSha` (live melee2 SHIP)",
     f"Verdict SHIP\n- CI evidence: run 1 (Batch boot) passed with headSha {SHA}, the reviewed sha.\n", True),
    ("record: prose `Fixes the sha check in <sha>`", f"Verdict SHIP\nFixes the sha check in {'a' * 40}.\n", True),
    ("record: `SHA-256 of file:` is a file hash", f"Verdict SHIP\nSHA-256 of file: {'c' * 64}\n", True),
    ("record refuses: `Delta reviewed: git diff <short> <short>`",
     "Verdict SHIP\nDelta reviewed: git diff aaaaaaaaa bbbbbbbbb\n", False),
    ("record refuses: `Delta base:` with a short sha", "Verdict SHIP\nDelta base: aaaaaaaaa\n", False),
    ("record refuses: bold label, sha on the next line", f"Verdict SHIP\n**Delta base**\n`{'c' * 40}`\n", False),
    ("record refuses: table row delta", f"Verdict SHIP\n| delta | {'c' * 40} |\n", False),
    ("record refuses: full-width delta of itself (NFKC)", f"Verdict SHIP\n\uff44\uff45\uff4c\uff54\uff41: {SHA}\nsha: {SHA}\n", False),
]


def main():
    import record_ship  # noqa: PLC0415

    ok = 0
    for name, text, want in RECORD_CASES:
        got = record_ship.refusal(SHA, text) is None
        good = got == want
        ok += good
        print(f"{'ok  ' if good else 'BAD '} {name}: {'records' if got else 'refuses'}")
    for name, build, want in CASES:
        repo = scratch()
        try:
            g(repo, "checkout", "-q", "integ/b1")
            spec = build(repo)
            got, lines, detail = bundle_check.check(
                repo, g(repo, "rev-parse", "HEAD"), spec["recs"].get, main_ref="main",
                run=spec.get("run", RUN), rail=spec.get("rail", ok_rail), counts=spec.get("counts", {}))
        finally:
            shutil.rmtree(repo, ignore_errors=True)
        good = got == want
        ok += good
        print(f"{'ok  ' if good else 'BAD '} {name}: got {'pass' if got else 'fail'} ({detail})")
        if not good:
            print("\n".join("     " + l for l in lines))
    total = len(CASES) + len(RECORD_CASES)
    print(f"BUNDLE-CHECK-FIXTURES cases={total} ok={ok}")
    return 0 if ok == total else 1


if __name__ == "__main__":
    sys.exit(main())
