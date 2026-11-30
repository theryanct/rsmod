package org.rsmod.content.quests.framework.blocks

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.output.mes
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * QUEST BLOCK 6a: quest-only kill drops (Ryan 2026-11-29 building blocks; reviewed by world).
 *
 * Bug class: quest items dropped at the wrong stage, to the wrong player, twice, or never because
 * the kill went through a path the quest didn't hook. One declaration per drop:
 * ```
 * drops.register(WlbNpcs.outlaws, WlbObjs.paper, eligible = { stage == STARTED && pages() < 5 })
 * ```
 * - fires only from a real death with drops (NpcKilledEvent, as TGV's warlord), for the killer;
 * - multinpcs: a rule on the spawned base, its visible type, or the child THIS killer sees (the
 *   multinpc resolve for their vars, as interactions do) all match; each rule fires once per kill;
 * - the obj lands at the npc's tile, owned by the killer (others can't see/take it). A second kill
 *   while the first drop is still on the floor drops another (OSRS-like): an `eligible` built on
 *   carries() doesn't see a floor copy;
 * - [register]'s `notEligible` returns a message for an ineligible kill. Return null outside the
 *   stage window you mean (before the quest starts / after it's done), or every kill says it;
 * - per-player "the npc vanishes once past the stage" stays the multinpc varbit-children pattern
 *   (no runtime state needed; QuestAudit records it).
 *
 * Inject it (one per injector: no static state).
 */
@Singleton
public class QuestDrops
@Inject
constructor(private val objRepo: ObjRepository, private val npcInteractions: NpcInteractions) {
    private class Rule(
        val obj: ObjType,
        val count: Int,
        val ticks: Int,
        val eligible: (Player) -> Boolean,
        val notEligible: ((Player) -> String?)?,
    )

    // transient: drop rules registered at startup (config, not per-player state).
    private val rules = ConcurrentHashMap<Int, MutableList<Rule>>()

    /**
     * Killing any of [npcs] drops [count] x [obj] for the killer while [eligible]. [notEligible]
     * returns the message for an ineligible kill (null: say nothing).
     */
    public fun register(
        npcs: Iterable<NpcType>,
        obj: ObjType,
        eligible: (Player) -> Boolean,
        count: Int = 1,
        ticks: Int = DEFAULT_TICKS,
        notEligible: ((Player) -> String?)? = null,
    ) {
        val rule = Rule(obj, count, ticks, eligible, notEligible)
        for (npc in npcs) rules.getOrPut(npc.id) { mutableListOf() } += rule
    }

    public fun register(
        npc: NpcType,
        obj: ObjType,
        eligible: (Player) -> Boolean,
        count: Int = 1,
        ticks: Int = DEFAULT_TICKS,
        notEligible: ((Player) -> String?)? = null,
    ): Unit = register(listOf(npc), obj, eligible, count, ticks, notEligible)

    /** The type ids a rule can be keyed on for [npc] killed by [hero]: base, vis, child seen. */
    public fun candidateIds(npc: Npc, hero: Player): Set<Int> =
        linkedSetOf(npc.type.id, npc.visType.id).apply {
            npcInteractions.multiNpc(npc.visType, hero.vars)?.let { add(it.id) }
        }

    internal fun killed(event: NpcKilledEvent) {
        val hero = event.hero
        val matched = LinkedHashSet<Rule>()
        for (id in candidateIds(event.npc, hero)) rules[id]?.let { matched += it }
        for (rule in matched) {
            if (rule.eligible(hero)) {
                val at = event.npc.coords
                objRepo.add(rule.obj, at, rule.ticks, receiver = hero, count = rule.count)
            } else {
                rule.notEligible?.invoke(hero)?.let { hero.mes(it) }
            }
        }
    }

    private companion object {
        /** Quest drops stay a while (the real ones last ~2 minutes before going public/away). */
        const val DEFAULT_TICKS = 200
    }
}

/** Wires [QuestDrops] to kills (no state of its own). */
public class QuestDropsScript @Inject constructor(private val drops: QuestDrops) :
    PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { drops.killed(this) }
    }
}
