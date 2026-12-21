package org.rsmod.content.quests.fremennikisles

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.COMPLETE
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.FREMENNIK_ISLES
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Fremennik Isles, 300-325: the troll caves (Wiki "The Fremennik Isles" walkthrough, Quest
 * Helper TheFremennikIsles):
 * - The eastern trapdoor on the northern isle (`fris_troll_trapdoor_r2`) leads to Neitiznot's
 *   militia (the first time: "Entering the eastern cave", `fris_task` = 10, 310); the western and
 *   central ones only show Jatizso's fallen guard. The cave ramp climbs back out.
 * - Bork Sigmundson hands out tuna (8-10), Strength potions (2-4, 4-dose) and Prayer potions (2-4,
 *   3-dose), once each and only into free inventory space (Wiki).
 * - Ten trolls must die before the rope bridge south (bridge 6) lets you at the Ice Troll King;
 *   `fris_task` counts them down. Authored (not Wiki): the honour guards and Bork stand by (npcs
 *   don't fight npcs here), so at most [LIVE_TROLLS] trolls are up at once and each kill brings the
 *   next.
 * - The King's death sets `fris_king` (320) and leaves his corpse; "Decapitate" gives his head
 *   (325). Back in the cave without the head (before handing it in), you land at the corpse again.
 */
class FremennikIslesTrolls
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val locRepo: LocRepository,
    private val npcTypes: NpcTypeList,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
    private val kingFight: QuestBossFight,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(FremennikIsles::class.java, "the_fremennik_isles")
    }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Bork Sigmundson" to FrisTrollNpcs.bork,
            "Honour guard" to FrisTrollNpcs.guard,
            "Ice Troll King" to FrisTrollNpcs.king,
        )
    }

    /** What the quest spawned for each player (by uid). */
    private class Battle {
        // transient: spawned npcs; logout clears them and re-entering the cave respawns the battle.
        val trolls = mutableListOf<Npc>()
        val company = mutableListOf<Npc>()
        // transient: as trolls (the king respawns on re-entry until his head is taken).
        var king: Npc? = null
    }

    // transient: the live cave battle; logout clears it, progress is in the quest varp.
    private val battles = HashMap<Int, Battle>()

    override fun ScriptContext.startup() {
        // The Ice Troll King's fight: boss spec ice_troll_king.
        kingFight.start(this, "ice_troll_king")
        onOpLoc1(FrisTrollLocs.trapdoor_east) { enterCave() }
        onOpLoc1(FrisTrollLocs.trapdoor_west) { wrongCave(WEST_CAVE) }
        onOpLoc1(FrisTrollLocs.trapdoor_central) { wrongCave(null) }
        onOpLoc1(FrisTrollLocs.ramp) { leaveCave() }
        onPlayerLogin { if (player.coords.level == 1) ensureRamp() }
        onOpLoc1(FrisTrollLocs.bridge_n) { crossSouth() }
        onOpLoc1(FrisTrollLocs.bridge_s) { crossNorth() }
        onOpLoc1(FrisTrollLocs.corpse) { decapitate(it.loc) }
        with(QuestTalk) { default(npcTypes, FrisTrollNpcs.bork) { talkBork(it) } }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onPlayerLogout { battles.remove(player.uid.packed)?.let(::clear) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(FREMENNIK_ISLES)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(FREMENNIK_ISLES, value)
    }

    private fun ProtectedAccess.rewrite(text: String): String = rewrite(player, text)

    private fun rewrite(player: Player, text: String): String {
        val male = player.appearance.bodyType == constants.bodytype_a
        return text
            .replace("[Fremennik name]", player.fremennikName)
            .replace("[He/She]", if (male) "He" else "She")
            .replace("[Him/Her]", if (male) "Him" else "Her")
            .replace("[him/her]", if (male) "him" else "her")
            .replace("[sir/madam]", if (male) "sir" else "madam")
    }

    private fun ProtectedAccess.hooks(
        boxes: Map<String, suspend () -> Boolean> = emptyMap(),
        conditions: Map<String, () -> Boolean> = emptyMap(),
    ) = SimpleQuestHooks(conditions = conditions, boxes = boxes, rewrites = { rewrite(it) })

    private fun ProtectedAccess.carriesHead(): Boolean =
        invTotal(inv, FrisTrollObjs.head) + invTotal(bank, FrisTrollObjs.head) > 0

    /* The caves */

    private suspend fun ProtectedAccess.enterCave() {
        val now = state
        when {
            now < TROLLS -> {
                // Authored (not Wiki): no reason to go down before Mawnis's oath.
                mes("You have no reason to go down there.")
                return
            }
            now in KING_DEAD until HANDED && !carriesHead() -> {
                // Wiki: "returning to the lair will transport the player directly to the Troll
                // King's corpse".
                ensureRamp()
                telejump(landing(KING_CORPSE))
                placeCorpse(KING_CORPSE)
                return
            }
        }
        ensureRamp()
        telejump(landing(CAVE_LANDING))
        if (now >= COMPLETE || now >= KING_DEAD) return
        val battle = battles.getOrPut(player.uid.packed) { Battle() }
        if (battle.company.isEmpty()) spawnCompany(battle)
        if (now == TROLLS) {
            VarPlayerIntMapSetter.set(player, FrisTrollVarBits.task, TROLLS_TO_KILL)
            setState(BATTLE)
            runQuestSection(null, dialogue, "Entering the eastern cave", hooks(), speakers)
        }
        topUp(battle)
    }

    /** Outside the battle the west trapdoor keeps its old route ([WEST_CAVE], loc_transports). */
    private suspend fun ProtectedAccess.wrongCave(route: CoordGrid?) {
        if (state in TROLLS until COMPLETE) {
            runQuestSection(
                null,
                dialogue,
                "Attempting to enter the western or central caves",
                hooks(),
            )
            return
        }
        if (route != null) ensureRamp()
        if (route != null) telejump(route) else mes("Nothing interesting happens.")
    }

    /**
     * The exit ramp's column carries the map's LINK_BELOW bridge flag, so the ramp loads at level 0
     * while the cave floor around it is level 1, and a loc op resolves at the player's own level:
     * from the cave the ramp could never be used (FI playthrough, 12-08). A permanent level-1 copy
     * of the same loc (the map's shape and angle) makes the op resolve.
     */
    private fun ensureRamp() {
        if (locRepo.findExact(RAMP, FrisTrollLocs.ramp) != null) return
        // Map: fris_ramp_mid_02 2394,10298, shape 10 angle 0 (loaded at level 0).
        locRepo.add(RAMP, FrisTrollLocs.ramp, Int.MAX_VALUE, LocAngle.West, LocShape.CentrepieceStraight)
    }

    private fun ProtectedAccess.leaveCave() {
        battles.remove(player.uid.packed)?.let(::clear)
        telejump(landing(SURFACE_LANDING))
    }

    private fun ProtectedAccess.landing(pin: CoordGrid): CoordGrid =
        collision.nearestWalkable(pin, LANDING_RADIUS) ?: pin

    /* Bridge 6, to the King's lair */

    private suspend fun ProtectedAccess.crossSouth() {
        val now = state
        if (now in TROLLS..BATTLE) {
            val left = player.vars[FrisTrollVarBits.task]
            if (now == TROLLS || left > 0) {
                val count = if (now == TROLLS) TROLLS_TO_KILL else left
                val box =
                    if (count == 1) {
                        "You have one more troll to kill before you can kill the Troll King."
                    } else {
                        "You have $count more trolls to kill before you can kill the Troll King."
                    }
                mesbox(box)
                return
            }
        }
        telejump(landing(LAIR_LANDING))
        if (now == BATTLE) spawnKing()
        if (now in KING_DEAD until HANDED) placeCorpse(KING_CORPSE)
    }

    private fun ProtectedAccess.crossNorth() {
        telejump(landing(BRIDGE_NORTH_LANDING))
    }

    private suspend fun ProtectedAccess.spawnKing() {
        val battle = battles.getOrPut(player.uid.packed) { Battle() }
        val alive = battle.king?.let { it.isSlotAssigned } ?: false
        if (!alive) {
            val king = Npc(npcTypes[FrisTrollNpcs.king], landing(KING_SPAWN))
            npcRepo.add(king, SPAWN_TICKS)
            battle.king = king
            runQuestSection(null, dialogue, "Facing the Ice Troll King", hooks(), speakers)
            king.opPlayer2(player, aiInteractions)
        }
    }

    /* Kills */

    private fun killed(npc: Npc, player: Player) {
        val battle = battles[player.uid.packed] ?: return
        if (npc === battle.king) {
            battle.king = null
            VarPlayerIntMapSetter.set(player, FrisTrollVarBits.king, 1)
            if (player.questState(FREMENNIK_ISLES) == BATTLE) {
                player.setQuestState(FREMENNIK_ISLES, KING_DEAD)
            }
            placeCorpse(KING_CORPSE)
            return
        }
        if (!battle.trolls.remove(npc)) return
        val left = player.vars[FrisTrollVarBits.task]
        if (left > 0) {
            VarPlayerIntMapSetter.set(player, FrisTrollVarBits.task, left - 1)
            if (left - 1 == 0) player.mes("You have defeated enough trolls to attack the King.")
        }
        topUp(battle, player)
    }

    private fun ProtectedAccess.topUp(battle: Battle) = topUp(battle, player)

    /** Keeps min([LIVE_TROLLS], trolls still to kill) trolls up, each attacking [player]. */
    private fun topUp(battle: Battle, player: Player) {
        battle.trolls.removeAll { !it.isSlotAssigned }
        val left = player.vars[FrisTrollVarBits.task]
        val want = minOf(LIVE_TROLLS, left)
        while (battle.trolls.size < want) {
            val type = FrisTrollNpcs.trolls[(battle.trolls.size + left) % FrisTrollNpcs.trolls.size]
            val spot = TROLL_SPOTS[(left + battle.trolls.size) % TROLL_SPOTS.size]
            val troll = Npc(npcTypes[type], collision.nearestWalkable(spot, LANDING_RADIUS) ?: spot)
            npcRepo.add(troll, SPAWN_TICKS)
            battle.trolls += troll
            troll.opPlayer2(player, aiInteractions)
        }
    }

    private fun spawnCompany(battle: Battle) {
        for ((type, at) in COMPANY) {
            val spot = collision.nearestWalkable(at, LANDING_RADIUS) ?: at
            val npc = Npc(npcTypes[type()], spot)
            npcRepo.add(npc, SPAWN_TICKS)
            battle.company += npc
        }
    }

    private fun clear(battle: Battle) {
        val all = battle.trolls + battle.company + listOfNotNull(battle.king)
        for (npc in all) if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    /* The King's corpse */

    private fun placeCorpse(at: CoordGrid) {
        val here =
            locRepo.findExact(at, FrisTrollLocs.corpse)
                ?: locRepo.findExact(at, FrisTrollLocs.corpse_nohead)
        if (here != null) return
        locRepo.add(
            at,
            FrisTrollLocs.corpse,
            SPAWN_TICKS,
            LocAngle.West,
            LocShape.CentrepieceStraight,
        )
    }

    private fun ProtectedAccess.decapitate(corpse: BoundLocInfo) {
        if (state !in KING_DEAD until HANDED || carriesHead()) {
            mes("You have already taken the Troll King's head.") // Authored (not Wiki).
            return
        }
        if (inv.isFull()) {
            mes("You need a free inventory space to carry the head.") // Authored (not Wiki).
            return
        }
        invAdd(inv, FrisTrollObjs.head, 1)
        // Authored (not Wiki): the Wiki only says the head is removed by hand.
        mes("You remove the Ice Troll King's head.")
        if (state == KING_DEAD) setState(HEAD)
    }

    /* Bork */

    private suspend fun ProtectedAccess.talkBork(npc: Npc) {
        if (state !in BATTLE until COMPLETE) {
            runQuestSection(
                npc,
                dialogue,
                "Talking to Bork after claiming all supplies",
                hooks(),
                speakers,
            )
            return
        }
        val claimed = player.vars[FrisTrollVarps.fris_r1]
        if (Supply.entries.all { claimed and it.bit != 0 }) {
            runQuestSection(
                npc,
                dialogue,
                "Talking to Bork after claiming all supplies",
                hooks(),
                speakers,
            )
            return
        }
        val boxes = Supply.entries.associate { it.box to suspend { handOut(it) } }
        runQuestSection(npc, dialogue, "Talking to Bork", hooks(boxes = boxes), speakers)
    }

    /** True (box skipped) when that supply was already given. */
    private fun ProtectedAccess.handOut(supply: Supply): Boolean {
        val claimed = player.vars[FrisTrollVarps.fris_r1]
        if (claimed and supply.bit != 0) {
            mes("Bork has none of those left.") // Authored (not Wiki): once each.
            return true
        }
        val count = minOf(random.of(supply.min, supply.max), inv.freeSpace())
        if (count > 0) invAdd(inv, supply.obj(), count)
        VarPlayerIntMapSetter.set(player, FrisTrollVarps.fris_r1, claimed or supply.bit)
        return false
    }

    private enum class Supply(
        val box: String,
        val obj: () -> ObjType,
        val min: Int,
        val max: Int,
        val bit: Int,
    ) {
        Food("Bork Sigmundson hands you some Tuna.", { FrisTrollObjs.tuna }, 8, 10, 1 shl 27),
        Strength(
            "Bork Sigmundson hands you some Strength potions.",
            { FrisTrollObjs.strength },
            2,
            4,
            1 shl 28,
        ),
        Prayer(
            "Bork Sigmundson hands you some Prayer potions.",
            { FrisTrollObjs.prayer },
            2,
            4,
            1 shl 29,
        ),
    }

    companion object {
        /* Quest Helper stage values. */
        const val TROLLS = 300
        const val BATTLE = 310
        const val KING_DEAD = 320
        const val HEAD = 325
        const val HANDED = 330

        const val TROLLS_TO_KILL = 10
        const val LIVE_TROLLS = 4
        /** Spawns last an hour; leaving the cave or logging out removes them sooner. */
        const val SPAWN_TICKS = 6000
        const val LANDING_RADIUS = 4

        /** Map: the cave's exit ramp (`fris_ramp_mid_02`) at 2394,10298 on level 1. */
        val CAVE_LANDING = CoordGrid(2394, 10295, 1)
        val RAMP = CoordGrid(2394, 10298, 1)
        /** Next to the eastern trapdoor (Quest Helper 2402,3890). */
        val SURFACE_LANDING = CoordGrid(2403, 3887, 0)
        /** loc_transports.tsv: the west trapdoor (21585) -> 2420,10279 level 1. */
        val WEST_CAVE = CoordGrid(2420, 10279, 1)
        /** Map: bridge 6 runs 2385,10263 (north end) to 2385,10260 (south end). */
        val LAIR_LANDING = CoordGrid(2385, 10258, 1)
        val BRIDGE_NORTH_LANDING = CoordGrid(2385, 10265, 1)
        /** Quest Helper: the King at 2386,10249. */
        val KING_SPAWN = CoordGrid(2386, 10249, 1)
        val KING_CORPSE = CoordGrid(2386, 10250, 1)
        /** Authored: spread across Quest Helper's troll cave zone (2373-2412, 10263-10300). */
        val TROLL_SPOTS =
            listOf(
                CoordGrid(2385, 10275, 1),
                CoordGrid(2392, 10280, 1),
                CoordGrid(2400, 10274, 1),
                CoordGrid(2380, 10284, 1),
                CoordGrid(2396, 10287, 1),
            )
        /** Authored: Bork and two honour guards near the ramp. */
        private val COMPANY: List<Pair<() -> NpcType, CoordGrid>> =
            listOf(
                { FrisTrollNpcs.bork } to CoordGrid(2392, 10293, 1),
                { FrisTrollNpcs.guard } to CoordGrid(2390, 10291, 1),
                { FrisTrollNpcs.guard } to CoordGrid(2396, 10291, 1),
            )
    }
}

internal object FrisTrollLocs : LocReferences() {
    val trapdoor_east = find("fris_troll_trapdoor_r2")
    val trapdoor_west = find("fris_troll_trapdoor_final")
    val trapdoor_central = find("fris_troll_trapdoor_nurse")
    val ramp = find("fris_ramp_mid_02")
    val bridge_n = find("frisb_bridge_6_n")
    val bridge_s = find("frisb_bridge_6_s")
    val corpse = find("fris_troll_king_dead_head")
    val corpse_nohead = find("fris_troll_king_dead_nohead")
}

internal object FrisTrollNpcs : NpcReferences() {
    val bork = find("frisb_n_phy")
    val guard = find("frisb_n_brg_grd_troll_cave")
    val king = find("fris_troll_king_true")
    val trolls = listOf(find("fris_trollm"), find("fris_trollf"), find("fris_troll_bodyguard"))
}

internal object FrisTrollObjs : ObjReferences() {
    val head = find("frisr_trollkinghead")
    val tuna = find("tuna")
    val strength = find("strength4")
    val prayer = find("3doseprayerrestore")
}

internal object FrisTrollVarBits : VarBitReferences() {
    /** Trolls still to kill before bridge 6 (Quest Helper: 0 = done). */
    val task = find("fris_task")
    /** The Ice Troll King is dead. */
    val king = find("fris_king")
}

internal object FrisTrollVarps : VarpReferences() {
    /** The quest's varp; Bork's three supplies use its free bits 27-29 (no cache varbit). */
    val fris_r1 = find("fris_r1")
}
