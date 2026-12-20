package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType

/** Every hit a finale boss has sent at the player ([all]) and every hit sent at an npc ([atNpcs]), in order, misses (0) included. */
internal class FinaleHits : CombatListener {
    val all = ArrayList<Hit>()
    val atNpcs = ArrayList<Hit>()

    /** The style ("melee", "ranged", "magic") of every player attack on an npc that landed, whatever damage was left of it. */
    val landedAtNpcs = ArrayList<String>()

    /** The specials the bosses have started, as "<spec key>:<name>". */
    val specials = ArrayList<String>()

    private val swings = HashSet<Pair<String?, Int>>()

    /** The max hits the game worked out for [npc]'s melee swings at the player. */
    fun meleeMax(npc: String): Set<Int> = swings.filter { it.first == npc }.map { it.second }.toSet()

    fun of(type: HitType): List<Int> = all.filter { it.type == type }.map { it.damage }

    override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
        if (target is Player && hit.isFromNpc) all += hit
        if (target is Npc) atNpcs += hit
    }

    override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
        if (success && source is Player && target is Npc) landedAtNpcs += style
    }

    override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
        if (source is Npc && target is Player && style == "melee") swings += source.type.internalName to max
    }

    override fun attackDelay(player: Player, cycles: Int) = Unit

    override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
        specials += name
    }

    companion object {
        /** Runs [test], a whole playthrough, with its hits recorded. */
        fun recorded(test: (FinaleHits) -> Unit) {
            val hits = FinaleHits()
            val previous = CombatHooks.listener
            CombatHooks.listener = hits
            try {
                test(hits)
            } finally {
                CombatHooks.listener = previous
            }
        }

        private val RESTORED by lazy { listOf(stats.hitpoints, stats.attack, stats.strength, stats.defence) }

        /** Stands in for food and restore potions: a boss stops fighting a player at 0 hitpoints. */
        fun Player.restored() {
            for (stat in RESTORED) statMap.setCurrentLevel(stat, 99.toByte())
        }

        /** [ticks] ticks of standing there, restored at each. */
        fun PlaythroughBuilder.endure(ticks: Int) {
            repeat(ticks) { server("restore") { it.restored() } }
        }

        /**
         * Beats [npc] with the whip against a boss that fights back to the end. [heard]: a line of the chat
         * its death opens. [hurts]: how often it must at least have hurt the player.
         */
        fun PlaythroughBuilder.beat(npc: String, maxTicks: Int, heard: String? = null, hurts: Int = 3) {
            var hurt = 0
            fightUntil(npc, "it dies", CombatStats.END_GAME, at = RfdFinale.BOSS_POST, maxTicks = maxTicks, spawned = true, then = emptyList()) { player, boss ->
                if (player.hitpoints < 99) hurt++
                player.restored()
                boss.hitpoints <= 0 || !boss.isSlotAssigned
            }
            if (heard != null) expectHeard(heard)
            server("it fought back") { assertTrue(hurt >= hurts, "$npc hurt the player $hurt times") }
        }
    }
}
