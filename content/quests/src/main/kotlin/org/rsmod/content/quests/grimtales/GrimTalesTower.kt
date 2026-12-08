package org.rsmod.content.quests.grimtales

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.thievingLvl
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.grimtales.GrimTales.Companion.GRIM_TALES
import org.rsmod.content.quests.grimtales.GrimTales.Companion.ITEMS
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Grim Tales part 2: Rupert's tower south-east of Goblin Village (Wiki walkthrough, Transcript;
 * Quest Helper `grim_dwarfquest` 5 / 10 / 15 / 20 and `grim_beard_climb`).
 *
 * The crumbling wall (2971,3462) needs 58 Thieving or Miazrqa hears you. Talking into the drain pipe
 * (2966,3465) meets Rupert (5); "I could try and climb up." / "Is there anything up there that can
 * help?" has him let down his beard (10, `grim_beard_climb` 2). The beard (2968,3464) climbs to the
 * top floor, where Rupert at the south window explains the witch and the stolen helmet (15) and
 * the window's beard climbs back down. The tower doors and the top trapdoor stay locked. Miazrqa
 * is rude before then; her pendant (20+) is part 3.
 *
 * Authored: the wall and beard landing tiles (either side of the wall; beside the beard's foot;
 * inside the top floor).
 */
class GrimTalesTower @Inject constructor(private val npcTypes: NpcTypeList, private val locTypes: LocTypeList) :
    PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(GrimTales::class.java, "grimtales") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, GttNpcs.miazrqa, GRIM_TALES, wants = { state == ITEMS && vars[GttVarBits.dwarfquest] < TOLD }) {
                talkMiazrqa(it)
            }
        }
        onOpNpcU(GttNpcs.miazrqa) { runQuestSection(it.npc, dialogue, "Using any item on Miazrqa", speakers = speakers()) }
        onLocOpLabel(locTypes, GttLocs.wall, "Climb-over") { climbWall() }
        onLocOpLabel(locTypes, GttLocs.pipe, "Talk-into") { talkPipe() }
        onLocOpLabel(locTypes, GttLocs.beard_bottom, "Climb up") { climbBeard() }
        for (window in GttLocs.beard_windows) {
            onLocOpLabel(locTypes, window, "Talk-to") { talkRupertInTower() }
            onLocOpLabel(locTypes, window, "Climb-down") { climbDown() }
        }
        for (door in GttLocs.doors) onLocOpLabel(locTypes, door, "Open") { lockedDoor() }
        onLocOpLabel(locTypes, GttLocs.trapdoor, "Open") {
            runQuestSection(null, dialogue, "Attempting to leave the tower through the trapdoor")
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(GRIM_TALES)

    private fun speakers() =
        mapOf(
            "Drain pipe" to npcTypes[GttNpcs.rupert_pipe],
            "Miazrqa" to npcTypes[GttNpcs.miazrqa],
            "Rupert the Beard" to npcTypes[GttNpcs.rupert_tower],
        )

    private suspend fun ProtectedAccess.talkMiazrqa(npc: Npc) {
        val section =
            when (vars[GttVarBits.dwarfquest]) {
                0 -> "Talking to Miazrqa before speaking with Rupert"
                PIPE_TALKED -> "Speaking with Miazrqa after first dialogue with Rupert"
                else -> "Speaking to Miazrqa about letting Rupert out before entering the tower"
            }
        runQuestSection(npc, dialogue, section, speakers = speakers())
    }

    private suspend fun ProtectedAccess.climbWall() {
        if (player.thievingLvl < THIEVING) {
            runQuestSection(null, dialogue, "Trying to climb the crumbled wall without the thieving level", speakers = speakers())
            return
        }
        delay(1)
        telejump(if (player.coords.x >= WALL_X) WALL_INSIDE else WALL_OUTSIDE)
    }

    private suspend fun ProtectedAccess.talkPipe() {
        val quest = vars[GttVarBits.dwarfquest]
        when {
            state != ITEMS || quest == 0 -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player hasn't spoken to Rupert before starting the quest:" to { vars[GttVarBits.dwarfspoken] == 0 },
                                "If the player has previously spoken to Rupert before starting the quest:" to { vars[GttVarBits.dwarfspoken] == 1 },
                            )
                    )
                runQuestSection(null, dialogue, "Speaking to Rupert through the pipe", hooks, speakers())
                vars[GttVarBits.dwarfspoken] = 1
                if (state == ITEMS && vars[GttVarBits.dwarfquest] == 0) vars[GttVarBits.dwarfquest] = PIPE_TALKED
            }
            quest == PIPE_TALKED -> {
                val hooks =
                    SimpleQuestHooks(
                        actions =
                            mapOf(
                                "Rupert's beard is let down." to {
                                    vars[GttVarBits.dwarfquest] = BEARD_DOWN
                                    vars[GttVarBits.beard_climb] = BEARD_OUT
                                }
                            )
                    )
                runQuestSection(null, dialogue, "Speaking to Rupert again", hooks, speakers())
            }
            else -> runQuestSection(null, dialogue, "Speaking to Rupert through the drain pipe after he let down his beard", speakers = speakers())
        }
    }

    private suspend fun ProtectedAccess.climbBeard() {
        if (vars[GttVarBits.beard_climb] < BEARD_OUT) return
        runQuestSection(null, dialogue, "Climbing up Rupert's beard")
        telejump(TOWER_TOP)
    }

    private suspend fun ProtectedAccess.climbDown() {
        runQuestSection(null, dialogue, "Climbing down Rupert's beard")
        telejump(BEARD_FOOT)
    }

    private suspend fun ProtectedAccess.talkRupertInTower() {
        if (vars[GttVarBits.dwarfquest] == BEARD_DOWN) {
            runQuestSection(null, dialogue, "Speaking to Rupert in the tower", speakers = speakers())
            vars[GttVarBits.dwarfquest] = TOLD
            return
        }
        GrimTalesHooks.rupertInTower?.invoke(this) ?: runQuestSection(null, dialogue, "Speaking to Rupert again (2)", speakers = speakers())
    }

    private suspend fun ProtectedAccess.lockedDoor() {
        runQuestSection(null, dialogue, "Attempting to enter the tower door", speakers = speakers())
    }

    companion object {
        const val PIPE_TALKED = 5
        const val BEARD_DOWN = 10
        const val TOLD = 15
        const val BEARD_OUT = 2
        const val THIEVING = 58

        /** The crumbling wall is at x 2971; inside the courtyard is west. */
        const val WALL_X = 2972
        val WALL_INSIDE = CoordGrid(2970, 3462, 0)
        val WALL_OUTSIDE = CoordGrid(2972, 3462, 0)
        /** Beside the beard's foot (2968,3464) and inside the top floor by the south window. */
        val BEARD_FOOT = CoordGrid(2968, 3463, 0)
        val TOWER_TOP = CoordGrid(2968, 3468, 2)
    }
}

internal object GttNpcs : NpcReferences() {
    val miazrqa = find("grim_miazrqa")
    val rupert_pipe = find("grim_rupert_pipe")
    val rupert_tower = find("grim_rupert_visible_intower")
}

internal object GttLocs : LocReferences() {
    val wall = find("grim_watchtower_courtyard_wall_jump")
    val pipe = find("grim_watchtower_03_pipe")
    val beard_bottom = find("grim_watchtower_beard_bottom")
    val beard_windows =
        listOf(
            find("grim_watchtower_top_wall_window_pipe_dwarf_beard_out"),
            find("grim_watchtower_top_wall_window_pipe_dwarf_beard_out_talking"),
        )
    val doors = listOf(find("grim_watchtower_door_front"), find("grim_watchtower_door_back"))
    val trapdoor = find("grim_trapdoor_closed")
}

internal object GttVarBits : VarBitReferences() {
    val dwarfquest = find("grim_dwarfquest")
    val dwarfspoken = find("grim_dwarfspoken")
    val beard_climb = find("grim_beard_climb")
}
