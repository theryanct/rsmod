package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ponts the Bridgemaster, by the Myths' Guild basement's barrier on the ogresses' side (Wiki "Ponts the
 * Bridgemaster": he "guards the bridge and the Magical Barrier"). Talk-to runs his Wiki transcript
 * (Transcript:Ponts the Bridgemaster, ponts.dialogue): three questions, then "No."; with Dragon Slayer II done he
 * lets it go. The talk passes nobody: the barrier (the spec's ds2_guild_dungeon_entrance) does that on its own
 * rules. This server has no free-to-play worlds, so only the quest decides his answer.
 */
class Ds2Ponts @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Ds2Ponts::class.java, "ponts") }

    override fun ScriptContext.startup() {
        with(QuestTalk) { default(npcTypes, Ds2PontsNpcs.ponts, talk = { talk(it) }) }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        val done = { player.isQuestComplete(DRAGON_SLAYER_II) }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        NOT_DONE to { !done() },
                        DONE to { done() },
                    ),
            )
        runQuestSection(npc, dialogue, SECTION, hooks)
    }

    internal companion object {
        const val SECTION = "Standard dialogue"
        const val NOT_DONE = "If the player has not finished Dragon Slayer II, or is on a Free-to-play world:"
        const val DONE = "If the player has finished Dragon Slayer II:"
    }
}

internal object Ds2PontsNpcs : NpcReferences() {
    val ponts = find("myths_guild_dungeon_guard")
}
