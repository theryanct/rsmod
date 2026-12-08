package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Desert Diary, Elite tier (skilling 2026-12-08; Wiki "Desert Diary", Quest Helper DesertElite).
 * The task flags live in varp desert_achievement_diary2 bits 2, 4-8. Hooks elsewhere: the wild pie
 * (Cooking), dragon darts at the Bedabin Camp (Fletching), the Grand Gold Chest (Pyramid Plunder),
 * the Sophanem altar (AltarPraying). Here: "Cast Ice Barrage against a foe in the Desert." Not
 * built yet: "Speak to the KQ head in your POH." (needs the taxidermist and the mounted head's
 * dialogue). Jarr claims the tier (DesertEasyScript): Desert amulet 4 and the elite lamp.
 */
class DesertEliteScript @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<SpellHitEvent> {
            if (spell.id == objs.spell_ice_barrage.id && inDesert(caster.coords)) {
                diaries.complete(caster, DiaryTask.DesertIceBarrage)
            }
        }
    }

    companion object {
        /**
         * The Kharidian Desert south of Al Kharid and the Shantay Pass (the Quest Helper desert
         * zone, 3127-3519 x 2749-3115, level 0): Quest Helper's own step points at the rag
         * vultures at 3334,2865.
         */
        fun inDesert(c: CoordGrid): Boolean = c.level == 0 && c.x in 3127..3519 && c.z in 2749..3115
    }
}
