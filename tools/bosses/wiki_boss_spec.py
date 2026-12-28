#!/usr/bin/env python3
"""Fill a boss spec's [wiki]/[cache] keys from the OSRS Wiki infobox + cache symbols.

    wiki_boss_spec.py <wiki-cache dir> <symbols dir> <spec.toml> [--version N] [--check] [--offline|--snapshot]
    (CI: wiki_boss_spec.py - .data/symbols content/bosses/specs/*.toml --check --offline)

Key ownership and allowed values come from specs/schema.toml (next to the spec): only keys with
source = wiki|cache are rewritten; an unknown section, key or enum value fails (exit 1).
--check writes nothing and fails if the spec differs from the importer's output (drift check).

Reads <wiki-cache>/<wiki_page>.wiki (fetch with ?action=raw first; nothing is downloaded here),
picks Infobox Monster version N (default: the one whose id matches [npc].main, else the first),
and rewrites only importer-owned keys: display, kc_key, [npc] size/respawn_ticks/aggressive,
all of [stats.normal], and max_hit/speed/style of the first [[attacks]] entry. Every other line
(person keys, comments, specials, arena) is kept byte for byte. Unknown npc/seq names are reported.
"""
import os
import re
import sys
import tomllib

STAT_KEYS = {
    "hitpoints": "hitpoints", "att": "attack", "str": "strength", "def": "defence", "mage": "magic",
    "range": "ranged", "attbns": "attack_bonus", "strbns": "strength_bonus", "amagic": "magic_bonus",
    "arange": "ranged_bonus", "dstab": "def_stab", "dslash": "def_slash", "dcrush": "def_crush",
    "dmagic": "def_magic", "dlight": "def_light", "dstandard": "def_standard", "dheavy": "def_heavy",
}
STYLE = {"crush": "melee_crush", "slash": "melee_slash", "stab": "melee_stab", "magic": "magic",
         "ranged": "ranged", "dragonfire": "dragonfire", "typeless": "typeless"}


def infobox(text, npc=None):
    """The page's Infobox Monster as a dict. A page with one infobox per form (Koschei the deathless: four, each
    with its own `id`) gives the one whose `id` names [npc]; with none of them naming it, the first."""
    boxes = []
    for m in re.finditer(r"\{\{Infobox Monster(.*?)\n\}\}", text, re.S):
        out = {}
        for line in m.group(1).split("\n"):
            mm = re.match(r"\|\s*([\w ]+?)\s*=\s*(.*)$", line)
            if mm: out[mm.group(1).strip()] = mm.group(2).strip()
        boxes.append(out)
    if not boxes: sys.exit("no Infobox Monster")
    for box in boxes:
        if npc and npc in re.findall(r"\d+", box.get("id", "")): return box
    return boxes[0]


def first_style(text):
    """The first listed attack style ("[[Melee]], [[Ranged]]" -> None: melee has no subtype;
    "[[Ranged]], [[Ranged magic]]" -> ranged): the earliest STYLE word in the first entry."""
    first = re.split(r"[,;]|<br */?>", text)[0].replace("[", "").replace("]", "").lower()
    # "[[Ranged magic]]" (Chaos Fanatic) is magic cast from range, not ranged.
    first = first.replace("ranged magic", "magic")
    hits = [(m.start(), v) for k, v in STYLE.items() for m in [re.search(r"\b" + k + r"\b", first)] if m]
    return min(hits)[1] if hits else None


def style_category(style):
    return "melee" if style and style.startswith("melee") else style


def style_like(text, current):
    """With several Wiki styles ("[[Crush]], [[Magic]]") the first [[attacks]] entry may be any of them: the one
    of [current]'s category, else the first."""
    styles = [first_style(x) for x in re.split(r"[,;]|<br */?>", text)]
    same = [s for s in styles if s and style_category(s) == style_category(current)]
    return same[0] if same else first_style(text)


CATEGORY_WORDS = (("melee", "melee"), ("crush", "melee"), ("slash", "melee"), ("stab", "melee"),
                  ("dragonfire", "dragonfire"), ("ranged", "ranged"), ("magic", "magic"))


def labelled_max_hits(text):
    """ "30 ([[Magic]]), 32 ([[Melee]]), 120 (Dragonfire Bomb/Special)" -> {magic: 30, melee: 32}.
    Labels naming a special ("Special", "Bomb/Special", "special attack") are skipped; the first
    value per category wins."""
    out = {}
    # "7x2 (Magic)" (Karamel), "12×2 (Ranged)" (Dagannoth mother): two hits of 7, of 12.
    for val, label in re.findall(r"(\d+)(?:[x×]\d+)?\s*\(([^)]*)\)", text):
        label = label.replace("[", "").replace("]", "").strip().lower()
        cats = [next((c for k, c in CATEGORY_WORDS if re.search(r"\b" + k + r"\b", part)), None) for part in label.split("/")]
        # "20x2 (ranged/magic)" (Gelatinnoth Mother) is one value for both; "Bomb/Special" is neither.
        if "special" in label or None in cats: continue
        for cat in cats: out.setdefault(cat, int(val))
    return out


# An Infobox's max hit is given per attack style: a typeless hit (a poison pool, a lightning bolt) has none to compare.
TYPELESS = ("typeless",)


def form_max_hit(box, version, labels, style, current, where, unread):
    """A `when` form's attack, read from that form's own Infobox version (never a silent skip), or None:
    - labels by style ("72 ([[Ranged]]), 79 ([[Magic]])"): the attack style's value; none for it is red;
    - one number for one style ("34"): that number;
    - numbers the style can't be pinned to (one for "Slash, Magic", or "35 (default), 52 (empowered)"): the attack
      may hit no more than the highest of them; more is red;
    - no number at all: red."""
    text = pick(box, "max hit", version)
    said = text.strip() or "none"
    if labels:
        value = labels.get(style_category(style))
        if value is None:
            unread.append(f"{where} ({style}): the Infobox's version {version} gives no max hit for it ({said})")
        return value
    values = [int(v) for v in re.findall(r"(\d+)(?:[x×]\d+)?", text.replace(",", " "))]
    styles = [x for x in re.split(r"[,;]|<br */?>", pick(box, "attack style", version)) if x.strip()]
    if not values:
        unread.append(f"{where} ({style}): the Infobox's version {version} gives no max hit for it ({said})")
        return None
    if len(values) == 1 and len(styles) <= 1:
        return values[0]
    if num(current) is not None and num(current) > max(values):
        unread.append(f"{where} ({style}): {current} is above the Infobox's version {version} highest ({said})")
    return None


def pick(box, key, n):
    return box.get(f"{key}{n}") or box.get(key) or ""


def npc_id(path, spec):
    """The cache id of the spec's [npc] main, or None."""
    return npc_id_of(path, tomllib.loads(spec).get("npc", {}).get("main"))


def npc_id_of(path, name):
    """The cache id of the npc [name], or None."""
    with open(path, encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 2 and parts[1] == name: return parts[0]
    return None


def attack_versions(box, spec, sym_path, default):
    """Per [[attacks]] entry, in order: the Infobox version of its `when` form (an attack only while the boss shows
    that npc, e.g. the Phantom Muspah's shielded form), else [default]."""
    out = []
    for attack in tomllib.loads(spec).get("attacks", []):
        when = attack.get("when")
        v = version_of(box, npc_id_of(sym_path, when)) if when else ""
        out.append(v or default)
    return out


def version_of(box, npc):
    """The version whose ids ("id3 = 1607", "id1 = 1605,1603") name this npc; "" if none does."""
    for k, v in box.items():
        if re.fullmatch(r"id\d+", k) and npc in re.findall(r"\d+", v): return k[2:]
    return ""


def num(v):
    m = re.search(r"-?\d+", v.replace(",", ""))
    return int(m.group(0)) if m else None


def syms(path):
    out = set()
    with open(path, encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 2: out.add(parts[1])
    return out


def validate(spec_text, schema):
    """Unknown sections/keys/enum values -> list of errors."""
    data = tomllib.loads(spec_text)
    errs = []

    def check(section, table, where):
        defs = schema.get(section)
        if defs is None: errs.append(f"unknown section [{where}]"); return
        for k, v in table.items():
            if isinstance(v, dict) and f"{section}.{k}" in schema and section != "top":
                continue
            d = defs.get(k)
            if d is None: errs.append(f"unknown key {where}.{k}"); continue
            vals = d.get("values")
            if d["type"] == "enum" and v not in vals: errs.append(f"{where}.{k}: '{v}' not in {vals}")
            if d["type"] == "enum_list":
                errs.extend([f"{where}.{k}: '{x}' not in {vals}" for x in v if x not in vals])
            if d["type"] == "table" and "keys" in d:
                errs.extend([f"{where}.{k}: unknown key '{x}'" for x in v if x not in d["keys"]])
            if d["type"] == "tables":
                for i, t in enumerate(v): check(d["section"], t, f"{where}.{k}[{i}]")

    top = {k: v for k, v in data.items() if not isinstance(v, (dict, list)) or k in ("hooks",)}
    check("top", top, "top")
    for k, v in data.items():
        if k in top: continue
        if isinstance(v, list):
            for i, t in enumerate(v): check(f"{k}[]", t, f"{k}[{i}]")
        elif k == "stats":
            for sub, t in v.items(): check(f"stats.{sub}", t, f"stats.{sub}")
        else:
            check(k, v, k)
    if data.get("quest_boss"):
        there = set(data) | {f"stats.{k}" for k in data.get("stats", {})}
        errs += [f"{k} does nothing for a quest_boss" for k in LISTED_BOSS_ONLY if k in there]
    else:
        errs += [f"missing {k}" for k in ("index", "kc_key") if k not in data]
    for s in data.get("specials", []):
        if ("effect" in s or "params" in s) == ("effects" in s):
            errs.append(f"special '{s.get('name')}': either effect (with params) or effects")
    return errs


# What only the toolkit and the arenas read (BossSpecLoader.validate has the same list).
LISTED_BOSS_ONLY = ("index", "kc_key", "hooks", "phases", "arena", "drops", "tips", "stats.story", "stats.hard", "stats.solo", "top_damage_reward")


def owned(schema):
    """(spec section, key) pairs the importer may rewrite."""
    out = set()
    for sec, defs in schema.items():
        name = "" if sec == "top" else sec.removesuffix("[]")
        for k, d in defs.items():
            if d.get("source") in ("wiki", "cache"): out.add((name, k))
    return out


def main():
    argv = sys.argv[1:]
    skip = {argv.index("--version") + 1} if "--version" in argv else set()
    args = [a for i, a in enumerate(argv) if not a.startswith("--") and i not in skip]
    if len(args) != 3: sys.exit(__doc__)
    wiki_dir, sym_dir, spec_path = args
    version = None
    if "--version" in sys.argv: version = sys.argv[sys.argv.index("--version") + 1]
    spec = open(spec_path, encoding="utf-8").read()
    schema = tomllib.load(open(os.path.join(os.path.dirname(spec_path), "schema.toml"), "rb"))
    errs = validate(spec, schema)
    if errs: sys.exit("schema errors:\n  " + "\n  ".join(errs))
    own = owned(schema)
    page = re.search(r'^wiki_page\s*=\s*"([^"]+)"', spec, re.M).group(1)
    # --offline: read the committed infobox snapshot (CI gate, deterministic). Otherwise read the
    # local wiki-cache page; --snapshot also refreshes the committed snapshot from it.
    snap_dir = os.path.join(os.path.dirname(os.path.abspath(__file__)), "wiki_snapshot")
    snap = os.path.join(snap_dir, page + ".infobox")
    if "--offline" in sys.argv:
        text = open(snap, encoding="utf-8").read()
    else:
        text = open(os.path.join(wiki_dir, page + ".wiki"), encoding="utf-8").read()
        if "--snapshot" in sys.argv:
            boxes = [m.group(0) for m in re.finditer(r"\{\{Infobox Monster.*?\n\}\}", text, re.S)]
            os.makedirs(snap_dir, exist_ok=True)
            open(snap, "w", encoding="utf-8", newline="\n").write("\n".join(boxes) + "\n")
    main_id = npc_id(os.path.join(sym_dir, "npc.sym"), spec)
    box = infobox(text, main_id)
    n = version or version_of(box, main_id)
    if not n and any(re.fullmatch(r"id\d+", k) for k in box):
        n = "1"
        print(f"{os.path.basename(spec_path)}: none of the Wiki's versions has the id of [npc] main: version 1 is used")
    name = pick(box, "name", n) or page.replace("_", " ")
    style = first_style(pick(box, "attack style", n))
    max_hit_text = pick(box, "max hit", n)
    labelled = labelled_max_hits(max_hit_text)
    # An unlabelled max hit with several attack styles ("Slash, Magic": Vet'ion's 44 is his
    # lightning, his Slash shield bash is 35) can't be pinned to the first [[attacks]] entry.
    several_styles = len([x for x in re.split(r"[,;]|<br */?>", pick(box, "attack style", n)) if x.strip()]) > 1

    values = {
        ("", "display"): f'"{name}"',
        ("", "kc_key"): f'"{name.lower()}"',
        ("npc", "size"): num(pick(box, "size", n)),
        ("npc", "respawn_ticks"): num(pick(box, "respawn", n)),
        ("npc", "aggressive"): "true" if pick(box, "aggressive", n).lower().startswith("yes") else "false",
        ("attacks", "max_hit"): None if labelled or several_styles else num(max_hit_text),
        ("attacks", "speed"): num(pick(box, "attack speed", n)),
        ("attacks", "style"): f'"{style}"' if style else None,
    }
    for wk, sk in STAT_KEYS.items():
        values[("stats.normal", sk)] = num(pick(box, wk, n))

    # A `when` form's own max hits (its Infobox version): labelled by style, as the boss's.
    versions = attack_versions(box, spec, os.path.join(sym_dir, "npc.sym"), n)
    labelled_by_attack = [labelled if v == n else labelled_max_hits(pick(box, "max hit", v)) for v in versions]
    out, section, first_attack_done, changed, unread = [], "", False, [], []
    cur_style = None
    attack_index = -1
    for line in spec.split("\n"):
        h = re.match(r"^\s*\[\[?([\w.]+)\]\]?", line)
        if h:
            if section == "attacks": first_attack_done = True
            section = h.group(1)
            cur_style = None
            if line.strip() == "[[attacks]]": attack_index += 1
        kv = re.match(r"^(\s*)(\w+)(\s*=\s*)([^#]*?)(\s*(#.*)?)$", line)
        if kv and not h:
            key = (section, kv.group(2))
            value = values.get(key)
            # Multi-style infoboxes ("30 (Magic), 32 (Melee)"): every attack's max_hit comes from
            # the value labelled with its style's category.
            own_version = versions[attack_index] if 0 <= attack_index < len(versions) else n
            if key == ("attacks", "max_hit") and own_version != n and cur_style not in TYPELESS:
                value = form_max_hit(box, own_version, labelled_by_attack[attack_index], cur_style,
                                     kv.group(4).strip(), f"attacks.max_hit of [[attacks]] {attack_index + 1}", unread)
            elif key == ("attacks", "max_hit") and labelled:
                value = labelled.get(style_category(cur_style))
            elif key == ("attacks", "style") and not first_attack_done and style:
                value = f'"{style_like(pick(box, "attack style", n), kv.group(4).strip().strip(chr(34)))}"'
            elif section == "attacks" and first_attack_done:
                key = None
            if key in own and value is not None:
                new = str(value)
                if kv.group(4).strip() != new:
                    changed.append(f"{section or 'top'}.{kv.group(2)}: {kv.group(4).strip()} -> {new}")
                line = f"{kv.group(1)}{kv.group(2)}{kv.group(3)}{new}{kv.group(5)}"
            if section == "attacks" and kv.group(2) == "style":
                cur_style = line.split("=", 1)[1].split("#")[0].strip().strip('"')
        out.append(line)
    if unread:
        sys.exit(f"{os.path.basename(spec_path)}: a form's max hit the Wiki doesn't give:\n  " + "\n  ".join(unread))
    # Estimates ([estimates], source = estimate): live runs report any whose probe now matches.
    if "--offline" not in sys.argv:
        page_text = open(os.path.join(wiki_dir, page + ".wiki"), encoding="utf-8").read()
        for k, d in schema.get("estimates", {}).items():
            if re.search(r"^\s*" + k + r"\s*=", spec, re.M) and d.get("probe") and re.search(d["probe"], page_text):
                print(f"{os.path.basename(spec_path)}: estimates.{k}: the Wiki may now give this number (probe matched)")
    if "--check" in sys.argv:
        if changed:
            sys.exit(f"{os.path.basename(spec_path)}: drift from the Wiki:\n  " + "\n  ".join(changed))
    else:
        open(spec_path, "w", encoding="utf-8", newline="\n").write("\n".join(out))

    # Cache check: every quoted npc/seq name in the spec must exist.
    npcs, seqs = syms(os.path.join(sym_dir, "npc.sym")), syms(os.path.join(sym_dir, "seq.sym"))
    missing = []
    for m in re.finditer(r'^\s*(main|anim|out_anim|in_anim|telegraph_anim)\s*=\s*"([^"]+)"', spec, re.M):
        pool = npcs if m.group(1) == "main" else seqs
        if m.group(2) not in pool: missing.append(f"{m.group(1)}={m.group(2)}")
    print(f"{os.path.basename(spec_path)}: {len(changed)} changed" + "".join(f"\n  {c}" for c in changed))
    if missing:
        print("missing from cache symbols: " + ", ".join(missing)); sys.exit(1)


if __name__ == "__main__":
    main()
