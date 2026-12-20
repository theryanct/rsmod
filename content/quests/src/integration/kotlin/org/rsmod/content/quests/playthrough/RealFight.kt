package org.rsmod.content.quests.playthrough

import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.UnpackedObjType

/**
 * What a player takes into a fight he should win: [gear] with its levels and kind of food, [food] more of it, [restores]
 * prayer potions, and the protection prayer he keeps on. [drained]: the quest takes his prayer points on the way there.
 * [arrows]: more of the set's ammo than its own [CombatGear.AMMO], for a long fight; nobody picks any up again.
 * [why]: where that comes from, the Wiki or our own estimate.
 */
internal class FightKit(
    val gear: CombatGear,
    val why: String,
    val food: Int,
    val pray: String? = null,
    val restores: Int = 0,
    val drained: Boolean = false,
    val arrows: Int = 0,
) {
    init {
        require(why.length > 12) { "say where the setup comes from" }
        require(pray == null || restores > 0) { "a prayer that is kept on needs potions" }
        require(gear.spell == null) { "$gear: these fights are fought with Attack, which casts nothing" }
    }

    /** Sets the levels, puts the gear on and packs the rest. [weapon]: the quest's own, already carried. */
    fun PlaythroughBuilder.pack(weapon: String? = null) {
        if (arrows > 0) give(checkNotNull(gear.ammo) { "$gear shoots nothing" }, arrows)
        putOn(gear, weapon = weapon)
        if (food > 0) give(gear.food, food)
        if (restores > 0) give("4doseprayerrestore", restores)
    }

    override fun toString(): String = "$gear${if (pray != null) " with $pray" else ""} ($why)"
}

/** How a won fight went, over all the bosses fought with the same food. */
internal class Fought(
    val ticks: Int,
    val attacked: Int,
    val lost: Int,
    val lowest: Int,
    val eaten: Int,
    val doses: Int,
    val prayed: Int,
) {
    override fun toString(): String =
        "$ticks ticks, attacked $attacked times, lost $lost health (lowest $lowest), ate $eaten, drank $doses doses, prayed for $prayed ticks"
}

/**
 * A fight as a player fights it: Attack is clicked, again whenever it stops; food is eaten below half health; a prayer is
 * kept on, and a dose drunk when little is left. All by the real clicks, and nothing is ever refilled, also not between two
 * fights of the same [RealFight]. The player dying fails the test.
 */
internal class RealFight(
    private val scope: GameTestScope,
    private val food: String = "shark",
    private val tick: () -> Unit = { scope.advance() },
    /** Clicks Attack on him. */
    private val attack: (Npc) -> Unit = { npc -> scope.clickAttack(npc) },
    /** What led up to it, for a failure. */
    private val story: () -> String = { "" },
) {
    private val player
        get() = scope.player

    private var ticks = 0
    private var attacked = 0
    private var lost = 0
    private var lowest = Int.MAX_VALUE
    private var eaten = 0
    private var doses = 0
    private var prayed = 0
    private var busyUntil = 0

    val result: Fought
        get() = Fought(ticks, attacked, lost, lowest, eaten, doses, prayed)

    /**
     * Fights [npc] until [over], by default his death; the health lost meanwhile (what food gave back in the same tick aside).
     * Fails if he never attacked the player (a miss and a blocked attack count), unless he is [harmless].
     */
    fun fight(
        npc: Npc,
        pray: String? = null,
        maxTicks: Int = MAX_TICKS,
        harmless: Boolean = false,
        over: (Npc) -> Boolean = { it.hitpoints <= 0 },
    ): Int {
        val previous = CombatHooks.listener
        val counter = AttackCounter(npc, previous)
        CombatHooks.listener = counter
        val hurt =
            try {
                fought(npc, pray, maxTicks, over)
            } finally {
                CombatHooks.listener = previous
                val above = counter.hits.count { it > 0 }
                println("FOUGHT ${npc.type.internalName}: he attacked ${counter.hits.size} times, $above above 0, highest ${counter.hits.maxOrNull()}")
                println("DEALT ${npc.type.internalName}: ${counter.dealt()}")
            }
        check(harmless || counter.hits.isNotEmpty()) { "${npc.type.internalName} never attacked: $result\n${story()}" }
        return hurt
    }

    /** Keeps the damage of [npc]'s hits at the player, also those for 0, and passes everything on to [next]. */
    private inner class AttackCounter(private val npc: Npc, private val next: CombatListener?) : CombatListener {
        val hits = ArrayList<Int>()

        /** The other way round: the player's attacks, their accuracy rolls and their damage, to tell a weak set from an idle player. */
        private var swung = 0
        private val rolls = ArrayList<Boolean>()
        private val damage = ArrayList<Int>()

        fun dealt(): String =
            "the player attacked $swung times, ${rolls.count { it }} of ${rolls.size} rolls hit, ${damage.sum()} damage in all, highest ${damage.maxOrNull()}"

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            next?.hitQueued(target, hit, delay)
            if (target === player && hit.isFromNpc && hit.hitmark.npcSlot == npc.slotId) {
                hits += hit.damage
                attacked++
            }
            if (target === npc) damage += hit.damage
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
            next?.accuracy(source, target, style, success)
            if (source === player && target === npc) rolls += success
        }

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
            next?.maxHit(source, target, style, max)
        }

        override fun attackDelay(player: Player, cycles: Int) {
            next?.attackDelay(player, cycles)
            if (player === this@RealFight.player) swung++
        }

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
            next?.special(source, name, trigger)
        }
    }

    private fun fought(npc: Npc, pray: String?, maxTicks: Int, over: (Npc) -> Boolean): Int {
        val name = npc.type.internalName
        val full = npc.hitpoints
        val lostBefore = lost
        val start = ticks
        val prayedBefore = prayed
        fun state() = "$name has ${npc.hitpoints} of $full left; player at ${player.coords} with ${player.hitpoints}, he at ${npc.coords}; $result\n${story()}"
        attack(npc)
        while (npc.isSlotAssigned && !over(npc)) {
            val before = player.hitpoints
            if (pray != null) keepPraying(pray)
            tick()
            ticks++
            val now = player.hitpoints
            lost += maxOf(0, before - now)
            lowest = minOf(lowest, now)
            check(now > 0) { "the player died: ${state()}" }
            check(ticks - start <= maxTicks) { "not over after $maxTicks ticks: ${state()}" }
            if (now * 2 < player.baseHitpointsLvl && ticks >= busyUntil && holds(food)) {
                held(food, "Eat")
                eaten++
                busyUntil = ticks + BUSY
            }
            if (npc.isSlotAssigned && npc.hitpoints > 0 && player.interaction == null && !player.isDelayed) attack(npc)
        }
        check(over(npc)) { "he left: ${state()}" }
        check(pray == null || prayed > prayedBefore) { "$pray was never on: ${state()}" }
        return lost - lostBefore
    }

    /** Keeps [name] on with clicks on the prayer tab, and drinks a dose when less than a third of the points is left. */
    private fun keepPraying(name: String) {
        if (player.stat(stats.prayer) * 3 < player.statBase(stats.prayer) && ticks >= busyUntil) {
            val potion = (1..4).map { "${it}doseprayerrestore" }.firstOrNull(::holds)
            if (potion != null) {
                held(potion, "Drink")
                doses++
                busyUntil = ticks + BUSY
            }
        }
        val prayers = checkNotNull(ChildInjectorProbe.prayers) { "no prayers in this world" }.prayerComponents
        val (button, prayer) =
            prayers.entries.first { it.value.enabled.internalName in setOf(name, "prayer_" + name.replace("_", "")) }
        if (player.vars[prayer.enabled] != 0) {
            prayed++
        } else if (player.stat(stats.prayer) > 0) {
            scope.eventBus.publish(IfOverlayButton(player, button, -1, null, IfButtonOp.Op1))
        }
    }

    fun obj(name: String): UnpackedObjType = scope.objTypes.types.getValue(PlaythroughNames.obj(name))

    fun holds(name: String): Boolean = player.inv.count(obj(name)) > 0

    /** The inventory click on [name]'s [op] ("Drop" is the client's own when the item has none). */
    fun held(name: String, op: String) {
        val type = obj(name)
        val slot = player.inv.indices.first { player.inv[it]?.id == type.id }
        var index = type.iop.indexOfFirst { it.equals(op, ignoreCase = true) }
        if (index < 0 && op == "Drop" && type.iop.getOrNull(4) == null) index = 4
        check(index in 0..4) { "$name has no $op (${type.iop.toList()})" }
        check(scope.eventBus.publish(IfOverlayButton(player, components.inv_items, slot, type, HELD_OPS[index]))) {
            "nothing handles $op on $name"
        }
    }

    private companion object {
        const val MAX_TICKS = 1000

        /** Ticks between two bites or doses. */
        const val BUSY = 3

        /** The client's inventory buttons for an item's ops 1 to 5. */
        val HELD_OPS = listOf(IfButtonOp.Op2, IfButtonOp.Op3, IfButtonOp.Op4, IfButtonOp.Op6, IfButtonOp.Op7)

        fun GameTestScope.clickAttack(npc: Npc) {
            when (val slot = npc.visType.op.toList().indexOfFirst { it.equals("Attack", ignoreCase = true) } + 1) {
                1 -> player.opNpc1(npc)
                2 -> player.opNpc2(npc)
                3 -> player.opNpc3(npc)
                4 -> player.opNpc4(npc)
                5 -> player.opNpc5(npc)
                else -> error("${npc.visType.internalName} has no Attack (slot $slot of ${npc.visType.op.toList()})")
            }
        }
    }
}
