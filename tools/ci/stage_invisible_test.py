#!/usr/bin/env python3
"""Fixtures for tools/ci/stage_invisible.py (v8 V1 note expiry), run in Batch boot.
Each case builds a tiny repo in a temp dir. Prints STAGE-INVISIBLE-FIXTURES cases=N ok=K; exit 1 on any miss."""
import os
import subprocess
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import rail_rows  # noqa: E402
import stage_invisible as si  # noqa: E402

SHA = "a" * 40
NEAR = "nearest=guard(1)@1,1,0 d=9"
QDIR = "content/quests/src/main/kotlin/org/rsmod/content/quests/coldwar"
TDIR = "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough"


def put(repo, path, text):
    p = os.path.join(repo, path)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


def mkrepo(extra=None):
    r = tempfile.mkdtemp(prefix="si-fixture-")
    put(r, f"{QDIR}/ColdWar.kt", 'object ColdWar {\n    val q = Quest(\n        name = "Cold War",\n    )\n}\n')
    put(r, f"{QDIR}/ColdWarDialogue.kt", "// dialogue\n")
    put(r, f"{TDIR}/ColdWarPlaythroughTest.kt", "class ColdWarPlaythroughTest {\n    @Test fun run() {}\n}\n")
    put(r, "qh/ColdWar.java", "line1\nline2\nline3\n")
    for path, text in (extra or {}).items():
        put(r, path, text)
    return r


def noted(r, note, near=NEAR, stamp=True):
    st = si.stamp_of(r, "Cold War", near, note)[0] if stamp else None
    return {("Cold War", "10", "1,1,0"): (near, note + (f" files={st}" if st else ""))}


def why(r, base):
    errs = si.note_errors(base, r)
    return errs[0][1] if errs else None


def starts(s, prefix):
    return bool(s) and s.startswith(prefix)


def case_expired_by_edit():
    r = mkrepo()
    base = noted(r, "QH-MISMATCH point 12 tiles off qh/ColdWar.java:2")
    put(r, f"{QDIR}/ColdWarDialogue.kt", "// dialogue, edited\n")
    return starts(why(r, base), "expired")


def case_uncited_test_edit_keeps_note():
    """A test-only edit no longer expires a note that doesn't rely on (cite) the test."""
    r = mkrepo()
    base = noted(r, "QH-MISMATCH point off qh/ColdWar.java:2")
    put(r, f"{TDIR}/ColdWarPlaythroughTest.kt", "class ColdWarPlaythroughTest { /* changed */ }\n")
    return why(r, base) is None


def case_cited_test_edit_expires():
    """A note citing a test expires on ANY edit of that test file (whole file hashed), even far from the line."""
    r = mkrepo()
    base = noted(r, f"QH-MISMATCH the test walks past it ({TDIR}/ColdWarPlaythroughTest.kt:2) qh/ColdWar.java:2")
    put(r, f"{TDIR}/ColdWarPlaythroughTest.kt",
        "class ColdWarPlaythroughTest {\n    @Test fun run() {}\n}\n\n// far edit, past the cited block's blank line\n")
    return starts(why(r, base), "expired")


RES = "content/quests/src/main/resources/org/rsmod/content/quests/coldwar"


def case_resources_edit_expires():
    """The quest's own resources dir (same package path, recursive) is in the stamp."""
    r = mkrepo({f"{RES}/sub/cold_war.dialogue": "label start\n"})
    base = noted(r, "QH-MISMATCH off qh/ColdWar.java:2")
    put(r, f"{RES}/sub/cold_war.dialogue", "label start\n  edited\n")
    return starts(why(r, base), "expired")


QH = "tools/quest-check/qh_steps.tsv"


def case_qh_row_edit_expires():
    """The quest's Quest Helper rows (helper_dir = normalized quest name) are in the stamp; another
    helper's rows are not."""
    r = mkrepo({QH: "# header\ncoldwar\t10\tv\tNpcStep\tlarry\t1,1,0\ttalk\t\nother\t1\tv\tNpcStep\tx\t2,2,0\tt\t\n"})
    base = noted(r, "QH-MISMATCH off qh/ColdWar.java:2")
    put(r, QH, "# header\ncoldwar\t10\tv\tNpcStep\tlarry\t1,1,0\ttalk\t\nother\t1\tv\tNpcStep\tx\t9,9,0\tt\t\n")
    kept = why(r, base) is None
    put(r, QH, "# header\ncoldwar\t10\tv\tNpcStep\tlarry\t5,5,0\ttalk\t\nother\t1\tv\tNpcStep\tx\t9,9,0\tt\t\n")
    return kept and starts(why(r, base), "expired") and "Cold War" not in si.QH_UNRESOLVED


def case_qh_unresolved_reported():
    """A quest with no Quest Helper rows is counted and named in the run output, never silent."""
    r = mkrepo({QH: "# header\nother\t1\tv\tNpcStep\tx\t2,2,0\tt\t\n"})
    si.QH_UNRESOLVED.clear()
    base = noted(r, "QH-MISMATCH off qh/ColdWar.java:2")
    import io
    import contextlib
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        si.qh_report(base)
    return "qh_unresolved=1" in buf.getvalue() and "unresolved: Cold War" in buf.getvalue()


def case_lint_uncited_test_claim():
    """A note that talks about a test must cite a test file (else its edits could never expire it)."""
    r = mkrepo()
    out = []
    for text in ("QH-MISMATCH the test never meets him qh/ColdWar.java:2",
                 "QH-MISMATCH only the DarkPathTest meets him qh/ColdWar.java:2",
                 "plain note: tests show it is fine"):
        out.append(why(r, noted(r, text)))
    ok_cited = why(r, noted(r, f"QH-MISMATCH the test ({TDIR}/ColdWarPlaythroughTest.kt:2) qh/ColdWar.java:2"))
    return all(starts(w, "mentions a test") for w in out) and ok_cited is None


def case_expired_by_nearest():
    r = mkrepo()
    (k, (near, note)), = noted(r, "QH-MISMATCH off qh/ColdWar.java:2").items()
    return starts(why(r, {k: ("nearest=guard(1)@5,5,0 d=4", note)}), "expired")


def case_unrelated_edit_keeps_note():
    r = mkrepo()
    base = noted(r, "QH-MISMATCH off qh/ColdWar.java:2")
    put(r, "content/quests/src/main/resources/org/rsmod/content/quests/npcs.toml", "[x]\n")
    put(r, "content/quests/src/main/kotlin/org/rsmod/content/quests/other/Other.kt", 'val n = 1\n')
    return why(r, base) is None


def case_crlf_same_stamp():
    r = mkrepo()
    base = noted(r, "QH-MISMATCH off qh/ColdWar.java:2")
    p = os.path.join(r, QDIR, "ColdWarDialogue.kt")
    open(p, "wb").write(b"// dialogue\r\n")
    return why(r, base) is None


CASES = [
    ("pass: fresh stamp, valid citation", lambda: (lambda r: why(r, noted(r, "QH-MISMATCH off qh/ColdWar.java:2")) is None)(mkrepo())),
    ("pass: a plain note (no citation kind) with a fresh stamp", lambda: (lambda r: why(r, noted(r, "reviewed: trigger spawn")) is None)(mkrepo())),
    ("fail: unstamped note", lambda: (lambda r: starts(why(r, noted(r, "QH-MISMATCH off qh/ColdWar.java:2", stamp=False)), "has no files="))(mkrepo())),
    ("fail: note expires when a quest file changes", case_expired_by_edit),
    ("pass: a test-only edit keeps a note that doesn't cite the test", case_uncited_test_edit_keeps_note),
    ("fail: a note citing a test expires on any edit of that test", case_cited_test_edit_expires),
    ("fail: an edit in the quest's resources dir expires the note", case_resources_edit_expires),
    ("fail: an edit of the quest's Quest Helper rows expires the note (others' rows don't)", case_qh_row_edit_expires),
    ("report: a quest with no Quest Helper rows is counted and named", case_qh_unresolved_reported),
    ("fail: a note mentioning a test without citing a test file", case_lint_uncited_test_claim),
    ("fail: note expires when the row's nearest= changes (moved spawn)", case_expired_by_nearest),
    ("pass: edits outside the quest (shared npcs.toml, other quest) keep the note", case_unrelated_edit_keeps_note),
    ("pass: CRLF checkout gives the same stamp", case_crlf_same_stamp),
    ("fail: citation to a missing file", lambda: (lambda r: starts(why(r, noted(r, "QH-MISMATCH qh/Nope.java:1")), "cites qh/Nope.java"))(mkrepo())),
    ("fail: citation past the end of the file", lambda: (lambda r: starts(why(r, noted(r, "QH-MISMATCH qh/ColdWar.java:9")), "cites qh/ColdWar.java:9"))(mkrepo())),
    ("fail: QH-MISMATCH with no citation", lambda: (lambda r: starts(why(r, noted(r, "QH-MISMATCH far off")), "cites no path:line"))(mkrepo())),
    ("fail: quest declared in no file",
     lambda: (lambda r: starts(why(r, {("Nowhere Quest", "1", "1,1,0"): (NEAR, "x files=000000000000")}), "cannot be checked"))(mkrepo())),
    ("fail: quest declared in two files (ambiguous)",
     lambda: (lambda r: starts(why(r, {("Cold War", "1", "1,1,0"): (NEAR, "x files=000000000000")}), "cannot be checked"))(
         mkrepo({"content/x/src/main/kotlin/Dup.kt": '    name = "Cold War",\n'}))),
    ("pass: un-noted baseline rows need no stamp", lambda: why(mkrepo(), {("Cold War", "1", "1,1,0"): (NEAR, "")}) is None),
]


def case_restamp():
    r = mkrepo()
    base = noted(r, "QH-MISMATCH off qh/ColdWar.java:2")
    put(r, f"{QDIR}/ColdWarDialogue.kt", "// changed\n")
    rows, n, err = si.restamp(base, "Cold War", r)
    return n == 1 and err is None and why(r, rows) is None and list(rows.values())[0][1].count("files=") == 1


def case_restamp_none():
    return si.restamp({("Cold War", "1", "1,1,0"): (NEAR, "")}, "Cold War", mkrepo())[2] is not None


def case_write_keeps_notes():
    r = mkrepo()
    path = os.path.join(r, "b.tsv")
    k1, k2 = ("Cold War", "10", "1,1,0"), ("Cold War", "20", "2,2,0")
    base = {k1: (NEAR, "QH-MISMATCH x qh/ColdWar.java:2 files=abcdefabcdef"), k2: (NEAR, "")}
    si.write_baseline({k1}, {k1: NEAR}, base, path)
    got = si.load_baseline(path)
    return set(got) == {k1} and got[k1][1] == base[k1][1]


def results(r, tests=1, failures=0):
    d = os.path.join(r, "xml")
    os.makedirs(d, exist_ok=True)
    put(d, "TEST-org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest.xml",
        f'<testsuite name="org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest" tests="{tests}" '
        f'failures="{failures}" errors="0">\n</testsuite>\n')
    return d


def mkrepo_pkg():
    """The playthrough test with a package line (integ_evidence matches suites by fqn)."""
    return mkrepo({f"{TDIR}/ColdWarPlaythroughTest.kt":
                   "package org.rsmod.content.quests.playthrough\nclass ColdWarPlaythroughTest {\n    @Test fun run() {}\n}\n"})


CASES += [
    ("pass: --stamp refreshes an expired note", case_restamp),
    ("fail: --stamp on a quest with no notes", case_restamp_none),
    ("pass: write-baseline prunes cleared rows and keeps notes as they are", case_write_keeps_notes),
    ("write guard: clean complete run of this sha -> allowed",
     lambda: (lambda r: si.evidence_error(r, results(r), SHA, head=SHA) is None)(mkrepo_pkg())),
    ("write guard: no --sha refuses", lambda: (lambda r: si.evidence_error(r, results(r), None, head=SHA) is not None)(mkrepo_pkg())),
    ("write guard: checkout at another sha refuses",
     lambda: (lambda r: si.evidence_error(r, results(r), SHA, head="b" * 40) is not None)(mkrepo_pkg())),
    ("write guard: a test file with no result (skipped / crashed) refuses",
     lambda: (lambda r: si.evidence_error(r, os.path.join(r, "empty"), SHA, head=SHA) is not None)(mkrepo_pkg())),
    ("write guard: a suite with 0 cases refuses",
     lambda: (lambda r: si.evidence_error(r, results(r, tests=0), SHA, head=SHA) is not None)(mkrepo_pkg())),
    ("write guard: a failed suite refuses (a stopped test drops rows)",
     lambda: (lambda r: si.evidence_error(r, results(r, failures=1), SHA, head=SHA) is not None)(mkrepo_pkg())),
]


def case_note_stripped():
    """A note removed from a kept row changes the baseline line: git's numstat counts +1, so
    ratchet-guard fails without a SHIP line (the gate itself cannot see the base)."""
    d = tempfile.mkdtemp(prefix="si-strip-")
    a, b = os.path.join(d, "a.tsv"), os.path.join(d, "b.tsv")
    put(d, "a.tsv", "Cold War\t10\t1,1,0\tnearest=x\tQH-MISMATCH y files=abcdefabcdef\n")
    put(d, "b.tsv", "Cold War\t10\t1,1,0\tnearest=x\n")
    out = subprocess.run(["git", "diff", "--no-index", "--numstat", a, b], capture_output=True, text=True).stdout
    added = int(out.split("\t")[0])
    path = "tools/quest-check/stage_invisible_baseline.tsv"
    ok_without, _ = rail_rows.ratchet_guard({path: added}, {})
    ok_with, _ = rail_rows.ratchet_guard({path: added}, {"ratchet-guard": "note removed after review"})
    return added == 1 and not ok_without and ok_with


CASES += [("fail: a note stripped from a kept row needs ratchet-guard (rail)", case_note_stripped)]

SPEC = {"content/quests/specs/roving_elves.toml": 'name = "Roving Elves"\n',
        "content/quests/src/main/kotlin/org/rsmod/content/quests/rovingelves/RovingElves.kt":
            'class RovingElves {\n    const val SPEC = "roving_elves"\n}\n'}


def spec_note(r):
    body = "QH-MISMATCH off qh/ColdWar.java:2"
    st = si.stamp_of(r, "Roving Elves", NEAR, body)[0]
    return {("Roving Elves", "3", "1,1,0"): (NEAR, f"{body} files={st}")}


def case_spec_resolves():
    r = mkrepo(SPEC)
    paths, err = si.quest_files(r, "Roving Elves")
    return err is None and "content/quests/specs/roving_elves.toml" in paths and why(r, spec_note(r)) is None


def case_spec_edit_expires():
    r = mkrepo(SPEC)
    base = spec_note(r)
    put(r, "content/quests/specs/roving_elves.toml", 'name = "Roving Elves"\n# talk edited\n')
    return starts(why(r, base), "expired")


def case_spec_and_kotlin_ambiguous():
    r = mkrepo(dict(SPEC, **{"content/quests/specs/cold_war.toml": 'name = "Cold War"\n'}))
    return si.quest_files(r, "Cold War")[1] is not None


def case_spec_two_refs_ambiguous():
    r = mkrepo(dict(SPEC, **{"content/x/src/main/kotlin/Other.kt": 'const val SPEC = "roving_elves"\n'}))
    return si.quest_files(r, "Roving Elves")[1] is not None


TOML = "content/quests/src/main/resources/org/rsmod/content/quests/npcs.toml"
SPAWNS = "[[spawn]]\nnpc = 'peng_larry_ice'\ncoords = '1_41_62_37_22'\n\n[[spawn]]\nnpc = 'other'\ncoords = '0_1_1_1_1'\n"
TOML_NOTE = f"QH-MISMATCH Larry's iceberg spawn {TOML}:2"


def case_cited_spawn_moved():
    """r299 #1: the note rests on a spawn that is not the row's nearest=; moving it must expire the note."""
    r = mkrepo({TOML: SPAWNS})
    base = noted(r, TOML_NOTE)
    put(r, TOML, SPAWNS.replace("1_41_62_37_22", "1_41_62_40_22"))
    return starts(why(r, base), "expired")


def case_cited_spawn_deleted():
    r = mkrepo({TOML: SPAWNS})
    base = noted(r, TOML_NOTE)
    put(r, TOML, "[[spawn]]\nnpc = 'other'\ncoords = '0_1_1_1_1'\n")
    return why(r, base) is not None


def case_cite_line_shift():
    """A line inserted above moves the cite onto other text: expired, not silently re-pointed."""
    r = mkrepo({TOML: SPAWNS})
    base = noted(r, TOML_NOTE)
    put(r, TOML, "# header\n" + SPAWNS)
    return starts(why(r, base), "expired")


def case_unrelated_toml_edit():
    r = mkrepo({TOML: SPAWNS})
    base = noted(r, TOML_NOTE)
    put(r, TOML, SPAWNS.replace("0_1_1_1_1", "0_2_2_2_2"))
    return why(r, base) is None


def results_skipped(r, cases):
    d = os.path.join(r, "xml-skip")
    body = "".join(f'<testcase name="{n}" classname="org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest" time="0">\n'
                   f"    <skipped/>\n</testcase>\n" for n in cases)
    put(d, "TEST-org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest.xml",
        f'<testsuite name="org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest" tests="{len(cases) + 1}" '
        f'skipped="{len(cases)}" failures="0" errors="0">\n'
        f'<testcase name="cold war(GameTestState)" classname="org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest" time="1"/>\n'
        f"{body}</testsuite>\n")
    return d


def case_all_skipped_refuses():
    """r299 #2: tests= counts skipped cases; a fully skipped playthrough must still refuse."""
    r = mkrepo_pkg()
    d = os.path.join(r, "xml-all")
    put(d, "TEST-org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest.xml",
        '<testsuite name="org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest" tests="1" skipped="1" '
        'failures="0" errors="0">\n<testcase name="cold war(GameTestState)" '
        'classname="org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest" time="0">\n    <skipped/>\n</testcase>\n</testsuite>\n')
    return si.evidence_error(r, d, SHA, head=SHA) is not None


def case_skip_allowed():
    r = mkrepo_pkg()
    put(r, si.SKIP_ALLOW, "org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest\tclose(GameTestState)\t@Disabled close variant\n")
    return si.evidence_error(r, results_skipped(r, ["close(GameTestState)"]), SHA, head=SHA) is None


def case_skip_unlisted():
    r = mkrepo_pkg()
    put(r, si.SKIP_ALLOW, "org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest\tclose(GameTestState)\t@Disabled\n")
    return si.evidence_error(r, results_skipped(r, ["close(GameTestState)", "other(GameTestState)"]), SHA, head=SHA) is not None


def case_skip_row_needs_reason():
    r = mkrepo_pkg()
    put(r, si.SKIP_ALLOW, "org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest\tclose(GameTestState)\t\n")
    return si.evidence_error(r, results_skipped(r, ["close(GameTestState)"]), SHA, head=SHA) is not None


CASES += [
    ("fail (r299 #1): moving the cited spawn (not the nearest=) expires the note", case_cited_spawn_moved),
    ("fail (r299 #1): deleting the cited spawn expires the note", case_cited_spawn_deleted),
    ("fail (r299 #1): a line shift under the cite expires the note", case_cite_line_shift),
    ("pass (r299 #1): an unrelated spawn edit in the same toml keeps the note", case_unrelated_toml_edit),
    ("write guard (r299 #2): a fully skipped playthrough refuses", case_all_skipped_refuses),
    ("write guard (r299 #2): a skipped case listed with a reason is allowed", case_skip_allowed),
    ("write guard (r299 #2): an unlisted skipped case refuses", case_skip_unlisted),
    ("write guard (r299 #2): an allow row without a reason does not count", case_skip_row_needs_reason),
]

def case_tree_walked_once_and_not_kept():
    """Speed (2026-12-12): one quest_tree walk per note_errors call however many quests it stamps, and
    no tree kept between calls (an edit after one call still expires the note in the next)."""
    r = mkrepo()
    put(r, "content/quests/src/main/kotlin/org/rsmod/content/quests/other/Other.kt",
        'object Other {\n    val q = Quest(\n        name = "Other Quest",\n    )\n}\n')
    note = "QH-MISMATCH point 12 tiles off qh/ColdWar.java:2"
    base = dict(noted(r, note))
    st = si.stamp_of(r, "Other Quest", NEAR, note)[0]
    base[("Other Quest", "10", "1,1,0")] = (NEAR, note + f" files={st}")
    calls, real = [], si.quest_tree
    si.quest_tree = lambda repo: calls.append(repo) or real(repo)
    try:
        first = si.note_errors(base, r)
        put(r, f"{QDIR}/ColdWarDialogue.kt", "// dialogue, edited\n")
        second = si.note_errors(base, r)
    finally:
        si.quest_tree = real
    return (first == [] and len(calls) == 2 and si._TREE is None
            and len(second) == 1 and starts(second[0][1], "expired"))



def gate_run(lines, *args, baseline=""):
    """main() on a results dir whose one suite prints [lines], in a repo with only these baseline rows."""
    r = mkrepo()
    if baseline:
        put(r, si.BASELINE.replace(os.sep, "/"), baseline)
    d = os.path.join(r, "xml")
    put(d, "TEST-org.rsmod.content.quests.playthrough.ColdWarPlaythroughTest.xml",
        '<testsuite name="x" tests="1" failures="0" errors="0">\n<system-out><![CDATA['
        + "".join(l + "\n" for l in lines) + "]]></system-out>\n</testsuite>\n")
    cwd = os.getcwd()
    os.chdir(r)
    try:
        import contextlib
        import io
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            rc = si.main([d, *args])
        return rc, buf.getvalue()
    finally:
        os.chdir(cwd)


def case_instep_error_fails():
    rc, out = gate_run(["STAGE-JUDGED\tCold War\t1", "STAGE-INSTEP-ERROR\tCold War\tjava.lang.IllegalStateException: x"])
    return rc == 1 and "instep_errors=1" in out and "::error::STAGE-INSTEP-ERROR" in out


def case_no_instep_error_passes():
    rc, out = gate_run(["STAGE-JUDGED\tCold War\t1", "STAGE-INSTEP\tCold War\t3\t1,1,0"])
    return rc == 0 and "instep_errors=0" in out


def case_new_only():
    """A focused run: an expired note stays quiet, a new row and a broken sampler do not."""
    noted = "Cold War\t3\t1,1,0\tnearest=x\ta note files=000000000000\n"
    old, new = "STAGE-INVISIBLE\tCold War\t3\t1,1,0\tnearest=x", "STAGE-INVISIBLE\tCold War\t4\t1,1,0\tnearest=x"
    rcs = [gate_run(lines, *args, baseline=noted)[0] for lines, args in (
        ([old], ()), ([old], ("--new-only",)), ([new], ("--new-only",)), (["STAGE-INSTEP-ERROR\tCold War\tx"], ("--new-only",)))]
    return rcs == [1, 0, 1, 1]


CASES += [
    ("--new-only: no note expiry, but new rows and sampling errors still fail", case_new_only),
    ("fail: a STAGE-INSTEP-ERROR line fails the gate and is counted", case_instep_error_fails),
    ("pass: no STAGE-INSTEP-ERROR (a STAGE-INSTEP credit line is not an error)", case_no_instep_error_passes),
]

CASES += [
    ("speed: one tree walk per note_errors call, none kept between calls", case_tree_walked_once_and_not_kept),
    ("pass: spec-driven quest resolves to its spec + the SPEC= Kotlin dir", case_spec_resolves),
    ("fail: a spec edit expires the note", case_spec_edit_expires),
    ("fail: a name in both a spec and Kotlin is ambiguous", case_spec_and_kotlin_ambiguous),
    ("fail: two Kotlin files with the same SPEC= is ambiguous", case_spec_two_refs_ambiguous),
]


def main():
    bad = 0
    for name, fn in CASES:
        try:
            ok = bool(fn())
        except Exception as e:  # noqa: BLE001
            ok, name = False, f"{name} (raised {type(e).__name__}: {e})"
        bad += not ok
        print(("ok   " if ok else "BAD  ") + name)
    print(f"STAGE-INVISIBLE-FIXTURES cases={len(CASES)} ok={len(CASES) - bad}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
