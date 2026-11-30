package org.rsmod.content.other.diaries

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder

/** Diary npcs no other module spawns: Benny, Sir Renitee (`npcs.toml`, Wiki {{Map}} points). */
object DiaryNpcSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<DiaryNpcSpawns>("npcs.toml")
    }
}
