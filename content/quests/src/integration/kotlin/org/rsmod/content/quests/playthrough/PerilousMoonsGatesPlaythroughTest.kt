package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons at the gates of Cam Torum (0 -> 5), strict (every live script), on the real map, no stage set: the
 * builders' chat, Attala and Zuma's refusal without the requirements and the start with them, the reminder at 2, the
 * quest's Sulphur Nagua fought to death at 2, and the return to Attala. A start chat closed before "Yes." stays 0;
 * a return closed before the builder's line on Jess stays 4 and plays again; a relog keeps each stage.
 * The cast's world spawns (the quests' npcs.toml) are staged, as playthroughs load no world spawns.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsGatesPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    @Test
    fun GameTestState.`perilous moons the gates played from the start to cam torum`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                combat = true
                atTheGates()
                meetRequirements()
                talk(BUILDERS_VIS, at = BUILDERS, options = listOf("Goodbye."))
                expectState(0)
                // "Talking to Zuma or Attala": the scene's opening, then closed before "Yes.".
                talkAndClose(ATTALA_VIS, closeAfter = 3, at = ATTALA)
                expectState(0)
                talk(ATTALA_VIS, at = ATTALA, options = listOf("Yes."))
                expectState(PerilousMoons.STARTED)
                relogHere()
                expectState(PerilousMoons.STARTED)
                talk(ZUMA_VIS, at = ZUMA)
                expectState(PerilousMoons.STARTED)
                worldNpc(NAGUA, NAGUA_SPAWN)
                standAt(NAGUA_SPAWN.translate(-1, -1), teleport = true)
                fightToDeath(NAGUA, CombatStats.END_GAME, at = NAGUA_SPAWN)
                expectState(PerilousMoons.NAGUA_DEAD)
                relogHere()
                expectState(PerilousMoons.NAGUA_DEAD)
                standAt(ATTALA.translate(0, -1), teleport = true)
                // "Returning to Attala" closed before the builder's line on Jess: still 4, and it plays again.
                talkAndClose(ATTALA_VIS, closeAfter = 3, at = ATTALA)
                expectState(PerilousMoons.NAGUA_DEAD)
                talk(ATTALA_VIS, at = ATTALA)
                expectState(PerilousMoons.CAM_TORUM)
                relogHere()
                expectState(PerilousMoons.CAM_TORUM)
                talk(BUILDERS_VIS, at = BUILDERS)
                expectState(PerilousMoons.CAM_TORUM)
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons attala refuses a player without the requirements`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                atTheGates()
                // "If the player does not meet the quest requirements:" (Twilight's Promise not done).
                talk(ATTALA_VIS, at = ATTALA)
                expectState(0)
            }
        )
    }

    private fun PlaythroughBuilder.atTheGates() {
        worldNpc(ATTALA_BASE, ATTALA)
        worldNpc(ZUMA_BASE, ZUMA)
        worldNpc(BUILDERS_BASE, BUILDERS)
        standAt(ATTALA.translate(0, -1), teleport = true)
    }

    private fun PlaythroughBuilder.meetRequirements() {
        completeOtherQuest(TWILIGHTS_PROMISE)
        setLevel("slayer", 48)
        setLevel("hunter", 20)
        setLevel("fishing", 20)
        setLevel("runecrafting", 20)
        setLevel("construction", 10)
    }

    private companion object {
        const val ATTALA_BASE = "pmoon_attala_gates"
        const val ATTALA_VIS = "pmoon_attala_vis"
        const val ZUMA_BASE = "pmoon_zuma_gates"
        const val ZUMA_VIS = "pmoon_zuma_vis"
        const val BUILDERS_BASE = "pmoon_digsite_workers_plank"
        const val BUILDERS_VIS = "pmoon_digsite_workers_plank_vis"
        const val NAGUA = "pmoon_quest_nagua"

        /** The quests' npcs.toml spawns. */
        val ATTALA = CoordGrid(1435, 3124, 0)
        val ZUMA = CoordGrid(1434, 3124, 0)
        val BUILDERS = CoordGrid(1436, 3122, 0)
        val NAGUA_SPAWN = CoordGrid(1453, 3129, 0)
    }
}
