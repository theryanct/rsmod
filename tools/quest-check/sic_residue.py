"""Find (and with --fix strip) Wiki editorial residue in quest .dialogue text.

Residue: a {{sic|reason}} reason glued onto the line ("HelloNo period"), or bracketed notes
"[sic]" / "(sic)" / "{{sic...}}". The reasons are the committed snapshot sic_reasons.txt (one per line),
taken from every {{sic|...}} in the Wiki transcripts; refresh it with --refresh <transcript dir>.

Usage: python3 -I tools/quest-check/sic_residue.py [--root DIR] [--fix] [--refresh TRANSCRIPT_DIR]
Exit 1 when there are hits (without --fix), or when the reasons snapshot is missing or empty.
Summary line: SIC-RESIDUE reasons=N files=F hits=H
"""
import glob
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REASONS = os.path.join(HERE, "sic_reasons.txt")
MIN_LEN = 6  # shorter reasons ("sic", "s") would match inside ordinary words


def refresh(transcripts):
    reasons = set()
    files = glob.glob(os.path.join(transcripts, "Transcript_*"))
    if not files:
        sys.exit(f"SIC-RESIDUE no Transcript_* files in {transcripts}")
    for f in files:
        for m in re.finditer(r"\{\{sic\|([^}]+)\}\}", open(f, encoding="utf-8", errors="replace").read()):
            r = m.group(1).strip()
            if len(r) >= MIN_LEN and "\n" not in r:
                reasons.add(r)
    with open(REASONS, "w", encoding="utf-8", newline="\n") as out:
        out.write("# {{sic|reason}} reasons from the Wiki quest transcripts (sic_residue.py --refresh)\n")
        out.write("".join(r + "\n" for r in sorted(reasons)))
    print(f"SIC-RESIDUE refreshed reasons={len(reasons)} from {len(files)} transcripts")


def load_reasons(path=None):
    path = path or REASONS
    if not os.path.exists(path):
        return []
    return [l.rstrip("\n") for l in open(path, encoding="utf-8")
            if l.strip() and not l.startswith("#") and len(l.strip()) >= MIN_LEN]


def main(argv):
    root = os.path.abspath(os.path.join(HERE, "..", ".."))
    if "--root" in argv:
        root = os.path.abspath(argv[argv.index("--root") + 1])
    if "--refresh" in argv:
        refresh(argv[argv.index("--refresh") + 1])
        return 0
    fix = "--fix" in argv
    reasons = load_reasons(os.environ.get("SIC_REASONS"))
    if not reasons:
        print("SIC-RESIDUE FAIL no reasons in the snapshot (tools/quest-check/sic_reasons.txt): "
              "run --refresh <transcript dir>")
        print("SIC-RESIDUE reasons=0 files=0 hits=0")
        return 1
    pats = [re.compile(r"(?<=\S)" + re.escape(r)) for r in sorted(reasons, key=len, reverse=True)]
    note = re.compile(r"\s*(\[sic\]|\(sic\)|\{\{sic[^}]*\}\})", re.I)
    hits = 0
    files = sorted(glob.glob(os.path.join(root, "content", "**", "src", "main", "resources", "**", "*.dialogue"),
                             recursive=True))
    for f in files:
        lines = open(f, encoding="utf-8").read().split("\n")
        changed = False
        for i, line in enumerate(lines):
            parts = line.split("\t")
            if len(parts) < 4:
                continue
            text = parts[-1]
            new = note.sub("", text)
            for p in pats:
                new = p.sub("", new)  # glued on (no space before): the converter appended the reason
            if new != text:
                hits += 1
                print(f"{os.path.relpath(f, root)}:{i + 1}: {text!r} -> {new!r}")
                parts[-1] = new
                lines[i] = "\t".join(parts)
                changed = True
        if changed and fix:
            open(f, "w", encoding="utf-8", newline="\n").write("\n".join(lines))
    if not files:
        print(f"SIC-RESIDUE FAIL no .dialogue files under {root} (wrong --root, or the layout moved)")
    print(f"SIC-RESIDUE reasons={len(reasons)} files={len(files)} hits={hits}")
    return 1 if (hits and not fix) or not files else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
