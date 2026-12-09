package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.multicannon.Multicannon
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.map.CoordGrid

/**
 * The LOCKED side of quest-unlocked features (manager 12-09, unlock_probes.py "open-only"): the
 * real action through the real input, before the gating quest, hears the authored refusal. The
 * open side is already covered by each feature's own tests. QuestGates is on by default (b214).
 * The playthrough's own quest is only the harness (nothing here starts it).
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestUnlockRefusalTest {
    /** Herblore.kt clean(): Druidic Ritual (HerbloreQuestGate). */
    @Test
    fun GameTestState.`herb cleaning refuses before druidic ritual`() =
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class, Herblore::class) {
                setLevel("herblore", 99)
                give("unidentified_guam")
                heldOp("unidentified_guam", "Clean")
                expectMessage("You need to complete Druidic Ritual to use the Herblore skill.")
                expectCarrying("unidentified_guam")
            }
        )

    /** Multicannon.kt setUp(): Dwarf Cannon. */
    @Test
    fun GameTestState.`cannon set-up refuses before dwarf cannon`() =
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class, Multicannon::class) {
                give("twpart1")
                heldOp("twpart1", "Set-up")
                expectMessage("You need to complete Dwarf Cannon to set up a cannon.")
                expectCarrying("twpart1")
            }
        )

    /** Runecraft.kt passesQuestGate(): entering any ruins needs Rune Mysteries. */
    @Test
    fun GameTestState.`air ruins refuse before rune mysteries`() =
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class, Runecraft::class) {
                give("air_talisman")
                useOnLoc("air_talisman", "airtemple_ruined", near = AIR_RUINS)
                expectMessage("You need to complete Rune Mysteries to do that.")
            }
        )

    /** Runecraft.kt passesQuestGate(COSMIC): Rune Mysteries done, Lost City not. */
    @Test
    fun GameTestState.`cosmic ruins refuse before lost city`() =
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class, Runecraft::class) {
                setVarp("runemysteries", RUNE_MYSTERIES_COMPLETE)
                give("cosmic_talisman")
                useOnLoc("cosmic_talisman", "cosmictemple_ruined", near = COSMIC_RUINS)
                expectMessage("You need to complete Lost City to use the cosmic altar.")
            }
        )

    private companion object {
        /** The air altar ruins south of Falador (Wiki: Air Altar). */
        val AIR_RUINS = CoordGrid(2985, 3292, 0)
        /** The cosmic altar ruins in Zanaris (Wiki: Cosmic Altar). */
        val COSMIC_RUINS = CoordGrid(2408, 4377, 0)
        /** Rune Mysteries' cache end state (Runecraft.RUNE_MYSTERIES_COMPLETE). */
        const val RUNE_MYSTERIES_COMPLETE = 6
    }
}
