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
import org.rsmod.content.bosses.toolkit.BossGivesUp
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * `gives_up_at`: a blow that leaves the boss with [AT] hitpoints or fewer ends the fight; he is healed and lives. Here a
 * ranged blow is one the quest lets count as an ordinary one ([Rule]).
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossGivesUpTest {
    @Test
    fun GameTestState.`a blow that leaves him at 10 or fewer heals him, and the quest is told what he had left`() = fight { boss ->
        hit(boss, HitType.Melee, 30)
        assertEquals(boss.baseHitpointsLvl - 30, boss.hitpoints, "a hit above it is an ordinary one")
        assertEquals(emptyList<Int>(), told)
        boss.hitpoints = 15
        hit(boss, HitType.Melee, 7)
        assertEquals(listOf(8), told, "what the blow left him")
        assertEquals(boss.baseHitpointsLvl, boss.hitpoints)
        stays(boss)
    }

    /** A blow bigger than what he has left would kill him: he gives up all the same. */
    @Test
    fun GameTestState.`a blow from above it that would kill him doesn't`() = fight { boss ->
        boss.hitpoints = 40
        hit(boss, HitType.Melee, 90)
        assertEquals(listOf(0), told)
        stays(boss)
        assertEquals(boss.baseHitpointsLvl, boss.hitpoints)
    }

    @Test
    fun GameTestState.`a blow the quest lets count kills him`() = fight { boss ->
        boss.hitpoints = 5
        hit(boss, HitType.Ranged, 9)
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
            told.clear()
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
            BossGivesUp.start(this, types.values.first { it.internalName == BOSS }, AT) { npc, hit ->
                (hit.type != HitType.Ranged).also { if (it) told += npc.hitpoints }
            }
        }
    }

    class Deps @Inject constructor()

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        /** No other script of this module hooks its hits (BossLastBlowTest has the titan; one hook per npc and tier). */
        const val BOSS = "troll_general"
        const val AT = 10
        val SPOT = CoordGrid(6400, 6400)

        /** What each blow that made him give up left him (the tests run one at a time). */
        val told = ArrayList<Int>()
    }
}
