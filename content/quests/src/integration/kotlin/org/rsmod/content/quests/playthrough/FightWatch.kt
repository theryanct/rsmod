package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.rsmod.api.combat.commons.ranged.RangedAmmunition
import org.rsmod.api.config.refs.categories
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.isValidTarget
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.quiver
import org.rsmod.api.player.righthand
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.obj.Wearpos

/**
 * The test sent the player into a fight they can't fight: no weapon, the wrong arrows, out of reach. Never a lost fight:
 * only the boss, or levels too low for him, may win one (Ryan 2026-12-20). [gameFault]: the setup looks right and the game
 * may be what is broken (a boss nothing hurts, a player next to him who doesn't attack), so it says so.
 */
internal class TestSetupError(reason: String, gameFault: Boolean = false) :
    AssertionError("${if (gameFault) LABEL_OR_GAME else LABEL}: $reason") {
    companion object {
        const val LABEL = "TEST SETUP ERROR"
        const val LABEL_OR_GAME = "$LABEL, or a game fault"
    }
}

/**
 * What the player fights with never runs out: [refill] fills up the ammo worn, thrown weapons, the weapon's charges and,
 * with [runes], the runes carried. Nothing the player doesn't have is given, and a weapon a boss knocks away stays away.
 * [restore] puts back the counts from before, so a later step that needs some of them still finds out what is missing.
 */
internal class EndlessSupplies(private val scope: GameTestScope, private val runes: Boolean) {
    private val player
        get() = scope.player

    private val weapon: InvObj? = player.righthand

    /** Per slot, what was there before its first refill. */
    private val wornBefore = HashMap<Int, InvObj>()
    private val invBefore = HashMap<Int, InvObj>()

    /** Each slot that was filled up gets its count from before back, if it still holds the same thing. */
    fun restore() {
        restore(player.worn, wornBefore)
        restore(player.inv, invBefore)
    }

    private fun restore(inv: Inventory, before: Map<Int, InvObj>) {
        for ((slot, obj) in before) {
            val now = inv[slot] ?: continue
            if (now.id == obj.id) inv[slot] = now.copy(count = obj.count)
        }
    }

    fun refill() {
        fill(player.worn, Wearpos.Quiver.slot)
        val held = player.righthand
        if (held != null && scope.objTypes[held].isCategoryType(categories.throwing_weapon)) fill(player.worn, Wearpos.RightHand.slot)
        if (held != null && weapon != null && held.id == weapon.id && held.vars != weapon.vars) {
            player.worn[Wearpos.RightHand.slot] = held.copy(vars = weapon.vars)
        }
        if (!runes) return
        for (slot in player.inv.indices) {
            val obj = player.inv[slot] ?: continue
            if (scope.objTypes[obj].isCategoryType(categories.rune)) fill(player.inv, slot)
        }
    }

    private fun fill(inv: Inventory, slot: Int) {
        val obj = inv[slot] ?: return
        if (obj.count < PLENTY && scope.objTypes[obj].isStackable) {
            val before = if (inv === player.worn) wornBefore else invBefore
            if (before[slot]?.id != obj.id) before[slot] = obj
            inv[slot] = obj.copy(count = PLENTY)
        }
    }

    companion object {
        /** More than one tick can use up. */
        const val PLENTY = 1000
    }
}

/**
 * Watches the player fight [npc]: keeps their supplies up, counts what both sides do, and stops the test with a
 * [TestSetupError] as soon as the player stands there without attacking while nothing keeps them from it. [runes]: see
 * [EndlessSupplies]. [safe]: he can't be hit just now, by a rule of his own (asleep, in the air, immune for a while); a boss who
 * is hidden, delayed, can't be a target or shows no Attack is known as such without it. Passes everything on to [next].
 */
internal class FightWatch(
    private val scope: GameTestScope,
    var npc: Npc,
    private val next: CombatListener?,
    runes: Boolean,
    private val safe: (Npc) -> Boolean = { false },
) : CombatListener {
    private val player
        get() = scope.player

    internal val supplies = EndlessSupplies(scope, runes)

    /** The damage of his hits at the player, also those for 0. */
    val hits = ArrayList<Int>()

    private val rolls = ArrayList<Boolean>()
    /** Accuracy rolls that succeeded while he could be hit, so without the misses, and the ticks since the first of them. */
    private var landed = 0
    private var sinceLanded = 0
    private val damage = ArrayList<Int>()
    private val heard = ArrayDeque<String>()

    private var attacked = false
    /** Ticks since the player's last attack in which they could have attacked; [idle]: those in which nobody moved either. */
    private var quiet = 0
    private var idle = 0
    private var playerAt = player.coords
    private var npcAt = npc.coords

    /** The player's side of the fight, in numbers. */
    override fun toString(): String {
        val landed = rolls.count { it }
        val chance = if (rolls.isEmpty()) "" else " (${landed * 100 / rolls.size}%)"
        return "the player attacked ${rolls.size} times, hit $landed$chance, ${damage.sum()} damage, highest ${damage.maxOrNull() ?: 0}"
    }

    /** Before the first click: can the player fight him at all? [unarmed]: with bare fists, on purpose. */
    fun check(unarmed: Boolean) {
        supplies.refill()
        if (!unarmed && player.righthand == null) throw TestSetupError("no weapon in hand against ${name()}")
        val ammo = ammoTrouble()
        if (ammo != null) throw TestSetupError("$ammo (against ${name()})")
        if (!hasAttack()) throw TestSetupError("${name()} has no Attack option (${npc.visType.op.toList()})")
        val slayer = npc.visType.param(params.slayer_levelrequire)
        if (player.statBase(stats.slayer) < slayer) throw TestSetupError("${name()} needs level $slayer Slayer")
    }

    /** Before each tick. */
    fun refill() = supplies.refill()

    /** After each tick. [busy]: the player ate or drank, which holds up an attack. */
    fun ticked(busy: Boolean) {
        for (message in scope.client.filterIsInstance<MessageGame>()) {
            heard += message.message
            if (heard.size > HEARD) heard.removeFirst()
        }
        val hittable = npc.isValidTarget() && hasAttack() && !safe(npc)
        val still = player.coords == playerAt && npc.coords == npcAt
        playerAt = player.coords
        npcAt = npc.coords
        if (attacked) {
            quiet = 0
            idle = 0
        } else if (!busy && !player.isDelayed && !player.isFrozen() && hittable) {
            quiet++
            if (still) idle++
        }
        attacked = false
        if (landed > 0 && hittable) sinceLanded++
        if (idle >= PATIENCE) {
            val (why, gameFault) = why()
            throw TestSetupError("the player hasn't attacked ${name()} for $idle ticks: $why; $this", gameFault)
        }
    }

    /**
     * Every hit that landed did nothing, for longer than a phase in which he is immune: he can't be hurt with this. The
     * weapon may be the wrong one, or the game may hurt him wrongly.
     */
    fun checkStyle() {
        if (damage.sum() == 0 && landed >= BLOCKED && sinceLanded >= BLOCKED_TICKS) {
            throw TestSetupError("${name()} takes no damage from ${weapon()}: the wrong weapon or style; $this", gameFault = true)
        }
    }

    /**
     * The fight is not over in time: an error of the setup when the player wasn't fighting at all any more. Not called for a
     * player who died: that is a lost fight, whatever he was doing.
     */
    fun checkLost() {
        if (quiet >= LONG_QUIET) {
            val (why, gameFault) = why()
            throw TestSetupError("the player hadn't attacked ${name()} for $quiet ticks: $why; $this", gameFault)
        }
    }

    /** Why the player doesn't attack; true: nothing in the setup explains it, so the game may be at fault. */
    private fun why(): Pair<String, Boolean> {
        val distance = npc.coords.chebyshevDistance(player.coords)
        val ammo = ammoTrouble()
        val (reason, gameFault) =
            when {
                player.righthand == null -> "no weapon in hand" to false
                ammo != null -> ammo to false
                !hasAttack() -> "he has no Attack option (${npc.visType.op.toList()})" to false
                distance > npc.size -> "can't reach him with ${weapon()}, $distance tiles away (player at ${player.coords}, he at ${npc.coords})" to false
                else -> "standing next to him with ${weapon()}" to true
            }
        return "$reason; last messages: ${heard.toList()}" to gameFault
    }

    /** What the game has against the ammo worn with this weapon, by its own rule; null: it shoots, or needs none. */
    private fun ammoTrouble(): String? {
        val weapon = player.righthand ?: return null
        val ammo = player.quiver
        if (RangedAmmunition.attemptAmmoUsage(player, scope.objTypes[weapon], scope.objTypes.getOrNull(ammo))) return null
        val worn = if (ammo == null) "no ammo" else "the wrong ammo, ${scope.objTypes[ammo].internalName},"
        return "$worn for ${weapon()}"
    }

    /** An npc without any option of its own shows each player a form of their own, which the click looks up. */
    private fun hasAttack(): Boolean =
        npc.visType.op.all { it == null } || npc.visType.op.any { it.equals("Attack", ignoreCase = true) }

    private fun weapon(): String = player.righthand?.let { scope.objTypes[it].internalName } ?: "bare fists"

    private fun name(): String = npc.type.internalName.orEmpty()

    override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
        next?.hitQueued(target, hit, delay)
        if (target === player && hit.isFromNpc && hit.hitmark.npcSlot == npc.slotId) hits += hit.damage
        if (target === npc && hit.isFromPlayer) {
            damage += hit.damage
            attacked = true
        }
    }

    override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
        next?.accuracy(source, target, style, success)
        if (source === player && target === npc) {
            rolls += success
            if (success && !safe(npc)) landed++
            attacked = true
        }
    }

    override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
        next?.maxHit(source, target, style, max)
    }

    // Not an attack yet: the game sets the delay before it looks for arrows.
    override fun attackDelay(player: Player, cycles: Int) {
        next?.attackDelay(player, cycles)
    }

    override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
        next?.special(source, name, trigger)
    }

    companion object {
        /** About five attacks of a common weapon, and the first ticks in which a new test world drops an order to attack. */
        const val PATIENCE = 25

        /** So long without an attack that running about is no excuse. */
        const val LONG_QUIET = 60

        /** Landed hits that did nothing between them: no weapon of ours rolls that many zeros. */
        const val BLOCKED = 12

        /** A boss who can't be hurt at first gets this long before it counts. */
        const val BLOCKED_TICKS = 100

        private const val HEARD = 5

        /**
         * Runs [fight] with a watch on [npc], and puts the ammo and runes back to their counts from before. The watch is
         * [CombatHooks.listener], which is global: a test class that uses it runs `@Execution(SAME_THREAD)`.
         */
        fun <T> over(scope: GameTestScope, npc: Npc, runes: Boolean, safe: (Npc) -> Boolean = { false }, fight: (FightWatch) -> T): T {
            val previous = CombatHooks.listener
            val watch = FightWatch(scope, npc, previous, runes, safe)
            CombatHooks.listener = watch
            try {
                return fight(watch)
            } finally {
                CombatHooks.listener = previous
                watch.supplies.restore()
            }
        }
    }
}
