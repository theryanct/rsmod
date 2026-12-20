#!/usr/bin/env python3
"""Quest Definition of Done table for the nightly report (text only; no cache data).

Per quest in QuestList.kt:
  playthrough  an integration test mentions the quest constant, and all its tests pass
  relog        one of those tests uses a relog() step
  transcript   no ERROR rows from tools/quest-check/transcript_diff.py for the quest package
  questcheck   no ERROR rows from tools/quest-check/quest_check.py (static half) for the package
  full_runner  DoD #1 (2026-11-30): one test class's QH-TRACE has an unbroken chain from 0 to the
               QuestDef complete value (tools/ci/full_runner.py writes full-runner.tsv)
  done         full_runner + all four
  journal      QuestJournalCoverageTest: the journal is pinned and renders text at every state
               (yes / no / not-run / n/a = no Wiki journal); not part of `done`, it has its own
               ratchet (dod_journal_baseline.txt)

Inputs (run after integ_summary.py): .data/integ/integ-results.tsv, .data/integ/transcript.tsv
(transcript_diff --out), .data/quest-check/static.tsv (quest_check.py), .data/integ/journal-coverage.tsv
(QuestJournalCoverageTest).
Writes .data/integ/quest-dod.tsv and appends a summary to summary.txt and $GITHUB_STEP_SUMMARY.
The per-quest totals are report-only; the RATCHET (dod_done_baseline.txt) fails the job when a
quest that was done loses a check (Ryan 2026-11-29); the JOURNAL RATCHET (dod_journal_baseline.txt)
fails it when a quest whose journal passed fails QuestJournalCoverageTest again.
"""
import csv
import glob
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
INTEG = os.path.join(ROOT, ".data", "integ")
QUEST_LIST = os.path.join(
    ROOT, "content/quests/src/main/kotlin/org/rsmod/content/quests/framework/QuestList.kt"
)
IMPORT = re.compile(r"^import org\.rsmod\.content\.quests\.([a-z0-9_]+)\.[A-Za-z0-9_]+\.Companion\.([A-Z0-9_]+)\s*$", re.M)


def read_tsv(path):
    if not os.path.exists(path):
        return None
    with open(path, encoding="utf-8", errors="replace") as f:
        lines = [l for l in f if not l.startswith("#")]
    return list(csv.DictReader(lines, delimiter="\t"))


def norm(s):
    return re.sub(r"[^a-z0-9]", "", s.lower())


def errors_by_package(rows):
    counts = {}
    for r in rows or []:
        if (r.get("level") or "").upper() != "ERROR":
            continue
        pkg = (r.get("location") or "").split("/", 1)[0].strip()
        if pkg:
            counts[pkg] = counts.get(pkg, 0) + 1
    return counts


def main():
    text = open(QUEST_LIST, encoding="utf-8").read()
    quests = sorted(set(IMPORT.findall(text)), key=lambda t: t[1])

    sources = {}
    for path in glob.glob(os.path.join(ROOT, "content", "**", "src", "integration", "**", "*.kt"), recursive=True):
        sources[os.path.basename(path)[:-3]] = open(path, encoding="utf-8", errors="replace").read()

    results = read_tsv(os.path.join(INTEG, "integ-results.tsv")) or []
    rank = {"pass": 0, "skip": 1, "fail": 2, "error": 3}
    # Worst status per class, ignoring skipped (@Disabled) cases unless every case is skipped:
    # one intentionally disabled edge case (or a class that only mentions the quest as a
    # requirement) must not mark the quest's passing playthrough as not done (b96: RBM II's
    # skipped close case flagged Rag and Bone Man I).
    worst = {}
    skipped_only = set()
    for r in results:
        cls, st = r["class"], r["status"]
        if st == "skip":
            if cls not in worst:
                skipped_only.add(cls)
            continue
        skipped_only.discard(cls)
        if cls not in worst or rank.get(st, 3) > rank.get(worst[cls], 3):
            worst[cls] = st
    for cls in skipped_only:
        worst.setdefault(cls, "skip")

    transcript = read_tsv(os.path.join(INTEG, "transcript.tsv"))
    static = read_tsv(os.path.join(ROOT, ".data", "quest-check", "static.tsv"))
    t_err = errors_by_package(transcript)
    q_err = errors_by_package(static)

    # Auto-relog (world): every playthrough relogs after each state change unless the quest is
    # listed in the shrink-only baseline.
    auto_path = os.path.join(ROOT, "content/quests/src/integration/resources/auto-relog-baseline.txt")
    auto_relog = None
    if os.path.exists(auto_path):
        with open(auto_path, encoding="utf-8") as f:
            auto_relog = {norm(l) for l in f if l.strip() and not l.startswith("#")}

    # Journal column: quest constant -> QuestDef name -> QuestJournalCoverageTest verdict.
    names, has_journal = quest_names()
    journal_rows = read_tsv(os.path.join(INTEG, "journal-coverage.tsv"))
    journal_verdict = {r["quest"]: r["journal"] for r in journal_rows or []}

    def journal(const):
        name = names.get(const)
        if name is None or not has_journal.get(name):
            return "n/a"
        v = journal_verdict.get(name)
        if journal_rows is None or v is None or v == "SKIP":
            return "not-run"
        return "yes" if v == "OK" else "no"

    def excluded(const, pkg):
        return norm(const) in auto_relog or norm(pkg) in auto_relog

    # DoD #1 (2026-11-30): a full runner = an unbroken QH-TRACE chain from 0 to complete in one test
    # class (tools/ci/full_runner.py, run before this). Missing file = n/a (not counted).
    full_rows = read_tsv(os.path.join(INTEG, "full-runner.tsv"))
    full_by_dir = {r["quest"]: r["full"] for r in full_rows} if full_rows else None

    rows = []
    for pkg, const in quests:
        word = re.compile(r"\b" + re.escape(const) + r"\b")
        classes = [c for c, src in sources.items() if word.search(src)]
        statuses = [worst[c] for c in classes if c in worst]
        if not classes:
            play = "missing"
        elif not statuses:
            play = "not-run"
        else:
            play = max(statuses, key=lambda s: rank.get(s, 3))
        if any("relog()" in sources[c] for c in classes):
            relog = "yes"
        elif auto_relog is not None and classes and not excluded(const, pkg):
            # PlaythroughRunner auto-relogs after every state change (world, 2026-11-29).
            relog = "yes"
        else:
            relog = "no"
        tr = "n/a" if transcript is None else str(t_err.get(pkg, 0))
        qc = "n/a" if static is None else str(q_err.get(pkg, 0))
        full = "n/a" if full_by_dir is None else full_by_dir.get(pkg, "no")
        done = full in ("yes", "n/a") and play == "pass" and relog == "yes" and tr == "0" and qc == "0"
        rows.append((const, pkg, play, relog, tr, qc, "yes" if done else "no", journal(const), full))

    os.makedirs(INTEG, exist_ok=True)
    with open(os.path.join(INTEG, "quest-dod.tsv"), "w", encoding="utf-8") as f:
        f.write("quest\tpackage\tplaythrough\trelog\ttranscript_errors\tquestcheck_errors\tdone\tjournal\tfull_runner\n")
        for r in rows:
            f.write("\t".join(r) + "\n")

    n = len(rows)
    def count(pred):
        return sum(1 for r in rows if pred(r))
    summary = (
        f"QUEST DoD (report-only): {count(lambda r: r[6] == 'yes')}/{n} done | "
        f"full runner {count(lambda r: r[8] == 'yes')}/{n} | "
        f"playthrough pass {count(lambda r: r[2] == 'pass')}/{n} | relog {count(lambda r: r[3] == 'yes')}/{n} | "
        f"transcript clean {count(lambda r: r[4] == '0')}/{n} | questcheck clean {count(lambda r: r[5] == '0')}/{n} | "
        f"journal ok {count(lambda r: r[7] == 'yes')}/{count(lambda r: r[7] != 'n/a')}\n"
    )
    sys.stdout.write(summary)
    with open(os.path.join(INTEG, "summary.txt"), "a", encoding="utf-8") as f:
        f.write("\n" + summary)
    step = os.environ.get("GITHUB_STEP_SUMMARY")
    if step:
        with open(step, "a", encoding="utf-8") as f:
            f.write("\n### Quest Definition of Done (report-only)\n\n" + summary + "\n")
            f.write("| quest | playthrough | relog | transcript ERR | questcheck ERR | done | journal |\n|---|---|---|---|---|---|---|\n")
            for r in rows:
                f.write(f"| {r[0]} | {r[2]} | {r[3]} | {r[4]} | {r[5]} | {r[6]} | {r[7]} |\n")

    rc = ratchet(rows, step)
    return journal_ratchet(rows, step) or rc


QUESTS_SRC = os.path.join(ROOT, "content/quests/src/main/kotlin/org/rsmod/content/quests")
JOURNALS = os.path.join(ROOT, "content/quests/src/main/resources/org/rsmod/content/quests/framework/journals")
SPECS = os.path.join(ROOT, "content", "quests", "specs")
sys.path.insert(0, os.path.join(ROOT, "tools", "quest-check"))
import questdefs  # noqa: E402  (shared with quest_check.py: plain, typed and QuestSpecs-loaded QuestDefs)


def quest_names():
    """Quest constant -> QuestDef name, and name -> whether it has a Wiki journal file
    (QuestDef.listRow: its `listRow` argument, else quest_ + the lowercased name's letters/digits)."""
    names, has = {}, {}
    for path in glob.glob(os.path.join(QUESTS_SRC, "**", "*.kt"), recursive=True):
        text = open(path, encoding="utf-8", errors="replace").read()
        try:
            defs, _ = questdefs.quest_defs(text, SPECS)  # unread / unreadable fail quest_check.py, not this report
        except (ValueError, OSError):
            continue
        for q in defs:
            name = q["name"]
            row = q["list_row"] or "quest_" + "".join(c for c in name.lower() if c.isalnum())
            names[q["const"]] = name
            has[name] = os.path.exists(os.path.join(JOURNALS, row + ".journal"))
    return names, has


JOURNAL_RATCHET = os.path.join(os.path.dirname(__file__), "dod_journal_baseline.txt")


def journal_ratchet(rows, step):
    """JOURNAL RATCHET: a quest listed in dod_journal_baseline.txt (its journal passed
    QuestJournalCoverageTest: every step pinned or picked by a JournalStages hook, text at every state)
    must keep passing. Returns 1 if one regressed; newly passing quests are printed (grow-only)."""
    if not os.path.exists(JOURNAL_RATCHET):
        return 0
    with open(JOURNAL_RATCHET, encoding="utf-8") as f:
        locked = {l.strip() for l in f if l.strip() and not l.startswith("#")}
    regressed = sorted(r[0] for r in rows if r[0] in locked and r[7] == "no")
    newly = sorted(r[0] for r in rows if r[7] == "yes" and r[0] not in locked)
    lines = []
    if regressed:
        lines.append(f"JOURNAL RATCHET FAILED: {len(regressed)} quest journal(s) regressed (QuestJournalCoverageTest): " + ", ".join(regressed))
    if newly:
        lines.append(f"Journal ratchet: {len(newly)} newly passing (add to tools/ci/dod_journal_baseline.txt): " + ", ".join(newly))
    if lines:
        text = "\n".join(lines) + "\n"
        sys.stdout.write(text)
        with open(os.path.join(INTEG, "summary.txt"), "a", encoding="utf-8") as f:
            f.write(text)
        if step:
            with open(step, "a", encoding="utf-8") as f:
                f.write("\n```\n" + text + "```\n")
    return 1 if regressed else 0


RATCHET = os.path.join(os.path.dirname(__file__), "dod_done_baseline.txt")


def ratchet(rows, step):
    """DoD RATCHET (Ryan 2026-11-29): a quest listed in dod_done_baseline.txt must stay done.
    Returns 1 (fails the job) if any listed quest lost a check; newly done quests are printed
    so they can be added (the file only grows)."""
    if not os.path.exists(RATCHET):
        return 0
    with open(RATCHET, encoding="utf-8") as f:
        locked = {l.strip() for l in f if l.strip() and not l.startswith("#")}
    by_quest = {r[0]: r for r in rows}
    regressed = []
    for q in sorted(locked):
        r = by_quest.get(q)
        if r is None:
            continue  # quest removed from QuestList; not a regression of its checks
        # A focused/partial run that didn't run this quest's tests is not a regression. Nor is one that ran only some of
        # its parts: full_runner.py says not-run only for quests whose whole playthrough was not picked.
        if r[2] == "not-run" or r[8] == "not-run":
            continue
        if r[6] != "yes":
            regressed.append(f"{q}: full_runner={r[8]} playthrough={r[2]} relog={r[3]} transcript_errors={r[4]} questcheck_errors={r[5]}")
    newly = sorted(r[0] for r in rows if r[6] == "yes" and r[0] not in locked)
    lines = []
    if regressed:
        lines.append(f"DoD RATCHET FAILED: {len(regressed)} done quest(s) regressed:")
        lines += ["  " + x for x in regressed]
    if newly:
        lines.append(f"DoD ratchet: {len(newly)} newly done (add to tools/ci/dod_done_baseline.txt): " + ", ".join(newly))
    if lines:
        text = "\n".join(lines) + "\n"
        sys.stdout.write(text)
        with open(os.path.join(INTEG, "summary.txt"), "a", encoding="utf-8") as f:
            f.write(text)
        if step:
            with open(step, "a", encoding="utf-8") as f:
                f.write("\n```\n" + text + "```\n")
    return 1 if regressed else 0


if __name__ == "__main__":
    sys.exit(main())
