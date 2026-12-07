package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Wilderness God Wars Dungeon entrance (Wiki "Wilderness God Wars Dungeon", "Jutting wall
 * (Wilderness God Wars Dungeon)", "Boulder (Wilderness God Wars Dungeon)"). The cave at 3016,3738
 * leads to a small cavern (plane 3) that splits: south-east, the jutting wall (60 Agility,
 * boostable, 5.5 xp going in) to a crevice into the Bandos side; north-west, the boulder (60
 * Strength, boostable, 5.5 xp going in) to a crevice into the Armadyl side. Each crevice in the main
 * dungeon (plane 0) leads back behind its obstacle.
 *
 * Wilderness Medium: "Enter the Wilderness God Wars Dungeon." completes on reaching the main
 * dungeon (Quest Helper's step is the crevice into it).
 *
 * Tiles come from the rev-237 map: each crevice is a wall loc, so the player stands on the open
 * side (entrance crevice 3065,10160 south side; agility crevice 3066,10142 north side; strength
 * crevice 3049,10165 east side; main-dungeon crevices 3062,10131 north and 3035,10158 east). The
 * jutting wall fills 3066,10148 in a 1-wide passage; the boulder (size 2) fills 3053..3054,10165.
 * Messages are Authored (the Wiki pages have none).
 */
class WildernessGodWarsScript
@Inject
constructor(private val diaries: AchievementDiaries, private val xpMods: XpModifiers) :
    PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(WildernessGwdLocs.entrance) { telejump(CAVERN) }
        onOpLoc1(WildernessGwdLocs.crevice) { crevice(it.loc) }
        onOpLoc1(WildernessGwdLocs.crevice2) { crevice2(it.loc) }
        onOpLoc1(WildernessGwdLocs.jutting_wall) { juttingWall(it.loc) }
        onOpNpc1(WildernessGwdNpcs.boulder) { boulder(it.npc) }
    }

    private suspend fun ProtectedAccess.crevice(loc: BoundLocInfo) {
        when (loc.coords) {
            ENTRANCE_CREVICE -> telejump(SURFACE)
            AGILITY_CREVICE -> enterMain(BANDOS_LANDING)
            STRENGTH_CREVICE -> enterMain(ARMADYL_LANDING)
            else -> mes("You can't squeeze through there.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.crevice2(loc: BoundLocInfo) {
        when (loc.coords) {
            BANDOS_CREVICE -> telejumpNear(AGILITY_SIDE, radius = 2)
            ARMADYL_CREVICE -> telejumpNear(STRENGTH_SIDE, radius = 2)
            else -> mes("You can't squeeze through there.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.enterMain(dest: CoordGrid) {
        // The crevice tiles sit in a tight cave mouth: land on the nearest free tile.
        telejumpNear(dest, radius = 3)
        diaries.complete(player, DiaryTask.WildernessGodWars)
    }

    private suspend fun ProtectedAccess.juttingWall(loc: BoundLocInfo) {
        if (!meets(stats.agility, "Agility")) return
        val goingIn = player.coords.z > loc.coords.z
        val dest = loc.coords.translateZ(if (goingIn) -1 else 1)
        telejump(dest)
        if (goingIn) statAdvance(stats.agility, XP * xpMods.get(player, stats.agility))
    }

    private suspend fun ProtectedAccess.boulder(npc: Npc) {
        if (!meets(stats.strength, "Strength")) return
        // The boulder is size 2 (3053..3054); the cavern is east, the crevice west.
        val goingIn = player.coords.x > npc.coords.x
        val dest = if (goingIn) npc.coords.translateX(-1) else npc.coords.translateX(npc.size)
        telejump(CoordGrid(dest.x, BOULDER_Z, dest.level))
        if (goingIn) statAdvance(stats.strength, XP * xpMods.get(player, stats.strength))
    }

    private fun ProtectedAccess.meets(stat: StatType, name: String): Boolean {
        if (stat(stat) >= LEVEL) return true
        mes("You need a $name level of $LEVEL to pass this.") // Authored (not Wiki).
        return false
    }

    private companion object {
        const val LEVEL = 60
        const val XP = 5.5
        const val BOULDER_Z = 10165

        val SURFACE = CoordGrid(3017, 3740, 0)
        val CAVERN = CoordGrid(3065, 10159, 3)
        val ENTRANCE_CREVICE = CoordGrid(3065, 10160, 3)
        val AGILITY_CREVICE = CoordGrid(3066, 10142, 3)
        val STRENGTH_CREVICE = CoordGrid(3049, 10165, 3)
        val AGILITY_SIDE = CoordGrid(3066, 10143, 3)
        val STRENGTH_SIDE = CoordGrid(3050, 10165, 3)
        val BANDOS_CREVICE = CoordGrid(3062, 10131, 0)
        val ARMADYL_CREVICE = CoordGrid(3035, 10158, 0)
        val BANDOS_LANDING = CoordGrid(3062, 10132, 0)
        val ARMADYL_LANDING = CoordGrid(3036, 10158, 0)
    }
}

internal object WildernessGwdLocs : LocReferences() {
    val entrance = find("wilderness_gwd_entrance")
    val crevice = find("wilderness_gwd_crevice")
    val jutting_wall = find("wilderness_gwd_agilityobstacle")
    val crevice2 = find("wilderness_gwd_crevice2")
}

internal object WildernessGwdNpcs : NpcReferences() {
    val boulder = find("wilderness_gwd_boulder")
}
