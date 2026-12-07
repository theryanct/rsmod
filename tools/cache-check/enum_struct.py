"""Print a cache enum's entries, expanding struct values' params. Args: cache_dir enum_id"""
import os, struct, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "npc-anims"))
from jagcache import Cache

def rd(b):
    p = [0]
    def u8(): p[0] += 1; return b[p[0]-1]
    def u16(): p[0] += 2; return (b[p[0]-2] << 8) | b[p[0]-1]
    def u24(): p[0] += 3; return (b[p[0]-3] << 16) | (b[p[0]-2] << 8) | b[p[0]-1]
    def i32(): p[0] += 4; return struct.unpack(">i", b[p[0]-4:p[0]])[0]
    def st():
        e = b.index(0, p[0]); v = b[p[0]:e].decode("latin1"); p[0] = e + 1; return v
    return u8, u16, u24, i32, st

def enum(b):
    u8, u16, u24, i32, st = rd(b); out = {}
    while True:
        op = u8()
        if op == 0: return out
        if op in (1, 2): u8()
        elif op == 3: st()
        elif op == 4: i32()
        elif op == 5:
            for _ in range(u16()): k = i32(); out[k] = st()
        elif op == 6:
            for _ in range(u16()): k = i32(); out[k] = i32()

def params(b):
    u8, u16, u24, i32, st = rd(b); out = {}
    while True:
        op = u8()
        if op == 0: return out
        if op == 249:
            for _ in range(u8()):
                s = u8(); k = u24(); out[k] = st() if s else i32()

def names(kind):
    d = {}
    for l in open(f".data/symbols/{kind}.sym", encoding="utf-8"):
        a = l.rstrip("\n").split("\t")
        if len(a) >= 2 and a[0].isdigit(): d[int(a[0])] = a[1]
    return d

c = Cache(sys.argv[1]); pn = names("param"); on = names("obj")
E = c.group_files(2, 8); S = c.group_files(2, 34)
e = enum(E[int(sys.argv[2])])
for k, v in sorted(e.items()):
    try: ps = params(S[v])
    except Exception as ex: ps = {"err": str(ex)}
    print(k, v, {pn.get(p, p): (on.get(x, x) if pn.get(p, "").endswith("2549") else x) for p, x in ps.items()})
