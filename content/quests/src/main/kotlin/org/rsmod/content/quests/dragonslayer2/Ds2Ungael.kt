package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.config.constants
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.events.BossEntryOverrides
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
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossTravel
import org.rsmod.content.bosses.vorkath.VorkathQuestWakeEvent
import org.rsmod.content.bosses.vorkath.VorkathScript
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.FORGE
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEYS
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.events.EventBus
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II: the Fremennik key piece under Ungael, `ds2_frem` (Quest Helper
 * gettingTheFremennikKey): 10 Brundt told, 30 Vorkath defeated, 35 the piece taken (40, the
 * mithril door, is Ds2Forge's).
 * - Brundt (Rellekka) is asked about "the dragonkin fortress" (10); Torfinn on the docks takes
 *   you to Ungael (Wiki "Torfinn"; the Wiki's 100,000 coin fee is dropped, Ryan's no-entry-cost rule).
 * - The quest version of Vorkath is in the crater, over the ice chunks (the boss's way in): he "will wake
 *   up and start attacking immediately after entering his arena" (Wiki). One fight in the crater at a time:
 *   a player in the quest gets in only while nobody else is inside (the boss's own Vorkath, asleep with
 *   nobody there, goes for the quest fight and is back on the next entry), and nobody else gets in while a
 *   player in the quest is inside; who is inside is read each time, never kept. His fight is the boss
 *   module's (content/bosses vorkath/Vorkath.kt, specs/vorkath_quest.toml); out of the crater by any way he
 *   goes, and the way back in brings him awake at full health.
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
    private val players: PlayerList,
    private val eventBus: EventBus,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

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
            for (torfinn in Ds2UngaelNpcs.torfinns) {
                // Past the piece too: a lost piece or key is fetched again (Wiki: "you will need to return").
                register(npcTypes, torfinn, DRAGON_SLAYER_II, wants = { ds2 in KEYS until FORGE && frem >= TALKED }) { talkTorfinn(it) }
            }
            register(npcTypes, Ds2UngaelNpcs.torfinn_ungael, DRAGON_SLAYER_II, wants = { ds2 >= KEYS }) { backToRellekka(it) }
        }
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
        BossEntryOverrides[VORKATH_ARENA] = { enterCrater() }
        BossTravel.setRefusal(VORKATH_ARENA) { player, to -> torfinnRefusal(player, to) }
        // The boss himself: a quest visit crosses his crater, but only a player who completed the quest wakes him.
        VorkathScript.pokeRefusal = { player -> if (bossClosed(player)) POKE_REFUSED else null }
    }

    /* The gate: Wiki Vorkath/Strategies, "Completion of Dragon Slayer II for access to Ungael". */

    /**
     * The boss is for players who completed the quest, once the release is open (Vorkath.wiki:100, "After completing
     * Dragon Slayer II, players may fight Vorkath again"; Vorkath_Strategies.wiki:2). The gate's own rule: [gated] lets
     * the quest's visit through on top of it, the boss's poke never does.
     */
    private fun bossClosed(p: Player): Boolean =
        DragonSlayerII.Ds2Release.open && p.questState(DRAGON_SLAYER_II) < DragonSlayerII.COMPLETE

    /**
     * Once the release is open, Ungael is for players who completed the quest, and for the quest's own visit: from
     * Brundt's word (ds2_frem 10, at the keys) through the forge (130), so a lost ancient key or key piece is fetched
     * again ("If you forget one of these items, you will need to return; fortunately, you do not need to fight Vorkath
     * again", Dragon_Slayer_II.wiki:340), and at 135 only while the dragon key is destroyed, for its piece
     * ([ds2PiecesOpen]). Once Vorkath is beaten the crater is the boss's own, asleep: the way north to the laboratory,
     * no second fight. Before the release opens, everyone goes as before.
     */
    private fun gated(p: Player): Boolean {
        if (!bossClosed(p)) return false
        val ds2 = p.questState(DRAGON_SLAYER_II)
        val visit = ds2 in KEYS..FORGE || p.ds2PiecesOpen()
        return !(visit && p.vars[Ds2UngaelVarBits.frem] >= TALKED)
    }

    /**
     * Torfinn's trip to Ungael, for a gated player: his Wiki lines from before the quest (Transcript:Torfinn, "Before The
     * Fremennik Trials" / "After The Fremennik Trials but before Dragon Slayer II"). The way back is never refused.
     */
    private fun torfinnRefusal(p: Player, to: CoordGrid): String? {
        if (to != ARRIVAL || !gated(p)) return null
        return if (p.isQuestComplete(FREMENNIK_TRIALS)) "Good day to you, ${p.fremennikName}." else "Watch yourself, outerlander."
    }

    /* The crater */

    /** Between Brundt's word and the quest's Vorkath beaten, at the keys: the crater's fight is the quest's. */
    private fun fightsForQuest(p: Player): Boolean =
        p.questState(DRAGON_SLAYER_II) in KEYS until FORGE && p.vars[Ds2UngaelVarBits.frem] in TALKED until DEFEATED

    /**
     * The ice chunks (the boss's entry, claimed first). Who is inside is read now: one player's way in moves them at once,
     * so of two in the same tick the second finds the first inside. Refused, the player gets one line and nothing changes.
     */
    private fun ProtectedAccess.enterCrater(): Boolean {
        val inside = players.filter { it !== player && BossArenas.inside(VORKATH_ARENA, it.coords) }
        if (gated(player)) {
            mes(CRATER_GATED)
            return true
        }
        if (!fightsForQuest(player)) {
            if (inside.none(::fightsForQuest)) return false
            mes(CRATER_TAKEN)
            return true
        }
        if (inside.isNotEmpty()) {
            mes(CRATER_TAKEN)
            return true
        }
        BossArenas.clear(VORKATH_ARENA)
        spawns.despawn(player, VORKATH_KEY)
        telejump(CRATER_LAND)
        eventBus.publish(VorkathQuestWakeEvent(spawnVorkath(player), player))
        return true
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
            )
        runQuestSection(npc, dialogue, if (first) "Talking to Torfinn" else "Talking to Torfinn again", hooks, speakers)
        if (go) travelToUngael()
    }

    private fun ProtectedAccess.travelToUngael() {
        telejump(ARRIVAL)
    }

    private fun spawnVorkath(player: Player): Npc =
        spawns.spawn(
            player,
            VORKATH_KEY,
            Ds2UngaelNpcs.vorkath,
            VORKATH_AT,
            VORKATH_LIFETIME,
            attack = false,
            onKilled = { hero -> vorkathKilled(hero) },
        )

    private fun vorkathKilled(hero: Player) {
        if (hero.questState(DRAGON_SLAYER_II) !in KEYS until FORGE) return
        if (hero.vars[Ds2UngaelVarBits.frem] in TALKED until DEFEATED) {
            VarPlayerIntMapSetter.set(hero, Ds2UngaelVarBits.frem, DEFEATED)
        }
    }

    private suspend fun ProtectedAccess.backToRellekka(npc: Npc) {
        mes("Torfinn takes you back to Rellekka.") // Authored (not Wiki): the Wiki has no transcript of the return trip.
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
        // Each one while the quest still needs it and the player owns none (held, worn or banked): the piece while the
        // pieces are open (to 135 with no dragon key, ds2PiecesOpen), the ancient key until it opens the mithril door.
        val wantPiece = player.ds2PiecesOpen() && !player.ds2Owns(Ds2UngaelObjs.piece_frem)
        val wantKey = frem < OPENED_DOOR && !player.ds2Owns(Ds2UngaelObjs.ancient_key)
        if (!wantPiece && !wantKey) {
            mes("The chest is empty.") // Authored (not Wiki).
            return
        }
        // Never to the ground, as the other three pieces: a dropped item would not be owned, and with no room nothing is
        // taken or counted (before, a full pack dropped the key and still counted the piece).
        val need = (if (wantPiece) 1 else 0) + (if (wantKey) 1 else 0)
        if (inv.freeSpace() < need) {
            mes(CHEST_NO_ROOM)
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
        const val DEFEATED = 30
        const val PIECE = 35
        const val OPENED_DOOR = 40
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
        /** The boss's spec (specs/vorkath.toml arena.spawn): his south-west tile, the Wiki's pin. */
        val VORKATH_AT: CoordGrid = CoordGrid(2269, 4062, 0)
        /** The boss's spec: over the ice chunks (arena.entry land). */
        val CRATER_LAND: CoordGrid = CoordGrid(2272, 4054, 0)
        /** The boss arena whose entry the quest claims (specs/vorkath.toml). */
        const val VORKATH_ARENA = "vorkath"
        /** Authored (not Wiki: the crater is an instance there): another player is fighting inside. */
        const val CRATER_TAKEN = "Someone is already fighting in the crater. Wait until they leave."
        /** Authored (not Wiki: there nobody reaches Ungael before the quest): the ice chunks, gated. */
        const val CRATER_GATED = "You need to have completed Dragon Slayer II to climb over the ice chunks."
        /** Authored (not Wiki): the boss's poke for a player who hasn't completed the quest (release open). */
        const val POKE_REFUSED = "Vorkath is in a deep sleep. You need to have completed Dragon Slayer II to wake him."
        /** Authored (not Wiki): the chest with too little room for what it still holds for the player. */
        const val CHEST_NO_ROOM = "You don't have enough inventory space to take what is in the chest."
        /** Wiki Torfinn's Ungael pins (2278,4034); the exact tile is authored. */
        val ARRIVAL: CoordGrid = CoordGrid(2278, 4034, 0)
        /** Wiki Torfinn's Rellekka pin (2641,3697); the exact tile is authored. */
        val RELLEKKA: CoordGrid = CoordGrid(2641, 3696, 0)
        /** Authored, unsourced: inside the lab by its entrance (Wiki: the lever is at 2260,10464). */
        val LAB_IN: CoordGrid = CoordGrid(2257, 10465, 0)
        /** Authored, unsourced: outside the cave entrance (Quest Helper: ungael_lab_entrance 2249,4078). */
        val LAB_OUT: CoordGrid = CoordGrid(2247, 4077, 0)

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
    val torfinn_ungael = find("torfinn_travel_ungael")
    val vorkath = find("vorkath_quest")
    val spider = find("laboratory_spider_aggressive")
    val torfinns = listOf(torfinn, torfinn_rellekka)
}

internal object Ds2UngaelLocs : LocReferences() {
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
