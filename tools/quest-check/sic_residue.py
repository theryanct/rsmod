"""Find (and with --fix strip) Wiki editorial residue in .dialogue text.

Residue: a {{sic|reason}} reason glued onto the line ("HelloNo period"), or bracketed notes
"[sic]" / "(sic)". Reasons come from every {{sic|...}} in ~/code/wiki-cache transcripts.
"""
import glob, os, re, sys

fix = '--fix' in sys.argv
reasons = set()
for f in glob.glob(os.path.expanduser('~/code/wiki-cache/Transcript_*')):
    for m in re.finditer(r'\{\{sic\|([^}]+)\}\}', open(f, encoding='utf-8', errors='replace').read()):
        r = m.group(1).strip()
        if len(r) >= 4:
            reasons.add(r)
pats = [re.compile(r'(?<=\S)' + re.escape(r)) for r in sorted(reasons, key=len, reverse=True) if len(r) >= 6]
note = re.compile(r'\s*(\[sic\]|\(sic\)|\{\{sic[^}]*\}\})', re.I)
hits = 0
for f in glob.glob('content/**/src/main/resources/**/*.dialogue', recursive=True):
    lines = open(f, encoding='utf-8').read().split('\n')
    changed = False
    for i, line in enumerate(lines):
        parts = line.split('\t')
        if len(parts) < 4:
            continue
        text = parts[-1]
        new = note.sub('', text)
        for p in pats:
            # Glued on (no space before): the converter appended the reason to the word.
            new = p.sub('', new)
        if new != text:
            hits += 1
            print(f'{f}:{i + 1}: {text!r} -> {new!r}')
            parts[-1] = new
            lines[i] = '\t'.join(parts)
            changed = True
    if changed and fix:
        open(f, 'w', encoding='utf-8', newline='\n').write('\n'.join(lines))
print(hits, 'hits')
sys.exit(1 if hits and not fix else 0)
