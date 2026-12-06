# Draft boss specs (not loaded)

The specs below are importer drafts. They hold the Wiki/cache keys only: stats, size, display name and the first attack's style, max hit and speed. A few person keys are filled in: key, index, wiki_page, main/variants, the extra attacks' max hits from the infobox text, and ranges.

They are not in `BossSpecFiles.all`, so the server never loads them. CI still checks them for drift against the committed Wiki snapshots. A boss is built by adding its arena, drops, hooks and anims, then listing it in `BossSpecFiles.all` and `Bosses.all`.

Current effect vocabulary: burrow, teleport, charge, aoe_tiles, heal, summon, stat_drain, energy_drain, heal_by_damage, damage_per_missing_hp, pierce, freeze.

## Importer gaps (fix in tools/bosses/wiki_boss_spec.py before building these)
- **Multi-style "max hit" text:** the importer takes the first number for the first attack, whatever its style.
  - Vorkath primary = slash 30. The 30 is his magic max; melee is 32.
  - K'ril primary = slash 30. The 30 is his magic max; melee is 46.
- **"attack style" matching** picks the wrong style when several are listed.
  - Sarachnis "Melee, Ranged" gives ranged.
  - Kree'arra "Ranged, Ranged magic, Magical melee" gives magic.
- **Fix:** parse `max hit = N (Style), ...` into one value per attack name/style, and match the first listed style.

## New effects / hooks each needs

| Boss | Needs beyond the vocabulary |
|---|---|
| Kalphite Queen | Second form when the first dies: a `transform` phase (the same arena, full HP, new stats/variant). Chain magic that bounces between players (`chain`). Kalphite guardian/worker spawns reuse `summon`. |
| Sarachnis | An HP-threshold trigger at 66% and 33% for `summon` (spawn waves). Her web ranged attack is plain ranged. |
| Dagannoth Kings (Rex/Prime/Supreme) | A **multi-boss arena**: three mains with their own respawns in one lair. Per-boss style immunity: Rex takes only magic, Prime only ranged, Supreme only melee (`style_immunity`). Waterbirth entry is world content (a transport). |
| Zulrah | A form rotation hook: fixed rotations, dive/resurface by position, then `transform` between the three forms. Venom (`venom`, new player status). Toxic clouds reuse `aoe_tiles`; snakelings reuse `summon`. An instance per player. |
| Vorkath | Wake-on-poke (the sleeping npc transforms into the awake one). Acid phase: `aoe_tiles` plus a rapid-fire walk-path barrage. The zombified spawn reuses `freeze` and `summon`, but needs a spell-only kill rule (Crumble Undead). Dragonfire bomb on the target tile (`aoe_tiles` on the target). Venom, and a prayer-disabling magic attack (`prayer_disable`). An instance. |
| General Graardor | Room-wide area ranged (`aoe_room`). Three bodyguards with their own respawns (a `bodyguards` arena option). The GWD kill-count door (per Ryan's no-key rule, likely open: confirm). |
| Commander Zilyana | `aoe_room` magic, bodyguards, the GWD door. She moves fast but always reaches the target, so movement needs nothing new. |
| Kree'arra | `aoe_room` ranged + magic, a knockback effect (`knockback`: generalise Obor's hook), and a flying rule (melee only with halberds/reach). Bodyguards, the GWD door. |
| K'ril Tsutsaroth | Prayer-piercing smash: `pierce`, plus prayer drained by half via `stat_drain` (prayer). Poison 16 (a `poison` effect param). `aoe_room` magic, bodyguards, the GWD door. |

**Shared new pieces:** `aoe_room`, bodyguards (multi-npc arenas), `transform` phases, `venom`, `style_immunity`, `knockback`, `prayer_disable`, instancing, the GWD kill-count door.
