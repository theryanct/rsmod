package org.rsmod.content.quests.playthrough

import org.rsmod.api.config.refs.stats
import org.rsmod.game.type.stat.StatType

/**
 * The player's combat levels in a test fight. Every fight must choose them, so none has a default
 * here: leaving one out doesn't compile, and the compiler names it. Not a data class: `copy` would
 * fill in the rest.
 */
class CombatStats(
    val attack: Int,
    val strength: Int,
    val defence: Int,
    val hitpoints: Int,
    val ranged: Int,
    val magic: Int,
    val prayer: Int,
) {
    init {
        requireLevel("attack", attack)
        requireLevel("strength", strength)
        requireLevel("defence", defence)
        requireLevel("hitpoints", hitpoints, lowest = 10)
        requireLevel("ranged", ranged)
        requireLevel("magic", magic)
        requireLevel("prayer", prayer)
    }

    val levels: List<Pair<StatType, Int>>
        get() =
            listOf(
                stats.attack to attack,
                stats.strength to strength,
                stats.defence to defence,
                stats.hitpoints to hitpoints,
                stats.ranged to ranged,
                stats.magic to magic,
                stats.prayer to prayer,
            )

    override fun toString(): String =
        "attack $attack, strength $strength, defence $defence, hitpoints $hitpoints, ranged $ranged, magic $magic, prayer $prayer"

    companion object {
        /** A player in the early quests. 43 prayer: the protection prayers. */
        val LOW = CombatStats(attack = 40, strength = 40, defence = 40, hitpoints = 40, ranged = 40, magic = 40, prayer = 43)
        val MEDIUM = CombatStats(attack = 70, strength = 70, defence = 70, hitpoints = 70, ranged = 70, magic = 70, prayer = 70)
        val END_GAME = CombatStats(attack = 99, strength = 99, defence = 99, hitpoints = 99, ranged = 99, magic = 99, prayer = 99)

        private fun requireLevel(name: String, level: Int, lowest: Int = 1) =
            require(level in lowest..99) { "$name must be $lowest to 99, not $level" }
    }
}
