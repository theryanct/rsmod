package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.combat.commons.magic.MagicSpellChecks
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcHit
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A spec's `[[forms]]`: the boss goes round them, by time (`form_ticks`, on his npc timer), by damage
 * (`form_damage`) or both, and each is hurt only by the attacks it names. What counts is the form he has when the
 * attack is made, not when it lands. He keeps his hitpoints and stats. With `forms_chosen_by` the quest picks the form
 * instead ([startChosen]).
 */
public class BossForms @Inject constructor(private val types: TypeListMap, private val random: GameRandom) {
    // transient: the damage dealt in the form he has; a boss lives for one fight.
    private val dealt = WeakHashMap<Npc, Int>()

    private val spells: Map<SpellElement, List<ObjType>> by lazy {
        val objs = types.objs.types.values
        SpellElement.entries.associateWith { element ->
            objs.filter {
                when (element) {
                    SpellElement.Air -> MagicSpellChecks.isWindSpell(it)
                    SpellElement.Water -> MagicSpellChecks.isWaterSpell(it)
                    SpellElement.Earth -> MagicSpellChecks.isEarthSpell(it)
                    SpellElement.Fire -> MagicSpellChecks.isFireSpell(it)
                }
            }
        }
    }

    /**
     * [onHit]: the quest's own rule for hits on him, after the form's. [onForm]: called when he has just changed, and
     * shows the new form; not when he is dead, and so doesn't change.
     */
    public fun start(script: ScriptContext, spec: BossSpec, onForm: (Npc) -> Unit = {}, onHit: (Npc, HitBuilder) -> Unit) {
        val npcs = spec.forms.associate { it.npc to npcType(spec, it.npc) }
        val ticks = spec.npc.formTicks
        // His timer keeps the value of the npc he was spawned as.
        val timer = npcs.getValue(spec.npc.main).timer
        if (ticks != null && timer != ticks) {
            throw BossSpecException("boss spec ${spec.key}: form_ticks = $ticks, but his npc has timer = $timer")
        }
        for (form in spec.forms) {
            val type = npcs.getValue(form.npc)
            val next = npcs.getValue(BossAttackRules.nextForm(spec, form.npc))
            script.onModifyNpcHit(type) {
                if (!BossAttackRules.hurts(form, hit.type, element(hit))) hit.damage = 0
                onHit(npc, hit)
            }
            script.onNpcHit(type) {
                val total = (dealt[npc] ?: 0) + hit.damage
                dealt[npc] = total
                if (BossAttackRules.changesEarly(spec, total)) {
                    change(npc, next, onForm)
                    // The next form gets its full time.
                    if (ticks != null) npc.aiTimer(ticks)
                }
            }
            if (ticks != null) script.onAiTimer(type) { change(npc, next, onForm) }
        }
    }

    /**
     * A boss with one form and a `hurt_by` (and `hurt_less_by`), under all his names: a quest's, or one of the boss
     * engine's (BossSpecEngine). [onHit]: the quest's own rule for hits on him, after that one.
     */
    public fun startSingle(script: ScriptContext, spec: BossSpec, onHit: (Npc, HitBuilder) -> Unit) {
        for (name in spec.npc.names) {
            script.onModifyNpcHit(npcType(spec, name)) {
                hit.damage = BossAttackRules.damage(spec.npc, hit.type, element(hit), hit.damage)
                onHit(npc, hit)
            }
        }
    }

    /**
     * `forms_chosen_by = "quest"`: each form is its own npc. On every hit on one, [formFor] says which form (its index in
     * the spec) he should have now. Another one: the hit does 0 and [toForm] brings it (the quest spawns that npc).
     * The same one: a `hit_heals_full` form takes 0, heals him full and says one of its lines; any other is hurt by its
     * `hurt_by` only. [onHit]: the quest's own rule after it.
     */
    public fun startChosen(
        script: ScriptContext,
        spec: BossSpec,
        formFor: (Npc) -> Int,
        toForm: (Npc, Int) -> Unit,
        onHit: (Npc, HitBuilder) -> Unit,
    ) {
        for ((index, form) in spec.forms.withIndex()) {
            script.onModifyNpcHit(npcType(spec, form.npc)) {
                val want = formFor(npc)
                if (want !in spec.forms.indices) {
                    throw BossSpecException("boss spec ${spec.key}: the quest chose form $want, but he has ${spec.forms.size}")
                }
                if (want != index) {
                    hit.damage = 0
                    toForm(npc, want)
                    return@onModifyNpcHit
                }
                if (form.hitHealsFull) {
                    hit.damage = 0
                    npc.hitpoints = npc.type.hitpoints
                    if (form.say.isNotEmpty()) npc.say(form.say[random.of(0, form.say.size - 1)])
                } else if (!BossAttackRules.hurts(form, hit.type, element(hit))) {
                    hit.damage = 0
                }
                onHit(npc, hit)
            }
        }
    }

    private fun change(npc: Npc, to: UnpackedNpcType, onForm: (Npc) -> Unit) {
        dealt.remove(npc)
        if (npc.hitpoints <= 0) return
        npc.transmog(to, Int.MAX_VALUE)
        onForm(npc)
    }

    /** The element of the spell that made [hit]; null for other magic and for every other attack. */
    private fun element(hit: HitBuilder): SpellElement? =
        spells.entries.firstOrNull { (_, list) -> list.any(hit::isSecondaryObj) }?.key

    private fun npcType(spec: BossSpec, name: String): UnpackedNpcType =
        types.npcs.types.values.firstOrNull { it.internalName == name }
            ?: throw BossSpecException("boss spec ${spec.key}: unknown npc '$name'")
}
