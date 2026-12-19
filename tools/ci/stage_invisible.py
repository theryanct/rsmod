#!/usr/bin/env python3
"""Stage-visibility gate (trust pyramid #1, 2026-12-10; note expiry v8 V1, 2026-12-12).
PlaythroughRunner.stageVisibility logs
`STAGE-INVISIBLE <quest> <value> <x,z,level> nearest=<npc>(<id>)@x,z,l d=N <QH text>` when the
player left a quest value whose Quest Helper NpcStep had no npc a client shows (resolved form, models
+ an op) within 8 tiles of its point: not a live npc, not an unstaged world spawn (STAGE-SPAWN
evidence), not an npc the step itself spawned. This collects those lines from the merged JUnit XML
and fails on any (quest, value, tile) not in tools/quest-check/stage_invisible_baseline.tsv.

Baseline columns: quest, value, x,z,level, nearest=... (WRITTEN BY THIS GATE, never by hand: a
hand-typed distance was wrong 12-10), then an optional note.

Notes (a reviewed claim that the row is not a real gap) EXPIRE. Every note must end in
`files=<12 hex>`: a hash over the quest's files (the directory of the Kotlin file declaring
`name = "<quest>"`, or a spec-driven quest's spec + its SPEC= Kotlin dir; plus the same package path
under src/main/resources, recursively), the quest's Quest Helper rows in qh_steps.tsv (helper_dir =
the normalized quest name; a quest with none is named in the run's STAGE-INVISIBLE-QH line), the
row's nearest= value, and the block each cited path:line points at (the line and the lines after it
to the next blank line: a toml spawn's npc + coords; a cited TEST file is hashed whole). Test files
count only when cited, and a note that mentions a test must cite one. When any of them changes (or a
line shift moves the cite onto other text), the gate fails with "note expired" until the row is
re-adjudicated and re-stamped (`--stamp <quest>`). `--notes-only` checks just that, with no test XML
(Batch boot, per PR). A note starting QH-MISMATCH or TRIGGER-SPAWN must also cite `path:line` of a
file in the repo; the gate fails when the cited file or line doesn't exist. A note removed or edited
changes a baseline line, which ratchet-guard (tools/ci/rail_rows.py) fails without a SHIP line.

Baseline rows that no longer occur are listed (not a failure: a test that did not run would
otherwise fail the gate; integ_evidence covers that).

Usage: python3 -I tools/ci/stage_invisible.py [results root, default .]
         [--write-baseline --sha <HEAD sha>]   rewrite the baseline from this run: seen rows only
              (cleared rows pruned), the gate's nearest= column, notes kept as they are (never
              re-stamped). Refused unless the checkout is at <sha> and every integration test file
              of that checkout has a result with >= 1 case and no failure or error, and every skipped
              quests-module case is listed in tools/quest-check/stage_invisible_skip_allow.tsv (a
              crashed or skipped test would look like cleared rows and drop rows and notes).
         [--notes-only]   note expiry + citations only (no XML needed).
         [--new-only]   new rows only, no note expiry: for a focused run, where a quest's notes expire with every edit
              (Batch boot and the ticket judge the notes).
         [--stamp <quest>]   re-stamp that quest's notes after re-adjudication (a reviewed change).
"""
import hashlib
import html
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
BASELINE = os.path.join("tools", "quest-check", "stage_invisible_baseline.tsv")
RX = re.compile(r"STAGE-INVISIBLE\t([^\t\n<]*)\t([^\t\n<]*)\t([^\t\n<]*)(?:\t(nearest=[^\t\n<]*))?")
NOTE_KINDS = ("QH-MISMATCH", "TRIGGER-SPAWN")
CITE = re.compile(r"([\w./-]+\.\w+):(\d+)")
STAMP = re.compile(r"\s*\bfiles=([0-9a-f]{12})\s*$")
QUEST_SRC = ("content",)
HEADER = ("# quest\tvalue\tx,z,level\tnearest world spawn (written by tools/ci/stage_invisible.py --write-baseline)"
          "\tnote (QH-MISMATCH / TRIGGER-SPAWN must cite path:line; every note ends files=<stamp>)\n")
FAILED_RX = re.compile(r'<testsuite\b[^>]*\b(?:failures|errors)="([1-9]\d*)"')
CITE_BLOCK = 12
# Skipped test cases a baseline write tolerates: quests-module suites emit the STAGE lines, so a skipped
# case there could drop rows. Each (suite, case) must be listed; growth is ratchet-guarded (an allow list).
SKIP_ALLOW = os.path.join("tools", "quest-check", "stage_invisible_skip_allow.tsv")
SKIP_SCOPE = "org.rsmod.content.quests."
SKIPPED_RX = re.compile(r'<testcase\b[^>]*\bname="([^"]*)"[^>]*\bclassname="([^"]*)"[^>]*>\s*<skipped')


def load_baseline(path=BASELINE):
    """-> {(quest, value, tile): (nearest, note)}"""
    rows = {}
    if os.path.exists(path):
        for line in open(path, encoding="utf-8"):
            p = line.rstrip("\n").split("\t")
            if len(p) >= 3 and not line.startswith("#"):
                near = next((c for c in p[3:] if c.startswith("nearest=")), "")
                note = next((c for c in p[3:] if c and not c.startswith("nearest=")), "")
                rows[tuple(p[:3])] = (near, note)
    return rows


def bad_citation(note, repo="."):
    """Why a note's file:line citation fails, or None: a QH-MISMATCH / TRIGGER-SPAWN note must cite an
    existing path:line, and any note that mentions a test must cite a test file (src/integration|test)."""
    body = STAMP.sub("", note)
    cites = CITE.findall(body)
    m = TEST_WORD.search(body)
    if m and not any(TEST_DIR.search(p) for p, _ in cites):
        return (f"mentions a test ({m.group(0)!r}) but cites no test file: cite the test's path:line "
                "(a cited test's edits expire the note; uncited tests do not)")
    if not note.startswith(NOTE_KINDS):
        return None
    if not cites:
        return "cites no path:line"
    for path, line in cites:
        full = os.path.join(repo, path)
        if not os.path.isfile(full):
            return f"cites {path}, which doesn't exist"
        n = sum(1 for _ in open(full, encoding="utf-8", errors="replace"))
        if int(line) < 1 or int(line) > n:
            return f"cites {path}:{line}, but the file has {n} lines"
    return None


# One walk of the quest sources per note_errors call (it stamps every noted quest; a walk per quest
# cost ~1 s each on Windows). None outside note_errors: other callers always read the tree fresh.
_TREE = None


QH_STEPS = os.path.join("tools", "quest-check", "qh_steps.tsv")
TEST_DIR = re.compile(r"(?:^|/)src/(?:integration|test)/")
# A note that talks about a test ("the test", "tests", "LegendsDarkPathTest") must cite the test file,
# so editing that test expires the note (test files enter a stamp only when cited).
TEST_WORD = re.compile(r"\b[Tt]ests?\b|\b\w+Test\b")
QH_UNRESOLVED = set()  # quests whose Quest Helper rows could not be matched (reported, never silent)
QH_RESOLVED = set()  # quests whose Quest Helper rows went into a stamp


def qh_norm(s):
    """qh_semantic.norm: Quest Helper's helper_dir form of a quest name (exact matches only here)."""
    s = s.lower().replace("(minigame)", "").replace("miniquest", "")
    return re.sub(r"^the", "", re.sub(r"[^a-z0-9]", "", s))


def qh_rows(repo, quest):
    """The quest's rows of qh_steps.tsv (helper_dir == qh_norm(quest)), as bytes; b"" and the quest added
    to QH_UNRESOLVED when none match."""
    path = os.path.join(repo, QH_STEPS)
    key, out = qh_norm(quest), []
    if os.path.isfile(path):
        for line in open(path, encoding="utf-8", errors="replace"):
            if not line.startswith("#") and qh_norm(line.split("\t", 1)[0]) == key:
                out.append(line.rstrip("\r\n"))
    (QH_RESOLVED if out else QH_UNRESOLVED).add(quest)
    return "\n".join(out).encode()


def quest_tree(repo):
    """-> ([(spec toml, text)], [(main .kt, text)], {PlaythroughTest file name: path}) under QUEST_SRC."""
    spec_texts, kts, tests = [], [], {}
    for root in QUEST_SRC:
        for dp, dns, fns in os.walk(os.path.join(repo, root)):
            dns[:] = [d for d in dns if d not in ("build", ".gradle")]
            for fn in fns:
                p = os.path.join(dp, fn)
                unix = p.replace(os.sep, "/")
                if fn.endswith(".toml") and "/quests/specs/" in unix:
                    spec_texts.append((p, open(p, encoding="utf-8", errors="replace").read()))
                if not fn.endswith(".kt"):
                    continue
                if fn.endswith("PlaythroughTest.kt"):
                    tests[fn] = p
                elif "/src/main/" in unix:
                    kts.append((p, open(p, encoding="utf-8", errors="replace").read()))
    return spec_texts, kts, tests


def quest_files(repo, quest):
    """The quest's files: every file in the directory of the one Kotlin file that declares
    `name = "<quest>"`, plus everything under the same package path in src/main/resources (its dialogue,
    recursively). A spec-driven quest declares its name in content/quests/specs/<spec>.toml instead:
    then that spec file plus the directory of the one Kotlin file with `SPEC = "<spec>"` (and its
    resources). Test files are NOT included: a note that relies on a test cites it (whole file hashed).
    Exactly one declaration. -> (paths, error)"""
    decl = re.compile(r'^\s*name\s*=\s*"' + re.escape(quest) + r'"\s*,?\s*$', re.M)
    if _TREE is None:
        spec_texts, kts, tests = quest_tree(repo)
    else:
        if repo not in _TREE:
            _TREE[repo] = quest_tree(repo)
        spec_texts, kts, tests = _TREE[repo]
    specs = [p for p, text in spec_texts if decl.search(text)]
    hits = [p for p, text in kts if decl.search(text)]
    extra = []
    if not hits and len(specs) == 1:
        spec = os.path.basename(specs[0])[:-5]
        ref = re.compile(r'\bSPEC\s*=\s*"' + re.escape(spec) + r'"')
        hits = [p for p, text in kts if ref.search(text)]
        extra = specs
    if len(hits) + len(specs) - len(extra) != 1 or len(hits) != 1:
        return None, (f"quest {quest!r} is declared in {len(hits)} Kotlin file(s) and {len(specs)} spec(s) "
                      "(need exactly 1)")
    d = os.path.dirname(hits[0])
    paths = sorted(os.path.join(d, f) for f in os.listdir(d) if os.path.isfile(os.path.join(d, f))) + extra
    unix = d.replace(os.sep, "/")
    if "/src/main/kotlin/" in unix:
        res = unix.replace("/src/main/kotlin/", "/src/main/resources/", 1)
        if os.path.isdir(res):
            found = []
            for dp, dns, fns in os.walk(res):
                found += [os.path.join(dp, f) for f in fns]
            paths += sorted(found)
    return [os.path.relpath(p, repo).replace(os.sep, "/") for p in paths], None


def cited_blocks(repo, note):
    """Each path:line the note cites, with its block: the cited line and the lines after it up to the next
    blank line (a toml [[spawn]]'s npc + coords, a code paragraph), at most CITE_BLOCK lines.
    -> (bytes, error). A moved/deleted spawn or a line shift under the cite changes the bytes."""
    out = []
    for path, line in CITE.findall(STAMP.sub("", note)):
        full = os.path.join(repo, path)
        if not os.path.isfile(full):
            return None, f"cites {path}, which doesn't exist"
        text = open(full, encoding="utf-8", errors="replace").read().replace("\r\n", "\n")
        lines = text.split("\n")
        i = int(line) - 1
        if i < 0 or i >= len(lines):
            return None, f"cites {path}:{line}, past the end of the file"
        if TEST_DIR.search(path):
            out.append(f"{path}\n{text}")  # a cited test: any edit to it expires the note
            continue
        block = []
        for l in lines[i:i + CITE_BLOCK]:
            if block and not l.strip():
                break
            block.append(l)
        out.append(f"{path}:{line}\n" + "\n".join(block))
    return "\0".join(out).encode(), None


def stamp_of(repo, quest, nearest, note=""):
    """12-hex hash of the quest's files (path + bytes, LF-normalized), the row's nearest= and the blocks
    the note cites (cited_blocks). -> (stamp, error)"""
    paths, err = quest_files(repo, quest)
    if err:
        return None, err
    cited, err = cited_blocks(repo, note)
    if err:
        return None, err
    h = hashlib.sha256()
    for p in paths:
        h.update(p.encode() + b"\0" + open(os.path.join(repo, p), "rb").read().replace(b"\r\n", b"\n") + b"\0")
    h.update(b"qh\0" + qh_rows(repo, quest) + b"\0")
    h.update(nearest.encode() + b"\0" + cited)
    return h.hexdigest()[:12], None


def note_errors(base, repo=".", stamper=stamp_of):
    """-> [(key, why)] for every noted row whose note is uncited, unstamped or expired."""
    global _TREE
    _TREE = {}
    QH_UNRESOLVED.clear()  # this call's quests only (qh_report reads them after)
    QH_RESOLVED.clear()
    try:
        return _note_errors(base, repo, stamper)
    finally:
        _TREE = None


def _note_errors(base, repo, stamper):
    out, cache = [], {}
    for k, (near, note) in sorted(base.items()):
        if not note:
            continue
        why = bad_citation(note, repo)
        if not why:
            m = STAMP.search(note)
            if not m:
                why = "has no files=<stamp> (every note expires with its quest's files; run --stamp after review)"
            else:
                body = STAMP.sub("", note)
                ck = (k[0], near, body)
                if ck not in cache:
                    cache[ck] = stamper(repo, k[0], near, body)
                st, err = cache[ck]
                if err:
                    why = f"cannot be checked: {err}"
                elif st != m.group(1):
                    why = (f"expired: {k[0]}'s files or this row's nearest= changed since it was reviewed "
                           f"(stamp {m.group(1)}, now {st}); re-adjudicate, then --stamp")
        if why:
            out.append((k, why))
    return out


def scan(root):
    seen, nearest, judged, spawned = set(), {}, {}, 0
    for dp, dns, fns in os.walk(root):
        dns[:] = [d for d in dns if d not in (".git", ".gradle")]
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml"):
                text = html.unescape(open(os.path.join(dp, fn), encoding="utf-8", errors="replace").read())
                for q, v, t, near in RX.findall(text):
                    seen.add((q, v, t))
                    if near:
                        nearest[(q, v, t)] = near
                spawned += text.count("STAGE-SPAWN\t")
                for q, n in re.findall(r"STAGE-JUDGED\t([^\t\n<]*)\t(\d+)", text):
                    judged[q] = max(judged.get(q, 0), int(n))
    return seen, nearest, judged, spawned


def instep_errors(root):
    """STAGE-INSTEP-ERROR lines (the runner's in-step sampling raised; it is evidence only and never
    fails a playthrough itself, so the gate must): -> [line]."""
    out = []
    for dp, dns, fns in os.walk(root):
        dns[:] = [d for d in dns if d not in (".git", ".gradle")]
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml"):
                text = html.unescape(open(os.path.join(dp, fn), encoding="utf-8", errors="replace").read())
                out += re.findall(r"STAGE-INSTEP-ERROR\t[^\n<]*", text)
    return out


def evidence_error(repo, results, sha, head=None, failed=None):
    """None when the results are a complete, clean run of this checkout; else why --write-baseline refuses."""
    if not sha or not re.fullmatch(r"[0-9a-f]{40}", sha):
        return "--write-baseline needs --sha <full 40-char sha of the run>"
    if head is None:
        r = subprocess.run(["git", "rev-parse", "HEAD"], cwd=repo, capture_output=True, text=True)
        head = r.stdout.strip()
    if head != sha:
        return f"checkout is {head[:9] or '?'}, not the run's {sha[:9]}"
    sys.path.insert(0, HERE)
    import integ_evidence as ie
    expected, suites = ie.source_tests(repo), ie.result_suites(results)
    bad = [p for p, fqn in expected.items()
           if sum(c for n, c in suites.items() if n == fqn or n.startswith(fqn + "$")) == 0]
    if bad:
        return f"{len(bad)} of {len(expected)} test files have no result with cases (e.g. {sorted(bad)[0]})"
    if failed is None:
        failed = []
        for dp, _, fns in os.walk(results):
            for fn in fns:
                if fn.startswith("TEST-") and fn.endswith(".xml"):
                    if FAILED_RX.search(open(os.path.join(dp, fn), encoding="utf-8", errors="replace").read(4000)):
                        failed.append(fn)
    if failed:
        return f"{len(failed)} result suites failed or errored (e.g. {sorted(failed)[0]}): a stopped test drops rows"
    allow = load_skip_allow(repo)
    skipped = sorted(k for k in skipped_cases(results) if k[0].startswith(SKIP_SCOPE) and k not in allow)
    if skipped:
        return (f"{len(skipped)} skipped quest test case(s) not in {SKIP_ALLOW} (e.g. {skipped[0][0]} / "
                f"{skipped[0][1]}): a skipped playthrough drops its rows and notes")
    return None


def skipped_cases(results):
    """{(classname, case name)} of every skipped JUnit test case under results."""
    out = set()
    for dp, _, fns in os.walk(results):
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml"):
                text = open(os.path.join(dp, fn), encoding="utf-8", errors="replace").read()
                out |= {(html.unescape(c), html.unescape(n)) for n, c in SKIPPED_RX.findall(text)}
    return out


def load_skip_allow(repo="."):
    """{(classname, case name)} from SKIP_ALLOW (classname<TAB>case<TAB>reason)."""
    out, p = set(), os.path.join(repo, SKIP_ALLOW)
    if os.path.exists(p):
        for line in open(p, encoding="utf-8"):
            f = line.rstrip("\n").split("\t")
            if len(f) >= 3 and not line.startswith("#") and f[2].strip():
                out.add((f[0], f[1]))
    return out


def write_baseline(seen, nearest, base, path=BASELINE):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(HEADER)
        for k in sorted(seen):
            note = base.get(k, ("", ""))[1]
            f.write("\t".join(list(k) + [nearest.get(k, "nearest=?")] + ([note] if note else [])) + "\n")


def restamp(base, quest, repo=".", stamper=stamp_of):
    """-> (rows, count, error): the quest's notes with a fresh files= stamp."""
    out, n = dict(base), 0
    for k, (near, note) in base.items():
        if k[0] != quest or not note:
            continue
        body = STAMP.sub("", note).rstrip()
        st, err = stamper(repo, quest, near, body)
        if err:
            return None, 0, err
        out[k] = (near, body + f" files={st}")
        n += 1
    if not n:
        return None, 0, f"no noted rows for {quest!r}"
    return out, n, None


def save_rows(rows, path=BASELINE):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(HEADER)
        for k in sorted(rows):
            near, note = rows[k]
            f.write("\t".join(list(k) + [near or "nearest=?"] + ([note] if note else [])) + "\n")


def qh_report(base):
    """One line: how many noted quests' Quest Helper rows went into their stamps; the rest named."""
    noted = sorted({k[0] for k, (_, n) in base.items() if n})
    got = sorted(QH_RESOLVED & set(noted))
    miss = sorted(QH_UNRESOLVED & set(noted))
    unchecked = sorted(set(noted) - set(got) - set(miss))  # a note error stopped them before stamping
    print(f"STAGE-INVISIBLE-QH noted_quests={len(noted)} qh_resolved={len(got)} qh_unresolved={len(miss)}"
          f" qh_unchecked={len(unchecked)}"
          + (f"; unresolved: {', '.join(miss)} (their stamps hold no Quest Helper rows)" if miss else "")
          + (f"; unchecked: {', '.join(unchecked)} (fix their note errors first)" if unchecked else ""))


def opt(argv, name):
    if name in argv:
        i = argv.index(name)
        return argv[i + 1] if i + 1 < len(argv) and not argv[i + 1].startswith("--") else ""
    return None


def main(argv):
    vals = {opt(argv, "--sha"), opt(argv, "--stamp")}
    args = [a for a in argv if not a.startswith("--") and a not in vals]
    root = args[0] if args else "."
    base = load_baseline()
    quest = opt(argv, "--stamp")
    if quest is not None:
        rows, n, err = restamp(base, quest)
        if err:
            print(f"::error::stage_invisible --stamp: {err}")
            return 1
        save_rows(rows)
        print(f"stage_invisible: re-stamped {n} notes for {quest} (Quest Helper rows "
              f"{'NOT resolved: the stamp holds none' if quest in QH_UNRESOLVED else 'included'})")
        return 0
    if "--notes-only" in argv:
        # Batch boot (no test XML): note expiry and citations per PR, not only per Integration bundle.
        bad_notes = note_errors(base)
        print(f"STAGE-INVISIBLE-NOTES notes={sum(1 for _, n in base.values() if n)} bad_notes={len(bad_notes)}")
        qh_report(base)
        for (q, n, o), why in bad_notes:
            print(f"::error::stage_invisible baseline: {q}\t{n}\t{o}: the note {why}")
        return 1 if bad_notes else 0
    seen, nearest, judged, spawned = scan(root)
    errors = instep_errors(root)
    if "--write-baseline" in argv:
        err = evidence_error(".", root, opt(argv, "--sha"))
        if not err and errors:
            err = f"{len(errors)} STAGE-INSTEP-ERROR line(s): in-step sampling failed, the run's rows are incomplete"
        if err:
            print(f"::error::stage_invisible --write-baseline refused: {err}")
            return 1
        write_baseline(seen, nearest, base)
        print(f"stage_invisible: wrote {len(seen)} rows ({len(set(base) - seen)} pruned, {len(seen - set(base))} added)")
        return 0
    new = sorted(seen - set(base))
    gone = sorted(set(base) - seen)
    bad_notes = [] if "--new-only" in argv else note_errors(base)
    print(f"STAGE-INVISIBLE seen={len(seen)} baseline={len(base)} new={len(new)} not_seen={len(gone)} "
          f"via_world_spawn={spawned} quests_with_qh={len(judged)} quests_judged={sum(1 for n in judged.values() if n)} "
          f"points_judged={sum(judged.values())} bad_notes={'not_judged' if '--new-only' in argv else len(bad_notes)} instep_errors={len(errors)}")
    if "--new-only" not in argv:
        qh_report(base)
    for line in errors:
        print(f"::error::{line.strip()} (in-step sampling raised: fix the runner, the evidence is incomplete)")
    for k in new:
        q, n, o = k
        print(f"::error::STAGE-INVISIBLE new: {q} at value {n}: nothing a player can see or click near {o} "
              f"(Quest Helper's npc step; {nearest.get(k, 'nearest=?')})")
    for (q, n, o), why in bad_notes:
        print(f"::error::stage_invisible baseline: {q}\t{n}\t{o}: the note {why}")
    for q, n, o in gone:
        print(f"  baseline row not seen (fixed? remove it): {q}\t{n}\t{o}")
    return 1 if new or bad_notes or errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
