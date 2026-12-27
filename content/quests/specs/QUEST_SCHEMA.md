# Quest spec format

**schema_version = 5.** Every spec starts with `schema_version = 5` (v1-v4 specs still load:
each version only adds). The loader rejects other versions. Stream A (world) owns this file: changes are versioned here (see Changelog) and
announced to the manager.

One TOML file per quest in `content/quests/specs/<key>.toml`. `QuestSpecEngine` (content/quests
`framework/spec`) runs every spec over the existing framework: `QuestDef`, `QuestTalk`,
`QuestDialogue` sections, `JournalStages`, `QuestRewards` and the `blocks/*` (HandIns, TempSpawns,
LockedPassages, QuestDrops, Followers). Anything the vocabulary below can't say goes through a
**named hook** in Kotlin (`hook = "..."` on a rule, or `[quest].hooks`), the same way boss specs
work. A quest is never forked into its own engine, and a spec never contains Kotlin.

**Kotlin anchor (required).** Every spec'd quest keeps one script in its package (the anchor):
its companion declares the `QuestDef` (name/complete/QP/reward lines read from the spec, the
progress var and scroll obj as literal `find(...)` refs in the anchor's refs objects), and its
`startup()` calls `with(spec) { bind(QUEST_DEF, "<key>", Anchor::class.java) }` (QuestSpecRunner).
Named hooks are registered by the anchor too: build a `QuestSpecHooks()` with
`action("name") { npc -> ... }` / `predicate("name") { player -> ... }` and pass it to `bind`;
every name in `[quest] hooks` must be registered (the boot fails otherwise). `action("name", ClickedLoc) { loc -> ... }`
(2026-12-26) is an action that takes the clicked loc (a puzzle's plinth, a door by its tile): only an `[[interact]]`
loc rule may run it, and one run from a talk, an npc or a held-item rule fails the bind. `rewrite("[token]") { player ->
... }` stands for a transcript placeholder in the spec's lines (one in no line fails the bind). The anchor keeps QuestAudit attribution,
BuiltQuests and the playthrough's script list unchanged.

**Built so far (v3).** The loader rejects anything not yet built, so a spec never carries
vocabulary that is silently ignored. Built: `[quest]` (incl. `hooks`, `list_row`), `[requirements]` (quests,
skills, qp, refuse), `[items]`, `[[journal]]`, `[[talk]]` (rules incl. `start`,
conditions/options/visible/use_items/authored, `default`), `[[interact]]`, `[[spawns]]` (key, npc, at,
lifetime, attack), `[[followers]]` (key, npc, when), `[[drops]]` (npc, obj, count, when),
`[rewards]` (lines, xp, items, choice, keep), `[test]` (read by the playthrough generator only). Predicates: all.
Actions: all. **Not built yet:** `rewards.unlocks`, `[[passages]]`, `[[hand_ins]]`, `[[diary]]` (use the `diary:` action), `spawns.when` /
`despawn_when`, `followers.max_jump` / `lost_section`, `drops.once`. The rest of this document is the agreed
contract; each part is switched on as a quest needs it, with a changelog line here.

Sources, marked on each key below:
- `[wiki]`: from the OSRS Wiki (quest page, Quick guide, `Transcript:` page, Infobox Quest),
  filled by `rsmod-build-scripts/quest_spec_gen.py` from `~/code/wiki-cache`.
- `[cache]`: an internal name from `.data/symbols` (npc/obj/loc/varp/varbit/stat/seq…). Every
  name is checked by questlints (symbols exist, right kind).
- `[qh]`: from Quest Helper (`tools/quest-check/qh_steps.tsv`); the spec names the QH quest key and
  questlints checks the stage values line up.
- `[person]`: written or reviewed by a person. Any value the Wiki doesn't give is marked with a
  `# Authored (not Wiki).` comment on the line, as in Kotlin.

## Expressions

Conditions (`when`, `if`, `[talk.conditions]` values) are strings; a list means all must hold.

| predicate | true when |
|---|---|
| `state=N`, `state<N`, `state>=N`, `state in A..B` | the quest's progress value (`complete` may be used for N) |
| `started`, `complete`, `not_started` | shorthands for `state>0`, `state>=complete`, `state=0` |
| `carries:<obj>[:n]` | inventory holds n (default 1) |
| `carries_all:<set>` / `carries_any:<set>` / `carries_none:<set>` | over an `[items]` set |
| `wears:<obj>` | worn (v5) |
| `owns:<obj>` | inventory, worn or bank (v5) |
| `inv_space` / `inv_space:<n>` | at least 1 / n free inventory slots (v5) |
| `at:<x1>,<z1>,<x2>,<z2>[,<level>]` | the player stands in that box, corners inclusive (v5; pub vs ship) |
| `handed:<hand_ins key>[:<obj>]` | every item (or that one) of the hand-in list is marked (v5) |
| `can_hand_in:<hand_ins key>` | the player carries an item of the list that isn't marked yet (v5) |
| `handing:<obj>` | inside a hand-in item's section: that item is the one being handed (v5; one shared section) |
| `flag:<varbit>` / `not_flag:<varbit>` | varbit is non-zero / zero |
| `var:<varp\|varbit><op><n>` | e.g. `var:dttd_tour_citizens=1` |
| `quest:<key>` / `quest_started:<key>` | another spec'd or built quest is complete / started |
| `skill:<stat>>=<n>` | current level (`base:<stat>>=<n>` for unboosted) |
| `follower:<key>` | the named follower is out |
| `killed:<spawn key>` | the player's own spawn under that key died (not despawned) since its round started (v5 ext 11; in memory: a round start, a death or teleport via `endRound`, and a logout clear it; the kill that runs counts itself) |
| `hook:<name>` | a Kotlin predicate registered under that name |
| `!<predicate>` | negation |

Actions (`then`, `do`, `[talk.options]` values) are strings run in order:

| action | does |
|---|---|
| `set_state:N` | progress value (journal/QH follow it) |
| `set_flag:<varbit>` / `clear_flag:<varbit>` / `set_var:<var>=<n>` | vars |
| `add_var:<var>+<n>` / `add_var:<var>-<n>` | add to a var (v5; counters) |
| `hand_in:<hand_ins key>` | run a `[[hand_ins]]` list (v5); fails the rule when nothing is ready |
| `take:<obj>[:n]` / `take_all:<set>` | remove from inventory (fails the rule if missing) |
| `give:<obj>[:n]` | add, dropped at the feet when full |
| `section:<title>` | run that `.dialogue` section with this rule's npc (titles are the transcript's) |
| `spawn:<spawn key>` / `despawn:<spawn key>` | a `[[spawns]]` entry |
| `follow:<follower key>` / `unfollow:<follower key>` | a `[[followers]]` entry |
| `tele:<x>,<z>,<level>` | telejump (static areas only; no instances) |
| `xp:<stat>:<amount>` | xp outside the reward (rare: mid-quest xp) |
| `complete` | `completeQuest` (rewards come from `[rewards]`, the scroll shows) |
| `diary:<DiaryTask>` | complete an achievement diary task |
| `mes:<text>` | game message |
| `hook:<name>` | a Kotlin action registered under that name (fights, puzzles, cutscenes) |

## `[quest]`

| key | type | source | |
|---|---|---|---|
| `key` | string | person | file name, snake_case |
| `name` | string | wiki | exact Wiki title (journal/quest list row derives from it) |
| `wiki_page` | string | wiki | page title for the generator and lints |
| `varp` / `varbit` | string | cache | exactly one: the progress var |
| `complete` | int | qh/wiki | progress value at completion |
| `quest_points` | int | wiki | |
| `scroll_obj` | string | cache | the reward scroll's item |
| `dialogue` | string | wiki | the `.dialogue` file name (no extension) in the anchor's resource package (generated from the `Transcript:` page) |
| `qh` | string | qh | Quest Helper key (`impcatcher`) |
| `hook_states` | table | person | `hook name = [states]`: the progress values a `hook:` action can set (`complete` allowed); `"kotlin:<name>" = ["A->B", ...]` declares a transition Kotlin makes with no spec action (an `onOpNpcU` handler), or `[N]` from any state. The grader walks set_state/complete/hook transitions from 0 and fails (`missing_step`, progression) when `complete` is unreachable; an undeclared hook sets nothing. |
| `def_name` | string | optional | The QuestDef's name when it differs from `name`/`wiki_page` (RFD subquests: page "Recipe for Disaster/Freeing Pirate Pete", def "Freeing Pirate Pete"). Used for the journal/list row and QuestDef lookups; subquest requirement links also match it. Absent = `name`. |
| `list_row` | string | cache | only when the dbrow isn't `quest_<name letters>` |
| `hooks` | list | person | Kotlin hook scripts this quest needs (by name) |
| `leave_hooks` | table | optional | `hook name = [stage conditions]` (`state=N`, `state in A..B`, `state>=N`): clean-up hooks the anchor registers with `hooks.leave("name") { player -> }`, run for a player in those stages as they log out, log in (after a restart) or die (QuestLeaveHooks). They only clean up: a plain call (it can't hold a logout, login or respawn), a throw is logged and stops nothing, a stage it changes is put back. Refused at load: an empty table, a name not in `hooks`, an empty list, a condition that isn't a stage; at bind: a name with no `leave()`, a `leave()` the key doesn't name, a leave hook run as `hook:`. Absent = nothing runs. Used by: dragon_slayer_ii (`voyage_ashore`, the ship at 175). |

## `[requirements]`

`quests = ["<key or Wiki name>", ...]`, `skills = [{ stat = "attack", level = 15, boostable = false }]`,
`combat = <n>` (combat level, v4), `qp = <n>`. Checked before the start rule runs; the start rule shows the Wiki's
refusal section when they fail (`refuse = "<section>"` on `[requirements]`).

## `[items]`

Named obj sets, used by the `*_all` / `*_any` predicates and `take_all`:
`beads = ["red_bead", "yellow_bead", "black_bead", "white_bead"]`.

## `[item_sources]` (v5 extension, 2026-12-09; SpecPlayer only)

Where a player gets a quest item, for the self-playing runner (the game never reads it):
`red_bead = "drop:imp@3100,3250,0"` (kill it there, pick the drop up), `bucket = "spawn:3225,3290,0"`
(a ground spawn), `egg = "locker:chickencoop/Take@3230,3298,0"` (a loc op; `/<op>` defaults to
Search), `pot = "shop:generalshopkeeper1@3212,3247,0"` (walk there, Trade, Buy-1 clicks; coins are
granted as a `setup` supply row; without `@tile` the item is granted = gap), `rope = "supply:"` (a Wiki
{{Quest details}} "items required" item the player brings in: granted when missing, logged as a
`setup` row; anything obtained DURING the quest needs a real shop/drop/spawn/locker/make source),
`lit_lantern = "make:tinderbox>unlit_lantern"` (v5 extension 4: made in the backpack, the first obj used on
the second; both are sourced first, an `[[interact]]` obj/use rule of the pair must give it, and it is made
once a run; extension 5: `make:<loc>><obj>` uses the obj on a loc, e.g. a sink or an altar: an `[[interact]]`
loc=<loc> use=[<obj>] must give it and `[test].loc_at` must place the loc). An item a guard needs
(`carries*`, `handing:`, `can_hand_in:`) with no source and no `[[drops]]` row is granted when
missing and reported as a `grant` gap (the grader warns `item_source`).

## `[specplayer]` (v5 extension 3, 2026-12-09; SpecPlayer only)

`[specplayer.pins]` `<varp|varbit> = { value = N, reason = ".." }`: a var SpecPlayer sets before
the run that the quest's Kotlin also writes, declared instead of reported as `stand_in`. Every pin
is a TSV `pin` row (var, value, reason); a blank reason or a pin on the quest's own state varp/varbit
fails the load and speclint (`pin`). New or changed pins get checker rule-9 review. SpecPlayer also
stages `[requirements]` (prereq quests completed, skill levels set) as `setup` rows; never the
quest's own state.

## `[[journal]]`

The journal text comes from `framework/journals/<list_row>.journal` (already generated). These rows
only say which step shows when it differs from the progress value (the JournalStages snapshot):
`{ when = ["state=1", "carries_all:beads"], step = 2 }`. First match wins; no match = the value.

## `[[talk]]`

One block per npc group: `npcs = [...]` (cache; every multinpc child that carries Talk-to).
- **Shared npcs (v3).** Talk-to binds through `QuestTalk`, like hand-written quests: the block is
  this quest's entry on the npc, wanted while one of its rules' `when` holds. When several quests
  want the player, QuestTalk shows its "Speak about ..." menu; when one does, it runs directly.
  So a spec may name an npc another quest already uses (Ur-tag: DttD and ASH). Keep `when` tight:
  a rule that holds at a stage with nothing to say for this quest puts it in the menu there
  (SharedNpcTalkTest fails that). Post-quest rules only with a real post-quest transcript section.
- `default = true` (v3): the block is also the npc's conversation when no quest wants the player
  (`QuestTalk.default`; one per npc, a second fails the boot). For npc standard dialogue a quest
  owns, e.g. Hazelmere before/after EoG.
- `wants = [predicates]` (opt-in): the quest is in a shared npc's menu only while all of these hold,
  as well as "while any rule holds" (it only narrows: never an offer with no rule to run). For a `default` talk with plain lines before and after the
  quest that must not offer it there (the Myreque members, shared with In Aid of the Myreque).
  Non-empty, built predicates only; absent, nothing changes.
- `use_items = [...]` or `use_items = "<set>"`: using any of these on the npc runs the same talk
  (HandIns.useOnTalk); the no-Talk-fallback rule makes the generator flag npcs with no transcript.
- `[[talk.rules]]`: tried in order; the first whose `when` holds runs. `start = true` marks the
  quest-start rule: `[requirements]` are checked first, and on failure the `refuse` section runs
  instead (a game message when the transcript has none).
  - `when`: conditions. `section`: the transcript section to run. `then`: actions after it.
  - `after = [{ if = "...", do = [...] }]`: checked after `section` (e.g. the hand-in that follows
    "If the player already has all four beads").
  - `marks = { "<line>" = ["set_state:<n>"] }` (extension 7): resume points inside `section`. When
    that line is spoken, the stage moves to n (forward only: a higher stage stays). Only `set_state`,
    and only on a rule with `section`. Each line must be in the section (else the boot fails).
  - `from = "<line>"` (extension 7): run `section` from this line on (it, its following lines, then
    outward what follows each enclosing branch). The line must be in the section exactly once. For the
    Transcript's "Talking ... after starting ..." resumes of a chat that was closed part-way.
  - `until = "<line>"` (2026-12-26): run `section` up to and including this line, then stop: a scene that
    breaks part-way (a teleport, a new place), its rest picked up by a later talk's `from`. The line must be
    one of the section's own (top-level) lines, said once; not with `from`, and only on a rule with `section`.
  - `before = [...]` (2026-12-26): actions run before `section`: where the chat happens (a teleport into
    the scene's room). Only `tele`, `spawn`, `despawn` and `mes` (nothing a closed chat could lose), and
    only on a rule with `section`.
  - `authored = { mood = "happy", text = "..." }`: a line the Wiki has none for, instead of
    `section` (`# Authored (not Wiki).`). Only for post-quest chatter.
- `[talk.conditions]`: transcript `cond` text → predicate (the dialogue's branch lines).
- `[talk.options]`: transcript option label → actions (e.g. `"Yes." = ["set_state:1"]`).
- `[talk.visible]`: option label → predicate (hide an option until it applies).
- `[talk.speakers]` (2026-12-26): `<transcript speaker> = "<npc>"` for this talk's sections only, over the
  quest's `[speakers]`: a scene whose people are other npcs of the same names (the vault's Dallas, the
  Varrock meeting's leaders). Each npc must exist and each name must say a line (the bind fails).
  `[interact.speakers]` is the same for an `[[interact]]` (a scene that starts at a door).

## `[speakers]` (v5 extension 6, 2026-12-22)

`<transcript speaker> = "<npc>"`: the chathead for that speaker's lines when a section has
several npcs talking (Roving Elves: Eluned's lines in "Talking to Islwyn or Eluned"). Without it,
every npc line shows the talked npc's head. Each npc must exist (load fails, speclint `sym`) and
each name must say a line in the spec's dialogue (load fails).

## `[[interact]]` (v2)

A loc or npc op other than Talk-to, or an item used on one: `loc = "<loc>"` or `npc = "<npc>"`,
and `op = "<menu label>"` or `use = [<objs or one [items] set>]`. Then `[[interact.rules]]`,
`[interact.conditions]`, `[interact.options]` as in `[[talk]]`; `section` is optional (pure
action rules: dig, search, untie) and `authored` needs an npc. E.g. the ASH dig site:
`{ loc = "...", use = ["trowel"] }` with rules `{ when = ["state=2", "!carries:artefact"],
then = ["give:artefact", "mes:..."] }`.

v5 extension 10: `ap = <tiles>` on a loc op (1..10, a whole number): the op also runs from up to that many tiles
with line of sight, for a loc no tile beside it reaches (debris in water); the walk-up op stays bound too. Refused at
load when not a whole number, out of range, not on a loc, or without an op. The hook it runs still checks where the
player stands.

v4: `obj = "<held obj>"` with `use = [<objs or one [items] set>]` is an item used on a held item,
in either order (Dig Site's held item-on-item step). `obj` takes `use` only; ops on held items
are not built yet. A combination another plugin already binds fails the boot (fail closed).

## `[[spawns]]`, `[[followers]]`, `[[passages]]`, `[[drops]]`, `[[hand_ins]]`, `[[diary]]`

- `spawns`: `{ key, npc, at = [x,z,level], when = [...], despawn_when = [...] }` (TempSpawns, per player).
  Extension 11: `aggro_range = <tiles>` (1..10, a whole number; absent = off): the spawn goes for its owner, only
  them, once they are that close on its level with line of sight and not in a chat, a jump or a scene.
  `owner_only = true` (extension 11, absent = off): nobody but its owner fights it. In single combat anyone else's
  Attack or spell is refused ("Someone else is fighting that."); a hit from them that gets past it (an area spell, a
  thrall, a cannon) lands 0. It is its type's one hit rule: a type another script binds one for refuses at start.
  `keep = true` (absent = off): one whose lifetime runs out unkilled comes back where it stood while its owner is
  online, from any `spawn:` (a before-rule's too) or Kotlin spawn under its key that asks for keep; its despawn, its
  kill or the owner's logout ends it.
- `followers`: `{ key, npc, when = [...], max_jump = 12, lost_section = "..." }` (Followers).
- `passages`: `{ loc, when = [...], refuse = "<section or message>", to = [x,z,level] }` (LockedPassages).
- `drops`: `{ npc, obj, when = [...], once = true }` (QuestDrops).
- `hand_ins` (v5): `{ key, items = [{ obj, mark, section? }], per_talk = 0, last?, another?, then = [...] }`.
  `mark` is a varbit/varp (non-zero = handed), `<var>:<bit>` (one bit of it) or `<var>=<n>` (handed
  at n or more; marking writes n: dig-spot varbits that count 0 buried, 1 dug, 2 handed). The `hand_in:<key>`
  action takes each carried, unmarked item (at most `per_talk`, 0 = all), marks it and runs its
  `section`; then `last` + `then` when every item is marked, else `another`. Call it from a
  `[[talk]]` rule (`when = ["can_hand_in:<key>"]`); use_items on that talk covers item-on-npc.
- `diary`: `{ task = "LumbKeldagrimTrain", on = "hook:<name>" | "loc:<loc>" | "npc:<npc>" , when = [...] }`.
- `kills` (2026-12-26): `{ npc, when = [...], do = [...] }`: the npc's death credits its hero while `when` holds (`share = true`, extension 10: everyone who damaged it and is still near; `wait = { when, ticks }`, extension 12: a busy player's lines play once they are free, see below).
  `do` takes var actions only (set_state, which moves the stage forward only; set_flag, clear_flag, set_var,
  add_var), at once, then lines (section, mes); anything else fails the load. Extension 11: also `spawn:`/`despawn:`
  (the next of a wave; nothing for a player gone in the same tick). An `owner_only` spawn's kill credits its owner only;
  any other npc's, a personal spawn's too, its hero as above (who killed it, not who it came for).
- `[quest] rounds` (extension 11): `round name = [spawn:/despawn: actions]`. The anchor starts one by name only
  (`hooks.startRound(player, "name")`, `hooks.endRound`): no other action can run, so the fight stays the spec's.
  Starting it clears what the player killed of it (`killed:`) and spawns each npc not already alive (twice = once);
  ending it takes them away. Refused at load: an empty table, an empty round, any other action, an unknown key.
- `[quest] hazards` (extension 11, off by default): `name = { every, land_ticks, tile_spotanim, land_spotanim?,
  damage = [on the tile, within one tile?], when = [predicates] }`. While every `when` predicate holds for a player
  (the same predicates as anywhere else, e.g. `state in a..b`, `at:`), one falls on the tile they stand on every `every`
  ticks, its `tile_spotanim` on that tile each tick until it lands `land_ticks` later; it hits typeless (prayer takes
  nothing off) only the player it fell at, `damage[0]` on the tile and `damage[1]` within one tile (the boss toolkit's
  AoeTarget rings). None falls while they are in a chat, a jump or a scene; one already falling lands without damage
  if they are in one by then, or if `when` no longer holds. A logout ends a player's; a login starts clean. The warning
  is a map spotanim: bystanders see it, but are never hit. Refused at load: not a table, an empty one, an unknown key,
  `land_ticks` below 1, `every` below `land_ticks + 1` (one falls at a time), a damage list that is empty, longer than
  two or not whole numbers from 1 to 255 (one hitsplat), no `tile_spotanim`, a missing or empty `when`, a bad
  predicate; a spotanim the cache doesn't have fails the bind.

## `[[external]]` (v5)

`{ loc = "<loc>" | npc = "<npc>", owner = "<Kotlin class>", op = "<op>"? }`: a loc/npc the quest's
code binds outside the spec (hooks, scripts). Documentation for linters and graders; the runner only
checks the name exists. Exactly one of loc / npc.

## `[rewards]`

`lines = [...]` (scroll text, Wiki order), `xp = [{ stat = "magic", amount = 875 }]` (the xp
modifiers apply, as `QuestRewards` does), `items = [{ obj = "amulet_of_accuracy", count = 1 }]`,
`keep = [{ obj, count, always }]` (QuestRewards.keepItems: an item got mid-quest that the player keeps; the real
ending never grants it, `::questcomplete` tops it up to `count` unless `always`; refused if also in `items`, listed
twice or `count` < 1; an unknown obj fails the boot), `unlocks = ["..."]` (documentation).
v5: `choice = [{ obj, count }]` documents an in-dialogue pick (Roving Elves' bow or shield): the
`hook:` that grants one owns it; the reward hook never grants these.

## `[test]`

For the generated playthrough: `start = [x,z,level]`, `scripts = [...]` extra plugin scripts the
runner loads besides the quest's (PlayerHitScript, NpcHitScript, TempSpawnsScript come by default),
and `npc_at = { <npc> = [x,z,level] }` real toml spawns (the runner snaps to spawns within 12 tiles,
so give the real one). `loc_at = { <loc> = [x,z,level] }` (v5 extension 4, SpecPlayer only): where a loc the spec's
`[[interact]]` uses stands; SpecPlayer walks there instead of looking around the player (Lunar's jinx
symbols are on different decks).

## Changing the format

- Each change bumps or extends a version here, with a Changelog line, and is announced to the manager.
- **Tools ship with the format (Ryan, 2026-12-08).** A format change ships with speclint and grader
  support for it (`tools/quest-check`): either in the same branch, or in a paired devops branch
  merged into the same bundle. No schema feature reaches main, or any quest spec, before the tools
  understand it. CI lints with the branch's own `tools/quest-check`, so a spec using a new field
  needs that tools branch merged in before it is pushed.

## Rules

- Dialogue is the Wiki transcript; a talk with no transcript section is an error unless it is an
  `authored` post-quest line.
- No instances: Wiki instances become static areas, as with bosses.
- One spec per quest. A quest that needs new systems (a minigame, a transport) builds them as
  their own module and calls them through `hook:` names; the spec stays declarative.

## Changelog

- 1 (2026-12-08): first version.
- 1 (2026-12-08, clarification): Kotlin anchor rule; `dialogue` is a file next to the anchor; "Built so far" list.
- 2 (2026-12-08): additive. `[[interact]]` (new); `start = true` on rules; `[requirements]`,
  `[[spawns]]`, `[[followers]]`, `[[drops]]`, `[quest] hooks` built; predicates flag/var/quest/
  skill/base/follower/hook and actions vars/spawn/follow/tele/xp/diary/hook built. Unknown keys
  inside a built table now fail the load.
- 3 (2026-12-08): additive. Shared npcs: `[[talk]]` binds Talk-to through QuestTalk.register
  (wanted while a rule applies) and use_items through HandIns.useOnTalk, so specs share npcs with
  other quests (Ur-tag); `[[talk]] default = true` (QuestTalk.default); `[quest] list_row` built.
- 4 (2026-12-09): additive. `[requirements] combat = <n>` (combat level, checked with the other
  requirements; Dream Mentor 85). `[[interact]] obj = "<held obj>"` + `use`: item on held item,
  either order (Dig Site); exactly one of loc / npc / obj per interact.
- 5 (2026-12-09): additive. Predicates `owns`, `wears`, `inv_space[:n]`, `at:` box, `handed`,
  `can_hand_in`, `handing`; actions `add_var`, `hand_in`; `[rewards] choice` (documentation). `[[hand_ins]]` (per-item marks, `per_talk`, last /
  another / then) and `[[external]]` (documentation). Deferred: loc swaps (use `hook:`),
  take-all-of-obj, per-section options, `followers.lost_section`.
- 5 (2026-12-09, extension, devops): additive. `[item_sources]` (obj -> shop/drop/spawn/locker),
  read by SpecPlayer only; loader + speclint (`item_source`) + grader warn (`item_source`) + loader test.
- 5 (2026-12-09, extension 2, devops): additive. `shop:<npc>@x,z,level` (the shopkeeper's tile) is
  walkable; SpecPlayer HookDrivers (test-side, per quest + hook name) play `hook:` / `kotlin:` edges.
- 5 (2026-12-09, extension 3, devops): additive. `[specplayer.pins]` (loader + BUILT_KEYS + speclint
  `pin` + loader/speclint tests; the grader ignores it: test-only). SpecPlayer stages requirements,
  reports `stand_in` / `pin`; SpecPlayAllTest plays every spec against a shrink-only baseline.
- 5 (2026-12-09, extension 4, devops): additive. `[item_sources]` `make:<used>><target>` (loader +
  speclint `item_source` incl. the giving `[[interact]]`; the grader counts it as a source) and `[test].loc_at`
  (harness + speclint `expr_shape`/sym; the grader ignores `[test]`). SpecPlayer makes items once a run and
  walks loc_at tiles. Tools tests cover both.
- 5 (2026-12-09, extension 5, devops): additive. `make:<loc>><obj>`: the first name may be a loc with an
  `[[interact]]` loc/use rule giving the item (speclint `item_source`: the rule and a `[test].loc_at` tile;
  the grader counts it as a source like any make:). SpecPlayer uses the obj on the loc at its tile, and walks
  a talk's menus out (`action end`, else the first option that doesn't loop back) when the spec names no option.
- 5 (2026-12-22, extension 6, worker 2): additive. `[speakers]` (speaker name → npc chathead for
  multi-npc sections): loader + BUILT_TABLES + bind checks (npc exists, name speaks) + speclint `sym`.
- 5 (2026-12-26, extension 7): additive. `[[talk.rules]]` `marks` (line -> `set_state:<n>`, forward only) and
  `from` (run the section from a line); bind fails on a missing line or a `from` not said exactly once
  (QuestSpecs.resumeErrors). Hooks get `onLine`.
- 5 (2026-12-26, extension 8): additive. `[[kills]]` (an npc death credits its hero: var actions at once, then lines);
  hooks `rewrite("[token]")` (a transcript placeholder; bind fails on a token in no line) and `action("name", ClickedLoc)` (an action
  that takes the clicked loc; bind fails when one runs from anything but an `[[interact]]` loc rule). Talk rules' `until`
  (stop a section after one of its own lines; refused on no or two matches, inside a menu, with `from` or without a
  section), `before` (tele/spawn/despawn/mes ahead of the section) and `[talk.speakers]` / `[interact.speakers]` (one
  talk's or interact's own chatheads over `[speakers]`).
- 5 (2026-12-26, extension 9): additive. `[quest] leave_hooks` (clean-up hooks on a logout, a login or a death, for
  the stages each states; hooks `leave("name")`): loader, bind and speclint `leave_hooks` refusals; QuestLeaveHooksTest
  and QuestSpecsTest cover it. A quest without the key behaves as before.
- 5 (2026-12-26, extension 10): additive. `[[interact]] ap = <tiles>` (above) and `[[kills]] share = true` (off by
  default): every player who damaged the npc, is still within 15 tiles of it on its level and meets `when` gets the
  kill's actions, each once; without it only the hero, as before. Loader refusals and QuestSpecsTest; speclint reads
  `share` from the loader's built keys and checks no [[interact]] keys. Dragon Slayer II's battle uses both.
- 5 (2026-12-26, extension 11): additive. `[[kills]] do` may run spawn:/despawn:, `[quest] rounds` (spawn lists the
  anchor starts by name), the `killed:<spawn key>` predicate, `[[spawns]] aggro_range` and `owner_only` (both off by default), with
  `hooks.leave` told which it is (logout, login or death), and `[quest] hazards` (off by default). Loader refusals and QuestSpecsTest; a quest without the
  keys behaves as before. Dragon Slayer II's grand ship (185-194) uses them.
- 5 (2026-12-27, extension 12): additive. `[[kills]] wait = { when = [...], ticks = N }` (opt-in, off by default): the
  kill's section/mes lines, if the player is busy at the kill (a level-up's box, an interface), play once they are free
  (and not at 0 hitpoints, a death on its way: also at the kill itself, for a kill with `wait`),
  while every `when` holds, for at most N ticks (1..500); past that, or once one fails (or a logout), they are dropped,
  as without it. The var actions run at the kill either way. Refused: no lines, no `when`, ticks out of range, with
  `share`, not a table, any other key (QuestSpecKillWaitTest). Dragon Slayer II's arrival scene (the rune dragon's kill)
  uses it; no other quest's kills change.
