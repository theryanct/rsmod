package org.rsmod.content.other.diaries.mosleharmless

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Talk-to on the pirates of Mos Le'Harmless (theryanct/rsmod-backlog#987): OSRS Wiki
 * "Transcript:Pirate (Mos Le'Harmless)", "Standard dialogue", word for word from the raw wikitext
 * (mos_le_harmless_pirates.dialogue). The 20 versions of "Pirate (Mos Le'Harmless)" are ids
 * 4023-4042 (Wiki infobox): fever_pirate_island_01..10 and fever_pirate_millitia_01..10.
 * - Without the Book o' Piracy in the inventory: the pirate-slang chat (Wiki "Book o' Piracy":
 *   players "must be carrying this book in their inventory to understand what other pirates are
 *   saying").
 * - With it: one of the transcript's 20 chats ("Pirate 1..20", here "Dialogue 1..20" variants), at
 *   random. Authored (not Wiki): the random pick, since the Wiki doesn't say which pirate says which.
 * - Pirate 16's "[, sir/, miss]" is the body-type pair (sir for body type A); "{{sic}}" was dropped.
 *
 * Here and not in quests/cabinfever: the pirates aren't part of the quest, the quests module takes
 * no new scripts (template gate), and there is no Morytania area module yet.
 */
class MosLeHarmlessPirates @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    private val dialogue: QuestDialogue by lazy {
        QuestDialogue.load(MosLeHarmlessPirates::class.java, DIALOGUE)
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            for (pirate in HarmlessNpcs.pirates) default(npcTypes, pirate) { talk(it) }
        }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        val section = if (invTotal(inv, HarmlessObjs.piracy_book) > 0) WITH_BOOK else WITHOUT_BOOK
        val title = if (player.appearance.bodyType == constants.bodytype_a) ", sir" else ", miss"
        runQuestSection(npc, dialogue, section, SimpleQuestHooks(rewrites = { it.replace(SIR_MISS, title) }))
    }

    private companion object {
        const val DIALOGUE = "mos_le_harmless_pirates"
        const val WITH_BOOK = "Talking to a pirate on Mos Le'Harmless with the Book o' Piracy"
        const val WITHOUT_BOOK = "Talking to a pirate on Mos Le'Harmless without the Book o' Piracy"
        const val SIR_MISS = "[, sir/, miss]"
    }
}

internal object HarmlessObjs : ObjReferences() {
    val piracy_book = find("fever_piracy_book")
}

internal object HarmlessNpcs : NpcReferences() {
    val pirates =
        listOf(
            find("fever_pirate_island_01"),
            find("fever_pirate_island_02"),
            find("fever_pirate_island_03"),
            find("fever_pirate_island_04"),
            find("fever_pirate_island_05"),
            find("fever_pirate_island_06"),
            find("fever_pirate_island_07"),
            find("fever_pirate_island_08"),
            find("fever_pirate_island_09"),
            find("fever_pirate_island_10"),
            find("fever_pirate_millitia_01"),
            find("fever_pirate_millitia_02"),
            find("fever_pirate_millitia_03"),
            find("fever_pirate_millitia_04"),
            find("fever_pirate_millitia_05"),
            find("fever_pirate_millitia_06"),
            find("fever_pirate_millitia_07"),
            find("fever_pirate_millitia_08"),
            find("fever_pirate_millitia_09"),
            find("fever_pirate_millitia_10"),
        )
}
