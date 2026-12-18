package org.rsmod.content.quests.gardenoftranquillity

import jakarta.inject.Inject
import kotlin.math.min
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.fenkenstrain.CreatureOfFenkenstrain.Companion.CREATURE_OF_FENKENSTRAIN
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.cutscene.CutsceneRunner
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.skills.farming.QuestGarden
import org.rsmod.content.skills.farming.QuestPatch
import org.rsmod.content.skills.farming.QuestPatchEvent
import org.rsmod.content.skills.farming.QuestPatches
import org.rsmod.content.skills.farming.QuestPatches.bindGarden
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Garden of Tranquillity (OSRS Wiki): Queen Ellamaria's garden, the Wise Old Man and the Ring of
 * Charos, King Roald and the ending. The gardeners, Bernald, Brother Althric and the seed items are
 * [GotqGardeners]; the statues and trolley [GotqStatues]. Stages: [GotqStage].
 *
 * The garden's nine patches are farming quest patches ([QuestPatches], cache varbits driving the
 * patch multilocs): no compost or water needed, they can't die, 3 growth stages of 5 minutes (the
 * snowdrops 10, the White Tree 4 x 5; Wiki "Farming info").
 *
 * Simplified: King Roald doesn't walk to the garden behind you; once charmed, the garden cutscene
 * plays (the Wiki walkthrough goes straight from the charm to the tour).
 */
class GardenOfTranquillity
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val cutscenes: CutsceneRunner,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val dialogue
        get() = GotqDialogue.quest

    /** Name in Ellamaria's "[plant name] [hasn't/haven't] finished growing" and its verb. */
    private class Plant(val patch: QuestPatch, val name: String, val plural: Boolean, val word: String)

    private lateinit var plants: List<Plant>
    private lateinit var garden: QuestGarden

    override fun ScriptContext.startup() {
        plants = gardenPlants()
        garden =
            QuestGarden(
                clock = GotqVarps.growth,
                patches = plants.map { it.patch },
                canPlant = { it.gotqStage in GotqStage.STARTED until GotqStage.COMPLETE },
                canFruit = { it.gotqStage >= GotqStage.COMPLETE },
                events = { event, patch -> gardenEvent(event, patch) },
            )
        bindGarden(garden, locTypes, objTypes, xpMods)

        with(QuestTalk) {
            register(npcTypes, GotqNpcs.queen, GARDEN_OF_TRANQUILLITY, wants = { true }) { talkQueen(it) }
            forwardBase(npcTypes, GotqNpcs.wom_multi, GotqNpcs.wise_old_man)
            register(npcTypes, GotqNpcs.wise_old_man, GARDEN_OF_TRANQUILLITY, wants = { wantsWom() }) {
                talkWom(it)
            }
            register(npcTypes, GotqNpcs.king, GARDEN_OF_TRANQUILLITY, wants = { player.gotqStage == GotqStage.FETCH_ROALD }) {
                talkRoald(it)
            }
        }
        for (obj in listOf(GotqObjs.list, GotqObjs.trolley)) {
            onOpNpcU(GotqNpcs.queen, obj) { queenCond(it.npc, "If the player uses the list or the trolley on Queen Ellamaria:") }
        }
        for ((obj, text) in seedsOnQueen()) {
            onOpNpcU(GotqNpcs.queen, obj) { seedsOnQueen(it.npc, text) }
        }
        onLocOpLabel(locTypes, GotqLocs.king_plinth_empty, "Inspect") { plinth(north = true) }
        onLocOpLabel(locTypes, GotqLocs.saradomin_plinth_empty, "Inspect") { plinth(north = false) }
        onHeldOpLabel(objTypes, GotqObjs.list, "Read") { readList() }
        onHeldOpLabel(objTypes, GotqObjs.fruit, "Eat") { eatFruit() }
        onLocOpLabel(locTypes, GotqLocs.trellis, "Climb") { climbTrellis() }

        QuestRewards.register(GARDEN_OF_TRANQUILLITY) { grantRewards() }
        JournalStages.register(GARDEN_OF_TRANQUILLITY) { journalStep(it) }
    }

    private fun gardenPlants(): List<Plant> =
        listOf(
            Plant(patch("delphiniums", "delphinium patch", GotqLocs.delphiniums, GotqVarBits.delphiniums, GotqObjs.seed_delphinium, 4), "delphiniums", true, "delphinium"),
            Plant(patch("rose_white", "white rose bush patch", GotqLocs.rose_white, GotqVarBits.rose_white, GotqObjs.seed_rose_white, 4), "white rosebush", false, "white rosebush"),
            Plant(patch("rose_red", "red rose bush patch", GotqLocs.rose_red, GotqVarBits.rose_red, GotqObjs.seed_rose_red, 4), "red rosebush", false, "red rosebush"),
            Plant(patch("rose_pink", "pink rose bush patch", GotqLocs.rose_pink, GotqVarBits.rose_pink, GotqObjs.seed_rose_pink, 4), "pink rosebush", false, "pink rosebush"),
            Plant(patch("orchid_pink", "plantpot", GotqLocs.orchid_pink, GotqVarBits.orchid_pink, GotqObjs.seed_orchid_pink, 3, pot = true), "pink orchids", true, "orchid"),
            Plant(patch("orchid_yellow", "plantpot", GotqLocs.orchid_yellow, GotqVarBits.orchid_yellow, GotqObjs.seed_orchid_yellow, 3, pot = true), "yellow orchids", true, "orchid"),
            Plant(
                QuestPatch(
                    key = "white_tree",
                    noun = "White Tree patch",
                    loc = GotqLocs.white_tree,
                    varbit = GotqVarBits.white_tree,
                    seed = GotqObjs.sapling,
                    seeds = 1,
                    grown = WHITE_TREE_GROWN,
                    sapling = true,
                    fruit = WHITE_TREE_FRUIT,
                    fruitObj = GotqObjs.fruit,
                ),
                "White Tree",
                false,
                "white tree",
            ),
            Plant(patch("snowdrops", "snowdrop patch", GotqLocs.snowdrops, GotqVarBits.snowdrops, GotqObjs.seed_snowdrop, 4, period = 2), "snowdrops", true, "snowdrop"),
            Plant(patch("vines", "vine patch", GotqLocs.vines, GotqVarBits.vines, GotqObjs.seed_vine, 4), "Burthorpe vines", true, "grapevine"),
        )

    private fun patch(
        key: String,
        noun: String,
        loc: org.rsmod.game.type.loc.LocType,
        varbit: org.rsmod.game.type.varbit.VarBitType,
        seed: org.rsmod.game.type.obj.ObjType,
        seeds: Int,
        pot: Boolean = false,
        period: Int = 1,
    ) = QuestPatch(key, noun, loc, varbit, seed, seeds, grown = GROWN, period = period, pot = pot)

    /* Queen Ellamaria */

    private suspend fun ProtectedAccess.talkQueen(npc: Npc) {
        val stage = player.gotqStage
        when {
            stage == 0 -> startQuest(npc)
            stage >= GotqStage.COMPLETE ->
                converse(npc) { playSection(GotqHooks(this@talkQueen), "Talking to Queen Ellamaria") }
            stage >= GotqStage.FETCH_ROALD ->
                converse(npc) { playSection(GotqHooks(this@talkQueen), "Talking to Ellamaria before fetching Roald") }
            gardenReady() -> inspectGarden(npc)
            else -> queenAgain(npc)
        }
    }

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        statBase(stats.farming) >= REQUIRED_FARMING && player.isQuestComplete(CREATURE_OF_FENKENSTRAIN)

    private suspend fun ProtectedAccess.startQuest(npc: Npc) {
        val access = this
        val hooks =
            GotqHooks(
                access,
                conditions =
                    mapOf(
                        "If the player does not meet all of the requirements to start the quest:" to { !meetsRequirements() },
                        "If the player meets all of the requirements to start the quest:" to { meetsRequirements() },
                        "If the player does not have inventory space:" to { inv.isFull() },
                        "If the player has one free inventory space:" to { !inv.isFull() },
                    ),
                actions =
                    mapOf(
                        "" to {
                            if (access.player.gotqStage == 0 && !access.inv.isFull()) {
                                access.invAdd(access.inv, GotqObjs.list)
                                access.player.setQuestState(GARDEN_OF_TRANQUILLITY, GotqStage.STARTED)
                            }
                        }
                    ),
            )
        converse(npc) { playSection(hooks, "Talking to Ellamaria") }
    }

    private fun ProtectedAccess.hasList(): Boolean = holds(GotqObjs.list) || player.banked(GotqObjs.list)

    private suspend fun ProtectedAccess.queenAgain(npc: Npc) {
        val access = this
        val list = hasList()
        val labels =
            buildList {
                if (!list) add(ANOTHER_LIST)
                add(STATUES)
                if (!list) add(WHAT_AGAIN)
                add(WATERING)
            }
        val spaces =
            mapOf(
                "If the player does not have inventory space:" to { inv.isFull() },
                "If the player has one free space:" to { !inv.isFull() },
                "If the player does not have the list:" to { !hasList() },
                "If the player does not have one free inventory space:" to { inv.isFull() },
                "If the player has one free inventory space:" to { !inv.isFull() },
            )
        converse(npc) {
            val label = pick(labels)
            val give: () -> Unit =
                when (label) {
                    STATUES -> { { access.giveTrolley() } }
                    WATERING -> { {} }
                    else -> { { if (!access.hasList() && !access.inv.isFull()) access.invAdd(access.inv, GotqObjs.list) } }
                }
            playBranch(GotqHooks(access, conditions = spaces, actions = mapOf("" to { give() })), "Talking to Queen Ellamaria again", label)
        }
    }

    /** One trolley at a time: not while one is carried or out with a statue on it. */
    private fun ProtectedAccess.giveTrolley() {
        if (holds(GotqObjs.trolley) || inv.isFull()) return
        if (player.vars[GotqVarBits.trolley] != GotqSub.TROLLEY_EMPTY && GotqStatues.hasTrolley(player)) return
        invAdd(inv, GotqObjs.trolley)
    }

    private suspend fun ProtectedAccess.queenCond(npc: Npc, text: String) {
        converse(npc) { play(GotqHooks(this@queenCond), GotqDialogue.cond("Talking to Queen Ellamaria again", text)) }
    }

    private fun seedsOnQueen(): List<Pair<org.rsmod.game.type.obj.ObjType, String>> =
        listOf(
            GotqObjs.sapling to "If the player uses the white tree sapling on Ellamaria:",
            GotqObjs.seed_delphinium to "If the player uses the delphinium seeds on Ellamaria:",
            GotqObjs.seed_orchid_pink to "If the player uses either the pink or yellow orchid seeds on Ellamaria:",
            GotqObjs.seed_orchid_yellow to "If the player uses either the pink or yellow orchid seeds on Ellamaria:",
            GotqObjs.seed_vine to "If the player uses the vine seeds on Ellamaria:",
            GotqObjs.seed_rose_red to "If the player uses the red/white/yellow rose seeds on Ellamaria:",
            GotqObjs.seed_rose_white to "If the player uses the red/white/yellow rose seeds on Ellamaria:",
            GotqObjs.seed_rose_pink to "If the player uses the red/white/yellow rose seeds on Ellamaria:",
            GotqObjs.seed_snowdrop to "If the player uses the snowdrop seeds on Ellamaria:",
        )

    private suspend fun ProtectedAccess.seedsOnQueen(npc: Npc, text: String) {
        val colour =
            when {
                holds(GotqObjs.seed_rose_red) -> "red"
                holds(GotqObjs.seed_rose_white) -> "white"
                else -> "pink"
            }
        val hooks = GotqHooks(this, rewrites = { it.replace("[red/white/yellow]", colour) })
        converse(npc) { play(hooks, GotqDialogue.cond("Talking to Ellamaria with the seeds", text)) }
    }

    private fun ProtectedAccess.gardenReady(): Boolean =
        plants.all { QuestPatches.isPlanted(player, it.patch) } && GotqStatues.bothPlaced(player)

    /** "Talking to Ellamaria after planting the seeds": the queen checks every patch. */
    private suspend fun ProtectedAccess.inspectGarden(npc: Npc) {
        val unfinished = plants.filter { !QuestPatches.isGrown(player, it.patch, random) }
        var done = false
        converse(npc) {
            chatPlayer(neutral, "Well, I think that's everything...")
            chatNpc(neutral, "One finds that hard to believe. Out of my way, let me see for myself.")
            if (unfinished.isNotEmpty()) {
                chatNpc(neutral, "One was right not to trust your word, common as it is. The garden is not yet complete.")
                chatPlayer(neutral, "Really? What haven't I finished yet?")
                for ((index, plant) in unfinished.withIndex()) unfinishedLine(index, plant)
                chatNpc(
                    neutral,
                    "One suggest you learn a little patience. These plants should not take long to grow - these " +
                        "patches have been filled with extremely fertile soil that was very expensive to import.",
                )
                return@converse
            }
            chatNpc(neutral, "Oh yes, very nice, if a little yobbish. Rollie will be so pleased–")
            chatPlayer(neutral, "Rollie?!?")
            chatNpc(
                neutral,
                "You will address my husband by his proper title!!!!! Speaking of whom, I think it is time that we " +
                    "brought him to see his new garden. And when one says we, one means you.",
            )
            chatPlayer(
                neutral,
                "Oh, you want me to go and get Roald – sorry ... King Roald ... and bring him here. Fair enough, " +
                    "wait here then, I'll be back in a mo.",
            )
            done = true
        }
        if (done && player.gotqStage < GotqStage.FETCH_ROALD) {
            player.setQuestState(GARDEN_OF_TRANQUILLITY, GotqStage.FETCH_ROALD)
        }
    }

    private suspend fun Dialogue.unfinishedLine(index: Int, plant: Plant) {
        val name = plant.name
        val verb = if (plant.plural) "haven't" else "hasn't"
        val text =
            when (index) {
                0 -> "I see that the $name $verb finished growing."
                1 -> "Also, the $name $verb finished growing."
                2 -> "Thirdly, the $name $verb finished growing."
                3 -> "Oh look, the $name $verb finished growing."
                4 -> "To add to that, the $name $verb finished growing."
                5 -> "And what a surprise, the $name $verb finished growing."
                6 -> "Oh you are doing so well, the $name $verb finished growing."
                7 -> "To add insult to injury, the $name $verb finished growing."
                else -> "And finally, the $name $verb finished growing."
            }
        chatNpc(neutral, text)
    }

    /* The garden */

    private suspend fun ProtectedAccess.gardenEvent(event: QuestPatchEvent, patch: QuestPatch): Boolean {
        val plant = plants.firstOrNull { it.patch === patch } ?: return false
        val section = "Planting the seeds"
        val cond =
            when (event) {
                QuestPatchEvent.Planted -> {
                    if (patch.sapling) {
                        mes("You plant the White Tree sapling in the White Tree patch.") // Authored (not Wiki).
                        return true
                    }
                    "If the player plants the seeds in the correct patch:"
                }
                QuestPatchEvent.Water -> "If the player attempts to use a watering can on the patches:"
                QuestPatchEvent.Compost -> "If the player attempts to use regular/super/ultracompost on the patches:"
                QuestPatchEvent.Spade -> "If the player attempts to use a spade on a planted patch:"
                QuestPatchEvent.SoilPot -> "If the player attempts to use a soil-filled plant pot on the plantpot:"
                QuestPatchEvent.NeedsCompost -> "If the player attempts to use the seeds on the plantpot before adding compost first:"
                QuestPatchEvent.WrongPot -> "If the player attempts to use the wrong seeds on the plantpots:"
                QuestPatchEvent.Inspect -> {
                    if (!patch.pot) return false
                    val east = patch.loc.id == GotqLocs.orchid_yellow.id
                    val text =
                        if (east) "If the player inspects the eastern plantpot:" else "If the player inspects the western plantpot:"
                    converse(null) { play(GotqHooks(this@gardenEvent), GotqDialogue.cond("Inspecting the plantpots", text)) }
                    return true
                }
                QuestPatchEvent.NotAllowed -> {
                    mes("Nothing interesting happens.")
                    return true
                }
                QuestPatchEvent.PickedFruit -> {
                    mes("You pick a White Tree fruit.") // Authored (not Wiki).
                    // Varrock Medium: "Pick a White tree fruit."
                    diaries.complete(player, DiaryTask.VarrockWhiteTreeFruit)
                    return true
                }
            }
        val hooks =
            GotqHooks(
                this,
                rewrites = {
                    it.replace("[3-4]", patch.seeds.toString())
                        .replace("[grapevine/delphinium/snowdrop/[white/red/yellow] rosebush/white tree]", plant.word)
                },
            )
        converse(null) { play(hooks, GotqDialogue.cond(section, cond)) }
        return true
    }

    private suspend fun ProtectedAccess.plinth(north: Boolean) {
        val text = if (north) "If the player searches the northern plinth:" else "If the player searches the southern plinth:"
        converse(null) { play(GotqHooks(this@plinth), GotqDialogue.cond("Inspecting the Statue Plinth", text)) }
    }

    /** Transcript:List (the poem), one scroll page. */
    private suspend fun ProtectedAccess.readList() {
        mesbox(LIST_TEXT.joinToString("<br>"))
    }

    /** Wiki "White tree fruit": eating restores about 8% run energy. */
    private fun ProtectedAccess.eatFruit() {
        invDel(inv, GotqObjs.fruit)
        player.runEnergy = min(constants.run_max_energy, player.runEnergy + constants.run_max_energy * 8 / 100)
        mes("You eat the White Tree fruit. It restores some of your energy.") // Authored (not Wiki).
    }

    /** Wiki "Trellis (Varrock)": 35 Agility, after the quest. */
    private suspend fun ProtectedAccess.climbTrellis() {
        if (!player.isQuestComplete(GARDEN_OF_TRANQUILLITY)) {
            val nodes = GotqDialogue.trellis.section("Attempting to climb without Garden of Tranquillity completed")
            converse(null) { play(GotqHooks(this@climbTrellis), nodes) }
            return
        }
        if (player.agilityLvl < TRELLIS_AGILITY) {
            mes("You need an Agility level of $TRELLIS_AGILITY to climb this trellis.")
            return
        }
        // Authored landing tiles: the trellis is the south edge of its tile (wall rot 3), so the
        // tile itself is inside the garden and the one south of it outside.
        val inside = coords.z >= GotqCoords.TRELLIS.z
        val dest = if (inside) GotqCoords.TRELLIS.translateZ(-1) else GotqCoords.TRELLIS
        delay(1)
        telejump(dest)
        mes("You climb over the trellis.") // Authored (not Wiki).
    }

    /* The Wise Old Man */

    private fun ProtectedAccess.wantsWom(): Boolean =
        player.gotqStage in GotqStage.STARTED until GotqStage.COMPLETE

    private suspend fun ProtectedAccess.talkWom(npc: Npc) {
        val talk = WomTalk(this, npc)
        when (player.gotqStage) {
            GotqStage.STARTED -> talk.first()
            GotqStage.BRING_RING -> talk.bringRing()
            GotqStage.QUIZ_FAILED -> talk.retake()
            else -> talk.after()
        }
        if (talk.more) QuestTalk.run { talkDefault(npc, GotqNpcs.wise_old_man) }
    }

    /** The Wise Old Man's sections: the story, the diplomacy test and the ring's activation. */
    private inner class WomTalk(private val access: ProtectedAccess, private val npc: Npc) {
        var more = false
        private var correct = 0
        private var answered = 0
        /** What the next bare `above` means in the section being run. */
        private var above: (suspend Dialogue.() -> Unit)? = null

        private val first = "Talking to the Wise Old Man"
        private val story = "Queen Ellamaria has sent me to seek your guidance."

        private fun has(): Boolean = access.wears(GotqObjs.ring) || access.holds(GotqObjs.ring)

        private val hooks: GotqHooks
            get() =
                GotqHooks(
                    access,
                    conditions =
                        mapOf(
                            "If the player is wearing the Ring of Charos:" to { access.wears(GotqObjs.ring) },
                            "If the Ring of Charos is in the player's inventory:" to { access.holds(GotqObjs.ring) },
                            "If the Ring of Charos is in the player's bank, grave, in death's office or any item retrieval service:" to
                                { access.player.banked(GotqObjs.ring) },
                            "If the player is not wearing the ring or in their inventory:" to { true },
                            "If the player failed the diplomacy test:" to { !passed() },
                            "If the player passed the diplomacy test:" to { passed() },
                            "If the Ring of Charos isn't equipped nor in the player's inventory:" to { !has() },
                            "If the Ring of Charos is equipped or in the player's inventory:" to { has() },
                            "If the Ring of Charos isn't equipped nor in the player's inventory or bank:" to
                                { !has() && !access.player.banked(GotqObjs.ring) },
                            "If the player has the Ring of Charos in their bank:" to { !has() && access.player.banked(GotqObjs.ring) },
                        ),
                    options =
                        mapOf(
                            story to { if (!has()) setStage(GotqStage.BRING_RING) },
                            "More..." to { more = true },
                        ),
                    boxes = quizBoxes() + activationBoxes(),
                    actions = mapOf("above" to { above?.invoke(this) }, "below" to {}),
                    takeover = setOf("above", "below"),
                )

        private fun passed(): Boolean = correct >= QUIZ_TO_PASS

        private fun setStage(stage: Int) {
            if (access.player.gotqStage < GotqStage.RING_ACTIVE) {
                access.player.setQuestState(GARDEN_OF_TRANQUILLITY, stage)
            }
        }

        /** The questions: shown as the Wiki's boxes, answered from a shuffled menu. */
        private fun quizBoxes(): Map<String, suspend Dialogue.() -> Boolean> {
            val boxes = GotqDialogue.tail(first, story) { it is Node.Box && it.text.startsWith("1/7") }
                .filterIsInstance<Node.Box>()
                .filter { QUESTION.matches(it.text) }
            return boxes.associate { box -> box.text to { ask(box.text); true } }
        }

        private suspend fun Dialogue.ask(text: String) {
            val match = QUESTION.matchEntire(text) ?: return
            val number = match.groupValues[1].toInt()
            if (number == 1) {
                correct = 0
                answered = 0
            }
            mesbox("$number/7: ${match.groupValues[2].trim()}")
            val answers = ANSWER.findAll(match.groupValues[3]).map { it.groupValues[1] to it.groupValues[2].trim() }.toList()
            val shuffled = access.random.ambient().shuffled(answers)
            val picked = pick(shuffled.map { it.second })
            val letter = shuffled.first { it.second == picked }.first
            val right = QUIZ_ANSWERS[number]
            if (right == null || right == letter) correct++
            answered++
            if (number == 7 && !passed()) setStage(GotqStage.QUIZ_FAILED)
        }

        private fun activationBoxes(): Map<String, suspend Dialogue.() -> Boolean> =
            mapOf(
                "The wise old man passes his hand slowly over the Ring of Charos that encircles your ring-finger. " +
                    "Gradually, you feel the ring begin to vibrate with gentle energy." to { activate(worn = true); false },
                "The wise old man passes his hand slowly over the Ring of Charos that lies in your outstretched palm. " +
                    "Gradually, you feel the ring begin to vibrate with gentle energy." to { activate(worn = false); false },
            )

        private fun activate(worn: Boolean) {
            val inv = if (worn) access.worn else access.inv
            if (access.invTotal(inv, GotqObjs.ring) == 0) return
            access.invReplace(inv, GotqObjs.ring, 1, GotqObjs.ring_a)
            access.player.setQuestState(GARDEN_OF_TRANQUILLITY, GotqStage.RING_ACTIVE)
        }

        private val quizNodes: List<Node>
            get() = GotqDialogue.tail(first, story) { it is Node.Box && it.text.startsWith("1/7") }

        /** The story from "The art of persuasion?" on (after a returned ring). */
        private val storyRest: List<Node>
            get() = GotqDialogue.tail(first, story) { it is Node.Line && it.text.startsWith("The art of persuasion?") }

        suspend fun first() {
            above = { play(hooks, quizNodes) }
            access.converse(npc) { playSection(hooks, first) }
        }

        suspend fun bringRing() {
            val section = "Talking to the Wise Old Man again after being told to bring him the Ring of Charos"
            access.converse(npc) {
                chatNpc(neutral, "Greetings, ${player.displayName}.")
                when (val label = pick(listOf(REOBTAIN, RETURNED, "More..."))) {
                    REOBTAIN -> {
                        val lost = GotqDialogue.cond(first, "If the player is not wearing the ring or in their inventory:")
                        play(hooks, lost.dropWhile { !(it is Node.Line && it.text == REOBTAIN) })
                    }
                    RETURNED -> {
                        above = {
                            above = { play(hooks, quizNodes) }
                            play(hooks, storyRest)
                        }
                        playBranch(hooks, section, label)
                    }
                    else -> more = true
                }
            }
        }

        suspend fun retake() {
            val section = "Talking to the Wise Old Man again after attempting the diplomacy test"
            access.converse(npc) {
                chatNpc(neutral, "Greetings, ${player.displayName}.")
                when (val label = pick(listOf(RETAKE, "More..."))) {
                    RETAKE -> {
                        above = {
                            if (has()) {
                                above = { play(hooks, quizNodes) }
                                play(hooks, quizNodes)
                            } else {
                                val lost = GotqDialogue.cond(first, "If the player is not wearing the ring or in their inventory:")
                                play(hooks, lost.drop(1))
                            }
                        }
                        playBranch(hooks, section, label)
                    }
                    else -> more = true
                }
            }
        }

        suspend fun after() {
            access.converse(npc) {
                chatNpc(neutral, "Greetings, ${player.displayName}.")
                val labels = buildList {
                    add(THANKS)
                    add("More...")
                    if (access.wearsCharm()) add(THOUSAND)
                }
                when (val label = pick(labels)) {
                    THANKS -> {
                        chatPlayer(neutral, "Thanks for your help, wise old man.")
                        chatNpc(
                            neutral,
                            "Funny, I thought you would take the chance to test the power of the ring on me! No matter - " +
                                "leave me be now, I have important surveillance duties to carry out.",
                        )
                    }
                    THOUSAND -> playBranch(hooks, first, label)
                    else -> more = true
                }
            }
        }
    }

    /* King Roald and the ending */

    private suspend fun ProtectedAccess.talkRoald(npc: Npc) {
        var agreed = false
        val section = "Talking to King Roald"
        val argue = GotqDialogue.cond(section, "If the player is not wearing the Ring of Charos:")
        val hooks =
            GotqHooks(
                this,
                conditions =
                    mapOf(
                        "If the player is not wearing the Ring of Charos:" to { !wearsCharm() },
                        "If the player is wearing the Ring of Charos:" to { wearsCharm() },
                    ),
                options = mapOf("[Charm] The Queen asked me to bring you." to { agreed = true }),
                actions = mapOf("above" to { play(GotqHooks(this@talkRoald), argue) }),
                takeover = setOf("above"),
            )
        // The Wiki nests "Not really." one level too deep (under the first option), so the
        // opening menu is built here: the greeting, then both options.
        converse(npc) {
            chatPlayer(neutral, "Greetings, your majesty.")
            chatNpc(neutral, "Yes, citizen. Do you need something?")
            val label = pick(listOf("Would you like to follow me for a minute?", "Not really."))
            playBranch(hooks, section, label)
        }
        if (agreed) gardenTour()
    }

    /** "The Garden of Tranquillity": the queen shows Roald his garden, then the reward. */
    private suspend fun ProtectedAccess.gardenTour() {
        val hooks =
            GotqHooks(
                this,
                boxes = mapOf("Congratulations, you've completed a quest: Garden of Tranquillity" to { true }),
            )
        val finished =
            cutscenes.play(this, template = null, returnTo = GotqCoords.GARDEN_PLAYER) {
                teleport(GotqCoords.GARDEN_PLAYER)
                spawn(GotqNpcs.king_cutscene, GotqCoords.GARDEN_KING)
                camLookAt(GotqCoords.GARDEN_KING, height = 200)
                fadeIn()
                conversation { converse(null) { playSection(hooks, "The Garden of Tranquillity") } }
            }
        if (!finished || player.gotqStage != GotqStage.FETCH_ROALD) return
        completeQuest(GARDEN_OF_TRANQUILLITY)
    }

    /** The Wiki's rewards (completeQuest runs this before the scroll). */
    private fun ProtectedAccess.grantRewards() {
        statAdvance(stats.farming, REWARD_XP * xpMods.get(player, stats.farming))
        if (!owns(GotqObjs.ring_a)) invAddOrDrop(objRepo, GotqObjs.ring_a)
        invAddOrDrop(objRepo, GotqObjs.apple_seed)
        invAddOrDrop(objRepo, GotqObjs.acorn)
        invAddOrDrop(objRepo, GotqObjs.guam_seed, 5)
        invAddOrDrop(objRepo, GotqObjs.compost_potion)
        // Wiki: after the quest the White Tree bears 4 fruit, which regrow.
        if (player.vars[GotqVarBits.white_tree] >= WHITE_TREE_GROWN) {
            player.setSub(GotqVarBits.white_tree, WHITE_TREE_FRUIT.last)
        }
    }

    /* Journal */

    /** The first unfinished Quick guide step (the journal file's step numbers). */
    private fun journalStep(player: Player): Int? {
        val stage = player.gotqStage
        if (stage <= 0 || stage >= GotqStage.COMPLETE) return null
        if (stage < GotqStage.RING_ACTIVE) return 2
        val v = { varbit: org.rsmod.game.type.varbit.VarBitType -> player.vars[varbit] }
        val steps =
            listOf(
                4 to (v(GotqVarBits.lyra) >= GotqSub.AGREED),
                5 to (v(GotqVarBits.lyra) >= GotqSub.GIVEN || GotqGardeners.lyraGrown(player)),
                6 to (v(GotqVarBits.lyra) >= GotqSub.GIVEN),
                7 to (v(GotqVarBits.kragen) >= GotqSub.AGREED),
                8 to (v(GotqVarBits.kragen) >= GotqSub.GIVEN || GotqGardeners.kragenGrown(player)),
                9 to (v(GotqVarBits.kragen) >= GotqSub.GIVEN),
                10 to (v(GotqVarBits.elstan) >= GotqSub.AGREED),
                11 to (v(GotqVarBits.elstan) >= GotqSub.PLANTED),
                12 to (v(GotqVarBits.elstan) >= GotqSub.ELSTAN_GIVEN),
                13 to (v(GotqVarBits.dantaera) >= GotqSub.DANTAERA_ALLOWED),
                14 to (v(GotqVarBits.dantaera) >= GotqSub.DANTAERA_CUT),
                15 to (v(GotqVarBits.dantaera) >= GotqSub.DANTAERA_CUT),
                16 to (v(GotqVarBits.white_tree) >= QuestPatches.SEED || ownsAny(player, GotqObjs.shoot_pot_watered, GotqObjs.sapling)),
                17 to (v(GotqVarBits.althric) >= GotqSub.ALTHRIC_TOLD),
                18 to (v(GotqVarBits.althric) >= GotqSub.ALTHRIC_ALLOWED),
                19 to rosesDone(player),
                20 to (v(GotqVarBits.ring_in_well) == 0 && v(GotqVarBits.althric) >= GotqSub.ALTHRIC_ALLOWED),
                21 to (v(GotqVarBits.bernald) >= GotqSub.BERNALD_DEAL),
                22 to (v(GotqVarBits.bernald) >= GotqSub.BERNALD_TRIED),
                23 to (v(GotqVarBits.bernald) >= GotqSub.BERNALD_ALAIN),
                24 to (v(GotqVarBits.bernald) >= GotqSub.BERNALD_ALAIN),
                25 to (v(GotqVarBits.bernald) >= GotqSub.BERNALD_CURED),
                26 to (v(GotqVarBits.bernald) >= GotqSub.BERNALD_CURED),
                27 to (v(GotqVarBits.bernald) >= GotqSub.BERNALD_CURED),
                28 to (v(GotqVarBits.bernald) >= GotqSub.BERNALD_GIVEN),
                29 to (v(GotqVarBits.statue_king) != GotqSub.STATUE_HOME || v(GotqVarBits.statue_saradomin) != GotqSub.STATUE_HOME),
                30 to (v(GotqVarBits.statue_king) != GotqSub.STATUE_HOME),
                31 to (v(GotqVarBits.statue_king) == GotqSub.STATUE_PLACED),
                32 to (v(GotqVarBits.statue_king) == GotqSub.STATUE_PLACED),
                33 to (v(GotqVarBits.statue_saradomin) != GotqSub.STATUE_HOME),
                34 to (v(GotqVarBits.statue_saradomin) == GotqSub.STATUE_PLACED),
                35 to (v(GotqVarBits.billybob) == 1),
                36 to (v(GotqVarBits.statue_saradomin) == GotqSub.STATUE_PLACED),
                37 to (v(GotqVarBits.orchid_pink) >= QuestPatches.POT_COMPOST && v(GotqVarBits.orchid_yellow) >= QuestPatches.POT_COMPOST),
                38 to plants.all { QuestPatches.isPlanted(player, it.patch) },
                39 to (stage >= GotqStage.FETCH_ROALD),
            )
        return steps.firstOrNull { !it.second }?.first ?: 40
    }

    private fun ownsAny(player: Player, vararg objs: org.rsmod.game.type.obj.ObjType): Boolean =
        objs.any { obj -> obj in player.inv || player.banked(obj) }

    private fun rosesDone(player: Player): Boolean =
        listOf(
            GotqVarBits.rose_red to GotqObjs.seed_rose_red,
            GotqVarBits.rose_white to GotqObjs.seed_rose_white,
            GotqVarBits.rose_pink to GotqObjs.seed_rose_pink,
        ).all { (varbit, seed) -> player.vars[varbit] >= QuestPatches.SEED || ownsAny(player, seed) }

    private companion object {
        const val REQUIRED_FARMING = 25
        const val REWARD_XP = 5000.0
        const val TRELLIS_AGILITY = 35
        const val GROWN = 7
        const val WHITE_TREE_GROWN = 8
        val WHITE_TREE_FRUIT = 9..12
        const val QUIZ_TO_PASS = 7

        const val ANOTHER_LIST = "Can I have another list?"
        const val STATUES = "How am I supposed to move statues all the way here?"
        const val WHAT_AGAIN = "What I am supposed to be getting again?"
        const val WATERING = "Will these patches need much in the way of watering?"
        const val REOBTAIN = "How can I re-obtain the Ring of Charos?"
        const val RETURNED = "I have returned to you with the Ring of Charos."
        const val RETAKE = "Can I retake the diplomacy test?"
        const val THANKS = "Thanks for your help, wise old man."
        const val THOUSAND = "[Charm] I think you wanted to give me a thousand coins..."

        /** "1/7: question? [A] ... [B] ... [C] ..." */
        val QUESTION = Regex("""^([1-7])/7: (.+?\?) (\[A].+)$""")
        val ANSWER = Regex("""\[([ABC])] (.+?)(?= \[[ABC]]|$)""")

        /** Wiki: the right answers to questions 1-6; any answer to the 7th passes. */
        val QUIZ_ANSWERS = mapOf(1 to "C", 2 to "A", 3 to "C", 4 to "B", 5 to "B", 6 to "B")

        /** Wiki "Transcript:List". */
        val LIST_TEXT =
            listOf(
                "Items I need to get for King Roald's garden:",
                "Delphiniums (see Elstan near Falador)",
                "Pink orchids (see Lyra near Port Phasmatys)",
                "Yellow orchids (see Lyra near Port Phasmatys)",
                "Snowdrops (see Kragen near Ardougne)",
                "Burthorpe vine (see Bernald in Burthorpe)",
                "White rosebush (go to Edgeville Monastery)",
                "Pink rosebush (go to Edgeville monastery)",
                "Red rosebush (go to Edgeville monastery)",
                "A White Tree (see Cantaera in Catherby).",
                "A statue of Saradomin from Falador.",
                "A statue of a king from outside Lumbridge Castle.",
            )
    }
}
