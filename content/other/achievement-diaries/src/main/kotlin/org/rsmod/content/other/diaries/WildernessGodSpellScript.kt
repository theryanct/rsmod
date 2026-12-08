package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wilderness Hard: "Cast any of the 3 God spells against another player in the Wilderness."
 * Ryan's rule (manager 2026-12-08; solo, no PvP): any of Saradomin Strike, Claws of Guthix or Flames
 * of Zamorak landing on any target in the Wilderness counts.
 */
class WildernessGodSpellScript @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<SpellHitEvent> {
            if (spell.id !in GodSpellObjs.ids || !inWilderness(caster.coords)) return@onEvent
            diaries.complete(caster, DiaryTask.WildernessGodSpell)
        }
    }

    private companion object {
        /** The Wilderness (surface levels 1-56 and the dungeons below), as the diary scripts use. */
        fun inWilderness(c: CoordGrid): Boolean = c.x in 2944..3391 && (c.z in 3520..3967 || c.z in 9920..10367)
    }
}

internal object GodSpellObjs : ObjReferences() {
    val saradomin_strike = find("60_saradomin_strike")
    val claws_of_guthix = find("60_claws_of_guthix")
    val flames_of_zamorak = find("60_flames_of_zamorak")
    val ids by lazy { setOf(saradomin_strike.id, claws_of_guthix.id, flames_of_zamorak.id) }
}
