package org.rsmod.content.generic.locs.karuulm

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.isType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Karuulm Slayer Dungeon's extreme heat (OSRS Wiki "Karuulm Slayer Dungeon"): beyond the entrance chamber
 * the elevator lands in, a player is "rapidly burnt, taking 4 damage every tick" unless they wear boots of stone,
 * boots of brimstone or granite boots, or have "obtained the rewards from the Elite Kourend & Kebos Diary" (the
 * reward claimed). The Alchemical Hydra's chamber is part of the dungeon here (not an instance), so it burns too.
 *
 * Every player's [HeatTimers.heat] ticks once a tick from login, so any way in (the elevator, a teleport, a death
 * respawn) is covered; outside the dungeon it does nothing. The warning the Wiki says comes on leaving the chamber
 * without boots is not written down anywhere, so none is sent.
 */
class KaruulmHeat @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerLogin { player.softTimer(HeatTimers.heat, 1) }
        onPlayerSoftTimer(HeatTimers.heat) { burn(player) }
    }

    private fun burn(player: Player) {
        if (player.hitpoints <= 0 || !inHeat(player.coords) || protected(player)) return
        player.queueHit(delay = 1, type = HitType.Typeless, damage = DAMAGE)
    }

    private fun protected(player: Player): Boolean {
        val feet = player.worn[Wearpos.Feet.slot]
        if (feet != null && HeatObjs.boots.any { feet.isType(it) }) return true
        return diaries.claimed(player, DiaryRegion.Kourend, DiaryTier.Elite)
    }

    companion object {
        /** Wiki: "taking 4 damage every tick". */
        const val DAMAGE: Int = 4

        /**
         * The dungeon's three levels (the fork's boxes, from the collision map), level 0 widened east over the
         * Hydra's chamber (x 1356-1379, z 10251-10279).
         */
        private val DUNGEON =
            listOf(
                Box(1230, 1380, 10130, 10290, 0),
                Box(1230, 1361, 10130, 10290, 1),
                Box(1230, 1356, 10130, 10290, 2),
            )

        /** The Tasakaal's chamber the elevator lands in (1311,10188): the one cool room. */
        private val ENTRANCE_CHAMBER = Box(1303, 1320, 10185, 10214, 0)

        /**
         * The Forsaken Tower's basement (x 1374-1390, z 10216-10231): a different place, a quest area, that level 0's
         * box reaches into on its west side (x 1374-1380). Never part of the dungeon's heat.
         */
        private val FORSAKEN_TOWER_BASEMENT = Box(1374, 1390, 10216, 10231, 0)

        private val COOL = listOf(ENTRANCE_CHAMBER, FORSAKEN_TOWER_BASEMENT)

        fun inHeat(coords: CoordGrid): Boolean = DUNGEON.any { it.contains(coords) } && COOL.none { it.contains(coords) }
    }

    private class Box(val minX: Int, val maxX: Int, val minZ: Int, val maxZ: Int, val level: Int) {
        fun contains(c: CoordGrid): Boolean = c.level == level && c.x in minX..maxX && c.z in minZ..maxZ
    }
}

internal object HeatTimers : TimerReferences() {
    /** Custom timer (65735, world range): the Karuulm dungeon's heat, once a tick. */
    val heat = find("karuulm_heat")
}

internal object HeatObjs : ObjReferences() {
    val boots_of_stone = find("boots_of_stone")
    val boots_of_brimstone = find("boots_of_brimstone")
    val granite_boots = find("granite_boots")
    val boots = listOf(boots_of_stone, boots_of_brimstone, granite_boots)
}
