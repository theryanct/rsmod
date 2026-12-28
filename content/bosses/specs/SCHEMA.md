# Boss spec format

One TOML file per boss in `content/bosses/specs/<key>.toml`. The boss toolkit (one engine) runs
every spec. Mechanics that do not fit the vocabulary below go through a **named hook** in Kotlin
(`hooks = ["zulrah_rotation"]`); a boss is never forked into its own engine.

Sources are marked on each key:
- `[wiki]`: filled by `tools/bosses/wiki_boss_spec.py` from the Infobox Monster (Normal = exact).
- `[cache]`: filled by the importer from the cache symbols (npc ids, seqs, spotanims, projectiles).
- `[person]`: written or reviewed by a person (mechanics text, arena coordinates, tips).

**`schema.toml` is the authority** (this file explains it): every key's type, source and allowed
values. The importer rewrites only `source = wiki|cache` keys; the toolkit's loader fails boot on
an unknown section, key or enum value, so a typo breaks CI instead of silently doing nothing.
`wiki_boss_spec.py --check` fails when a spec drifts from the Wiki (run by prepush / the spec test).

## Top level

| key | type | source | meaning |
|---|---|---|---|
| `key` | string | person | Stable id. It is also the save index lookup, so it is append-only. |
| `index` | int | person | The bit in `boss_tips_seen`. Append only. Varp `boss_tips_seen` holds 0-31; index 32-63 goes to `boss_tips_seen_2` (added with the 33rd boss), and so on: varp = index / 32, bit = index % 32. |
| `display` | string | wiki | Display name. |
| `kc_key` | string | wiki | The collection-log kill-count key (the npc name, in lower case). |
| `wiki_page` | string | person | Wiki page the importer reads. |
| `hooks` | [string] | person | Named Kotlin hooks (`BossHooks.register(name)`). The same hook is never written twice. |
| `quest_boss` | bool | person | `true`: a quest or minigame script runs this boss itself, through `QuestBossFight` (see "Quest bosses"); TzTok-Jad's is the Fight Cave's. |
| `starts_itself` | bool? | person | Only for a `quest_boss` that needs nothing of the quest in the fight (no `hook`, no `last_blow_back_to`): the toolkit starts it at boot (`SelfStartingBosses`), and a quest that starts it too fails boot. |

## Quest bosses (`quest_boss = true`)
A boss that only exists inside a quest. It is in `BossSpecFiles.quest`, not in the boss list: no `index`, no
`kc_key`, no tips, auto-prayer, difficulty or extra drop roll, and no kill message of the toolkit. The collection
log still counts and saves the kill, as for any npc. The quest's script injects a `QuestBossFight` and calls
`start(this, "<key>", hooks, onHit)` in its startup; it keeps the arena, the owner, the spawn, the death, the drop and the
scenes itself. He stays for at least 100 ticks after each of his attacks, however short the time he was spawned for;
with `leaves = true` that time ends the fight of a boss who is unhurt.

`hooks`, `[[phases]]`, `[arena]`, `[drops]`, `[tips]`, `[stats.story]`, `[stats.hard]` and `[stats.solo]` are refused: nothing would
read them. `[[attacks]]` always run. A special has to be `immediate`, `on_attack_percent`, `after_attacks`, `every_ticks` or `scene_ticks`: the
boss engine, which runs the others, doesn't know the boss.

`trigger = { every_ticks = N }`: for as long as he fights next to the player (not diagonally), without an attack. Only drains
(`stat_drain`, `energy_drain`, `special_energy_drain`), and not beside `[[forms]]`. His npc needs `timer = 1`.

`trigger = { scene_ticks = N }`: not an attack, the quest starts it itself (`QuestBossFight.scene`), for what happens before or
between fights. All `effects` (those of an `immediate` special) happen at once, but `hits` one by one: each names its own
`style`, `max_hit` and `delay` (from 1), always lands, shows `telegraph_anim`, and doesn't come if the player has left. He only
stands there for N ticks, and then the quest goes on. With `N = 0` he isn't held.

`after_attacks` goes with `charge`, `aoe_tiles` and `aoe_target` only, with the same trigger for all of them, and not
beside `[[forms]]` or `from_afar`. The player has to be able to step away: `telegraph_ticks`, or `land_ticks` for
`aoe_target`. Unlike a listed boss, a quest's boss hurts only the player he fights, and aims when he warns: who steps
aside after that is missed.

## `[npc]`
| key | type | source | meaning |
|---|---|---|---|
| `main` | string | cache | Internal name of the fighting form. |
| `variants` | [string] | cache | Other forms: phases, transforms, or the quest version. |
| `spawns_as` | [string] | cache | Other base npcs the world spawns as this boss (Tormented Demon: `tormented_demon_2` beside `tormented_demon_1`). Each gets all the engine keys by `main` (attack chooser, specials, hit hooks, limits), and his BossDef lists them. Not forms: `variants` are what one npc shows. |
| `size` | int | wiki | |
| `respawn_ticks` | int | wiki | Ticks from his death's end to his respawn, for `main`, `variants` and `spawns_as` (api/death NpcRespawnTicks, filled by BossToolkit). 0 or absent: the npc type's own respawn rate (the engine default 100 when npcs.toml has none). |
| `death_ticks` | int? | person (an estimate: say so beside it) | How long his death takes (1-17), for a death seq the cache gives no length (no frame delays and no keyframe range): its length reads 0 and NpcDeath would refuse it, so he would never die (api/death `NpcDeathTicks`). His npcs.toml `death_anim` stays his own seq, with an npc_anim_skeletons_allow.tsv row naming this line. Not set: the seq's own length; a keyframe seq's is its keyframe range (SeqType `tickDuration`), so the keyframe deaths of Scurrius, Vardorvis, Duke Sucellus and Amoxliatl need none. |
| `aggressive` | bool | wiki | |
| `from_afar` | enum? | person | Only for a `quest_boss`: he stops to attack from where he stands, from as far as the `range` of those attacks (one range for all). `every_attack`: for each attack, and he walks up in between. `once`: as soon as the player isn't next to him, for one attack; then he comes after the player and does nothing until he has reached them (those attacks need an `immediate` special). Refused with attacks that aren't always possible (`cooldown_attacks`, `when`, `skip_if_inv_full`): he would stop and stay there. His npc needs `timer = 1`. Not set: `npc_hybrid.tsv` alone decides his reach. |
| `sight` | int? | person | Only for a `quest_boss` with `aggressive = true`: he attacks on sight, from this many tiles. Goes for the `variants` when there are any, which is what a player sees of an npc that isn't there for everyone; else for `main`. Not set: the npc's own way. |
| `stands_until_moved` | bool? | person | With `from_afar = "every_attack"`: until the player leaves the tile he first saw them on, he attacks from where he stands and never walks up. Once they have moved he fights like any other, also if they go back. |
| `form_ticks` | int? | person | With `[[forms]]`: the next form comes after this many ticks. Runs on the npc's timer, so `main` needs `timer` set to the same number. |
| `form_damage` | int? | person | With `[[forms]]`: the next form comes once this much damage has been dealt in the one he has, and gets its full `form_ticks`. The count starts again with every form. |
| `forms_chosen_by` | enum? | person | `quest`, with `[[forms]]`: they don't go round. Each form is its own npc (`spawns_as` names those after `main`, and only them). As a hit finds him the quest says which form he should have now (`formFor` of `QuestBossFight.start`, the index in `[[forms]]`); another one: that hit does 0 and the quest brings it (`toForm`: it spawns that npc). Not with `form_ticks` or `form_damage`. The Arzinian avatar (Between a Rock...): the gold ore the player carries. |
| `last_blow_back_to` | int? | person | Only for a `quest_boss`: a blow that would kill him only does if it is of the right kind (Excalibur for the Black Knight Titan); any other leaves him with this many hitpoints. Which kind is right, the quest says: `lastBlow` of `QuestBossFight.start`. It is asked when the blow lands, so a hit that was already on its way counts too. Refused with `[[forms]]`. |
| `gives_up_at` | int? | person | Only for a `quest_boss`: a blow that leaves him with this many hitpoints or fewer ends the fight. He gets all his hitpoints back and stops attacking, and the quest is told who struck it: `givesUp` of `QuestBossFight.start`, which may also answer that this blow is an ordinary one (a player the quest lets finish him). From 1 to below his hitpoints; refused with `[[forms]]` and `last_blow_back_to`. |
| `hurt_by` | [enum]? | person | For a boss with one form (a `quest_boss`'s or the boss engine's): the only kinds of attack that hurt him, with the names under `[[forms]]`; any other does 0. A boss whom every kind hurts leaves it out. A quest boss's own rule for hits on him goes to `QuestBossFight.start` (`onHit`); an engine boss with `hurt_by` has no other rule for hits on him (one per npc). |
| `hurt_less_by` | [enum]? | person | With `hurt_by`: kinds that hurt him less, not in `hurt_by`. A hit of one of them above 0 does max(1, damage / `hurt_less_divisor`) (Wiki, Kraken: ranged does 1/7). |
| `hurt_less_divisor` | int? | person | With `hurt_less_by`, from 2. |
| `shielded_by` | [npc]? | person | Every hit on him does 0 while a live npc of one of these stands in his arena (within 16 tiles of him without one). Not with `hurt_by`, `[[forms]]` or a `quest_boss`, nor his own names. The npcs come from his hook (Hespori's flowers). |
| `flat_armour` | int? | person (the infobox's `flatarmour`) | Taken off each player's melee and ranged hit on him that is above 0, never below 0; a negative one adds to it (Wiki "Flat armour": the Blue Moon's -5). Magic, typeless (thralls, poison, recoil) and npcs' hits are left alone. A hit doesn't carry its accuracy roll, so a successful roll of 0 stays 0. Not 0, and not with `hurt_by`, `[[forms]]`, `shielded_by` or a `quest_boss` (one rule for hits on him). |
| `hit_hook` | string? | person | One of his `hooks`: each player's hit on him goes to his own script first, as it is queued (`BossHitOnHimEvent`: the hit's type and damage, and the `flat_armour` it meets, his or none). The script may lower the damage (never above the hit's, never below 0) and set the armour for that one hit, then answers (unanswered: unchanged, an error logged); `flat_armour` comes after it, once a hit. The Eclipse Moon: armour 4 in her Clones, where only melee hurts her. Of a listed boss only; not with `hurt_by`, `[[forms]]`, `shielded_by` or a `quest_boss`. The event also says the hit's spell or ammo (`isSecondaryObj`). |
| `hit_hook_raises` | bool? | person | His `hit_hook` may also set a hit above its roll (never below 0): the Leviathan's wound doubles magic and sets ranged to at least 65% of the max. Only with `hit_hook`. Left out: the hook only lowers. |
| `prayer_switch` | table? | wiki | Only for a `quest_boss`: `{ in_a_row = N, say = ["..", ..] }` or `{ in_a_row = N, say_by_style = { melee = "..", ranged = "..", magic = ".." } }`. He prays against nothing at first; once a player hits him with one style N times in a row (from 1; melee and ranged hits of 0 count, but a magic hit of 0 (a splash) and typeless ones neither count nor break the row) he protects that style, shows its overhead icon and says the next of the `say` lines, or `say_by_style`'s for that style (neither: nothing; not both), and that style's hits do 0 until he switches again (`BossStreakPrayer`); the hit that makes him switch still lands. The quest may lock him on one style (`QuestBossFight.prayer` `lock`): no hit makes him switch after it. Mezan in Twilight's Promise: 4; Sigmund in Death to the Dorgeshuun: 1, locked on ranged once Zanik joins. It is his npc's one rule for hits on him, with the quest's `onHit` after it: not with `hurt_by`, `[[forms]]`, `last_blow_back_to`, `gives_up_at`, `hit_hook`, `flat_armour`, `shielded_by` or a `hit_from_afar` special. |
| `hit_by_items` | [table]? | person | Only for a `quest_boss`: `[[npc.hit_by_items]]` rows of `objs` (obj names), `slot` and `percent` (1-1000). A player's hit on him made with one of a row's objs does `percent` of its damage, rounded down; the first row that matches counts. `slot`: `weapon` (in the right hand: a spell cast with it counts too), `ammo_or_spell` (the hit's arrow, bolt or spell), `worn` (anything the player wears), each as the hit is made. Needs `hit_otherwise_percent`. In the chain: the player's hit is rolled with every bonus of theirs (their max hit too), then this share is taken as it is queued, then the quest's `onHit`, then the npc's own armour; what lands takes at most the hitpoints he has left, and nothing caps the share at a max hit (the rage creatures' 10x). Hits that aren't a player's are left alone; typeless ones a player causes (recoil) count. It is his npc's one rule for hits on him: not with `hurt_by`, `[[forms]]` or `prayer_switch` (`BossItemHits`). Delrith: Silverlight `weapon` 200; Slash Bash: brutal arrows 100 and Crumble Undead 50 (`ammo_or_spell`); Lucien: the Armadyl pendant `worn` 100. |
| `hit_otherwise_percent` | int? | person | With `hit_by_items`, and only with it: what a player's hit that matches no row does, 0-100, written down even when it is 0 (nothing else hurts him) or 100 (every other hit counts in full). With 0, the quest may be told of every such hit, as it is made (two in one tick: told twice): `refused` of `QuestBossFight.start`. Tanglefoot says so of each; Lucien's mind trick ends the attack a tick later, once a tick, as the attack script renews the attack straight after the hit. |
| `heal_percent` | int? | wiki | He heals this share (1-100) of the damage each of his hits deals the player, rounded down, as it lands (Vardorvis: 50). |
| `hp_scaled` | table? | wiki | `{ stat = level }` for `attack`, `strength`, `defence`, `magic`, `ranged`: that level goes in a straight line from his own at full hitpoints to this one at none, set as each hit lands on him, as he heals, spawns and resets (Vardorvis: `{ strength = 360, defence = 145 }`). |
| `undying` | bool? | person | No blow kills him: each that lands leaves him at full hitpoints (`BossUndying`, through the toolkit's hit hooks). His own code says when he goes (the Gemstone Crab's timer). See `[top_damage_reward]`. |

## `[[forms]]` (only for a `quest_boss`; in the order he goes round them)
A boss whose forms are each hurt by certain attacks only, like the Dagannoth Mother's colours. The first is `main`, and
after the last comes the first again. He changes by `form_ticks`, `form_damage` or both, and keeps his hitpoints and
stats. What counts is the form he has when the attack is made, not when it lands; a hit of another kind does 0. An
attack of his that only one form has names it with `when`. `[npc] variants` and `from_afar` are refused beside it. The
quest handles the death, for each form; its own rule for hits on him goes to `QuestBossFight.start` (`onHit`), and so does
what happens when he has just changed, like a shout or a message (`onForm`).

| key | type | source | meaning |
|---|---|---|---|
| `npc` | npc | person | What he looks like. |
| `hurt_by` | [enum] | person | Any of `melee`, `ranged`, `magic` (every spell), `air_spell`, `water_spell`, `earth_spell`, `fire_spell` and `typeless` (recoil, poison). Not with `hit_heals_full`; without it, needed. |
| `hit_heals_full` | bool? | wiki | Only with `forms_chosen_by`: in this form every hit does 0 and heals him to full (the avatar with fewer than six gold ore: "instantly regenerate all its hitpoints every time the player attacks it"). |
| `say` | [string]? | wiki | With `hit_heals_full`: one of these, at random, at each such hit. |

## `[stats.normal]` (wiki, exact)
`hitpoints, attack, strength, defence, magic, ranged, attack_bonus, strength_bonus,
magic_bonus, ranged_bonus, def_stab, def_slash, def_crush, def_magic, def_light, def_standard,
def_heavy, immune_poison, immune_venom`

## `[stats.story]` / `[stats.hard]` (person; only scale, never replace Normal)
`damage_percent` (Story 50, Hard 125) and `hp_percent` (default 100). Only the multipliers are
stored, so Normal stays exact Wiki.

## `[stats.solo]` (person; a group boss scaled for one player)
Opt-in: a spec without it is unchanged (all 100). Each share runs from 1 to 100 of the Wiki's, and the drift check still
reads `[stats.normal]`. Put each number's Wiki value beside it in a comment. Scale in this order, and only as far as the
solo-kill test needs: hitpoints, then healing, then max hits (Corporeal Beast: 30 / 50 / 25).
- `hp_percent`: his hitpoints at each spawn and respawn; a reset heals him to the scaled full.
- `heal_percent`: every heal of his (rounded down, never below 1): the toolkit's (`[npc] heal_percent`, `heal_by_damage`,
  `heal`, breakable blocks) and his own script's, which must go through `BossSolo.heal`.
- `damage_percent`: every hit of his on a player, after the difficulty's share.

## `[[attacks]]` (one per attack the boss can use)
| key | type | source | meaning |
|---|---|---|---|
| `name` | string | person | e.g. `melee`, `dragonfire`, `charge`. |
| `style` | enum | wiki | `melee_stab/slash/crush`, `ranged`, `magic`, `dragonfire`, `typeless`. A plain melee attack's type (one without `special`) is written into each npc the spec fights (`main`, `variants`, `spawns_as`, `[[forms]]`; with `when` that form only) as its `npc_attack_type`, which the game's melee and Monster Examine read (toolkit BossMeleeTypes). Refused at boot: two plain melee types for one npc (in one spec or two), and another type on a boss whose Kotlin rolls its own (`BossMeleeTypes.HARD_CODED`). An npcs.toml `attack_type` that is not the same is refused by `BossSpecLoadTest` (npcs.toml is not on the server's classpath). Sarachnis and the Tormented Demon are left out (`BossMeleeTypes.UNSOURCED`): no Wiki source names their melee type, so their npcs keep crush. |
| `max_hit` | int | wiki | Of a melee attack it only tells: the game takes a melee maximum from the npc's strength and its bonus. For a quest boss `BossSpecLoadTest` checks that the two are the same. |
| `range` | int | person | Attack range in tiles (melee = 1). The npc's own ranged reach is its `npc_hybrid.tsv` row (api/combat); a boss who changes npc (transmog) needs the same reach on every form, or a form without it fights as a melee npc whose reach from his spawn is 7 + 1 (Hydra: `HydraFormsEditor`, and his test checks every form). |
| `speed` | int | wiki | Ticks between attacks. |
| `weight` | int | person | Pick weight among the attacks in range (default 1). A `quest_boss` with a single `[[attacks]]` takes it without a roll. |
| `anim` | seq | cache | The attack animation. |
| `projectile` | string? | cache | Projectile spotanim, if ranged or magic. |
| `impact_spotanim` | string? | cache | |
| `impact_delay` | int | cache/person | Ticks from the anim to the hit landing, as a note: no code reads it. A plain attack lands with its projectile (2 ticks without one); a special's `hits` land after their own `delay`. |
| `protect` | enum? | derived | The prayer that blocks it. Derived from `style`; `none` for typeless. |
| `when` | string? | person | A condition such as `"distance > 1"` or `"phase == 2"`. |
| `special` | string? | person | (spec_attacks) Runs this `[[specials]]` entry as the attack instead of a plain hit; `weight` sets how often. |
| `cooldown_attacks` | int? | wiki | (spec_attacks) After this attack, only attacks without `special` for this many attacks (Chaos Fanatic: 12 after the explosion). |
| `cooldown_first` | bool? | person | With `special` and `cooldown_attacks`: the fight starts inside that window, so the special comes only after that many plain attacks (Robert the Strong's Strong Arrow "about every 25 seconds", not on his first attack). Refused without both, and when it is not true or false. When the boss resets (out of combat, back to full) the window opens again. |
| `distance` | enum? | person | (spec_attacks) `near`: only next to the player (not diagonally); `far`: only when not next to them. If one attack of a boss says it, an attack that is the only one possible is taken without a roll, and with none possible he walks up and waits. |
| `miss_spotanim` | spotanim? | person | With a special's `hits`: shown on the player instead of `impact_spotanim` when they miss. |
| `impact_height` | int? | person | With a special's `hits` and no `projectile`: the height `impact_spotanim` (or `miss_spotanim`) is drawn at; without it 0, on the ground (Kolodion's god spells). With a projectile it is always 124. Refused with a `projectile`, without either effect, off a special's `hits`, below 0, and when it is not a number. TzTok-Jad's boulder: 124, as his old plain ranged drew it. |
| `when_prayer` | enum? | person | (spec_attacks) `melee`, `ranged` or `magic`: only against a player with that protection prayer on. |
| `when_targeted` | bool? | person | (spec_attacks) `true`: only while a player in his arena targets him (their interaction is with him: an attack, a spell, or the walk up to one); `false`: only while none does (Kree'arra: "Should Kree'arra not be targeted, he will go up to his target and swipe his talons at them"). A listed boss with an `[arena]` area only, with an attack for both cases, and not with `when_prayer`/`unless_prayer` on the same attack (refused). |
| `unless_prayer` | enum? | person | (spec_attacks) The same names: never against a player with that protection prayer on. From wherever the boss has an attack he needs one for every prayer, and for none. |
| `prayer_blocks` | int? | wiki | The share (0-99) of this attack that the matching protection prayer takes away, instead of all of it (Vardorvis's melee: 75). Attacks of one style give the same share. A special's `hits` take it too (`hits = [{ .., prayer_blocks = 50 }]`, Vardorvis's axes), not with `through_prayer`. |
| `melee_reach` | int? | person | (spec_attacks) A melee attack that also hits from this many tiles away, diagonals included, with nothing in between. 1: beside him, diagonals too (Araxxor). On a boss that is no `quest_boss`, while one of the attacks he may use now has a `melee_reach` that reaches the player, his `distance = "far"` attacks wait (Araxxor: melee beside him, the enrage's cleave up to 2). On a `quest_boss`, 2 or more needs `from_afar = "every_attack"`; on any other, 2 or more needs his npc's row in api/combat npc_hybrid.tsv (he stops as far off as it says). Refused with `distance`, with `special` on a `quest_boss`, and with a special triggered by `every_attacks` or `between_attacks` (his far attacks would wait while it isn't due). Not set: only next to the player, not diagonally, whatever `range` says. |

## `[[phases]]` (optional; a `spec_attacks` boss, not with `[[forms]]`; highest threshold first)
He is in the last phase whose threshold his CURRENT hitpoints are below, read before each attack: healing takes him back
to an earlier phase (Scurrius). Above every threshold he uses all his attacks, unless his first phase has no threshold.
| key | type | meaning |
|---|---|---|
| `below_hp_percent` | int? | From 1 to 99, going down from phase to phase: the phase holds while his hitpoints are below this share. Only the first phase may leave it out: then it is his first phase, above every threshold (Scurrius: tail and bricks until 80%). |
| `attacks` | [string]? | Only these of his `[[attacks]]` in this phase. Left out: all of them. |
| `speed` | int? | Every plain attack in the phase takes this many ticks instead of its own `speed` (a plain melee: instead of his npc's attack rate), faster or slower; read before each attack, so healed back out of the phase his attacks take their own again (Duke Sucellus's enrage below 25%: 4 instead of 5). An attack with a `special` keeps its own `speed`: the special's recovery wins. Refused below 1, with no plain attack in the phase, or when it is every plain attack's own (it changes nothing). |
| `on_enter` | string? | A hook run once each time he enters the phase, from either side: a quest's boss registers it (`QuestBossFight.start`); a listed boss names it in `hooks` and his own script answers its `BossHookEvent` (so does a `hook` effect of his). It may limit his attacks for a while (`BossAttackLimits.limit`; everything limited away: he waits); a reset or a respawn clears that. |
| `at` | `[x,z,l]`? | Opt-in: entering the phase, from either side, he is moved there (his south-west tile), before its `on_enter` runs (Galvek: the bow, the west and east sides, the middle of the ship). Needs an `[arena]` area, and his footprint must touch it; refused otherwise, and when it isn't three numbers. Left out: he stays where he is. |
| `reset_defence` | bool? | Opt-in, `true` only: entering the phase his Defence goes back to its base level (Galvek: "he will reset his Defence to its original level after every phase"). Refused on his first phase, which starts a fight at his own Defence. Left out: a lowered Defence stays lowered. |
| `transform` | string? | Not built yet (no boss needs it): a spec using it fails boot. |

## `[[specials]]` (person; small vocabulary)
| key | type | meaning |
|---|---|---|
| `name` | string | |
| `effect` | enum | One of the effects in the table below. |
| `trigger` | table | For a `quest_boss` also `every_ticks = N` and `scene_ticks = N` (see there). Any of: `on_hit_chance` (1/N per landed player hit), `hp_between = [lo, hi]` (percent), `after_attacks = [lo, hi]` (after N basic attacks, N rolled each time), `first_after = N` (with `after_attacks`: the first special comes after exactly N attacks), `cycle = "alternate"` (after_attacks specials: first random, then alternate), `on_attack_percent = P` (P% per boss attack on a player, 100 without a roll; `needs_hit = true`: only when the accuracy roll passed, the Wiki's "successful hit" (prayer-blocked and 0-roll hits count); `needs_damage = true`: only when it dealt damage; `after_style = "melee"`, `"ranged"` or `"magic"`: only after his plain attacks of that style, and he needs one, Duke Sucellus's slam after his icicles; not on a `quest_boss`, whose attacks reach it without their style, nor with `pierce`), `passive = true` (always on: `damage_per_missing_hp`), `hit_from_afar = N` (a `quest_boss`, alone, as a player's hit lands: `appear_beside`), `every_attacks = N` (a `spec_attacks` boss: the special is his attack on every attack whose number in the fight, counted from 1 over plain and special attacks and reset with the boss, has `n % N == at`; `at` from 0 to N-1, default 0; exactly one `[[attacks]]` entry names it and is never picked by weight; `hp_below = H`: only while his hitpoints are below H, not at H; `priority = P`: of several due on one attack the lowest P fires and the others are skipped, not queued, so P differs per special; `skip_percent = S`: S% of its due attacks are plain ones instead; not with `after_attacks` or `[[forms]]`), `between_attacks = [lo, hi]` (a `spec_attacks` boss: after lo-hi plain attacks, rolled each time, one of these specials is his next attack: the first at random, then each in turn, Amoxliatl; exactly one `[[attacks]]` entry names it and is never picked by weight; `not_in = [[x1,z1],[x2,z2]]`: never while the player stands in that box, and then another of them is used instead, or a plain attack when none is left; `group = "name"`: the specials of each group share a count of their own, each group counting the plain attacks by itself (no group: one shared count), and of two due at once the first in the spec goes; with it, the same for the whole group, `first_after = N`: the group's first special after exactly N plain attacks, `by_hp = [[P, N], ..]` (P from 99 down): below P% of his hitpoints the count is N, and `not_after = ["special"]`: never as the attack straight after one of those (it stays due), Duke Sucellus's gaze and gas flare; these four keys need `between_attacks`, but `first_after` also goes with `after_attacks`), `out_of_reach_ticks`, and `every_ticks` for any other boss (not built yet: a spec using them fails boot). |
| `weight` | int | When several specials can fire. |
| `telegraph_anim` / `telegraph_text` / `telegraph_ticks` | | The warning shown before it resolves. |
| `params` | table | Effect-specific settings. |
| `immediate` | bool | For a special that an attack names (`special`), with `trigger = { passive = true }`: everything happens on the tick of the attack, not a tick later. The attack's `anim` and the `telegraph_text` show on that tick. |
| `effects` | [table] | Instead of `effect` and `params`: several, each `{ effect, params }`, done in order. Only with `immediate` or `on_attack_percent`. |
| `unless_worn` | [obj] | With `on_attack_percent`: nothing happens to a player wearing one of these. |

| effect | params |
|---|---|
| `burrow` | `spots = [[x,z,l], ...]`, `min_distance`, `out_anim`, `in_anim`, `douse_lights = bool`, `clear_target = bool` |
| `teleport` | Same as `burrow`, without the dig. |
| `charge` | `tiles` (dash length), `damage = [lo, hi]`, `anim`. Dashes toward the target's side; walls/scenery cancel it (the other special is used), npcs never block it; only players on the swept tiles are hit (typeless). |
| `aoe_tiles` | `anim`, `repeats = [lo, hi]` (each repeat telegraphs again), `damage = [lo, hi]`; built pattern: the tiles in front (3) or an L when the target is diagonal, plus the tiles under the boss. Planned: `pattern` (`front3`, `corners`, `ring1`, `target_tile`), `damage = [lo, hi]`, `repeats = [lo, hi]`, `delay_ticks` |
| `aoe_target` | `count` things (default 3) come down, the first on the target's tile and the others within `spread` tiles of it (2); each hits everyone within `radius` (1 = 3x3, 0 = that tile only) after `land_ticks` (4), typeless. `damage = [lo, hi]`, `anim`, `repeats`; `tile_spotanim`: shown on each of those tiles from the start. Opt-in keys, each off unless set (the Deranged archaeologist's "Learn to Read!"): `distinct = true`, no tile twice (`count` at most the tiles within `spread`); `edge_damage = [lo, hi]` (needs `radius` from 1, not with `damage_percent`), each thing hits on its own, `damage` on its tile and `edge_damage` on the tiles within `radius`, and hits from things side by side stack; `split = { count, land_ticks }` (each from 1), the first landing throws `count` more from its tile onto tiles none of the first hit, landing `land_ticks` later; `lands_after_death = true`, what was thrown still lands and splits if he dies first; `immune_damage = [lo, hi]` (not with `damage_percent`), a player immune to poison (antipoison, a serpentine helm) takes this instead of `damage`; it poisons nobody (the adamant dragon's poison bomb, 4-8). |
| `heal` | `amount` or `percent` |
| `unequip` | `max` (items), `slots` (Wearpos names), `message`, `skip_if_inv_full = true` (a spec_attacks special that is never chosen into a full pack: Chaos Elemental's Madness). |
| `player_teleport` | `min`, `max` (tiles, always farther from the boss), `message`. |
| `summon` | `npc`, `count`, `spots`, `despawn_on_boss_death = true` |
| `stat_drain` | On the player hit: `stat` (stat name) or `stats` (several), `amount` or `percent` (of the base level) or `percent_left` (of what is left), or `down_to_percent = N`: down to that % of the base level, and never up; `only_above = N`: a level of N or less isn't drained. `unless_lowered = true`: nor is one that is below its base level already. |
| `energy_drain` | On the player hit: `percent` of the current run energy. |
| `special_energy_drain` | On the player hit: `percent` of the current special attack energy. |
| `hits` | Of an `immediate` special: `hits = [{ style, max_hit, delay, always_max, accuracy, through_prayer }, ..]`, each with the attack's `style` and `max_hit` unless it has its own (`always_max = true`: always that much, without a roll; `accuracy = true`, for a ranged or magic hit: it can miss by itself, by the boss's accuracy against the player's defence of that style; `against_magic_defence = true`, for a ranged hit with `accuracy`: against the player's magic defence instead, the Wiki's "Magical ranged" (Thermy); `against_ranged_defence = true`, for a magic hit with `accuracy`: against the player's ranged defence instead, the Wiki's "Ranged magic" (Kree'arra); `through_prayer = true`: protection prayers don't weaken it; `against = "stab"`, `"slash"` or `"crush"`, for a typeless hit, which needs it with `accuracy`: it can miss by the boss's melee of that kind against the player's defence of it, and no prayer weakens it (the Moons of Peril: slash); `lands_if = "<hook>"`, of a listed boss, one of his `hooks`, with a `delay` from 1: as it lands his own script says whether it does (`BossHitLandsEvent`: the hit's index, whether it got through the player's defence); not landing is no hit at all (the Moons of Peril: only on Eyatlalli's glyph). Not with `unless_hidden`, `prayer_at_landing` or `as_attack`; `prayer_at_landing = true`, with a `delay` from 2 or none and the attack's `projectile`: the protection prayer counts as it lands, not as it is thrown, Amoxliatl's icicle (with `as_attack` it is told as it lands, the Phantom Muspah's magic); `unless_hidden = true`, with a `delay` from 2: as it lands, nothing if the boss can't see the player then, by the real map's line of sight to his footprint (a pillar between), and `hidden_message` is told instead; not with `prayer_at_landing` nor `as_attack`, Duke Sucellus's gaze; with it `prayers_off = true`: a hit that gets to the player turns their prayers off, Robert the Strong's Strong Arrow; refused without `unless_hidden`; `min_hit = N`, from 1 up to its `max_hit`: a hit that gets through rolls from N, Robert the Strong's Strong Arrow 50-60; not with `always_max`; `current_hp_percent = N`, 1 to 100: the hit is N% of the player's hitpoints as it is thrown, rounded down, without a roll, so not with `max_hit`, `min_hit`, `always_max` or `accuracy`, the adamant dragon's Blood Forfeit), landing after `delay` ticks or, without one, with the attack's `projectile`. `chain = true`: once one of them misses, every hit after it misses too (the Moons of Peril; two hits or more, each with `accuracy`). `self_cost_percent = N` (1 to 99): as he throws them he gives up N% of his own hitpoints, rounded down, never his last one (Blood Forfeit: 10). `lands_one_in = N`: one roll for all of them, whatever the player wears; without it they always land (but for `accuracy`). A miss hits 0. Shows the attack's `impact_spotanim` or `miss_spotanim`: when the projectile arrives, or at once without one. `as_attack = true`: the player defends, and each hit counts as an attack of the boss for everyone who follows those (poison from a poisonous npc), with the damage prayer leaves of it; without it nobody is told. `everyone_in_arena = true` (opt-in): the same hits for each player his `[arena]` holds, the target first, each rolled, defended and prayed against on its own (General Graardor's slam, Kree'arra's tornadoes: "hitting all players in the room"); only an arena boss's, not in a scene and not with `heal_by_damage`. |
| `hook` | `name`: a quest's boss: code of the quest's own, given to `QuestBossFight.start`; a listed boss: a name in his `hooks`, answered by his own script's `BossHookEvent` (unanswered: an error logged, never silently nothing). An unknown name fails boot. Needs `immediate = true` (with `trigger = { passive = true }`, or `every_attacks`) or `on_attack_percent`. |
| `dragonfire` | Of an `immediate` special, for an attack with `style = "dragonfire"` of an npc that is in dragonfire.tsv (api/combat): its family's fire, with that family's max hit for what the player wears, prays and drank; `max_hit` is the one without protection. Next to the player a breath, from afar a projectile. It drains nothing: that is a `stat_drain` after it. Not in a scene. Param `family` (Vorkath's `vorkath`): an npc that is not in dragonfire.tsv, whose rig can't play the table's shared dragon anim, names its fire's family instead; each attack of the special then needs its own `anim` (refused otherwise, and for an unknown family or `kbd`), and an npc that is in the table is refused with it. |
| `heal_by_damage` | The boss heals by the damage that attack dealt. In an `immediate` special, beside its `hits`: he heals by what each of them dealt as it lands (after the player's hitpoints and any prayer; a 0 heals nothing), the rune dragon's Life Leech; refused without `hits`, and with a hit judged as it lands (`unless_hidden`, `lands_if`, `prayer_at_landing`). |
| `damage_per_missing_hp` | `passive`: the boss's damage rises by `percent_per_hp`% for each hitpoint he is missing (Dharok). |
| `pierce` | The attack ignores the player's defence and protection prayer: damage rolled 0..`max_hit`, or 0..`max_hit_protected` when the matching protection prayer is on (Verac). |
| `appear_beside` | Only with `hit_from_afar = N` (a `quest_boss`): a player whose hit lands on him while they stand more than N tiles from him finds him beside them at once (Dessous). `goes_after = N`: the Nth time he goes instead, for good, after saying `goes_say` (Dessous gets bored). One such special at most; not with `[[forms]]`, `last_blow_back_to` or `gives_up_at`. |
| `knockback` | After an attack (`on_attack_percent`): the player flies up to `tiles` tiles straight away from the boss and stops before the first step that can't be walked (a wall, a closed gate), then is stunned for `stun_ticks`, also when he didn't move: no walking and no attacking, but eating still works (Wiki "Stun (status)"). `anim`: the player's, `message`: told to the player. `unless_prayer = [styles]`: none of it (no throw, no stun) while the player prays against any of these (the Ice Troll King: magic, ranged). `everyone_in_arena = true`, of an `immediate` special only (refused elsewhere): every player in his arena is knocked back on the attack's tick, each away from him, and never out of the arena (Kree'arra's tornadoes). Another player is no wall: two may end on one tile. |
| `prayers_off` | Of an `immediate` special: the player's prayers go off, with `message` (Amoxliatl's Icicle Crash; a `hits` after it lands only through what they pray when it lands). |
| `scatter_strikes` | After an attack (`on_attack_percent`): `count = [lo, hi]` tiles struck, the player's own and the rest at random among the walkable arena tiles within `radius` of them; `spotanim` on each at once, then `damage = [lo, hi]` typeless to whoever stands there after `land_ticks` (Amoxliatl's ice spikes). `style = "melee"`, `"ranged"` or `"magic"`: the strike is that style instead, met by its protection prayer; with `prayer_blocks = P` (0-99, needs `style`) the prayer takes only P% off (Duke Sucellus's slam: melee, 25). Opt-in `stun_ticks = N` (from 1): whoever it strikes is also stunned N ticks, no walking and no attacking (Wiki "Stun (status)"; Zulrah's tail, `count = [9, 9]` and `radius = 1`: the 3x3 round the player's tile). Opt-in `lands_after_death = true`: the strike still lands if he died after throwing it (Zulrah's tail: "existing attacks will cause damage even after it is killed"); his fight's end (a reset: leaving, logging out) still takes it. A strike whose boss has left the world lands neither its hit nor its stun. |
| `lasting_pool` | After an attack (`on_attack_percent`): the loc `loc` placed on the player's tile after `delay_ticks`, for `ticks`; whoever stands on it takes `damage = [lo, hi]` typeless each tick (Amoxliatl's icy pools). Also of an `immediate` special. Opt-in: `at_nearest = [[x, z], ..]`: on the listed tile nearest the player instead (`nearest = N`: the N-th nearest, from 1; ties in the list's order), with `spread = S` the square of S round it; `spotanim` instead of `loc` (not both), shown on its middle tile as it forms, and `end_spotanim` as it ends; `prayer_drain = N`: N prayer points each tick on it too; `below_hp_percent = P`: only while his hitpoints are below P% (Duke Sucellus's gas flare: the vent nearest the player, a second one below 50%); `loc_footprint = true` (needs `loc` and `spread` from 1): one loc as big as the square, on its south-west tile, instead of one on each tile (Zulrah's 3x3 venom cloud); `around_player = S` (1 or 2, not with `at_nearest`): the square of S round the player's tile instead of that tile; `worn_damage = { item, damage = [lo, hi] }`: a player wearing `item` takes that instead (the rune dragon's bolts: insulated boots, 1-2). A quest_boss's too: it hurts only the player he threw it at, and ends once he is gone; it is the one move of BossMovesScript a quest_boss may use (any other is refused). |
| `breakable_blocks` | Of an `immediate` special: `count = [lo, hi]` npcs `npc` spawn on walkable arena tiles within `radius` of the player, with `message`. Only a player's melee hurts them: it deals the player's max hit, never less than their hitpoints, and the player's next attack comes the next tick; each left after `ticks` goes, healing the boss `heal = [lo, hi]` and leaving `pool = { loc, ticks, damage, spread }` pools over the (2 spread + 1) square round it (Amoxliatl's Unstable Ice). |
| `sweeping_hazards` | (BossMoves, Vardorvis's axes) npcs `npc` at `count_by_hp` of the `paths` sweep after `windup_ticks`, `steps` tiles a tick, each striking a player it passes once: `max_hit`, the melee a prayer meets (`prayer_blocks`), a `bleed`. Opt-in `min_hit = N` (1 up to `max_hit`): a strike rolls from N. Opt-in `style = "typeless"` (the only value): no prayer meets it, so not with `prayer_blocks` (Galvek's tsunami, Mod Ash: "70-120 inclusive"). Opt-in `hit_once = true` (the only value): the whole sweep strikes a player once, by whichever hazard reaches them first. |
| `entangle` | Holds the player `ticks` ticks: they can't move or attack (`message`; `projectile` from him, `spotanim` on them). Each tick they click a tile or an npc counts once, with `loosen_message`; the click after `loosen` such messages frees them (`free_message`, optional). Still held at the end: `damage`, typeless. Leaving the arena, logging out, dying, his death and his reset free them without damage (Hespori). |
| `freeze` | On the player hit: `ticks` of freeze (api/player freeze; 5-tick immunity, broken by range/death). `stop_player = true`: it also ends the player's walk and attack. `stun = true`: a stun, not only a bind (Wiki "Stun (status)"): `Player.stun` for the same ticks, which Auto Retaliate reads. |

`damage_percent = [lo, hi]`, beside the `damage = [lo, hi]` of `charge`, `aoe_tiles` and `aoe_target`: that many % of the
player's Hitpoints level (not of what is left), where that is lower; each end by itself.

## `[arena]` (person)
| key | type | meaning |
|---|---|---|
| `area` | `[[x1,z1],[x2,z2], level]` | The static arena box. Instanced-in-OSRS bosses use the cache template region's normal map squares. |
| `spawn` | `[x,z,l]` | Where the boss spawns. |
| `entry` | table | `kind` is one of `loc_op`, `dig`, `teleport`, `npc_op`. Also `target` (loc, npc, or coords), `op` label, `land = [x,z,l]`, `confirm` (text for the "don't ask again" prompt). |
| `entry.peek` | string or [string] | A `loc_op` entry's own look-in option(s) on its `target` locs (Thermy's crevice "Peek", Cerberus's winches): says how many players are in the arena, as the Wiki's update notes describe; the line itself is Authored (not Wiki). The label must be one of the loc's options (boot fails otherwise). `peek_npc` + `peek_npc_op` add an npc's option that tells the same (Cerberus's Key Master "Listen"). |
| `exit` | table | Same as `entry`; it leads out to the given landing point. One exit loc may serve several arenas (Callisto's and Artio's caves): it leaves by the arena the player stands in. `op` may list several labels (Obor's gate: `["Open", "Quick-exit"]`). |
| `safe_logout` | `[x,z,l]` | Where a player logged out inside the arena logs back in. |
| `reset` | [enum] | Any of `on_enter` (always), `on_enter_if_empty` (only when nobody else is in the arena), `on_leave`, `on_death`, `on_logout`. The boss despawns or fully heals, and specials, phases and timers are cleared, so a relog never finds a half-dead boss. |
| `heal` | table | A loc in the arena that restores all Hitpoints (Scurrius's Food Piles): `target` (loc or list), `op` label, `cooldown_ticks` per player (kept in memory: it holds across leaving and coming back, a logout resets it), `out_of_combat = true` refuses it in combat, and the lines `message`, `too_soon`, `in_combat` (all required). Every label must be one of the loc's options (boot fails otherwise). |
| `requires` | table | One-time unlocks only (the owner): `quest = "<varbit or varp> >= <value>"` (e.g. `"cowquest >= 22"`; a varbit of that name first, else a varp: `"priestperil >= 60"`) and `skill = "<stat> >= <level>"`, checked by the entry. `light_source = true` is informational (the lair's dark timer). `diary = "<region>_<tier>"` (e.g. `"wilderness_medium"`) needs that diary tier complete, enforced only with `diary_live = true` (set once that tier is built, so an unbuilt diary never locks a boss away). **No per-entry costs** (keys, KC doors, anything consumed or re-earned each visit): `per_entry_cost` must stay empty; if set, it is ignored and the arena script warns at boot. |
| `spawn_mode` | enum | `world` (default: a permanent spawn, healed and moved back on reset) or `on_entry` (spawned by the entry when none is alive, respawning while someone is inside, despawned on reset; one at a time). |
| `stand_ins` | [table] | `[{ from = "<multiloc>", into = "<its child>", at = [x,z,l] }, ..]`: at startup (and on each login) the placed multiloc `from` at `at` becomes its child `into`, same angle and shape, for good. Without `from`, `into` is placed at `at` (a centrepiece, `angle` 0-3, default 0) where the game places it only in an instance (Amoxliatl's exit barriers). For a loc on the way in whose option the cache only shows past a quest that isn't built (Vardorvis's rocks and the Stranglewood rowboat, DT2): every player sees it and no quest varbit is written. Each comes out when its quest is built. Read from every spec, with an arena `area` or not: a spec without one (the demonic gorillas, world spawns) has an `[arena]` holding only its stand-ins, and places those and nothing else. A swap two specs list is placed once. |
| `guards` | [string] | Opt-in: npc names that stand in the arena with a `world` boss (his spawns file spawns them; each respawns at its own npc's rate). A reset heals each one still up and puts it back on its own spawn tile with him; a dead one comes back by its respawn. Each name once, none of his own; needs `area`; not with `spawn_mode = "on_entry"` (General Graardor's three sergeants). |
| `notices` | [table] | `[{ loc, op, say } or { loc, op, scoreboard, awakened }, ..]`: an option of a loc by the arena that is neither way in nor out. `say`: one line (Authored). `scoreboard`: opens that `<boss>_scoreboard` interface with the player's kill count; deaths and best times aren't kept ("-") and the global column is the player's own. `awakened = true`: the Awakened column, 0. The label must be one of the loc's options (boot fails otherwise). |
| `cannon` | bool | Whether a cannon can be set up; the message comes from the Wiki. |
| `refuse` | table | `{ varbit, from, until, message }`: the entry's refusal (toolkit `BossTravel`). While the player's `varbit` is in the range the entry gives `message` and nothing else; it only reads, no value is written (Vorkath's chunks while Dragon Slayer II's own Vorkath waits). A varbit range: `from` included, `until` not, either may be left out (no bound that side), not both; an empty range is refused. Needs an `entry`. The varbit must exist (boot fails otherwise). Opt-in `outside = true` (only `true`; anything else is refused): a player the range holds for is no part of the arena though they stand in it (another fight shares its tiles: Dragon Slayer II's battle on Galvek's deck). They aren't moved by its login or logout, aren't counted inside (its resets, "already out", the peek), and its boss's area damage (strikes, pools, sweeps, landing specials) passes over them (`BossArenas.passesOver`); his own script keeps its hooks off them. Left out: every player in the area is part of it, as before. With `outside`, opt-in `part_of = { from, until }` (numbers, the refusal's varbit, inside its range, not empty; refused otherwise and without `outside = true`): of the players it passes over, those in this range are part of the arena after all. They count inside, its area damage reaches them, and its resets follow them, but it never moves them on login or logout (`safe_logout`): their content puts them in (`BossArenas.enter`) and moves them (Dragon Slayer II at 201, in its own fight with Galvek; `BossArenas.partOf`). |
| `travel` | [[arena.travel]] | The way to a boss across water (toolkit `BossTravel`), one row per npc or loc option; see below. A spec without rows behaves as before. |
| `ways` | [[arena.ways]] | Opt-in: more locs that work as a two-way entry does, each `{ target, op, land = [x,z,l], out = [x,z,l] }` (Vorkath's crater: its north ice chunks besides the south ones). From outside the op goes in by the entry's own way (a quest's claim, `refuse`, `requires`, "already out", the resets) onto `land`; from inside (in the area, or nearer `land` than `out`) it leaves onto `out` with the exit's message and hooks. Logout, death and relog are the arena's (`safe_logout`) whichever way the player came. A multiloc's shown child is the `target` (its op is the one the engine runs). Needs a `loc_op` entry with `exit.kind = "via_entry"`. Refused: a row without `target`, `op`, `land` or `out`, `land` equal to `out`, a loc listed twice or the entry's own; at boot an op the loc lacks, an op already bound, and a `land` or `out` on a blocked tile. A spec without rows behaves as before. |

### `[[arena.travel]]` (person)
Each row is a claim on the option (OpInterceptors): nothing is bound to the npc or loc, so a quest's own handler of it keeps working where the row yields. Only `unless` makes a row yield: another claim on the same option (a clue scroll step on the npc, which is an interceptor too) is not guaranteed to win over it, so a row whose option such a step also wants needs an `unless` for it.

| key | type | meaning |
|---|---|---|
| `npcs` | [npc] | The npcs whose option it is (a multinpc's base may be listed: its forms' option counts). One of `npcs`, `loc`. |
| `loc` | loc | The loc whose option it is (a multiloc's base: its form's option). One of `npcs`, `loc`. |
| `op` | string | The option's label; it must be on the npcs (in one slot) or the loc (boot fails otherwise). |
| `to` | `[x,z,l]` | Where the option takes the player. |
| `offer` | string | An npc row's line before the trip, then `options`: two lines, the first goes, the second stays. Without it the option goes at once. |
| `options` | [string] | The two answers to `offer` (needs `offer`). |
| `unless` | [table] | Varbit ranges (as `refuse`'s, without `message`): while every one holds the row yields, and the option is whatever else binds it (a quest that still wants the npc). Each varbit must exist (boot fails otherwise). |
| `unless_also` | [table] | Opt-in, needs `unless`: a second set of ranges, for a quest that wants the npc in two stretches. While every one of these holds the row yields too. Checked as `unless`'s ranges are. |

Not a spec key: content code may set one refusal per boss (`BossTravel.setRefusal(key) { player, to -> line or null }`). A row that doesn't yield asks it first; a line is said instead of the trip (the npc speaks it, a loc row's is a game message), null goes on as before. Dragon Slayer II: Torfinn's trip to Ungael once the quest's release is open (a flag the spec can't read).

## `[top_damage_reward]` (person; a boss whose players share a reward by damage: the Gemstone Crab)
| key | type | meaning |
|---|---|---|
| `count` | int | How many players, by damage dealt to him (1 to 64): the ranking is kept by the toolkit (`BossTopDamage`) from every hit that lands, not the 16-entry hero list. Ties: who hit him first. |
| `remains` | npc | The npc left where he was when he goes (`BossTopDamage.leave`, called by his own code): only the ranked players may take its reward, once each; a player who logs out loses theirs. |
| `ticks` | int | How long the remains stand. |

All three are needed. With `[npc] undying = true` (no blow kills him: each leaves him at full hitpoints) his own code
says when he goes; `undying` refuses `last_blow_back_to`, `gives_up_at`, `respawn_ticks`, `death_ticks` and `[drops]`,
which need a death.

## `[drops]`
`table = "<npc id>"` points to the generated block in `api/death/.../drop_tables.tsv`. It is
never written by hand: the drop tool generates it from the Wiki, and the bosses' TOML is passed
to it so that boss npcs that are never world-spawned still get their table. Pets are not listed
here; `content/other/pets` rolls them at Wiki rates with dupe protection.

## A new boss also needs (checked by "every boss" tests a focused run doesn't name)
- Clue rows in `api/death/.../clue_drops.tsv` for its main npc id, from the Wiki's DropsLineClue lines
  (`BossClueDropsTest`), or its name in that test's NO_WIKI_CLUE with the reason.
- `cannon = false`: a row in `CannonNoGoAreas` (content/other/multicannon) with the Wiki's message and the arena box,
  or, for a boss whose infobox says immunecannon = Yes, all its npcs (`main`, `variants`, `spawns_as`) in
  `CannonImmuneNpcs` with a never-fires test (`MulticannonFiresTest`). NO_DECISION_BASELINE there only shrinks
  (rsmod-backlog#1480).
- Name `*BossClueDropsTest*,*MulticannonFiresTest*` (`:content:quests:integration`) in the item's focused run.

## `[tips]`
`lines = [...]`: shown once (the first time the player fights the boss), the first line also on
the boss's examine.

## Generated test (one per spec, `BossSpecFightTest` parameterised over `specs/*.toml`)
For each spec, the test checks:
- A real attack op is used, and the boss is visible to the player.
- The player takes damage with auto-prayer off.
- Protect prayer blocks each declared style.
- Each phase and each special fires once. HP and chance are forced through test-only seams.
- A loot roll lands: all of `always` drops at the death tile.
- The arena resets on leave, on death and on logout/login: the boss is back at full HP and in its spawn state.
