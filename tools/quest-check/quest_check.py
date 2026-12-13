#!/usr/bin/env python3
"""QUEST CHECK, static half (manager's quest-quality program, 2026-11-28).

Reads content/quests sources only (no gradle, no cache). Writes, under .data/quest-check/:
  static.tsv     quest, owner, check, level, subject, detail, file:line   (checks 4 and 5)
  teleports.tsv  quest, x, z, level, file:line   (CoordGrid literals; the boot half verifies them)

Checks:
  4 end-state   setQuestState(Q, v) with v >= Q's complete (or `.complete`): ERROR. Only
                completeQuest() may write the complete value (world: Sheep Shearer class).
  7 placeholder a transcript "[token]" in a shown line that no quest code substitutes: INFO.
  6 variants    a "Dialogue N" (Wiki random variant) option grouped with real options: WARN.
  5 dialogue    runQuestSection / runQuestBranch with a literal null npc whose dialogue section
                has non-Player speakers missing from the call's `speakers` map: ERROR for a
                section, WARN for a branch (only part of the section may run). (Restless Ghost.)

Suppress a finding with a row in tools/quest-check/quest_check_suppress.tsv:
  check<TAB>subject<TAB>note   (subject as printed in static.tsv), or
  speaker<TAB>Name<TAB>note    (a narrator voice allowed in npc-less dialogue).
Owners come from tools/quest-check/quest_owners.tsv (quest name -> owner); default "unassigned".

Grandfathered rule 6 / 7 findings (shrink-only; owner column for the fix):
  tools/quest-check/quest_check_67_baseline.tsv   check<TAB>subject<TAB>quest<TAB>owner

Quests are found by tools/quest-check/questdefs.py (plain, typed and QuestSpecs-loaded QuestDefs).

Usage: python3 tools/quest-check/quest_check.py [repo_root]
Exit 1 when an ERROR, or a rule 6 / 7 finding, is neither suppressed nor grandfathered, when a
grandfathered row is stale, or when a QuestDef( call cannot be read; else 0. Summary lines:
  questcheck-static: E errors, W warns
  QUEST-CHECK quests=N gated=G grandfathered=B new=X stale=S unreadable=U
"""
import os
import re
import sys

ROOT = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "..", ".."))
KT = os.path.join(ROOT, "content", "quests", "src", "main", "kotlin", "org", "rsmod", "content", "quests")
RES = os.path.join(ROOT, "content", "quests", "src", "main", "resources", "org", "rsmod", "content", "quests")
OUT = os.path.join(ROOT, ".data", "quest-check")
TOOLS = os.path.join(ROOT, "tools", "quest-check")
SPECS = os.path.join(ROOT, "content", "quests", "specs")
BASELINE = "quest_check_67_baseline.tsv"
QUEST_LIST = os.path.join(KT, "framework", "QuestList.kt")
QUEST_LIST_IMPORT = re.compile(r"^import org\.rsmod\.content\.quests\.[a-z0-9_]+\.[A-Za-z0-9_]+\.Companion\.([A-Z0-9_]+)\s*$", re.M)
GATED = {"6-variants", "7-placeholder"}

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import questdefs  # noqa: E402  (shared with tools/ci/quest_dod.py and transcript_diff.py, via qc.questdefs)
# Other tools import names from this module (transcript_diff: questdefs, SPECS, load_tsv, ...;
# silent_progress_npcs: dialogue_sections); quest_check_test's importer case pins every one of them.
CONST = re.compile(r"(?:const\s+)?val\s+([A-Z][A-Z0-9_]*)\s*(?::\s*Int)?\s*=\s*(-?\d+)\b")
SET_STATE = re.compile(r"setQuestState\(\s*([A-Za-z_][A-Za-z0-9_.]*)\s*,\s*([^)\n]+)\)")
RUN_CALL = re.compile(r"runQuest(Section|Branch)\(\s*null\s*,")
# Runner keywords, plus Wiki tags that mean "carry on" (the runner treats unknown tags as a no-op).
KNOWN_ACTIONS = {"end", "above", "other", "previous", "initial", "continue", "continues", "below", ""}
COORD = re.compile(r"CoordGrid\(\s*(-?\d+)\s*,\s*(-?\d+)\s*(?:,\s*(-?\d+)\s*)?(?:,\s*(-?\d+)\s*,\s*(-?\d+)\s*)?\)")


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def load_tsv(path, cols):
    rows = []
    if not os.path.exists(path):
        return rows
    for line in read(path).splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) >= cols:
            rows.append(parts)
    return rows


def call_args(text, start):
    """Text of the call starting at the '(' at or after `start`, up to its matching ')'."""
    i = text.index("(", start)
    depth = 0
    for j in range(i, len(text)):
        c = text[j]
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return text[i + 1 : j]
    return text[i + 1 :]


def split_args(args):
    out, depth, cur, quote = [], 0, "", False
    for c in args:
        if c == '"':
            quote = not quote
        if not quote:
            if c in "([{":
                depth += 1
            elif c in ")]}":
                depth -= 1
            elif c == "," and depth == 0:
                out.append(cur.strip())
                cur = ""
                continue
        cur += c
    if cur.strip():
        out.append(cur.strip())
    return out


def dialogue_sections(pkg_dir):
    """section title -> list of speaker names (non-Player lines), over every .dialogue in pkg."""
    sections = {}
    if not os.path.isdir(pkg_dir):
        return sections
    for name in os.listdir(pkg_dir):
        if not name.endswith(".dialogue"):
            continue
        current, seen = None, {}
        for line in read(os.path.join(pkg_dir, name)).splitlines():
            if line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) >= 3 and parts[1] == "section":
                title = parts[2]
                seen[title] = seen.get(title, 0) + 1
                if seen[title] > 1:
                    title = f"{title} ({seen[title]})"
                current = sections.setdefault(title, set())
            elif len(parts) >= 4 and parts[1] == "line" and current is not None:
                if parts[2] != "Player":
                    current.add(parts[2])
    return sections


VARIANT = re.compile(r"^Dialogue ?\d+$", re.I)


def variant_groups(primary, owner, pkg, dname, text, findings, suppress):
    """Check 6: Wiki "Dialogue N" random-variant headings. The runner plays one at random only
    when EVERY option of the group is a "Dialogue N"; a group mixing them with real options
    shows a menu with "Dialogue 1" in it (General Bentnoze): WARN."""
    groups, parents, run = {}, [], {}  # parents: stack of (depth, line number)
    for lineno, line in enumerate(text.splitlines(), 1):
        if line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 3 or not parts[0].isdigit():
            continue
        depth = int(parts[0])
        if parts[1] == "section":
            parents = []
        while parents and parents[-1][0] >= depth:
            parents.pop()
        parent = parents[-1][1] if parents else -1
        key = (parent, depth)
        if parts[1] == "option":
            # Like the runner: only consecutive sibling options form one menu.
            groups.setdefault(key + (run.get(key, 0),), []).append((lineno, parts[2].strip()))
        else:
            run[key] = run.get(key, 0) + 1
        parents.append((depth, lineno))
    for opts in groups.values():
        hits = [o for o in opts if VARIANT.match(o[1])]
        subject = f"{dname}:{hits[0][0]}" if hits else ""
        if hits and len(hits) != len(opts) and ("6-variants", subject) not in suppress:
            findings.append((primary, owner, "6-variants", "WARN", subject,
                             "'Dialogue N' variants mixed with real options: shown as a menu",
                             f"{pkg}/{subject}"))


PLACEHOLDER = re.compile(r"\[([^\[\]/]+)\]")


def placeholders(primary, owner, pkg, dname, text, all_code, findings, suppress):
    """Check 7: transcript placeholders ("[word 1]", "[X]", "[1-32]") in shown lines/boxes that no
    hook substitutes: the player sees them literally (Demon Slayer's incantation). A token counts
    as handled when the quest's code mentions it (or its first word, e.g. "[word"). "[a/b]" pairs
    are the runner's own (body type). INFO, one per token per file."""
    seen = set()
    for lineno, line in enumerate(text.splitlines(), 1):
        parts = line.split("\t")
        if len(parts) < 3 or parts[1] not in ("line", "box"):
            continue
        shown = parts[-1]
        for m in PLACEHOLDER.finditer(shown):
            token = m.group(0)
            head = "[" + m.group(1).split(" ")[0]
            if token in seen or token in all_code or (" " in m.group(1) and head in all_code):
                continue
            seen.add(token)
            if ("7-placeholder", f"{dname}:{token}") in suppress:
                continue
            findings.append((primary, owner, "7-placeholder", "INFO", f"{dname}:{token}",
                             "placeholder shown literally (no hook substitutes it)", f"{pkg}/{dname}:{lineno}"))


# Packages with .dialogue files but no QuestDef (npc chat, travel, minigame text) have no quest
# name to file findings under: rules 6 and 7 run on them under the package name, owned per
# DIALOGUE_ONLY_TSV (`package<TAB>owner`). The list is exact: an unlisted dialogue-only package, or
# a listed one that gained a QuestDef or lost its .dialogue files, fails the check.
DIALOGUE_ONLY_TSV = "dialogue_only_packages.tsv"


def dialogue_only_rules(pkg, files, findings, suppress, seen, listed):
    """Rules 6 and 7 for a package with .dialogue files and no QuestDef (see DIALOGUE_ONLY_TSV). The
    findings carry the package name as their quest; rule 7 counts the package's code as hooks."""
    dpath = os.path.join(RES, pkg)
    if not os.path.isdir(dpath):
        return
    # Nested too (npcs/ keeps its chat in npcs/draynor/, npcs/exchanges/): dname is relative to dpath.
    dnames = sorted(os.path.relpath(os.path.join(dp, f), dpath).replace(os.sep, "/")
                    for dp, _, fns in os.walk(dpath) for f in fns if f.endswith(".dialogue"))
    if not dnames:
        return
    seen.append(pkg)
    owner = listed.get(pkg, "unassigned")
    # The package's code, nested files included, counts as hooks for rule 7.
    code = [read(os.path.join(dp, f)) for dp, _, fns in os.walk(os.path.join(KT, pkg)) for f in sorted(fns)
            if f.endswith(".kt")]
    all_code = "\n".join(code) if code else "\n".join(files.values())
    for dname in dnames:
        text = read(os.path.join(dpath, dname))
        variant_groups(pkg, owner, pkg, dname, text, findings, suppress)
        placeholders(pkg, owner, pkg, dname, text, all_code, findings, suppress)


def main():
    owners = {r[0].strip().lower(): r[1].strip() for r in load_tsv(os.path.join(TOOLS, "quest_owners.tsv"), 2)}
    suppress_rows = load_tsv(os.path.join(TOOLS, "quest_check_suppress.tsv"), 2)
    suppress = {(r[0].strip(), r[1].strip()) for r in suppress_rows}
    # `speaker<TAB>Name` rows: npc-less narrator voices the runner shows as a mesbox (world).
    narrators = {r[1].strip() for r in suppress_rows if r[0].strip() == "speaker"}
    findings, teleports, spawned = [], [], set()
    unreadable, n_quests, found_consts = [], 0, set()
    dialogue_only = []  # packages with .dialogue files but no QuestDef (checked by rules 6 / 7 only)
    listed_only = {r[0].strip(): r[1].strip() for r in load_tsv(os.path.join(TOOLS, DIALOGUE_ONLY_TSV), 2)}

    for pkg in sorted(os.listdir(KT)):
        pdir = os.path.join(KT, pkg)
        if not os.path.isdir(pdir) or pkg == "framework":
            continue
        files = {f: read(os.path.join(pdir, f)) for f in os.listdir(pdir) if f.endswith(".kt")}
        consts = {}
        for text in files.values():
            for m in CONST.finditer(text):
                consts[m.group(1)] = int(m.group(2))
        quests = {}  # const name -> (display name, complete)
        unread_before = len(unreadable)
        for fname, text in sorted(files.items()):
            try:
                defs, unread = questdefs.quest_defs(text, SPECS)
            except (ValueError, OSError) as ex:
                unreadable.append(f"{pkg}/{fname} ({ex})")
                continue
            for off in unread:
                unreadable.append(f"{pkg}/{fname}:{text.count(chr(10), 0, off) + 1}")
            for q in defs:
                comp = q["complete"]
                if isinstance(comp, int):
                    complete = comp
                elif comp and re.fullmatch(r"-?\d+", comp):
                    complete = int(comp)
                else:
                    complete = consts.get(comp or "")
                quests[q["const"]] = (q["name"], complete)
                found_consts.add(q["const"])
        if not quests:
            if len(unreadable) == unread_before:  # an unreadable QuestDef already fails the check
                dialogue_only_rules(pkg, files, findings, suppress, dialogue_only, listed_only)
            continue
        n_quests += len(quests)
        primary = next(iter(quests.values()))[0]
        owner = owners.get(primary.lower(), "unassigned")
        sections = dialogue_sections(os.path.join(RES, pkg))

        def add(check, level, subject, detail, fname, pos, text):
            if (check, subject) in suppress:
                return
            line = text.count("\n", 0, pos) + 1
            findings.append((primary, owner, check, level, subject, detail, f"{pkg}/{fname}:{line}"))

        # Npc refs the quest code spawns or transmogs into itself: any `Refs.field` on a line that
        # builds an `Npc(npcTypes[...])` or calls `.transmog(npcTypes[...])` (list fields like
        # `locals[index]` and if/else picks included). The boot check treats a bound-but-unspawned
        # npc in this list as quest-spawned (INFO), not missing.
        fields = {}
        for text in files.values():
            for m in re.finditer(r'val\s+([a-z_][a-z0-9_]*)\s*=\s*find\("([^"]+)"\)', text):
                fields.setdefault(m.group(1), set()).add(m.group(2))
            for m in re.finditer(r'val\s+([a-z_][a-z0-9_]*)\s*=\s*listOf\((.*?)\)\s*\n(?=\s*(?:val|\}|/\*|//))', text, re.S):
                for name in re.findall(r'find\("([^"]+)"\)', m.group(2)):
                    fields.setdefault(m.group(1), set()).add(name)
        for text in files.values():
            for line in text.splitlines():
                if "npcTypes[" not in line or not ("Npc(" in line or ".transmog(" in line):
                    continue
                for ref in re.findall(r'\b[A-Z][A-Za-z0-9_]*\.([a-z_][a-z0-9_]*)', line):
                    spawned.update(fields.get(ref, ()))
        for row in suppress_rows:
            if row[0].strip() == "spawned":  # `spawned<TAB>npc_name` allowance
                spawned.add(row[1].strip())

        # Check 5b: dialogue action tags the runner doesn't know and no hook mentions.
        all_code = "\n".join(files.values())
        dpath = os.path.join(RES, pkg)
        if os.path.isdir(dpath):
            for dname in os.listdir(dpath):
                if not dname.endswith(".dialogue"):
                    continue
                variant_groups(primary, owner, pkg, dname, read(os.path.join(dpath, dname)), findings, suppress)
                placeholders(primary, owner, pkg, dname, read(os.path.join(dpath, dname)), all_code, findings, suppress)
                for lineno, line in enumerate(read(os.path.join(dpath, dname)).splitlines(), 1):
                    parts = line.split("\t")
                    if len(parts) < 3 or parts[1] != "action":
                        continue
                    tag = parts[2].strip()
                    if tag.lower() in KNOWN_ACTIONS or tag.startswith("(") or re.match(r"(If|On|When) ", tag, re.I):
                        continue
                    if f'"{tag}"' in all_code:
                        continue
                    if ("5-action", tag) in suppress:
                        continue
                    findings.append((primary, owner, "5-action", "INFO", f"action '{tag}'",
                                     "unknown to the runner and no hook mentions it (treated as a no-op)",
                                     f"{pkg}/{dname}:{lineno}"))

        for fname, text in files.items():
            # Check 4: direct writes of the complete value.
            for m in SET_STATE.finditer(text):
                qname, value = m.group(1).split(".")[-1], m.group(2).strip()
                q = quests.get(qname)
                if q is None:
                    continue
                complete = q[1]
                v = None
                if re.fullmatch(r"-?\d+", value):
                    v = int(value)
                elif value in consts:
                    v = consts[value]
                if value.endswith(".complete") or (v is not None and complete is not None and v >= complete):
                    add("4-end-state", "ERROR", f"setQuestState({qname}, {value})",
                        f"writes >= complete ({complete}); use completeQuest()", fname, m.start(), text)
            # Check 5: null-npc dialogue with npc speakers.
            for m in RUN_CALL.finditer(text):
                args = split_args(call_args(text, m.start()))
                kind = m.group(1)
                if len(args) < 3:
                    continue
                sec = args[2].strip()
                if not (sec.startswith('"') and sec.endswith('"')):
                    continue
                if "$" in sec:  # string template: the section is chosen at runtime
                    continue
                sec = sec[1:-1].replace('\\"', '"')
                # speakers: named, or positional (5th arg of runQuestSection, 6th of runQuestBranch).
                named = next((a for a in args if re.match(r"speakers\s*=", a)), None)
                pos = 4 if kind == "Section" else 5
                positional = [a for a in args if not re.match(r"[a-z]+\s*=", a)]
                if named:
                    speakers_arg = named.split("=", 1)[1].strip()
                else:
                    speakers_arg = positional[pos] if len(positional) > pos else ""
                needed = sections.get(sec)
                if needed is None:
                    add("5-dialogue", "WARN", f"section '{sec}'", "section not found in the quest's .dialogue", fname, m.start(), text)
                    continue
                if speakers_arg and not re.match(r"(mapOf|emptyMap)\b", speakers_arg):
                    # Built elsewhere (a variable or function): its keys can't be seen statically.
                    continue
                provided = set(re.findall(r'"([^"]+)"\s+to\b', speakers_arg))
                missing = sorted(needed - provided - narrators)
                if missing:
                    level = "ERROR" if kind == "Section" else "WARN"
                    add("5-dialogue", level, f"section '{sec}'",
                        f"null npc; no speaker for {', '.join(missing)}", fname, m.start(), text)
            # Check 6 (extraction): CoordGrid literals used as teleport destinations: on a line
            # that teleports, or a `val NAME = CoordGrid(...)` whose NAME a teleport call uses.
            tele_names = set(re.findall(r"(?:telejump|teleport\w*|telejumpTo)\(\s*([A-Z][A-Z0-9_]*)", text))
            for m in COORD.finditer(text):
                line_start = text.rfind("\n", 0, m.start()) + 1
                line_text = text[line_start : text.find("\n", m.end())]
                named = re.match(r"\s*(?:private\s+)?(?:const\s+)?val\s+([A-Z][A-Z0-9_]*)\s*=", line_text)
                is_tele = re.search(r"telejump|teleport", line_text, re.I) or (named and named.group(1) in tele_names)
                if not is_tele:
                    continue
                g = [x for x in m.groups() if x is not None]
                if len(g) == 5:  # level, mx, mz, lx, lz
                    level, mx, mz, lx, lz = map(int, g)
                    x, z = mx * 64 + lx, mz * 64 + lz
                elif len(g) in (2, 3):
                    x, z = int(g[0]), int(g[1])
                    level = int(g[2]) if len(g) == 3 else 0
                else:
                    continue
                line = text.count("\n", 0, m.start()) + 1
                teleports.append((primary, x, z, level, f"{pkg}/{fname}:{line}"))

    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, "static.tsv"), "w", encoding="utf-8", newline="\n") as f:
        f.write("quest\towner\tcheck\tlevel\tsubject\tdetail\tlocation\n")
        for row in sorted(findings, key=lambda r: (r[3] != "ERROR", r[1], r[0])):
            f.write("\t".join(map(str, row)) + "\n")
    with open(os.path.join(OUT, "teleports.tsv"), "w", encoding="utf-8", newline="\n") as f:
        f.write("quest\tx\tz\tlevel\tlocation\n")
        for row in teleports:
            f.write("\t".join(map(str, row)) + "\n")
    with open(os.path.join(OUT, "spawned_npcs.txt"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(sorted(spawned)) + "\n")
    errors = sum(1 for r in findings if r[3] == "ERROR")
    warns = sum(1 for r in findings if r[3] == "WARN")
    print(f"questcheck-static: {errors} errors, {warns} warns ({len(teleports)} coords, {len(spawned)} quest-spawned npcs for the boot check)")

    # Gate: an ERROR, or a rule 6 / rule 7 finding, fails unless it is suppressed (reasoned, in
    # quest_check_suppress.tsv) or grandfathered (quest_check_67_baseline.tsv, shrink-only: a row
    # whose finding is gone must be deleted). Other WARN / INFO rows stay report-only.
    # Keyed on (check, subject, quest): a grandfathered subject never covers the same one elsewhere.
    baseline = {(r[0].strip(), r[1].strip(), r[2].strip()) for r in load_tsv(os.path.join(TOOLS, BASELINE), 3)}
    gating = {(r[2], r[4], r[0]): r for r in findings if r[3] == "ERROR" or r[2] in GATED}
    new = [r for k, r in sorted(gating.items()) if k not in baseline]
    stale = sorted(k for k in baseline if k not in gating)
    for r in new:
        print(f"QUEST-CHECK FAIL {r[2]} {r[3]} {r[4]} ({r[0]}, {r[1]}): {r[5]} at {r[6]}")
    for k in stale:
        print(f"QUEST-CHECK FAIL stale {BASELINE} row: {k[0]} {k[1]} ({k[2]}) no longer found; delete the row")
    # Cross-check: every quest QuestList.kt imports must have been read here (a declaration form
    # questdefs.py does not know would otherwise skip that quest's package silently).
    if os.path.exists(QUEST_LIST):
        listed = set(QUEST_LIST_IMPORT.findall(read(QUEST_LIST)))
        for const in sorted(listed - found_consts):
            unreadable.append(f"QuestList.kt const {const} (no QuestDef declaration found for it)")
    for loc in unreadable:
        print(f"QUEST-CHECK FAIL cannot read a quest at {loc}: declare it as `val NAME = QuestDef(` "
              "with a literal name, or the QuestSpecs form (tools/quest-check/questdefs.py)")
    # Dialogue-only packages: the found set must equal the listed one (no silently unchecked package).
    listing = []
    for pkg in sorted(set(dialogue_only) - set(listed_only)):
        listing.append(f"QUEST-CHECK FAIL dialogue-only package {pkg} (.dialogue, no QuestDef) is not in "
                       f"{DIALOGUE_ONLY_TSV}: add `{pkg}<TAB>owner`")
    for pkg in sorted(set(listed_only) - set(dialogue_only)):
        listing.append(f"QUEST-CHECK FAIL {DIALOGUE_ONLY_TSV} lists {pkg}, which has a QuestDef, no "
                       ".dialogue or no package: delete the row")
    for line in listing:
        print(line)
    print(f"QUEST-CHECK-DIALOGUE-ONLY packages={len(dialogue_only)} listed={len(listed_only)} "
          f"mismatched={len(listing)}")
    bad = len(new) + len(stale) + len(unreadable) + len(listing)
    print(f"QUEST-CHECK quests={n_quests} gated={len(gating)} grandfathered={len(gating) - len(new)} "
          f"new={len(new)} stale={len(stale)} unreadable={len(unreadable)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
