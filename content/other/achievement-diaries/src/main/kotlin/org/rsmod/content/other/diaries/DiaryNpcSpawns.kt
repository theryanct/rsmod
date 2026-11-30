package org.rsmod.content.other.diaries

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder

/**
 * Npcs no other module spawns: Benny, Sir Renitee, the Varrock Museum archaeologists (`npcs.toml`,
 * Wiki {{Map}} points).
 */
object DiaryNpcSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<DiaryNpcSpawns>("npcs.toml")
    }
}
