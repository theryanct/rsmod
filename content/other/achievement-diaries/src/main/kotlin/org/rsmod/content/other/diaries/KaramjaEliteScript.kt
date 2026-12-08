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
 * Karamja Diary, Elite tier (skilling 2026-12-08; Wiki "Karamja Diary", Quest Helper KaramjaElite).
 * The task flags live in varp atjun_tasks_4 bits 1-5 (DiaryVars). Hooks elsewhere: 56 nature runes
 * (Runecraft), the Brimhaven palm and the Calquat checks (Farming), anti-venom in the horse shoe
 * mine (HerbloreMixes). Here: "Equip a Fire Cape or Infernal Cape in Mor Ul Rek." The claim is
 * Pirate Jackie's (BrimhavenArena): Karamja gloves 4 and the elite lamp.
 */
class KaramjaEliteScript @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<HeldEquipEvents.WearposChange> {
            if (wearpos != Wearpos.Back || !inMorUlRek(player.coords)) return@onEvent
            if (KaramjaEliteObjs.capes.any { objType.isType(it) }) {
                diaries.complete(player, DiaryTask.KaramjaFireCapeMorUlRek)
            }
        }
    }

    companion object {
        /**
         * Mor Ul Rek: the map squares east of TzHaar-Ket-Keh (the Inferno's guard, 2496,5115) on
         * level 0, x 2496-2559 and z 5056-5183. Derived from the spawn (the Wiki gives no bounds);
         * the TzHaar City and Fight Cave squares to the west are out.
         */
        fun inMorUlRek(c: CoordGrid): Boolean = c.level == 0 && c.x in 2496..2559 && c.z in 5056..5183
    }
}

internal object KaramjaEliteObjs : ObjReferences() {
    val capes = listOf(find("tzhaar_cape_fire"), find("infernal_cape"))
}
