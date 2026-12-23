package org.rsmod.content.bosses.toolkit

import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType

/**
 * A boss's own protection prayer (our engine gives npcs none): he protects one of [styles], a player hit of that style
 * does nothing, and once [switchAfterDamage] damage has been dealt to him since his last switch he protects the style
 * of the last hit that hurt him and stops attacking for [pauseTicks] ticks. The overhead icon shows what he protects.
 *
 * Built with the Tormented Demon (Wiki: "Every 150 health lost since their last prayer swap ... they will change their
 * protection prayer to the last combat style they were damaged with, and will stop attacking for 6 ticks"); demonic
 * gorillas and the Hunllef take the same class with their own numbers. The caller owns the npc's hit modifier and
 * calls [blocks] there and [hurt] for each hit that dealt damage, [start] on spawn and [stop] when he dies or resets.
 */
public class BossPrayerSwitch(
    private val styles: List<HitType>,
    private val switchAfterDamage: Int,
    private val pauseTicks: Int,
) {
    init {
        require(styles.isNotEmpty() && HitType.Typeless !in styles) { "a prayer switch protects melee, ranged or magic" }
        require(switchAfterDamage > 0) { "switchAfterDamage must be above 0" }
        require(pauseTicks >= 0) { "pauseTicks can't be negative" }
    }

    private val protecting = java.util.IdentityHashMap<Npc, HitType>()
    private val taken = java.util.IdentityHashMap<Npc, Int>()

    /** [npc] starts protecting [style] (one of the styles). */
    public fun start(npc: Npc, style: HitType = styles.first()) {
        require(style in styles) { "$style isn't one of $styles" }
        protecting[npc] = style
        taken[npc] = 0
        showIcon(npc, style)
    }

    /** The style [npc] protects; null when he was never started. */
    public fun protecting(npc: Npc): HitType? = protecting[npc]

    /** Damage dealt to [npc] since his last switch. */
    public fun taken(npc: Npc): Int = taken[npc] ?: 0

    /** Whether [npc] protects against a hit of [type] (a typeless hit never is). */
    public fun blocks(npc: Npc, type: HitType): Boolean = type != HitType.Typeless && protecting[npc] == type

    /**
     * A hit of [type] dealt [damage] to [npc]. At [switchAfterDamage] since his last switch he protects [type] (a
     * typeless hit counts but doesn't pick a style: he keeps his prayer), pauses his attacks and the count starts again.
     * True: he switched.
     */
    public fun hurt(npc: Npc, type: HitType, damage: Int): Boolean {
        if (damage <= 0 || npc !in protecting) return false
        val total = (taken[npc] ?: 0) + damage
        if (total < switchAfterDamage) {
            taken[npc] = total
            return false
        }
        taken[npc] = 0
        if (type in styles) {
            protecting[npc] = type
            showIcon(npc, type)
        }
        npc.actionDelay = maxOf(npc.actionDelay, npc.currentMapClock + pauseTicks)
        return true
    }

    /** [npc] died or was reset: his prayer state goes. */
    public fun stop(npc: Npc) {
        protecting.remove(npc)
        taken.remove(npc)
    }

    private fun showIcon(npc: Npc, style: HitType) {
        npc.infoProtocol.setHeadIcon(HEAD_ICON_SLOT, PRAYER_HEAD_ICONS, iconIndex(style))
    }

    public companion object {
        private const val HEAD_ICON_SLOT = 0
        /** The cache's prayer overhead sprites: 0 Protect from Melee, 1 Missiles, 2 Magic. */
        private const val PRAYER_HEAD_ICONS = 440

        internal fun iconIndex(style: HitType): Int =
            when (style) {
                HitType.Melee -> 0
                HitType.Ranged -> 1
                HitType.Magic -> 2
                HitType.Typeless -> error("no icon for typeless")
            }
    }
}
