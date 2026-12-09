package org.rsmod.content.quests.inaidofthemyreque

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.FIGHT_STARTED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.GADDERANKS_ARRIVED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.GADDERANKS_DEFEATED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.VELIAF_HELPED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.VELIAF_RETURNING
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Aid of the Myreque, part 5: the blood tithe (QH 230-280).
 *
 * The furnace's smoke brings Gadderanks and two juvinates to the general store
 * (`blood_tithe_visible` 1 shows them and Wiskit). Talking to Gadderanks, a juvinate and Wiskit
 * (`gadderanks/juve/villager_blood_tithe_chat`) starts the fight (240): Gadderanks and both
 * juvinates attack; the first death brings Veliaf (250), the third (`juvinate_deaths` 3) leaves
 * Gadderanks wounded (260). His dying words and Aurel's hand-over of Gadderanks' warhammer end
 * the fight (280, `blood_tithe_visible` 2: Veliaf stands in the store); Veliaf then heads back to
 * the Hollows (`blood_tithe_visible` 3), where [InAidOfTheMyreque] continues.
 *
 * Authored: the fight is fought in the store itself (OSRS: an instance), the fighters are spawned
 * for the player and gone on logout (talking to Gadderanks again respawns them, deaths kept);
 * Veliaf's "Fear not my friend!" at the first death is his overhead text.
 */
class InAidOfTheMyrequeTithe
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(InAidOfTheMyreque::class.java, "inaidofthemyreque") }

    // transient: the fighters spawned for each player (despawned on logout).
    private val fights = HashMap<Long, MutableList<Npc>>()

    private val speakers by lazy {
        mapOf(
            "Gadderanks" to npcTypes[TitheNpcs.gadderanks],
            "Veliaf" to npcTypes[TitheNpcs.veliaf],
            "Veliaf Hurtz" to npcTypes[TitheNpcs.veliaf],
            "Aurel" to npcTypes[StoreNpcs.aurel],
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, TitheNpcs.gadderanks, IN_AID_OF_THE_MYREQUE, wants = { state in GADDERANKS_ARRIVED until GADDERANKS_DEFEATED }) {
                talkGadderanks(it)
            }
            for (juve in TitheNpcs.juvinates) {
                register(npcTypes, juve, IN_AID_OF_THE_MYREQUE, wants = { state == GADDERANKS_ARRIVED }) { talkJuvinate(it) }
            }
            register(npcTypes, TitheNpcs.wiskit, IN_AID_OF_THE_MYREQUE, wants = { state in GADDERANKS_ARRIVED until GADDERANKS_DEFEATED }) {
                talkWiskit(it)
            }
            register(npcTypes, TitheNpcs.wounded, IN_AID_OF_THE_MYREQUE, wants = { state == GADDERANKS_DEFEATED }) { talkWounded(it) }
            register(npcTypes, TitheNpcs.veliaf, IN_AID_OF_THE_MYREQUE, wants = { state == VELIAF_RETURNING && vars[TitheVarBits.visible] == 2 }) {
                talkVeliafInStore(it)
            }
            // Outside their windows (shown only by blood_tithe_visible): their own lines again.
            for (juve in TitheNpcs.juvinates) {
                default(npcTypes, juve) { runSection(it, "Vampyre Juvinate", AGAIN) }
            }
            default(npcTypes, TitheNpcs.gadderanks) { runSection(it, "Gadderanks", AGAIN) }
            default(npcTypes, TitheNpcs.wiskit) { runSection(it, "Wiskit", emptyMap()) }
            default(npcTypes, TitheNpcs.wounded) { mes("Gadderanks is too weak to talk.") } // Authored (not Wiki).
            default(npcTypes, TitheNpcs.veliaf) { mes("Veliaf is heading back to the Hollows.") } // Authored (not Wiki).
        }
        onEvent<NpcKilledEvent> { fighterKilled(this) }
        onPlayerLogout { despawnFight(player) }
        // Back in the store mid-fight (the logout despawned the fighters): the fight resumes, as
        // talking to Wiskit again does. CI 48109668126: the relog after the first kill left none.
        onPlayerLogin { if (fightOn(player) && inStore(player.coords)) startFight(player) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(IN_AID_OF_THE_MYREQUE)

    private fun ProtectedAccess.advance(to: Int) {
        if (state < to) player.setQuestState(IN_AID_OF_THE_MYREQUE, to)
    }

    /* Investigating the store */

    private suspend fun ProtectedAccess.talkGadderanks(npc: Npc) {
        if (state >= FIGHT_STARTED) {
            // Back after a logout mid-fight: the fight resumes (deaths kept).
            runSection(npc, "Gadderanks", AGAIN)
            startFight(player)
            return
        }
        val first = vars[TitheVarBits.gadderanks_chat] == 0
        runSection(npc, "Gadderanks", mapOf("First time talking:" to { first }, "Talking again:" to { !first }))
        vars[TitheVarBits.gadderanks_chat] = 1
        checkAllThree(npc)
    }

    private suspend fun ProtectedAccess.talkJuvinate(npc: Npc) {
        val first = vars[TitheVarBits.juve_chat] == 0
        runSection(npc, "Vampyre Juvinate", mapOf("First time talking:" to { first }, "Talking again:" to { !first }))
        vars[TitheVarBits.juve_chat] = 1
        checkAllThree(npc)
    }

    private suspend fun ProtectedAccess.talkWiskit(npc: Npc) {
        runSection(npc, "Wiskit", emptyMap())
        if (state >= FIGHT_STARTED) {
            // Back after a logout mid-fight (the fighters despawn): the fight resumes, as Gadderanks's.
            startFight(player)
            return
        }
        vars[TitheVarBits.villager_chat] = 1
        checkAllThree(npc)
    }

    private suspend fun ProtectedAccess.checkAllThree(npc: Npc) {
        val all = vars[TitheVarBits.gadderanks_chat] == 1 && vars[TitheVarBits.juve_chat] == 1 && vars[TitheVarBits.villager_chat] == 1
        if (!all || state != GADDERANKS_ARRIVED) return
        val challenge = dialogue.section("After speaking to all three").filterIsInstance<Node.Line>().take(1)
        startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, challenge) }
        advance(FIGHT_STARTED)
        startFight(player)
    }

    /* The fight */

    private fun fightOn(player: Player): Boolean =
        player.questState(IN_AID_OF_THE_MYREQUE) in FIGHT_STARTED until GADDERANKS_DEFEATED

    private fun inStore(at: CoordGrid): Boolean = at.level == 0 && at.chebyshevDistance(STORE) <= STORE_RADIUS

    private fun startFight(player: Player) {
        val key = player.titheKey
        if (fights[key]?.any { it.isSlotAssigned } == true) return
        val deaths = player.vars[TitheVarBits.deaths]
        val spawned = mutableListOf<Npc>()
        for ((index, spot) in FIGHTERS.withIndex()) {
            // Gadderanks is the last to fall: respawn only the fighters still standing.
            if (index < deaths) continue
            val type = TitheNpcs.fighters[index]
            val npc = Npc(npcTypes[type], spot)
            npcRepo.add(npc, FIGHT_TICKS)
            npc.opPlayer2(player, aiInteractions)
            spawned += npc
        }
        fights[key] = spawned
    }

    private fun fighterKilled(event: NpcKilledEvent) {
        if (TitheNpcs.fighters.none { it.id == event.npc.type.id }) return
        val player = event.hero
        val fight = fights[player.titheKey] ?: return
        if (!fight.remove(event.npc)) return
        val state = player.questState(IN_AID_OF_THE_MYREQUE)
        if (state !in FIGHT_STARTED until GADDERANKS_DEFEATED) return
        val deaths = minOf(3, player.vars[TitheVarBits.deaths] + 1)
        VarPlayerIntMapSetter.set(player, TitheVarBits.deaths, deaths)
        if (deaths == 1 && state < VELIAF_HELPED) {
            player.setQuestState(IN_AID_OF_THE_MYREQUE, VELIAF_HELPED)
            fight.firstOrNull()?.say(VELIAF_ARRIVES) // Authored: Veliaf's line, overhead.
        }
        if (deaths >= 3) {
            fights.remove(player.titheKey)
            player.setQuestState(IN_AID_OF_THE_MYREQUE, GADDERANKS_DEFEATED)
            val wounded = Npc(npcTypes[TitheNpcs.wounded], event.npc.coords)
            npcRepo.add(wounded, FIGHT_TICKS)
            fights[player.titheKey] = mutableListOf(wounded)
        }
    }

    private fun despawnFight(player: Player) {
        val fight = fights.remove(player.titheKey) ?: return
        for (npc in fight) if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    /* After the fight */

    private suspend fun ProtectedAccess.talkWounded(npc: Npc) {
        val nodes =
            dialogue.section("After speaking to all three").firstNotNullOf { node ->
                (node as? Node.Action)?.takeIf { it.tag == "After defeating both Vampyres and Gadderanks:" }?.children
            }
        startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, nodes) }
        invAddOrDrop(objRepo, TitheObjs.warhammer, 1)
        despawnFight(player)
        vars[TitheVarBits.visible] = 2
        advance(VELIAF_RETURNING)
    }

    private suspend fun ProtectedAccess.talkVeliafInStore(npc: Npc) {
        runQuestSection(npc, dialogue, "Veliaf", speakers = speakers)
        vars[TitheVarBits.visible] = 3
    }

    private suspend fun ProtectedAccess.runSection(npc: Npc, section: String, conditions: Map<String, () -> Boolean>) =
        runQuestSection(npc, dialogue, section, SimpleQuestHooks(conditions = conditions), speakers)

    companion object {
        /** The two juvinates then Gadderanks ([TitheNpcs.fighters]), in the store (Aurel: 3515,3241). */
        val FIGHTERS = listOf(CoordGrid(3514, 3242, 0), CoordGrid(3516, 3240, 0), CoordGrid(3516, 3242, 0))
        private const val FIGHT_TICKS = 1500
        private val STORE = CoordGrid(3515, 3241, 0)
        private const val STORE_RADIUS = 8
        private val AGAIN: Map<String, () -> Boolean> = mapOf("First time talking:" to { false }, "Talking again:" to { true })
        private const val VELIAF_ARRIVES = "Fear not my friend! I will come to your aid!"
    }
}

/** The fight's per-player key: [Player.userId] (kept by a relog), or a uid stand-in where unset. */
private val Player.titheKey: Long
    get() = runCatching { userId }.getOrElse { -1L - uid.packed }

internal object TitheNpcs : NpcReferences() {
    val gadderanks = find("burgh_gadderanks")
    val juvinates = listOf(find("burgh_vampire_juve1_blood_tithe"), find("burgh_vampire_juve2_blood_tithe"))
    val wiskit = find("burgh_villager_blood_tithe")
    val wounded = find("burgh_gadderanks_wounded")
    val veliaf = find("burgh_rescue_veliaf_hurtz_talk")
    /** Spawn order (a respawn after a logout skips the first `juvinate_deaths`). */
    val fighters =
        listOf(find("burgh_vampire_juve_1_attackable"), find("burgh_vampire_juve_2_attackable"), find("burgh_gadderanks_attackable"))
}

internal object TitheObjs : ObjReferences() {
    val warhammer = find("gadderanks_warhammer")
}

internal object TitheVarBits : VarBitReferences() {
    val visible = find("blood_tithe_visible")
    val gadderanks_chat = find("gadderanks_blood_tithe_chat")
    val juve_chat = find("juve_blood_tithe_chat")
    val villager_chat = find("villager_blood_tithe_chat")
    val deaths = find("juvinate_deaths")
}
