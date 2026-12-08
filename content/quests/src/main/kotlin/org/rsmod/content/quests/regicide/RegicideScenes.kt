package org.rsmod.content.quests.regicide

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onArea
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerQueue
import org.rsmod.api.type.builders.area.AreaBuilder
import org.rsmod.api.type.builders.map.area.MapAreaBuilder
import org.rsmod.api.type.refs.area.AreaReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.game.area.polygon.VertexCoord
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Regicide's two npcs that walk up to the player (OSRS Wiki "Regicide"):
 * - the King's Messenger, who may approach a player who has finished Underground Pass with King
 *   Lathas's summons (optional: Lathas starts the quest either way). Stage 1 records the delivery.
 * - Arianwyn, who meets the player carrying Iorwerth's message on the way into Ardougne Castle and
 *   breaks its seal (stage 13 -> 14). Without that meeting Lathas is too busy to see them.
 *
 * When each walks up is authored (not Wiki): the messenger a minute after a login that finds the
 * player eligible; Arianwyn on entering the castle grounds (custom area `regicide_castle`).
 */
class RegicideScenes
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Regicide::class.java, "regicide") }

    override fun ScriptContext.startup() {
        onPlayerLogin { if (messengerDue(player)) player.weakQueue(RegicideQueues.messenger, MESSENGER_DELAY) }
        onPlayerQueue(RegicideQueues.messenger) { messenger() }
        onArea(RegicideAreas.castle) { if (player.questState(Regicide.REGICIDE) == Regicide.MESSAGE) arianwyn() }
    }

    private fun messengerDue(player: Player): Boolean =
        player.isQuestComplete(UNDERGROUND_PASS) && player.questState(Regicide.REGICIDE) == 0

    private suspend fun ProtectedAccess.messenger() {
        if (!messengerDue(player)) return
        val npc = walkUp(RegicideNpcs.messenger)
        runQuestSection(npc, dialogue, "Message from the King")
        if (!inv.isFull() && !carries(RegicideObjs.summons)) invAdd(inv, RegicideObjs.summons)
        player.setQuestState(Regicide.REGICIDE, MESSAGE_DELIVERED)
        npcRepo.del(npc, Int.MAX_VALUE)
    }

    private suspend fun ProtectedAccess.arianwyn() {
        val npc = walkUp(RegicideNpcs.arianwyn)
        // Set first: closing the chat (walking off) must not leave the seal unbroken.
        player.setQuestState(Regicide.REGICIDE, Regicide.UNSEALED)
        runQuestSection(npc, dialogue, "Meeting Arianwyn")
        npcRepo.del(npc, Int.MAX_VALUE)
    }

    /** Spawns [type] on a free tile beside the player (their own tile if none is free). */
    private fun ProtectedAccess.walkUp(type: NpcType): Npc {
        val here = player.coords
        val tile =
            NEIGHBOURS.map { (dx, dz) -> here.translate(dx, dz) }.firstOrNull { free(it) } ?: here
        val npc = Npc(npcTypes[type], tile)
        npcRepo.add(npc, SCENE_TICKS)
        return npc
    }

    private fun free(c: CoordGrid): Boolean =
        collision.isZoneValid(c) &&
            collision[c.x, c.z, c.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0

    private companion object {
        const val MESSAGE_DELIVERED = 1
        const val MESSENGER_DELAY = 100
        const val SCENE_TICKS = 200
        val NEIGHBOURS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
    }
}

internal object RegicideQueues : QueueReferences() {
    /** Custom queue (65760): the King's Messenger walks up. */
    val messenger = find("regicide_messenger")
}

internal object RegicideAreas : AreaReferences() {
    /** Custom map area (32740). */
    val castle = find("regicide_castle")
}

/** Creates the custom `regicide_castle` area type (the map polygon only places it). */
internal object RegicideAreaBuilds : AreaBuilder() {
    init {
        build("regicide_castle")
    }
}

/** East Ardougne castle grounds (both floors; King Lathas sits at 2578,3294,1). */
internal object RegicideCastleArea : MapAreaBuilder() {
    override fun onPackMapTask() {
        area(RegicideAreas.castle) {
            polygon(levels = 0..1) {
                vertex(VertexCoord(40, 51, 5, 18))
                vertex(VertexCoord(40, 51, 34, 18))
                vertex(VertexCoord(40, 51, 34, 48))
                vertex(VertexCoord(40, 51, 5, 48))
            }
        }
    }
}
