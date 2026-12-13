package org.rsmod.game.entity.util

import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList

public class ShuffledPlayerList(private val playerList: PlayerList) : Iterable<Player> {
    private val shuffledSlots = IntArray(playerList.capacity) { it }

    /**
     * Reorders the slots (Fisher-Yates). [pick] is given a size n and returns an index in
     * `0 until n`, from the caller's seeded random (engine/game does not depend on api/random).
     * Its value is taken mod n: tests bind a FixedRandom whose one value can exceed a small n.
     */
    public fun shuffle(pick: (Int) -> Int) {
        for (i in shuffledSlots.lastIndex downTo 1) {
            val j = Math.floorMod(pick(i + 1), i + 1)
            val held = shuffledSlots[i]
            shuffledSlots[i] = shuffledSlots[j]
            shuffledSlots[j] = held
        }
    }

    override fun iterator(): Iterator<Player> = ShuffledListIterator()

    private inner class ShuffledListIterator : Iterator<Player> {
        private var cursor = 0

        override fun hasNext(): Boolean {
            while (cursor < shuffledSlots.size) {
                val slot = shuffledSlots[cursor]
                val entry = playerList[slot]
                if (entry != null) {
                    return true
                }
                cursor++
            }
            return false
        }

        override fun next(): Player {
            val slot = shuffledSlots[cursor++]
            val entry = playerList[slot]
            return checkNotNull(entry)
        }
    }
}
