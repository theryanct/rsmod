package org.rsmod.content.bosses.amoxliatl

import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences

/**
 * Amoxliatl (specs/amoxliatl.toml): her leash (max range + reach from her spawn, npc_hybrid.tsv's reach 10) covers her
 * whole chamber. The cache's default max range 7 gave 17; her chamber's north row (z 4528) is 18 from her spawn
 * (1362,4510). Ours: the Wiki gives no range.
 */
internal object AmoxliatlReachEditor : NpcEditor() {
    /** 8 + her reach 10 = 18, her chamber's farthest tile from her spawn (AmoxliatlFightTest checks its corners). */
    private const val MAX_RANGE = 8

    init {
        edit(AmoxliatlNpcs.boss) { maxRange = MAX_RANGE }
    }
}

internal object AmoxliatlNpcs : NpcReferences() {
    val boss = find("amoxliatl")
}
