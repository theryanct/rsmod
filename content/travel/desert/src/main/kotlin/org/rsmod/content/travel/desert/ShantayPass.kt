package org.rsmod.content.travel.desert

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Shantay Pass gate (Wiki "Shantay Pass", "Shantay pass (item)"): "Go-through" south into the
 * desert takes one Shantay pass; north into Al Kharid is free. Without a pass you get the Shantay
 * Guard's line (Transcript:Shantay Guard). The doorway is a 4-wide solid loc at 3302-3305,3116;
 * you cross from the tile in front of it to the tile behind it.
 *
 * Desert Easy: "Enter the Desert with a set of desert robes equipped." (Wiki: desert shirt, robe and
 * boots; the disguise isn't needed).
 *
 * Not built: the first-entry desert warning, the Desert Elite free passage, the Ruins of Unkah
 * gates.
 */
class ShantayPass
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(ShantayLocs.doorway) { goThrough(it.loc) } // op1 "Go-through"
    }

    private suspend fun ProtectedAccess.goThrough(door: BoundLocInfo) {
        val c = player.coords
        val x = c.x.coerceIn(door.coords.x + 1, door.coords.x + 2)
        val south = c.z > door.coords.z
        if (!south) {
            cross(CoordGrid(x, door.coords.z + 1, door.coords.level))
            return
        }
        if (ShantayObjs.pass !in inv) {
            // Transcript:Shantay Guard's line (as a game message: no guard conversation here).
            mes(
                "You'll need a Shantay pass to go through the gate into the desert. See Shantay, he'll " +
                    "sell you one for a very reasonable price."
            )
            return
        }
        invDel(inv, ShantayObjs.pass, 1)
        mes("You hand your Shantay pass to the guard and pass through the gate.") // Authored (not Wiki).
        cross(CoordGrid(x, door.coords.z - 1, door.coords.level))
        if (wearsDesertRobes()) diaries.complete(player, DiaryTask.DesertRobes)
    }

    private suspend fun ProtectedAccess.cross(dest: CoordGrid) {
        delay(1)
        telejump(dest)
    }

    private fun ProtectedAccess.wearsDesertRobes(): Boolean =
        player.worn[Wearpos.Torso.slot]?.id == ShantayObjs.shirt.id &&
            player.worn[Wearpos.Legs.slot]?.id == ShantayObjs.robe.id &&
            player.worn[Wearpos.Feet.slot]?.id == ShantayObjs.boots.id
}

/** The gate's loc and its pass item: the strict walker's planner reads these, not copies. */
object ShantayNames {
    const val DOORWAY = "shantay_pass_henge_doorway"
    const val PASS = "shantay_pass"
}

internal object ShantayLocs : LocReferences() {
    val doorway = find(ShantayNames.DOORWAY)
}

internal object ShantayObjs : ObjReferences() {
    val pass = find(ShantayNames.PASS)
    val shirt = find("desert_shirt")
    val robe = find("desert_robe")
    val boots = find("desert_boots")
}
