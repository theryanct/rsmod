package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons chapter 4, strict (every live script), on the real map: from stage 5 at the surface through the
 * passage into Cam Torum (6), Jessamine's offer (7), through Cam Torum's north passage into the ruins (8), the murals
 * in Quest Helper's order (Attala, then Zuma: pmoon_murals_inspected 1, 2) and Jessamine's task (10). A chat closed
 * before its line (Jessamine's offer, Attala's and Zuma's murals, Jessamine's task) moves nothing and plays again; Zuma
 * before Attala moves nothing; a relog keeps each stage and the murals. The cast's world spawns (the quests' npcs.toml)
 * are staged, as playthroughs load no world spawns.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsRuinsPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    @Test
    fun GameTestState.`perilous moons chapter 4 played from cam torum to the camps`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                stageTheCast()
                forceState(PerilousMoons.CAM_TORUM)
                standAt(SURFACE_STAND, teleport = true)
                locOp(BOX, OP, near = SURFACE, radius = 0)
                expectState(PerilousMoons.CAM_TORUM_2)
                // In Cam Torum: Jessamine, her offer closed before its option, then taken.
                standAt(JESS_CAMTORUM.translate(0, -1))
                talkAndClose(JESS_VIS, closeAfter = 3, at = JESS_CAMTORUM)
                expectState(PerilousMoons.CAM_TORUM_2)
                // The menu comes back after her offer: every option read, then Goodbye.
                talk(
                    JESS_VIS,
                    at = JESS_CAMTORUM,
                    options = listOf("Can I be of any help with the dig?", "How come the dwarves let you in?", "Goodbye."),
                )
                expectState(PerilousMoons.TO_NEYPOTZLI)
                relogHere()
                expectState(PerilousMoons.TO_NEYPOTZLI)
                talk(JESS_VIS, at = JESS_CAMTORUM, options = listOf("How come the dwarves let you in?", "Goodbye."))
                talk(ATTALA_VIS, at = ATTALA_CAMTORUM, options = listOf("Goodbye."))
                talk(ZUMA_VIS, at = ZUMA_CAMTORUM, options = listOf("Goodbye."))
                expectState(PerilousMoons.TO_NEYPOTZLI)
                // Into the ruins.
                standAt(RUINS_STAND)
                locOp(BOX, OP, near = RUINS, radius = 0)
                expectState(PerilousMoons.MURALS)
                relogHere()
                expectState(PerilousMoons.MURALS)
                talk(BUILDERS_VIS, at = BUILDERS)
                talk(JESS_VIS, at = JESS_DUNGEON)
                talk(ZUMA_VIS, at = ZUMA_DUNGEON)
                expectVarbit(MURALS_VAR, 0)
                // Attala's mural closed before her last line, then heard.
                talkAndClose(ATTALA_VIS, closeAfter = 3, at = ATTALA_DUNGEON)
                expectVarbit(MURALS_VAR, 0)
                talk(ATTALA_VIS, at = ATTALA_DUNGEON)
                expectVarbit(MURALS_VAR, 1)
                relogHere()
                expectVarbit(MURALS_VAR, 1)
                talkAndClose(ZUMA_VIS, closeAfter = 3, at = ZUMA_DUNGEON)
                expectVarbit(MURALS_VAR, 1)
                talk(ZUMA_VIS, at = ZUMA_DUNGEON)
                expectVarbit(MURALS_VAR, 2)
                expectState(PerilousMoons.MURALS)
                // Jessamine's task closed before its line, then heard.
                talkAndClose(JESS_VIS, closeAfter = 3, at = JESS_DUNGEON)
                expectState(PerilousMoons.MURALS)
                talk(JESS_VIS, at = JESS_DUNGEON)
                expectState(PerilousMoons.CAMPS)
                relogHere()
                expectState(PerilousMoons.CAMPS)
                talk(JESS_VIS, at = JESS_DUNGEON)
                talk(ATTALA_VIS, at = ATTALA_DUNGEON)
                talk(ZUMA_VIS, at = ZUMA_DUNGEON)
                expectState(PerilousMoons.CAMPS)
            }
        )
    }

    private fun PlaythroughBuilder.stageTheCast() {
        worldNpc("pmoon_jessica_camtorum", JESS_CAMTORUM)
        worldNpc("pmoon_attala_camtorum", ATTALA_CAMTORUM)
        worldNpc("pmoon_zuma_camtorum", ZUMA_CAMTORUM)
        worldNpc("pmoon_jessica_dungeon", JESS_DUNGEON)
        worldNpc("pmoon_attala_dungeon", ATTALA_DUNGEON)
        worldNpc("pmoon_zuma_dungeon", ZUMA_DUNGEON)
        worldNpc("pmoon_digsite_workers_noplank", BUILDERS)
    }

    private companion object {
        const val OP = "Pass-through"
        const val BOX = "pmoon_telebox"
        const val JESS_VIS = "pmoon_jessica_vis"
        const val ATTALA_VIS = "pmoon_attala_vis"
        const val ZUMA_VIS = "pmoon_zuma_vis"
        const val BUILDERS_VIS = "pmoon_digsite_workers_noplank_vis"
        const val MURALS_VAR = "pmoon_murals_inspected"

        val SURFACE = CoordGrid(1435, 3129, 0)
        val SURFACE_STAND = CoordGrid(1435, 3128, 0)
        val RUINS = CoordGrid(1439, 9600, 1)
        val RUINS_STAND = CoordGrid(1439, 9599, 1)

        /** The quests' npcs.toml spawns. */
        val JESS_CAMTORUM = CoordGrid(1441, 9596, 1)
        val ATTALA_CAMTORUM = CoordGrid(1438, 9596, 1)
        val ZUMA_CAMTORUM = CoordGrid(1441, 9593, 1)
        val JESS_DUNGEON = CoordGrid(1440, 9639, 1)
        val ATTALA_DUNGEON = CoordGrid(1433, 9632, 1)
        val ZUMA_DUNGEON = CoordGrid(1447, 9632, 1)
        val BUILDERS = CoordGrid(1433, 9637, 1)
    }
}
