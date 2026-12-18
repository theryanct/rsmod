"""Summarize .data/logs/gameplay.log (GameplayLog lines) into ticket-ready groups.

Usage: python -I tools/logs/summarize.py [log ...]   (default: .data/logs/gameplay*.log)

Groups NOTHING ("Nothing interesting happens") hits by what was clicked (loc/npc/obj/button
id and op), and counts UNHANDLED, REFUSED, DIALOG and MODAL lines, newest examples first.
"""
import collections
import glob
import re
import sys

KINDS = ('NOTHING', 'UNHANDLED', 'REFUSED', 'DIALOG', 'MODAL', 'SESSION')
LINE = re.compile(r'^(\S+ \S+) (' + '|'.join(KINDS) + r') (.*)$')
TARGET = re.compile(r'target=(.*)$')
KEY = re.compile(r"(loc=\d+|npc=\d+ '[^']*'|obj=\d+|button=\S+|op=\d+|sub=-?\d+|use=\S+)")


def read_lines(path):
    """The file's lines, closed when read (a bare open() in a for loop left it to GC: ResourceWarning)."""
    with open(path, encoding='utf-8', errors='replace') as f:
        yield from f


def target_key(rest):
    m = TARGET.search(rest)
    target = m.group(1) if m else rest
    parts = KEY.findall(target)
    return ' '.join(parts) if parts else target


def main(paths):
    files = paths or sorted(glob.glob('.data/logs/gameplay*.log'))
    nothing = collections.Counter()
    examples = {}
    other = collections.defaultdict(collections.Counter)
    for path in files:
        if 'problems' in path:
            continue
        for line in read_lines(path):
            m = LINE.match(line.rstrip('\n'))
            if not m:
                continue
            when, kind, rest = m.groups()
            if kind == 'NOTHING':
                key = target_key(rest)
                nothing[key] += 1
                examples[key] = f'{when} {rest}'
            elif kind != 'SESSION':
                other[kind][re.sub(r'player=\S+ ', '', rest)[:120]] += 1
    print(f'## "Nothing interesting happens" ({sum(nothing.values())} hits, {len(nothing)} targets)')
    for key, count in nothing.most_common():
        print(f'{count:5}  {key}')
        print(f'       e.g. {examples[key]}')
    for kind in ('UNHANDLED', 'REFUSED', 'DIALOG', 'MODAL'):
        counts = other.get(kind)
        if not counts:
            continue
        print(f'\n## {kind} ({sum(counts.values())})')
        for key, count in counts.most_common(25):
            print(f'{count:5}  {key}')
    script_errors(paths)
    noops(paths)


SCRIPT_ERROR = re.compile(r'^(\S+ \S+) .*SCRIPT_ERROR (.*)$')


def script_errors(paths):
    """SCRIPT_ERROR lines (PlayerMainProcess recoveries) from gameplay-problems*.log, grouped by
    exception + top content frame so each distinct bug is one row."""
    files = [p for p in (paths or sorted(glob.glob('.data/logs/gameplay-problems*.log'))) if 'problems' in p]
    groups = collections.Counter()
    last = {}
    for path in files:
        for line in read_lines(path):
            m = SCRIPT_ERROR.match(line.rstrip('\n'))
            if not m:
                continue
            when, rest = m.groups()
            ex = re.search(r'ex=([^:]+)', rest)
            frame = re.search(r'frames=\[([^\] <]*)', rest)
            key = f"{ex.group(1) if ex else '?'} @ {frame.group(1) if frame and frame.group(1) else '(no content frame)'}"
            groups[key] += 1
            last[key] = f'{when} {rest[:160]}'
    if not groups:
        return
    print(f'\n## script-errors ({sum(groups.values())} recoveries, {len(groups)} distinct)')
    for key, count in groups.most_common(25):
        print(f'{count:5}  {key}')
        print(f'       last {last[key]}')



NOOP = re.compile(r'^(\S+ \S+) .*NOOP (.*)$')


def noops(paths):
    """NOOP lines (op handler ran but changed nothing; NoopDetector) from gameplay-problems*.log,
    one row per clicked target + op."""
    files = [p for p in (paths or sorted(glob.glob('.data/logs/gameplay-problems*.log'))) if 'problems' in p]
    rows = collections.OrderedDict()
    for path in files:
        for line in read_lines(path):
            m = NOOP.match(line.rstrip('\n'))
            if not m:
                continue
            when, rest = m.groups()
            key = re.sub(r'^player=\S+ ', '', rest).split(' at=')[0]
            rows.setdefault(key, when)
    if not rows:
        return
    print(f'\n## noop ({len(rows)} handled-but-nothing-happened ops)')
    for key, when in list(rows.items())[:50]:
        print(f'  {when}  {key}')


INPUT = re.compile(r'^(\S+ \S+) INPUT tag=(\S+) (.*)$')
FIELD = re.compile(r'(player|packet|handler|detail)=(\S+)')


def input_report(args):
    """--input [--tag TAG[,TAG]] [--since 'YYYY-MM-DD HH:MM'] [--player NAME] [files]:
    filter .data/logs/input*.log INPUT lines, then count by tag and packet. Default tags: every
    non-OK one (the "nothing happened" hunt)."""
    tags, since, player, files = None, None, None, []
    it = iter(args)
    for a in it:
        if a == '--tag':
            tags = set(next(it).upper().split(','))
        elif a == '--since':
            since = next(it)
        elif a == '--player':
            player = next(it)
        else:
            files.append(a)
    files = files or sorted(glob.glob('.data/logs/input*.log'))
    counts = collections.Counter()
    shown = 0
    for path in files:
        for line in read_lines(path):
            m = INPUT.match(line.rstrip('\n'))
            if not m:
                continue
            when, tag, rest = m.groups()
            if since and when < since:
                continue
            if (tags and tag not in tags) or (not tags and tag == 'OK'):
                continue
            fields = dict(FIELD.findall(rest))
            if player and fields.get('player') != player:
                continue
            counts[(tag, fields.get('packet', '?'))] += 1
            if shown < 40:
                print(line.rstrip('\n')[:300])
                shown += 1
    print()
    for (tag, packet), n in counts.most_common():
        print(f'{n:6d}  {tag:14s} {packet}')


if __name__ == '__main__':
    if '--input' in sys.argv[1:]:
        input_report([a for a in sys.argv[1:] if a != '--input'])
    else:
        main(sys.argv[1:])
