package org.rsmod.content.bosses.elvarg

import jakarta.inject.Inject
import org.rsmod.api.config.refs.huntmodes
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * How Elvarg fights (specs/elvarg.toml). Who can meet her, her death and her head are the quest's (DragonSlayer).
 *
 * She attacks on sight (OSRS Wiki). The import of who does (world-spawns) goes by the Wiki's npc id, which is her cutscene's
 * here. The rule is for the npc the player sees: nobody else is hunted.
 */
public class ElvargFight @Inject constructor(private val fight: QuestBossFight) : PluginScript() {
    override fun ScriptContext.startup() {
        fight.start(this, "elvarg")
        NpcHuntRules.setHunt(ElvargNpcs.alive.id, huntmodes.constant_ranged.id, SIGHT)
    }

    private companion object {
        /** Ours: as far as her fire reaches. */
        const val SIGHT = 10
    }
}

internal object ElvargNpcs : NpcReferences() {
    val alive = find("elvarg_alive")
}
