package org.rsmod.api.config.editors

import org.rsmod.api.config.refs.npcs
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.game.type.npc.NpcType

// Lists, not sets: hashed types may be unresolved when this file's vals initialise.
private val fishingSpots = listOf(npcs.rod_fishing_spot_1527, npcs.fishing_spot_1530)
private val imps = listOf(npcs.imp)

internal object NpcEdits : NpcEditor() {
    init {
        fishingSpots.forEach(::fishingSpot)
        imps.forEach(::imp)

        edit(npcs.farming_tools_leprechaun) {
            respawnDir = south
            wanderRange = 0
        }
    }
}

private fun NpcEditor.fishingSpot(type: NpcType) =
    edit(type) {
        moveRestrict = nomove
        wanderRange = 0
    }

private fun NpcEditor.imp(type: NpcType) = edit(type) { giveChase = false }
