package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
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
) {
    private var started = false

    /**
     * Once, in the script's startup. [hooks]: what the spec's `hook` effects do, by name. [onHit]: for a boss with
     * `[[forms]]`, which has the game's one rule for hits on them: the quest's own, which comes after it. [onForm]: for
     * such a boss, called when he has just changed and shows the new form (a shout, a message).
     */
    public fun start(
        script: ScriptContext,
        key: String,
        hooks: Map<String, (Npc, Player) -> Unit> = emptyMap(),
        onHit: ((Npc, HitBuilder) -> Unit)? = null,
        onForm: ((Npc) -> Unit)? = null,
    ) {
        check(!started) { "a second boss needs a QuestBossFight of its own: $key" }
        started = true
        val spec = BossSpecLoader.load(key)
        if (!spec.questBoss) throw BossSpecException("boss spec $key is not a quest_boss: the boss engine runs it")
        for ((name, action) in hooks) attacks.hook(name, action)
        attacks.check(spec)
        attacks.registerEffects(spec)
        attacks.registerAttacks(spec, after = { npc, target -> orders.afterAttack(spec, npc, target) }) { _, _, special -> error("${spec.key}:${special.name} is not immediate") }
        if (spec.specials.any { "after_attacks" in it.trigger }) {
            delayed.use(attacks)
            delayed.register(spec)
            delayed.run(script, attacks.npcType(spec))
        }
        if (spec.npc.fromAfar != null) {
            val type = attacks.npcType(spec)
            if (type.timer != 1) throw BossSpecException("boss spec $key: from_afar is decided every tick, so its npc needs timer = 1")
            script.onAiTimer(type) { orders.everyTick(spec, npc) }
        }
        if (spec.forms.isNotEmpty()) {
            forms.start(script, spec, onForm = onForm ?: {}, onHit = onHit ?: { _, _ -> })
        } else if (onHit != null) {
            throw BossSpecException("boss spec $key has no [[forms]]: the quest registers its rule for hits itself")
        } else if (onForm != null) {
            throw BossSpecException("boss spec $key has no [[forms]] to tell the quest about (onForm)")
        }
        script.onEvent<NpcAttackHitEvent> {
            attacks.countCooldown(npc)
            delayed.countAttack(npc, target)
            attacks.attackEffect(npc, target, damage, accurate)
        }
    }
}
