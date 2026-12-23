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
 * reward claimed). The Wiki fights the Alchemical Hydra in an instance, where the heat applies too ("Alchemical
 * Hydra"); our build keeps his chamber on the static map, inside [DUNGEON], so it burns as it is.
 *
 * Every player's [HeatTimers.heat] ticks once a tick from login, so any way in (the elevator, a teleport, a death
 * respawn) is covered; outside the dungeon it does nothing. Where and what they wear is read as the hit is queued,
 * so a player who leaves takes at most the one hit already on its way. The warning the Wiki says comes on leaving
 * the chamber without boots is not written down anywhere, so none is sent.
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
         * The whole dungeon, on every level: its three floors lie side by side on the map (the Wiki's "levels"), the
         * upper one with the fire giants and hellhounds (x 1125-1210, z 10253-10279), the middle one with the greater
         * demons, sulphur lizards and drakes (x 1120-1204, z 10131-10213), and the lower one with the wyrms, the
         * hydras and the Alchemical Hydra's chamber (x 1252-1379, z 10147-10279); their spawns bound the box. The
         * map's open block south-east of the Hydra's chamber (x 1344-1390, z 10120-10175) holds no spawn and joins
         * no floor, so it is left out.
         */
        private val DUNGEON =
            listOf(
                Box(1088, 1343, 10120, 10290),
                Box(1344, 1380, 10176, 10290),
            )

        /**
         * The Tasakaal's chamber the elevator lands in (1311,10188), the one cool room: exactly the tiles a player
         * reaches from the landing without crossing its three Rocks (the cache map, KaruulmHeatTest checks it).
         */
        val ENTRANCE_CHAMBER: Box = Box(1303, 1320, 10188, 10214, level = 0)

        fun inHeat(coords: CoordGrid): Boolean = DUNGEON.any { it.contains(coords) } && !ENTRANCE_CHAMBER.contains(coords)
    }

    /** A box of tiles on [level], or on every level when it is null. */
    class Box(val minX: Int, val maxX: Int, val minZ: Int, val maxZ: Int, val level: Int? = null) {
        fun contains(c: CoordGrid): Boolean =
            (level == null || c.level == level) && c.x in minX..maxX && c.z in minZ..maxZ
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
