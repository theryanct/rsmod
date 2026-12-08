package org.rsmod.content.quests.inaidofthemyreque

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.FollowerRegistry
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerQueue
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.AT_TEMPLE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.COMPLETE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.HIDEOUT_TALKED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.MEMBERS_TOLD
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.TREKKING
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Aid of the Myreque, part 6: telling Polmafi and Radigad, and taking Ivan to Paterdomus (QH
 * 290-315).
 *
 * Either Polmafi or Radigad, told that it's time to leave, passes it on (300). Ivan, with no
 * follower out, sets off: the route through Canifis, then a juvinate ambush outside Paterdomus
 * (310). Slaying both juvinates brings Ivan safely to the temple (315).
 *
 * Authored (manager-approved, as Fishing Trawler): no Temple Trekking route, no Ivan follower, food
 * or armour; the trek is a teleport to the ambush beside the temple's trapdoor, where two
 * juvinates attack the player. A logout or death mid-ambush leaves it at 310: talking to Ivan in
 * the hideout again restarts it.
 */
class InAidOfTheMyrequeTrek
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val followers: FollowerRegistry,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(InAidOfTheMyreque::class.java, "inaidofthemyreque") }

    // transient: the ambush juvinates spawned for each player (despawned on logout or a restart).
    private val ambushes = HashMap<Long, MutableList<Npc>>()

    private val speakers by lazy {
        mapOf(
            "Ivan Strom" to npcTypes[TrekNpcs.ivan],
            "Polmafi Ferdygris" to npcTypes[TrekNpcs.polmafi],
            "Radigad Ponfit" to npcTypes[TrekNpcs.radigad],
            "Vamp Juvinate" to npcTypes[TrekNpcs.ambush.first()],
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, TrekNpcs.polmafi, IN_AID_OF_THE_MYREQUE, wants = { state in HIDEOUT_TALKED until COMPLETE }) {
                tellMember(it, "Polmafi", "Speaking to Polmafi before Polmafi:")
            }
            register(npcTypes, TrekNpcs.radigad, IN_AID_OF_THE_MYREQUE, wants = { state in HIDEOUT_TALKED until COMPLETE }) {
                tellMember(it, "Radigad", "Speaking to Radigad before Polmafi:")
            }
            register(npcTypes, TrekNpcs.ivan, IN_AID_OF_THE_MYREQUE, wants = { state in HIDEOUT_TALKED until AT_TEMPLE }) { talkIvan(it) }
        }
        onEvent<NpcKilledEvent> { ambusherKilled(this) }
        onPlayerQueue(TrekQueues.safe) { safeArrival() }
        onPlayerLogout { despawnAmbush(player) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(IN_AID_OF_THE_MYREQUE)

    private fun ProtectedAccess.advance(to: Int) {
        if (state < to) player.setQuestState(IN_AID_OF_THE_MYREQUE, to)
    }

    private suspend fun ProtectedAccess.tellMember(npc: Npc, section: String, before: String) {
        val told = state >= MEMBERS_TOLD
        val hooks = SimpleQuestHooks(conditions = mapOf(before to { !told }, "After informing Radigad or Polmafi:" to { told }))
        runQuestSection(npc, dialogue, section, hooks, speakers)
        advance(MEMBERS_TOLD)
    }

    private suspend fun ProtectedAccess.talkIvan(npc: Npc) {
        val told = state >= MEMBERS_TOLD
        val follower = followers.current(player) != null
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has not spoken to Polmafi and Radigad:" to { !told },
                        "If the player has a pet following them or in their inventory" to { told && follower },
                        "If the player has spoken to Polmafi and Radigad:" to { told && !follower },
                    )
            )
        runQuestSection(npc, dialogue, "Ivan", hooks, speakers)
        if (!told || follower) return
        val route = SimpleQuestHooks(conditions = mapOf("If taking the short route:" to { true }, "If taking the long route:" to { false }))
        runQuestSection(npc, dialogue, "Talking to Ivan", route, speakers)
        startAmbush()
    }

    /* The ambush */

    private fun ProtectedAccess.startAmbush() {
        despawnAmbush(player)
        telejump(AMBUSH)
        advance(TREKKING)
        val spawned = mutableListOf<Npc>()
        for ((type, spot) in TrekNpcs.ambush.zip(AMBUSHERS)) {
            val npc = Npc(npcTypes[type], spot)
            npcRepo.add(npc, AMBUSH_TICKS)
            npc.opPlayer2(player, aiInteractions)
            spawned += npc
        }
        ambushes[player.trekKey] = spawned
    }

    private fun ambusherKilled(event: NpcKilledEvent) {
        val player = event.hero
        val ambush = ambushes[player.trekKey] ?: return
        if (!ambush.remove(event.npc) || ambush.isNotEmpty()) return
        ambushes.remove(player.trekKey)
        if (player.questState(IN_AID_OF_THE_MYREQUE) != TREKKING) return
        player.setQuestState(IN_AID_OF_THE_MYREQUE, AT_TEMPLE)
        player.weakQueue(TrekQueues.safe, 1)
    }

    private suspend fun ProtectedAccess.safeArrival() {
        runQuestSection(null, dialogue, "After finishing the encounter", speakers = speakers)
    }

    private fun despawnAmbush(player: Player) {
        val ambush = ambushes.remove(player.trekKey) ?: return
        for (npc in ambush) if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    companion object {
        /** Beside Paterdomus's trapdoor (QH 3422,3485), on the road from Canifis. */
        val AMBUSH = CoordGrid(3425, 3486, 0)
        val AMBUSHERS = listOf(CoordGrid(3427, 3487, 0), CoordGrid(3427, 3485, 0))
        private const val AMBUSH_TICKS = 1000
    }
}

/** The ambush's per-player key: [Player.userId] (kept by a relog), or a uid stand-in where unset. */
private val Player.trekKey: Long
    get() = runCatching { userId }.getOrElse { -1L - uid.packed }

internal object TrekNpcs : NpcReferences() {
    val polmafi = find("route_polmafi_ferdygris")
    val radigad = find("route_radigad_ponfit")
    val ivan = find("route_ivan_strom")
    val ambush = listOf(find("burgh_ivan_temple_vampire_juve_1"), find("burgh_ivan_temple_vampire_juve_2"))
}

internal object TrekQueues : QueueReferences() {
    /** Custom queue (65545): Ivan's thanks once the ambush is slain. */
    val safe = find("myreque2_ivan_safe")
}
