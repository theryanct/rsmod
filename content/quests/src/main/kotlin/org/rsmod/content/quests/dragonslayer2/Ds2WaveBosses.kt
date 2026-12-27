package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The grand ship's dragons that fight on the boss template (content/bosses/specs, quest bosses): the first wave's steel
 * and brutal red dragons, which keep off and breathe from range (Wiki). Where and for whom they come, their kills and the
 * waves are the quest spec's (`[[spawns]]` owner_only, `[[kills]]`) and [Ds2Battle]'s.
 */
public class Ds2WaveBosses
@Inject
constructor(
    private val steel: QuestBossFight,
    private val brutalRed: QuestBossFight,
) : PluginScript() {
    override fun ScriptContext.startup() {
        steel.start(this, STEEL_SPEC)
        brutalRed.start(this, BRUTAL_RED_SPEC)
    }

    public companion object {
        public const val STEEL_SPEC: String = "ds2_steel_dragon"
        public const val BRUTAL_RED_SPEC: String = "ds2_brutal_red_dragon"
    }
}

internal object Ds2WaveBossNpcs : NpcReferences() {
    val steel = find("ds2_steel_dragon")
    val brutal_red = find("ds2_brut_red_dragon")
}

/** from_afar is looked at every tick (QuestBossFight): their npcs need timer = 1. */
internal object Ds2WaveBossNpcEditor : NpcEditor() {
    init {
        for (npc in listOf(Ds2WaveBossNpcs.steel, Ds2WaveBossNpcs.brutal_red)) edit(npc) { timer = 1 }
    }
}
