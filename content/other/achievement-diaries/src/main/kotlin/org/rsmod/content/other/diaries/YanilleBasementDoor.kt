package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.thievingLvl
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The locked door between the south Yanille house's basement and the Yanille Agility Dungeon
 * (toollock5, 2601,9482, on the tile's south edge: basement 2601,9481 <-> dungeon 2601,9482). Wiki
 * "Yanille Agility Dungeon": picking it needs a lockpick (not the strange old lockpick) and 82
 * Thieving. Ardougne Elite: "Picklock the door to the basement of Yanille Agility Dungeon." Not
 * built: a failure roll (none on the Wiki; it never fails here). Leaving the dungeon side is free.
 * Messages authored.
 */
class YanilleBasementDoor @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        if (!isLocOpBound(YanilleLocs.basement_door, 1)) onOpLoc1(YanilleLocs.basement_door) { open() }
        if (!isLocOpBound(YanilleLocs.basement_door, 2)) onOpLoc2(YanilleLocs.basement_door) { pickLock() }
    }

    private suspend fun ProtectedAccess.open() {
        if (player.coords.z >= DUNGEON.z) {
            telejump(BASEMENT)
            return
        }
        mes("This door is locked.")
    }

    private suspend fun ProtectedAccess.pickLock() {
        if (player.coords.z >= DUNGEON.z) {
            telejump(BASEMENT)
            return
        }
        if (player.thievingLvl < THIEVING) {
            mes("You need a Thieving level of $THIEVING to pick this lock.")
            return
        }
        if (invTotal(inv, YanilleObjs.lockpick) == 0) {
            mes("You need a lockpick for this lock.")
            return
        }
        mes("You attempt to pick the lock.")
        delay(2)
        mes("You manage to pick the lock.")
        telejump(DUNGEON)
        diaries.complete(player, DiaryTask.ArdyYanilleLock)
    }

    private companion object {
        const val THIEVING = 82
        val BASEMENT = CoordGrid(2601, 9481, 0)
        val DUNGEON = CoordGrid(2601, 9482, 0)
    }
}

internal object YanilleLocs : LocReferences() {
    val basement_door = find("toollock5")
}

internal object YanilleObjs : ObjReferences() {
    val lockpick = find("lockpick")
}
