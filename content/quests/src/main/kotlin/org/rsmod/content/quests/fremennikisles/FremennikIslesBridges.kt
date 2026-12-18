package org.rsmod.content.quests.fremennikisles

import jakarta.inject.Inject
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.constructionLvl
import org.rsmod.api.player.stat.woodcuttingLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.tools.hasToolOf
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.COMPLETE
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.FREMENNIK_ISLES
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Neitiznot's rope bridges and the woodcutting stump (The Fremennik Isles, states 140-150):
 * - The rope bridges north of the village: 1 and 2 always cross; 3 and 4 are broken until repaired
 *   (from state 140: Construction 20, a knife, four split logs and four ropes each;
 *   `fris_m_b3`/`fris_m_b4`); both repaired -> 150. Bridge 5 (to the runite isle) stays shut until
 *   the quest is done.
 * - The woodcutting stump splits arctic pine logs (Wiki: Woodcutting 56, 5 xp a log, 3 ticks, an
 *   axe), by its Cut-wood op or a log used on it.
 *
 * A crossing lands past the bridge's other end (its paired `_s`/`_n` loc, found nearby), so the
 * map's own placement decides where each bridge goes.
 */
class FremennikIslesBridges
@Inject
constructor(
    private val locRepo: LocRepository,
    private val collision: CollisionFlagMap,
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val pairs: Map<Int, LocType> by lazy {
        buildMap {
            for ((a, b) in FrisBridgeLocs.pairs) {
                put(a.id, b)
                put(b.id, a)
            }
        }
    }

    override fun ScriptContext.startup() {
        for ((a, b) in FrisBridgeLocs.open) {
            onOpLoc1(a) { cross(it.loc) }
            onOpLoc1(b) { cross(it.loc) }
        }
        for ((bit, ends) in FrisBridgeLocs.repairable) {
            for (end in ends) {
                onOpLoc1(end) { crossRepairable(it.loc, bit) }
                onOpLoc2(end) { repair(bit) }
            }
        }
        for (end in FrisBridgeLocs.runite) onOpLoc1(end) { crossRunite(it.loc) }
        onOpLoc1(FrisBridgeLocs.stump) { split() }
        onOpLocU(FrisBridgeLocs.stump, FrisBridgeObjs.rope) { makeShield() }
        onOpLocU(FrisBridgeLocs.stump, FrisBridgeObjs.nails) { makeShield() }
        onOpLocU(FrisBridgeLocs.stump, FrisBridgeObjs.arctic_log) { logsOnStump() }
    }

    /* Crossing */

    private suspend fun ProtectedAccess.cross(loc: BoundLocInfo) {
        val far = farSide(loc)
        if (far == null) {
            mes("The bridge doesn't seem to lead anywhere.") // Authored (not Wiki): a map gap.
            return
        }
        telejump(far, collision)
    }

    private suspend fun ProtectedAccess.crossRepairable(loc: BoundLocInfo, bit: VarBitType) {
        if (player.vars[bit] == 0) {
            // "Trying to repair or cross the bridges early".
            mesbox("The bridge is broken. I should speak to Thakkrad about repairing these.")
            return
        }
        cross(loc)
    }

    private suspend fun ProtectedAccess.crossRunite(loc: BoundLocInfo) {
        if (player.questState(FREMENNIK_ISLES) < COMPLETE) {
            mesbox(RUNITE_SHUT)
            return
        }
        cross(loc)
    }

    /** The zones within [PAIR_ZONE_RADIUS] of [centre] (LocRepository searches one zone). */
    private fun nearbyZones(centre: ZoneKey): Sequence<ZoneKey> = sequence {
        for (x in -PAIR_ZONE_RADIUS..PAIR_ZONE_RADIUS) {
            for (z in -PAIR_ZONE_RADIUS..PAIR_ZONE_RADIUS) yield(centre.translate(x, z))
        }
    }

    /**
     * The landing past the paired end: two tiles beyond it, along the line from this end, on the
     * nearest walkable tile.
     */
    private fun farSide(loc: BoundLocInfo): CoordGrid? {
        val partner = pairs[loc.id] ?: return null
        val here = loc.coords
        val other =
            nearbyZones(ZoneKey.from(here))
                .flatMap { locRepo.findAll(it) }
                .filter { it.id == partner.id && it.coords.level == here.level }
                .minByOrNull { it.coords.chebyshevDistance(here) } ?: return null
        val dx = Integer.signum(other.coords.x - here.x)
        val dz = Integer.signum(other.coords.z - here.z)
        val pin = other.coords.translate(dx * LANDING_OFFSET, dz * LANDING_OFFSET)
        return collision.nearestWalkable(pin, LANDING_RADIUS)
    }

    /* Repairs */

    private suspend fun ProtectedAccess.repair(bit: VarBitType) {
        val state = player.questState(FREMENNIK_ISLES)
        if (player.vars[bit] != 0) {
            mesbox("I have already repaired this bridge; I can cross it.")
            return
        }
        if (state < REPAIRING) {
            mesbox("The bridge is broken. I should speak to Thakkrad about repairing these.")
            return
        }
        // "Trying to fix a bridge without the requirements", in the transcript's order.
        when {
            player.constructionLvl < CONSTRUCTION_LEVEL -> {
                mesbox("You need a Construction level of 20 to repair the bridge.")
                return
            }
            invTotal(inv, FrisBridgeObjs.knife) == 0 -> {
                mesbox("You will need a knife to repair the bridge.")
                return
            }
            invTotal(inv, FrisBridgeObjs.split_log) < PER_BRIDGE -> {
                mesbox("You need four split logs to repair the bridge.")
                return
            }
            invTotal(inv, FrisBridgeObjs.rope) < PER_BRIDGE -> {
                mesbox("You need four lengths of rope to repair the bridge.")
                return
            }
        }
        anim(seqs.human_reachforladder) // Authored: no Wiki animation for the repair.
        delay(REPAIR_TICKS)
        if (invDel(inv, FrisBridgeObjs.split_log, PER_BRIDGE).failure) return
        if (invDel(inv, FrisBridgeObjs.rope, PER_BRIDGE).failure) {
            invAdd(inv, FrisBridgeObjs.split_log, PER_BRIDGE)
            return
        }
        VarPlayerIntMapSetter.set(player, bit, 1)
        mes("You repair the bridge.") // Authored (not Wiki).
        val both = FrisBridgeLocs.repairable.all { (b, _) -> player.vars[b] != 0 }
        if (both && player.questState(FREMENNIK_ISLES) == REPAIRING) {
            player.setQuestState(FREMENNIK_ISLES, BRIDGES_REPAIRED)
        }
    }

    /* The woodcutting stump */

    /**
     * Logs on the stump: the Neitiznot shield once Mawnis has asked for it (290+) and the materials
     * are carried, otherwise splitting; both possible -> a choice.
     */
    private suspend fun ProtectedAccess.logsOnStump() {
        if (!hasShieldMaterials()) {
            split()
            return
        }
        var pick = 0
        // Authored (not Wiki): logs on the stump when both the shield and splitting are open.
        startDialogue { pick = choice2("Make a Neitiznot shield.", 1, "Split the logs.", 2) }
        when (pick) {
            1 -> makeShield()
            2 -> split()
        }
    }

    private fun ProtectedAccess.hasShieldMaterials(): Boolean =
        player.questState(FREMENNIK_ISLES) >= SHIELD_STAGE &&
            invTotal(inv, FrisBridgeObjs.arctic_log) >= SHIELD_LOGS &&
            invTotal(inv, FrisBridgeObjs.rope) > 0 &&
            invTotal(inv, FrisBridgeObjs.nails) > 0

    /**
     * Wiki "Neitiznot shield": two arctic pine logs, rope, a bronze nail and a hammer at the
     * woodcutting stump; 56 Woodcutting (boostable), 34 Crafting xp, 3 ticks.
     */
    private suspend fun ProtectedAccess.makeShield() {
        if (player.questState(FREMENNIK_ISLES) < SHIELD_STAGE) {
            mes("Nothing interesting happens.")
            return
        }
        if (player.woodcuttingLvl < SPLIT_LEVEL) {
            mes("You need a Woodcutting level of 56 to make a Neitiznot shield.") // Authored.
            return
        }
        if (!player.hasTool(FrisBridgeObjs.hammer)) {
            mes("You need a hammer to make a Neitiznot shield.") // Authored (not Wiki).
            return
        }
        if (!hasShieldMaterials()) {
            // Authored (not Wiki): Thakkrad's list.
            mes("You need two arctic pine logs, a rope and some bronze nails to make a shield.")
            return
        }
        anim(FrisBridgeSeqs.hammer)
        delay(SHIELD_TICKS)
        if (!hasShieldMaterials()) return
        invDel(inv, FrisBridgeObjs.arctic_log, SHIELD_LOGS)
        invDel(inv, FrisBridgeObjs.rope, 1)
        invDel(inv, FrisBridgeObjs.nails, 1)
        invAdd(inv, FrisBridgeObjs.shield, 1)
        statAdvance(stats.crafting, SHIELD_XP * xpMods.get(player, stats.crafting))
        // Fremennik Hard: "Craft a Neitiznot shield on Neitiznot." (the stump is on Neitiznot).
        diaries.complete(player, DiaryTask.FremennikNeitiznotShield)
        mesbox("You make a Neitiznot shield.")
    }

    private suspend fun ProtectedAccess.split() {
        if (invTotal(inv, FrisBridgeObjs.arctic_log) == 0) {
            mes("You need some arctic pine logs to split.") // Authored (not Wiki).
            return
        }
        if (player.woodcuttingLvl < SPLIT_LEVEL) {
            mes("You need a Woodcutting level of 56 to split arctic pine logs.") // Authored.
            return
        }
        if (!player.hasToolOf(objTypes, content.woodcutting_axe)) {
            mes("You need an axe to split the logs.") // Authored (not Wiki).
            return
        }
        while (invTotal(inv, FrisBridgeObjs.arctic_log) > 0) {
            anim(seqs.human_woodcutting_bronze_axe)
            // weakDelay: a walk click stops splitting (rsmod-backlog#887); the log goes after the wait.
            weakDelay(SPLIT_TICKS)
            if (invDel(inv, FrisBridgeObjs.arctic_log, 1).failure) return
            invAdd(inv, FrisBridgeObjs.split_log, 1)
            statAdvance(stats.woodcutting, SPLIT_XP * xpMods.get(player, stats.woodcutting))
            mes("You split the log in two.") // Authored (not Wiki).
        }
    }

    companion object {
        /* Quest Helper stage values. */
        const val REPAIRING = 140
        /** Mawnis has asked for the Neitiznot shield (FremennikIslesTax.SHIELD). */
        const val SHIELD_STAGE = 290
        const val SHIELD_LOGS = 2
        const val SHIELD_TICKS = 3
        const val SHIELD_XP = 34.0
        const val BRIDGES_REPAIRED = 150

        /** Wiki: "Each bridge only needs one repair, and level 20 Construction." */
        const val CONSTRUCTION_LEVEL = 20
        /** Thakkrad: "four pieces of rope, four split logs and a knife" per bridge. */
        const val PER_BRIDGE = 4
        const val REPAIR_TICKS = 3

        /** Wiki "Split log": Woodcutting 56, 5 xp, 3 ticks. */
        const val SPLIT_LEVEL = 56
        const val SPLIT_XP = 5.0
        const val SPLIT_TICKS = 3

        const val PAIR_ZONE_RADIUS = 2
        private const val RUNITE_SHUT =
            "Thakkrad will repair this bridge after you have completed all of Burgher Mawnis Burowgar's tasks."
        const val LANDING_OFFSET = 2
        const val LANDING_RADIUS = 3
    }
}

internal object FrisBridgeLocs : LocReferences() {
    /** The bridges that always cross (the first set, north of the west gate). */
    val open =
        listOf(
            find("frisb_bridge_1_s") to find("frisb_bridge_1_n"),
            find("frisb_bridge_2_s") to find("frisb_bridge_2_n"),
        )
    private val b3 = listOf(find("frisb_bridge_3_s"), find("frisb_bridge_3_n"))
    private val b4 = listOf(find("frisb_bridge_4_s"), find("frisb_bridge_4_n"))
    val repairable: List<Pair<VarBitType, List<LocType>>> =
        listOf(FrisBridgeVarBits.b3 to b3, FrisBridgeVarBits.b4 to b4)
    val runite = listOf(find("frisb_bridge_5_s"), find("frisb_bridge_5_n"))
    val pairs: List<Pair<LocType, LocType>> =
        open + listOf(b3[0] to b3[1], b4[0] to b4[1], runite[0] to runite[1])
    val stump = find("iznot_shield_stump")
}

internal object FrisBridgeObjs : ObjReferences() {
    val knife = find("knife")
    val rope = find("rope")
    val arctic_log = find("arctic_pine_log")
    val split_log = find("arctic_pine_split")
    val nails = find("nails_bronze")
    val hammer = find("hammer")
    val shield = find("fremmenik_round_shield")
}

internal object FrisBridgeVarBits : VarBitReferences() {
    val b3 = find("fris_m_b3")
    val b4 = find("fris_m_b4")
}

internal object FrisBridgeSeqs : SeqReferences() {
    val hammer = find("human_smithing")
}
