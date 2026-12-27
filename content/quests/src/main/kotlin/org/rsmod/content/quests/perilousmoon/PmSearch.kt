package org.rsmod.content.quests.perilousmoon

import jakarta.inject.Singleton
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext
import kotlin.math.abs

/**
 * Chapter 7, the talisman search (17 -> 19; Wiki: "use the east/west pulling talisman to find the column and the
 * north/south pulling talisman to find the row"). Locate on an infused talisman inside Neypotzli tells the way to the
 * spot along its own axis; at the spot, either one plays the Transcript's "Locating the talismans at the correct
 * position": Eyatlalli appears (18, as she does) and leaves at "The icosahedron..." (19). A chat closed in between keeps
 * 18, and Locate at the spot plays the scene again.
 *
 * Simplified (PERILOUS_MOONS_WIP.md, the owner's list): one spot for every player, Quest Helper's 3x3 around
 * [SPOT]; the earth talisman pulls east or west, the water one north or south (the Wiki doesn't say which); the
 * Locate messages are authored (the Wiki gives none); Eyatlalli speaks from her chathead, no npc walks in, and the
 * screen doesn't shake.
 */
@Singleton
class PmSearch {
    private val dialogue by lazy { QuestDialogue.load(PerilousMoons::class.java, PerilousMoons.SPEC) }

    fun ScriptContext.bindSearch() {
        onOpHeld1(PmSearchObjs.infused_earth) { locate(eastWest = true) }
        onOpHeld1(PmSearchObjs.infused_water) { locate(eastWest = false) }
    }

    private suspend fun ProtectedAccess.locate(eastWest: Boolean) {
        val state = player.questState(PERILOUS_MOONS)
        if (state !in PerilousMoons.SEARCH..PerilousMoons.EYATLALLI_FOUND) {
            mes("The talisman lies still in your hand.") // authored
            return
        }
        val at = player.coords
        if (!inNeypotzli(at)) {
            mes("The talisman doesn't pull in any direction here.") // authored
            return
        }
        if (atSpot(at)) {
            meet()
            return
        }
        val off = if (eastWest) SPOT.x - at.x else SPOT.z - at.z
        val pull =
            when {
                abs(off) <= 1 -> if (eastWest) "doesn't pull east or west." else "doesn't pull north or south."
                eastWest -> if (off > 0) "pulls you to the east." else "pulls you to the west."
                else -> if (off > 0) "pulls you to the north." else "pulls you to the south."
            }
        mes("The talisman $pull") // authored
    }

    private suspend fun ProtectedAccess.meet() {
        if (player.questState(PERILOUS_MOONS) == PerilousMoons.SEARCH) {
            player.setQuestState(PERILOUS_MOONS, PerilousMoons.EYATLALLI_FOUND)
        }
        val hooks = LeavesAt(player)
        startDialogue { QuestDialogueRunner(hooks, SPEAKERS).run(this, dialogue.section(SCENE)) }
    }

    /** Eyatlalli has gone once her last line shows: 19 then, so a chat closed on it keeps the scene done. */
    private class LeavesAt(private val player: Player) : QuestDialogueHooks {
        override suspend fun Dialogue.onLine(text: String) {
            if (text == LAST && player.questState(PERILOUS_MOONS) == PerilousMoons.EYATLALLI_FOUND) {
                player.setQuestState(PERILOUS_MOONS, PerilousMoons.SHAKING)
            }
        }
    }

    internal companion object {
        const val SCENE = "Locating the talismans at the correct position"
        const val LAST = "The icosahedron..."

        /** Quest Helper's spot (the middle of its 3x3). */
        val SPOT = CoordGrid(1525, 9580, 0)

        private val SPEAKERS by lazy { mapOf("Eyatlalli" to PmNpcs.eyatlalli_vis) }

        fun atSpot(at: CoordGrid): Boolean =
            at.level == SPOT.level && abs(at.x - SPOT.x) <= 1 && abs(at.z - SPOT.z) <= 1

        /** Neypotzli's caverns (level 0) and its antechamber (level 1): the quest's own tiles span these. */
        fun inNeypotzli(at: CoordGrid): Boolean =
            when (at.level) {
                0 -> at.x in 1330..1550 && at.z in 9550..9740
                1 -> at.x in 1415..1465 && at.z in 9605..9660
                else -> false
            }
    }
}

internal object PmSearchObjs : ObjReferences() {
    val infused_earth: ObjType = find("infused_earth_talisman")
    val infused_water: ObjType = find("infused_water_talisman")
}
