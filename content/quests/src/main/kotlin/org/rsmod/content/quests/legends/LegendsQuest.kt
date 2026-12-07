package org.rsmod.content.quests.legends

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.craftingLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpNpcU
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Legends' Quest (OSRS Wiki "Legends' Quest", its Quick guide and Transcript; Quest Helper
 * LegendsQuest for the state values, zones and tiles). Built in parts on feat/world-quest-legends;
 * it ships to players only when every part is in (manager 2026-12-07).
 *
 * Part A (states 0-5): a Legends' Guard checks the requirements (107 quest points; Family Crest,
 * Heroes' Quest, Shilo Village, Underground Pass, Waterfall Quest) and lets you through the gate;
 * Radimus Erkle starts the quest (1) with his notes; a machete from his cupboard; the three Kharazi
 * Jungle sections are mapped with the notes' "Complete" (papyrus, charcoal, 50 Crafting, boostable)
 * to the finished notes (2); a jungle forester swaps his bullroarer for a copy of the map (3);
 * swinging it in the jungle brings Gujuo (4), who sends you after Ungadulu (5).
 *
 * Server varp `legends_progress` (world 65830): the bits in the companion.
 */
class LegendsQuest
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private val logger = InlineLogger()
    private val dialogue by lazy { QuestDialogue.load(LegendsQuest::class.java, "legends_quest") }

    /** Each player's summoned Gujuo, by player uid (a temp npc; the quest state is the record). */
    private val gujuos = HashMap<Int, Npc>() // transient: Gujuo is a temp npc; a relog loses him and the bullroarer calls him again

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Legends' Guard" to LegendsNpcs.guard1,
            "Radimus Erkle" to LegendsNpcs.radimus,
            "Jungle forester" to LegendsNpcs.forester_m,
            "Gujuo" to LegendsNpcs.gujuo,
        )
    }

    override fun ScriptContext.startup() {
        for (guard in LegendsNpcs.guards) {
            bindTalk(guard) { talkGuard(it, viaGate = false) }
        }
        for (gate in listOf(LegendsLocs.gate_left, LegendsLocs.gate_right)) {
            if (!onLocOpLabel(locTypes, gate, "Open") { openGate(it) }) {
                logger.warn { "Legends' Quest: ${gate.internalName} has no Open." }
            }
        }
        with(QuestTalk) {
            register(npcTypes, LegendsNpcs.radimus, LEGENDS_QUEST, wants = { state < COMPLETE }) { talkRadimus(it) }
            for (forester in LegendsNpcs.foresters) {
                default(npcTypes, forester, LEGENDS_QUEST, wants = { state in STARTED until COMPLETE }) {
                    // The diary option is the diary scripts' own conversation, not this one.
                    val hooks = SimpleQuestHooks(visibility = mapOf("I have a question about my Achievement Diary." to { false }))
                    talk(it, "Talking to a jungle forester", hooks)
                }
            }
        }
        for (forester in LegendsNpcs.foresters) {
            onOpNpcU(forester, LegendsObjs.notes_complete) { showMap(it.npc) }
            onOpNpcU(forester, LegendsObjs.notes) { talk(it.npc, "Using an item on a jungle forester") }
        }
        if (!onLocOpLabel(locTypes, LegendsLocs.cupboard_open, "Search") { searchCupboard() }) {
            logger.warn { "Legends' Quest: the open cupboard has no Search." }
        }
        bindHeld(LegendsObjs.notes, "Read") { readNotes() }
        bindHeld(LegendsObjs.notes, "Complete") { completeMap() }
        bindHeld(LegendsObjs.notes_complete, "Read") { talk(null, "Reading the complete Radimus notes") }
        bindHeld(LegendsObjs.bullroarer, "Swing") { swing() }
        bindTalk(LegendsNpcs.gujuo) { talkGujuo(it) }
    }

    private fun ScriptContext.bindTalk(npc: NpcType, action: suspend ProtectedAccess.(Npc) -> Unit) {
        if (!onNpcOpLabel(npcTypes, npc, "Talk-to", action)) {
            logger.warn { "Legends' Quest: ${npc.internalName} has no Talk-to." }
        }
    }

    private fun ScriptContext.bindHeld(
        obj: org.rsmod.game.type.obj.ObjType,
        label: String,
        action: suspend ProtectedAccess.() -> Unit,
    ) {
        if (!onHeldOpLabel(objTypes, obj, label) { action() }) {
            logger.warn { "Legends' Quest: ${obj.internalName} has no $label." }
        }
    }

    /* State */

    private val ProtectedAccess.state: Int
        get() = player.questState(LEGENDS_QUEST)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(LEGENDS_QUEST, value)

    private fun ProtectedAccess.flag(bit: Int): Boolean = (player.vars[LegendsVarps.progress] and bit) != 0

    private fun ProtectedAccess.setFlag(bit: Int) {
        VarPlayerIntMapSetter.set(player, LegendsVarps.progress, player.vars[LegendsVarps.progress] or bit)
    }

    private fun ProtectedAccess.carries(obj: org.rsmod.game.type.obj.ObjType): Boolean = invTotal(inv, obj) > 0

    private fun missingQuests(player: Player): List<String> =
        listOf(HEROES_QUEST, FAMILY_CREST, SHILO_VILLAGE, UNDERGROUND_PASS, WATERFALL_QUEST)
            .filter { !player.isQuestComplete(it) }
            .map { it.name }

    private fun eligible(player: Player): Boolean =
        missingQuests(player).isEmpty() && player.questPoints >= QUEST_POINTS

    /* Dialogue */

    private suspend fun ProtectedAccess.talk(
        npc: Npc?,
        section: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ) = runNodes(npc, dialogue.section(section), hooks)

    private suspend fun ProtectedAccess.runNodes(npc: Npc?, nodes: List<Node>, hooks: QuestDialogueHooks) {
        val conversation: suspend Dialogue.() -> Unit = { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        if (npc != null) startDialogue(npc, conversation = conversation) else startDialogue(conversation)
    }

    /* The Legends' Guild gate */

    private suspend fun ProtectedAccess.openGate(gate: BoundLocInfo) {
        when {
            player.isQuestComplete(LEGENDS_QUEST) -> passThroughWall(gate)
            state >= STARTED -> {
                talk(null, "Talking to a guard or entering/exiting the guild after starting the quest", guardNod())
                passThroughWall(gate)
            }
            else -> {
                var admitted = false
                talkGuard(null, viaGate = true) { admitted = true }
                if (admitted) passThroughWall(gate)
            }
        }
    }

    private suspend fun ProtectedAccess.talkGuard(npc: Npc?, viaGate: Boolean, onAdmit: () -> Unit = {}) {
        if (state >= STARTED || player.isQuestComplete(LEGENDS_QUEST)) {
            talk(npc, "Talking to a guard or entering/exiting the guild after starting the quest", guardNod())
            return
        }
        val missing = missingQuests(player)
        val pointsShort = (QUEST_POINTS - player.questPoints).coerceAtLeast(0)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If interacting with the gate:" to { viaGate },
                        "If interacting with a guard:" to { !viaGate },
                        "If the player has not met all the requirements to start:" to { !eligible(player) },
                        "If the player has met all the requirements to start:" to { eligible(player) },
                    ),
                boxes =
                    mapOf(
                        "The guard unlocks the gate and pushes it open for you." to {
                            if (eligible(player)) onAdmit()
                            false
                        }
                    ),
                // The transcript's "What is this place?" path gives the eligible answer without a
                // condition: an ineligible player gets the not-eligible line and no way in there.
                visibility =
                    mapOf(
                        "Who is Grand Vizier Erkle?" to { eligible(player) },
                        "Yes, I'd like to talk to Grand Vizier Erkle." to { eligible(player) },
                    ),
                rewrites = { text ->
                    val shown =
                        if (text.startsWith("Well, it looks as if you are eligible") && !eligible(player)) {
                            INELIGIBLE_LINE
                        } else {
                            text
                        }
                    shown
                        .replace("[#]", "$pointsShort")
                        .replace(
                            "[Heroes' Quest], [Family Crest], [Shilo Village], [Underground Pass] and [Waterfall Quest]",
                            missing.ifEmpty { listOf("none") }.joinToString(", "),
                        )
                },
            )
        talk(npc, "Starting off", hooks)
    }

    private fun ProtectedAccess.guardNod(): QuestDialogueHooks =
        SimpleQuestHooks(
            rewrites = { it.replace("[well, sir!/well, madam!/well!]", "well!") }
        )

    /* Radimus Erkle */

    private suspend fun ProtectedAccess.talkRadimus(npc: Npc) {
        if (state == 0) {
            val hooks =
                SimpleQuestHooks(
                    boxes =
                        mapOf(
                            "Radimus Erkle gives you some notes and a map." to {
                                setState(STARTED)
                                invAddOrDrop(objRepo, LegendsObjs.notes)
                                false
                            }
                        )
                )
            talk(npc, "Talking to Radimus Erkle", hooks)
            return
        }
        val hasNotes = carries(LegendsObjs.notes) || carries(LegendsObjs.notes_complete)
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If the player doesn't have 30 coins:" to { invTotal(inv, LegendsObjs.coins) < NOTES_FEE }),
                options =
                    mapOf(
                        "Yes, I'll pay for it." to {
                            if (invDel(inv, LegendsObjs.coins, NOTES_FEE).success) {
                                invAddOrDrop(objRepo, if (allMapped()) LegendsObjs.notes_complete else LegendsObjs.notes)
                            }
                        }
                    ),
                visibility = mapOf("Terrible, I lost my map of the Kharazi jungle." to { !hasNotes }),
            )
        talk(npc, "Talking to Radimus again", hooks)
    }

    private suspend fun ProtectedAccess.searchCupboard() {
        when {
            carries(LegendsObjs.machete) -> talk(null, "With a machete")
            inv.isFull() -> talk(null, "Full inventory without a machete")
            else -> {
                invAdd(inv, LegendsObjs.machete)
                talk(null, "Without a machete")
            }
        }
    }

    /* Radimus' notes: the Kharazi map */

    private suspend fun ProtectedAccess.readNotes() {
        val inJungle = sectionAt(player.coords) != null
        var mapNow = false
        val hooks =
            SimpleQuestHooks(
                options = mapOf("Start Mapping Kharazi Jungle." to { if (inJungle) mapNow = true }),
                // In the jungle "Start Mapping" maps instead of the not-there-yet box.
                boxes =
                    mapOf(
                        "You're not even in the Kharazi Jungle yet. You need to get to the Southern end of Karamja before you can start mapping." to {
                            inJungle
                        }
                    ),
            )
        talk(null, "Reading the Radimus notes", hooks)
        if (mapNow) completeMap()
    }

    private suspend fun ProtectedAccess.completeMap() {
        val section = sectionAt(player.coords)
        if (section == null) {
            mes("You're not even in the Kharazi Jungle yet. You need to get to the Southern end of Karamja before you can start mapping.")
            return
        }
        if (flag(section)) {
            mes("You have already completed this part of the map.")
            mes(mapSummary())
            return
        }
        if (!carries(LegendsObjs.papyrus) || !carries(LegendsObjs.charcoal)) {
            mes("You need some papyrus and charcoal to add to the map.") // Authored (not Wiki).
            return
        }
        if (player.craftingLvl < CRAFTING_LEVEL) {
            mes("You need a Crafting level of $CRAFTING_LEVEL to map the jungle.") // Authored (not Wiki).
            return
        }
        mes("You prepare to start mapping this area...")
        delay(MAP_TICKS)
        // Authored odds (the Wiki only says you can fail): 1 in 4; the papyrus is reused.
        if (random.of(MAP_FAIL_ODDS) == 0) {
            mes("You make a mess of the map, but you think you can reuse this papyrus.")
            return
        }
        invDel(inv, LegendsObjs.papyrus, 1)
        // Quick guide: 1-3 charcoal for three sections, so a stick sometimes lasts.
        if (random.of(2) == 0) invDel(inv, LegendsObjs.charcoal, 1)
        setFlag(section)
        mes("You use your Crafting skill to neatly add a new section to your map.")
        if (!allMapped()) {
            mes("You still have some sections of the map to complete.")
            mes(mapSummary())
            return
        }
        invReplace(inv, LegendsObjs.notes, 1, LegendsObjs.notes_complete)
        if (state < MAPPED) setState(MAPPED)
        mes("Well done! You have finished mapping the Kharazi Jungle. Radimus Erkle will be pleased.")
    }

    private fun ProtectedAccess.allMapped(): Boolean = flag(MAP_WEST) && flag(MAP_MIDDLE) && flag(MAP_EAST)

    private fun ProtectedAccess.mapSummary(): String {
        fun done(bit: Int) = if (flag(bit)) "Complete" else "Incomplete"
        return "*** Mapping the Kharazi Jungle *** Eastern Kharazi Jungle - *** ${done(MAP_EAST)} *** " +
            "Middle Kharazi Jungle- *** ${done(MAP_MIDDLE)} *** Western Kharazi Jungle- *** ${done(MAP_WEST)} ***"
    }

    /** The map section ([MAP_WEST], [MAP_MIDDLE], [MAP_EAST]) the player stands in, if any. */
    private fun sectionAt(c: CoordGrid): Int? {
        if (c.level != 0 || c.z !in SECTION_Z) return null
        return when (c.x) {
            in WEST_X -> MAP_WEST
            in MIDDLE_X -> MAP_MIDDLE
            in EAST_X -> MAP_EAST
            else -> null
        }
    }

    /* Jungle foresters and the bullroarer */

    private suspend fun ProtectedAccess.showMap(npc: Npc) {
        if (carries(LegendsObjs.bullroarer) || state >= BULLROARER) {
            talk(npc, "Using the completed notes on a jungle forester again")
            if (!carries(LegendsObjs.bullroarer)) invAddOrDrop(objRepo, LegendsObjs.bullroarer)
            return
        }
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "He takes out a strange looking object and hands it to you." to {
                            invAddOrDrop(objRepo, LegendsObjs.bullroarer)
                            if (state < BULLROARER) setState(BULLROARER)
                            false
                        }
                    ),
                rewrites = { it.replace("[He/She]", if (npc.type.id == LegendsNpcs.forester_f.id) "She" else "He") },
            )
        talk(npc, "Using the completed notes on a jungle forester", hooks)
    }

    private suspend fun ProtectedAccess.swing() {
        if (isInCombat()) {
            mes("You're a bit too busy to do that at the moment.")
            return
        }
        anim(LegendsSeqs.swing)
        val here = player.coords
        val forester = LegendsNpcs.foresters.firstNotNullOfOrNull { nearby(it, here, FORESTER_RANGE) }
        when {
            sectionAt(here) != null || inKharazi(here) -> summonGujuo()
            forester != null -> talk(forester, "Swinging the bullroarer near a jungle forester")
            else -> talk(null, "Swinging the bullroarer anywhere else outside of the Kharazi Jungle")
        }
    }

    private fun nearby(type: NpcType, here: CoordGrid, range: Int): Npc? {
        for (dx in -range..range) for (dz in -range..range) {
            val npc = npcRepo.findAll(here.translate(dx, dz)).firstOrNull { it.type.id == type.id }
            if (npc != null) return npc
        }
        return null
    }

    private suspend fun ProtectedAccess.summonGujuo() {
        if (state < BULLROARER) {
            talk(null, "Swinging the bullroarer anywhere else outside of the Kharazi Jungle")
            return
        }
        val gujuo = spawnGujuo()
        gujuoTalk(gujuo, swung = true)
    }

    private fun ProtectedAccess.spawnGujuo(): Npc {
        gujuos[player.uid.packed]?.takeIf { it.isSlotAssigned }?.let { return it }
        val spot = player.coords.translate(1, 0)
        val npc = Npc(npcTypes[LegendsNpcs.gujuo], spot)
        npcRepo.add(npc, GUJUO_TICKS)
        gujuos[player.uid.packed] = npc
        return npc
    }

    private suspend fun ProtectedAccess.talkGujuo(npc: Npc) = gujuoTalk(npc, swung = false)

    private suspend fun ProtectedAccess.gujuoTalk(npc: Npc, swung: Boolean) {
        when {
            state < BULLROARER -> talk(npc, "Talking to Gujuo after agreeing to help find Ungadulu")
            state < SEEK_UNGADULU -> {
                if (state < MET_GUJUO) setState(MET_GUJUO)
                var leave = false
                val hooks =
                    SimpleQuestHooks(
                        options = mapOf("I'll go find Ungadulu." to { if (state < SEEK_UNGADULU) setState(SEEK_UNGADULU) }),
                        boxes =
                            mapOf(
                                "Gujuo takes you out of the jungle..." to {
                                    leave = true
                                    false
                                },
                                "Gujuo disappears into the Kharazi Jungle as swiftly as he appeared..." to {
                                    dismissGujuo()
                                    false
                                },
                            ),
                    )
                val section = "Swinging the bullroarer inside the Kharazi Jungle"
                val nodes = dialogue.section(section)
                // Talk-to on Gujuo skips the swing boxes: the conversation starts at "Hello there".
                runNodes(npc, if (swung) nodes else nodes.dropWhile { it is Node.Box }, hooks)
                if (leave) {
                    dismissGujuo()
                    telejump(JUNGLE_EDGE)
                }
            }
            else -> {
                val hooks =
                    SimpleQuestHooks(
                        boxes =
                            mapOf(
                                "Gujuo disappears into the Kharazi Jungle as swiftly as he appeared..." to {
                                    dismissGujuo()
                                    false
                                }
                            )
                    )
                talk(npc, "Talking to Gujuo after agreeing to help find Ungadulu", hooks)
            }
        }
    }

    private fun ProtectedAccess.dismissGujuo() {
        gujuos.remove(player.uid.packed)?.takeIf { it.isSlotAssigned }?.let { npcRepo.del(it, Int.MAX_VALUE) }
    }

    private fun inKharazi(c: CoordGrid): Boolean =
        c.level == 0 && ((c.x in 2941..2985 && c.z in 2875..2948) || (c.x in 2753..2940 && c.z in 2873..2938))

    companion object {
        const val INELIGIBLE_LINE =
            "I'm very sorry but you need to complete more quests before you can go on this quest. " +
                "Additionally you need to gain [#] more quest points. They don't call it the Legends Guild for nothing you know!"

        const val STARTED = 1
        const val MAPPED = 2
        const val BULLROARER = 3
        const val MET_GUJUO = 4
        const val SEEK_UNGADULU = 5
        const val COMPLETE = 75

        const val QUEST_POINTS = 107
        const val CRAFTING_LEVEL = 50
        const val NOTES_FEE = 30
        const val MAP_TICKS = 3
        const val MAP_FAIL_ODDS = 4
        const val FORESTER_RANGE = 6
        const val GUJUO_TICKS = 200

        /* legends_progress bits */
        const val MAP_WEST = 1 shl 0
        const val MAP_MIDDLE = 1 shl 1
        const val MAP_EAST = 1 shl 2

        /** Quest Helper's map zones (westKharazi, middleKharazi, eastKharazi). */
        val WEST_X = 2753..2815
        val MIDDLE_X = 2816..2879
        val EAST_X = 2880..2985
        val SECTION_Z = 2880..2940

        /** Where Gujuo leaves you: by the foresters south of Shilo (QH useNotes 2867,2942). */
        val JUNGLE_EDGE = CoordGrid(2867, 2944, 0)

        val LEGENDS_QUEST =
            QuestDef(
                name = "Legends' Quest",
                varp = { LegendsVarps.quest },
                complete = COMPLETE,
                questPoints = 4,
                rewards =
                    listOf(
                        "4 Quest Points",
                        "4 x 7,650 experience in skills of your choice",
                        "Access to the Legends' Guild",
                    ),
                scrollObj = { LegendsObjs.notes_complete },
            )
    }
}
