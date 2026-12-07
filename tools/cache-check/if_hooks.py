"""Dump an interface's components (type, ops, events, onLoad/onOp/onClick/var hooks) from the cache.

Args: cache_dir interface_id [interface_id ...]. IF3 layout as rsmod's ComponentTypeDecoder.
"""
import os, struct, sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "npc-anims"))
from jagcache import Cache

HOOKS = ["onLoad", "onMouseOver", "onMouseLeave", "onTargetLeave", "onTargetEnter", "onVarTransmit",
         "onInvTransmit", "onStatTransmit", "onTimer", "onOp", "onMouseRepeat", "onClick",
         "onClickRepeat", "onRelease", "onHold", "onDrag", "onDragComplete", "onScrollWheel"]


class R:
    def __init__(s, b): s.b, s.p = b, 0
    def u8(s): s.p += 1; return s.b[s.p - 1]
    def i8(s): v = s.u8(); return v - 256 if v > 127 else v
    def u16(s): s.p += 2; return (s.b[s.p - 2] << 8) | s.b[s.p - 1]
    def i16(s): v = s.u16(); return v - 65536 if v > 32767 else v
    def u24(s): s.p += 3; return (s.b[s.p - 3] << 16) | (s.b[s.p - 2] << 8) | s.b[s.p - 1]
    def i32(s): s.p += 4; return struct.unpack(">i", s.b[s.p - 4:s.p])[0]
    def st(s):
        e = s.b.index(0, s.p); v = s.b[s.p:e].decode("latin1"); s.p = e + 1; return v


def hook(r):
    n = r.u8()
    if n == 0: return None
    return [r.i32() if r.u8() == 0 else r.st() for _ in range(n)]


def tlist(r):
    n = r.u8()
    return [r.i32() for _ in range(n)] if n else None


def decode(b):
    r = R(b)
    if b[0] != 0xFF: return {"v1": True}
    r.u8()
    c = {"type": r.u8()}
    r.u16(); r.i16(); r.i16(); r.u16()
    if c["type"] == 9: r.i16()
    else: r.u16()
    wm = r.i8(); hm = r.i8(); r.i8(); r.i8()
    layer = r.u16(); c["layer"] = None if layer == 0xFFFF else layer
    c["hide"] = r.u8()
    t = c["type"]
    if t == 0: r.u16(); r.u16(); r.u8()
    if t == 5: r.i32(); r.u16(); r.u8(); r.u8(); r.u8(); r.i32(); r.u8(); r.u8()
    if t == 6:
        r.i32(); r.i16(); r.i16(); r.u16(); r.u16(); r.u16(); r.u16(); r.u16(); r.u8(); r.u16()
        if wm != 0: r.u16()
        if hm != 0: r.u16()
    if t == 4: r.u16(); c["text"] = r.st(); r.u8(); r.u8(); r.u8(); r.u8(); r.i32()
    if t == 3: r.i32(); r.u8(); r.u8()
    if t == 9: r.u8(); r.i32(); r.u8()
    c["events"] = r.u24(); c["opBase"] = r.st()
    c["ops"] = [r.st() for _ in range(r.u8())]
    r.u8(); r.u8(); r.u8(); c["targetVerb"] = r.st()
    for h in HOOKS:
        v = hook(r)
        if v: c[h] = v
    for h in ("varList", "invList", "statList"):
        v = tlist(r)
        if v: c[h] = v
    return c


def main():
    cache = Cache(sys.argv[1])
    for iid in map(int, sys.argv[2:]):
        files = cache.group_files(3, iid)
        for fid in sorted(files):
            b = files[fid]
            try:
                c = decode(b)
            except Exception as e:
                print(f"{iid}:{fid} decode error {e}"); continue
            keep = {k: v for k, v in c.items() if k not in ("hide",) and v not in (None, [], "", 0)}
            print(f"{iid}:{fid}", keep)


main()
