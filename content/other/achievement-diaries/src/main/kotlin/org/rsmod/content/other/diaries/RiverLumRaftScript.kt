package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.categories
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.rangedLvl
import org.rsmod.api.player.stat.strengthLvl
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.script.onApLoc1
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.inv.isType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Broken Raft in the River Lum (OSRS Wiki "Broken Raft", loc 17068 `xbows_raft_br` at
 * 3252,3179): a shortcut between Lumbridge and Al Kharid. With a crossbow and a mith grapple
 * equipped it needs 8 Agility, 19 Strength and 37 Ranged; barehanded, 48 Agility. No xp. "Crossing
 * it without the grapple doesn't complete the task": Lumbridge & Draynor Medium "Grapple across the
 * River Lum."
 *
 * Simplified: the grapple and the jump off the raft are one crossing; the raft's other quarters
 * (Jump-to) cross the same way. Landings are the bank tiles just past the ends of the raft's
 * walk-blocking invisible walkway (`xbows_inv_floor`, x 3247-3258), where the cache puts the
 * agility shortcut icons (3246,3179 and 3259,3179). Messages authored (not Wiki).
 */
class RiverLumRaftScript
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        // Fired from the bank across the water, as at Karamja's strong tree (the raft can't be
        // walked to).
        onApLoc1(RaftLocs.grapple_corner) { if (isWithinApRange(it.loc, GRAPPLE_RANGE)) cross() }
        onLocOpLabel(locTypes, RaftLocs.grapple_corner, "Grapple") { cross() }
        for (corner in RaftLocs.jump_corners) onLocOpLabel(locTypes, corner, "Jump-to") { cross() }
    }

    private suspend fun ProtectedAccess.cross() {
        val weapon = player.worn[Wearpos.RightHand.slot]?.let { objTypes[it] }
        val grapple = player.worn[Wearpos.Quiver.slot].isType(RaftObjs.mith_grapple)
        val equipped = weapon != null && weapon.isCategoryType(categories.crossbow) && grapple
        if (equipped) {
            if (player.agilityLvl < AGILITY || player.strengthLvl < STRENGTH || player.rangedLvl < RANGED) {
                mes("You need $AGILITY Agility, $STRENGTH Strength and $RANGED Ranged to use this shortcut.")
                return
            }
        } else if (player.agilityLvl < BAREHANDED) {
            mes("You need a crossbow and a mith grapple equipped, or $BAREHANDED Agility, to cross here.")
            return
        }
        val to = if (player.coords.x <= RAFT_X) EAST_BANK else WEST_BANK
        if (equipped) anim(RaftSeqs.fire_grapple)
        delay(2)
        telejump(to)
        if (equipped) diaries.complete(player, DiaryTask.LumbGrappleLum)
    }

    companion object {
        const val AGILITY = 8
        const val STRENGTH = 19
        const val RANGED = 37
        const val BAREHANDED = 48
        const val GRAPPLE_RANGE = 8
        const val RAFT_X = 3252
        val WEST_BANK = CoordGrid(3246, 3179, 0)
        val EAST_BANK = CoordGrid(3259, 3179, 0)
    }
}

internal object RaftLocs : LocReferences() {
    val grapple_corner = find("xbows_raft_br")
    val jump_corners = listOf(find("xbows_raft_tr"), find("xbows_raft_tl"))
}

internal object RaftObjs : ObjReferences() {
    val mith_grapple = find("xbows_grapple_tip_bolt_mithril_rope")
}

internal object RaftSeqs : SeqReferences() {
    val fire_grapple = find("xbows_human_fire_and_climb_grapple_fast")
}
