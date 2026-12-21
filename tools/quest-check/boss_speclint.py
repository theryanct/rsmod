"""Boss specs' attack rules without a boot: BossAttackRules.problems over content/bosses/specs/*.toml.

    boss_speclint.py [spec.toml ...]     (default: every spec but schema.toml)

The game checks each spec when it starts (BossSpecAttacks.check), so a rule broken in a spec made every in-game test of a
CI run fail at boot, and nothing said so before the push (run 50686804857: `accuracy = true` on a melee hit). This is the
same check, in Python: the same rules and the same words as content/bosses/.../toolkit/BossAttackRules.kt, the spec read
as BossSpecLoader.parse reads it. Not here: the names that need the game cache (objs, seqs, stats, spotanims) and the
hooks a quest registers; those stay at boot.

boss_speclint_test.py keeps the two in step: every problem text BossAttackRules.kt can give is one this file gives.
Exit 1 with one line per problem; else one summary line.
"""
import glob
import os
import sys
import tomllib

SPECS = "content/bosses/specs"
RULES_KT = "content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossAttackRules.kt"

SCENE_TICKS = "scene_ticks"
EVERY_TICKS = "every_ticks"
ONCE = "once"  # BossAttackOrders.ONCE
BESIDE_EFFECTS = {"stat_drain", "energy_drain", "special_energy_drain"}
PRAYERS = ["melee", "ranged", "magic"]
HIT_KEYS = {"style", "max_hit", "delay", "always_max", "accuracy", "through_prayer"}
PARAMS = {
    "hits": {"hits", "lands_one_in", "as_attack"},
    "hook": {"name"},
    "dragonfire": set(),
    "charge": {"anim", "tiles", "damage", "damage_percent", "repeats"},
    "aoe_tiles": {"anim", "damage", "damage_percent", "repeats"},
    "aoe_target": {"anim", "count", "spread", "radius", "land_ticks", "tile_spotanim", "damage", "damage_percent", "repeats"},
    "stat_drain": {"stat", "stats", "amount", "percent", "percent_left", "down_to_percent", "only_above", "unless_lowered", "message"},
    "energy_drain": {"percent", "message"},
    "special_energy_drain": {"percent", "message"},
    "freeze": {"ticks", "immunity_ticks", "stop_player", "message"},
    "knockback": {"tiles", "stun_ticks", "anim", "message"},
}
NEEDS_ONE_OF = {
    "stat_drain": ["amount", "percent", "percent_left", "down_to_percent"],
    "energy_drain": ["percent"],
    "special_energy_drain": ["percent"],
    "freeze": ["ticks"],
    "knockback": ["tiles", "stun_ticks"],
}
DELAYED_EFFECTS = {"charge", "aoe_tiles", "aoe_target"}
DELAYED_TRIGGERS = {"after_attacks", "first_after", "cycle"}
FOLLOWING_TRIGGERS = {"on_attack_percent", "needs_damage", "needs_hit"}
NEW_WITH_ATTACKS = {"hits", "special_energy_drain", "hook", "dragonfire", "knockback"}
FOLLOWING_EFFECTS = {
    "stat_drain", "energy_drain", "special_energy_drain", "heal_by_damage", "freeze", "player_teleport", "unequip", "hook",
    "knockback",
}
IMMEDIATE_EFFECTS = (FOLLOWING_EFFECTS - {"heal_by_damage"}) | {"hits", "dragonfire"}
EVERY_ATTACK = "every_attack"  # BossAttackOrders.EVERY_ATTACK


def is_num(v):
    return isinstance(v, (int, float)) and not isinstance(v, bool)


def number(params, key):
    v = params.get(key)
    return int(v) if is_num(v) else None


def rng(params, key):
    """`[lo, hi]` as a pair, or None if it isn't that."""
    ends = params.get(key)
    if not isinstance(ends, list) or not all(is_num(x) for x in ends): return None
    ends = [int(x) for x in ends]
    return (ends[0], ends[1]) if len(ends) == 2 and 0 <= ends[0] <= ends[1] else None


def kt_set(keys):
    """A set as Kotlin prints it in a message: `[a, b]`."""
    return "[" + ", ".join(keys) + "]"


def table(d, k):
    v = d.get(k)
    return v if isinstance(v, dict) else {}


def tables(d, k):
    v = d.get(k)
    return v if isinstance(v, list) else []


class Spec:
    """What BossAttackRules reads of a spec, as BossSpecLoader.parse reads it."""

    def __init__(self, data):
        npc = table(data, "npc")
        self.key = data.get("key", "?")
        self.quest_boss = data.get("quest_boss") is True
        self.main = npc.get("main")
        self.variants = list(npc.get("variants") or [])
        self.from_afar = npc.get("from_afar") if isinstance(npc.get("from_afar"), str) else None
        self.form_ticks = number(npc, "form_ticks")
        self.form_damage = number(npc, "form_damage")
        self.last_blow_back_to = number(npc, "last_blow_back_to")
        self.aggressive = npc.get("aggressive") is True
        self.stands_until_moved = npc.get("stands_until_moved") is True
        self.gives_up_at = number(npc, "gives_up_at")
        self.sight = number(npc, "sight")
        self.starts_itself = data.get("starts_itself") is True
        self.hurt_by = [str(x) for x in npc.get("hurt_by") or []]
        self.normal = table(table(data, "stats"), "normal")
        self.attacks = [Attack(a) for a in tables(data, "attacks")]
        self.specials = [Special(s) for s in tables(data, "specials")]
        self.forms = [(f.get("npc"), [str(x) for x in f.get("hurt_by") or []]) for f in tables(data, "forms")]
        self.by_distance = any(a.distance is not None for a in self.attacks)


class Attack:
    def __init__(self, a):
        def s(k): return a.get(k) if isinstance(a.get(k), str) else None
        self.name = a.get("name")
        self.style = a.get("style") or ""
        self.max_hit = number(a, "max_hit") or 0
        self.range = number(a, "range") if number(a, "range") is not None else 1
        self.projectile = s("projectile")
        self.when_form = s("when")
        self.special = s("special")
        self.cooldown_attacks = number(a, "cooldown_attacks") or 0
        self.distance = s("distance")
        self.miss_spotanim = s("miss_spotanim")
        self.when_prayer = s("when_prayer")
        self.unless_prayer = s("unless_prayer")
        self.melee_reach = number(a, "melee_reach")


class Special:
    def __init__(self, s):
        self.name = s.get("name")
        own = tables(s, "effects") or [s]
        self.effects = [(e.get("effect"), table(e, "params")) for e in own]
        self.trigger = table(s, "trigger")
        self.telegraph_anim = s.get("telegraph_anim") if isinstance(s.get("telegraph_anim"), str) else None
        self.telegraph_text = s.get("telegraph_text") if isinstance(s.get("telegraph_text"), str) else None
        self.telegraph_ticks = number(s, "telegraph_ticks") or 0
        self.immediate = s.get("immediate") is True
        self.unless_worn = [str(x) for x in s.get("unless_worn") or []]

    @property
    def effect(self):
        return self.effects[0][0]

    @property
    def params(self):
        return self.effects[0][1] if len(self.effects) == 1 else {}


def reaches(attack, close):
    # BossAttackRules.reaches with nobody measured (tilesWhen): 1 next to the player, else out of any melee_reach.
    if attack.melee_reach is not None: return close and 1 <= attack.melee_reach
    up_close = attack.style.startswith("melee") or attack.range <= 1 or attack.distance == "near"
    return attack.distance != "far" if close else not up_close


def suits(attack, prays):
    return (attack.when_prayer is None or prays(attack.when_prayer)) and (attack.unless_prayer is None or not prays(attack.unless_prayer))


def hit_type(style):
    if style.startswith("melee"): return "melee"
    return style if style in ("ranged", "magic", "typeless") else None


def follows_attack(special):
    return "on_attack_percent" in special.trigger and special.effect != "pierce"


def problems(spec):
    out = []
    for special in spec.specials:
        out += [f"special {special.name}: {p}" for p in special_problems(spec, special)]
    for attack in spec.attacks:
        special = next((s for s in spec.specials if s.name == attack.special), None)
        if spec.quest_boss and special is not None and not special.immediate:
            out.append(f"attack {attack.name}: its special {special.name} isn't immediate, and the boss engine doesn't run a quest_boss")
        if not reaches(attack, True) and not reaches(attack, False):
            out.append(f"attack {attack.name}: can never be used (distance far needs a range above 1 and no melee style)")
        breathes = special is not None and any(e == "dragonfire" for e, _ in special.effects)
        if breathes and attack.style != "dragonfire": out.append(f"attack {attack.name}: the effect dragonfire needs style dragonfire")
        if spec.quest_boss and attack.style == "dragonfire" and not breathes:
            out.append(f"attack {attack.name}: style dragonfire needs a special with the effect dragonfire")
        if attack.miss_spotanim is not None and not (special and any(e == "hits" for e, _ in special.effects)):
            out.append(f"attack {attack.name}: miss_spotanim is for a special's hits")
    if spec.by_distance and not any(reaches(a, True) for a in spec.attacks): out.append("no attack for next to the player")
    if spec.from_afar is not None: out += from_afar_problems(spec)
    if spec.stands_until_moved and spec.from_afar != EVERY_ATTACK:
        out.append("stands_until_moved needs from_afar = every_attack: he would stand there and do nothing")
    for attack in spec.attacks:
        if attack.melee_reach is not None: out += melee_reach_problems(spec, attack)
    out += prayer_problems(spec)
    out += form_problems(spec)
    out += last_blow_problems(spec)
    out += gives_up_problems(spec)
    if spec.hurt_by:
        if not spec.quest_boss: out.append("hurt_by needs a quest_boss: the boss engine doesn't read it")
        if spec.forms: out.append("hurt_by under [npc] can't go with [[forms]], which have their own")
    if spec.starts_itself and not spec.quest_boss: out.append("starts_itself needs a quest_boss: the boss engine starts the others")
    if spec.sight is not None:
        if not spec.quest_boss: out.append("sight needs a quest_boss: the boss engine doesn't read it")
        if not spec.aggressive: out.append("sight needs aggressive = true")
        if spec.sight < 1: out.append("sight is a number of tiles from 1")
    return out


def melee_reach_problems(spec, attack):
    out = []
    reach = attack.melee_reach
    if not attack.style.startswith("melee"): out.append("melee_reach is for a melee style")
    if reach < 2: out.append("melee_reach is a number from 2")
    if attack.distance is not None or attack.special is not None: out.append("melee_reach can't go with distance or special")
    if spec.from_afar != EVERY_ATTACK:
        out.append("melee_reach needs from_afar = every_attack: otherwise he only stops next to the player")
    elif not any(reaches(a, False) and a.range >= reach for a in spec.attacks):
        out.append("melee_reach is further than he attacks from afar")
    return [f"attack {attack.name}: {p}" for p in out]


def gives_up_problems(spec):
    at = spec.gives_up_at
    if at is None: return []
    out = []
    full = number(spec.normal, "hitpoints")
    if not spec.quest_boss: out.append("gives_up_at needs a quest_boss: the boss engine doesn't read it")
    if at < 1 or (full is not None and at >= full): out.append("gives_up_at is a number from 1 to below his hitpoints")
    if spec.forms: out.append("gives_up_at can't go with [[forms]]")
    if spec.last_blow_back_to is not None: out.append("gives_up_at can't go with last_blow_back_to")
    return out


def prayer_problems(spec):
    if not any(a.when_prayer is not None or a.unless_prayer is not None for a in spec.attacks): return []
    out = []
    for close in (True, False):
        possible = [a for a in spec.attacks if reaches(a, close)]
        if not possible: continue
        for prayer in [None] + PRAYERS:
            if any(suits(a, lambda p: p == prayer) for a in possible): continue
            against = f"Protect from {prayer}" if prayer else "no prayer"
            out.append(f"no attack {'next to the player' if close else 'from afar'} against {against}")
    for attack in spec.attacks:
        if attack.when_prayer is not None and attack.when_prayer == attack.unless_prayer:
            out.append(f"attack {attack.name}: when_prayer and unless_prayer rule each other out")
    return out


def last_blow_problems(spec):
    back = spec.last_blow_back_to
    if back is None: return []
    out = []
    full = number(spec.normal, "hitpoints")
    if not spec.quest_boss: out.append("last_blow_back_to needs a quest_boss: the boss engine doesn't read it")
    if back < 1 or (full is not None and back > full): out.append("last_blow_back_to is a number from 1 to his hitpoints")
    if spec.forms: out.append("last_blow_back_to can't go with [[forms]]")
    return out


def form_problems(spec):
    out = []
    ticks, damage = spec.form_ticks, spec.form_damage
    ring = [n for n, _ in spec.forms]
    if not ring:
        if ticks is not None or damage is not None: out.append("form_ticks and form_damage need [[forms]]")
        return out
    if not spec.quest_boss: out.append("[[forms]] need a quest_boss: the boss engine doesn't read them")
    distinct = list(dict.fromkeys(ring))
    if len(distinct) < 2: out.append("[[forms]] need at least two")
    if distinct != ring: out.append("[[forms]] name an npc twice")
    if ring[0] != spec.main: out.append("the first of the [[forms]] has to be main")
    if ticks is None and damage is None: out.append("[[forms]] never change without form_ticks or form_damage")
    if any(x < 1 for x in (ticks, damage) if x is not None): out.append("form_ticks and form_damage are numbers from 1")
    out += [f"form {n}: nothing hurts it (hurt_by)" for n, hurt in spec.forms if not hurt]
    if spec.variants: out.append("variants can't go with [[forms]], which name them all")
    if spec.from_afar is not None: out.append("from_afar can't go with [[forms]]")
    out += [f"attack {a.name}: when names none of the [[forms]]" for a in spec.attacks if a.when_form is not None and a.when_form not in ring]
    return out


def from_afar_problems(spec):
    out = []
    far = [a for a in spec.attacks if reaches(a, False)]
    if not spec.quest_boss: out.append("from_afar needs a quest_boss: the boss engine doesn't read it")
    if not far: out.append("from_afar, but no attack reaches from afar")
    if len({a.range for a in far}) > 1: out.append("from_afar needs one range for all attacks from afar")
    if spec.from_afar == ONCE:
        out += [f"attack {a.name}: from_afar once needs an immediate special" for a in far if a.special is None]
    if any(a.cooldown_attacks > 0 for a in spec.attacks): out.append("from_afar can't go with cooldown_attacks")
    for a in far:
        skips = any(s.name == a.special and s.params.get("skip_if_inv_full") is True for s in spec.specials)
        if a.when_form is not None or skips: out.append(f"attack {a.name}: from_afar needs attacks that are always possible")
    return out


def special_problems(spec, special):
    out = []
    names = [e for e, _ in special.effects]
    for effect, params in special.effects:
        if effect not in PARAMS: continue
        unknown = [k for k in params if k not in PARAMS[effect]]
        if unknown: out.append(f"effect {effect} has no param {kt_set(unknown)}")
        needed = NEEDS_ONE_OF.get(effect, [])
        if needed and not any((number(params, k) or 0) > 0 for k in needed):
            out.append(f"effect {effect} does nothing without {' or '.join(needed)}")
    if special.immediate:
        out += [f"effect {n} can't be immediate" for n in names if n not in IMMEDIATE_EFFECTS]
        if set(special.trigger) != {"passive"}: out.append("immediate needs trigger = { passive = true }")
        if special.telegraph_ticks > 0 or special.telegraph_anim is not None: out.append("immediate can't be announced (use the attack's anim)")
        if special.unless_worn: out.append("unless_worn needs on_attack_percent")
        attacks = [a for a in spec.attacks if a.special == special.name]
        if not attacks: out.append("immediate, but no attack names it")
        for effect, params in special.effects:
            if effect != "hits": continue
            for attack in attacks: out += hit_problems(attack, params)
    elif SCENE_TICKS in special.trigger:
        out += scene_problems(spec, special)
    elif spec.quest_boss and EVERY_TICKS in special.trigger:
        out += beside_problems(spec, special)
    elif follows_attack(special):
        out += [f"effect {n} can't follow an attack" for n in names if n not in FOLLOWING_EFFECTS]
        if spec.quest_boss:
            engine_only = [k for k in special.trigger if k not in FOLLOWING_TRIGGERS]
            if engine_only: out.append(f"trigger {kt_set(engine_only)} needs the boss engine, which doesn't run a quest_boss")
            if special.telegraph_ticks > 0 or special.telegraph_anim is not None or special.telegraph_text is not None:
                out.append("an effect that follows an attack can't be announced")
    else:
        if spec.quest_boss and "after_attacks" in special.trigger:
            out += delayed_problems(spec, special)
        elif spec.quest_boss:
            out.append("needs the boss engine, which doesn't run a quest_boss: use immediate, on_attack_percent or after_attacks")
        if len(names) != 1: out.append("several effects need immediate or on_attack_percent")
        out += [f"effect {n} needs immediate or on_attack_percent" for n in names if n in NEW_WITH_ATTACKS]
        if special.unless_worn: out.append("unless_worn needs on_attack_percent")
    return out


def scene_attack(special):
    class A: pass
    a = A()
    a.name, a.style, a.max_hit, a.range, a.projectile = special.name, "typeless", 0, 1, None
    return a


def hits_of(attack, params):
    out = []
    for hit in params.get("hits") or []:
        delay = number(hit, "delay")
        out.append({"delay": delay, "accuracy": hit.get("accuracy") is True})
    return out


def scene_problems(spec, special):
    out = []
    ticks = number(special.trigger, SCENE_TICKS)
    ticks = -1 if ticks is None else ticks
    if not spec.quest_boss: out.append("scene_ticks needs a quest_boss: the boss engine has no scenes")
    if ticks < 0: out.append("scene_ticks is a number from 0")
    if len(special.trigger) > 1: out.append("scene_ticks can't go with another trigger")
    if special.telegraph_ticks > 0 or special.telegraph_text is not None: out.append("a scene can't be announced (the quest can)")
    if special.unless_worn: out.append("unless_worn needs on_attack_percent")
    if any(a.special == special.name for a in spec.attacks): out.append("a scene can't be an attack too")
    for effect, params in special.effects:
        if effect not in IMMEDIATE_EFFECTS or effect == "dragonfire": out.append(f"effect {effect} can't be in a scene")
        if effect != "hits": continue
        out += hit_problems(scene_attack(special), params)
        hits = hits_of(scene_attack(special), params)
        if any((h["delay"] or 0) > ticks for h in hits): out.append("a hit lands after the scene")
        if any((h["delay"] or 0) < 1 for h in hits): out.append("a scene's hit needs a delay from 1")
        if "lands_one_in" in params or "as_attack" in params or any(h["accuracy"] for h in hits): out.append("a scene's hits just land")
    return out


def beside_problems(spec, special):
    out = []
    if (number(special.trigger, EVERY_TICKS) or 0) < 1: out.append("every_ticks is a number from 1")
    if len(special.trigger) > 1: out.append("every_ticks can't go with another trigger")
    if special.telegraph_ticks > 0 or special.telegraph_anim is not None or special.telegraph_text is not None: out.append("every_ticks can't be announced")
    if special.unless_worn: out.append("unless_worn needs on_attack_percent")
    if any(a.special == special.name for a in spec.attacks): out.append("every_ticks can't be an attack too")
    if spec.forms: out.append("every_ticks can't go with [[forms]]")
    out += [f"effect {e} can't come every_ticks" for e, _ in special.effects if e not in BESIDE_EFFECTS]
    return out


def delayed_problems(spec, special):
    out = []
    trigger, params = special.trigger, special.params
    out += [f"effect {e} can't come after_attacks" for e, _ in special.effects if e not in DELAYED_EFFECTS]
    engine_only = [k for k in trigger if k not in DELAYED_TRIGGERS]
    if engine_only: out.append(f"trigger {kt_set(engine_only)} needs the boss engine, which doesn't run a quest_boss")
    after = rng(trigger, "after_attacks")
    if (after[0] if after else 0) < 1: out.append("after_attacks is [lo, hi], from 1")
    if "first_after" in trigger and (number(trigger, "first_after") or 0) < 1: out.append("first_after is a number from 1")
    triggers = []
    for s in spec.specials:
        if "after_attacks" in s.trigger and s.trigger not in triggers: triggers.append(s.trigger)
    if len(triggers) > 1: out.append("all after_attacks specials need the same trigger: they share one count")
    if spec.forms: out.append("after_attacks can't go with [[forms]]")
    if spec.from_afar is not None: out.append("after_attacks can't go with from_afar")
    counted = False
    for a in spec.attacks:
        run = next((s for s in spec.specials if s.name == a.special), None)
        if run is None or any(e == "hits" and p.get("as_attack") is True for e, p in run.effects): counted = True
    if not counted: out.append("after_attacks, but no attack counts (a special's hits need as_attack)")
    if rng(params, "damage") is None: out.append("damage is [lo, hi]")
    if "damage_percent" in params and rng(params, "damage_percent") is None: out.append("damage_percent is [lo, hi]")
    rep = rng(params, "repeats")
    if "repeats" in params and (rep[0] if rep else 0) < 1: out.append("repeats is [lo, hi], from 1")
    warned = number(params, "land_ticks") if special.effect == "aoe_target" else special.telegraph_ticks
    if (warned or 0) < 1:
        out.append(f"nobody could step away: it needs {'land_ticks' if special.effect == 'aoe_target' else 'telegraph_ticks'}")
    return out


def hit_problems(attack, params):
    raw = params.get("hits") if isinstance(params.get("hits"), list) else []
    if any(not isinstance(h, dict) for h in raw): return ["hits needs a list of { .. }"]
    out = []
    if not raw: out.append("no hits")
    if "lands_one_in" in params and (number(params, "lands_one_in") or 0) < 1: out.append("lands_one_in is a number from 1")
    if "as_attack" in params and not isinstance(params["as_attack"], bool): out.append("as_attack is true or false")
    for hit in raw:
        unknown = [k for k in hit if k not in HIT_KEYS]
        if unknown: out.append(f"a hit has no key {kt_set(unknown)}")
        style = hit["style"] if isinstance(hit.get("style"), str) else attack.style
        if hit_type(style) is None: out.append(f"a hit can't be {style}")
        if "max_hit" in hit and not is_num(hit["max_hit"]): out.append("a hit's max_hit is a number")
        if "delay" in hit and not is_num(hit["delay"]): out.append("a hit's delay is in ticks")
        if "always_max" in hit and not isinstance(hit["always_max"], bool): out.append("a hit's always_max is true or false")
        if "accuracy" in hit and not isinstance(hit["accuracy"], bool): out.append("a hit's accuracy is true or false")
        if "through_prayer" in hit and not isinstance(hit["through_prayer"], bool): out.append("a hit's through_prayer is true or false")
        if hit.get("accuracy") is True:
            if hit_type(style) not in ("ranged", "magic"): out.append("accuracy is for a ranged or a magic hit")
            if hit.get("always_max") is True: out.append("accuracy can't go with always_max")
            if "lands_one_in" in params: out.append("accuracy can't go with lands_one_in")
        if "delay" not in hit and attack.projectile is None: out.append("a hit without a delay needs the attack's projectile")
    return out


def lint_text(name, text):
    """The problems of one spec's TOML text, each with the spec's name (as the boot names them)."""
    try:
        data = tomllib.loads(text)
    except tomllib.TOMLDecodeError as e:
        return [f"boss spec {name}: not TOML: {e}"]
    return [f"boss spec {data.get('key', name)}: {p}" for p in problems(Spec(data))]


def main(argv):
    paths = argv or sorted(p for p in glob.glob(os.path.join(SPECS, "*.toml")) if os.path.basename(p) != "schema.toml")
    found = []
    for path in paths:
        with open(path, encoding="utf-8") as f:
            found += lint_text(os.path.splitext(os.path.basename(path))[0], f.read())
    for line in found: print(line)
    print(f"BOSS-SPECLINT specs={len(paths)} problems={len(found)}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
