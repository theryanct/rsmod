"""Regression check: cooking_to_tsv.py keeps the rows the Wiki bucket can't give (rsmod-backlog#458).

cooking.tsv is generated ("do not edit"), but chompy, the Tai Bwo Wannai spiders and oomlie were
hand-added to it, so a regeneration deleted them. They now live in the generator's MANUAL_KEEP,
which is appended after the junk-symbol filter (that filter drops spit_ and oomlie rows).

Checks: MANUAL_KEEP exists and is appended after `rows = kept`; each row has its kind's column
count (heat 16, combine 8); every obj name in it is in .data/symbols/obj.sym; no row repeats.
Run: python tools/skills/test_cooking_manual_rows.py (repo root).
"""
import ast
import os
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
GEN = os.path.join(ROOT, "tools", "skills", "cooking_to_tsv.py")
SYM = os.path.join(ROOT, ".data", "symbols", "obj.sym")
COLUMNS = {"heat": 16, "combine": 8}

src = open(GEN, encoding="utf-8").read()
problems = []

manual = None
manual_line = extend_line = kept_line = None
for node in ast.parse(src).body:
    if isinstance(node, ast.Assign):
        names = [t.id for t in node.targets if isinstance(t, ast.Name)]
        if "MANUAL_KEEP" in names:
            manual, manual_line = ast.literal_eval(node.value), node.lineno
        if "rows" in names and isinstance(node.value, ast.Name) and node.value.id == "kept":
            kept_line = node.lineno
    if isinstance(node, ast.Expr) and isinstance(node.value, ast.Call):
        call = node.value
        if isinstance(call.func, ast.Attribute) and call.func.attr == "extend" and "MANUAL_KEEP" in ast.dump(call):
            extend_line = node.lineno

if manual is None:
    problems.append("no MANUAL_KEEP list")
    manual = []
if kept_line is None or extend_line is None or manual_line is None or not kept_line < manual_line < extend_line:
    problems.append(f"MANUAL_KEEP must be appended after `rows = kept` (kept={kept_line} list={manual_line} extend={extend_line})")

syms = set()
for line in open(SYM, encoding="utf-8"):
    parts = line.rstrip("\n").split("\t")
    if len(parts) >= 2:
        syms.add(parts[1])

seen = set()
for row in manual:
    kind = row[0]
    if COLUMNS.get(kind) != len(row):
        problems.append(f"{kind} row has {len(row)} columns, want {COLUMNS.get(kind)}: {row}")
    for value in row[1:]:
        if isinstance(value, str) and value != "-" and value not in syms:
            problems.append(f"unknown obj {value!r} in {row}")
    key = tuple(row)
    if key in seen:
        problems.append(f"repeated row {row}")
    seen.add(key)

# The two hand-corrected rows the generator makes itself (review of 77bcf8fac): nettle-water keeps
# its bowl (no free bowl back), and nettle tea burns to an empty bowl (Cooking.kt reads it).
consts = {}
for node in ast.parse(src).body:
    if isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name):
        if node.targets[0].id in ("KEEPS_CONTAINER", "BURNT_AS"):
            consts[node.targets[0].id] = ast.literal_eval(node.value)
if "Nettle-water" not in consts.get("KEEPS_CONTAINER", set()):
    problems.append("KEEPS_CONTAINER lacks Nettle-water (a free bowl back)")
if consts.get("BURNT_AS", {}).get("Nettle tea") != "Bowl":
    problems.append("BURNT_AS must burn Nettle tea to Bowl")
if "if names[0] in BURNT_AS:" not in src:
    problems.append("the heat loop doesn't read BURNT_AS")

print(f"cooking manual rows: {'ok' if not problems else 'FAIL'} rows={len(manual)}")
for p in problems:
    print("  " + p)
sys.exit(0 if not problems else 1)
