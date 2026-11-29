package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.priestinperil.PriestInPeril
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.map.CoordGrid

/**
 * Priest in Peril's cell gate (Ryan, live 2026-11-29): with the iron key in hand, using it on
 * Drezel's cell gate did nothing (only the golden key was bound), and Open needed MET_DREZEL,
 * which Ryan never reached because Drezel can only be talked to through the bars. Using the key
 * now unlocks the gate; at SENT_BACK (key before the talk) Drezel introduces himself first.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PriestInPerilCellGateTest {
    @Test
    fun GameTestState.`iron key on the cell gate unlocks it from ryan's state`() =
        runPlaythrough(
            playthrough(PRIEST_IN_PERIL, PriestInPeril::class) {
                forceState(PriestInPeril.SENT_BACK)
                give("pipkey_iron")
                useOnLoc(
                    "pipkey_iron",
                    "pip_prisondoor",
                    near = CELL_GATE,
                    radius = 2,
                    options = listOf("What do we do?"),
                )
                expectState(PriestInPeril.UNLOCKED)
            }
        )

    @Test
    fun GameTestState.`iron key on the cell gate after meeting drezel`() =
        runPlaythrough(
            playthrough(PRIEST_IN_PERIL, PriestInPeril::class) {
                forceState(PriestInPeril.MET_DREZEL)
                give("pipkey_iron")
                useOnLoc("pipkey_iron", "pip_prisondoor", near = CELL_GATE, radius = 2)
                expectState(PriestInPeril.UNLOCKED)
            }
        )

    private companion object {
        /** Drezel's cell gate, top floor of the Paterdomus temple (map: 3415,3489,2). */
        val CELL_GATE = CoordGrid(3415, 3489, 2)
    }
}
