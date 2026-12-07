package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dungeon, oubliette and treasure room guards (Wiki "Guard space", "Monster space", "Skeleton
 * guard"): in building mode a guard is the furniture loc (its model, with Remove); outside it, the
 * loc gives way to the real monster, which fights and respawns but "will give no experience when
 * killed" (and, per the Wiki, doesn't count for Slayer). The Dagannoth (treasure tier 4) has no
 * cache loc, so it can't be built.
 */
class PohGuards
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val locRepo: LocRepository,
) : PluginScript() {
    /** The live guards in each player's house, by player uid. */
    private val live = HashMap<Int, MutableList<Npc>>()

    override fun ScriptContext.startup() {
        PohHouseApi.onEnter += { player, _ -> spawn(player) }
        PohHouseApi.onLeave += { player -> clear(player) }
    }

    private fun spawn(player: Player) {
        clear(player)
        if (PohHouseApi.inBuildMode(player)) return
        val out = mutableListOf<Npc>()
        for (loc in PohHouseApi.furnitureLocs(player)) {
            val type = PohGuardTypes.byLoc[loc.id] ?: continue
            if (!locRepo.del(loc, Int.MAX_VALUE)) continue
            NpcWanderRules.setWanderRange(type.id, WANDER)
            val npc = Npc(npcTypes[type], loc.coords)
            npcRepo.add(npc, Int.MAX_VALUE)
            // NpcStateEvents.Create (published by add) set the type's multiplier; house guards give
            // no combat experience.
            npc.combatXpMultiplier = 0
            out += npc
        }
        if (out.isNotEmpty()) live[player.uid.packed] = out
    }

    private fun clear(player: Player) {
        val guards = live.remove(player.uid.packed) ?: return
        for (npc in guards) if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    private companion object {
        /** Authored: guards keep near their space. */
        const val WANDER = 2
    }
}

/** Guard furniture locs and the monster each becomes (same internal name in the cache). */
internal object PohGuardTypes {
    val NAMES =
        listOf(
            "poh_skeleton",
            "poh_guarddog",
            "poh_hobgoblin",
            "poh_babyreddragon",
            "poh_giantspider",
            "poh_troll",
            "poh_hellhound",
            "poh_demon",
            "poh_kalphite_soldier",
            "poh_tok_xil",
            "poh_steel_dragon",
            "poh_rune_dragon",
        )
    val byLoc: Map<Int, NpcType> by lazy {
        NAMES.associate { PohGuardLocs.byName.getValue(it).id to PohGuardNpcs.byName.getValue(it) }
    }
}

internal object PohGuardLocs : LocReferences() {
    val byName: Map<String, LocType> = PohGuardTypes.NAMES.associateWith { find(it) }
}

internal object PohGuardNpcs : NpcReferences() {
    val byName: Map<String, NpcType> = PohGuardTypes.NAMES.associateWith { find(it) }
}
