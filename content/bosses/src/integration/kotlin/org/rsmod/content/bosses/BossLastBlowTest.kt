package org.rsmod.content.bosses

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossLastBlow
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/** `last_blow_back_to`: only the right kind of blow kills the boss. Here a melee hit is the right one, and he goes back to [BACK_TO]. */
@Execution(ExecutionMode.SAME_THREAD)
class BossLastBlowTest {
    @Test
    fun GameTestState.`the wrong blow leaves him with the hitpoints the spec says, and the right one kills him`() = fight { boss ->
        hit(boss, HitType.Ranged, 30)
        assertEquals(boss.baseHitpointsLvl - 30, boss.hitpoints, "a hit that doesn't kill is an ordinary one")
        boss.hitpoints = 5
        hit(boss, HitType.Ranged, 9)
        assertEquals(BACK_TO, boss.hitpoints)
        stays(boss)
        boss.hitpoints = 5
        hit(boss, HitType.Melee, 9)
        dies(boss)
    }

    /** Each of the two alone wouldn't kill him, so nothing is wrong with either when it is made. */
    @Test
    fun GameTestState.`two wrong hits on their way at once don't kill him`() = fight { boss ->
        boss.hitpoints = 10
        boss.queueHit(player, 1, HitType.Ranged, 6)
        boss.queueHit(player, 2, HitType.Ranged, 6)
        advance(ticks = 4)
        assertEquals(BACK_TO, boss.hitpoints)
        stays(boss)
    }

    @Test
    fun GameTestState.`a wrong hit that lands after the right blow doesn't bring him back`() = fight { boss ->
        boss.hitpoints = 5
        boss.queueHit(player, 1, HitType.Melee, 9)
        boss.queueHit(player, 1, HitType.Ranged, 9)
        advance(ticks = 1)
        dies(boss)
    }

    private fun GameTestScope.hit(boss: Npc, type: HitType, damage: Int) {
        boss.queueHit(player, 1, type, damage)
        advance(ticks = 2)
    }

    private fun GameTestScope.stays(boss: Npc) {
        advance(ticks = 10)
        assertTrue(boss.isSlotAssigned && boss.hitpoints > 0, "he died: ${boss.hitpoints} hitpoints")
    }

    private fun GameTestScope.dies(boss: Npc) {
        advance(ticks = 10)
        assertTrue(!boss.isSlotAssigned || boss.hitpoints == 0, "he lives: ${boss.hitpoints} hitpoints")
    }

    private fun GameTestState.fight(block: GameTestScope.(Npc) -> Unit) =
        runInjectedGameTest(Deps::class, null, NpcHitScript::class, NpcDeathScript::class, Rule::class) { _ ->
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
            player.placeAt(SPOT)
            val boss = spawnNpc(SPOT.translate(2, 0), npcTypes.values.first { it.internalName == BOSS })
            boss.infoProtocol = ObservedNpcInfo
            boss.heroPoints(player, boss.baseHitpointsLvl)
            block(boss)
        }

    /** The part by itself, on an npc no other script here knows. */
    class Rule @Inject constructor(private val types: NpcTypeList) : PluginScript() {
        override fun ScriptContext.startup() {
            BossLastBlow.start(this, types.values.first { it.internalName == BOSS }, BACK_TO) { _, hit -> hit.type == HitType.Melee }
        }
    }

    class Deps @Inject constructor()

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        const val BOSS = "black_knight_titan"
        const val BACK_TO = 12
        val SPOT = CoordGrid(6400, 6400)
    }
}
