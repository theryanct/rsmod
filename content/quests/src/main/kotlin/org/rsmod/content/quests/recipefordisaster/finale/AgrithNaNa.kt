package org.rsmod.content.quests.recipefordisaster.finale

import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Agrith-Na-Na, the finale's first boss (OSRS Wiki; Quest Helper: "He uses magic at ranged, and melee
 * up close"). Max hit 16 with both; from afar he casts Fire Blast. Authored: he stands where he is and casts until you come to him.
 */
class AgrithNaNa : PluginScript() {
    private val cast by lazy {
        NpcAttackChoice.Magic(
            maxHit = 16,
            speed = 4,
            anim = FinaleSeqs.agrith_cast,
            impact = FinaleSpots.fireblast_impact,
            travel = FinaleSpots.fireblast_travel,
        )
    }

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register("hundred_minion1") { npc, target ->
            if (NpcAttackChoosers.meleeReach(npc, target)) NpcAttackChoice.Melee else cast
        }
    }
}
