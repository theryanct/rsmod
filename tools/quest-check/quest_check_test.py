#!/usr/bin/env python3
"""Fixtures for quest_check.py (the static quest check) and questdefs.py (shared quest discovery).

Each case builds a tiny repo in a temp dir and runs quest_check.py on it with that root, so the
real .data/quest-check output is never touched. Prints one line per case and a final
  QUEST-CHECK-FIXTURES cases=N ok=M
Exit 1 if any case fails.
"""
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import questdefs  # noqa: E402

PY = sys.executable
TMP = []
PKG = "org/rsmod/content/quests"


def kt(const="DEMO", typed=False, extra=""):
    t = ": QuestDef " if typed else " "
    return (f"package x\nobject Demo {{\n    val {const}{t}=\n        QuestDef(\n            name = \"Demo Quest\",\n"
            f"            complete = 10,\n        )\n{extra}}}\n")


SPEC_KT = ("package x\nobject Spec {\n    const val SPEC = \"demo_spec\"\n    val SPECQ: QuestDef =\n"
           "        QuestSpecs.load(SPEC).let { spec ->\n            QuestDef(\n                name = spec.name,\n"
           "                complete = spec.complete,\n            )\n        }\n}\n")
VARIANT_DLG = "0\tsection\tStart\n1\toption\tDialogue 1\n1\toption\tAsk about the quest\n"
PLACEHOLDER_DLG = "0\tsection\tStart\n1\tline\tWizard\tSay [Word 1] three times.\n"
CLEAN_DLG = "0\tsection\tStart\n1\tline\tWizard\tHello there.\n"


def repo(pkg="demo", code=None, dialogue=None, suppress="", baseline=None, files=None):
    d = tempfile.mkdtemp(prefix="qc-fx-")
    TMP.append(d)
    w = lambda rel, text: (os.makedirs(os.path.dirname(os.path.join(d, rel)), exist_ok=True),
                           open(os.path.join(d, rel), "w", encoding="utf-8", newline="\n").write(text))
    w(f"content/quests/src/main/kotlin/{PKG}/{pkg}/Demo.kt", kt() if code is None else code)
    if dialogue is not None:
        w(f"content/quests/src/main/resources/{PKG}/{pkg}/demo.dialogue", dialogue)
    w("tools/quest-check/quest_owners.tsv", "Demo Quest\tworld\n")
    w("tools/quest-check/quest_check_suppress.tsv", "# check\tsubject\tnote\n" + suppress)
    if baseline is not None:
        w("tools/quest-check/quest_check_67_baseline.tsv", "# check\tsubject\tquest\towner\n" + baseline)
    for rel, text in (files or {}).items():
        w(rel, text)
    return d


def run(d):
    r = subprocess.run([PY, "-I", os.path.join(HERE, "quest_check.py"), d], capture_output=True, text=True)
    return r.returncode, r.stdout + r.stderr


def static_rows(d):
    p = os.path.join(d, ".data", "quest-check", "static.tsv")
    return open(p, encoding="utf-8").read() if os.path.exists(p) else ""


# --- rule 6 / rule 7 must fail -------------------------------------------------------------

def case_variant_fails():
    rc, out = run(repo(dialogue=VARIANT_DLG))
    return rc == 1 and "6-variants" in out and "demo.dialogue:2" in out


def case_placeholder_fails():
    rc, out = run(repo(dialogue=PLACEHOLDER_DLG))
    return rc == 1 and "7-placeholder" in out and "demo.dialogue:[Word 1]" in out


def case_suppressed_passes():
    rc, out = run(repo(dialogue=VARIANT_DLG + PLACEHOLDER_DLG.replace("0\tsection\tStart\n", ""),
                       suppress="6-variants\tdemo.dialogue:2\tresolved in code\n"
                                "7-placeholder\tdemo.dialogue:[Word 1]\tsubstituted in code\n"))
    return rc == 0 and "quests=1 gated=0" in out, out


def case_baseline_passes_new_fails():
    """A grandfathered finding passes; a different token in the same file still fails."""
    base = "7-placeholder\tdemo.dialogue:[Word 1]\tDemo Quest\tworld\n"
    rc, _ = run(repo(dialogue=PLACEHOLDER_DLG, baseline=base))
    rc2, out2 = run(repo(dialogue=PLACEHOLDER_DLG + "1\tline\tWizard\tThen [Word 2].\n", baseline=base))
    return rc == 0 and rc2 == 1 and "[Word 2]" in out2 and "[Word 1]" not in out2.split("FAIL", 1)[-1]


def case_stale_baseline_fails():
    """A baseline row whose finding is gone must be removed (the list only shrinks)."""
    rc, out = run(repo(dialogue=CLEAN_DLG, baseline="7-placeholder\tdemo.dialogue:[Gone]\tDemo Quest\tworld\n"))
    return rc == 1 and "stale" in out


def case_substituted_placeholder_passes():
    rc, out = run(repo(code=kt(extra='    val w = "[Word 1]"\n'), dialogue=PLACEHOLDER_DLG))
    return rc == 0 and "quests=1 gated=0" in out


def case_all_variant_group_passes():
    dlg = "0\tsection\tStart\n1\toption\tDialogue 1\n1\toption\tDialogue 2\n"
    rc, out = run(repo(dialogue=dlg))
    return rc == 0 and "quests=1 gated=0" in out


def case_baseline_is_per_quest():
    """r1 #2: a grandfathered subject in one quest does not cover the same subject in another."""
    base = "7-placeholder\tdemo.dialogue:[Word 1]\tOther Quest\tworld\n"
    rc, out = run(repo(dialogue=PLACEHOLDER_DLG, baseline=base))
    return rc == 1 and "FAIL 7-placeholder" in out and "stale" in out


def case_spaced_and_qualified_calls():
    """r1 #1: `QuestDef (` and `org.x.QuestDef(` are read (or fail closed), never skipped."""
    spaced = kt().replace("QuestDef(", "QuestDef (")
    qual = kt().replace("QuestDef(", "org.rsmod.content.quests.framework.QuestDef(")
    odd = "package x\nobject O {\n    fun f() = org.x.QuestDef (name = \"O\", complete = 1)\n}\n"
    rc1, out1 = run(repo(code=spaced, dialogue=PLACEHOLDER_DLG))
    rc2, out2 = run(repo(code=qual, dialogue=PLACEHOLDER_DLG))
    rc3, out3 = run(repo(code=odd, dialogue=CLEAN_DLG))
    return (rc1 == 1 and "7-placeholder" in out1 and rc2 == 1 and "7-placeholder" in out2
            and rc3 == 1 and "cannot read" in out3)


NO_QUEST_KT = "package x\nobject Chat {\n    fun f() = 1\n}\n"


def case_dialogue_only_rules():
    """A listed dialogue-only package (no QuestDef) gets rules 6 and 7 under its package name and
    owner; with neither finding it passes."""
    listed = {"tools/quest-check/dialogue_only_packages.tsv": "# package\towner\nchat\tskilling\n"}
    rc, out = run(repo(pkg="chat", code=NO_QUEST_KT, dialogue=VARIANT_DLG + "1\tline\tWizard\tSay [Word 1].\n",
                       files=listed))
    rc2, out2 = run(repo(pkg="chat", code=NO_QUEST_KT, dialogue=CLEAN_DLG, files=listed))
    return (rc == 1 and "FAIL 6-variants WARN demo.dialogue:2 (chat, skilling)" in out
            and "FAIL 7-placeholder INFO demo.dialogue:[Word 1] (chat, skilling)" in out
            and rc2 == 0 and "QUEST-CHECK-DIALOGUE-ONLY packages=1 listed=1 mismatched=0" in out2), out + out2


def case_dialogue_only_nested():
    """A dialogue-only package whose .dialogue files are all in subdirectories (npcs/draynor/...) is
    found and checked; the subject keeps the subdirectory; nested Kotlin counts as hooks."""
    nested = {f"content/quests/src/main/resources/{PKG}/chat/town/crier.dialogue": VARIANT_DLG,
              "tools/quest-check/dialogue_only_packages.tsv": "chat\tworld\n"}
    rc, out = run(repo(pkg="chat", code=NO_QUEST_KT, files=nested))
    hooked = dict(nested)
    hooked[f"content/quests/src/main/resources/{PKG}/chat/town/crier.dialogue"] = PLACEHOLDER_DLG
    hooked[f"content/quests/src/main/kotlin/{PKG}/chat/town/Crier.kt"] = 'package x\nval w = "[Word 1]"\n'
    rc2, out2 = run(repo(pkg="chat", code=NO_QUEST_KT, files=hooked))
    return (rc == 1 and "FAIL 6-variants WARN town/crier.dialogue:2 (chat, world)" in out
            and "packages=1 listed=1 mismatched=0" in out and rc2 == 0), out + out2


def case_dialogue_only_list_exact():
    """Unlisted dialogue-only package fails (add it); a listed package with a QuestDef, or a
    listed package that does not exist, fails (delete the row). Kotlin with no .dialogue is ignored."""
    rc1, out1 = run(repo(pkg="chat", code=NO_QUEST_KT, dialogue=CLEAN_DLG))
    stale = {"tools/quest-check/dialogue_only_packages.tsv": "demo\tworld\ngone\tworld\n"}
    rc2, out2 = run(repo(dialogue=CLEAN_DLG, files=stale))
    rc3, out3 = run(repo(pkg="chat", code=NO_QUEST_KT))
    return (rc1 == 1 and "dialogue-only package chat" in out1 and "not in dialogue_only_packages.tsv" in out1
            and rc2 == 1 and "lists demo" in out2 and "lists gone" in out2
            and rc3 == 0 and "packages=0 listed=0 mismatched=0" in out3), out1 + out2 + out3


def case_non_literal_name_fails():
    """r1 #6: a non-literal name would give the wrong owner / journal row: fail closed."""
    code = kt().replace('name = "Demo Quest"', "name = NAME")
    rc, out = run(repo(code=code, dialogue=CLEAN_DLG))
    return rc == 1 and "cannot read" in out and "not a string literal" in out


def case_questlist_cross_check():
    """A quest QuestList.kt imports but no declaration form found fails (anti-skip)."""
    ql = (f"package x\nimport org.rsmod.content.quests.demo.Demo.Companion.DEMO\n"
          f"import org.rsmod.content.quests.ghost.Ghost.Companion.GHOST\n")
    rc, out = run(repo(dialogue=CLEAN_DLG, files={f"content/quests/src/main/kotlin/{PKG}/framework/QuestList.kt": ql}))
    return rc == 1 and "const GHOST" in out and "const DEMO" not in out


def case_info_action_passes():
    """Rule 5b (unknown action tag) stays report-only."""
    d = repo(dialogue=CLEAN_DLG + "1\taction\tSomething odd happens\n")
    rc, _ = run(d)
    return rc == 0 and "5-action" in static_rows(d)


def case_error_fails():
    """Rule 4 (direct write of the complete value) is an ERROR and fails the run."""
    code = kt(extra="    fun f() { setQuestState(Demo.DEMO, 10) }\n")
    rc, out = run(repo(code=code, dialogue=CLEAN_DLG))
    return rc == 1 and "4-end-state" in out


def case_clean_passes():
    rc, out = run(repo(dialogue=CLEAN_DLG))
    return rc == 0 and "questcheck-static: 0 errors" in out and "quests=1" in out


# --- coverage: every QuestDef form is checked ---------------------------------------------

def case_typed_form_checked():
    rc, out = run(repo(code=kt(typed=True), dialogue=PLACEHOLDER_DLG))
    return rc == 1 and "7-placeholder" in out


def case_spec_form_checked():
    d = repo(code=SPEC_KT, dialogue=PLACEHOLDER_DLG,
             files={"content/quests/specs/demo_spec.toml": '[quest]\nname = "Spec Quest"\ncomplete = 4\n'})
    rc, out = run(d)
    return rc == 1 and "7-placeholder" in out and "Spec Quest" in static_rows(d)


def case_unread_questdef_fails():
    """A QuestDef( call no declaration form accounts for fails closed instead of skipping a quest."""
    code = "package x\nobject Odd {\n    fun make() = listOf(QuestDef(name = \"Odd\", complete = 1))\n}\n"
    rc, out = run(repo(code=code, dialogue=PLACEHOLDER_DLG))
    return rc == 1 and "cannot read" in out


def case_helper_forms():
    defs, unread = questdefs.quest_defs(kt(typed=True) + "\n" + kt(const="OTHER"), "/nonexistent")
    spec_dir = tempfile.mkdtemp(prefix="qc-spec-")
    TMP.append(spec_dir)
    open(os.path.join(spec_dir, "demo_spec.toml"), "w").write('[quest]\nname = "Spec Quest"\ncomplete = 4\n')
    sdefs, sunread = questdefs.quest_defs(SPEC_KT, spec_dir)
    framework = "public class QuestDef(\n    public val name: String,\n)\n"
    return ([x["const"] for x in defs] == ["DEMO", "OTHER"] and defs[0]["name"] == "Demo Quest"
            and defs[0]["complete"] == "10" and not unread
            and sdefs[0]["name"] == "Spec Quest" and sdefs[0]["complete"] == 4 and not sunread
            and questdefs.quest_defs(framework, spec_dir) == ([], []))


def case_real_repo_coverage():
    """Anti-drift: quest_check reads every QuestDef in the real repo with none unread."""
    root = os.path.abspath(os.path.join(HERE, "..", ".."))
    src = os.path.join(root, "content", "quests", "src", "main", "kotlin")
    n, unread = 0, []
    for dp, _, fs in os.walk(src):
        for f in fs:
            if f.endswith(".kt"):
                defs, un = questdefs.quest_defs(open(os.path.join(dp, f), encoding="utf-8").read(),
                                                os.path.join(root, "content", "quests", "specs"))
                n += len(defs)
                unread += [(f, u) for u in un]
    return n >= 155 and not unread, f"quests={n} unread={unread[:3]}"


def case_quest_dod_names():
    """quest_dod's journal column uses the same discovery: typed, spec-loaded and a listRow after a
    nested call (the old regex stopped at the first inner `)` and missed it)."""
    d = repo(code=kt(typed=True), files={
        f"content/quests/src/main/kotlin/{PKG}/spec/Spec.kt": SPEC_KT,
        "content/quests/specs/demo_spec.toml": '[quest]\nname = "Spec Quest"\ncomplete = 4\n',
        f"content/quests/src/main/kotlin/{PKG}/rowed/Rowed.kt":
            "object R {\n    val ROWED =\n        QuestDef(\n            name = \"Rowed\",\n            varbit = { f(\n"
            "            ) },\n            listRow = \"quest_custom\",\n        )\n}\n",
        f"content/quests/src/main/resources/{PKG}/framework/journals/quest_custom.journal": "x\n",
        f"content/quests/src/main/resources/{PKG}/framework/journals/quest_specquest.journal": "x\n"})
    code = ("import sys; sys.path.insert(0, sys.argv[1]); import quest_dod as q; import os; r = sys.argv[2]; "
            "q.QUESTS_SRC = os.path.join(r, 'content/quests/src/main/kotlin/org/rsmod/content/quests'); "
            "q.JOURNALS = os.path.join(r, 'content/quests/src/main/resources/org/rsmod/content/quests/framework/journals'); "
            "q.SPECS = os.path.join(r, 'content/quests/specs'); n, h = q.quest_names(); "
            "print(sorted(n.items()), sorted(h.items()))")
    r = subprocess.run([PY, "-I", "-c", code, os.path.join(HERE, "..", "ci"), d], capture_output=True, text=True)
    want = ("[('DEMO', 'Demo Quest'), ('ROWED', 'Rowed'), ('SPECQ', 'Spec Quest')] "
            "[('Demo Quest', False), ('Rowed', True), ('Spec Quest', True)]")
    return r.stdout.strip() == want, (r.stdout + r.stderr)[-300:]


def case_quest_dod_ratchet_picked():
    """A run of picked tests: a done quest whose whole playthrough wasn't picked did not regress; one that failed, or
    that lost another check, did."""
    d = tempfile.mkdtemp(prefix="quest-dod-ratchet-")
    TMP.append(d)
    with open(os.path.join(d, "done.txt"), "w", encoding="utf-8") as f:
        f.write("# done\nNotPicked\nFailed\nLostACheck\nStillDone\n")

    def row(quest, done, full_runner):
        return [quest, "", "yes", "yes", "0", "0", done, "", full_runner]

    rows = [row("NotPicked", "no", "not-run"), row("Failed", "no", "no"), row("LostACheck", "no", "yes"), row("StillDone", "yes", "yes")]
    code = ("import sys; sys.path.insert(0, sys.argv[1]); import quest_dod as q; import json, os; d = sys.argv[2]; "
            "q.INTEG = d; q.RATCHET = os.path.join(d, 'done.txt'); rows = json.loads(sys.argv[3]); "
            "print('ALL', q.ratchet(rows, None)); print('PICKED', q.ratchet([rows[0], rows[3]], None))")
    r = subprocess.run([sys.executable, "-c", code, os.path.join(HERE, "..", "ci"), d, json.dumps(rows)],
                       capture_output=True, text=True, encoding="utf-8")
    out = r.stdout
    return ("2 done quest(s) regressed" in out and "  Failed: " in out and "  LostACheck: " in out and "NotPicked" not in out
            and "ALL 1" in out and "PICKED 0" in out), out + r.stderr


def sic(d, reasons):
    rp = os.path.join(d, "reasons.txt")
    open(rp, "w", encoding="utf-8").write(reasons)
    r = subprocess.run([PY, "-I", os.path.join(HERE, "sic_residue.py"), "--root", d], capture_output=True,
                       text=True, env={**os.environ, "SIC_REASONS": rp})
    return r.returncode, r.stdout + r.stderr


def case_sic_glued_reason_fails():
    d = repo(dialogue="0\tsection\tStart\n1\tline\tWizard\tHello thereNo full stop\n")
    rc, out = sic(d, "No full stop\n")
    return rc == 1 and "hits=1" in out and "reasons=1" in out


def case_sic_note_fails_clean_passes():
    rc, out = sic(repo(dialogue="0\tsection\tStart\n1\tline\tWizard\tIt is [sic] fine.\n"), "Unrelated reason\n")
    rc2, out2 = sic(repo(dialogue=CLEAN_DLG), "Unrelated reason\n")
    return rc == 1 and "hits=1" in out and rc2 == 0 and "hits=0" in out2


def case_sic_no_files_fails():
    """r1 #4: a wrong root or moved layout (no .dialogue found) is red, not 'hits=0'."""
    d = tempfile.mkdtemp(prefix="qc-empty-")
    TMP.append(d)
    rc, out = sic(d, "Some reason here\n")
    return rc == 1 and "files=0" in out


def case_sic_no_reasons_fails():
    rc, out = sic(repo(dialogue=CLEAN_DLG), "# only a comment\n")
    return rc == 1 and "reasons=0" in out


def case_sic_snapshot_present():
    from sic_residue import load_reasons
    return len(load_reasons()) >= 50, f"snapshot reasons={len(load_reasons())}"


WORLD_TOML = "content/areas/misc/world-spawns/src/main/resources/org/rsmod/content/areas/misc/worldspawns/objs.toml"
QUEST_TOML = f"content/quests/src/main/resources/{PKG}/objs.toml"


def gs(d, *flags):
    r = subprocess.run([PY, "-I", os.path.join(HERE, "ground_spawn_quest_items.py"), *flags, d],
                       capture_output=True, text=True, env={k: v for k, v in os.environ.items() if k != "RSMOD_DATA"})
    return r.returncode, r.stdout + r.stderr


def case_ground_dupe_fails():
    spawn = "[[spawn]]\nobj = 'demo_key'\ncoords = '0_50_50_10_10'\n"
    d = repo(files={WORLD_TOML: spawn, QUEST_TOML: spawn.replace("10_10", "11_10")})
    rc, out = gs(d, "--no-cache")
    return rc == 1 and "quest-dupe\tdemo_key" in out


def case_ground_far_passes():
    d = repo(files={WORLD_TOML: "[[spawn]]\nobj = 'demo_key'\ncoords = '0_50_50_10_10'\n",
                    QUEST_TOML: "[[spawn]]\nobj = 'demo_key'\ncoords = '0_50_50_20_10'\n"})
    rc, out = gs(d, "--no-cache")
    return rc == 0 and "0 hits" in out and "rules=quest-dupe" in out


def case_ground_no_cache_fails():
    """Without the cache the quest-item / loc-twin rules cannot run: a red, not a warning."""
    d = repo(files={WORLD_TOML: "[[spawn]]\nobj = 'demo_key'\ncoords = '0_50_50_10_10'\n"})
    rc, out = gs(d)
    return rc == 1 and "CACHE-MISSING" in out


def case_ground_bridges_parse():
    """Speed rewrite (2026-12-12) of CacheData.bridges: a level-1 settings opcode with bit 2 marks a
    bridge tile; u16 / u8 operands are skipped; truncated terrain keeps what was parsed, no raise."""
    import ground_spawn_quest_items as gs

    def tile(*ops):
        return b"".join(op.to_bytes(2, "big") for op in ops)
    tiles = []
    for lv in range(4):
        for x in range(64):
            for z in range(64):
                if lv == 0 and (x, z) == (0, 0):
                    tiles.append(tile(10) + b"\x00\x07" + tile(1) + b"\x05")  # u16 skip, then op 1 + u8 ends
                elif lv == 1 and (x, z) == (3, 5):
                    tiles.append(tile(51, 0))  # (51-49)&2 -> bridge
                elif lv == 1 and (x, z) == (4, 4):
                    tiles.append(tile(50, 0))  # (50-49)&2 == 0 -> not a bridge
                elif lv == 2 and (x, z) == (6, 6):
                    tiles.append(tile(51, 0))  # bridge bit on level 2 does not count
                else:
                    tiles.append(tile(0))
    full = b"".join(tiles)
    cut = full[:len(b"".join(tiles[:4096 + 64 * 3 + 6]))]  # stops inside level 1, after (3,5)
    return (gs.CacheData.bridges(None, full) == {(3, 5)}
            and gs.CacheData.bridges(None, cut) == {(3, 5)}
            and gs.CacheData.bridges(None, b"\x00") == set())


def case_strip_code_blanks():
    """transient_state.strip_code (shared with silent_progress_npcs; sped up 2026-12-12): comments and
    string/char literals become spaces, newlines and length are kept, code (incl. a lone /) stays."""
    from transient_state import strip_code as sc
    src = ('val a = b / c // note {\n'
           '/* block { \n } */ fun x() {\n'
           'val s = "brace { \\" here" + \'{\' + """multi\n{ line"""\n'
           'val t = "unterminated\n}\n')
    # The pre-speed-up output (an unterminated string also blanks its newline: existing behaviour, kept).
    want = ('val a = b / c          \n           \n      fun x() {\nval s =                   +     +         \n'
            '         \nval t =               }\n')
    return sc(src) == want and len(sc(src)) == len(src) and sc("") == "" and sc("/") == "/"


def case_transcript_names():
    """transcript_diff names each package from questdefs: plain, typed and spec-loaded QuestDefs
    (the old regex named only the plain form); an unreadable one leaves the package unnamed."""
    code = (
        "import sys, os, types, tempfile; sys.path.insert(0, sys.argv[1]); import transcript_diff as td; "
        "qc = td.load_quest_check(sys.argv[2]); d = tempfile.mkdtemp(); "
        "open(os.path.join(d, 'demo_spec.toml'), 'w').write('[quest]\\nname = \"Spec Quest\"\\ncomplete = 3\\n'); "
        "qc.SPECS = d; K = lambda t: types.SimpleNamespace(text=t); "
        "files = {'plain': [K('val PLAIN = QuestDef(name = \"Plain Quest\", complete = 2)')], "
        "'typed': [K('// none here'), K('val TYPED: QuestDef =\\n    QuestDef(name = \"Typed Quest\", complete = 4)')], "
        "'spec': [K('const val SPEC = \"demo_spec\"\\nval S: QuestDef = QuestSpecs.load(SPEC).let { spec -> "
        "QuestDef(name = spec.name, complete = spec.complete) }')], "
        "'bad': [K('val BAD = QuestDef(name = someVar, complete = 1)')]}; "
        "print(sorted(td.package_quest_names(files, qc).items()))")
    r = subprocess.run([PY, "-I", "-c", code, HERE, os.path.dirname(os.path.dirname(HERE))],
                       capture_output=True, text=True)
    want = "[('plain', 'Plain Quest'), ('spec', 'Spec Quest'), ('typed', 'Typed Quest')]"
    return r.stdout.strip() == want, f"got={r.stdout.strip()} err={r.stderr[-300:]}"


def case_handin_inline_names():
    """handin_use_on and inline_rewards name quests via questdefs (plain, typed, QuestSpecs-loaded); a
    file questdefs cannot read keeps the old regex naming (so nothing they used to name changes)."""
    code = (
        "import sys, os, tempfile, importlib.util; here, d = sys.argv[1], tempfile.mkdtemp(); "
        "os.makedirs(os.path.join(d, 'content', 'quests', 'specs')); "
        "open(os.path.join(d, 'content', 'quests', 'specs', 'demo_spec.toml'), 'w')"
        ".write('[quest]\\nname = \"Spec Quest\"\\ncomplete = 3\\n'); out = []\n"
        "for s in ('handin_use_on', 'inline_rewards'):\n"
        "    spec = importlib.util.spec_from_file_location(s, os.path.join(here, s + '.py'))\n"
        "    m = importlib.util.module_from_spec(spec); sys.argv = [s, d]; spec.loader.exec_module(m)\n"
        "    out.append(m.quest_names('val PLAIN = QuestDef(name = \"Plain Quest\", complete = 2)\\n'\n"
        "        'val TYPED: QuestDef =\\n    QuestDef(name = \"Typed Quest\", complete = 4)\\n'\n"
        "        'const val SPEC = \"demo_spec\"\\nval S: QuestDef = QuestSpecs.load(SPEC).let { spec -> '\n"
        "        'QuestDef(name = spec.name, complete = spec.complete) }\\n'))\n"
        "    out.append(m.quest_names('val BAD = QuestDef(name = someVar, complete = 1)\\n'))\n"
        "print(out)")
    r = subprocess.run([PY, "-I", "-c", code, HERE], capture_output=True, text=True)
    good = {"PLAIN": "Plain Quest", "TYPED": "Typed Quest", "S": "Spec Quest"}
    # Unreadable: each keeps its own old reading (handin: the raw name= argument; inline: the const).
    want = repr([good, {"BAD": "someVar"}, good, {"BAD": "BAD"}])
    return r.stdout.strip() == want, f"got={r.stdout.strip()} err={r.stderr[-300:]}"


QH_IDS_JAVA = """public class Demo {
    protected void setupSteps() {
        var shops = new int[]{NpcID.SHOP_ONE, NpcID.SHOP_TWO};
        int[] PAIR = new int[]{NpcID.FROG_A, NpcID.FROG_B};
        fish = new NpcStep(this, NpcID._0_39_54_SPOT, new WorldPoint(1, 2, 0), "Fish.");
        dog = new NpcStep(this, 16504, new WorldPoint(3, 4, 0), "Dog.");
        shop = new NpcStep(this, shops, new WorldPoint(5, 6, 0), "Shop.");
        monks = new NpcStep(this, new int[]{16155, 16125}, new WorldPoint(7, 8, 0), "Monks.");
        frogs = new NpcStep(this, PAIR, new WorldPoint(9, 10, 0), "Frogs.");
        ivan = new NpcStep(this, 1 /* TODO */, new WorldPoint(11, 12, 0), "");
        rock = new ObjectStep(this, 999, new WorldPoint(13, 14, 0), "Rock.");
        named = new NpcStep(this, NpcID.COOK, new WorldPoint(15, 16, 0), "Cook.");
    }
    public Map<Integer, QuestStep> loadSteps() {
        steps.put(1, fish);
        steps.put(2, dog);
        steps.put(3, shop);
        steps.put(4, monks);
        steps.put(5, frogs);
        steps.put(6, ivan);
        steps.put(7, rock);
        steps.put(8, named);
        return steps;
    }
}
"""


def case_qh_step_ids_kept():
    """qh_semantic (qh_steps.tsv --regen): a Quest Helper step keeps the id it names, in every form QH
    writes it: an `NpcID._0_..` escaped gameval, a raw int, an int[] literal, a local/field int[] var, an
    ObjectStep int; a `1 /* TODO */` placeholder keeps none and is reported as lost (never npc 1)."""
    import qh_semantic as qs
    d = tempfile.mkdtemp(prefix="qh-ids-")
    TMP.append(d)
    with open(os.path.join(d, "Demo.java"), "w", encoding="utf-8") as f:
        f.write(QH_IDS_JAVA)
    old = getattr(qs.QHHelper, "SYMS", None)
    qs.QHHelper.SYMS = {"npc": {"16504": "dogq_dog_stray", "16155": "monk", "16125": "vyre", "1": "molanisk"},
                        "loc": {"999": "some_rock"}}
    try:
        qh = qs.QHHelper(d)
        got = {v: [lf["targets"] for lf in lfs] for v, lfs in qh.by_value().items()}
        lost = sorted(qh.lost_ids())
    finally:
        qs.QHHelper.SYMS = old
    want = {1: [["0_39_54_spot"]], 2: [["dogq_dog_stray"]], 3: [["shop_one", "shop_two"]],
            4: [["monk", "vyre"]], 5: [["frog_a", "frog_b"]], 6: [[]], 7: [["some_rock"]], 8: [["cook"]]}
    return got == want and lost == [("ivan", "QH_TODO")], f"got={got} lost={lost}"


WHOLE_STEP_KT = """package org.rsmod.content.quests.demo

class Demo {
    fun startup() {
        with(QuestTalk) {
            register(npcTypes, DemoNpcs.murphy, DEMO) { talkMurphy(it) }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DEMO)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(DEMO, value)
    }

    private suspend fun ProtectedAccess.talkMurphy(npc: Npc) {
        when (state) {
            ASKED -> {
                invDel(inv, DemoObjs.fishbowl)
                setState(GEARED)
            }
            GEARED -> {
                if (!player.worn.contains(DemoObjs.diving_helmet)) return
                setState(DIVED)
            }
        }
    }

    companion object {
        const val ASKED = %d
        const val GEARED = %d
        const val DIVED = %d
        val DEMO: QuestDef = QuestDef(name = "Demo", complete = 60)
    }
}

object DemoNpcs : NpcReferences() {
    val murphy = find("murphy")
}

object DemoObjs : ObjReferences() {
    val fishbowl = find("fishbowl_empty")
    val diving_helmet = find("diving_helmet")
}
"""
WHOLE_STEP_TSV = ("demo\t20\ttalkToMurphy\tNpcStep\tmurphy\t1,1,0\tTalk to Murphy.\tfishbowl_empty\n"
                  "demo\t30\ttalkToMurphyAgain\tNpcStep\tmurphy\t1,1,0\tTalk to Murphy again.\tfishbowl_empty\n"
                  "demo\t40\tgoDiving\tNpcStep\tmurphy\t1,1,0\tTalk to Murphy to dive.\tdiving_helmet\n"
                  "demo\t50\ttalkToNung\tNpcStep\tnung\t1,1,0\tTalk to Nung.\t\n")


def whole_step(asked, geared, dived, kt=None):
    """qh_whole_step.py --strict on a demo quest with these numbers -> (exit code, output)."""
    d = tempfile.mkdtemp(prefix="ws-fx-")
    TMP.append(d)
    q = os.path.join(d, "content/quests/src/main/kotlin", PKG, "demo")
    os.makedirs(q)
    with open(os.path.join(q, "Demo.kt"), "w", encoding="utf-8") as f:
        f.write((kt or WHOLE_STEP_KT) % (asked, geared, dived))
    steps = os.path.join(d, "steps.tsv")
    with open(steps, "w", encoding="utf-8") as f:
        f.write(WHOLE_STEP_TSV)
    r = subprocess.run([PY, "-I", os.path.join(HERE, "qh_whole_step.py"), "--steps", steps, "--strict"],
                       cwd=d, capture_output=True, text=True)
    return r.returncode, r.stdout + r.stderr[-300:]


def case_whole_step_early():
    """The dive needs the helmet at 40; ours does it at 30 (Pirate Pete, rsmod-backlog#1264): a finding."""
    code, out = whole_step(20, 30, 40)
    return code == 1 and "ITEM demo 30->40" in out and "findings=1 " in out, out


def case_whole_step_range_end():
    """`state <= X` ending one number late (Fight Arena 4: the brew is still handed over there): a finding."""
    kt = WHOLE_STEP_KT.replace("when (state) {\n            ASKED ->", "when {\n            state <= ASKED ->").replace(
        "            GEARED -> {", "            state == GEARED -> {")
    code, out = whole_step(40, 50, 60, kt)
    return code == 1 and "ITEM demo 40->50" in out and "we use fishbowl_empty" in out, out


def case_whole_step_right():
    """The same quest on Quest Helper's numbers: both writes compared, nothing found."""
    code, out = whole_step(30, 40, 50)
    return (code == 0 and "writes=2 compared=2 telling=2 findings=0 " in out
            and "Of the 2 progress writes this check can read, it could judge 2," in out), out


# Murphy's talk with another body: 20/30 take the fishbowl, 40 wants the helmet, 45 is a fight with him, 50 is Nung's.
WS_HELMET = "if (!carries(DemoObjs.diving_helmet)) return\n"
WS_BOWL = "invDel(inv, DemoObjs.fishbowl)\n"
WS_TSV = WHOLE_STEP_TSV + ("demo\t10\tbringRope\tNpcStep\tmurphy\t1,1,0\tBring Murphy a rope.\trope\n"
                           "demo\t45\tfightMurphy\tNpcStep\tmurphy\t1500,1500,0\tKill Murphy.\t\n"
                           "demo\t55\tmurphyAtSea\tNpcStep\tmurphy\t1500,1500,0\tTalk to Murphy at sea.\t\n"
                           "demo\t57\tmurphyAtHome\tNpcStep\tmurphy\t2500,2500,0\tTalk to Murphy at home.\t\n")
# name -> (findings wanted, as "FEATURE from->to"; the talk's body)
WS_BODIES = {
    "early return": (["ITEM 30->50"], "if (state != 30) return\n" + WS_HELMET + "setState(50)"),
    "early return block": (["ITEM 30->50"], "if (state != 30) {\nmes(\"no\")\nreturn\n}\n" + WS_HELMET + "setState(50)"),
    "until leaves its end out": (["ITEM 30->50"], "when (state) {\nin 30 until 40 -> {\n" + WS_HELMET + "setState(50)\n}\n}"),
    "a range with the right number in it": ([], "if (state in 20..40) {\n" + WS_HELMET + "setState(50)\n}"),
    ">= and <": (["ITEM 30->50"], "if (state >= 30 && state < 40) {\n" + WS_HELMET + "setState(50)\n}"),
    "|| reads both numbers": ([], "if (state == 40 || state == 30) {\n" + WS_HELMET + "setState(50)\n}"),
    "negated guard": ([], "if (!(state == 30)) {\n" + WS_HELMET + "setState(50)\n}"),
    "!in": ([], "when (state) {\n!in 20..30 -> {\n" + WS_HELMET + "setState(50)\n}\n}"),
    "else branch": ([], "if (state <= 30) {\nmes(\"x\")\n} else if (state < 45) {\n" + WS_HELMET + "setState(50)\n}"),
    "item in the arm's condition": (["ITEM 30->50"], "when {\nstate == 30 && carries(DemoObjs.diving_helmet) -> setState(50)\n}"),
    "inner guard in another number's arm": ([], "when (state) {\n40 -> {\n" + WS_HELMET + "feed()\nif (state == 30) setState(50)\n}\n}"),
    "one-line guard": (["ITEM 30->50"], WS_HELMET + "if (state == 30) setState(50)"),
    "helper function's item": (["ITEM 30->50"], "if (state == 30) {\nif (!geared()) return\nsetState(50)\n}\n}\n"
                               "private fun ProtectedAccess.geared(): Boolean {\nreturn carries(DemoObjs.diving_helmet)"),
    "caller's range narrowed": (["ITEM 30->50"], "if (state == 30) dive()\n}\nprivate fun ProtectedAccess.dive() {\n"
                                "if (state in 20..40) {\n" + WS_HELMET + "setState(50)\n}"),
    "handed out over several lines": ([], "if (state == 30) {\nhandOut(\nDemoObjs.diving_helmet,\n)\nsetState(50)\n}"),
    "a lost item replaced still counts": (["ITEM 30->50"], "if (state == 30) {\nif (lost) invAdd(inv, DemoObjs.diving_helmet)\n"
                                          + WS_HELMET + "setState(50)\n}"),
    "talk where the step is a fight": (["ACTION 45->50"], "if (state == 45) setState(50)"),
    "place of the next step": (["PLACE 55->58"], "if (state == 55) {\nif (npc.coords != HOME) return\nsetState(58)\n}"),
    "spawn tile is no place": ([], "if (state == 55) {\nspawns.spawn(player, HOME)\nsetState(58)\n}"),
    "kill callback": ([], "if (state == 30) {\nspawns.spawn(player, onKilled = { beaten() })\n}\n}\n"
                      "private fun ProtectedAccess.beaten() {\n" + WS_HELMET + "setState(50)"),
    "commented-out write": ([], "/*\nif (state == 30) {\n" + WS_HELMET + "setState(50)\n}\n*/"),
    "an item the branch itself hands out": ([], "if (state == 30) {\nval had = carries(DemoObjs.diving_helmet)\n"
                                            "invAdd(inv, DemoObjs.diving_helmet)\nsetState(50)\n}"),
    "plain else": (["ITEM 20->50"], "if (state >= 30) {\nmes(\"x\")\n} else {\nif (state < 20) return\n"
                   "invDel(inv, DemoObjs.rope)\nsetState(50)\n}"),
}


def ws_run(files, rows):
    """qh_whole_step.py --strict on these demo files -> (exit code, sorted "FEATURE from->to", output)."""
    d = tempfile.mkdtemp(prefix="ws-fx-")
    TMP.append(d)
    for name, kt in files.items():
        path = os.path.join(d, "content/quests/src/main/kotlin", PKG, "demo", name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(kt)
    steps = os.path.join(d, "steps.tsv")
    with open(steps, "w", encoding="utf-8") as f:
        f.write(rows)
    r = subprocess.run([PY, "-I", os.path.join(HERE, "qh_whole_step.py"), "--steps", steps, "--strict"],
                       cwd=d, capture_output=True, text=True)
    return r.returncode, sorted(" ".join(m) for m in re.findall(r"^  ([A-Z]+) demo\S* (\S+):", r.stdout, re.M)), \
        r.stdout + r.stderr[-300:]


def case_whole_step_guards():
    """One small quest per way of writing a guard or using an item; each names the findings it must give."""
    a, b = WHOLE_STEP_KT.index("        when (state) {"), WHOLE_STEP_KT.index("    companion object {")
    bad = []
    for name, (want, body) in WS_BODIES.items():
        kt = WHOLE_STEP_KT[:a] + body + "\n    }\n\n" + WHOLE_STEP_KT[b:].replace(
            "        const val ASKED", "        private val HOME = CoordGrid(2500, 2500, 0)\n        const val ASKED").replace(
            "    val fishbowl =", "    val rope = find(\"rope\")\n    val fishbowl =")
        code, got, out = ws_run({"Demo.kt": kt % (1, 2, 3)}, WS_TSV)
        if got != want or code != bool(want) or "QH-WHOLE-STEP quests=1 " not in out:
            bad.append(f"{name}: want {want} got {got} {out[-200:] if 'Traceback' in out else ''}")
    return not bad, "; ".join(bad)


WS_PART_KT = """class P%(p)s {
    fun startup() {
        with(QuestTalk) {
            register(npcTypes, N%(p)s.who, DEMO%(p)s, wants = { player.questState(DEMO%(p)s) in 10 until 60 }) { talk%(p)s(it) }
        }
    }
    private suspend fun ProtectedAccess.talk%(p)s(npc: Npc) {
        %(body)s
    }
    companion object {
        val DEMO%(p)s: QuestDef = QuestDef(name = "Demo%(p)s", varbit = { V%(p)s.v }, complete = 60)
    }
}
object N%(p)s : NpcReferences() {
    val who = find("%(npc)s")
}
object V%(p)s : VarBitReferences() {
    val v = find("var_%(p)s")
}
"""


def case_whole_step_parts():
    """Two quests in one dir, each on its own var: compared with their own helper's numbers and targets."""
    rows = ""
    for v in range(0, 70, 10):
        who = "murphy" if v in (10, 20, 30) else "cook"
        rows += (f"demo@var_a\t{v}\ta{v}\tNpcStep\t{who}\t\tTalk to {who}.\t\ndemo@var_b\t{v}\tb{v}\tNpcStep\tnungs\t\tTalk.\t\n"
                 f"demo\t{v}\tm{v}\tNpcStep\t{who},nungs\t\tTalk.\t\n")
    bad = []
    for name, want, body in (("right", [], "if (state == 20) setState(30)"),
                             ("another npc's number", ["TARGET 40->50"], "if (state == 40) setState(50)"),
                             ("no number of this part", ["GROUP 25->40"], "if (state == 25) setState(40)"),
                             ("the trigger's wants", [], "if (state >= 30) return\nsetState(30)")):
        files = {"a/Pa.kt": WS_PART_KT % {"p": "a", "npc": "murphy", "body": body},
                 "b/Pb.kt": WS_PART_KT % {"p": "b", "npc": "nungs", "body": "if (state == 10) setState(20)"}}
        code, got, out = ws_run(files, rows)
        told = int(re.search(r"it could judge (\d+),", out).group(1))
        if got != want or code != bool(want) or told < len(want):  # a finding is a write it judged
            bad.append(f"{name}: want {want} got {got} {out[-200:]}")
    _, _, out = ws_run(files, "".join(ln + "\n" for ln in rows.split("\n") if ln and "@" not in ln))
    if "rows): demo\n" not in out:
        bad.append(f"parts without own rows aren't named: {out[-200:]}")
    return not bad, "; ".join(bad)


def case_importer_exports():
    """Every name other tools take from quest_check must exist (a removed QUESTDEF crashed the Quest
    transcript diff step): transcript_diff's `qc.<name>` uses, plus every `from quest_check import ...`
    (one line or parenthesized) in any tools/**/*.py."""
    used = set(re.findall(r"\bqc\.([A-Za-z_]+)",
                          open(os.path.join(HERE, "transcript_diff.py"), encoding="utf-8").read()))
    froms = 0
    for dp, _, fns in os.walk(os.path.dirname(HERE)):
        for fn in fns:
            if not fn.endswith(".py"):
                continue
            text = open(os.path.join(dp, fn), encoding="utf-8", errors="replace").read()
            for m in re.finditer(r"^\s*from\s+quest_check\s+import\s+(\([^)]*\)|[^\n#]+)", text, re.M):
                froms += 1
                used |= {n.split(" as ")[0].strip() for n in m.group(1).strip("()").split(",") if n.strip()}
    used = sorted(used)
    if froms == 0:  # silent_progress_npcs.py imports dialogue_sections this way today
        return False, "no `from quest_check import` found: the scan is broken"
    code = ("import sys; sys.path.insert(0, sys.argv[1]); sys.argv = ['x']; import quest_check as qc; "
            "print([n for n in %r if not hasattr(qc, n)])" % (used,))
    r = subprocess.run([PY, "-I", "-c", code, HERE], capture_output=True, text=True)
    return bool(used) and r.stdout.strip() == "[]", f"used={used} missing={r.stdout.strip()} {r.stderr[-200:]}"


def case_anim_server_ticks_hold_frame():
    """npc_anim_skeletons.server_ticks reads delays unsigned like SeqType.tickDuration: 3993
    swan_queen_death ([5 x19, 34464]) is 4 ticks; an ordinary seq is unchanged; a delay of -31072
    (the same frame through a signed read) counts as 34464."""
    code = ("import sys; sys.path.insert(0, sys.argv[1]); import npc_anim_skeletons as n; "
            "print(n.server_ticks([5] * 19 + [34464]), n.server_ticks([4, 4, 4, 4]), "
            "n.server_ticks([3] * 10 + [40]), n.server_ticks([5] * 19 + [-31072]))")
    r = subprocess.run([PY, "-I", "-c", code, HERE], capture_output=True, text=True)
    return r.stdout.split() == ["4", "1", "2", "4"], f"{r.stdout.strip()} {r.stderr[-200:]}"


def case_anim_keyframe_range_ticks():
    """npc_anim_skeletons: a keyframe-only seq plays its keyframe range, end - start client cycles
    (20 ms) rounded up to ticks: 0..210 is 7, 0..60 is 2, 0..1 is 1; no range is 0; delays win over a
    range. seq_timing reads the range after a sounds block (opcode 14 before 15: its count is read
    before the skip) and keeps a frame seq's delays."""
    code = ("import sys; sys.path.insert(0, sys.argv[1]); import npc_anim_skeletons as n; "
            "kf = bytes([1, 0, 0, 13, 1, 2, 3, 4, 14, 0, 1, 0, 9, 19, 57, 100, 1, 15, 0, 15, 0, 0, 0, 150, 0]); "
            "fr = bytes([1, 0, 2, 0, 4, 0, 4, 0, 1, 0, 2, 0, 3, 0, 3, 3, 2, 9, 9, 0]); "
            "print(n.server_ticks([], (0, 210)), n.server_ticks([], (0, 60)), n.server_ticks([], (0, 1)), "
            "n.server_ticks([], None), n.server_ticks([], (5, 5)), n.server_ticks([4, 4, 4, 4], (0, 210)), "
            "n.seq_timing(kf), n.seq_timing(fr))")
    r = subprocess.run([PY, "-I", "-c", code, HERE], capture_output=True, text=True)
    want = "7 2 1 0 0 1 ([], (0, 150)) ([4, 4], None)"
    return r.stdout.strip() == want, f"{r.stdout.strip()} {r.stderr[-300:]}"


def case_anim_stale_death_ticks():
    """npc_anim_skeletons: a spec's death_ticks fails once its main npc's death seq has a length
    (config death_anim, else the human death); a 0-tick death keeps it; no death_ticks, no row."""
    code = ("import sys; sys.path.insert(0, sys.argv[1]); import npc_anim_skeletons as n; "
            "seqs = {1: ('keyframe', 9, 7), 2: ('keyframe', 9, 0), 3: ('frames', 0, 2)}; "
            "ids = {'human_death': 3}; names = {1: 'boss_death', 2: 'boss_death_maya', 3: 'human_death'}; "
            "spec = 'main = \"boss\"\\ndeath_ticks = 5\\n'; "
            "a = n.stale_death_ticks('b.toml', spec, 'boss', {'boss': (1, {'death_anim': 1})}, seqs, ids, names); "
            "b = n.stale_death_ticks('b.toml', spec, 'boss', {'boss': (1, {'death_anim': 2})}, seqs, ids, names); "
            "c = n.stale_death_ticks('b.toml', spec, 'boss', {}, seqs, ids, names); "
            "d = n.stale_death_ticks('b.toml', 'main = \"boss\"\\n', 'boss', {'boss': (1, {'death_anim': 1})}, seqs, ids, names); "
            "print(len(a), a[0][2] if a else '-', len(b), len(c), len(d), 'drop death_ticks = 5' in a[0][6])")
    r = subprocess.run([PY, "-I", "-c", code, HERE], capture_output=True, text=True)
    return r.stdout.split() == ["1", "ERROR", "0", "1", "0", "True"], f"{r.stdout.strip()} {r.stderr[-300:]}"


def case_silent_progress_negated_wants():
    """silent_progress_npcs reads `wants = { !player.isQuestComplete(Q) }`: a mid-quest state the
    registration wants is not a silent window (Doric's Quest was a false positive before)."""
    import glob
    import shutil
    d = tempfile.mkdtemp(prefix="sp-fx-")
    TMP.append(d)
    tools = os.path.join(d, "tools", "quest-check")
    os.makedirs(tools)
    for f in glob.glob(os.path.join(HERE, "*.py")):
        shutil.copy(f, tools)
    code = ("package org.rsmod.content.quests.demo\n\nclass Demo {\n    fun startup() {\n        with(QuestTalk) {\n"
            "            register(npcTypes, DemoNpcs.bob, DEMO, wants = { !player.isQuestComplete(DEMO) }) { talk(it) }\n"
            "        }\n    }\n\n    private suspend fun ProtectedAccess.talk(npc: Npc) {\n"
            "        when (player.questState(DEMO)) {\n            0 -> player.setQuestState(DEMO, 10)\n"
            "            10 -> startDialogue(npc) { chatNpc(happy, \"Hello there, adventurer.\") }\n"
            "            else -> startDialogue(npc) { chatNpc(happy, \"Thanks again.\") }\n        }\n    }\n\n"
            "    companion object {\n        val DEMO =\n            QuestDef(\n                name = \"Demo Quest\",\n"
            "                varp = { DemoVarps.demo },\n                complete = 100,\n            )\n    }\n}\n")
    kdir = os.path.join(d, "content", "quests", "src", "main", "kotlin", PKG, "demo")
    os.makedirs(kdir)
    open(os.path.join(kdir, "Demo.kt"), "w", encoding="utf-8", newline="\n").write(code)
    open(os.path.join(tools, "quest_owners.tsv"), "w", encoding="utf-8", newline="\n").write("Demo Quest\tworld\n")
    open(os.path.join(tools, "silent_progress_npcs_baseline.tsv"), "w", encoding="utf-8", newline="\n").write("# none\n")
    r = subprocess.run([PY, "-I", os.path.join(tools, "silent_progress_npcs.py"), "--table", d],
                       capture_output=True, text=True)
    out = r.stdout + r.stderr
    return "(0 progress," in out and "state 10:" not in out, out[-300:]


def silent_vendor_loop(vendors):
    """silent_progress_npcs on a quest that registers a loop over two barmaids, wanted at 10..19 of
    0..20 only, with `vendors` as shops.tsv's dialogue vendors."""
    import glob
    import shutil
    d = tempfile.mkdtemp(prefix="sp-fx-")
    TMP.append(d)
    tools = os.path.join(d, "tools", "quest-check")
    os.makedirs(tools)
    for f in glob.glob(os.path.join(HERE, "*.py")):
        shutil.copy(f, tools)
    code = ("package org.rsmod.content.quests.demo\n\nclass Demo {\n    fun startup() {\n        with(QuestTalk) {\n"
            "            for (maid in DemoNpcs.maids) {\n"
            "                register(npcTypes, maid, DEMO, wants = { player.questState(DEMO) in 10 until 20 }) { talk(it) }\n"
            "            }\n        }\n    }\n\n    private suspend fun ProtectedAccess.talk(npc: Npc) {\n"
            "        startDialogue(npc) { chatNpc(happy, \"Hello there, adventurer.\") }\n    }\n\n"
            "    companion object {\n        val DEMO =\n            QuestDef(\n                name = \"Demo Quest\",\n"
            "                varp = { DemoVarps.demo },\n                complete = 20,\n            )\n    }\n}\n\n"
            "internal object DemoNpcs : NpcReferences() {\n"
            "    val maids = listOf(find(\"maid_one\"), find(\"maid_two\"))\n}\n")
    kdir = os.path.join(d, "content", "quests", "src", "main", "kotlin", PKG, "demo")
    sdir = os.path.join(d, "content", "generic", "generic-shops", "src", "main", "resources", "org", "rsmod",
                        "content", "generic", "shops")
    for p in (kdir, sdir):
        os.makedirs(p)
    for p, t in ((os.path.join(kdir, "Demo.kt"), code), (os.path.join(sdir, "shops.tsv"), vendors),
                 (os.path.join(tools, "quest_owners.tsv"), "Demo Quest\tworld\n"),
                 (os.path.join(tools, "silent_progress_npcs_baseline.tsv"), "# none\n")):
        open(p, "w", encoding="utf-8", newline="\n").write(t)
    r = subprocess.run([PY, "-I", os.path.join(tools, "silent_progress_npcs.py"), "--table", d],
                       capture_output=True, text=True)
    return r.returncode, r.stdout + r.stderr


def case_silent_vendor_loop():
    """A dialogue vendor (shops.tsv op 1) has a default conversation, also when it is registered
    through a loop over a list; one npc of the list without it, or on another op, is still silent."""
    both = "vendor\tmaid_one\t1\tInn\nvendor\tmaid_two\t1\tInn\n"
    ok, out = silent_vendor_loop(both)
    one, out1 = silent_vendor_loop("vendor\tmaid_one\t1\tInn\n")
    op3, out3 = silent_vendor_loop(both.replace("maid_two\t1", "maid_two\t3"))
    return (ok == 0 and one == 1 and op3 == 1 and "/ maid at state 0,20" in out1 and "/ maid at state 0,20" in out3,
            f"{ok} {out[-200:]} | {one} {out1[-200:]} | {op3} {out3[-200:]}")


TRANSPORTS = "content/generic/generic-locs/src/main/resources/org/rsmod/content/generic/locs/transports/"
TRANSPORT_HEAD = "# loc_id\toption\tox\toz\tolevel\tdx\tdz\tdlevel\n"
AP_ROPE_KT = ("package x\nclass Rope {\n    val rope = find(\"demo_guide_rope\")\n"
              "    fun startup() {\n        onApLoc1(rope) { climb() }\n    }\n}\n")


def ap_shadow(plain="", gated=""):
    """transport_ap_shadow.py (cwd-relative) on a repo where Demo.kt ap-binds demo_guide_rope (loc
    40001) and the two transport files hold `plain` / `gated` rows."""
    d = repo(code=AP_ROPE_KT, files={".data/symbols/loc.sym": "40001\tdemo_guide_rope\n40002\tdemo_bridge\n",
                                     TRANSPORTS + "loc_transports.tsv": TRANSPORT_HEAD + plain,
                                     TRANSPORTS + "loc_transports_gated.tsv": TRANSPORT_HEAD + gated})
    r = subprocess.run([PY, "-I", os.path.join(HERE, "transport_ap_shadow.py")], cwd=d, capture_output=True, text=True)
    return r.returncode, r.stdout + r.stderr


def case_ap_shadow_clean_passes():
    rc, out = ap_shadow(plain="40002\tCross\t1\t1\t0\t2\t2\t0\n", gated="40002\tCross\t1\t1\t0\t2\t2\t0\n")
    return rc == 0 and not out.strip(), out[-300:]


def case_ap_shadow_gated_fails():
    rc, out = ap_shadow(gated="40001\tClimb\t1\t1\t0\t2\t2\t0\n")
    return rc == 1 and "demo_guide_rope (40001)" in out and "loc_transports_gated.tsv:2" in out, out[-300:]


def case_ap_shadow_plain_fails():
    rc, out = ap_shadow(plain="40001\tClimb\t1\t1\t0\t2\t2\t0\n")
    return rc == 1 and "loc_transports.tsv:2" in out, out[-300:]



def case_runtime_spawn_object():
    """Both quests have a `queen`; only A's stands in the world. B may spawn its own, A may not, whatever the file order."""
    res = []
    for first, second in (("a", "b"), ("b", "a")):
        for used, want in (("ARefs", 1), ("BRefs", 0)):
            d = tempfile.mkdtemp(prefix="rns-")
            TMP.append(d)
            q = os.path.join(d, "content/quests/src/main/kotlin")
            w = os.path.join(d, "content/areas/misc/world-spawns/src/main/resources")
            for p in (q, w, os.path.join(d, "tools/wiki-spawns")):
                os.makedirs(p)
            with open(os.path.join(q, first + "1.kt"), "w") as f:
                f.write('object ARefs {\n    val queen = find("world_queen")\n}\n')
            with open(os.path.join(q, second + "2.kt"), "w") as f:
                f.write('object BRefs {\n    val queen = find("own_queen")\n}\n')
            with open(os.path.join(q, "use.kt"), "w") as f:
                f.write(f"fun go() = Npc(npcTypes[{used}.queen], HERE)\n")
                # The KNOWN trolley belongs in every world, or its own row is the error.
                f.write('object KRefs {\n    val trolley = find("garden_trolley")\n}\nfun t() = Npc(npcTypes[KRefs.trolley], HERE)\n')
            with open(os.path.join(w, "s.toml"), "w") as f:
                f.write("[[spawn]]\nnpc = 'world_queen'\n\n[[spawn]]\nnpc = 'garden_trolley'\ncoords = '0_46_52_21_54'\n")
            open(os.path.join(d, "tools/wiki-spawns/runtime_spawned_npcs.txt"), "w").close()
            r = subprocess.run([PY, "-I", os.path.join(HERE, "runtime_npc_spawns.py")], cwd=d, capture_output=True, text=True)
            res.append(r.returncode == want)
    return all(res), res


def case_runtime_spawn_known():
    """(world copies, does the quest still spawn it) -> errors"""
    import runtime_npc_spawns as rns
    row = ("garden_trolley", "0_46_52_21_54")
    assert list(rns.KNOWN) == [row]
    other = ("garden_trolley", "0_50_50_1_1")
    res = []
    for copies, used, want in (([row], True, 0), ([row, other], True, 1), ([other], True, 1), ([row, row], True, 1), ([], True, 1), ([row], False, 1)):
        d = tempfile.mkdtemp(prefix="rns-")
        TMP.append(d)
        q = os.path.join(d, "content/quests/src/main/kotlin")
        w = os.path.join(d, "content/areas/misc/world-spawns/src/main/resources")
        for p in (q, w, os.path.join(d, "tools/wiki-spawns")):
            os.makedirs(p)
        with open(os.path.join(q, "a.kt"), "w") as f:
            f.write('object ARefs {\n    val trolley = find("garden_trolley")\n}\n' + ("fun go() = Npc(npcTypes[ARefs.trolley], HERE)\n" if used else ""))
        with open(os.path.join(w, "s.toml"), "w") as f:
            f.write("".join(f"[[spawn]]\nnpc = '{n}'\ncoords = '{c}'\n\n" for n, c in copies))
        open(os.path.join(d, "tools/wiki-spawns/runtime_spawned_npcs.txt"), "w").close()
        r = subprocess.run([PY, "-I", os.path.join(HERE, "runtime_npc_spawns.py")], cwd=d, capture_output=True, text=True)
        res.append(r.returncode == want)
    return all(res), res


CASES = [
    ("npc_anim_skeletons: server_ticks reads a hold frame unsigned (3993 = 4 ticks), other seqs unchanged", case_anim_server_ticks_hold_frame),
    ("npc_anim_skeletons: a keyframe-only seq plays its keyframe range (0..210 = 7 ticks), delays win", case_anim_keyframe_range_ticks),
    ("npc_anim_skeletons: a spec's death_ticks fails once the main's death seq has a length", case_anim_stale_death_ticks),
    ("silent_progress_npcs: a negated wants (!isQuestComplete) is read, state 10 is not a silent window", case_silent_progress_negated_wants),
    ("silent_progress_npcs: a looped npc list is silent unless every npc is a dialogue vendor", case_silent_vendor_loop),
    ("transport_ap_shadow: pass: the ap-bound loc has no transport row", case_ap_shadow_clean_passes),
    ("transport_ap_shadow: fail: a loc_transports_gated.tsv row shadows an onApLoc", case_ap_shadow_gated_fails),
    ("transport_ap_shadow: fail: a loc_transports.tsv row shadows an onApLoc", case_ap_shadow_plain_fails),
    ("ground spawn: bridge tiles parsed from terrain (level 1 bit 2, truncation safe)", case_ground_bridges_parse),
    ("strip_code: comments and literals blanked, length and code kept", case_strip_code_blanks),
    ("fail: rule 6 'Dialogue N' mixed with real options", case_variant_fails),
    ("fail: rule 7 placeholder shown literally", case_placeholder_fails),
    ("pass: rule 6/7 findings in the reasoned suppress list", case_suppressed_passes),
    ("pass: grandfathered baseline row; fail: a new token beside it", case_baseline_passes_new_fails),
    ("fail: a stale baseline row (the list only shrinks)", case_stale_baseline_fails),
    ("pass: a placeholder the quest code substitutes", case_substituted_placeholder_passes),
    ("pass: a group made only of 'Dialogue N' variants", case_all_variant_group_passes),
    ("pass: rule 5b unknown action stays INFO", case_info_action_passes),
    ("fail: an ERROR (rule 4 end-state write)", case_error_fails),
    ("pass: a clean quest", case_clean_passes),
    ("fail: typed `val X: QuestDef =` quests are checked", case_typed_form_checked),
    ("fail: spec-loaded quests are checked, named from the spec", case_spec_form_checked),
    ("fail: an unreadable QuestDef( call fails closed", case_unread_questdef_fails),
    ("fail: a baseline row of another quest does not cover this one", case_baseline_is_per_quest),
    ("fail: spaced `QuestDef (` and qualified calls are read, never skipped", case_spaced_and_qualified_calls),
    ("fail: a non-literal quest name fails closed", case_non_literal_name_fails),
    ("dialogue-only: rules 6/7 run under the package name and listed owner", case_dialogue_only_rules),
    ("dialogue-only: nested-only .dialogue found and checked; nested Kotlin counts as hooks", case_dialogue_only_nested),
    ("dialogue-only: the list is exact (unlisted, has QuestDef, missing package all fail)", case_dialogue_only_list_exact),
    ("fail: a QuestList.kt quest with no readable declaration", case_questlist_cross_check),
    ("fail: sic_residue finds no .dialogue files", case_sic_no_files_fails),
    ("importers: every quest_check name other tools use (qc.<name>, from-imports) still exists", case_importer_exports),
    ("transcript_diff: plain, typed and spec QuestDefs named; unreadable left unnamed", case_transcript_names),
    ("handin/inline: plain, typed and spec QuestDefs named; unreadable keeps the old naming", case_handin_inline_names),
    ("questdefs: plain, typed, spec forms; class declaration ignored", case_helper_forms),
    ("anti-drift: every real QuestDef is read (>= 155, none unread)", case_real_repo_coverage),
    ("quest_dod: typed, spec and nested-listRow quests named, journals found", case_quest_dod_names),
    ("quest_dod: in a run of picked tests only a quest that failed or lost a check regressed", case_quest_dod_ratchet_picked),
    ("fail: sic_residue glued {{sic}} reason", case_sic_glued_reason_fails),
    ("fail: sic_residue [sic] note; pass: clean text", case_sic_note_fails_clean_passes),
    ("fail: sic_residue with no reasons snapshot", case_sic_no_reasons_fails),
    ("sic_residue: committed reasons snapshot is present", case_sic_snapshot_present),
    ("fail: ground spawn duplicated by a quest spawn within 2 tiles", case_ground_dupe_fails),
    ("pass: ground spawn 10 tiles from the quest spawn", case_ground_far_passes),
    ("fail: ground spawn check without a cache", case_ground_no_cache_fails),
    ("runtime_npc_spawns: a field name shared by two quests is read from the object used", case_runtime_spawn_object),
    ("runtime_npc_spawns: a KNOWN row excuses its one copy only, and is red once it excuses nothing", case_runtime_spawn_known),
    ("qh_steps: every QH step id form is kept; a TODO placeholder is reported lost", case_qh_step_ids_kept),
    ("qh_whole_step: an item used one number early is found", case_whole_step_early),
    ("qh_whole_step: a `<=` guard that ends one number late is found", case_whole_step_range_end),
    ("qh_whole_step: the same quest on the right numbers is quiet", case_whole_step_right),
    ("qh_whole_step: each way to write a guard or use an item is read right", case_whole_step_guards),
    ("qh_whole_step: several quests in one dir are compared each with its own helper", case_whole_step_parts),
]


def main():
    ok = 0
    try:
        for name, fn in CASES:
            try:
                res = fn()
                detail = ""
                if isinstance(res, tuple):
                    res, detail = res
            except Exception as ex:  # a crash is a failed case, never a pass
                res, detail = False, f"{type(ex).__name__}: {ex}"
            ok += bool(res)
            print(f"{'ok  ' if res else 'FAIL'} {name}" + (f"  [{str(detail)[:200]}]" if detail and not res else ""))
    finally:
        for d in TMP:
            shutil.rmtree(d, ignore_errors=True)
    print(f"QUEST-CHECK-FIXTURES cases={len(CASES)} ok={ok}")
    return 0 if ok == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
