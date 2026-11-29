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
- One class per quest (`<Quest>PlaythroughTest.kt`), each `@Test` a route (the Quick guide's, plus
  alternates and one interruption case):

| Quest | Class | Routes |
| --- | --- | --- |
| Gertrude's Cat | `GertrudesCatPlaythroughTest` | Quick guide; refuse the boys then pay; close Fluffs' milk dialogue (disabled: bug) |
| Children of the Sun | `ChildrenOfTheSunPlaythroughTest` | Quick guide (tail set, see below); a wrong guard marked; close Tobyn's report |
| Daddy's Home | `DaddysHomePlaythroughTest` | Quick guide; close Marlo's reward box; Yarlo's tools menu, opening Marlo's crate (both disabled: bugs) |
| Dwarf Cannon | `DwarfCannonPlaythroughTest` | Quick guide (toolkit interface clicked); close the remains hand-in |
| Alfred Grimhand's Barcrawl | `BarcrawlPlaythroughTest` | Quick guide; a bartender without the coins; close the card hand-in |
| Doric's Quest | `DoricsQuestPlaythroughTest` | Quick guide; materials already held; start menu, empty-handed re-talk, close the hand-in (all three disabled: bugs) |
| The Knight's Sword | `KnightsSwordPlaythroughTest` | Quick guide; close Thurgo's sword box, close the squire's hand-in (both disabled: bugs) |
| Mudfoot's Big Adventure | `MudfootPlaythroughTest` | Quick guide (kills by event); close Harlan's bounty |
| Ernest the Chicken | `ErnestTheChickenPlaythroughTest` | Quick guide; close the hand-in; one part at a time (disabled: bug) |
| Waterfall Quest | `WaterfallQuestPlaythroughTest` | Quick guide (pillars, statue, chalice); close Golrie |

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

## What every quest test checks

- The natural route: Talk-to first, with the menu options a player picks, as the Quick guide does
  it. Item-on-npc shortcuts and declined-then-accepted menus are extra tests.
- Inventory effects at each step: `expectCarrying` for items given or kept, `expectNotCarrying` for
  items a hand-in takes or a step uses up.
- One interruption per quest: the dialogue is closed at a hand-in (`interrupt = Interrupt.AtBox` or
  `Interrupt.AfterPages(n)`), then the player talks again. The item must not be lost and the quest
  must not stall.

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
| `locOp(loc, op, near, options, radius = 8, expectDialogue = false)` | Clicks a loc op. |
| `useOnNpc(obj, npc, options, at, expectDialogue = true)` | Uses an inventory item on an npc. |
| `useOnLoc(obj, loc, near, options, radius = 8, expectDialogue = false)` | Uses an item on a loc. |
| `useOnHeld(obj, target, options, expectDialogue = false)` | Uses an item on another item. |
| `heldOp(obj, op, options, expectDialogue = false)` | An inventory op; `"A\|B"` tries each label. |
| `wear(obj)` | `heldOp(obj, "Wear\|Wield\|Equip")`. |
| `kill(npc, at)` | Spawns the npc and kills it with one hit (see the limits below). |
| `npcKilled(npc, at)` | Spawns the npc and publishes its `NpcKilledEvent` (combat isn't tested), then drives the dialogue the quest opens. |
| `locOpUntil(loc, op, near, obj, count, radius, attempts = 30)` | Repeats a loc op until the inventory holds exactly `count` of `obj` (random searches, railing repairs). |
| `useOnEachLoc(obj, loc, near, radius, expected)` | Uses the item on every such loc in range, closest first (Waterfall's pillars). |
| `ifButton(component)` | Clicks a button (`interface:component`) on the open modal through the real `If3ButtonHandler`; the modal is not closed first. |
| `unequip(obj)` | Takes a worn item off. |
| `setQuestState(quest, n)` / `setQuestComplete(quest)` | Setup: a prerequisite quest, or a stage the runner can't drive. |
| `setLevel(stat, level)` | Setup: a stat prerequisite (base and current level). |
| `expectState(n)` / `expectComplete()` | Asserts the quest varp/varbit. |
| `expectCarrying(obj, count = 1)` | Asserts the inventory holds at least `count`. |
| `expectNotCarrying(obj)` | Asserts the inventory holds none. |

`talk`, `npcOp`, `useOnNpc` and `useOnLoc` take `interrupt`: once every listed option is picked,
`Interrupt.AfterPages(n)` closes the dialogue after `n` more pages (0: the next page) and
`Interrupt.AtBox` closes it at the first message/object box. The close is `ifClose`, which cancels
the script's dialogue as a client close or walking off does. The step fails if the dialogue ends
before it could be closed. `npcOp` and `locOp` labels take `"A|B"` alternatives.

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
- Cutscenes, interfaces other than chatbox dialogues (except `ifButton` clicks), count/name/string
  input dialogues and timers that need many ticks aren't driven yet. A step that waits on one of
  these fails with `never settled`.
- Movement minigames aren't driven: Children of the Sun's tail (a soft timer on the distance to a
  walking guard) is asserted to start, then its end state is set with `setQuestState`.
