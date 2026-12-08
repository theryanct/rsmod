package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.events.interact.HeldEquipEvents
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.obj.isType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Falador Achievement Diary, Hard tier: "Equip a dwarven helmet within the dwarven mines." (Wiki:
 * the Mining Guild counts too, 12 August 2026 change). The helmet is Grim Tales' reward; that quest
 * isn't built yet, so the task can't be done on this server until it is (the hook is ready).
 */
class FaladorHardScript @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<HeldEquipEvents.WearposChange> {
            if (wearpos != Wearpos.Hat || !inDwarvenMines(player.coords)) return@onEvent
            if (objType.isType(FaladorHardObjs.dwarven_helmet)) {
                diaries.complete(player, DiaryTask.FaladorDwarvenHelmet)
            }
        }
    }

    internal companion object {
        /**
         * The Dwarven Mine under Falador with the Mining Guild's underground (RockCommon's mine box,
         * x 2980-3070, extended south to z 9690 for the guild).
         */
        fun inDwarvenMines(c: CoordGrid): Boolean = c.level == 0 && c.x in 2980..3070 && c.z in 9690..9860
    }
}

internal object FaladorHardObjs : ObjReferences() {
    val dwarven_helmet = find("grim_wear_helmet")
}
