package org.rsmod.content.areas.misc.worldspawns

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.huntmodes
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.areas.misc.worldspawns.WikiAggression
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.interact.InteractionPlayerOp
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid

/**
 * Wiki-aggressive npcs hunt players (Ryan 2026-11-29: at combat ~40s the level-64 wolves south of
 * West Ardougne, by the Khazard warlord, ignored him; nothing in the cache sets a hunt mode). The
 * OSRS rule: an aggressive npc attacks a player whose combat level is at most twice its own.
 * Uses the real cache types + aggressive_npcs.tsv through [WikiAggression.apply].
 */
@Execution(ExecutionMode.SAME_THREAD)
class WikiAggressionTest {
    @Test
    fun GameTestState.`level 64 wolf attacks a level 40 player in hunt range`() = runGameTest {
        val wolf = aggressiveType("wolf")
        assertTrue(wolf.vislevel * 2 >= 40, "wolf level ${wolf.vislevel}")
        val npc = huntSetup(wolf, playerLevel = 40)
        assertAttacks(npc, player)
    }

    @Test
    fun GameTestState.`level 92 greater demon attacks a level 45 player in hunt range`() =
        runGameTest {
            val demon = aggressiveType("greater_demon")
            assertTrue(demon.vislevel in 80..120, "greater demon level ${demon.vislevel}")
            val npc = huntSetup(demon, playerLevel = 45)
            assertAttacks(npc, player)
        }

    @Test
    fun GameTestState.`level 25 wolf attacks a player at exactly twice its level`() =
        runGameTest {
            val wolf = aggressiveType("pack_wolf_whiter")
            assertTrue(wolf.vislevel in 1..62, "pack wolf level ${wolf.vislevel}")
            val npc = huntSetup(wolf, playerLevel = wolf.vislevel * 2)
            assertAttacks(npc, player)
        }

    @Test
    fun GameTestState.`level 25 wolf ignores a player over twice its level`() = runGameTest {
        val wolf = aggressiveType("pack_wolf_whiter")
        assertTrue(wolf.vislevel in 1..62, "pack wolf level ${wolf.vislevel}")
        // One over 2x: left alone (no tolerance timer; the 2x rule alone).
        val npc = huntSetup(wolf, playerLevel = wolf.vislevel * 2 + 1)
        advance(ticks = HUNT_TICKS)
        assertNull(npc.interaction, "npc should ignore a player over 2x its level")
        assertTrue(npc.mode != NpcMode.OpPlayer2 && npc.huntRange > 0, "npc should still be hunting")
    }

    private fun GameTestState.aggressiveType(name: String): UnpackedNpcType {
        val types = cacheTypes.npcs.values
        val (applied, _) = WikiAggression.apply(types)
        assertTrue(applied > 1000, "aggressive_npcs.tsv applied only $applied types")
        val type = types.first { it.internalName == name }
        return type
    }

    private fun GameTestScope.huntSetup(type: UnpackedNpcType, playerLevel: Int): Npc {
        val npcCoords = CoordGrid(0, 50, 50, 10, 10)
        val playerCoords = npcCoords.translate(3, 0)
        allocZoneCollision(npcCoords)
        allocZoneCollision(playerCoords)
        player.placeAt(playerCoords)
        player.appearance.combatLevel = playerLevel
        val npc = spawnNpc(npcCoords, type)
        // Hunt pauses while no client observes the npc; the test has no npc-info client.
        npc.infoProtocol = ObservedNpcInfo
        assertEquals(huntmodes.cowardly.id, npc.huntMode, "${type.internalName} hunt mode")
        assertTrue(npc.huntRange >= 3, "${type.internalName} hunt range ${npc.huntRange}")
        return npc
    }

    private fun GameTestScope.assertAttacks(npc: Npc, target: Player) {
        advanceUntil(
            { npc.mode == NpcMode.OpPlayer2 || npc.huntRange == 0 },
            timeoutTicks = HUNT_TICKS,
        ) {
            "${npc.type.internalName} (level ${npc.type.vislevel}) never attacked a level " +
                "${target.combatLevel} player"
        }
        val interaction = npc.interaction
        if (interaction is InteractionPlayerOp) assertEquals(target, interaction.target)
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        /** Past the single-way `lastcombat` delay on a fresh map clock, plus the hunt rate. */
        const val HUNT_TICKS = 40
    }
}
