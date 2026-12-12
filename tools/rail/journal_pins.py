"""Propose (and optionally write) Quest Helper pins for a quest's journal steps.

A journal (content/quests/.../framework/journals/quest_<dir>.journal) has Wiki quick-guide steps
`step <n> <pin|-> <title>`; unpinned steps are spread evenly over the quest's states, so after the
QH sync their text rarely matches the stored state. This pins each step to the Quest Helper value
(tools/quest-check/qh_steps.tsv) whose step text best matches the step's NEW lines (the non-<str>
ones), keeping pins non-decreasing (dynamic programming over the sorted QH values).

Usage (repo root): python -I journal_pins.py <quest dir>[=<QH key>] [...] [--write] [--min 0.25]
(quest_<dir>.journal or miniquest_<dir>.journal)
Prints per step: n, chosen value, score, journal line, QH text. --write rewrites the journal file's
step lines only when every step scored at least --min (else it leaves the file alone).
"""
import os
import re
import sys

QUESTS = 'content/quests/src/main/kotlin/org/rsmod/content/quests'
JOURNALS = 'content/quests/src/main/resources/org/rsmod/content/quests/framework/journals'
STEPS = 'tools/quest-check/qh_steps.tsv'
JSTOP = {'with', 'from', 'that', 'this', 'into', 'then', 'them', 'they', 'your', 'have', 'will', 'there', 'their',
         'make', 'sure', 'need', 'back', 'once', 'when', 'where', 'which', 'some', 'more', 'also', 'about', 'after',
         'before', 'quest', 'talk', 'again', 'other', 'just', 'here', 'near', 'north', 'south', 'east', 'west',
         'inside', 'outside', 'using', 'used', 'should', 'until', 'over', 'each', 'very', 'down', 'room', 'floor'}


def norm(s):
    return re.sub(r'[^a-z0-9]', '', s.lower())


def tokens(t):
    t = re.sub(r'<[^>]+>', ' ', t)
    return {w.rstrip('s') for w in re.findall(r'[a-z]{4,}', t.lower()) if w not in JSTOP}


def qh_values(quest):
    k = norm(quest)
    by = {}
    for line in open(STEPS, encoding='utf-8'):
        if line.startswith('#'):
            continue
        p = line.rstrip('\n').split('\t')
        if len(p) < 7 or not p[1].isdigit():
            continue
        d = norm(p[0])
        if not (d == k or d.startswith(k) or k.startswith(d)):
            continue
        by.setdefault(int(p[1]), []).append(p[6])
    return {v: ' '.join(ts) for v, ts in by.items()}


def read_journal(path):
    lines = open(path, encoding='utf-8').read().split('\n')
    steps = []  # (line index of the step row, [its new lines])
    for i, l in enumerate(lines):
        if l.startswith('step\t'):
            steps.append([i, []])
        elif l.startswith('line\t') and steps:
            text = l.split('\t', 1)[1]
            if text.strip() and '<str>' not in text:
                steps[-1][1].append(text)
    return lines, steps


def pin(quest, write, minimum):
    # "<journal name>=<Quest Helper key>" when they differ (touristtrap=thetouristtrap).
    quest, _, qh_key = quest.partition('=')
    path = next((p for p in (os.path.join(JOURNALS, f'{kind}_{quest}.journal') for kind in ('quest', 'miniquest'))
                 if os.path.exists(p)), None)
    if path is None:
        print(f'{quest}: no journal')
        return
    qh = qh_values(qh_key or quest)
    values = sorted(v for v in qh if v > 0)
    if not values:
        print(f'{quest}: no Quest Helper values')
        return
    lines, steps = read_journal(path)
    qtok = {v: tokens(qh[v]) for v in values}
    score = []
    for _, new in steps:
        jt = tokens(' '.join(new))
        score.append([len(jt & qtok[v]) / len(jt) if jt else 0.0 for v in values])
    n, m = len(steps), len(values)
    # best[i][j]: best total for steps 0..i with step i on values[j] (pins non-decreasing).
    best = [[0.0] * m for _ in range(n)]
    back = [[0] * m for _ in range(n)]
    for j in range(m):
        best[0][j] = score[0][j]
    for i in range(1, n):
        run, arg = best[i - 1][0], 0
        for j in range(m):
            if best[i - 1][j] > run:
                run, arg = best[i - 1][j], j
            best[i][j] = run + score[i][j]
            back[i][j] = arg
    j = max(range(m), key=lambda x: best[n - 1][x])
    chosen = [0] * n
    for i in range(n - 1, -1, -1):
        chosen[i] = j
        j = back[i][j]
    weak = 0
    for i, (row, new) in enumerate(steps):
        v = values[chosen[i]]
        s = score[i][chosen[i]]
        weak += s < minimum
        print(f'{quest} step {i + 1:>3} -> {v:>4} ({s:.0%})  {re.sub("<[^>]+>", "", " ".join(new))[:70]!r}  QH: {qh[v][:70]!r}')
    print(f'{quest}: {n} steps, {weak} under {minimum:.0%}')
    if write and weak == 0:
        for i, (row, _) in enumerate(steps):
            p = lines[row].split('\t')
            p[2] = str(values[chosen[i]])
            lines[row] = '\t'.join(p)
        open(path, 'w', encoding='utf-8', newline='\n').write('\n'.join(lines))
        print(f'{quest}: pinned')


def main():
    args = sys.argv[1:]
    write = '--write' in args
    minimum = 0.25
    if '--min' in args:
        minimum = float(args[args.index('--min') + 1])
    quests = [a for a in args if not a.startswith('--') and not re.match(r'^[0-9.]+$', a)]
    for q in quests:
        pin(q, write, minimum)


if __name__ == '__main__':
    main()
