@file:Suppress("unused", "SpellCheckingInspection")

package org.rsmod.content.areas.misc.worldspawns

import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences

/**
 * Npcs that sit (a seated/chair/bench ready anim) or never move in OSRS: wander range 0, so a
 * seated pose never slides around the room (Ryan: Iffie in Thessalia's shop, 2026-11-29). The
 * list comes from StationaryNpcSweepTest (quests integration): every spawned npc whose ready anim
 * is a sitting pose must be here or already have wander range 0.
 */
internal object StationaryNpcs : NpcReferences() {
    val iffie = find("varrock_granny_1")
}

internal object StationaryNpcEditor : NpcEditor() {
    init {
        edit(StationaryNpcs.iffie) { wanderRange = 0 }
    }
}
