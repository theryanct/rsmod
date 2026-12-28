package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.config.refs.huntmodes
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcHit
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.entity.npc.NpcStateEvents
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitBuilder
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The fight of a `quest_boss` spec (SCHEMA.md), run by the quest's own script. The quest keeps the rest: where
 * and for whom the boss appears, the death, the drop and the scenes. Each script gets its own.
 */
public class QuestBossFight @Inject constructor(
    private val attacks: BossSpecAttacks,
    private val delayed: BossDelayedSpecials,
    private val orders: BossAttackOrders,
    private val forms: BossForms,
    private val hitSpecials: BossHitSpecials,
    private val itemHits: BossItemHits,
) {
    private var started = false
    private var byItself = false
    private lateinit var spec: BossSpec
    private var streakPrayer: BossStreakPrayer? = null

    /** His `prayer_switch` once [start] ran; null without one. */
    public val prayer: BossStreakPrayer?
        get() = streakPrayer

    /** [start] for a boss with `starts_itself` ([SelfStartingBosses]). */
    internal fun startItself(script: ScriptContext, key: String) {
        byItself = true
        start(script, key)
    }

    /**
     * Once, in the script's startup. [hooks]: what the spec's `hook` effects do, by name. [onHit]: for a boss with
     * `[[forms]]`, `hurt_by`, `[[npc.hit_by_items]]` or `prayer_switch`, which has the game's one rule for hits on him: the quest's own, which comes after it.
     * [onForm]: for a boss with forms, called when he has just changed and shows the new form (a shout, a message). [leaves]: he goes when
     * the time he was spawned for is up, also while he attacks, as long as he is unhurt. [lastBlow]: for a boss with
     * `last_blow_back_to`: whether this blow, which takes his last hitpoints, kills him. [givesUp]: for a boss with
     * `gives_up_at`: told of the blow that brings him that low, before he is healed; false = it counts as an ordinary one.
     * [refused]: for a boss with `[[npc.hit_by_items]]` and `hit_otherwise_percent = 0`: told of a player's hit that
     * matched no row, every such hit (Lucien's mind trick, Tanglefoot's message). [formFor] and [toForm]: for a boss with
     * `forms_chosen_by = "quest"`, and only for one: which of his `[[forms]]` (by index) he should have as a hit finds
     * him, and the quest's way of bringing another (BossForms.startChosen).
     */
    public fun start(
        script: ScriptContext,
        key: String,
        hooks: Map<String, (Npc, Player) -> Unit> = emptyMap(),
        onHit: ((Npc, HitBuilder) -> Unit)? = null,
        onForm: ((Npc) -> Unit)? = null,
        leaves: Boolean = false,
        lastBlow: ((Npc, Hit) -> Boolean)? = null,
        givesUp: ((Npc, Hit) -> Boolean)? = null,
        refused: ((Npc, Player) -> Unit)? = null,
        formFor: ((Npc) -> Int)? = null,
        toForm: ((Npc, Int) -> Unit)? = null,
    ) {
        check(!started) { "a second boss needs a QuestBossFight of its own: $key" }
        started = true
        val spec = BossSpecLoader.load(key)
        this.spec = spec
        if (!spec.questBoss) throw BossSpecException("boss spec $key is not a quest_boss: the boss engine runs it")
        if (spec.startsItself != byItself) throw BossSpecException("boss spec $key: starts_itself, so no quest starts it")
        // An after_attacks special holds him without a target; one who leaves gets no time after an attack (stays), so he
        // could go in the middle of it, hurt or not (rsmod-backlog#1353). A scene (scene_ticks) is not refused: the quest
        // starts it itself, as it spawns him with his whole time ahead (Nezikchened: 8 ticks of his 500).
        val holds = spec.specials.filter { "after_attacks" in it.trigger }
        if (leaves && holds.isNotEmpty()) {
            throw BossSpecException("boss spec $key: leaves = true can't go with a special that holds him (${holds.joinToString { it.name }})")
        }
        for ((name, action) in hooks) attacks.hook(name, action)
        attacks.check(spec)
        attacks.registerEffects(spec)
        spec.npc.sight?.let { tiles ->
            // The main npc too: the hunt finds a player by what that player sees, but goes after them by the npc in the world.
            for (type in attacks.allTypes(spec)) NpcHuntRules.setHunt(type.id, huntmodes.constant_ranged.id, tiles)
        }
        if (spec.specials.any { "after_attacks" in it.trigger || BossAttackRules.SCENE_TICKS in it.trigger }) {
            delayed.use(attacks)
            delayed.register(spec)
            delayed.run(script, attacks.npcType(spec))
        }
        val after = { npc: Npc, target: Player ->
            if (!leaves) stays(npc)
            orders.afterAttack(spec, npc, target)
        }
        attacks.registerAttacks(spec, after) { _, _, special -> error("${spec.key}:${special.name} is not immediate") }
        val beside = spec.specials.any { BossAttackRules.EVERY_TICKS in it.trigger }
        if (spec.npc.fromAfar != null || beside) {
            val type = attacks.npcType(spec)
            if (type.timer != 1) throw BossSpecException("boss spec $key: from_afar and every_ticks are looked at every tick, so its npc needs timer = 1")
            script.onAiTimer(type) {
                orders.everyTick(spec, npc)
                if (beside) attacks.beside(spec, npc)
            }
        }
        if (refused != null && spec.npc.hitByItems.isEmpty()) {
            throw BossSpecException("boss spec $key has no [[npc.hit_by_items]] to refuse a hit (refused)")
        }
        val chosen = spec.npc.formsChosenBy != null
        if (chosen != (formFor != null) || chosen != (toForm != null)) {
            throw BossSpecException("boss spec $key: forms_chosen_by and the quest's formFor and toForm need each other")
        }
        if (spec.forms.isNotEmpty() && formFor != null && toForm != null) {
            if (onForm != null) throw BossSpecException("boss spec $key: the quest brings each form itself (toForm), so no onForm")
            forms.startChosen(script, spec, formFor, toForm, onHit = onHit ?: { _, _ -> })
        } else if (spec.forms.isNotEmpty()) {
            forms.start(script, spec, onForm = onForm ?: {}, onHit = onHit ?: { _, _ -> })
        } else {
            if (onForm != null) throw BossSpecException("boss spec $key has no [[forms]] to tell the quest about (onForm)")
            val switch = spec.npc.prayerSwitch
            if (spec.npc.hurtBy.isNotEmpty()) {
                forms.startSingle(script, spec, onHit = onHit ?: { _, _ -> })
            } else if (spec.npc.hitByItems.isNotEmpty()) {
                itemHits.start(script, spec, onHit = onHit ?: { _, _ -> }, refused = refused)
            } else if (switch != null) {
                // prayer_switch is his npc's one rule for hits on him (BossAttackRules), with the quest's own after it.
                val prayer = BossStreakPrayer(switch)
                streakPrayer = prayer
                script.onModifyNpcHit(attacks.npcType(spec)) {
                    if (hit.isFromPlayer) hit.damage = prayer.hit(npc, hit.type, hit.damage)
                    onHit?.invoke(npc, hit)
                    if (npc.hitpoints - hit.damage <= 0) prayer.stop(npc)
                }
                // Despawned (TempSpawns: a re-talk, a logout, his time up): the count goes with him.
                script.onEvent<NpcStateEvents.Delete> { prayer.stop(npc) }
            } else if (onHit != null) {
                throw BossSpecException("boss spec $key has no [[forms]], hurt_by, hit_by_items or prayer_switch: the quest registers its rule for hits itself")
            }
        }
        val backTo = spec.npc.lastBlowBackTo
        if ((backTo == null) != (lastBlow == null)) {
            throw BossSpecException("boss spec $key: last_blow_back_to and the quest's lastBlow need each other")
        }
        if (spec.specials.any { BossAttackRules.onHitLanded(it) }) {
            // Rules: never with [[forms]] or last_blow_back_to, which hold his npc's one onNpcHit.
            script.onNpcHit(attacks.npcType(spec)) { hitSpecials.landed(spec, npc, hit) }
            script.onEvent<NpcKilledEvent> { if (npc.type.internalName == spec.npc.main) hitSpecials.died(npc) }
        }
        if (backTo != null && lastBlow != null) {
            BossLastBlow.start(script, attacks.npcType(spec), backTo) { npc, hit ->
                // Healed he is unhurt again, and one whose time is up would go.
                lastBlow(npc, hit).also { if (!it && !leaves) stays(npc) }
            }
        }
        val givesUpAt = spec.npc.givesUpAt
        if ((givesUpAt == null) != (givesUp == null)) {
            throw BossSpecException("boss spec $key: gives_up_at and the quest's givesUp need each other")
        }
        if (givesUpAt != null && givesUp != null) BossGivesUp.start(script, attacks.npcType(spec), givesUpAt, givesUp)
        val names = setOf(spec.npc.main) + spec.npc.variants
        script.onEvent<NpcAttackHitEvent> {
            if (!leaves && npc.type.internalName in names) stays(npc)
            attacks.countCooldown(npc)
            delayed.countAttack(npc, target)
            attacks.attackEffect(npc, target, damage, accurate)
        }
    }

    /**
     * Starts the spec's special [name], which has `scene_ticks`, on [player]: its effects now, then he is held for that long,
     * and then comes [then], also for a player who has left ([isNear] tells). If he is still there after it, he attacks [player].
     */
    public fun scene(npc: Npc, player: Player, name: String, then: () -> Unit = {}) {
        val special = spec.specials.single { it.name == name && BossAttackRules.SCENE_TICKS in it.trigger }
        delayed.scene(npc, spec, special, player, then)
    }

    /** Whether [player] is alive, logged in and not far from [npc]: what comes later doesn't reach who teleported away. */
    public fun isNear(npc: Npc, player: Player): Boolean = delayed.isNear(npc, player)

    /**
     * After each attack, and when a wrong last blow heals him. A temporary npc goes when its time is up, unless it is
     * hurt and has a target (NpcRepository): a boss nobody has hurt yet would go in the middle of the fight, and any boss
     * in the middle of a special that holds him ([BossDelayedSpecials]: he has no target then, and it comes right after
     * an attack).
     */
    private fun stays(npc: Npc) {
        val now = npc.currentMapClock
        if (npc.lifecycleDelCycle >= now) npc.lifecycleDelCycle = maxOf(npc.lifecycleDelCycle, now + STAYS_TICKS)
    }

    private companion object {
        /** Ours: a minute after his last attack he may go. */
        const val STAYS_TICKS = 100
    }
}
