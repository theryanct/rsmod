package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.LEADERS_GATHERED
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.MEETING_DONE
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.RECRUIT
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.SEE_ROALD
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.TO_THE_FLEET
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.content.quests.regicide.Regicide
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II: "A World United" (Wiki; Quest Helper ds2 155-170):
 * - 155: King Roald gathers his soldiers and sends you to the other leaders (ds2 160);
 * - 160: Brundt, Sir Amik Varze and King Lathas each agree (`ds2_brundt` / `ds2_amik` /
 *   `ds2_lathas` 1, Quest Helper recruitedX); with all three, ds2 161: Bob and Jardric wait in
 *   Varrock Castle;
 * - 161: the dining room door: the meeting (Ryan's call: dialogue + teleports), ds2 165;
 * - 165: Bob outside: Galvek must die; to the fleet (ds2 170, Quest Helper takeBoatToUngael).
 *
 * Song of the Elves and Darkness of Hallowvale aren't built: their "completed" branches never
 * hold (King Lathas, not Thoros). Bob and Jardric's spots by the dining room are Quest Helper's
 * (3222,3476); Jardric beside him is authored.
 */
class Ds2Leaders
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val spawns: TempSpawns,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private val speakers by lazy {
        mapOf(
            "King Roald" to Ds2LeaderNpcs.meeting_roald,
            "Aeonisig Raispher" to Ds2LeaderNpcs.meeting_aeonisig,
            "Sir Amik Varze" to Ds2LeaderNpcs.meeting_amik,
            "King Lathas" to Ds2LeaderNpcs.meeting_lathas,
            "King Lathas/Thoros" to Ds2LeaderNpcs.meeting_lathas,
            "King Thoros" to Ds2LeaderNpcs.meeting_thoros,
            "King Arthur" to Ds2LeaderNpcs.meeting_arthur,
            "Sir Tiffy Cashien" to Ds2LeaderNpcs.meeting_tiffy,
            "Denulth" to Ds2LeaderNpcs.meeting_denulth,
            "Oneiromancer" to Ds2LeaderNpcs.meeting_oneiromancer,
            "Brundt the Chieftain" to Ds2LeaderNpcs.meeting_brundt,
            "Jardric" to Ds2LeaderNpcs.meeting_jardric,
            "Bob" to Ds2LeaderNpcs.bob,
        )
    }

    private fun conditions(player: Player): Map<String, () -> Boolean> {
        val regicide = player.isQuestComplete(Regicide.REGICIDE)
        return mapOf(
            "If the player has not completed Darkness of Hallowvale:" to { true },
            "If the player has completed Darkness of Hallowvale:" to { false },
            "If the player has completed Regicide but has not completed Song of the Elves:" to { regicide },
            "If the player has not completed Song of the Elves:" to { true },
            "If the player has completed Song of the Elves:" to { false },
            "If the player is not exiled:" to { true },
            "If the player is exiled:" to { false },
        )
    }

    private fun rewrites(player: Player): (String) -> String = { text ->
        text.replace("[Lathas/Thoros]", "Lathas").replace("[Fremennik name]", player.fremennikName)
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, Ds2LeaderNpcs.roald, DRAGON_SLAYER_II, wants = { ds2 in SEE_ROALD until MEETING_DONE }) { talkRoald(it) }
            register(npcTypes, Ds2LeaderNpcs.amik, DRAGON_SLAYER_II, wants = { ds2 in RECRUIT until MEETING_DONE }) {
                recruit(it, Ds2LeaderVarBits.amik, "Talking to Sir Amik Varze", "Talking to Sir Amik Varze again")
            }
            // Lathas only until he agrees: the transcript's "Talking to King Lathas again" is empty.
            register(npcTypes, Ds2LeaderNpcs.lathas, DRAGON_SLAYER_II, wants = { ds2 == RECRUIT && player.vars[Ds2LeaderVarBits.lathas] == 0 }) {
                recruit(it, Ds2LeaderVarBits.lathas, "King Lathas", null)
            }
            register(npcTypes, Ds2LeaderNpcs.brundt, DRAGON_SLAYER_II, wants = { ds2 in RECRUIT until MEETING_DONE }) {
                recruit(it, Ds2LeaderVarBits.brundt, "Brundt the Chieftain", "Talking to Brundt the Chieftain again")
            }
            register(npcTypes, Ds2LeaderNpcs.bob, DRAGON_SLAYER_II, wants = { ds2 in LEADERS_GATHERED until TO_THE_FLEET }) { talkBob(it) }
            register(npcTypes, Ds2LeaderNpcs.jardric, DRAGON_SLAYER_II, wants = { ds2 in LEADERS_GATHERED until MEETING_DONE }) {
                runQuestSection(it, dialogue, "Talking to Jardric before the meeting", speakers = speakers)
            }
        }
        check(onLocOpLabel(locTypes, Ds2LeaderLocs.dining_door, "Open") { openDiningRoom() }) { "DS2: Varrock dining door has no 'Open' op" }
    }

    private fun hooks(player: Player, options: Map<String, suspend () -> Unit> = emptyMap()) =
        SimpleQuestHooks(conditions = conditions(player), options = options, rewrites = rewrites(player))

    private suspend fun ProtectedAccess.elsewhere(npc: Npc) {
        with(QuestTalk) { talkDefault(npc, npc.type) }
    }

    private suspend fun ProtectedAccess.talkRoald(npc: Npc) {
        val other = mapOf<String, suspend () -> Unit>("Talk about something else." to { elsewhere(npc) })
        when (ds2) {
            SEE_ROALD -> {
                var agreed = false
                val hooks = hooks(player, other + ("Talk about the dragon threat." to { agreed = true }))
                runQuestSection(npc, dialogue, "Talking to King Roald", hooks, speakers)
                if (agreed && ds2 == SEE_ROALD) player.setQuestState(DRAGON_SLAYER_II, RECRUIT)
            }
            RECRUIT -> runQuestSection(npc, dialogue, "Talking to King Roald again", hooks(player, other), speakers)
            else -> {
                ensureCompany(player)
                runQuestSection(npc, dialogue, "Talking to King Roald after gathering the leaders", hooks(player, other), speakers)
            }
        }
    }

    /** A leader's "dragon threat" talk: agreed once (their varbit), then their reminder. */
    private suspend fun ProtectedAccess.recruit(npc: Npc, varbit: VarBitType, first: String, again: String?) {
        val agreed = player.vars[varbit] == 1
        if (agreed || ds2 != RECRUIT) {
            // No again section (King Lathas): his entry is only wanted before he agrees.
            if (again != null) {
                val other = otherTopics(npc)
                runQuestSection(npc, dialogue, again, hooks(player, other), speakers)
            }
            return
        }
        var threat = false
        val options = otherTopics(npc) + threatOptions.associateWith { { threat = true } }
        runQuestSection(npc, dialogue, first, hooks(player, options), speakers)
        if (!threat || ds2 != RECRUIT) return
        VarPlayerIntMapSetter.set(player, varbit, 1)
        val all = listOf(Ds2LeaderVarBits.amik, Ds2LeaderVarBits.lathas, Ds2LeaderVarBits.brundt).all { player.vars[it] == 1 }
        if (all) {
            player.setQuestState(DRAGON_SLAYER_II, LEADERS_GATHERED)
            ensureCompany(player)
        }
    }

    private val threatOptions = listOf("Talk about the dragon threat.", "Ask about the dragon threat.")

    private fun ProtectedAccess.otherTopics(npc: Npc): Map<String, suspend () -> Unit> =
        listOf(
                "Talk about something else.",
                "Ask about a Seal of Passage.",
                "Ask about the mountain camp.",
                "Ask about V's Shield.",
                "Ask about anything else.",
            )
            .associateWith { { elsewhere(npc) } }

    /** Bob and Jardric by the dining room (temp npcs: a relog brings them back on the next talk). */
    private fun ensureCompany(player: Player) {
        if (player.questState(DRAGON_SLAYER_II) !in LEADERS_GATHERED until TO_THE_FLEET) return
        spawns.spawn(player, BOB_KEY, Ds2LeaderNpcs.bob, BOB_AT, LIFETIME)
        if (player.questState(DRAGON_SLAYER_II) < MEETING_DONE) spawns.spawn(player, JARDRIC_KEY, Ds2LeaderNpcs.jardric, JARDRIC_AT, LIFETIME)
    }

    private suspend fun ProtectedAccess.openDiningRoom() {
        if (ds2 != LEADERS_GATHERED) {
            // Authored (not Wiki): the room is private until the meeting.
            startDialogue { mesbox("The door is locked.") }
            return
        }
        val (meeting, _) = split()
        telejump(DINING_ROOM)
        startDialogue { QuestDialogueRunner(hooks(player), speakers).run(this, meeting) }
        if (ds2 != LEADERS_GATHERED) return
        player.setQuestState(DRAGON_SLAYER_II, MEETING_DONE)
        spawns.despawn(player, JARDRIC_KEY)
        telejump(OUTSIDE_DINING)
        ensureCompany(player)
    }

    private suspend fun ProtectedAccess.talkBob(npc: Npc) {
        when (ds2) {
            MEETING_DONE -> {
                val (_, outside) = split()
                startDialogue(npc) { QuestDialogueRunner(hooks(player), speakers).run(this, outside) }
                if (ds2 == MEETING_DONE) {
                    player.setQuestState(DRAGON_SLAYER_II, TO_THE_FLEET)
                    spawns.despawn(player, BOB_KEY)
                }
            }
            else -> runQuestSection(npc, dialogue, "Talking to Bob before the meeting", hooks(player), speakers)
        }
    }

    /** "Meeting Between Leaders" to Bob's "Could I have a word with you outside"; then outside. */
    private fun split(): Pair<List<Node>, List<Node>> {
        val nodes = dialogue.section("Meeting Between Leaders")
        val word = nodes.indexOfFirst { it is Node.Line && it.speaker == "Bob" && it.text.startsWith("Could I have a word with you outside") }
        check(word >= 0) { "DS2: no Bob's word in the meeting" }
        return nodes.take(word + 1) to nodes.drop(word + 1)
    }

    companion object {
        /** Varrock Castle's dining room door (Quest Helper enterVarrockDiningRoom 3222,3479). */
        val DINING_DOOR: CoordGrid = CoordGrid(3222, 3479, 0) // Quest Helper DragonSlayerII.java:962 (3222,3479,0).
        val DINING_ROOM: CoordGrid = CoordGrid(3222, 3480, 0) // Authored: inside the door, by the table.
        val OUTSIDE_DINING: CoordGrid = CoordGrid(3222, 3478, 0) // Authored.
        /** Quest Helper talkToBobAfterDiningRoom. */
        val BOB_AT: CoordGrid = CoordGrid(3222, 3476, 0) // Quest Helper DragonSlayerII.java:963 (3222,3476,0).
        val JARDRIC_AT: CoordGrid = CoordGrid(3224, 3476, 0) // Authored.
        private const val BOB_KEY = "ds2_bob_varrock"
        private const val JARDRIC_KEY = "ds2_jardric_varrock"
        private const val LIFETIME = 6000
    }
}

internal object Ds2LeaderLocs : LocReferences() {
    val dining_door = find("ds2_varrock_door")
}

internal object Ds2LeaderVarBits : VarBitReferences() {
    val brundt = find("ds2_brundt")
    val amik = find("ds2_amik")
    val lathas = find("ds2_lathas")
}

internal object Ds2LeaderNpcs : NpcReferences() {
    val roald = find("king_roald")
    val amik = find("sir_amik_varze")
    val lathas = find("kinglathas_vis")
    val brundt = find("viking_brundt_child")
    val bob = find("death_growncat_black_child")
    val jardric = find("jardric_lithkren")
    val meeting_roald = find("ds2_meeting_king_roald")
    val meeting_aeonisig = find("ds2_meeting_aeonisig_raispher")
    val meeting_amik = find("ds2_meeting_sir_amik_varze")
    val meeting_lathas = find("ds2_meeting_king_lathas")
    val meeting_thoros = find("ds2_meeting_king_thoros")
    val meeting_arthur = find("ds2_meeting_king_arthur")
    val meeting_tiffy = find("ds2_meeting_sir_tiffy_cashien")
    val meeting_denulth = find("ds2_meeting_denulth")
    val meeting_oneiromancer = find("ds2_meeting_oneiromancer")
    val meeting_brundt = find("ds2_meeting_brundt")
    val meeting_jardric = find("ds2_meeting_jardric")
}
