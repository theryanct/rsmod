package org.rsmod.content.minigames.gotr

import jakarta.inject.Inject
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Catalytic Guardian in the Temple of the Eye (Wiki "Catalytic Guardian": options Talk-to, Travel; "It transports
 * players to the Scar"). Talk-to is the Wiki's dialogue after Desert Treasure II (Transcript:Catalytic Guardian); Travel
 * goes straight there.
 *
 * Not built: the DT2 gate (rsmod-backlog#1466). The cache shows him only as DT2 goes on (his base npc,
 * `dt2_catalytic_guardian`, has no options), so the form with both options is spawned for everyone (npcs.toml, the
 * Wiki's map pin), as Vardorvis's rocks are placed in their option form.
 *
 * Where the Scar lands is authored (the Wiki gives no tile): the open tile in the middle of the Abyssal Rift's east
 * face (the rift is 1x7 at 2011,6432-6438 on the cache map), the rift Enter's own spot back (loc_transports_hand.tsv).
 */
class CatalyticGuardian @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        // Talk-to: the Wiki's dialogue after Desert Treasure II (Transcript:Catalytic Guardian). The talk is a named
        // argument so the op coverage scan (tools/quest-check/op_coverage.py TALK_RE) reads this as the npc's Talk-to.
        with(QuestTalk) { default(npcTypes, CatalyticGuardianNpcs.guardian, talk = { talk(it) }) }
        onOpNpc3(CatalyticGuardianNpcs.guardian) { travel() }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        startDialogue(npc) { ask() }
    }

    private suspend fun Dialogue.ask() {
        chatNpc(neutral, "Do you wish to return to the Scar?")
        if (choice2("Yes.", true, "No.", false)) {
            chatPlayer(neutral, "Yes.")
            chatNpc(neutral, "Very well. Good luck.")
            access.travel()
        } else {
            chatPlayer(neutral, "No.")
            chatNpc(neutral, "Speak to me again if you do.")
        }
    }

    private fun ProtectedAccess.travel() {
        telejump(SCAR_LANDING)
    }

    public companion object {
        /** In front of the Abyssal Rift (the cache map), on the way east to the camp. */
        val SCAR_LANDING: CoordGrid = CoordGrid(2012, 6435, 0)
    }
}

internal object CatalyticGuardianNpcs : NpcReferences() {
    val guardian = find("dt2_catalytic_guardian_2ops")
}
