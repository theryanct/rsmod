package org.rsmod.content.quests.eyesofglouphrie

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.EYES_OF_GLOUPHRIE
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Hazelmere's standard dialogue (Transcript:Hazelmere): gibberish before The Eyes of Glouphrie,
 * the mind-meld chat after it. A [QuestTalk.default], so The Grand Tree and The Eyes of Glouphrie
 * still claim him while they want him; without it Talk-to ran nothing whenever neither did.
 * Lives in EoG's package because his chat turns on EoG; it never moves a quest's state.
 * (The Path of Glouphrie's chat waits for that quest.)
 */
class HazelmereTalk @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    private val dialogue: QuestDialogue by lazy { QuestDialogue.load(HazelmereTalk::class.java, "hazelmere") }

    override fun ScriptContext.startup() {
        with(QuestTalk) { default(npcTypes, HazelmereNpcs.hazelmere) { talk(it) } }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        if (!player.isQuestComplete(EYES_OF_GLOUPHRIE)) {
            runQuestSection(npc, dialogue, "Before The Eyes of Glouphrie")
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has a crystal saw seed:" to { carries(EogObjs.saw_seed) },
                        "If the player has a crystal saw:" to { carries(EogObjs.crystal_saw) },
                    )
            )
        runQuestSection(npc, dialogue, "After The Eyes of Glouphrie", hooks)
    }
}

internal object HazelmereNpcs : NpcReferences() {
    val hazelmere = find("grandtree_hazelmere")
}
