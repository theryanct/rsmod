package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.config.constants
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.FORGE
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEYS
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.content.quests.fremenniktrials.ftComplete
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II: the Fremennik key piece under Ungael, `ds2_frem` (Quest Helper
 * gettingTheFremennikKey): 10 Brundt told, 20 been to Ungael, 30 Vorkath defeated, 35 the piece
 * taken (40, the mithril door, is Ds2Forge's).
 * - Brundt (Rellekka) is asked about "the dragonkin fortress" (10); Torfinn on the docks takes
 *   you to Ungael (Wiki "Torfinn"; the Wiki's 100,000 coin fee is dropped, Ryan's no-entry-cost rule).
 * - Torfinn and the Rellekka boat are multis on `ds2_frem`: Talk-to only below 20, then "Ungael" and
 *   the boat's "Travel" (Wiki: they "unlock after travelling to the Ungael for the first time"), and
 *   from 25 on, so for good after the quest, his "collect" forms. Items are never lost to him here,
 *   so "Collect" always has nothing (Transcript:Torfinn, `torfinn.dialogue`).
 * - The quest version of Vorkath is on the island from the first step ("will wake up and start
 *   attacking immediately", Wiki). TODO(Vorkath item): its real fight; until the engine lands
 *   the cache's `vorkath_quest` fights with its stats alone.
 * - Killing him (30) opens the way north-west to the dragonkin laboratory: six old notes to find
 *   (optional), spiders (Wiki "Spider (Ungael)": level 35, venomous), a lever in the south-west (15% run
 *   energy, Wiki) that starts a timer on the east door; the key room's stone chest holds the dragon
 *   key piece and the ancient key (35). Both are given again if lost (Wiki: "you do not need to
 *   fight Vorkath again").
 *
 * Not on the Wiki (authored, flagged for the checker): the lever's timer length, the arrival tiles,
 * the lab's door from the inside, the lever messages.
 */
class Ds2Ungael
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val spawns: TempSpawns,
    private val locRepo: LocRepository,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }
    private val torfinnDialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "torfinn") }

    private val speakers by lazy {
        mapOf("Brundt the Chieftain" to Ds2UngaelNpcs.brundt, "Torfinn" to Ds2UngaelNpcs.torfinn)
    }

    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private val ProtectedAccess.frem: Int
        get() = player.vars[Ds2UngaelVarBits.frem]

    private fun ProtectedAccess.setFrem(value: Int) = VarPlayerIntMapSetter.set(player, Ds2UngaelVarBits.frem, value)

    // transient: the lever's countdown is a per-player run; a relog just means pulling it again.
    private val leverPulled = ConcurrentHashMap<Long, Int>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, Ds2UngaelNpcs.brundt, DRAGON_SLAYER_II, wants = { fremWanted() }) { talkBrundt(it) }
            for (torfinn in Ds2UngaelNpcs.torfinns_rellekka) {
                // Past the piece too: a lost piece or key is fetched again (Wiki: "you will need to return").
                register(npcTypes, torfinn, DRAGON_SLAYER_II, wants = { ds2 in KEYS until FORGE && frem >= TALKED }) { talkTorfinn(it) }
                default(npcTypes, torfinn) { greetTorfinn(it) }
            }
            for (torfinn in Ds2UngaelNpcs.torfinns_ungael) default(npcTypes, torfinn) { talkTorfinnOnUngael(it) }
        }
        for (torfinn in Ds2UngaelNpcs.torfinns_rellekka - Ds2UngaelNpcs.torfinn) {
            check(onNpcOpLabel(npcTypes, torfinn, "Ungael") { travelToUngael() }) { "DS2: Torfinn has no Ungael op" }
        }
        for (torfinn in Ds2UngaelNpcs.torfinns_ungael) {
            check(onNpcOpLabel(npcTypes, torfinn, "Rellekka") { backToRellekka() }) { "DS2: Torfinn has no Rellekka op" }
        }
        for (torfinn in Ds2UngaelNpcs.torfinns_collect) {
            check(onNpcOpLabel(npcTypes, torfinn, "Collect") { collect(it) }) { "DS2: Torfinn has no Collect op" }
        }
        check(bindFirstOp(Ds2UngaelLocs.boat_rellekka) { travelToUngael() }) { "DS2: the Rellekka boat has no op" }
        check(bindFirstOp(Ds2UngaelLocs.boat_ungael) { backToRellekka() }) { "DS2: the Ungael boat has no op" }
        // A multiloc's base has no ops (its children do): bind whichever of each pair carries one.
        check(bindFirstOp(Ds2UngaelLocs.lab_entrance) { enterLab() }) { "DS2: ungael_lab_entrance has no op" }
        bindFirstOp(Ds2UngaelLocs.lab_exit) { leaveLab() }
        val notes = Ds2UngaelLocs.machines.indices.count { note -> bindFirstOp(Ds2UngaelLocs.machines[note]) { inspectNotes(note) } }
        check(notes > 0) { "DS2: no Ungael machine loc has an op" }
        check(bindFirstOp(Ds2UngaelLocs.lever_off) { pullLever() }) { "DS2: the Ungael lever has no op" }
        // The map has only the wall pieces either side of the doorway; the door itself is placed here.
        check(bindFirstOp(Ds2UngaelLocs.door) { loc -> openDoor(loc) }) { "DS2: the Ungael door has no op" }
        onPlayerLogin { placeDoor() }
        val chests = listOf(Ds2UngaelLocs.chest_closed, Ds2UngaelLocs.chest_open).count { bindFirstOp(it) { searchChest() } }
        check(chests > 0) { "DS2: no Ungael chest loc has an op" }
    }

    /** Binds the loc's first named op: its labels aren't on the Wiki's text, only "Inspect"/"Pull"/"Open"/"Search". */
    private fun ScriptContext.bindFirstOp(loc: LocType, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit): Boolean {
        val slot = locTypes[loc].op.indexOfFirst { !it.isNullOrBlank() } + 1
        if (slot == 0) return false
        when (slot) {
            1 -> onOpLoc1(loc) { action(it.loc) }
            2 -> onOpLoc2(loc) { action(it.loc) }
            3 -> onOpLoc3(loc) { action(it.loc) }
            4 -> onOpLoc4(loc) { action(it.loc) }
            else -> onOpLoc5(loc) { action(it.loc) }
        }
        return true
    }

    private fun placeDoor() {
        if (locRepo.findExact(DOOR_AT, Ds2UngaelLocs.door) != null) return
        // Authored: the angle and shape (the wall pieces beside it run north-south).
        locRepo.add(DOOR_AT, Ds2UngaelLocs.door, Int.MAX_VALUE, LocAngle.West, LocShape.WallStraight)
    }

    private fun ProtectedAccess.fremWanted(): Boolean = ds2 in KEYS until FORGE && frem < PIECE

    /* Rellekka: Brundt and Torfinn */

    private suspend fun ProtectedAccess.talkBrundt(npc: Npc) {
        val again = frem >= TALKED
        val section = if (again) "Talking to Brundt again" else "Talking to Brundt the Chieftain"
        val hooks =
            SimpleQuestHooks(
                // Exile is the Fremennik Trials' (Brundt's banishment): not tracked for this piece.
                conditions = mapOf("If the player is exiled:" to { false }),
                options = mapOf("Ask about the dragonkin fortress." to { if (frem < TALKED) setFrem(TALKED) }),
                rewrites = fremennikNamed(),
            )
        runQuestSection(npc, dialogue, section, hooks, speakers)
    }

    private suspend fun ProtectedAccess.talkTorfinn(npc: Npc) {
        var go = false
        val first = frem == TALKED
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If the player is not exiled:" to { true }, "If the player is exiled:" to { false }),
                options = mapOf("I'm ready." to { go = true }, "Yes please." to { go = true }),
                rewrites = fremennikNamed(),
            )
        runQuestSection(npc, dialogue, if (first) "Talking to Torfinn" else "Talking to Torfinn again", hooks, speakers)
        if (go) travelToUngael()
    }

    private fun ProtectedAccess.fremennikNamed(): (String) -> String {
        val name = player.fremennikName
        return { it.replace("[Fremennik name]", name) }
    }

    /** Torfinn in Rellekka when the key piece doesn't want him: the trip once made before, else a greeting. */
    private suspend fun ProtectedAccess.greetTorfinn(npc: Npc) {
        when {
            frem >= TRAVELLED -> if (offeredTrip(npc, "After Dragon Slayer II - Rellekka")) travelToUngael()
            player.ftComplete ->
                runTorfinn(npc, "After The Fremennik Trials but before Dragon Slayer II")
            else -> runTorfinn(npc, "Before The Fremennik Trials")
        }
    }

    /** At any stage: nobody is left on Ungael without a way back. */
    private suspend fun ProtectedAccess.talkTorfinnOnUngael(npc: Npc) {
        if (offeredTrip(npc, "After Dragon Slayer II - Ungael")) backToRellekka()
    }

    private suspend fun ProtectedAccess.offeredTrip(npc: Npc, section: String): Boolean {
        var go = false
        runTorfinn(npc, section, mapOf("Yes please." to suspend { go = true }))
        return go
    }

    private suspend fun ProtectedAccess.collect(npc: Npc) = runTorfinn(npc, "Right-click Collect")

    private suspend fun ProtectedAccess.runTorfinn(
        npc: Npc,
        section: String,
        options: Map<String, suspend () -> Unit> = emptyMap(),
    ) {
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If the player does not have items in Torfinn's collection:" to { true }),
                options = options,
                rewrites = fremennikNamed(),
            )
        runQuestSection(npc, torfinnDialogue, section, hooks, speakers)
    }

    private fun ProtectedAccess.travelToUngael() {
        if (frem in TALKED until TRAVELLED) setFrem(TRAVELLED)
        telejump(ARRIVAL)
        if (frem < DEFEATED) spawnVorkath(player)
    }

    private fun spawnVorkath(player: Player) {
        spawns.spawn(
            player,
            VORKATH_KEY,
            Ds2UngaelNpcs.vorkath,
            VORKATH_AT,
            VORKATH_LIFETIME,
            attack = true,
            onKilled = { hero -> vorkathKilled(hero) },
        )
    }

    private fun vorkathKilled(hero: Player) {
        if (hero.questState(DRAGON_SLAYER_II) !in KEYS until FORGE) return
        if (hero.vars[Ds2UngaelVarBits.frem] in TALKED until DEFEATED) {
            VarPlayerIntMapSetter.set(hero, Ds2UngaelVarBits.frem, DEFEATED)
        }
    }

    private fun ProtectedAccess.backToRellekka() {
        spawns.despawn(player, VORKATH_KEY)
        telejump(RELLEKKA)
    }

    /* The laboratory */

    private fun ProtectedAccess.enterLab() {
        if (frem < DEFEATED) {
            mes("You can't get past Vorkath.") // Authored (not Wiki).
            return
        }
        telejump(LAB_IN)
        for ((i, at) in SPIDER_SPOTS.withIndex()) spawns.spawn(player, "$SPIDER_KEY$i", Ds2UngaelNpcs.spider, at, SPIDER_LIFETIME, attack = false)
    }

    private fun ProtectedAccess.leaveLab() {
        leverPulled.remove(player.ownerKey)
        telejump(LAB_OUT)
    }

    private fun ProtectedAccess.inspectNotes(index: Int) {
        val note = Ds2UngaelObjs.notes[index]
        if (carries(note)) {
            mes("You have already found these notes.") // Authored (not Wiki).
            return
        }
        invAddOrDrop(objRepo, note)
        mes("You find some old notes.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.pullLever() {
        if (frem < DEFEATED) return
        if (player.runEnergy < constants.run_max_energy * LEVER_RUN_PERCENT / 100) {
            mes("You don't have enough run energy to pull the lever and reach the door in time.") // Authored (not Wiki).
            return
        }
        leverPulled[player.ownerKey] = mapClock
        mes("You pull the lever. A door unlocks somewhere nearby.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.openDoor(loc: BoundLocInfo) {
        val inside = player.coords.x >= loc.coords.x
        if (inside) return telejump(CoordGrid(loc.coords.x - 1, player.coords.z, loc.coords.level))
        val pulled = leverPulled[player.ownerKey]
        if (pulled == null || mapClock - pulled > DOOR_TICKS) {
            mes("The door is locked.") // Authored (not Wiki).
            return
        }
        telejump(CoordGrid(loc.coords.x + 1, player.coords.z, loc.coords.level))
    }

    private fun ProtectedAccess.searchChest() {
        if (frem < DEFEATED) return
        val wantPiece = !carries(Ds2UngaelObjs.piece_frem) && ds2 in KEYS until FORGE
        val wantKey = !carries(Ds2UngaelObjs.ancient_key) && frem < OPENED_DOOR
        if (!wantPiece && !wantKey) {
            mes("The chest is empty.") // Authored (not Wiki).
            return
        }
        if (wantPiece) invAddOrDrop(objRepo, Ds2UngaelObjs.piece_frem)
        if (wantKey) invAddOrDrop(objRepo, Ds2UngaelObjs.ancient_key)
        val found = if (wantPiece && wantKey) "a dragon key piece and an ancient key" else if (wantPiece) "a dragon key piece" else "an ancient key"
        if (frem < PIECE) {
            setFrem(PIECE)
            DragonSlayerII.countPieces(player)
        }
        mes("You find $found.") // Authored (not Wiki).
    }

    companion object {
        const val TALKED = 10
        /** The first value the cache shows Torfinn's and the boat's travel options at. */
        const val TRAVELLED = 20
        const val DEFEATED = 30
        const val PIECE = 35
        private const val OPENED_DOOR = 40
        private const val VORKATH_KEY = "ds2_vorkath_quest"
        private const val SPIDER_KEY = "ds2_ungael_spider_"
        private const val VORKATH_LIFETIME = 6000
        private const val SPIDER_LIFETIME = 3000
        /** Wiki: "pull a lever in the south-west with at least 15% run". */
        private const val LEVER_RUN_PERCENT = 15
        /** Authored (not Wiki: "a timer will start"): 40 ticks, the run to the east room with margin. */
        private const val DOOR_TICKS = 40

        /** Wiki "Door (Ungael laboratory)" pin (2288,10465). */
        val DOOR_AT: CoordGrid = CoordGrid(2288, 10465, 0)
        /** Quest Helper: Vorkath (2273,4065,0). */
        val VORKATH_AT: CoordGrid = CoordGrid(2273, 4065, 0)
        /** Wiki Torfinn's Ungael pins (2278,4034); the exact tile is authored. */
        val ARRIVAL: CoordGrid = CoordGrid(2278, 4034, 0)
        /** The dock beside Torfinn and the boat (Shortest Path boats.tsv "Rellekka, Ungael"). */
        val RELLEKKA: CoordGrid = CoordGrid(2640, 3697, 0)
        /** Authored, unsourced: inside the lab by its entrance (Wiki: the lever is at 2260,10464). */
        val LAB_IN: CoordGrid = CoordGrid(2257, 10465, 0)
        /** Authored, unsourced: outside the cave entrance (Quest Helper: ungael_lab_entrance 2249,4078). */
        val LAB_OUT: CoordGrid = CoordGrid(2249, 4076, 0)

        /** Wiki "Spider (Ungael)" pins, plane 0. */
        val SPIDER_SPOTS: List<CoordGrid> =
            listOf(
                CoordGrid(2257, 10463, 0),
                CoordGrid(2261, 10472, 0),
                CoordGrid(2267, 10478, 0),
                CoordGrid(2273, 10472, 0),
                CoordGrid(2277, 10456, 0),
                CoordGrid(2283, 10483, 0),
                CoordGrid(2284, 10466, 0),
            )
    }
}

internal object Ds2UngaelVarBits : VarBitReferences() {
    val frem = find("ds2_frem")
}

internal object Ds2UngaelNpcs : NpcReferences() {
    val brundt = find("viking_brundt_child")
    val torfinn = find("torfinn_no_travel")
    val torfinn_rellekka = find("torfinn_travel_rellekka")
    val torfinn_rellekka_collect = find("torfinn_collect_rellekka")
    val torfinn_ungael = find("torfinn_travel_ungael")
    val torfinn_ungael_collect = find("torfinn_collect_ungael")
    val vorkath = find("vorkath_quest")
    val spider = find("laboratory_spider_aggressive")
    val torfinns_rellekka = listOf(torfinn, torfinn_rellekka, torfinn_rellekka_collect)
    val torfinns_ungael = listOf(torfinn_ungael, torfinn_ungael_collect)
    val torfinns_collect = listOf(torfinn_rellekka_collect, torfinn_ungael_collect)
}

internal object Ds2UngaelLocs : LocReferences() {
    val boat_rellekka = find("fremennik_boat_ungael_travel")
    val boat_ungael = find("ungael_boat")
    val lab_entrance = find("ungael_lab_entrance")
    val lab_exit = find("ungael_lab_exit")
    val lever_off = find("ungael_lab_lever_off")
    val door = find("ungael_lab_door")
    val chest_closed = find("ungael_lab_chest_closed")
    val chest_open = find("ungael_lab_chest_open_quest")
    val machines =
        listOf(
            find("ungael_lab_machine_notes"),
            find("ungael_lab_machine_notes_2"),
            find("ungael_lab_machine_notes_3"),
            find("ungael_lab_machine_notes_4"),
            find("ungael_lab_machine_notes_5"),
            find("ungael_lab_machine_notes_6"),
        )
}

internal object Ds2UngaelObjs : ObjReferences() {
    val piece_frem = find("dragonkin_key_frem")
    val ancient_key = find("ancient_cavern_key")
    val notes =
        listOf(
            find("ds2_ungael_notes_1"),
            find("ds2_ungael_notes_2"),
            find("ds2_ungael_notes_3"),
            find("ds2_ungael_notes_4"),
            find("ds2_ungael_notes_5"),
            find("ds2_ungael_notes_6"),
        )
}
