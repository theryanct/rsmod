package org.rsmod.content.quests.travel

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.content.quests.fremenniktrials.ftComplete
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.content.travel.ships.sailTo
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Jarvald's boat between the Rellekka docks and Waterbirth Island (OSRS Wiki "Jarvald",
 * "Transcript:Jarvald", `jarvald.dialogue`). Before The Fremennik Trials a trip out costs 1,000
 * coins ([FARE_BEFORE_TRIALS], paid in advance; the way back is included); after the quest it is
 * free. Talk-to plays the transcript (before / after the quest, Rellekka / the island); the
 * "Waterbirth Island" and "Rellekka" ops sail straight there.
 *
 * The Rellekka Jarvald is `viking_dagganoth_cave_ferryman_rellekka`, a multinpc over
 * `viking_dagganoth_cave_ferryman_island` (Talk-to, Waterbirth Island) and `_1op` (Talk-to only).
 * Not built: The Fremennik Exiles' exile lines, using items on him.
 */
class JarvaldBoat
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(JarvaldBoat::class.java, "jarvald") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            for (npc in JarvaldNpcs.rellekka) default(npcTypes, npc) { talk(it, island = false) }
            default(npcTypes, JarvaldNpcs.island) { talk(it, island = true) }
        }
        for (npc in JarvaldNpcs.rellekka) onNpcOpLabel(npcTypes, npc, "Waterbirth Island") { sail(toIsland = true) }
        onNpcOpLabel(npcTypes, JarvaldNpcs.island, "Rellekka") { sail(toIsland = false) }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc, island: Boolean) {
        var go = false
        val trials = player.ftComplete
        val name = player.fremennikName
        val parts = JarvaldObjs.parts.filter { (obj, _) -> invTotal(inv, obj) > 0 }.map { it.second }.toSet()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player's Fremennik name is also Jarvald:" to { name == "Jarvald" },
                    ) + JarvaldObjs.parts.associate { (_, cond) -> cond to { cond in parts } },
                options =
                    mapOf(
                        "YES" to suspend { go = true },
                        "I wish to return to Rellekka." to suspend { go = true },
                    ),
                visibility = mapOf("The animal parts you have collected" to { parts.isNotEmpty() }),
                rewrites = { it.replace("[Fremennik name]", name) },
            )
        val era = if (trials) "After The Fremennik Trials" else "Before The Fremennik Trials"
        val place = if (island) "Waterbirth Island" else "Rellekka"
        runQuestSection(npc, dialogue, "$era - $place", hooks)
        if (go) sail(toIsland = !island)
    }

    private suspend fun ProtectedAccess.sail(toIsland: Boolean) {
        val fare = if (toIsland && !player.ftComplete) FARE_BEFORE_TRIALS else 0
        val dest = collision.nearestWalkable(if (toIsland) ISLAND else RELLEKKA, ARRIVAL_RADIUS)
        val where = if (toIsland) "Waterbirth Island" else "Rellekka"
        val message = if (fare > 0) "You pay $fare coins and set sail for $where." else "You set sail for $where."
        sailTo(dest, fare, message, collision)
    }

    private companion object {
        /** Wiki "Jarvald": 1,000 coins per trip before The Fremennik Trials, free after. */
        const val FARE_BEFORE_TRIALS = 1000
        /** Beside Jarvald on each dock (his spawns: 2621,3683 / 2544,3761). */
        val RELLEKKA = CoordGrid(2620, 3686, 0)
        val ISLAND = CoordGrid(2544, 3759, 0)
        const val ARRIVAL_RADIUS = 3
    }
}

internal object JarvaldNpcs : NpcReferences() {
    val rellekka: List<NpcType> =
        listOf(find("viking_dagganoth_cave_ferryman_island"), find("viking_dagganoth_cave_ferryman_1op"))
    val island: NpcType = find("viking_dagganoth_cave_waterbirth_island")
}

/** Fremennik armour components (transcript conditions) by their cache objs. */
internal object JarvaldObjs : ObjReferences() {
    val parts: List<Pair<ObjType, String>> =
        listOf(
            find("dagganoth_hide") to "If the player has dagannoth hide:",
            find("dagganoth_melee_head_part") to "If the player has a rock-shell chunk:",
            find("dagganoth_melee_body_part") to "If the player has a rock-shell shard:",
            find("dagganoth_melee_leg_part") to "If the player has a rock-shell splinter:",
            find("dagganoth_mage_head_part") to "If the player has a skull piece:",
            find("dagganoth_mage_body_part") to "If the player has a ribcage piece:",
            find("dagganoth_mage_leg_part") to "If the player has a fibula piece:",
            find("dagganoth_range_head_part") to "If the player has a circular hide:",
            find("dagganoth_range_body_part") to "If the player has a flattened hide:",
            find("dagganoth_range_leg_part") to "If the player has a stretched hide:",
        )
}
