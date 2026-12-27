package org.rsmod.content.quests.perilousmoon

// HOOK-owned locs: pmoon_camp_supplies_3, pmoon_range

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Perilous Moons' camps (10 -> 12; Wiki Transcript "Taking building supplies", Quest Helper's camp steps): the
 * building-supplies crate by Jessamine gives as many building supplies as camps are left, with a hammer and a saw, and
 * a camp counts the moment its supplies are used, whatever the player does next. The third camp is 12.
 *
 * Simplified (PERILOUS_MOONS_WIP.md, the owner's list): our cache has no camp spot per player (no multiloc on a
 * pmoon var for the camp spot, the stove or the crate), and its map has the three camps standing for everyone. So
 * the camps stay as they are; using building supplies on a camp's cooking stove is our stand-in for the game's Build
 * on its camp spot (the Transcript has no line for it, so it has none here). The crate is placed at Quest Helper's
 * tile, for everyone; only a player at 10-11 is given supplies from it.
 *
 * Lossproof: the supplies held (inventory and bank) never exceed the camps still open, so lost, dropped or died with
 * they can be taken again, and none are left once the third camp is done.
 */
@Singleton
class PmBuild @Inject constructor(private val locTypes: LocTypeList, private val locRepo: LocRepository) {
    fun ScriptContext.bindBuild() {
        onPlayerLogin { placeCrate() }
        onLocOpLabel(locTypes, PmBuildLocs.building_supplies, "Take-from") { takeSupplies() }
        onOpLocU(PmBuildLocs.stove, PmBuildObjs.supplies) { build(it.loc.coords) }
    }

    private fun placeCrate() {
        if (locRepo.findExact(BUILDING_SUPPLIES_TILE, PmBuildLocs.building_supplies) != null) return
        locRepo.add(BUILDING_SUPPLIES_TILE, PmBuildLocs.building_supplies, Int.MAX_VALUE, LocAngle.North, LocShape.CentrepieceStraight)
    }

    /** The Transcript's "Taking building supplies": room first, then the supplies left, the hammer and the saw. */
    private suspend fun ProtectedAccess.takeSupplies() {
        val open = if (player.questState(PERILOUS_MOONS) in TASK) openCamps(player) else 0
        val supplies = maxOf(0, open - held())
        val hammer = open > 0 && !carries(PmBuildObjs.hammer)
        val saw = open > 0 && !carries(PmBuildObjs.saw)
        val needed = supplies + (if (hammer) 1 else 0) + (if (saw) 1 else 0)
        // Simplified: below 10 and from 12 on the crates give nothing, with the Transcript's line for that.
        if (needed == 0) return mesbox("You already have everything you need from these crates.")
        if (inv.freeSpace() < needed) {
            return mesbox(NO_ROOM.replace(COUNT, WORDS[needed]).replace(PLURAL, if (needed == 1) "" else "s"))
        }
        if (supplies > 0) invAdd(inv, PmBuildObjs.supplies, supplies)
        if (hammer) invAdd(inv, PmBuildObjs.hammer, 1)
        if (saw) invAdd(inv, PmBuildObjs.saw, 1)
        mesbox("You take some supplies from the crates.")
    }

    /** Building supplies on a camp's stove (the stand-in for Build): counted at once; the third camp is 12. */
    private suspend fun ProtectedAccess.build(at: CoordGrid) {
        val camp = campAt(at)
        if (player.questState(PERILOUS_MOONS) !in TASK || player.vars[camp] != 0) return mes(NOTHING)
        if (!carries(PmBuildObjs.hammer) || !carries(PmBuildObjs.saw)) {
            return mes("You need a hammer and a saw to build a camp.") // Authored (not Wiki).
        }
        invDel(inv, PmBuildObjs.supplies, 1)
        VarPlayerIntMapSetter.set(player, camp, 1)
        if (openCamps(player) == 0) player.setQuestState(PERILOUS_MOONS, PerilousMoons.CAMPS_BUILT)
    }

    private fun ProtectedAccess.held(): Int = invTotal(inv, PmBuildObjs.supplies) + invTotal(bank, PmBuildObjs.supplies)

    companion object {
        /** The camps' task: Jessamine's line (10) until the third camp. */
        private val TASK = PerilousMoons.CAMPS..PerilousMoons.CAMPS + 1

        /** Quest Helper's takeBuildingSupplies tile, by Jessamine in the antechamber. */
        val BUILDING_SUPPLIES_TILE = CoordGrid(1436, 9637, 1)

        private const val NOTHING = "Nothing interesting happens."

        private val WORDS = listOf("no", "one", "two", "three", "four", "five")

        /** The Transcript's box, with its two placeholders filled in per take. */
        private const val NO_ROOM =
            "You don't have enough room to take everything you need from the crates. You need " +
                "[one/two/three/four/five] free space[s]."
        private const val COUNT = "[one/two/three/four/five]"
        private const val PLURAL = "[s]"

        /** The camps: the Ancient Prison (pmoon_camp_1), the Earthbound (2) and the Streambound Cavern (3). */
        private val CAMPS: List<() -> VarBitType> =
            listOf({ PmVarBits.camp_prison }, { PmVarBits.camp_earth }, { PmVarBits.camp_stream })

        fun openCamps(player: Player): Int = CAMPS.count { player.vars[it()] == 0 }

        /** The camp of the stove at [at] (the cache map's stoves: 1349,9580, 1374,9710, 1510,9693). */
        fun campAt(at: CoordGrid): VarBitType =
            when {
                at.x < PRISON_EAST -> PmVarBits.camp_prison
                at.x < STREAMBOUND_WEST -> PmVarBits.camp_earth
                else -> PmVarBits.camp_stream
            }

        private const val PRISON_EAST = 1360
        private const val STREAMBOUND_WEST = 1440
    }
}

internal object PmBuildLocs : LocReferences() {
    val building_supplies = find("pmoon_camp_supplies_3")
    val stove = find("pmoon_range")
}

internal object PmBuildObjs : ObjReferences() {
    val supplies = find("pmoon_camp_supplies")
    val hammer = find("hammer")
    val saw = find("poh_saw")
}
