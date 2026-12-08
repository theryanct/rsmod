package org.rsmod.content.quests.zulandra

import jakarta.inject.Inject
import org.rsmod.api.player.events.BossEntryOverrides
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.regicide.Regicide
import org.rsmod.content.quests.regicide.Regicide.Companion.REGICIDE
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Zul-Andra: the way to Zulrah (Wiki "Zulrah", "Transcript:High Priestess Zul-Harcinqa",
 * "Transcript:Priestess Zul-Gwenwynig"). Regicide "to the point of reaching Port Tyras" (Tyras'
 * camp found), then High Priestess Zul-Harcinqa accepts the player as the sacrifice in the gnome
 * child's place, once (cache varbit `snakeboss_info`; the boat and the priestess are multis on it).
 * Then Priestess Zul-Gwenwynig takes the player to the shrine: her "Yes, let's go." or the boat's
 * "Return to Zulrah's shrine?" enter content/bosses' Zulrah arena (BossEntryOverrides "zulrah").
 * No cost per trip (Ryan's boss rule): the unlock is one-time.
 * `snakeboss_info` here: 0 not offered, [OFFERED] offered, [VISITED] been to the shrine (values
 * Authored: the cache's 3+ is the item-retrieval multi, not built).
 * Not built: Zul-Gwenwynig's item retrieval (Collect), the fairy ring/stepping-stone route checks.
 */
public class ZulAndra @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    private val harcinqaDialogue by lazy { QuestDialogue.load(ZulAndra::class.java, "zul_harcinqa") }
    private val gwenwynigDialogue by lazy { QuestDialogue.load(ZulAndra::class.java, "zul_gwenwynig") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "High Priestess Zul-Harcinqa" to ZulAndraNpcs.harcinqa,
            "Priestess Zul-Gwenwynig" to ZulAndraNpcs.gwenwynig,
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, ZulAndraNpcs.harcinqa) { harcinqa(it) }
            default(npcTypes, ZulAndraNpcs.gwenwynig) { gwenwynig(it) }
        }
        BossEntryOverrides[BOSS_KEY] = { board() }
    }

    private val ProtectedAccess.info: Int
        get() = player.vars[ZulAndraVarBits.info]

    private fun ProtectedAccess.setInfo(value: Int) {
        if (info < value) VarPlayerIntMapSetter.set(player, ZulAndraVarBits.info, value)
    }

    private val ProtectedAccess.reachedTyras: Boolean
        get() = player.questState(REGICIDE) >= Regicide.CAMP_FOUND

    private val ProtectedAccess.killedZulrah: Boolean
        get() = (player.collectionLog.kills[KC_NAME] ?: 0) > 0

    /* High Priestess Zul-Harcinqa */

    private suspend fun ProtectedAccess.harcinqa(npc: Npc) {
        when {
            info == 0 -> {
                val hooks =
                    SimpleQuestHooks(
                        options = mapOf("I won't let you sacrifice him - take me instead!" to { setInfo(OFFERED) }),
                    )
                runQuestSection(npc, harcinqaDialogue, "Current dialogue", hooks, speakers)
            }
            info == OFFERED ->
                runQuestSection(npc, harcinqaDialogue, "Talking to her after offering yourself as a sacrifice but before having encountered Zulrah", speakers = speakers)
            else -> runQuestSection(npc, harcinqaDialogue, "Standard dialogue", speakers = speakers)
        }
    }

    /* Priestess Zul-Gwenwynig and the sacrificial boat */

    private suspend fun ProtectedAccess.gwenwynig(npc: Npc?) {
        when {
            info == 0 -> runQuestSection(npc, gwenwynigDialogue, "Talking to her before offering yourself as a sacrifice", speakers = speakers)
            info == OFFERED -> {
                var go = false
                val hooks = SimpleQuestHooks(options = mapOf("Yes, let's go." to { go = true }))
                runQuestSection(npc, gwenwynigDialogue, "Talking to her after offering yourself as a sacrifice", hooks, speakers)
                if (go) toShrine()
            }
            killedZulrah -> runQuestSection(npc, gwenwynigDialogue, "Standard dialogue", speakers = speakers)
            else -> {
                var go = false
                val hooks = SimpleQuestHooks(options = mapOf("Yes." to { go = true }))
                runQuestSection(
                    npc,
                    gwenwynigDialogue,
                    "Talking to her before after offering yourself as a sacrifice, but before killing Zulrah",
                    hooks,
                    speakers,
                )
                if (go) toShrine()
            }
        }
    }

    /** The boat's Board (the arena entry op): true when handled here, false to let the arena take the player in. */
    private suspend fun ProtectedAccess.board(): Boolean {
        if (!reachedTyras) {
            // Authored (not Wiki): the Wiki only says every way here needs Regicide.
            mes("You need to have made your way to Port Tyras during Regicide to board this boat.")
            return true
        }
        when (info) {
            0 -> {
                runQuestSection(null, gwenwynigDialogue, "Attempting to board the boat before offering yourself as a sacrifice", speakers = speakers)
                return true
            }
            OFFERED -> {
                var go = false
                val hooks = SimpleQuestHooks(options = mapOf("Yes, let's go." to { go = true }))
                runQuestSection(null, gwenwynigDialogue, "Talking to her after offering yourself as a sacrifice", hooks, speakers)
                if (!go) return true
                setInfo(VISITED)
                return false
            }
        }
        // The Wiki transcript's prompt for a return trip.
        return !choice2("Yes.", true, "No.", false, title = "Return to Zulrah's shrine?")
    }

    private suspend fun ProtectedAccess.toShrine() {
        if (!reachedTyras) return
        setInfo(VISITED)
        BossEntryOverrides.enter(BOSS_KEY, this)
    }

    public companion object {
        const val BOSS_KEY = "zulrah"
        /** The collection log's kill count key (BossToolkit kcName). */
        const val KC_NAME = "zulrah"
        const val OFFERED = 1
        const val VISITED = 2
    }
}

internal object ZulAndraNpcs : NpcReferences() {
    val harcinqa = find("snakeboss_highpriest")
    val gwenwynig = find("snakeboss_priest_1op")
}

internal object ZulAndraVarBits : VarBitReferences() {
    val info = find("snakeboss_info")
}
