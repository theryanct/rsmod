"""Heuristic: in each quest function, an item removed (invDel / invReplace / invDelAll) and then a
dialogue that can be closed (runQuestSection / startDialogue / section( / Section( / chatNpc...)
before the quest's progress is saved (setState / setQuestState / advance / complete / mark /
setBit / setVar / setFlag / VarPlayerIntMapSetter.set / completeQuest). A chat closed between
the removal and the commit loses the item with no progress (Dig Site's tablet).

Report-only (exit 0): owners read their rows; removals inside box hooks / split when-branches
are false positives. Fix by committing (state + reward) before the chat (DigSite.turnIn).

Usage: python -I tools/quest-check/itemloss_scan.py . tools/quest-check/quest_owners.tsv
(the owner column is by quest directory; quest_owners.tsv is keyed by quest name, so most rows
show '?': map names with full_runner.tsv when routing.)
"""
import os
import re
import sys

root = sys.argv[1]
owners = {}
for line in open(sys.argv[2], encoding='utf-8'):
    p = line.rstrip('\n').split('\t')
    if len(p) >= 2 and not line.startswith('#'):
        owners[p[0].strip().lower()] = p[1].strip()
qdir = os.path.join(root, 'content', 'quests', 'src', 'main', 'kotlin', 'org', 'rsmod', 'content', 'quests')

DEL = re.compile(r'\binv(Del|Replace|DelAll)\(')
DIALOG = re.compile(r'\b(runQuestSection|startDialogue|runQuestBranch|section|[a-z]+Section|chatNpc|chatPlayer|mesbox|objbox)\(')
COMMIT = re.compile(r'\b(setState|setQuestState|advance|completeQuest|mark|setBit|setVar|setFlag|setSub|setField|VarPlayerIntMapSetter\.set|set[A-Z][A-Za-z]*Stage|set[A-Z][A-Za-z]*Bit|setGd[A-Za-z]*|finish|complete)\(')
FUN = re.compile(r'^\s*(private |internal |public |override )*(suspend )?fun ')


def functions(text):
    """(name, start line, body lines) by brace counting from each `fun` line."""
    lines = text.split('\n')
    i = 0
    while i < len(lines):
        if FUN.match(lines[i]) and '{' in ''.join(lines[i:i + 4]):
            depth, j, started = 0, i, False
            body = []
            while j < len(lines):
                depth += lines[j].count('{') - lines[j].count('}')
                if lines[j].count('{'):
                    started = True
                body.append(lines[j])
                if started and depth <= 0:
                    break
                j += 1
            name = re.search(r'fun ([^\s(]+)', lines[i])
            yield (name.group(1) if name else '?', i + 1, body)
            i = j + 1
        else:
            i += 1


print('owner\tquest\tfile:line\tfunction\tremoved\tdialogue\tcommit')
for d in sorted(os.listdir(qdir)):
    path = os.path.join(qdir, d)
    if not os.path.isdir(path) or d == 'framework':
        continue
    for fn in sorted(os.listdir(path)):
        if not fn.endswith('.kt'):
            continue
        text = open(os.path.join(path, fn), encoding='utf-8').read()
        for name, start, body in functions(text):
            del_at = dlg_at = None
            for k, line in enumerate(body):
                code = line.split('//')[0]
                if del_at is None:
                    if DEL.search(code) and 'coins' not in code:
                        del_at = k
                    continue
                # a removal inside a dialogue box hook (`to {`) commits with it: skip those
                if dlg_at is None:
                    if DIALOG.search(code):
                        dlg_at = k
                    elif COMMIT.search(code):
                        break  # committed before any dialogue: fine
                    continue
                if COMMIT.search(code):
                    owner = owners.get(d, '?')
                    removed = body[del_at].strip()[:70]
                    print(f"{owner}\t{d}\t{fn}:{start + del_at}\t{name}\t{removed}\t{body[dlg_at].strip()[:50]}\t{code.strip()[:60]}")
                    break
