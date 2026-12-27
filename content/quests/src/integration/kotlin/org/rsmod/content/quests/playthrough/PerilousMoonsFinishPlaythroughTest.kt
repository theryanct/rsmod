package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons chapter 8, the end (28 -> 36), strict, on the real map: while the Moons are out Jessamine, Attala and
 * the builders say their piece and nothing moves; once all three are subdued Jessamine's "Did you do it?" is 30, Zuma's
 * (or the builders') "Finishing up" talk is 31 and Eyatlalli's thanks complete the quest. A chat closed part-way and a
 * relog keep the stage reached; after the quest each of them has their post-quest lines.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsFinishPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    @Test
    fun GameTestState.`perilous moons from the moons subdued to the quest's end and after`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                atTheMonolith(PerilousMoons.TO_MOONS)
                // The Moons still out: their lines, no stage.
                talk(JESS_VIS, at = JESS)
                talk(ATTALA_VIS, at = ATTALA)
                talk(BUILDERS_VIS, at = BUILDERS)
                expectState(PerilousMoons.TO_MOONS)
                // All three subdued: Jessamine, then Zuma, then Eyatlalli.
                for (dead in MOONS_DEAD) setVarbit(dead, 1)
                talk(JESS_VIS, at = JESS)
                expectState(PerilousMoons.MOONS_DONE)
                talk(ATTALA_VIS, at = ATTALA)
                talk(ZUMA_VIS, at = ZUMA)
                expectState(PerilousMoons.ZUMA_DONE)
                talk(ZUMA_VIS, at = ZUMA)
                talk(BUILDERS_VIS, at = BUILDERS)
                expectState(PerilousMoons.ZUMA_DONE)
                standAt(EYATLALLI.translate(0, -2), teleport = true)
                talk(EYATLALLI_VIS, at = EYATLALLI)
                expectComplete()
                // After the quest.
                talk(EYATLALLI_VIS, at = EYATLALLI, options = listOf("Goodbye."))
                standAt(JESS.translate(0, -2), teleport = true)
                talk(JESS_VIS, at = JESS)
                talk(ATTALA_VIS, at = ATTALA, options = listOf("I'd better get going."))
                talk(ZUMA_VIS, at = ZUMA)
                talk(BUILDERS_VIS, at = BUILDERS)
                expectComplete()
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons the end's talks closed part-way keep their stage`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                atTheMonolith(PerilousMoons.TO_MOONS_2)
                for (dead in MOONS_DEAD) setVarbit(dead, 1)
                // Closed on Jessamine's first line: 30 already.
                talkAndClose(JESS_VIS, closeAfter = 1, at = JESS)
                expectState(PerilousMoons.MOONS_DONE)
                relogHere()
                expectState(PerilousMoons.MOONS_DONE)
                // The builders' "Finishing up" closed early: still 30, then Zuma's whole talk is 31.
                talkAndClose(BUILDERS_VIS, closeAfter = 2, at = BUILDERS)
                expectState(PerilousMoons.MOONS_DONE)
                talk(ZUMA_VIS, at = ZUMA)
                expectState(PerilousMoons.ZUMA_DONE)
                // Eyatlalli closed part-way: not complete, and her next talk completes it.
                standAt(EYATLALLI.translate(0, -2), teleport = true)
                talkAndClose(EYATLALLI_VIS, closeAfter = 2, at = EYATLALLI)
                expectState(PerilousMoons.ZUMA_DONE)
                relogHere()
                expectState(PerilousMoons.ZUMA_DONE)
                talk(EYATLALLI_VIS, at = EYATLALLI)
                expectComplete()
            }
        )
    }

    /** [state] with the camps built and Attala's return var set, the antechamber's npcs out, by Jessamine. */
    private fun PlaythroughBuilder.atTheMonolith(state: Int) {
        forceState(state)
        for (camp in listOf("pmoon_camp_1", "pmoon_camp_2", "pmoon_camp_3")) setVarbit(camp, 1)
        setVarbit("pmoon_talisman_return_dialogue", 1)
        worldNpc("pmoon_jessica_dungeon", JESS)
        worldNpc("pmoon_attala_dungeon", ATTALA)
        worldNpc("pmoon_zuma_dungeon", ZUMA)
        worldNpc("pmoon_digsite_workers_noplank", BUILDERS)
        standAt(JESS.translate(0, -2), teleport = true)
    }

    private companion object {
        const val JESS_VIS = "pmoon_jessica_vis"
        const val ATTALA_VIS = "pmoon_attala_vis"
        const val ZUMA_VIS = "pmoon_zuma_vis"
        const val EYATLALLI_VIS = "pmoon_eyatlalli_vis"
        const val BUILDERS_VIS = "pmoon_digsite_workers_noplank_vis"
        val MOONS_DEAD = listOf("pmoon_boss_blue_dead", "pmoon_boss_blood_dead", "pmoon_boss_eclipse_dead")

        /** The quests' npcs.toml spawns (dungeon forms). */
        val JESS = CoordGrid(1440, 9639, 1)
        val ATTALA = CoordGrid(1433, 9632, 1)
        val ZUMA = CoordGrid(1447, 9632, 1)
        val EYATLALLI = CoordGrid(1445, 9639, 1)
        val BUILDERS = CoordGrid(1433, 9637, 1)
    }
}
