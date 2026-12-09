package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onIfModalDrag
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.animalmagnetism.AnimalMagnetism.Companion.ANIMAL_MAGNETISM
import org.rsmod.content.quests.bonevoyage.BoneVoyage.Companion.BONE_VOYAGE
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy.Companion.GHOSTS_AHOY
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import java.util.WeakHashMap

/**
 * Dragon Slayer II, chapter 1 (OSRS Wiki walkthrough "Starting off" + transcript; Quest Helper's
 * `ds2` values): the start with Alec Kincade, Dallas Jones at Musa Point and in Elvarg's lair, the
 * blockage, the dragonkin laboratory, the Spawn and the mural, up to "meet me on Fossil Island".
 *
 * States (varbit ds2, cache end 215): 0; 5 Dallas at Musa Point; 10 Dallas in Elvarg's lair; 15
 * look around (the blockage, Investigate); 16 the blockage found (mine it with a pickaxe); 17 the
 * tunnel open (the laboratory scene plays on entering); 18 in the laboratory (inspect the mural);
 * 22 the Spawn out of the strange egg (kill it); 25 the mural again; 30 Dallas about the mural; 35
 * to the House on the Hill on Fossil Island.
 *
 * Chapter 2 (walkthrough "The House on the Hill"): 35 Dallas in the house's basement; 40 the 24 map
 * pieces (five finds, handed to Dallas: `fossil_map_piece_*`); 45 the map puzzle ([Ds2FossilMap]);
 * 50 solved (Dallas: "Finishing the map"); 55 find Jardric for a boat (the next chapter).
 *
 * Dallas is four spawns whose multinpcs show him by stage (Musa Point 5-10, the lair 10-19, the
 * laboratory 17-32, the House on the Hill 35-59). The bases have no ops of their own, so Talk-to is
 * bound once on the `dallas_jones` child they show and routed by the spawn. The blockage, the map
 * finds and the grid are multilocs on ds2 too: their ops are on the children they show.
 */
class DragonSlayerII
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val spawns: TempSpawns,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    private val speakers by lazy {
        mapOf("Alec Kincade" to Ds2Npcs.alec, "Dallas Jones" to Ds2Npcs.dallas)
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(DRAGON_SLAYER_II, value)

    /** The map puzzle each player has open (temp varps: kept here, rewritten on every open). */
    // transient: a relog or restart only reshuffles the puzzle (its varps are temp in the cache too).
    private val layouts = WeakHashMap<Player, Ds2FossilMap.Layout>()

    override fun ScriptContext.startup() {
        JournalStages.register(DRAGON_SLAYER_II) { journalStep(it) }
        with(QuestTalk) {
            register(npcTypes, Ds2Npcs.alec, DRAGON_SLAYER_II, wants = { state < COMPLETE }) { talkAlec(it) }
            register(npcTypes, Ds2Npcs.dallas, DRAGON_SLAYER_II, wants = { state in STARTED until COMPLETE }) {
                talkDallas(it)
            }
        }
        bind(Ds2Locs.blockage_investigate, "Investigate") { investigateBlockage() }
        bind(Ds2Locs.blockage_mine, "Mine") { mineBlockage() }
        bind(Ds2Locs.blockage_enter, "Enter") { enterLab() }
        bind(listOf(Ds2Locs.lab_exit), "Enter") { telejump(LAIR_TUNNEL) }
        bind(listOf(Ds2Locs.mural), "Investigate") { investigateMural() }
        bind(listOf(Ds2Locs.machinery), "Inspect") { inspectMachinery() }
        for (find in MAP_FINDS) bind(listOf(find.loc), "Search") { searchForPieces(find) }
        bind(listOf(Ds2Locs.map_puzzle), "Complete") { openMap() }
        onIfModalButton(Ds2Components.grid) { rotatePiece(it.comsub, it.op) }
        onIfModalDrag(Ds2Components.grid) { swapPieces(it.selectedSlot, it.targetSlot) }
    }

    /** Binds [label] on each of [locs]; fails at startup if one has no such op. */
    private fun ScriptContext.bind(
        locs: List<org.rsmod.game.type.loc.LocType>,
        label: String,
        action: suspend ProtectedAccess.() -> Unit,
    ) {
        for (loc in locs) {
            check(onLocOpLabel(locTypes, loc, label) { action() }) { "DS2: ${loc.internalName} has no '$label' op" }
        }
    }

    /** The Quick guide step each chapter-1 stage is on (quest_dragonslayer2.journal). */
    private fun journalStep(player: Player): Int? =
        when (player.questState(DRAGON_SLAYER_II)) {
            STARTED -> 2
            LAIR -> 3
            in LOOK_AROUND..TUNNEL -> 4
            in LAB_FOUND until SPAWN_KILLED -> 5
            SPAWN_KILLED -> 6
            MURAL_SEEN -> 7
            FOSSIL -> 8
            in PIECES until PUZZLE -> 9
            in PUZZLE until MAP_SOLVED -> 10
            MAP_SOLVED -> 11
            JARDRIC -> 12
            else -> null
        }

    /* Alec Kincade, outside the Myths' Guild */

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.questPoints >= REQUIRED_QP &&
            REQUIRED_SKILLS.all { (stat, level) -> statBase(stat) >= level } &&
            REQUIRED_QUESTS.all { player.isQuestComplete(it) } &&
            // TODO(TOTC): isQuestComplete(TOTC) once skilling's A Tail of Two Cats merges; 70 is its
            // cache end state (dbrow quest_tailoftwocats).
            player.vars[Ds2VarBits.twocats] >= TOTC_COMPLETE &&
            // Wiki: "Started the Barbarian Training pyre-ship portion" (Otto's pyre lesson).
            player.vars[Ds2VarBits.barbarian_pyre] >= 1

    private suspend fun ProtectedAccess.talkAlec(npc: Npc) {
        if (state == 0) {
            val meets = meetsRequirements()
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If the player does not meet all the requirements:" to { !meets },
                            "If the player meets all the requirements:" to { meets },
                        ),
                    options = mapOf("Yes." to { setState(STARTED) }),
                )
            runQuestSection(npc, dialogue, "Talking to Alec Kincade", hooks, speakers)
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        // Chapter 1 is all before the Ancient Doors.
                        "Before reaching the Ancient Doors:" to { true },
                        "Once the player reaches the point where they must find Bob the Cat:" to { false },
                        "Once the player recovers Bob's memories as Robert:" to { false },
                        "Once the player opens the Lithkren Vault:" to { false },
                        "Once Zorgoth and Galvek escape from the vault:" to { false },
                    )
            )
        runQuestSection(npc, dialogue, "Talking to Alec again", hooks, speakers)
    }

    /* Dallas Jones */

    private suspend fun ProtectedAccess.talkDallas(npc: Npc) {
        val spawn = npc.type
        when {
            spawn.isType(Ds2Npcs.dallas_musa) -> talkDallasMusa(npc)
            spawn.isType(Ds2Npcs.dallas_lair) -> talkDallasLair(npc)
            spawn.isType(Ds2Npcs.dallas_lab) -> talkDallasLab(npc)
            spawn.isType(Ds2Npcs.dallas_fossil) -> talkDallasFossil(npc)
        }
    }

    private suspend fun ProtectedAccess.talkDallasMusa(npc: Npc) {
        if (state == STARTED) {
            // Either answer ends in "Meet me in Elvarg's Lair": that's where he goes.
            val hooks =
                SimpleQuestHooks(options = mapOf("Remind me." to { setState(LAIR) }, "Yes I know it well." to { setState(LAIR) }))
            runQuestSection(npc, dialogue, "Talking to Dallas Jones", hooks, speakers)
        } else {
            startDialogue(npc) { chatNpc(neutral, "Meet me in Elvarg's Lair beneath Crandor when you're ready to begin.") }
        }
    }

    private suspend fun ProtectedAccess.talkDallasLair(npc: Npc) {
        when (state) {
            LAIR -> {
                runQuestSection(npc, dialogue, "Talking to Dallas in Elvarg's Lair", speakers = speakers)
                if (state == LAIR) setState(LOOK_AROUND)
            }
            LOOK_AROUND ->
                startDialogue(npc) {
                    chatNpc(
                        neutral,
                        LOOK_AROUND_LINE,
                    )
                }
            BLOCKAGE -> runQuestSection(npc, dialogue, "After investigating the blockage", speakers = speakers)
            else -> runQuestSection(npc, dialogue, "After mining the blockage", speakers = speakers)
        }
    }

    private suspend fun ProtectedAccess.talkDallasLab(npc: Npc) {
        when (state) {
            TUNNEL -> labScene(npc)
            in LAB_FOUND until SPAWN_KILLED -> runQuestSection(npc, dialogue, "Talking to Dallas again", speakers = speakers)
            SPAWN_KILLED -> runQuestSection(npc, dialogue, "Talking to Dallas after killing the spawn", speakers = speakers)
            MURAL_SEEN -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                // The House on the Hill's ancient diary is the next chapter's.
                                "If the player has read the ancient diary:" to { false },
                                "If the player has not read the ancient diary:" to { true },
                            )
                    )
                runQuestSection(npc, dialogue, "Talking to Dallas after inspecting the mural", hooks, speakers)
                if (state == MURAL_SEEN) setState(FOSSIL)
            }
            else -> runQuestSection(npc, dialogue, "Talking to Dallas again (2)", speakers = speakers)
        }
    }

    /* The blockage and the laboratory */

    private suspend fun ProtectedAccess.investigateBlockage() {
        if (state != LOOK_AROUND) return
        // Authored (not Wiki): the walkthrough only says the wall is "covered up".
        mes("This wall looks like it has been covered up. You might be able to mine through it.")
        setState(BLOCKAGE)
    }

    private suspend fun ProtectedAccess.mineBlockage() {
        if (state != BLOCKAGE) return
        if (Mining.findPickaxe(player, objTypes) == null) {
            // Authored (not Wiki).
            mes("You need a pickaxe to mine through the blockage.")
            return
        }
        // Authored (not Wiki).
        mes("You swing your pickaxe at the blockage...")
        delay(MINE_TICKS)
        mes("...and it crumbles away, revealing a tunnel.")
        setState(TUNNEL)
    }

    private suspend fun ProtectedAccess.enterLab() {
        if (state < TUNNEL) return
        telejump(LAB_ARRIVAL)
        // Dallas's chathead from the speakers map (he follows you in).
        if (state == TUNNEL) labScene(null)
    }

    /** "The Secret Laboratory": Dallas and the player on arriving (17 -> 18). */
    private suspend fun ProtectedAccess.labScene(npc: Npc?) {
        runQuestSection(npc, dialogue, "The Secret Laboratory", speakers = speakers)
        if (state == TUNNEL) setState(LAB_FOUND)
    }

    private suspend fun ProtectedAccess.investigateMural() {
        when {
            state in LAB_FOUND until SPAWN -> {
                // Wiki: the Spawn bursts out of the strange egg when you try to inspect the mural.
                setState(SPAWN)
                spawnSpawn(player)
            }
            state in SPAWN until SPAWN_KILLED -> spawnSpawn(player)
            state == SPAWN_KILLED -> {
                runQuestSection(null, dialogue, "Inspecting the Ancient Mural")
                if (state == SPAWN_KILLED) setState(MURAL_SEEN)
            }
            state >= MURAL_SEEN -> runQuestSection(null, dialogue, "Inspecting the Ancient Mural")
        }
    }

    private fun spawnSpawn(player: Player) {
        spawns.spawn(player, SPAWN_KEY, Ds2Npcs.spawn, SPAWN_AT, SPAWN_LIFETIME, attack = true) { owner ->
            if (owner.questState(DRAGON_SLAYER_II) in SPAWN until SPAWN_KILLED) {
                owner.setQuestState(DRAGON_SLAYER_II, SPAWN_KILLED)
            }
        }
    }

    private suspend fun ProtectedAccess.inspectMachinery() {
        runQuestSection(null, dialogue, "Inspecting the Ancient Machinery")
        if (state in TUNNEL until COMPLETE && !carries(Ds2Objs.crandor_notes)) {
            invAddOrDrop(objRepo, Ds2Objs.crandor_notes)
        }
    }

    /* Chapter 2: the House on the Hill */

    private suspend fun ProtectedAccess.talkDallasFossil(npc: Npc) {
        when (state) {
            FOSSIL -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                // The straight path: its "not read" menu loops back into it (above).
                                "If the player has read the ancient diary:" to { true },
                                "If the player has not read the ancient diary:" to { false },
                            )
                    )
                runQuestSection(npc, dialogue, "Talking to Dallas", hooks, speakers)
                if (state == FOSSIL) setState(PIECES)
            }
            in PIECES until PUZZLE -> talkPieces(npc)
            in PUZZLE until MAP_SOLVED -> {
                var now = false
                startDialogue(npc) {
                    // Wiki lines ("Searching the map pieces"), once every piece is with him.
                    chatNpc(neutral, "Now then, shall we see about finishing this map?")
                    now = choice2("Let's do it!", true, "Not right now.", false)
                    if (now) {
                        chatPlayer(neutral, "Let's do it!")
                    } else {
                        chatPlayer(neutral, "Not right now.")
                        chatNpc(neutral, "Fair enough. Let me know when you're ready.")
                    }
                }
                if (now) openMap()
            }
            MAP_SOLVED -> {
                runQuestSection(npc, dialogue, "Finishing the map", speakers = speakers)
                if (state == MAP_SOLVED) setState(JARDRIC)
            }
            else -> runQuestSection(npc, dialogue, "Talking to Dallas again (3)", speakers = speakers)
        }
    }

    /** "Searching the map pieces": the pieces you carry go to Dallas; all 24 -> the puzzle. */
    private suspend fun ProtectedAccess.talkPieces(npc: Npc) {
        var doIt = false
        var handed = 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have map pieces on them:" to { handed == 0 },
                        "If there are more pieces to find:" to { piecesLeft() > 0 },
                        "If there are no more pieces to find:" to { piecesLeft() == 0 },
                    ),
                options =
                    mapOf(
                        // He takes what you carry ("Great. I'll look after them for you.").
                        "Let's talk about the investigation." to { handed = handInPieces() },
                        "Let's do it!" to { doIt = true },
                    ),
                rewrites = { it.replace("[amount]", piecesLeft().toString()) },
            )
        runQuestSection(npc, dialogue, "Searching the map pieces", hooks, speakers)
        if (state in PIECES until PUZZLE && piecesLeft() == 0) setState(PUZZLE)
        if (doIt && state == PUZZLE) openMap()
    }

    private fun ProtectedAccess.piecesLeft(): Int = MAP_FINDS.sumOf { find -> find.pieces.count { player.vars[it.given] == 0 } }

    /** Gives Dallas every map piece carried (and flags it); returns how many. */
    private fun ProtectedAccess.handInPieces(): Int {
        var given = 0
        for (piece in MAP_FINDS.flatMap { it.pieces }) {
            if (!carries(piece.obj)) continue
            invDel(inv, piece.obj)
            VarPlayerIntMapSetter.set(player, piece.given, 1)
            given++
        }
        return given
    }

    private suspend fun ProtectedAccess.searchForPieces(find: MapFind) {
        if (state !in PIECES until PUZZLE) return
        val missing = find.pieces.filter { player.vars[it.given] == 0 && !carries(it.obj) }
        if (missing.isEmpty()) {
            // Authored (not Wiki).
            mes("You find nothing else of interest.")
            return
        }
        if (inv.freeSpace() < missing.size) {
            // Authored (not Wiki).
            mes("You need ${missing.size} free inventory spaces to take the map pieces.")
            return
        }
        for (piece in missing) invAdd(inv, piece.obj)
        // Authored (not Wiki): the walkthrough only counts what each spot holds.
        mes(if (missing.size == 1) "You find a map piece." else "You find ${missing.size} map pieces.")
    }

    /* The map puzzle */

    private fun ProtectedAccess.openMap() {
        if (state !in PUZZLE until MAP_SOLVED) return
        val layout = layouts.getOrPut(player) { Ds2FossilMap.testLayout?.copy() ?: Ds2FossilMap.shuffled() }
        writeLayout(layout)
        ifOpenMainModal(Ds2Interfaces.map)
        ifSetEvents(Ds2Components.grid, 0 until Ds2FossilMap.SLOTS, IfEvent.Op1, IfEvent.Op2, IfEvent.Op10, IfEvent.Depth1, IfEvent.DragTarget)
    }

    private fun ProtectedAccess.writeLayout(layout: Ds2FossilMap.Layout) {
        for ((i, slot) in Ds2FossilMap.FREE.withIndex()) {
            VarPlayerIntMapSetter.set(player, Ds2VarBits.map_pieces[i], layout.pieces[slot])
            VarPlayerIntMapSetter.set(player, Ds2VarBits.map_angles[i], layout.angles[slot])
        }
    }

    private fun ProtectedAccess.rotatePiece(slot: Int, op: IfButtonOp) {
        val layout = layouts[player] ?: return
        if (state !in PUZZLE until MAP_SOLVED) return
        if (!layout.rotate(slot, op.slot)) return
        writeSlot(layout, slot)
        checkSolved(layout)
    }

    private fun ProtectedAccess.swapPieces(from: Int?, to: Int?) {
        val layout = layouts[player] ?: return
        if (state !in PUZZLE until MAP_SOLVED || from == null || to == null) return
        if (!layout.swap(from, to)) return
        writeSlot(layout, from)
        writeSlot(layout, to)
        checkSolved(layout)
    }

    private fun ProtectedAccess.writeSlot(layout: Ds2FossilMap.Layout, slot: Int) {
        val i = Ds2FossilMap.FREE.indexOf(slot)
        VarPlayerIntMapSetter.set(player, Ds2VarBits.map_pieces[i], layout.pieces[slot])
        VarPlayerIntMapSetter.set(player, Ds2VarBits.map_angles[i], layout.angles[slot])
    }

    /** Solved: the puzzle closes and the grid shows the map (Dallas then has his say). */
    private fun ProtectedAccess.checkSolved(layout: Ds2FossilMap.Layout) {
        if (!layout.isSolved()) return
        layouts.remove(player)
        ifClose()
        setState(MAP_SOLVED)
    }

    /** One spot's map pieces: each obj with the varbit flagging it handed to Dallas. */
    internal class MapPiece(val obj: ObjType, val given: VarBitType)

    internal class MapFind(val loc: org.rsmod.game.type.loc.LocType, val pieces: List<MapPiece>)

    public companion object {
        public const val STARTED: Int = 5
        public const val LAIR: Int = 10
        public const val LOOK_AROUND: Int = 15
        public const val BLOCKAGE: Int = 16
        public const val TUNNEL: Int = 17
        public const val LAB_FOUND: Int = 18
        public const val SPAWN: Int = 22
        public const val SPAWN_KILLED: Int = 25
        public const val MURAL_SEEN: Int = 30
        public const val FOSSIL: Int = 35
        public const val PIECES: Int = 40
        public const val PUZZLE: Int = 45
        public const val MAP_SOLVED: Int = 50
        public const val JARDRIC: Int = 55
        public const val COMPLETE: Int = 215

        public const val REQUIRED_QP: Int = 200
        private const val TOTC_COMPLETE = 70
        private const val MINE_TICKS = 3
        private const val SPAWN_KEY = "ds2_spawn"
        private const val LOOK_AROUND_LINE =
            "This is where Elvarg made her home. There must be something here to point us in the right direction. Have a look around and see what you can find."
        private const val SPAWN_LIFETIME = 1000

        public val REQUIRED_SKILLS: List<Pair<StatType, Int>> by lazy {
            listOf(
                stats.magic to 75,
                stats.smithing to 70,
                stats.mining to 68,
                stats.crafting to 62,
                stats.agility to 60,
                stats.thieving to 60,
                stats.construction to 50,
                stats.hitpoints to 50,
            )
        }

        private val REQUIRED_QUESTS: List<QuestDef> by lazy {
            listOf(LEGENDS_QUEST, DREAM_MENTOR, ANIMAL_MAGNETISM, GHOSTS_AHOY, BONE_VOYAGE, CLIENT_OF_KOUREND)
        }

        /** Walkthrough + Quest Helper: where each of the 24 map pieces is found. */
        internal val MAP_FINDS: List<MapFind> by lazy {
            fun find(loc: org.rsmod.game.type.loc.LocType, vararg codes: String) =
                MapFind(loc, codes.map { code -> MapPiece(Ds2Objs.mapPiece(code), Ds2VarBits.mapPieceGiven(code)) })
            listOf(
                find(Ds2Locs.chest_1, "a1", "a3", "a4", "a6", "b1"),
                find(Ds2Locs.chest_2, "b2", "b4", "b5"),
                find(Ds2Locs.fungi, "c1", "c3", "c4", "c5"),
                find(Ds2Locs.briar, "d2", "d4", "d5", "d6", "e1", "e2", "e3"),
                find(Ds2Locs.mushtree, "e5", "f2", "f4", "f5", "f6"),
            )
        }

        /** In front of the blockage, outside the tunnel (it's approached from the south). */
        public val LAIR_TUNNEL: CoordGrid = CoordGrid(2860, 9647, 0)
        /** Inside the laboratory, north of its cave exit. */
        public val LAB_ARRIVAL: CoordGrid = CoordGrid(2866, 9674, 0)
        /** Beside the strange egg, in front of the mural. */
        public val SPAWN_AT: CoordGrid = CoordGrid(2866, 9678, 0)

        public val DRAGON_SLAYER_II: QuestDef =
            QuestDef(
                name = "Dragon Slayer II",
                varbit = { Ds2VarBits.quest },
                complete = COMPLETE,
                questPoints = 5,
                rewards =
                    listOf(
                        "5 Quest Points",
                        "80,000 Smithing experience",
                        "60,000 Mining experience",
                        "50,000 Agility experience",
                        "50,000 Thieving experience",
                        "Access to the Myths' Guild",
                    ),
                scrollObj = { Ds2Objs.crandor_notes },
                listRow = "quest_dragonslayer2",
            )
    }
}

internal object Ds2Npcs : NpcReferences() {
    val alec = find("alec_kincade")
    val dallas = find("dallas_jones")
    val dallas_musa = find("dallas_jones_musa")
    val dallas_lair = find("dallas_jones_crandor_lair")
    val dallas_lab = find("dallas_jones_crandor_lab")
    val spawn = find("strange_spawn")
    val dallas_fossil = find("dallas_jones_fossil_island")
}

internal object Ds2Locs : LocReferences() {
    val blockage_investigate =
        listOf(find("dragon_slayer_mine_tunnel_right_investigate"), find("dragon_slayer_mine_tunnel_left_investigate"))
    val blockage_mine = listOf(find("dragon_slayer_mine_tunnel_right_mine"), find("dragon_slayer_mine_tunnel_left_mine"))
    val blockage_enter = listOf(find("dragon_slayer_mine_tunnel_right_enter"), find("dragon_slayer_mine_tunnel_left_enter"))
    val lab_exit = find("crandor_lab_exit")
    val mural = find("crandor_lab_birthing_pool_mural")
    val machinery = find("crandor_lab_machine_notes")
    val chest_1 = find("ds2_map_chest_1_op")
    val chest_2 = find("ds2_map_chest_2_op")
    val fungi = find("ds2_map_fungi_op")
    val briar = find("ds2_map_bush_op")
    val mushtree = find("ds2_map_tree_op")
    val map_puzzle = find("fossil_dragonkin_map_puzzle")
}

internal object Ds2Objs : ObjReferences() {
    val crandor_notes = find("ds2_crandor_notes")
    private val pieces = PIECE_CODES.associateWith { find("fossil_map_piece_$it") }

    fun mapPiece(code: String): ObjType = pieces.getValue(code)
}

/** The 24 map pieces' codes (grid slot names: Quest Helper's hadMap1..24). */
private val PIECE_CODES =
    listOf("a1", "a3", "a4", "a6", "b1", "b2", "b4", "b5", "c1", "c3", "c4", "c5") +
        listOf("d2", "d4", "d5", "d6", "e1", "e2", "e3", "e5", "f2", "f4", "f5", "f6")

internal object Ds2VarBits : VarBitReferences() {
    val quest = find("ds2")
    val twocats = find("twocats_quest")
    val barbarian_pyre = find("brut_craft_ship")
    private val given = PIECE_CODES.associateWith { find("fossil_map_piece_$it") }
    /** The puzzle's piece / angle varbits, by free slot (Ds2FossilMap.FREE order). */
    val map_pieces = Ds2FossilMap.FREE.map { find("ds2_map_piece_${Ds2FossilMap.slotName(it)}") }
    val map_angles = Ds2FossilMap.FREE.map { find("ds2_map_angle_${Ds2FossilMap.slotName(it)}") }

    fun mapPieceGiven(code: String): VarBitType = given.getValue(code)
}

internal object Ds2Interfaces : InterfaceReferences() {
    val map = find("ds2_fossil_map")
}

internal object Ds2Components : ComponentReferences() {
    val grid = find("ds2_fossil_map:grid")
}
