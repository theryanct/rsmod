package org.rsmod.content.other.pets

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.features.setBossDropMultiplier
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.type.TypeListMap
import org.rsmod.map.CoordGrid

/**
 * Ryan 2026-12-06: a boss pet honours the boss drop multiplier. Each multiple is one pet roll,
 * stopping at the first hit, so a kill gives at most one pet.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossPetMultiplierTest {
    @Test
    fun GameTestState.`the rolls stop at the first hit and run the multiplier's count`() {
        var count = 0
        check(!PetRolls.anyHit(MULTIPLIER) { count++; false }) { "a miss every roll hit" }
        check(count == MULTIPLIER) { "rolls $count, expected $MULTIPLIER" }
        count = 0
        check(PetRolls.anyHit(MULTIPLIER) { ++count == HIT_ON }) { "no hit" }
        check(count == HIT_ON) { "rolls $count after a hit on roll $HIT_ON" }
        count = 0
        PetRolls.anyHit(0) { count++; false }
        check(count == 1) { "a 0x multiplier still rolls once: $count" }
    }

    /** A forced hit on every roll at 100x: exactly one pet, and the 99 later rolls never ran. */
    @Test
    fun GameTestState.`a 100x kill with every roll a hit gives exactly one pet`() =
        runGameTest(Pets::class) {
            repeat(MULTIPLIER) { random.next = 0 }
            killKbd(cacheTypes)
            check(obtainedPets(cacheTypes) == 1) { "pets obtained: ${obtainedPets(cacheTypes)}" }
            check(random.pending) { "every queued roll was used: the rolls didn't stop at the first hit" }
            random.clearQueued()
        }

    /** A forced miss on every roll at 100x: all 100 rolls run (the queue drains), no pet. */
    @Test
    fun GameTestState.`a 100x kill with every roll a miss rolls 100 times`() =
        runGameTest(Pets::class) {
            repeat(MULTIPLIER) { random.next = 1 }
            killKbd(cacheTypes)
            check(obtainedPets(cacheTypes) == 0) { "pets obtained: ${obtainedPets(cacheTypes)}" }
            check(!random.pending) { "fewer than $MULTIPLIER rolls ran" }
        }

    private fun GameTestScope.killKbd(types: TypeListMap) {
        allocZoneCollision(TILE)
        player.teleport(TILE)
        player.setBossDropMultiplier(MULTIPLIER)
        val kbd = spawnNpc(TILE.translate(3, 0), types.npcs.values.first { it.internalName == "king_dragon" })
        eventBus.publish(NpcKilledEvent(kbd, player))
        advance(ticks = 3)
    }

    private fun GameTestScope.obtainedPets(types: TypeListMap): Int =
        listOf("pets_obtained_1", "pets_obtained_2").sumOf { name ->
            val varp = types.varps.values.first { it.internalName == name }
            Integer.bitCount(player.vars[varp])
        }

    private companion object {
        const val MULTIPLIER = 100
        const val HIT_ON = 37
        val TILE = CoordGrid(0, 50, 50, 10, 10)
    }
}
