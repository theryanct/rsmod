package org.rsmod.content.quests.playthrough.fake

import org.rsmod.api.random.GameRandom

/**
 * Stand-ins named like the engine classes the test world's pin allow-list recognises by simple name
 * (StrictPinIsolationTest): an npc wander roll and a player-phase roll, each under a `GameCycle`.
 */
class GameCycle {
    fun <T> tick(block: () -> T): T = block()
}

class NpcWanderModeProcessor {
    fun roll(random: GameRandom): Int = random.of(0, 20)
}

class PlayerMainProcess {
    fun roll(random: GameRandom, bound: Int = 200): Int = random.of(bound)
}
