package org.rsmod.content.areas.misc.worldspawns

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.huntmodes
import org.rsmod.api.script.onAiOpPlayer2
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.areas.misc.worldspawns.WikiAggression
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wiki-aggressive npcs hunt players (Ryan 2026-11-29: at combat ~40s the level-64 wolves south of
 * West Ardougne, by the Khazard warlord, ignored him; nothing in the cache sets a hunt mode). The
 * OSRS rule: an aggressive npc attacks a player whose combat level is at most twice its own.
 * Uses the real cache types + aggressive_npcs.tsv through [WikiAggression.apply]; an attack is the
 * npc's op2 (Attack) on the player reaching the AI script.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WikiAggressionTest {
    @Test
    fun GameTestState.`level 64 wolf attacks a level 40 player in hunt range`() =
        runGameTest(AttackRecorder::class) {
            val wolf = aggressiveType("wolf")
            assertTrue(wolf.vislevel * 2 >= 40, "wolf level ${wolf.vislevel}")
            val npc = huntSetup(wolf, playerLevel = 40)
            assertAttacks(npc, player)
            // constant_melee keeps hunting after a fight (cowardly would stop until respawn).
            assertTrue(npc.huntRange > 0, "wolf stopped hunting after its first target")
        }

    @Test
    fun GameTestState.`level 92 greater demon attacks a level 45 player in hunt range`() =
        runGameTest(AttackRecorder::class) {
            val demon = aggressiveType("greater_demon")
            assertTrue(demon.vislevel in 80..120, "greater demon level ${demon.vislevel}")
            val npc = huntSetup(demon, playerLevel = 45)
            assertAttacks(npc, player)
        }

    @Test
    fun GameTestState.`level 25 wolf attacks a player at exactly twice its level`() =
        runGameTest(AttackRecorder::class) {
            val wolf = aggressiveType("pack_wolf_whiter")
            assertTrue(wolf.vislevel in 1..62, "pack wolf level ${wolf.vislevel}")
            val npc = huntSetup(wolf, playerLevel = wolf.vislevel * 2)
            assertAttacks(npc, player)
        }

    @Test
    fun GameTestState.`level 25 wolf ignores a player over twice its level`() =
        runGameTest(AttackRecorder::class) {
            val wolf = aggressiveType("pack_wolf_whiter")
            assertTrue(wolf.vislevel in 1..62, "pack wolf level ${wolf.vislevel}")
            // One over 2x: left alone (no tolerance timer; the 2x rule alone).
            huntSetup(wolf, playerLevel = wolf.vislevel * 2 + 1)
            advance(ticks = HUNT_TICKS)
            assertTrue(attacks.isEmpty(), "attacked a player over 2x its level: $attacks")
            restoreWander()
        }

    private fun GameTestState.aggressiveType(name: String): UnpackedNpcType {
        val types = cacheTypes.npcs.values
        val (applied, _) = WikiAggression.apply(types)
        assertTrue(applied > 1000, "aggressive_npcs.tsv applied only $applied types")
        return types.first { it.internalName == name }
    }

    private fun GameTestScope.huntSetup(type: UnpackedNpcType, playerLevel: Int): Npc {
        attacks.clear()
        // The test loads the real map: stand on a real wolf spawn tile south of West Ardougne
        // (2465,3272, open ground a size-2 npc fits on), not inside Lumbridge castle's walls.
        val npcCoords = CoordGrid(0, 38, 51, 33, 8)
        // Right beside the npc's east edge: this tests the hunt (the npc picks the player and
        // runs op2), not routing. At 3 tiles the size-2 level-64 wolf targeted the player
        // (OpPlayer2, op trigger) but never stepped the last tile on this map spot.
        val playerCoords = npcCoords.translate(type.size, 0)
        allocZoneCollision(npcCoords)
        allocZoneCollision(playerCoords)
        player.placeAt(playerCoords)
        player.appearance.combatLevel = playerLevel
        // Hold the npc on its spawn tile: a Wiki wander range (WikiWanderRanges) can walk it out
        // of hunt range during the single-way combat delay. Restored by restoreWander().
        wanderBefore[type.id] = NpcWanderRules.wanderRange(type.id, type.wanderRange)
        NpcWanderRules.setWanderRange(type.id, 0)
        val npc = spawnNpc(npcCoords, type)
        // Hunt pauses while no client observes the npc; the test has no npc-info client.
        npc.infoProtocol = ObservedNpcInfo
        assertEquals(huntmodes.constant_melee.id, npc.huntMode, "${type.internalName} hunt mode")
        assertTrue(npc.huntRange >= 3, "${type.internalName} hunt range ${npc.huntRange}")
        return npc
    }

    private fun GameTestScope.assertAttacks(npc: Npc, target: Player) {
        advanceUntil({ attacks.isNotEmpty() }, timeoutTicks = HUNT_TICKS) {
            "${npc.type.internalName} (level ${npc.type.vislevel}) never attacked a level " +
                "${target.combatLevel} player: npc at ${npc.coords} mode=${npc.mode} " +
                "interaction=${npc.interaction} huntRange=${npc.huntRange} " +
                "huntClock=${npc.huntClock} size=${npc.type.size}, player at ${target.coords}"
        }
        assertEquals(target, attacks.first())
        restoreWander()
    }

    private fun restoreWander() {
        for ((id, range) in wanderBefore) NpcWanderRules.setWanderRange(id, range)
        wanderBefore.clear()
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    /** Records every op2 (Attack) an aggressive test npc lands on a player. */
    class AttackRecorder @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
        override fun ScriptContext.startup() {
            for (name in TEST_NPCS) {
                val type = npcTypes.values.first { it.internalName == name }
                onAiOpPlayer2(type) { attacks += it.target }
            }
        }
    }

    private companion object {
        /** Past the single-way `lastcombat` delay on a fresh map clock, plus walking 2 tiles. */
        const val HUNT_TICKS = 40
        val TEST_NPCS = listOf("wolf", "greater_demon", "pack_wolf_whiter")
        val attacks = mutableListOf<Player>()
        val wanderBefore = HashMap<Int, Int>()
    }
}
