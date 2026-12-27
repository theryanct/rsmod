package org.rsmod.content.quests.playthrough

import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.poison.isVenomed
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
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

/**
 * Brews and super restores as a player drinks them (Wiki Dragon Slayer II, Part V: "Saradomin brews and super restores in
 * a ratio of 3 brews to 1 super restore"): a [brew] dose where food would be eaten, and after every [perRestore] of them a
 * [restore] dose at the next free tick (the brews' drain back). Doses by their objs, `1dose<name>` to `4dose<name>`, the
 * fewest first.
 */
internal class Brews(val brew: String = "potionofsaradomin", val restore: String = "2restore", val perRestore: Int = 3) {
    fun doses(name: String): List<String> = (1..4).map { "${it}dose$name" }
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
 * kept on, and a dose drunk when little is left. All by the real clicks. Health, prayer, food and potions are never refilled,
 * also not between two fights of the same [RealFight]; arrows, runes and charges never run out ([EndlessSupplies]). The player
 * dying fails the test, with the numbers of both sides; a player who can't fight fails it as a [TestSetupError].
 */
internal class RealFight(
    private val scope: GameTestScope,
    private val food: String = "shark",
    private val tick: () -> Unit = { scope.advance() },
    /** Clicks Attack on him. */
    private val attack: (Npc) -> Unit = { npc -> scope.clickAttack(npc) },
    /** Fights with bare fists, on purpose. */
    private val unarmed: Boolean = false,
    /** He can't be hit just now, by a rule of his own ([FightWatch]). */
    private val safe: (Npc) -> Boolean = { false },
    /**
     * What a player does of their own each tick against [Npc]'s fight, by real clicks (stepping off acid, turning on a
     * minion); true: it holds up the Attack click on him this tick, as eating does.
     */
    private val react: (Npc) -> Boolean = { false },
    /** Eats below this many hitpoints; null: below half the maximum (every fight but those that pass one). */
    private val eatBelow: Int? = null,
    /** Opt-in: eats below this many hitpoints this tick against [Npc] (a blast to come); null from it: [eatBelow]'s rule. */
    private val eatBelowNow: ((Npc) -> Int?)? = null,
    /** A venom cure ("antivenom+": its 1- to 4-dose objs), drunk by the inventory click when venomed; null: none. */
    private val venomCure: String? = null,
    /**
     * Opt-in: the protection prayer to keep on this tick against [Npc] (by the same clicks), in place of [fight]'s `pray`;
     * null from it: `pray`. Not given: `pray` the whole fight.
     */
    private val prayFor: ((Npc) -> String?)? = null,
    /** Opt-in: prayers kept on beside the protection prayer, by the same clicks (Piety); none by default. */
    private val alsoPray: List<String> = emptyList(),
    /** The prayer kept on this tick, from the one chosen above (a swap the strategy calls for, e.g. once a mage is up). */
    private val prayNow: (String) -> String = { it },
    /** Opt-in: brews drunk before [food] is eaten, and super restores between them ([Brews]); null: food only. */
    private val brews: Brews? = null,
    /**
     * Opt-in: another potion's dose due now (an antifire, an antipoison, a boost), drunk by the same click at a tick no
     * bite or dose of this fight's holds up (the 3 ticks between doses are shared); null from it: none due.
     */
    private val potions: (() -> String?)? = null,
    /** What led up to it, for a failure (last: callers pass it as a trailing lambda). */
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
    /** Venom cure doses drunk ([venomCure]). */
    var cures = 0
        private set
    // The running fight's hits and eat or drink clicks, shown only if the player dies ([DeathTrace]).
    private var trace: DeathTrace? = null

    /** Brew and super restore doses drunk ([brews]); a restore is due after every [Brews.perRestore] brews. */
    var brewed = 0
        private set
    var restored = 0
        private set
    private var restoreDue = false
    private var busyUntil = 0
    private var packed = false
    private var neverAttacked = false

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
        val hurt =
            FightWatch.over(scope, npc, runes = true, safe = safe) { watch ->
                if (!harmless) checkPacked(npc, pray)
                watch.check(unarmed)
                val trace = DeathTrace(player).also { it.install() }
                this.trace = trace
                try {
                    fought(npc, pray, maxTicks, over, watch)
                } finally {
                    trace.uninstall()
                    this.trace = null
                    val above = watch.hits.count { it > 0 }
                    println("FOUGHT ${npc.type.internalName}: he attacked ${watch.hits.size} times, $above above 0, highest ${watch.hits.maxOrNull()}; $watch")
                    attacked += watch.hits.size
                    neverAttacked = watch.hits.isEmpty()
                }
            }
        check(harmless || !neverAttacked) {
            "${npc.type.internalName} never attacked: $result; he ended at ${npc.coords} (spawned at ${npc.spawnCoords}), the player at " +
                "${player.coords}\n${story()}"
        }
        return hurt
    }

    /** Food and prayer for the first fight; a later one is fought with what is left. */
    private fun checkPacked(npc: Npc, pray: String?) {
        if (packed) return
        packed = true
        val name = npc.type.internalName
        if (!holds(food)) throw TestSetupError("no $food in the inventory against $name")
        if (pray == null) return
        val level = prayer(pray).second.level
        if (player.statBase(stats.prayer) < level) throw TestSetupError("$pray needs level $level Prayer, the player has ${player.statBase(stats.prayer)}")
        if (player.stat(stats.prayer) == 0 && potion() == null) throw TestSetupError("$pray without prayer points or potions against $name")
    }

    private fun fought(npc: Npc, pray: String?, maxTicks: Int, over: (Npc) -> Boolean, watch: FightWatch): Int {
        val name = npc.type.internalName
        val full = npc.hitpoints
        val lostBefore = lost
        val start = ticks
        val prayedBefore = prayed
        fun state() = "$name has ${npc.hitpoints} of $full left; player at ${player.coords} with ${player.hitpoints}, he at ${npc.coords}; $watch; he attacked ${watch.hits.size} times; $result\n${story()}"
        attack(npc)
        while (npc.isSlotAssigned && !over(npc)) {
            val before = player.hitpoints
            val praying = if (pray != null) prayNow(prayFor?.invoke(npc) ?: pray) else null
            if (praying != null) keepPraying(praying)
            for (extra in alsoPray) keepOn(extra)
            watch.refill()
            tick()
            ticks++
            trace?.ticked()
            val now = player.hitpoints
            lost += maxOf(0, before - now)
            lowest = minOf(lowest, now)
            check(now > 0) { "the player died: ${state()}; $trace" }
            if (ticks - start > maxTicks) watch.checkLost()
            check(ticks - start <= maxTicks) { "not over after $maxTicks ticks: ${state()}" }
            val reacting = npc.isSlotAssigned && npc.hitpoints > 0 && react(npc)
            watch.ticked(busy = ticks < busyUntil || reacting)
            watch.checkStyle()
            val below = eatBelowNow?.invoke(npc) ?: eatBelow
            val hungry = if (below != null) now < below else now * 2 < player.baseHitpointsLvl
            val brew = brews?.let { b -> b.doses(b.brew).firstOrNull(::holds) }
            val restore = brews?.let { b -> b.doses(b.restore).firstOrNull(::holds) }
            if (restoreDue && ticks >= busyUntil && restore != null) {
                held(restore, "Drink")
                restoreDue = false
                restored++
                busyUntil = ticks + BUSY
            } else if (hungry && ticks >= busyUntil && brew != null) {
                held(brew, "Drink")
                brewed++
                if (brewed % checkNotNull(brews).perRestore == 0) restoreDue = true
                busyUntil = ticks + BUSY
            } else if (hungry && ticks >= busyUntil && holds(food)) {
                held(food, "Eat")
                eaten++
                busyUntil = ticks + BUSY
            }
            if (venomCure != null && player.isVenomed && ticks >= busyUntil) {
                val cure = (1..4).map { "$venomCure$it" }.firstOrNull(::holds)
                if (cure != null) {
                    held(cure, "Drink")
                    cures++
                    busyUntil = ticks + BUSY
                }
            }
            if (potions != null && ticks >= busyUntil) {
                val dose = potions.invoke()
                if (dose != null) {
                    held(dose, "Drink")
                    busyUntil = ticks + BUSY
                }
            }
            if (!reacting && npc.isSlotAssigned && npc.hitpoints > 0 && player.interaction == null && !player.isDelayed) attack(npc)
        }
        check(over(npc)) { "he left: ${state()}" }
        check(pray == null || prayed > prayedBefore) { "$pray was never on: ${state()}" }
        return lost - lostBefore
    }

    /** Keeps [name] on with clicks on the prayer tab, and drinks a dose when less than a third of the points is left. */
    private fun keepPraying(name: String) {
        if (player.stat(stats.prayer) * 3 < player.statBase(stats.prayer) && ticks >= busyUntil) {
            val potion = potion()
            if (potion != null) {
                held(potion, "Drink")
                doses++
                // A super restore for prayer brings the other stats back too: counted as one ([restored]), and the
                // restore the brews were waiting for is drunk.
                if (brews != null && potion in brews.doses(brews.restore)) {
                    restored++
                    restoreDue = false
                }
                busyUntil = ticks + BUSY
            }
        }
        val (button, prayer) = prayer(name)
        if (player.vars[prayer.enabled] != 0) {
            prayed++
        } else if (player.stat(stats.prayer) > 0) {
            scope.eventBus.publish(IfOverlayButton(player, button, -1, null, IfButtonOp.Op1))
        }
    }

    /** Clicks [name] on when it is off and there are points ([alsoPray]). */
    private fun keepOn(name: String) {
        val (button, prayer) = prayer(name)
        if (player.vars[prayer.enabled] == 0 && player.stat(stats.prayer) > 0) {
            scope.eventBus.publish(IfOverlayButton(player, button, -1, null, IfButtonOp.Op1))
        }
    }

    /** A prayer potion's dose, else (with [brews]) a super restore's: it restores prayer too (HerbloreData). */
    private fun potion(): String? =
        (1..4).map { "${it}doseprayerrestore" }.firstOrNull(::holds) ?: brews?.let { b -> b.doses(b.restore).firstOrNull(::holds) }

    /** The prayer tab's button for [name], and the prayer. */
    private fun prayer(name: String) =
        checkNotNull(ChildInjectorProbe.prayers) { "no prayers in this world" }
            .prayerComponents
            .entries
            .first { it.value.enabled.internalName in setOf(name, "prayer_" + name.replace("_", "")) }
            .toPair()

    fun obj(name: String): UnpackedObjType = scope.objTypes.types.getValue(PlaythroughNames.obj(name))

    fun holds(name: String): Boolean = player.inv.count(obj(name)) > 0

    /** The inventory click on [name]'s [op] ("Drop" is the client's own when the item has none). */
    fun held(name: String, op: String) {
        val type = obj(name)
        if (op != "Eat" && op != "Drink") {
            click(name, type, op)
            return
        }
        val before = player.inv.count(type)
        // The click first: a null trace (outside a fight) must still eat or drink.
        val taken = click(name, type, op)
        trace?.attempted(name, taken, before) { player.inv.count(type) }
    }

    /** The held op's click on [name]; true if anything took it (else it fails). */
    private fun click(name: String, type: UnpackedObjType, op: String): Boolean {
        val slot = player.inv.indices.first { player.inv[it]?.id == type.id }
        var index = type.iop.indexOfFirst { it.equals(op, ignoreCase = true) }
        if (index < 0 && op == "Drop" && type.iop.getOrNull(4) == null) index = 4
        check(index in 0..4) { "$name has no $op (${type.iop.toList()})" }
        check(scope.eventBus.publish(IfOverlayButton(player, components.inv_items, slot, type, HELD_OPS[index]))) {
            "nothing handles $op on $name"
        }
        return true
    }

    private companion object {
        const val MAX_TICKS = 1000

        /** Ticks between two bites or doses. */
        const val BUSY = 3

        /** The client's inventory buttons for an item's ops 1 to 5. */
        val HELD_OPS = listOf(IfButtonOp.Op2, IfButtonOp.Op3, IfButtonOp.Op4, IfButtonOp.Op6, IfButtonOp.Op7)
    }
}

/** Clicks Attack on [npc], by the slot of its Attack option. */
internal fun GameTestScope.clickAttack(npc: Npc) {
    when (val slot = npc.visType.op.toList().indexOfFirst { it.equals("Attack", ignoreCase = true) } + 1) {
        1 -> player.opNpc1(npc)
        2 -> player.opNpc2(npc)
        3 -> player.opNpc3(npc)
        4 -> player.opNpc4(npc)
        5 -> player.opNpc5(npc)
        else -> error("${npc.visType.internalName} has no Attack (slot $slot of ${npc.visType.op.toList()})")
    }
}
