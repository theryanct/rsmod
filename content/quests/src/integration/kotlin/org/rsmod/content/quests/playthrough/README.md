# Quest playthrough runner

A headless test player plays a quest from scratch, one step per OSRS Wiki Quick guide step,
through the real event bus and the quest's real plugin script. It catches wrong bindings (a quest
bound on a multinpc child while the world spawns the op-less base), missing handlers, wrong items,
wrong option labels and state bugs.

Files:
- `PlaythroughDsl.kt`: the step DSL (`playthrough(...) { ... }`).
- `PlaythroughRunner.kt`: runs the steps against a `GameTestScope` and drives dialogue.
- `PlaythroughSupport.kt`: harness helpers (injected deps, sym-name lookup, the `QuestTalk` reset,
  access to the real map locs).
- `F2pPlaythroughTest.kt`: Cook's Assistant, Sheep Shearer, The Restless Ghost, Rune Mysteries and
  Imp Catcher.
- `RelogPlaythroughTest.kt`: interruption tests that log out and back in mid-quest (`relog()`).

## Running

CI only (no local gradle on the dev machine):

```
./gradlew :content:quests:integration --tests '*Playthrough*'
```

Nightly CI runs `./gradlew integration` after `install`, which includes these tests. The branch
compile workflow (`compileKotlin`) does not compile `src/integration`; the fast check is
`./gradlew :content:quests:compileIntegrationKotlin`. Each step
prints a line like `PLAYTHROUGH Cook's Assistant step 3 Talk-to cook: state 0 -> 1`, and each menu
choice prints `... menu: picked "Yes." from [Yes., No.]`. The lines are in the test report's
standard output.

## Adding a quest

1. Read the quest's `Quick_guide` on the OSRS Wiki and its Kotlin code under
   `content/quests/src/main/kotlin/.../<quest>/`: which npc/loc/obj it binds, which transcript
   section each state runs, and which state each step sets.
2. Look up the world spawn of each npc (`npcs.toml` in the area/quest modules) and pass it as
   `at = coords("level_mx_mz_lx_lz")`. Name the npc the world spawns (for example `head_wizard`, the
   multinpc base), not the variant the quest binds. That is the point of the test.
3. Pick the menu labels from the quest's `.dialogue` transcript. Only menus with 2-5 options are
   shown; a lone `option` node runs without a menu, so leave it out.
4. Add a `@Test fun GameTestState.\`<quest> playthrough\`() = runPlaythrough(playthrough(...) {...})`
   to a test class annotated `@Execution(ExecutionMode.SAME_THREAD)`.
5. If the script exposes a real bug, keep it asserting the correct OSRS behaviour and mark it
   `@Disabled("<bug>")` with a comment that explains the bug.

```kotlin
playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
    talk("cook", at = coords("0_50_50_8_15"), options = listOf("What's wrong?", "Yes."))
    expectState(1)
    give("pot_flour")
    talk("cook")
    expectComplete()
}
```

## Step DSL

Npcs, locs and objs are sym names (what `find("...")` takes). For every action step, `options` are
the menu labels to pick, in order, one per menu that opens. Every other dialogue page is clicked
through.

| Step | What it does |
| --- | --- |
| `give(obj, count = 1)` | Adds the items to the inventory (gathering and skilling aren't tested). |
| `talk(npc, options, at)` | `npcOp(npc, "Talk-to", ...)`; a dialogue must open. |
| `npcOp(npc, op, options, at, expectDialogue = true)` | Clicks the op with that label. |
| `locOp(loc, op, near, options, radius = 8, expectDialogue = false, closeAt = null)` | Clicks a loc op; with `closeAt` (`CloseAt.Box` / `AfterPages(n)`) the dialogue is closed part-way, as for `talk` / `useOnNpc` / `useOnLoc`. |
| `useOnNpc(obj, npc, options, at, expectDialogue = true)` | Uses an inventory item on an npc. |
| `useOnLoc(obj, loc, near, options, radius = 8, expectDialogue = false)` | Uses an item on a loc. |
| `useOnHeld(obj, target, options, expectDialogue = false)` | Uses an item on another item. |
| `heldOp(obj, op, options, expectDialogue = false)` | An inventory op; `"A\|B"` tries each label. |
| `wear(obj)` | `heldOp(obj, "Wear\|Wield\|Equip")`. |
| `castOnNpcFrom(spell, npc, dx, dz)` | Stands at the quest-spawned npc's tile + (dx, dz) and casts a spellbook spell (`magic_spellbook:wind_strike`) on it, through `NpcTInteractions` (runes must be carried). |
| `kill(npc, at)` | Spawns the npc and kills it with one hit (see the limits below). |
| `talkAndClose(npc, closeAfter, options, at)` | Talk-to, answer `closeAfter` pages, then close the dialogue as the client's close button does (`CloseModal` -> `ifClose`). The player must settle and no dialogue may reopen: the interruption case. |
| `setLevel(stat, level)` | Sets a stat's base and current level, for a quest's level requirement. |
| `forceState(state)` | Sets the quest state, only past a random roll the runner can't drive (comment which). |
| `setVarbit(varbit, value)` | Sets a varbit a skill tracks for the quest (e.g. catches), like `give` for items. |
| `relog()` | Logs out and back in through the real save/load pipelines (see below); later steps play on the reloaded player. |
| `expectState(n)` / `expectComplete()` | Asserts the quest varp/varbit. |
| `expectCarrying(obj, count = 1)` | Asserts the inventory holds at least `count`. |
| `expectVarbit(varbit, value)` | Asserts a varbit (a quest's sub-state, e.g. a tutorial stage). |
| `expectNotCarrying(obj)` | Asserts the inventory holds none (a hand-in took it). |

Targets:
- **npc**: spawned once at `at` (or next to the staging tile if `at` is null) and reused by later
  steps. The player is teleported to a free tile next to it.
- **loc**: the closest loc named `loc` within `radius` of `near`, or a multiloc whose variants
  include it. The runner looks in the test world first (locs placed earlier or changed by
  scripts). Then it looks in the real map, and copies the loc's type, shape and angle into the test
  world. If neither has it, it places the loc at `near` and logs a `WARN`.

A step fails with a `PlaythroughFailure` that names the quest, the step number and what happened:
- `dialogue never opened`, with an op-binding diagnosis. For a multinpc the diagnosis says when a
  handler resolves on the shown variant but the event is published under the spawned base's id.
- `option label not found: "X"; options seen: [...]`.
- `a menu opened with no option left to pick` or `options never offered`.
- `state unchanged (n) by the last action; expected m`.
- The npc or loc has no such op, the player isn't carrying the item, the step never settled, or a
  dialogue ignored the resume.

## Relog (interruption tests)

`relog()` saves the player to a real SQLite db and loads a fresh player from it, as a logout and a
login do:

- The db is a temp file per playthrough (`TestCharacterDatabase` in `api/testing`). The production
  Flyway migrations run on it, and the account and character rows are created through
  `CharacterAccountRepository`.
- The logout event is published first, so `onPlayerLogout` handlers run, as in
  `PlayerLogoutProcessor`.
- Save follows `AccountSavingService`: `CharacterAccountRepository.save` (coords, `Perm` varps, run
  energy), then every bound `CharacterDataStage.Pipeline.save`.
- Load follows `AccountLoaderService` + `AccountLoadResponseHook.createPlayer`: the repository,
  every `Pipeline.append`, then each segment's `Applier` on a new `Player`. The test scope then
  runs `InvMapInit` and registers the player in the same slot at the saved coords.
- The pipelines are the real `CharacterModule` set binding: inventories, stats, social, GE, GE
  history and collection log.
- The step fails, naming what changed, when a `Perm` varp, a `Perm` inv (inv, worn, bank), a stat or
  the coords differ after the reload. It logs the `Temp` varps and invs it dropped, which a real
  logout drops too.

```kotlin
talk("cook", at = coords("0_50_50_8_15"), options = listOf("What's wrong?", "Yes."))
give("egg")
relog()
expectState(1)
expectCarrying("egg")
```

What a relog loses, as on the live server: `Temp` varps (and varbits on them), `Temp` invs, string
varps (`strVars` are never saved), open dialogues/modals, queues, timers and the interaction. A
quest whose progress lives in any of these restarts that part after a relog. That's a bug a relog
test should catch.

## How it drives the game

- Npc and loc ops are sent as client packets (`OpNpc` / `OpLoc`), on the op slot the client would
  show (multinpc/multiloc resolved). The packet handler, `OpInterceptors`, route and
  `PlayerInteractionProcessor` all run, then the event bus reaches the quest's handler.
- Dialogue: the runner advances one tick at a time. Outgoing messages only live for one tick. It
  reads menu labels from the `chatbox_multi` client script (id 58). It answers every page with a
  `ResumePauseButton` packet through the real `ResumePauseButtonHandler`, using the subcomponent
  the server enabled for it (-1, `objectbox` 0, `chatmenu` 1-based option).
- Before each action, an idle modal (such as the quest-complete scroll) is closed, as a client
  click would close it.

## Strict mode (report only)

`PlaythroughMode.strict` plays a quest the way a client would. `StrictQuestReportTest` runs every
`*PlaythroughTest` class's main playthrough (its enabled test that ends complete with the most
steps) in strict mode and never fails the build:

```
STRICT_QUESTS=1 ./gradlew :content:quests:integration --tests "*StrictQuestReport*"
./gradlew :content:quests:integration --tests "*StrictQuestReport*" -Pstrict=true
```

Report: `build/reports/strict-quest-report.md` + `.tsv` (CI artifact `strict-quest-report`). Env:
`STRICT_FILTER=Cook,Demon` (class-name substrings), `STRICT_SHARDS=n` + `STRICT_SHARD=i` (0-based,
files suffixed `-shard<i>`).

- **Start**: one placement at `strictStart = CoordGrid(...)` (builder property), else on a walkable
  tile next to the first step's target (logged as `strict start`).
- **No teleports**: every step that needs the player somewhere walks there (`StrictWalk.kt`). An A*
  over the real map's collision (the engine's `StepValidator` step rules, doors passable) plans
  the route; each waypoint (16 tiles max) is a real ctrl-click `MoveGameClick` through the
  handler, route request and `PlayerMovementProcessor`; ticks run back to back. A door on the
  path is opened with its real op first. If no path exists on the level (or the target is on
  another level), the nearest reachable ladder / stairs / cave loc whose op goes the right way is
  used and the walk re-planned (8 tries max). Every walk has a 3000-tick budget. Stuck:
  `[NO_ROUTE] no route from X to Y`. The last tiles to an npc or loc are walked by the engine's
  own interaction route (that is where `REACH_REFUSED` comes from). `from =`, `standAt` and
  `npcOpFrom` walk too.
- **Transports** (`StrictTransports.kt`): the planner's A* runs over walking steps plus a
  `TransportGraph` of the server's real transport data: every `loc_transports.tsv` row
  (generic-locs, what TransportFallback moves you by; skill-gated rows only when the player has the
  level) and the npc travel the server implements (Port Sarim <-> Karamja boats, Entrana monks,
  charter ships from `charter.tsv`). Each edge is executed with its real op (loc op, npc op, menu
  pick; a fare is topped up with coins, logged), so the gameplay hooks see it. An op that doesn't
  move the player fails `[TRANSPORT_BROKEN]` (a game bug); a row whose loc isn't in our map is a
  WARN `[TRANSPORT_MISSING]` and planned around. The old nearest-ladder guess is the fallback.
- **Teleports for long legs**: a walk over 48 tiles (or to another level / underground) may start
  with a teleport a real player would use, if A* finds it cheaper in ticks: the standard spellbook
  city teleports (Varrock, Lumbridge, Falador, Camelot, Ardougne, Watchtower, Trollheim; cast with
  the magic tab's If3Button, runes + Magic level granted and the level restored) and jewellery
  (games necklace, ring of dueling, glory, skills necklace, combat bracelet; inventory Rub click +
  destination pick; the item granted and taken back). Grants are WARN lines. A teleport that
  doesn't move the player fails `[TRANSPORT_BROKEN]`. At most 2 per walk. Not yet: house teleport,
  spirit trees, fairy rings, gliders, canoes.
- **Quest-only areas**: `strictTeleportArea(x, z, reason)` in a playthrough declares an instance /
  cutscene map the quest teleports into or out of. A walk from or into it that finds no route
  teleports (logged, listed in the report's "Declared quest-only-area teleports").
- **Teleport-allowed steps** (`PlaythroughStep.teleportAllowed`): `forceState`, `server`,
  `relog` (and undoing a declared login relocation). **Not a free pass:** for `standAt(coords, teleport = true)`
  strict walks there first. Finds it no way, or does the test's own code move the player, then the place is
  counted (`jump_places`), and the quest can't PASS until `tools/ci/strict_jumps.tsv` names another test that
  takes that way (same for a `strictTeleportArea`). Quest scripts that teleport the player still do. Dialogue walks
  (`walkTalk`) are skipped.
- **Npcs**: world spawns only (as in plain mode); a quest-spawned npc (`scripted = true`, or no
  world spawn anywhere) is staged beside the player with a WARN.
- **Region loading**: the test world gets the real map's collision and locs zone by zone, only
  around each walk's path (16 tiles either side), the start and each spawn.
- **Doors, ladders**: the bound door / gate / ladder / stairs scripts (`STRICT_LOC_SCRIPTS`) are
  loaded. The generic fallbacks (DoorFallback, LadderFallback, TransportFallback) are global
  interceptors the booted server already registered; a door they open in the booted world is
  mirrored into the test world.
- **Failures**: a gameplay-problems line during a step (`REACH_REFUSED`, `NOTHING`, `NOOP`,
  `UNHANDLED`, `SCRIPT_ERROR`; `UNHANDLED resume-without-dialog` is its own class) fails it. These
  come from a logback appender (`StrictProblems`), not the log files; the once-per-JVM dedupe sets
  of REACH_REFUSED and NOOP are cleared before each step. A step whose dialogue ends without the
  Expect* steps right after it holding fails `[NO_STATE_CHANGE]`.

## Known limits

- Use-item steps (`useOnNpc` / `useOnLoc`) enter at `NpcTInteractions` / `LocTInteractions`, not
  at the `OpNpcT` / `OpLocT` packet handlers. The headless player has no inventory side panel, so
  the handlers' interface-open check would reject the packet. Held ops run through
  `ProtectedAccess.opHeldN` and `HeldUInteractions`, as the inventory script does.
- Only the quest's own scripts are loaded. Combat, death, shops and skilling aren't. `kill` needs
  the npc death script (`NpcDeathScript`) in the playthrough's script list, and a fight is not
  simulated.
- Npcs are spawned by the test, not taken from the world spawn list. The script must name the type
  the world spawns, and its coords.
- The test player has default stats and no quest requirements. Steps gated on levels or other
  quests need extra setup.
- `QuestTalk` keeps its conversations in global maps that the booted server already filled. The
  runner clears them, by reflection, before each playthrough, so playthrough tests must run
  same-thread.
- Cutscenes, interfaces other than chatbox dialogues, count/name/string input dialogues and
  timers that need many ticks aren't driven yet. A step that waits on one of these fails with
  `never settled`.
