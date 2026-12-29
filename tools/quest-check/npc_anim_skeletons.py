#!/usr/bin/env python3
"""NPC ANIM SKELETONS: every npc combat seq must be built for the npc's own rig (cache only).

A seq animates a model through its frame skeleton (framebase): the u16 at the start of its first
frame file (archive 0), or of its keyframe set (archive 22) for "maya" seqs. An attack/defend/death
seq whose skeleton differs from the one of the npc's own readyanim (else walkanim) tears the model
apart in the client. (Temple guardian, 2026-11-29: priestperilguarddog is a multinpc showing
priestperil_guardian_model; neither had anims configured, so the human punch / human death
defaults played on a dog rig.)

In scope: npcs spawned in content/**.toml, their multinpc children (combat reads attack/defend
from the visible type, death from the base type), and npc names content code find()s.
  config   attack_anim / defend_anim / death_anim from the cache-enricher npcs.toml on the wrong
           skeleton: ERROR (any npc, in scope or not).
  default  an in-scope npc with an Attack op and no attack_anim / defend_anim / death_anim gets
           the human defaults (human_unarmedpunch / human_unarmedblock / human_death): ERROR on a
           non-human rig. --fix falls back to the npc's ready seq for a rig with no block seq.
  length   a death_anim whose server tick duration is outside 1..17 (a keyframe-only seq plays its
           keyframe range, end - start client cycles rounded up to ticks; with no range it is 0):
           ERROR, NpcDeath would throw and the npc never dies (Swan Song sea troll queen,
           2026-11-29). Delays are unsigned 16-bit: each delay read unsigned (`and 0xFFFF`), so a
           "hold" last frame over 32767 (e.g. 34464) is dropped as > 30 with the 5-frame buffer,
           not summed (server_ticks). SeqType.kt reads it so from Kraken's release on; until that
           is on main, no npc row may use one of the 8 hold seqs (2893 3993 4305 4338 4775 5449
           5456 9006).
  spec     a boss spec's [npc] death_ticks while its main npc's death seq has a length: ERROR (the
           line stands in only for a death the server times at 0). Built in 73e62657e and taken out
           while the engine still timed keyframe seqs at 0; back since SeqType.seqTickDuration reads
           the keyframe range too (rsmod-backlog#1555).
Out-of-scope npcs with wrong-rig defaults are only counted. Seqs with no frames and no keyframe
set are WARN; npcs with no ready/walk seq are skipped (nothing to compare against).

--fix rewrites npcs.toml: a mismatched or missing seq becomes a seq on the npc's skeleton named
for the role (attack/melee, block/defend, death) from the npc's own anim family (its ready/walk seq
name prefix) or sharing a word with its name; defend_anim is filled from the same family. With no
such seq a wrong config line is removed. A new block copies its examine from a multinpc relative, else the cache's own (else none).

Allowlist deliberate exceptions in tools/quest-check/npc_anim_skeletons_allow.tsv:
  npc<TAB>field<TAB>note      (field: attack_anim, defend_anim, death_anim or *)

Usage: python3 -I tools/quest-check/npc_anim_skeletons.py [--fix] [--cache DIR] [--symbols DIR]
Writes .data/quest-check/npc_anim_skeletons.tsv. Last line:
  npc-anim-skeletons: E errors, W warns    (exit 1 when E > 0)
"""
import argparse, math, os, re, sys
from collections import defaultdict

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "tools", "npc-anims"))
from jagcache import Cache  # noqa: E402
import cache_dump  # noqa: E402

ENRICHER = os.path.join(ROOT, "api", "cache-enricher", "src", "main", "resources", "org", "rsmod",
                        "api", "cache", "enricher", "npc", "npcs.toml")
ALLOW = os.path.join(ROOT, "tools", "quest-check", "npc_anim_skeletons_allow.tsv")
OUT = os.path.join(ROOT, ".data", "quest-check")
FIELDS = ("attack_anim", "defend_anim", "death_anim")
DEFAULTS = {"attack_anim": "human_unarmedpunch", "defend_anim": "human_unarmedblock", "death_anim": "human_death"}
ROLE = {
    "attack_anim": re.compile(r"attack|_atk|melee|punch|slash|stab|bite|claw|kick|swipe|strike|smash"),
    "defend_anim": re.compile(r"block|defend|defence|_def\b|_hit\b|hit$|flinch"),
    "death_anim": re.compile(r"death|_die\b|dying|_dead\b"),
}
STOP = {"ready", "walk", "stand", "idle", "run", "turn", "left", "right", "back", "update", "npc",
        "anim", "loop", "new", "rework", "version", "the"}
UNRESOLVED = "unresolved: no role seq on this skeleton"
MAX_DEATH_TICKS = 17  # ~10 s


def read_sym(path):
    out = {}
    for line in open(path, encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) == 2 and p[0].isdigit(): out[int(p[0])] = p[1]
    return out


def words(s): return {w for w in re.split(r"[_\d\s()'.-]+", s.lower()) if len(w) >= 3} - STOP


def is_attackable(ops, parent_spawned):
    """Gets the human combat defaults: an npc with an Attack op, or a multinpc child of a spawned npc that shows no
    ops of its own (combat reads attack/defend from the shown type). A child whose own ops have no Attack (Perilous
    Moons' digsite builders, pmoon_digsite_workers_plank_vis / _noplank_vis: Talk-to only) can't be attacked while
    it shows, so its parent being spawned doesn't make it attackable.
    `hidden` is no op (NpcType.hasOp), so a child showing only `hidden` counts as one with no ops. Any real op in slot 2
    (ops[1]) can be attacked through (PvNCombat.canAttack takes any op 2, combat spells too): such a child keeps the
    parent rule (enakh_boneguard, Talk-to in slot 2)."""
    real = [o if o and o.strip().lower() != "hidden" else None for o in ops]
    if any(o and o.lower() == "attack" for o in real):
        return True
    if not parent_spawned:
        return False
    return not any(real) or (len(real) > 1 and real[1] is not None)


def seq_delays(d):
    """A seq's frame delays (opcode 1), [] for a keyframe-only ("maya") seq."""
    return seq_timing(d)[0]


def seq_timing(d):
    """A seq's frame delays (opcode 1) and its keyframe range (opcode 15: start, end in client
    cycles), None when it has none. A keyframe-only ("maya") seq has no delays."""
    b = cache_dump.Buf(d)
    delays, krange = [], None
    while True:
        if b.p >= len(b.d): return delays, krange
        op = b.u8()
        if op == 0: return delays, krange
        if op == 1:
            n = b.u16(); delays = [b.u16() for _ in range(n)]; b.p += 4 * n
        # A count is read into its own name first: `b.p += b.u8()` reads b.p before the u8 moves it.
        elif op in (2, 6, 7): b.u16()
        elif op == 3: n = b.u8(); b.p += n
        elif op in (5, 8, 9, 10, 11, 16): b.u8()
        elif op == 12: n = b.u8(); b.p += 4 * n
        elif op == 13: b.p += 4
        elif op == 15: krange = (b.u16(), b.u16())
        elif op == 14: n = b.u16(); b.p += 8 * n
        elif op == 17: n = b.u8(); b.p += n
        elif op == 18: b.string()
        elif op not in (4, 19): return delays, krange


def server_ticks(delays, krange=None):
    """SeqType.tickDuration as the server computes it: each delay read unsigned (`and 0xFFFF`), so a
    "hold" last frame over 32767 (e.g. 34464) is dropped as > 30 with the 5-frame buffer (3993
    swan_queen_death: 4 ticks), not summed as a negative number. Until the engine line reads it the
    same way, no npcs.toml row may use one of the 8 seqs with such a frame (2893 3993 4305 4338 4775
    5449 5456 9006): this lint would pass a death the server cannot play.
    A seq with no delays and a keyframe range plays end - start client cycles (20 ms each), rounded
    up to whole ticks: npc_muspah_death_01 0..210 is 7 ticks."""
    if not delays and krange and krange[1] > krange[0]:
        return math.ceil((krange[1] - krange[0]) * 20 / 600)
    v = [x & 0xFFFF for x in delays]
    while v and v[-1] > 30: v.pop()
    buf = 5 if len(v) != len(delays) else 0
    return math.ceil((sum(v) + buf) * 20 / 600)


def decode(cache_dir):
    """seq id -> (kind, skeleton, server ticks); npc id -> (display, ready, walk, ops, multinpc
    children, examine)."""
    c = Cache(cache_dir)
    frames, keys = {}, {}

    def skeleton(groups, files, keyframe):
        try:
            if keyframe != -1:
                g, f = keyframe >> 16, keyframe & 0xFFFF
                if g not in keys: keys[g] = c.group_files(cache_dump.KEYFRAMES, g)
                d = keys[g].get(f)
                return ("keyframe", int.from_bytes(d[1:3], "big")) if d else ("keyframe", -2)
            if groups:
                g, f = groups[0], files[0]
                if g not in frames: frames[g] = c.group_files(cache_dump.ANIMS, g)
                d = frames[g].get(f)
                return ("frames", int.from_bytes(d[0:2], "big")) if d else ("frames", -2)
        except Exception:
            return ("error", -3)
        return ("none", -1)

    seqs = {sid: skeleton(*cache_dump.decode_seq(d)) + (server_ticks(*seq_timing(d)),)
            for sid, d in c.group_files(cache_dump.CONFIG, cache_dump.SEQ_GROUP).items()}
    npcs = {}
    for nid, d in c.group_files(cache_dump.CONFIG, cache_dump.NPC_GROUP).items():
        info = {}
        try:
            name, ready, walk, _, ops = cache_dump.decode_npc(d, info)
        except Exception as e:
            print(f"npc {nid}: {e}", file=sys.stderr); continue
        npcs[nid] = (name, ready, walk, ops, sorted(set(info["multi"])), info["desc"])
    return seqs, npcs


def stale_death_ticks(fn, text, main, config, seqs, seq_ids, seq_names):
    """A boss spec's [npc] death_ticks stands in only for a death the server times at 0: NpcDeath
    plays the base type's (the spec's main npc's) death_anim, the human death when it sets none.
    Once that seq has a length, the line is false: one ERROR row, else none."""
    dt = re.search(r'^death_ticks = (\d+)', text, re.M)
    if not dt: return []
    sid = config.get(main, (None, {}))[1].get("death_anim", seq_ids.get(DEFAULTS["death_anim"]))
    ticks = seqs.get(sid, ("", -1, 0))[2]
    if ticks < 1: return []
    return [(main, "spec " + fn, "ERROR", "death_ticks", f"{seq_names.get(sid, sid)} ({ticks} ticks)",
             "", f"drop death_ticks = {dt.group(1)}: the death seq has its own length")]


def content_scan():
    spawned, found = set(), set()
    for dirpath, dirs, files in os.walk(os.path.join(ROOT, "content")):
        dirs[:] = [d for d in dirs if d != "build"]
        for f in files:
            if f.endswith(".toml"):
                t = open(os.path.join(dirpath, f), encoding="utf-8").read()
                if "[[spawn]]" in t: spawned |= set(re.findall(r"^npc = '([^']+)'", t, re.M))
            elif f.endswith(".kt") and os.sep + "main" + os.sep in dirpath + os.sep:
                found |= set(re.findall(r'find\("([a-z0-9_]+)"', open(os.path.join(dirpath, f), encoding="utf-8").read()))
    return spawned, found


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--fix", action="store_true")
    ap.add_argument("--cache", default=os.path.join(ROOT, ".data", "cache", "vanilla"))
    ap.add_argument("--symbols", default=os.path.join(ROOT, ".data", "symbols"))
    a = ap.parse_args()

    seq_names = read_sym(os.path.join(a.symbols, "seq.sym"))
    seq_ids = {v: k for k, v in seq_names.items()}
    npc_names = read_sym(os.path.join(a.symbols, "npc.sym"))
    npc_ids = {v: k for k, v in npc_names.items()}
    seqs, npcs = decode(a.cache)
    by_skel = defaultdict(list)
    for sid, (_, sk, _) in seqs.items():
        if sk >= 0 and sid in seq_names: by_skel[sk].append(sid)
    human = seqs[seq_ids["human_unarmedpunch"]][1]

    allow = set()
    if os.path.exists(ALLOW):
        for line in open(ALLOW, encoding="utf-8"):
            p = line.rstrip("\n").split("\t")
            if len(p) >= 2 and not line.startswith("#"): allow.add((p[0], p[1]))

    text = open(ENRICHER, encoding="utf-8").read()
    blocks = text.split("[[config]]")
    config = {}
    for i, blk in enumerate(blocks[1:], start=1):
        m = re.search(r"^npc = '([^']+)'", blk, re.M)
        if m: config[m.group(1)] = (i, {k: int(v) for k, v in re.findall(r"^(\w+_anim) = (-?\d+)", blk, re.M)})

    spawned, found = content_scan()
    scope = {n for n in spawned | found if n in npc_ids}
    parents = defaultdict(set)
    for n in list(scope):
        for kid in npcs.get(npc_ids[n], ("", -1, -1, [], [], ""))[4]:
            if kid in npc_names: scope.add(npc_names[kid]); parents[npc_names[kid]].add(n)
    relatives = defaultdict(set)  # multinpc base <-> children, for examine copying
    for kid, ps in parents.items():
        for p in ps: relatives[p].add(kid); relatives[kid].add(p)

    def death_ok(sid):
        """NpcDeath delays by the seq's server tick duration: it must be 1..MAX_DEATH_TICKS (0 or
        negative throws in StandardNpcAccess.delay, so the npc never dies)."""
        return 1 <= seqs.get(sid, ("", -1, 0))[2] <= MAX_DEATH_TICKS

    def pick(npc, field, skel, ready, walk):
        pool = [s for s in by_skel.get(skel, []) if ROLE[field].search(seq_names[s])
                and (field == "death_anim" or not ROLE["death_anim"].search(seq_names[s]))]
        if field == "death_anim":
            pool = [s for s in pool if death_ok(s)]
        if field == "defend_anim":  # "_hit" seqs that are attacks are not blocks
            pool = [s for s in pool if not ROLE["attack_anim"].search(seq_names[s])]
        if not pool: return None
        fams = {re.split(r"_(?:ready|walk|stand|idle)", seq_names.get(x, ""))[0] for x in (ready, walk)} - {""}
        want = words(npc) | words(npcs[npc_ids[npc]][0])
        hint = set().union(*(words(f) for f in fams)) if fams else set()

        def score(s):
            n = seq_names[s]
            return (any(n.startswith(f + "_") for f in fams), len(words(n) & hint), len(words(n) & want), -s)

        best = max(pool, key=score)
        sc = score(best)
        families = {ROLE[field].split(seq_names[s])[0] for s in pool}
        return best if (sc[0] or sc[1] or sc[2] or len(families) == 1) else None

    rows, errors, warns = [], 0, 0
    counts = defaultdict(int)
    edits = defaultdict(dict)  # npc -> field -> new seq id (None = remove)
    for npc in sorted(set(config) | scope):
        nid = npc_ids.get(npc)
        if nid is None or nid not in npcs: continue
        display, ready, walk, ops, _, _ = npcs[nid]
        ref = ready if ready != -1 else walk
        skel = seqs.get(ref, ("", -1))[1]
        have = config.get(npc, (None, {}))[1]
        attackable = is_attackable(ops, bool(parents.get(npc, set()) & spawned))
        in_scope = npc in scope
        fixed_here = False
        for field in FIELDS:
            explicit = field in have
            if explicit:
                sid = have[field]
            elif attackable and field in DEFAULTS:
                sid = seq_ids[DEFAULTS[field]]
            else:
                continue
            kind, sk, ticks = seqs.get(sid, ("missing", -1, 0))
            if skel < 0:
                counts["no_ref_skeleton"] += 1; continue
            if kind == "none":
                rows.append((npc, field, "WARN", "seq has no frames", seq_names.get(sid, sid), "", "")); warns += 1
                continue
            bad_len = field == "death_anim" and not death_ok(sid)
            if bad_len: counts["death_bad_length"] += 1
            if (sk == skel or (not explicit and skel == human)) and not bad_len:
                counts["ok"] += 1; continue
            if not explicit and not in_scope:
                counts["default_out_of_scope"] += 1; continue
            new = pick(npc, field, skel, ready, walk)
            # No block seq on this rig: its own ready (else walk) seq holds the pose instead of the
            # human block tearing it (Giant Mole, 2026-12-06: human_unarmedblock on every hit taken).
            if new is None and field == "defend_anim" and not explicit and ref in seq_names:
                new = ref
            if (npc, field) in allow or (npc, "*") in allow:
                counts["allowlisted"] += 1; continue
            if new is not None:
                action = f"fix -> {seq_names[new]} ({new})"; edits[npc][field] = new; fixed_here = True
                counts["fixed"] += 1
            elif explicit:
                action = "remove" + (" (human default left)" if field in DEFAULTS else "")
                edits[npc][field] = None; counts["removed"] += 1
            else:
                action = UNRESOLVED; counts["unresolved"] += 1
            level = "FIXED" if a.fix and action != UNRESOLVED else "ERROR"
            if level == "ERROR": errors += 1
            rows.append((npc, field, level, "config" if explicit else "default",
                         f"{seq_names.get(sid, sid)} (skel {sk}, {ticks} ticks)",
                         f"{seq_names.get(ref, ref)} (skel {skel})", action))
        if fixed_here and "defend_anim" not in have:
            new = pick(npc, "defend_anim", skel, ready, walk)
            if new is not None:
                edits[npc]["defend_anim"] = new; counts["defend_filled"] += 1
                rows.append((npc, "defend_anim", "FIXED" if a.fix else "INFO", "missing", "", "",
                             f"fill -> {seq_names[new]} ({new})"))

    if a.fix and edits:
        examine = {n: m.group(1) for n, (i, _) in config.items()
                   if (m := re.search(r"^examine = ('.*')$", blocks[i], re.M))}
        for npc, ch in edits.items():
            if npc in config:
                i = config[npc][0]
                blk = blocks[i].rstrip("\n") + "\n"
                for field, new in ch.items():
                    line = "" if new is None else f"{field} = {new}\n"
                    if re.search(rf"^{field} = ", blk, re.M):
                        blk = re.sub(rf"^{field} = -?\d+\n", line, blk, flags=re.M)
                    else:
                        blk += line
                blocks[i] = blk.rstrip("\n") + "\n\n"
                continue
            ex = next((examine[r] for r in sorted(relatives.get(npc, ())) if r in examine), None)
            desc = npcs[npc_ids[npc]][5]
            if ex is None and desc and '"' not in desc: ex = f"'{desc}'" if "'" not in desc else f'"{desc}"'
            add = "".join(f"{f} = {v}\n" for f, v in ch.items() if v is not None)
            if not add: continue
            blocks.append(f"\nnpc = '{npc}'\n" + (f"examine = {ex}\n" if ex else "") + f"{add}\n")
        open(ENRICHER, "w", encoding="utf-8", newline="\n").write("[[config]]".join(blocks).rstrip("\n") + "\n")

    # Seqs played outside the npc's own params (Giant Mole / KBD, 2026-12-06): boss spec anims
    # (content/bosses/specs: *anim keys, every [npc] main/variant) and the dragonfire breath seq
    # (Dragonfire.kt DragonfireSeqs, every dragonfire.tsv npc). Each must be on the npc's rig.
    extra = []
    spec_dir = os.path.join(ROOT, "content", "bosses", "specs")
    for fn in sorted(os.listdir(spec_dir)) if os.path.isdir(spec_dir) else []:
        if not fn.endswith(".toml") or fn == "schema.toml": continue
        text = open(os.path.join(spec_dir, fn), encoding="utf-8").read()
        m = re.search(r'^main = "([^"]+)"', text, re.M)
        if not m: continue
        who = [m.group(1)]
        v = re.search(r'^variants = \[([^\]]*)\]', text, re.M)
        if v: who += re.findall(r'"([^"]+)"', v.group(1))
        for key, seq in re.findall(r'^(\w*anim\w*) = "([^"]+)"', text, re.M):
            if "spotanim" in key: continue
            extra += [(n, seq, "spec " + fn) for n in who]
        for row in stale_death_ticks(fn, text, who[0], config, seqs, seq_ids, seq_names):
            rows.append(row); errors += 1
    df_kt = os.path.join(ROOT, "api/combat/combat-scripts/src/main/kotlin/org/rsmod/api/combat/Dragonfire.kt")
    df_tsv = os.path.join(ROOT, "api/combat/combat-scripts/src/main/resources/org/rsmod/api/combat/scripts/dragonfire.tsv")
    if os.path.isfile(df_kt) and os.path.isfile(df_tsv):
        blk = re.search(r"object DragonfireSeqs[^{]*\{(.*?)\n\}", open(df_kt, encoding="utf-8").read(), re.S)
        breaths = re.findall(r'find\("([^"]+)"\)', blk.group(1)) if blk else []
        for line in open(df_tsv, encoding="utf-8"):
            if line.startswith("#") or not line.strip(): continue
            extra += [(line.split()[0], seq, "Dragonfire.kt") for seq in breaths]
    for npc, seq, where in extra:
        nid, sid = npc_ids.get(npc), seq_ids.get(seq)
        if nid is None or nid not in npcs: continue
        _, ready, walk, _, _, _ = npcs[nid]
        ref = ready if ready != -1 else walk
        skel = seqs.get(ref, ("", -1))[1]
        if skel < 0: counts["no_ref_skeleton"] += 1; continue
        if sid is None:
            rows.append((npc, where, "ERROR", "played", f"{seq} (no such seq)", "", "")); errors += 1; continue
        kind, sk, ticks = seqs.get(sid, ("missing", -1, 0))
        if sk == skel or (npc, "*") in allow: counts["played_ok"] += 1; continue
        rows.append((npc, where, "ERROR", "played", f"{seq} (skel {sk})", f"{seq_names.get(ref, ref)} (skel {skel})",
                     "use a seq on the npc's rig")); errors += 1

    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, "npc_anim_skeletons.tsv"), "w", encoding="utf-8", newline="\n") as w:
        w.write("npc\tfield\tlevel\tsource\tseq\tready\taction\n")
        for r in rows: w.write("\t".join(map(str, r)) + "\n")
    for r in rows:
        if r[2] == "ERROR": print("\t".join(map(str, r)))
    print("counts", dict(sorted(counts.items())))
    print(f"npc-anim-skeletons: {errors} errors, {warns} warns")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
