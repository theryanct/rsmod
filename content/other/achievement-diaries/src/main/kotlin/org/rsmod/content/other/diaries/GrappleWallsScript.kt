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
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.inv.isType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The mith grapple wall shortcuts (OSRS Wiki "Wall (Yanille)", "Rough wall (Falador)", "Shortcuts"):
 * with a crossbow and a mith grapple equipped and the grapple levels, or barehanded with the higher
 * Agility level. "Crossing it without the grapple doesn't complete the task."
 *
 * - Yanille south wall: 39 Agility, 38 Strength, 21 Ranged (barehanded 69 Agility): Ardougne Medium
 *   "Grapple over Yanille's south wall."
 * - Falador north wall (north-east of the park): 11 Agility, 37 Strength, 19 Ranged (barehanded 52
 *   Agility): Falador Medium "Grapple up and then jump off the north Falador wall."
 *
 * Simplified: the climb up and the jump down are one move (grapple up, then off the far side); the
 * level-1 battlements' Jump op isn't reached because the player doesn't stop on top. Landing tiles
 * are the tiles beside the wall on each side (the Wiki gives the wall tiles, not the landings).
 * No Agility xp (Wiki: "Crossing it will not result in any Agility experience").
 */
class GrappleWallsScript
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private class Wall(
        val agility: Int,
        val strength: Int,
        val ranged: Int,
        val barehanded: Int,
        val task: DiaryTask,
        /** Where the player lands, from where they stand. */
        val landing: (CoordGrid) -> CoordGrid,
    )

    private val yanille =
        Wall(39, 38, 21, 69, DiaryTask.ArdyYanilleWall) { from ->
            if (from.z <= YANILLE_WALL_Z) YANILLE_INSIDE else YANILLE_OUTSIDE
        }

    private val falador =
        Wall(11, 37, 19, 52, DiaryTask.FaladorNorthWall) { from ->
            if (from.z >= FALADOR_WALL_Z) FALADOR_INSIDE else FALADOR_OUTSIDE
        }

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, GrappleLocs.yanille_wall, "Grapple") { grapple(yanille) }
        for (loc in GrappleLocs.falador_walls) onLocOpLabel(locTypes, loc, "Grapple") { grapple(falador) }
    }

    private suspend fun ProtectedAccess.grapple(wall: Wall) {
        val weapon = player.worn[Wearpos.RightHand.slot]?.let { objTypes[it] }
        val grapple = player.worn[Wearpos.Quiver.slot].isType(GrappleObjs.mith_grapple)
        val equipped = weapon != null && weapon.isCategoryType(categories.crossbow) && grapple
        if (equipped) {
            if (player.agilityLvl < wall.agility || player.strengthLvl < wall.strength || player.rangedLvl < wall.ranged) {
                // Authored (not Wiki).
                mes("You need ${wall.agility} Agility, ${wall.strength} Strength and ${wall.ranged} Ranged to use this shortcut.")
                return
            }
        } else if (player.agilityLvl < wall.barehanded) {
            // Authored (not Wiki).
            mes("You need a crossbow and a mith grapple equipped, or ${wall.barehanded} Agility, to cross here.")
            return
        }
        val to = wall.landing(player.coords)
        if (equipped) anim(GrappleSeqs.fire_grapple)
        delay(2)
        telejump(to)
        if (equipped) diaries.complete(player, wall.task)
    }

    internal companion object {
        /** The Yanille wall stands on z 3073-3074 at x 2556 (two wall edges). */
        const val YANILLE_WALL_Z = 3073
        val YANILLE_OUTSIDE = CoordGrid(2556, 3072, 0)
        val YANILLE_INSIDE = CoordGrid(2556, 3075, 0)
        /** Falador's rough wall: 3033,3390 (south edge) and its arch 3032,3389 (south edge). */
        const val FALADOR_WALL_Z = 3390
        val FALADOR_INSIDE = CoordGrid(3032, 3388, 0)
        val FALADOR_OUTSIDE = CoordGrid(3033, 3390, 0)
    }
}

internal object GrappleLocs : LocReferences() {
    val yanille_wall = find("xbows_yanille_castlewall")
    val falador_walls =
        listOf(find("xbows_fai_falador_castle_walls_hillskew"), find("xbows_fai_falador_castle_arches_hillskew"))
}

internal object GrappleObjs : ObjReferences() {
    val mith_grapple = find("xbows_grapple_tip_bolt_mithril_rope")
}

internal object GrappleSeqs : SeqReferences() {
    val fire_grapple = find("xbows_human_fire_and_climb_grapple_fast")
}
