package org.rsmod.content.quests.legends

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.craftingLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.smithingLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLocU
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
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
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
import org.rsmod.routefinder.collision.CollisionFlagMap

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
    private val collision: CollisionFlagMap,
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
            "Ungadulu" to LegendsNpcs.ungadulu_bad,
            "Ungadulu (possessed)" to LegendsNpcs.ungadulu_bad,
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
        for (rock in LegendsLocs.mossy_rocks) bindLoc(rock, "Search") { searchMossyRocks() }
        for (exit in LegendsLocs.cave_exits) bindLoc(exit, "Walk through") { telejump(collision.nearestWalkable(MOSSY_ROCK_OUTSIDE, 2)) }
        bindLoc(LegendsLocs.table, "Search") {
            searchFurniture(LegendsObjs.scrawled_note, "Searching the table", "Searching the table or bed again")
        }
        bindLoc(LegendsLocs.bed, "Search") {
            searchFurniture(LegendsObjs.scribbled_note, "Searching the bed", "Searching the table or bed again")
        }
        bindLoc(LegendsLocs.crate, "Search") {
            searchFurniture(LegendsObjs.scrumpled_note, "Searching the crate", "Searching the crate again")
        }
        bindHeld(LegendsObjs.scrawled_note, "Read") { talk(null, "Reading the scrawled note") }
        bindHeld(LegendsObjs.scribbled_note, "Read") { talk(null, "Reading the scribbled note") }
        bindHeld(LegendsObjs.scrumpled_note, "Read") { talk(null, "Reading the scrumpled note") }
        bindHeld(LegendsObjs.sketch, "Look") { talk(null, "Looking at the sketch") }
        for (wall in LegendsLocs.fire_walls) {
            bindLoc(wall, "Touch") { touchFireWall() }
            bindLoc(wall, "Investigate") { investigateFireWall() }
            onOpLocU(wall, LegendsObjs.bucket_water) { talk(null, "Using a bucket of water on the fire wall") }
        }
        for (anvil in locTypes.values.filter { it.name == "Anvil" }) {
            onOpLocU(anvil, LegendsObjs.gold_bar) { makeBowl() }
        }
        bindLoc(LegendsLocs.reeds, "Take") { takeReeds() }
        onOpLocU(LegendsLocs.reeds, LegendsObjs.machete) { takeReeds() }
        bindLoc(LegendsLocs.pool, "Look") { talk(null, "Looking at the water pool") }
        bindLoc(LegendsLocs.pool, "Investigate") { talk(null, "Investigating the water pool") }
        onOpLocU(LegendsLocs.pool, LegendsObjs.reed) { reedOnPool() }
        onOpNpcU(LegendsNpcs.gujuo, LegendsObjs.bowl) { blessBowl(it.npc) }
    }

    private fun ScriptContext.bindTalk(npc: NpcType, action: suspend ProtectedAccess.(Npc) -> Unit) {
        if (!onNpcOpLabel(npcTypes, npc, "Talk-to", action)) {
            logger.warn { "Legends' Quest: ${npc.internalName} has no Talk-to." }
        }
    }

    private fun ScriptContext.bindLoc(loc: LocType, label: String, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        if (!onLocOpLabel(locTypes, loc, label, action)) {
            logger.warn { "Legends' Quest: ${loc.internalName} has no $label." }
        }
    }

    private fun ScriptContext.bindHeld(
        obj: ObjType,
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

    private fun ProtectedAccess.carries(obj: ObjType): Boolean = invTotal(inv, obj) > 0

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
                if (swung) swingBoxes()
                when {
                    state < FIRE_WALL -> talk(npc, "Talking to Gujuo after agreeing to help find Ungadulu", gujuoLeaves())
                    state >= PURE_WATER && carries(LegendsObjs.bowl) -> blessBowl(npc)
                    else -> metalOfTheSun(npc)
                }
            }
        }
    }

    private suspend fun ProtectedAccess.swingBoxes() {
        mes("You swing the bullroarer above your head.")
        mes("You see some movement in the trees...")
    }

    private fun ProtectedAccess.gujuoLeaves(): SimpleQuestHooks =
        SimpleQuestHooks(
            boxes =
                mapOf(
                    "Gujuo disappears into the Kharazi Jungle as swiftly as he appeared..." to {
                        dismissGujuo()
                        false
                    },
                    "Gujou disappears in the Kharazi Jungle as swiftly as he appeared..." to {
                        dismissGujuo()
                        false
                    },
                )
        )

    /** State 7+: the pure water, the metal of the sun and the sketch of the vessel (state 8). */
    private suspend fun ProtectedAccess.metalOfTheSun(npc: Npc) {
        val hadSketch = carries(LegendsObjs.sketch)
        val leaves = gujuoLeaves()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have the sketch:" to { !hadSketch },
                        "If the player has the sketch:" to { hadSketch },
                    ),
                boxes =
                    mapOf(
                        "Gujuo takes out a small scroll and some charcoal and draws a rough sketch. When he has finished, he gives the sketch to you." to {
                            invAddOrDrop(objRepo, LegendsObjs.sketch)
                            false
                        },
                        "Gujou disappears in the Kharazi Jungle as swiftly as he appeared..." to {
                            dismissGujuo()
                            false
                        },
                    ),
                options = mapOf("What kind of vessel?" to { if (state < PURE_WATER) setState(PURE_WATER) }),
                rewrites = { it.replace("Ungadulu called me a 'Vacu'", "Ungadulu called me 'Vacu'. What does that mean?") },
            )
        talk(npc, "Metal of the Sun", hooks)
    }

    /** Gujuo blesses the golden bowl: 42 Prayer points; a failed meditation drains some (authored odds). */
    private suspend fun ProtectedAccess.blessBowl(npc: Npc) {
        val faithful = player.prayerLvl >= BLESS_PRAYER
        var blessed = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "With less than 42 prayer:" to { !faithful },
                        "With at least 42 prayer:" to { faithful },
                    ),
                boxes =
                    mapOf(
                        "The bowl is blessed!" to {
                            blessed = true
                            false
                        }
                    ),
                options = mapOf("No thanks, I need help with something else." to {}),
            )
        talk(npc, "Talking to Gujou with a golden bowl", hooks)
        if (!blessed || !carries(LegendsObjs.bowl)) return
        // The Quick guide: "you can fail this" and lose prayer points. Authored: 1 in 4.
        if (random.of(BLESS_FAIL_ODDS) == 0) {
            statSub(stats.prayer, constant = BLESS_FAIL_DRAIN, percent = 0)
            mes("Your concentration slips and the blessing fails.") // Authored (not Wiki).
            return
        }
        invReplace(inv, LegendsObjs.bowl, 1, LegendsObjs.bowl_blessed)
    }

    /* The Shaman Caves (part B1): the mossy rocks, the notes, the fire wall */

    private suspend fun ProtectedAccess.searchMossyRocks() {
        if (state < SEEK_UNGADULU) {
            mes("You search the rocks but see nothing significant.")
            return
        }
        var crawl = false
        var picked = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Before agreeing to help Ungadulu or the first time after agreeing to:" to { false },
                        "If this is the first time searching the rocks after agreeing to free Ungadulu:" to { true },
                        "If successful:" to { crawl },
                        "If unsuccessful:" to { !crawl },
                    ),
                options =
                    mapOf(
                        "Yes, I'll crawl through. I'm very athletic." to {
                            // 50 Agility, boostable (Quick guide). Authored: a level-scaled fail chance.
                            picked = true
                            crawl = player.agilityLvl >= CRAWL_AGILITY && random.of(1, 100) <= crawlChance()
                        }
                    ),
            )
        talk(null, "Searching rocks or mossy rocks", hooks)
        if (!picked) return
        if (player.agilityLvl < CRAWL_AGILITY) {
            mes("You need an Agility level of $CRAWL_AGILITY to squeeze through the crevice.") // Authored.
            return
        }
        if (!crawl) {
            player.queueHit(delay = 1, type = HitType.Typeless, damage = minOf(CRAWL_FAIL_DAMAGE, player.hitpoints - 1).coerceAtLeast(0))
            return
        }
        telejump(collision.nearestWalkable(CAVE_ARRIVAL, 2))
        if (state < IN_CAVES) setState(IN_CAVES)
    }

    private fun ProtectedAccess.crawlChance(): Int = (CRAWL_BASE_CHANCE + (player.agilityLvl - CRAWL_AGILITY) * 2).coerceAtMost(95)

    private suspend fun ProtectedAccess.searchFurniture(note: ObjType, first: String, again: String) {
        if (state < IN_CAVES || carries(note)) {
            talk(null, again)
            return
        }
        talk(null, first)
        invAddOrDrop(objRepo, note)
    }

    private suspend fun ProtectedAccess.touchFireWall() {
        val burnt = random.of(2) == 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player gets burnt:" to { burnt },
                        "If the player avoids getting burnt:" to { !burnt },
                    )
            )
        talk(null, "Touching the fire wall", hooks)
        if (burnt) player.queueHit(delay = 1, type = HitType.Typeless, damage = minOf(FIRE_DAMAGE, player.hitpoints - 1).coerceAtLeast(0))
    }

    private suspend fun ProtectedAccess.investigateFireWall() {
        if (state < IN_CAVES) setState(IN_CAVES)
        talk(null, "Investigating the fire wall")
        if (state < FIRE_WALL) setState(FIRE_WALL)
    }

    /* The golden bowl, the reeds and the sacred pool */

    private suspend fun ProtectedAccess.makeBowl() {
        if (state < PURE_WATER) {
            mes("Nothing interesting happens.")
            return
        }
        if (!player.hasTool(LegendsObjs.hammer)) {
            mes("You need a hammer to work the metal with.")
            return
        }
        val bars = invTotal(inv, LegendsObjs.gold_bar)
        var make = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "With only 1 gold bar:" to { bars < 2 },
                        "With 2 gold bars:" to { bars >= 2 },
                    ),
                options = mapOf("Yes." to { make = bars >= 2 }),
                rewrites = { it.replace("solid gowl", "solid gold") },
                boxes = mapOf("You forge a beautiful bowl from solid gowl." to { true }),
            )
        talk(null, "Making the golden bowl", hooks)
        if (!make) return
        anim(LegendsSeqs.smith)
        delay(SMITH_TICKS)
        // The Quick guide: "You can fail this." Authored odds: 50 Smithing always succeeds, else 3 in 4.
        if (player.smithingLvl < BOWL_SMITHING && random.of(BOWL_FAIL_ODDS) == 0) {
            mes("You fail to shape the gold into a bowl.") // Authored (not Wiki).
            return
        }
        if (!invDel(inv, LegendsObjs.gold_bar, 2).success) return
        invAdd(inv, LegendsObjs.bowl)
        mes("You forge a beautiful bowl from solid gold.")
    }

    private suspend fun ProtectedAccess.takeReeds() {
        if (!carries(LegendsObjs.machete)) {
            mes("You need a machete to cut the reeds.") // Authored (Quick guide: machete on the reeds).
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough room in your inventory.")
            return
        }
        invAdd(inv, LegendsObjs.reed)
        mes("You cut a hollow reed.") // Authored.
    }

    private suspend fun ProtectedAccess.reedOnPool() {
        when {
            carries(LegendsObjs.bowl_blessed) -> {
                val hooks = SimpleQuestHooks(rewrites = { it.replace("enchanted vial", "blessed golden bowl") })
                talk(null, "Using a hollow reed on the pool with an enchanted vial", hooks)
                invReplace(inv, LegendsObjs.bowl_blessed, 1, LegendsObjs.bowl_pure)
                invDel(inv, LegendsObjs.reed, 1)
            }
            carries(LegendsObjs.bowl) -> {
                val hooks = SimpleQuestHooks(rewrites = { it.replace("your vial", "your golden bowl") })
                talk(null, "Using a hollow reed on the pool with an empty gold bowl", hooks)
                invReplace(inv, LegendsObjs.bowl, 1, LegendsObjs.bowl_water)
                invDel(inv, LegendsObjs.reed, 1)
            }
            else -> talk(null, "Investigating the water pool")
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
        /** In the Shaman Caves (QH 5-7 "investigating the cave"). */
        const val IN_CAVES = 6
        /** Investigated the fire wall: Ungadulu asked for pure water (QH talkedToUngadulu). */
        const val FIRE_WALL = 7
        /** Gujuo told of the sacred pool and the vessel (QH 8-11 "solving the caves"). */
        const val PURE_WATER = 8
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

        /** Inside the Shaman Caves' entrance (QH caveRoom1P2, by the cave entrance 2772-2773,9342). */
        val CAVE_ARRIVAL = CoordGrid(2774, 9340, 0)
        /** Outside the mossy rocks (2780-2782,2935-2936). */
        val MOSSY_ROCK_OUTSIDE = CoordGrid(2782, 2938, 0)

        const val CRAWL_AGILITY = 50
        const val CRAWL_BASE_CHANCE = 70
        const val CRAWL_FAIL_DAMAGE = 3
        const val FIRE_DAMAGE = 5
        const val BLESS_PRAYER = 42
        const val BLESS_FAIL_ODDS = 4
        const val BLESS_FAIL_DRAIN = 5
        const val BOWL_SMITHING = 50
        const val BOWL_FAIL_ODDS = 4
        const val SMITH_TICKS = 3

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
