package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Falador Achievement Diary, Easy tier (Ryan 2026-11-30, P2b). The duck kill (NpcKilledEvent: the
 * hero of a drop-rolling death); the other hooked tasks are where their content is (Agility's
 * crumbling wall, the Sarah's shop open, WaterSources' pump, Runecraft's mind tiara, Lost City's
 * Entrana boat, Motherlode's strut).
 */
class FaladorEasyScript @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { killed(npc, hero) }
    }

    private fun killed(npc: Npc, hero: Player) {
        val c = npc.coords
        // Falador Easy: "Kill a duck in Falador Park." (authored bounds: the park and its ponds,
        // ducks spawn 2977-2992 x 3356-3384).
        if (FaladorNpcs.ducks.any { it.id == npc.id } && c.level == 0 && c.x in 2975..3026 && c.z in 3353..3393) {
            diaries.complete(hero, DiaryTask.FaladorDuck)
        }
    }
}

internal object FaladorNpcs : NpcReferences() {
    val ducks = listOf(find("duck"), find("duck_female"))
}
