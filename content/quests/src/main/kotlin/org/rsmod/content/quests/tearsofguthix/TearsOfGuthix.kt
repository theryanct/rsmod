package org.rsmod.content.quests.tearsofguthix

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.tools.hasToolOf
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onApNpc1
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Tears of Guthix (OSRS Wiki). Progress is the cache quest varbit `tog_juna_bowl` (db end state 2):
 * - 0: Juna (a loc in the Chasm of Tears) asks for a story; telling one starts the quest (1).
 * - 1: across the chasm (a light creature carries you if you hold a lit sapphire lantern), mine
 *   a magic stone with a pickaxe, chisel it into a stone bowl, climb back down and hand it to
 *   Juna (2): 1 QP and 1,000 Crafting XP (cache db 10000 tenths; Wiki 1,000).
 * - 2: Juna's "Okay..." / Story lets you into the cave weekly: the minigame is [TearsMinigame].
 *
 * The way in is the existing Lumbridge Swamp Caves transports (dark hole + rope, the tunnel into
 * the chasm and the chasm rocks, all generic loc transports). Here: the sapphire lantern (cut
 * sapphire on a bullseye lantern, oil from the Rimmington still, lit with a tinderbox), the light
 * creature crossing, the magical rocks and the chisel step.
 */
class TearsOfGuthix
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
    private val minigame: TearsMinigame,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(TearsOfGuthix::class.java, "tears_of_guthix") }
    private val junaDialogue by lazy { QuestDialogue.load(TearsOfGuthix::class.java, "juna") }

    override fun ScriptContext.startup() {
        locOp(TogLocs.juna_1op, "Talk-to") { talkJuna() }
        locOp(TogLocs.juna_2ops, "Talk-to") { talkJuna() }
        locOp(TogLocs.juna_2ops, "Story") { storyJuna() }
        for (juna in listOf(TogLocs.juna_1op, TogLocs.juna_2ops)) {
            locU(juna, TogObjs.stone) { section(null, "Using the magic stone on Juna") }
        }

        npcOp(TogNpcs.light_creature_op, "Attract") { attract() }
        // The creatures float over the chasm, out of reach: attract them from the ledge.
        onApNpc1(TogNpcs.light_creature_op) { if (isWithinApRange(it.npc, ATTRACT_RANGE)) attract() }

        for (rock in TogLocs.magic_rocks) locOp(rock, "Mine") { mineStone() }
        heldU(TogObjs.chisel, TogObjs.stone) { makeBowl() }

        // The sapphire lantern.
        heldU(TogObjs.sapphire, TogObjs.bullseye_nolens) {
            fitSapphire(TogObjs.bullseye_nolens, TogObjs.sapphire_empty, lens = false)
        }
        heldU(TogObjs.sapphire, TogObjs.bullseye_empty) {
            fitSapphire(TogObjs.bullseye_empty, TogObjs.sapphire_empty, lens = true)
        }
        heldU(TogObjs.sapphire, TogObjs.bullseye_unlit) {
            fitSapphire(TogObjs.bullseye_unlit, TogObjs.sapphire_unlit, lens = true)
        }
        heldU(TogObjs.tinderbox, TogObjs.sapphire_unlit) { lightLantern() }
        heldU(TogObjs.tinderbox, TogObjs.bullseye_unlit) { lightBullseye() }
        onHeldOpLabel(objTypes, TogObjs.sapphire_lit, "Extinguish") {
            invReplace(inv, TogObjs.sapphire_lit, 1, TogObjs.sapphire_unlit)
            mes("You extinguish the lantern.") // Authored (not Wiki).
        }
        for (still in TogLocs.oil_stills) {
            locU(still, TogObjs.sapphire_empty) { fillLantern(TogObjs.sapphire_empty, TogObjs.sapphire_unlit) }
            locU(still, TogObjs.bullseye_empty) { fillLantern(TogObjs.bullseye_empty, TogObjs.bullseye_unlit) }
        }

        with(minigame) { bindMinigame() }
    }

    /* Guarded binds (one handler per op / use pair, or boot fails). */

    private fun ScriptContext.locOp(loc: LocType, label: String, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(loc, op)) return
        onLocOpLabel(locTypes, loc, label, action)
    }

    private fun ScriptContext.npcOp(npc: NpcType, label: String, action: suspend ProtectedAccess.(Npc) -> Unit) {
        val op = npcTypes[npc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isNpcOpBound(npc, op)) return
        onNpcOpLabel(npcTypes, npc, label, action)
    }

    private fun ScriptContext.locU(loc: LocType, obj: ObjType, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        if (eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(loc.id, obj.id))) return
        onOpLocU(loc, obj) { action(it.loc) }
    }

    private fun ScriptContext.heldU(a: ObjType, b: ObjType, action: suspend ProtectedAccess.() -> Unit) {
        if (eventBus.isClaimed(HeldUEvents.Type::class.java, EventBus.composeLongKey(a.id, b.id))) return
        if (eventBus.isClaimed(HeldUEvents.Type::class.java, EventBus.composeLongKey(b.id, a.id))) return
        onOpHeldU(a, b) { action() }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(TEARS_OF_GUTHIX)

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        hooks: QuestDialogueHooks = TogHooks(this, dialogue),
        source: QuestDialogue = dialogue,
    ) = runQuestSection(npc, source, title, hooks, togSpeakers)

    /* Juna */

    private suspend fun ProtectedAccess.talkJuna() {
        when {
            minigame.isCollecting(player) -> talkWhileCollecting()
            state >= COMPLETE -> {
                var picked = 0
                startDialogue {
                    chatNpcSpecific("Juna", TogNpcs.juna_dummy, neutral, "Tell me... a story...")
                    picked = choice3("Okay...", 1, "You tell me a story.", 2, "Not now.", 3)
                }
                when (picked) {
                    1 -> offerStory()
                    2 -> runQuestBranch(null, dialogue, "Starting off", "You tell me a story.", TogHooks(this, dialogue), togSpeakers)
                    3 -> startDialogue { chatPlayer(neutral, "Not now.") }
                }
            }
            state >= STARTED -> {
                if (carries(TogObjs.bowl)) {
                    section(null, "Returning with a stone bowl")
                    if (!carries(TogObjs.bowl) || state != STARTED) return
                    invDel(inv, TogObjs.bowl)
                    statAdvance(stats.crafting, CRAFTING_XP * xpMods.get(player, stats.crafting))
                    completeQuest(TEARS_OF_GUTHIX)
                } else {
                    section(null, "Talking to her before making the stone bowl")
                }
            }
            else -> startQuest()
        }
    }

    private suspend fun ProtectedAccess.startQuest() {
        if (player.isFeatureOn(Feature.QuestGates) && player.questPoints < REQUIRED_QP) {
            startDialogue {
                chatNpcSpecific("Juna", TogNpcs.juna_dummy, neutral, "Tell me... a story...")
                // Authored (not Wiki): the quest list's 43 quest point requirement.
                mesbox("You need at least $REQUIRED_QP quest points to start this quest.")
            }
            return
        }
        var accepted = false
        var askedStory = false
        var okay = false
        val options: Map<String, suspend () -> Unit> =
            mapOf("Yes." to { accepted = true }, "A story?" to { askedStory = true }, "Okay..." to { okay = true })
        section(null, "Starting off", TogHooks(this, dialogue, options = options))
        // "A story?" then "Okay..." is a bare "above" in the transcript: run the start prompt.
        if (!accepted && askedStory && okay) {
            runQuestBranch(null, dialogue, "Starting off", "Okay...", TogHooks(this, dialogue, options = options), togSpeakers)
        }
        if (accepted && state == 0) player.setQuestState(TEARS_OF_GUTHIX, STARTED)
    }

    /** Juna's "Okay..." (and the Story op): a story, then the weekly check and into the cave. */
    private suspend fun ProtectedAccess.offerStory() {
        val handsBusy = minigame.handsBusy(player)
        val daysLeft = minigame.daysLeft(player)
        val eligible = !handsBusy && daysLeft == 0
        val hooks =
            TogHooks(
                this,
                dialogue,
                conditions =
                    mapOf(
                        "If the player does not have empty hands:" to { handsBusy },
                        "If the player has gained at least 1 quest point or 100,000 experience since entering " +
                            "the cave, and has entered the cave less than 7 days ago, via \"Story\" action:" to
                            { daysLeft > 0 },
                        "If the player is eligible to enter the cave:" to { eligible },
                    ),
                rewrites = { it.replace("[tomorrow/in [amount] days]", if (daysLeft == 1) "tomorrow" else "in $daysLeft days") },
            )
        runQuestBranch(null, junaDialogue, "Standard dialogue", "Okay...", hooks, togSpeakers)
        if (eligible) minigame.start(this)
    }

    private suspend fun ProtectedAccess.storyJuna() {
        if (minigame.isCollecting(player)) {
            section(null, "Story option while collecting tears", source = junaDialogue)
            return
        }
        if (state < COMPLETE) return talkJuna()
        offerStory()
    }

    private suspend fun ProtectedAccess.talkWhileCollecting() {
        var leave = false
        val hooks = TogHooks(this, dialogue, options = mapOf("I want to get out now." to { leave = true }))
        section(null, "Talking to Juna while collecting tears", hooks, junaDialogue)
        if (leave) minigame.leaveEarly(this)
    }

    /* The light creatures */

    private suspend fun ProtectedAccess.attract() {
        if (!carries(TogObjs.sapphire_lit) && invTotal(worn, TogObjs.sapphire_lit) == 0) {
            mes("Nothing interesting happens.") // Authored (not Wiki): no lit sapphire lantern.
            return
        }
        // Wiki: the creature lifts you across the chasm to the magical rocks.
        anim(TogSeqs.float_across)
        delay(2)
        telejump(CHASM_FAR_SIDE)
        delay(1)
        resetAnim()
    }

    /* The magic stone and the bowl */

    private suspend fun ProtectedAccess.mineStone() {
        if (state >= COMPLETE) {
            mes("You have no need for more of this stone.") // Authored (not Wiki): unobtainable after.
            return
        }
        if (!player.hasToolOf(objTypes, TogContent.pickaxe)) {
            mes("You need a pickaxe to mine this rock.") // Authored (not Wiki).
            return
        }
        if (stat(stats.mining) < MINING_LEVEL) {
            mes("You need a Mining level of $MINING_LEVEL to mine this rock.") // Authored (not Wiki).
            return
        }
        if (!inv.hasFreeSpace()) {
            mes("Your inventory is too full to hold any more stone.") // Authored (not Wiki).
            return
        }
        mes("You swing your pick at the rock.") // Authored (not Wiki).
        delay(3)
        invAdd(inv, TogObjs.stone)
        mes("You manage to mine some stone.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.makeBowl() {
        if (state >= COMPLETE) {
            mes("You have no need for another bowl.") // Authored (not Wiki).
            return
        }
        // Wiki: you must have told Juna a story first.
        if (state < STARTED) {
            mes("You're not sure what to make out of this stone.") // Authored (not Wiki).
            return
        }
        if (stat(stats.crafting) < CRAFTING_LEVEL) {
            mes("You need a Crafting level of $CRAFTING_LEVEL to make a stone bowl.") // Authored (not Wiki).
            return
        }
        delay(1)
        invReplace(inv, TogObjs.stone, 1, TogObjs.bowl)
        mes("You make a stone bowl.") // Authored (not Wiki).
    }

    /* The sapphire lantern */

    private fun ProtectedAccess.fitSapphire(from: ObjType, into: ObjType, lens: Boolean) {
        // Wiki: boostable on the unfinished lantern, not on a lantern that already has its lens.
        val level = if (lens) player.statBase(stats.crafting) else stat(stats.crafting)
        if (level < CRAFTING_LEVEL) {
            mes("You need a Crafting level of $CRAFTING_LEVEL to do that.") // Authored (not Wiki).
            return
        }
        // Gems don't stack: the sapphire's slot takes the lens.
        invDel(inv, TogObjs.sapphire)
        invReplace(inv, from, 1, into)
        if (lens) invAdd(inv, TogObjs.lens)
        mes("You fit the sapphire into the lantern.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.lightLantern() {
        if (stat(stats.firemaking) < FIREMAKING_LEVEL) {
            mes("You need a Firemaking level of $FIREMAKING_LEVEL to light this lantern.") // Authored (not Wiki).
            return
        }
        invReplace(inv, TogObjs.sapphire_unlit, 1, TogObjs.sapphire_lit)
        mes("You light the lantern.") // Authored (not Wiki).
    }

    /**
     * Wiki "Bullseye lantern": lit with a tinderbox at 49 Firemaking. Falador Medium: "Light a
     * Bullseye lantern at the Chemist's in Rimmington." (authored bounds: the Chemist's house,
     * stills at 2927,3212 / 2937,3210).
     */
    private fun ProtectedAccess.lightBullseye() {
        if (stat(stats.firemaking) < FIREMAKING_LEVEL) {
            mes("You need a Firemaking level of $FIREMAKING_LEVEL to light this lantern.") // Authored (not Wiki).
            return
        }
        invReplace(inv, TogObjs.bullseye_unlit, 1, TogObjs.bullseye_lit)
        mes("You light the lantern.") // Authored (not Wiki).
        val c = player.coords
        if (c.level == 0 && c.x in 2924..2940 && c.z in 3204..3216) {
            diaries.complete(player, DiaryTask.FaladorLantern)
        }
    }

    private fun ProtectedAccess.fillLantern(from: ObjType, into: ObjType) {
        invReplace(inv, from, 1, into)
        mes("You fill the lantern with lamp oil.") // Authored (not Wiki).
    }

    companion object {
        const val STARTED = 1
        const val COMPLETE = 2

        /** Cache db requirement_questpoints 43. */
        const val REQUIRED_QP = 43
        const val MINING_LEVEL = 20
        const val CRAFTING_LEVEL = 20
        const val FIREMAKING_LEVEL = 49
        /** Cache db stat_xp_awarded crafting 10000 (tenths); Wiki 1,000. */
        const val CRAFTING_XP = 1000.0

        private const val ATTRACT_RANGE = 10

        /** The light creature's landing by the magical rocks (Shortest Path transport 5435). */
        private val CHASM_FAR_SIDE = CoordGrid(3224, 9504, 2)

        val TEARS_OF_GUTHIX =
            QuestDef(
                name = "Tears of Guthix",
                varbit = { TogVarBits.juna_bowl },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("1,000 Crafting XP", "Access to the Tears of Guthix"),
                scrollObj = { TogObjs.bowl },
            )
    }
}

/* Shared by the Tears of Guthix scripts. */

/**
 * Hooks for the Tears of Guthix transcripts. The transcript's "a random story" action plays one
 * of the "Random stories" branches, picked from the quests the player has completed (any story if
 * none match).
 */
internal class TogHooks(
    private val access: ProtectedAccess,
    private val dialogue: QuestDialogue,
    private val conditions: Map<String, () -> Boolean> = emptyMap(),
    private val options: Map<String, suspend () -> Unit> = emptyMap(),
    private val rewrites: (String) -> String = { it },
) : QuestDialogueHooks {
    override fun condition(text: String): Boolean = conditions[text]?.invoke() ?: false

    override suspend fun Dialogue.onOption(label: String) {
        options[label]?.invoke()
    }

    override suspend fun Dialogue.onAction(tag: String) {
        val lower = tag.lowercase()
        if ("stories" !in lower && "story" !in lower) return
        val story = pickStory() ?: return
        QuestDialogueRunner(this@TogHooks, togSpeakers).run(this, dialogue.branch(STORIES, story))
    }

    /** The Fremennik story's `[Fremennik name]` is the player's Fremennik Trials name. */
    override fun rewrite(text: String): String =
        rewrites(
            if (FREMENNIK_NAME in text) text.replace(FREMENNIK_NAME, access.player.fremennikName) else text
        )

    private fun pickStory(): String? {
        val stories = dialogue.section(STORIES).filterIsInstance<Node.Option>().map { it.label }
        if (stories.isEmpty()) return null
        val done =
            BuiltQuests.all.filter { access.player.isQuestComplete(it) }.mapTo(HashSet()) { storyKey(it.name) }
        val known = stories.filter { storyKey(it) in done || storyKey(it.removeSuffix(" I")) in done }
        return access.random.ambient().pick(known.ifEmpty { stories })
    }

    private companion object {
        const val FREMENNIK_NAME = "[Fremennik name]"
        const val STORIES = "Random stories"

        fun storyKey(name: String): String =
            name.lowercase().replace("&", "and").removePrefix("the ").filter { it.isLetterOrDigit() }
    }
}

internal val togSpeakers: Map<String, NpcType> by lazy { mapOf("Juna" to TogNpcs.juna_dummy) }
