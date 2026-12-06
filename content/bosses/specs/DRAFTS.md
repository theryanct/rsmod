# Draft boss specs (not loaded)

The specs below are importer drafts. They hold the Wiki/cache keys only: stats, size, display name and the first attack's style, max hit and speed. A few person keys are filled in: key, index, wiki_page, main/variants, the extra attacks' max hits from the infobox text, and ranges.

They are not in `BossSpecFiles.all`, so the server never loads them. CI still checks them for drift against the committed Wiki snapshots. A boss is built by adding its arena, drops, hooks and anims, then listing it in `BossSpecFiles.all` and `Bosses.all`.

Current effect vocabulary: burrow, teleport, charge, aoe_tiles, heal, summon, stat_drain, energy_drain, heal_by_damage, damage_per_missing_hp, pierce, freeze.

## Importer (fixed)
- **Attack style:** the importer now takes the first listed style. Kree'arra gives ranged. Sarachnis's untyped "Melee" is left to the person value: stab, an estimate.
- **Max hit:** multi-style "max hit" text ("30 (Magic), 32 (Melee)") now sets each attack's max_hit from the value labelled with its style. Labels naming a special are skipped. Vorkath's primary is now 32 and K'ril's is 46.

## New effects / hooks each needs

| Boss | Needs beyond the vocabulary |
|---|---|
| Kalphite Queen | Second form when the first dies: a `transform` phase (the same arena, full HP, new stats/variant). Chain magic that bounces between players (`chain`). Kalphite guardian/worker spawns reuse `summon`. |
| Sarachnis | An HP-threshold trigger at 66% and 33% for `summon` (spawn waves). Her web ranged attack is plain ranged. |
| Dagannoth Kings (Rex/Prime/Supreme) | A **multi-boss arena**: three mains with their own respawns in one lair. Per-boss style immunity: Rex takes only magic, Prime only ranged, Supreme only melee (`style_immunity`). Waterbirth entry is world content (a transport). |
| Zulrah | A form rotation hook: fixed rotations, dive/resurface by position, then `transform` between the three forms. Venom (`venom`, new player status). Toxic clouds reuse `aoe_tiles`; snakelings reuse `summon`. |
| Vorkath | A quest unlock: `requires.quest` = Dragon Slayer II complete. Wake-on-poke (the sleeping npc transforms into the awake one). Acid phase: `aoe_tiles` plus a rapid-fire walk-path barrage. The zombified spawn reuses `freeze` and `summon`, but needs a spell-only kill rule (Crumble Undead). Dragonfire bomb on the target tile (`aoe_tiles` on the target). Venom, and a prayer-disabling magic attack (`prayer_disable`). |
| General Graardor | Room-wide area ranged (`aoe_room`). Three bodyguards with their own respawns (a `bodyguards` arena option). No GWD kill-count door: a 40-KC door is a per-entry cost, which Ryan rules out. |
| Commander Zilyana | `aoe_room` magic and bodyguards. She moves fast but always reaches the target, so movement needs nothing new. |
| Kree'arra | `aoe_room` ranged + magic, a knockback effect (`knockback`: generalise Obor's hook), and a flying rule (melee only with halberds/reach). Bodyguards. |
| K'ril Tsutsaroth | Prayer-piercing smash: `pierce`, plus prayer drained by half via `stat_drain` (prayer). Poison 16 (a `poison` effect param). `aoe_room` magic and bodyguards. |

**Shared new pieces:** `aoe_room`, bodyguards (multi-npc arenas), `transform` phases, `venom`, `style_immunity`, `knockback`, `prayer_disable`. No instancing: per Ryan, no private instances, so these use static arenas that reset, like Brutus. No per-entry costs (keys, kill-count doors, anything consumed or re-earned each visit); one-time unlocks stay as `[arena] requires` quest/skill gates (Vorkath: Dragon Slayer II; Brutus: Ides of Milk).
