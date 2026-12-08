"""Spawned npcs whose cache "Trade" op no shop data or content code handles.

Args: repo_dir dump.npc
"""
import glob, os, re, sys

repo, dump = sys.argv[1], sys.argv[2]

trade = {}  # npc name -> (op, display name)
cur = None
for line in open(dump, encoding="utf-8"):
    line = line.rstrip("\n")
    if line.startswith("["):
        cur = line[1:-1]
        continue
    m = re.match(r"op([1-5])=Trade$", line)
    if m and cur:
        trade.setdefault(cur, [None, ""])[0] = int(m.group(1))
    m = re.match(r"name=(.*)$", line)
    if m and cur in trade:
        trade[cur][1] = m.group(1)
# names may come after ops: second pass for display names
names = {}
cur = None
for line in open(dump, encoding="utf-8"):
    line = line.rstrip("\n")
    if line.startswith("["):
        cur = line[1:-1]
    elif line.startswith("name=") and cur:
        names[cur] = line[5:]

spawned = set()
for path in glob.glob(os.path.join(repo, "**", "resources", "**", "*.toml"), recursive=True):
    # The cache-enricher npcs.toml is examine text for every npc, not spawns.
    if "/build/" in path.replace("\\", "/") or "cache-enricher" in path.replace("\\", "/"):
        continue
    for m in re.finditer(r"npc\s*=\s*['\"]([^'\"]+)['\"]", open(path, encoding="utf-8").read()):
        spawned.add(m.group(1))

bound = set()
for path in glob.glob(os.path.join(repo, "content", "generic", "generic-shops", "src", "main", "resources", "**", "*.tsv"), recursive=True):
    for line in open(path, encoding="utf-8"):
        f = line.rstrip("\r\n").split("\t")
        if f[0] in ("npc", "alias") and len(f) > 1:
            bound.add(f[1])

# Team minigame reward shops (content/minigames/team-rewards rewards.tsv): shop <key> <npc> ...
for path in glob.glob(os.path.join(repo, "content", "minigames", "**", "resources", "**", "rewards.tsv"), recursive=True):
    for line in open(path, encoding="utf-8"):
        f = line.rstrip("\r\n").split("\t")
        if f[0] == "shop" and len(f) > 2:
            bound.add(f[2])

code = set()
for path in glob.glob(os.path.join(repo, "content", "**", "src", "main", "**", "*.kt"), recursive=True):
    for m in re.finditer(r'find\("([a-z0-9_]+)"', open(path, encoding="utf-8").read()):
        code.add(m.group(1))

for npc in sorted(trade):
    op, _ = trade[npc]
    if npc in spawned and npc not in bound and npc not in code:
        print(f"{npc}\top{op}\t{names.get(npc, '')}")
