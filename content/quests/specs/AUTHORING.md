# Authoring a quest from a spec

The format is QUEST_SCHEMA.md (the contract). This page covers how to put one quest on it.

## Steps

1. **Spec.** Write `content/quests/specs/<key>.toml`, starting with `schema_version = 5` (the current version; QUEST_SCHEMA.md). The
   generator (rsmod-build-scripts/quest_spec_gen.py) drafts it from the Wiki quest page, its
   `Transcript:` page and Quest Helper; check every line against those three.
2. **Dialogue.** Put `<dialogue>.dialogue` (generated from the transcript) in the anchor's
   resource package, `src/main/resources/org/rsmod/content/quests/<pkg>/`.
3. **Anchor.** Keep one script in `org.rsmod.content.quests.<pkg>`:
   ```kotlin
   class MyQuest @Inject constructor(private val spec: QuestSpecRunner) : PluginScript() {
       override fun ScriptContext.startup() {
           with(spec) { bind(MY_QUEST, SPEC, MyQuest::class.java) }
       }
       companion object {
           const val SPEC = "my_quest"
           val MY_QUEST: QuestDef = QuestSpecs.load(SPEC).let { s ->
               QuestDef(name = s.name, varp = { MyQuestVarps.progress }, complete = s.complete,
                   questPoints = s.questPoints, rewards = s.rewards.lines,
                   scrollObj = { MyQuestObjs.scroll })
           }
       }
   }
   internal object MyQuestVarps : VarpReferences() { val progress = find("<varp>") }
   internal object MyQuestObjs : ObjReferences() { val scroll = find("<scroll_obj>") }
   ```
   Then list `MY_QUEST` in `BuiltQuests.all` (framework/QuestList.kt); the built-quests check
   fails CI otherwise. Imp Catcher (impcatcher/ImpCatcher.kt) is the worked example.
4. **Systems the spec can't express** (a minigame, a custom loc, a shop): write them in the
   anchor's package as Kotlin and reach them from the spec with `hook:<name>`, once hooks are
   built (see "Built so far" in the schema). Don't add a Kotlin `Talk-to` or `onOpNpcU` for an
   npc the spec already binds: a second handler crashes boot.
   A stage that is set part-way through a chat (Quest Helper has a step for it, but the Transcript
   section runs on past it) is a `marks` line on that rule, and the chat closed there resumes with a
   rule `from` the line the Transcript's "after starting ..." section opens with. Twilight's Promise
   (states 2, 28, 30, 32 and 48) is the worked example.
5. **Checks.** `QuestSpecsTest` loads every spec and checks that each section, cond and option it
   names is in the `.dialogue`. Then run the usual gate (prepush, run_checks, testsyms,
   questlints, symcheck) and the playthrough.

## Eval → revise loop and the ship gate

Every quest branch, before it is offered for a bundle:

1. **Build** the spec, dialogue and anchor (steps above).
2. **Own checks and tests**: the gate in step 5, plus the playthrough (generated from `[test]`).
3. **Independent grade**: a fresh agent that did not write the quest grades it against the Wiki
   (quest page, transcript, quick guide, Quest Helper): steps, dialogue coverage, items/drops,
   mechanics, rewards. Use devops' `quest_grade.py` once it exists. Give the grader the code and
   the Wiki pages, not the author's own conclusions.
4. **Revise** for every finding, then grade again.
5. **Ship gate**: the playthrough is green **and** the grade is at least 90%. Record the rounds
   and the score in `~/code/rsmod-quest-metrics.csv`.

## Lessons

`~/code/rsmod-quest-lessons.md` collects what each quest's loop taught (skilling writes a row
after each quest). Read it before starting a quest. Rows classed "schema gap" belong to stream A
(world): each is closed by a schema bump, with the sha recorded in the row.

## Rules

- **Transcript dialogue only.** A `section` must name a transcript section. An `authored` line is
  allowed only where the Wiki has no dialogue (e.g. after completion); mark it with a
  `# Authored (not Wiki).` comment. An npc without a transcript is flagged by the generator, never
  given a generic Talk-to line.
- **Fail closed.** The loader rejects any table, predicate, action or mood not yet built. If the
  quest needs one, ask stream A (world) via the manager to build it; the schema changelog records
  it. Never work around it in the spec.
- **Shared npcs**: an npc another quest already talks through is fine (v3, QuestTalk); one bound
  with a raw `onOpNpc` Talk-to elsewhere is not (boot error: move that binding to QuestTalk).
- **Names are internal names** (npc/obj/stat/var as in the .sym files). They resolve at boot, so
  a typo is a boot error: questlints validates them before push.
- **Rule order matters.** `[[talk.rules]]` are tried top to bottom; the first whose `when` all
  hold runs. Put the most specific rule first (e.g. "carries all beads" before "carries any").
- **Rewards** are granted once, by `complete`, through the same path as `::questcomplete`.
