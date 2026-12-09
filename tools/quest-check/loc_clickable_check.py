#!/usr/bin/env python3
"""Loc handlers and playthrough steps whose target loc the OSRS client can't click.

Ryan (b141): Merlin's Crystal's ritual only ran on bat bones used on the star, but the star
(merlin_star, 776) has no name, so the client never offers "Use ... -> star". The playthrough used
it anyway and passed. This check fails on any such target unless ALLOW names the client path.

Client rule (cache-exact): a loc shows a menu (its ops, "Use X ->", Examine) only when it has a
name and is interactive: opcode 19 if set, else 1 when it has a non-hidden op or models (op 1/6
with shape 10 first, or shapeless op 5/7). A multiloc (op 77/92, rev 243: 97/98) counts when any
child does.

Scans: onOpLoc1-5 / onOpLocU / onApLoc1-5 / onApLocU / onLocOpLabel targets in main Kotlin
(`object X : LocReferences()` finds and BaseLocs `locs.x`), and playthrough useOnLoc / locOp steps.

usage: python3 -I tools/quest-check/loc_clickable_check.py <cache dir with main_file_cache.*>
Exit 1 on any hit not in ALLOW.
"""

import bz2
import os
import re
import struct
import sys
import zlib

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
CONFIG_ARCHIVE, LOC_GROUP = 2, 6

# Unclickable targets that are fine because the same step has a client path (cite it).
ALLOW = {
    "merlin_star": "Merlin's Crystal: dropping the bat bones on the star runs the ritual (onOpHeld5, Wiki quick guide)",
}


class Cache:
    def __init__(self, d):
        self.d = d
        self.dat = open(os.path.join(d, "main_file_cache.dat2"), "rb")

    def raw(self, arch, gid):
        with open(os.path.join(self.d, f"main_file_cache.idx{arch}"), "rb") as f:
            f.seek(gid * 6)
            b = f.read(6)
        size, sector = int.from_bytes(b[:3], "big"), int.from_bytes(b[3:], "big")
        out = bytearray()
        while len(out) < size:
            self.dat.seek(sector * 520)
            if gid > 0xFFFF:
                h = self.dat.read(10)
                nxt, dl = int.from_bytes(h[6:9], "big"), 510
            else:
                h = self.dat.read(8)
                nxt, dl = int.from_bytes(h[4:7], "big"), 512
            out += self.dat.read(min(dl, size - len(out)))
            sector = nxt
        return bytes(out)

    @staticmethod
    def decompress(b):
        t, ln = b[0], int.from_bytes(b[1:5], "big")
        if t == 0:
            return b[5:5 + ln]
        data = b[9:9 + ln]
        return bz2.decompress(b"BZh1" + data) if t == 1 else zlib.decompress(data, 31)

    def index(self, arch):
        idx = self.decompress(self.raw(255, arch))
        p = 0
        proto = idx[p]
        p += 1
        if proto >= 6:
            p += 4
        flags = idx[p]
        p += 1

        def count():
            nonlocal p
            if proto >= 7 and idx[p] & 0x80:
                v = int.from_bytes(idx[p:p + 4], "big") & 0x7FFFFFFF
                p += 4
            else:
                v = int.from_bytes(idx[p:p + 2], "big")
                p += 2
            return v

        n = count()
        gids = []
        acc = 0
        for _ in range(n):
            acc += count()
            gids.append(acc)
        if flags & 1:
            p += 4 * n  # name hashes
        p += 4 * n  # crcs
        if flags & 4:
            p += 8 * n  # sizes
        p += 4 * n  # revisions
        fcounts = [count() for _ in range(n)]
        files = {}
        for g, fc in zip(gids, fcounts):
            acc = 0
            ids = []
            for _ in range(fc):
                acc += count()
                ids.append(acc)
            files[g] = ids
        return files

    def group_files(self, arch, gid, file_ids):
        data = self.decompress(self.raw(arch, gid))
        if len(file_ids) == 1:
            return {file_ids[0]: data}
        chunks = data[-1]
        n = len(file_ids)
        p = len(data) - 1 - chunks * n * 4
        table = []
        for _ in range(chunks):
            acc = 0
            row = []
            for _ in range(n):
                acc += struct.unpack(">i", data[p:p + 4])[0]
                p += 4
                row.append(acc)
            table.append(row)
        out = [bytearray() for _ in range(n)]
        off = 0
        for row in table:
            for i in range(n):
                out[i] += data[off:off + row[i]]
                off += row[i]
        return {fid: bytes(b) for fid, b in zip(file_ids, out)}


class Buf:
    def __init__(self, b):
        self.b = b
        self.p = 0

    def u8(self):
        v = self.b[self.p]
        self.p += 1
        return v

    def u16(self):
        v = struct.unpack_from(">H", self.b, self.p)[0]
        self.p += 2
        return v

    def u24(self):
        v = int.from_bytes(self.b[self.p:self.p + 3], "big")
        self.p += 3
        return v

    def i32(self):
        v = struct.unpack_from(">i", self.b, self.p)[0]
        self.p += 4
        return v

    def string(self):
        e = self.b.index(0, self.p)
        s = self.b[self.p:e]
        self.p = e + 1
        return s.decode("latin1")


def skip(op, b):
    """Skip a loc config opcode's payload (rev 243 LocTypeDecoder)."""
    if op in (14, 15, 19, 28, 29, 39, 69, 75, 81, 91, 95, 96):
        b.u8()
    elif op in (17, 18, 21, 22, 23, 27, 62, 64, 73, 74, 89, 90, 94):
        pass
    elif op in (24, 42, 61, 65, 66, 67, 68, 70, 71, 72, 82):
        b.u16()
    elif op in (40, 41):
        for _ in range(b.u8()):
            b.u16()
            b.u16()
    elif op == 78:
        b.u16()
        b.u8()
        b.u8()
    elif op == 79:
        b.u16()
        b.u16()
        b.u8()
        b.u8()
        for _ in range(b.u8()):
            b.u16()
    elif op == 93:
        b.u8()
        b.u16()
        b.u8()
        b.u16()
    elif op == 100:
        b.u8()
        b.u8()
        b.string()
    elif op == 101:
        b.u8()
        b.u16()
        b.u16()
        b.i32()
        b.i32()
        b.string()
    elif op == 102:
        b.u8()
        b.u16()
        b.u16()
        b.u16()
        b.i32()
        b.i32()
        b.string()
    elif op == 249:
        for _ in range(b.u8()):
            t = b.u8()
            b.u24()
            if t == 1:
                b.string()
            elif t == 2:
                b.i32()
                b.i32()
            else:
                b.i32()
    else:
        raise KeyError(op)


def decode(raw):
    b = Buf(raw)
    o = {"name": None, "ops": [None] * 5, "i19": None, "shapes": None, "models": False, "multi": []}
    while True:
        op = b.u8()
        if op == 0:
            break
        if op == 2:
            o["name"] = b.string()
        elif 30 <= op < 35:
            o["ops"][op - 30] = b.string()
        elif op == 19:
            o["i19"] = b.u8()
        elif op in (1, 6):
            sh = []
            for _ in range(b.u8()):
                b.u16() if op == 1 else b.i32()
                sh.append(b.u8())
            o["shapes"] = sh
            o["models"] = True
        elif op in (5, 7):
            for _ in range(b.u8()):
                b.u16() if op == 5 else b.i32()
            o["models"] = True
        elif op in (77, 92):
            b.u16()
            b.u16()
            dflt = b.u16() if op == 92 else 0xFFFF
            o["multi"] = [b.u16() for _ in range(b.u8() + 1)] + [dflt]
        elif op in (97, 98):
            b.u16()
            b.u16()
            dflt = b.u24() if op == 98 else 0xFFFFFF
            o["multi"] = [b.u24() for _ in range(b.u8() + 1)] + [dflt]
        else:
            skip(op, b)
    return o


def clickable(recs, o, depth=0):
    kids = [k for k in o["multi"] if k not in (0xFFFF, 0xFFFFFF) and k in recs]
    if kids and depth == 0:
        if any(clickable(recs, decode(recs[k]), 1)[0] for k in kids):
            return True, "multiloc child"
        return False, "multiloc, no clickable child"
    name = o["name"]
    if not name or name.lower() == "null":
        return False, "no name"
    if o["i19"] is not None:
        return o["i19"] == 1, "op19=%d" % o["i19"]
    if any(x and x.lower() != "hidden" for x in o["ops"]):
        return True, "ops"
    if o["models"] and (o["shapes"] is None or (o["shapes"] and o["shapes"][0] == 10)):
        return True, "model"
    return False, "no ops, not shape 10"


def load_sym(path):
    out = {}
    for line in open(path, encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) >= 2 and p[0].isdigit():
            out[p[1]] = int(p[0])
    return out


def main():
    c = Cache(sys.argv[1])
    recs = c.group_files(CONFIG_ARCHIVE, LOC_GROUP, c.index(CONFIG_ARCHIVE)[LOC_GROUP])
    syms = load_sym(os.path.join(ROOT, ".data/symbols/loc.sym"))

    texts = {}
    for dp, dirs, fs in os.walk(ROOT):
        dirs[:] = [d for d in dirs if d not in ("build", ".git", ".gradle", ".data", "node_modules")]
        for f in fs:
            if f.endswith(".kt"):
                path = os.path.join(dp, f)
                texts[path] = open(path, encoding="utf-8", errors="ignore").read()

    refs = {}
    obj_re = re.compile(r"object\s+(\w+)\s*:\s*LocReferences\(\)\s*\{(.*?)^\}", re.S | re.M)
    val_re = re.compile(r'val\s+(\w+)\s*=\s*find\("([^"]+)"')
    for s in texts.values():
        for m in obj_re.finditer(s):
            for v in val_re.finditer(m.group(2)):
                refs[(m.group(1), v.group(1))] = v.group(2)

    handler_re = re.compile(
        r"\b(onOpLocU|onOpLoc[1-5]|onApLoc[1-5]|onApLocU|onLocOpLabel)\(\s*(?:locTypes\s*,\s*)?(\w+)\.(\w+)"
    )
    use_re = re.compile(r'\buseOnLoc\(\s*"[^"]+"\s*,\s*"([^"]+)"')
    op_re = re.compile(r'\blocOp\(\s*"([^"]+)"')
    hits = []
    for path, s in texts.items():
        rel = os.path.relpath(path, ROOT).replace("\\", "/")
        test = "/integration/" in rel or "/test/" in rel
        targets = []
        if not test:
            for m in handler_re.finditer(s):
                name = refs.get((m.group(2), m.group(3)))
                if name is None and m.group(2) == "locs":
                    name = m.group(3)
                targets.append((m.group(1), name, m.start()))
        if "playthrough" in rel:
            targets += [("step:useOnLoc", m.group(1), m.start()) for m in use_re.finditer(s)]
            targets += [("step:locOp", m.group(1), m.start()) for m in op_re.finditer(s)]
        for kind, name, at in targets:
            if name is None or name not in syms or syms[name] not in recs:
                continue
            ok, why = clickable(recs, decode(recs[syms[name]]))
            if ok or name in ALLOW:
                continue
            line = s.count("\n", 0, at) + 1
            hits.append((rel, line, kind, name, syms[name], why))

    for rel, line, kind, name, lid, why in sorted(hits):
        print(f"{rel}:{line}\t{kind}\t{name} ({lid})\t{why}")
    print(f"loc_clickable_check: {len(hits)} unclickable target(s)")
    return 1 if hits else 0


if __name__ == "__main__":
    sys.exit(main())
