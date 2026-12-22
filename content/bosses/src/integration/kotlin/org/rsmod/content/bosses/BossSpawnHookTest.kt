package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.entity.Npc
import org.rsmod.map.CoordGrid

/**
 * [BossArenas.onSpawn] on Obor's on-entry lair (specs/obor.toml): the hook runs on the boss the entry spawns, and
 * again after every respawn, after the respawn has reset him. A boss that starts as something else (the Kraken's
 * whirlpool) changes there, so the respawn's reset (NpcDeathScript: transmog cleared) must not undo it. The arena
 * script is started before NpcDeathScript here: a respawn handler added at startup would run first and be undone.
 */
class BossSpawnHookTest {
    @Test
    fun GameTestState.`the spawn hook runs on the spawn and after each respawn, after the reset`() =
        runGameTest(BossArenaScript::class, NpcDeathScript::class) {
            for (c in listOf(SPAWN, LANDING)) {
                for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(c.translate(dx, dz))
            }
            val shown = npcTypes.values.first { it.internalName == "slayer_kraken_boss_whirlpool" }
            val seen = ArrayList<Npc>()
            // The hook stays registered for this JVM's other tests (Obor's fight): it does nothing once this one ends.
            var live = true
            BossArenas.onSpawn("obor") { npc ->
                if (live) {
                    seen += npc
                    npc.transmog(shown, Int.MAX_VALUE)
                }
            }
            try {
                player.placeAt(LANDING)
                BossArenas.enter(player, "obor")
                val obor = checkNotNull(seen.singleOrNull()) { "no spawn hook on the entry's Obor: $seen" }
                assertTrue(obor.transmog == shown) { "hook's change not kept on the spawn: ${obor.transmog?.internalName}" }

                for (round in 1..2) {
                    npcRepo.despawn(obor, RESPAWN_TICKS)
                    advance(ticks = RESPAWN_TICKS + 2)
                    assertTrue(seen.size == 1 + round) { "respawn $round: hook ran ${seen.size - 1} times in all" }
                    assertTrue(obor.transmog == shown) {
                        "respawn $round: the reset undid the hook (transmog ${obor.transmog?.internalName})"
                    }
                }
            } finally {
                live = false
            }
        }

    private companion object {
        /** From specs/obor.toml. */
        val SPAWN = CoordGrid(3091, 9799)
        val LANDING = CoordGrid(3091, 9813)
        const val RESPAWN_TICKS = 3
    }
}
