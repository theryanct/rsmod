package org.rsmod.content.quests.framework.blocks

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.output.mes
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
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
 * drops.register(WlbNpcs.outlaws, WlbObjs.paper, eligible = { stage == STARTED && pagesFound() < 5 })
 * ```
 * - fires only from a real death with drops (NpcKilledEvent, as TGV's warlord), for the killer;
 * - the obj lands at the npc's tile, owned by the killer (others can't see/take it);
 * - [register]'s `tooEarly` message shows when the npc is killed before the quest wants it;
 * - per-player "the npc vanishes once past the stage" stays the multinpc varbit-children pattern
 *   (no runtime state needed; QuestAudit records it).
 *
 * Inject it (one per injector: no static state).
 */
@Singleton
public class QuestDrops @Inject constructor(private val objRepo: ObjRepository) {
    private class Rule(
        val obj: ObjType,
        val count: Int,
        val ticks: Int,
        val eligible: (Player) -> Boolean,
        val tooEarly: ((Player) -> String?)?,
    )

    // transient: drop rules registered at startup (config, not per-player state).
    private val rules = ConcurrentHashMap<Int, MutableList<Rule>>()

    /**
     * Killing any of [npcs] drops [count] x [obj] for the killer while [eligible]. [tooEarly]
     * returns the message for a kill before the quest wants it (null: say nothing).
     */
    public fun register(
        npcs: Iterable<NpcType>,
        obj: ObjType,
        eligible: (Player) -> Boolean,
        count: Int = 1,
        ticks: Int = DEFAULT_TICKS,
        tooEarly: ((Player) -> String?)? = null,
    ) {
        val rule = Rule(obj, count, ticks, eligible, tooEarly)
        for (npc in npcs) rules.getOrPut(npc.id) { mutableListOf() } += rule
    }

    public fun register(
        npc: NpcType,
        obj: ObjType,
        eligible: (Player) -> Boolean,
        count: Int = 1,
        ticks: Int = DEFAULT_TICKS,
        tooEarly: ((Player) -> String?)? = null,
    ): Unit = register(listOf(npc), obj, eligible, count, ticks, tooEarly)

    internal fun killed(event: NpcKilledEvent) {
        val list = rules[event.npc.type.id] ?: return
        val hero = event.hero
        for (rule in list) {
            if (rule.eligible(hero)) {
                objRepo.add(rule.obj, event.npc.coords, rule.ticks, receiver = hero, count = rule.count)
            } else {
                rule.tooEarly?.invoke(hero)?.let { hero.mes(it) }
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
