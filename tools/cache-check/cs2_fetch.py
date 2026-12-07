"""Fetch decompiled cs2 (Joshua-F/osrs-dumps master, RuneScript) plus the procs/clientscripts they
reference, into the current directory. Args: depth name [name ...] (name = clientscript,foo or proc,foo)."""
import re, sys, os, urllib.parse, urllib.request

def fetch(name):
    fn = f"[{name}].cs2"
    if os.path.exists(fn) and os.path.getsize(fn): return open(fn, encoding="utf-8").read()
    url = "https://raw.githubusercontent.com/Joshua-F/osrs-dumps/master/script/" + urllib.parse.quote(fn)
    try:
        t = urllib.request.urlopen(url, timeout=20).read().decode("utf-8")
    except Exception:
        print("miss", name); return None
    open(fn, "w", encoding="utf-8").write(t); return t

depth = int(sys.argv[1]); todo = [(n, 0) for n in sys.argv[2:]]; seen = set()
while todo:
    n, d = todo.pop()
    if n in seen: continue
    seen.add(n); t = fetch(n)
    if t is None or d >= depth: continue
    for p in set(re.findall(r"~(\w+)\(", t)): todo.append((f"proc,{p}", d + 1))
    for c in set(re.findall(r'"(\w+)\(', t)): todo.append((f"clientscript,{c}", d + 1))
print(len(seen), "scripts")
