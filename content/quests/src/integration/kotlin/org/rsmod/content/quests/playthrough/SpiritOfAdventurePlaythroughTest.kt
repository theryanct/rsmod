package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.spiritofadventure.SpiritOfAdventure

/**
 * Spirit of Adventure (miniquest), one step per section of the OSRS Wiki page's walkthrough (it has
 * no Quick guide): Bernina's ghost, Jasper the salvager, Bernard on the Proudspire and his fire,
 * Bernina up the mountain, the reconciliation and the summit. No QuestDef (no quest-list row), so
 * the state is the cache varbit `spiritofadventure` (6: Bernard at the summit, the end).
 *
 * Not driven: lighting the fire (Firemaking isn't loaded): the `fire` loc is placed beside Bernard
 * by the placeLoc step, as the lit fire would stand.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SpiritOfAdventurePlaythroughTest {
    @Test
    fun GameTestState.`spirit of adventure playthrough`() =
        runPlaythrough(
            playthrough(SOA, SpiritOfAdventure::class) {
                // Without ghostspeak Bernina can't be understood: nothing starts.
                talk("spiritofadventure_bernina", at = BERNINA)
                expectState(0)
                // Starting Out: with a ghostspeak amulet on, Bernina asks for her necklace.
                give("amulet_of_ghostspeak")
                wear("amulet_of_ghostspeak")
                talk("spiritofadventure_bernina")
                expectState(1)
                // The Salvagers: Jasper sold it to a climber.
                talk("spiritofadventure_jasper", at = JASPER)
                expectState(2)
                talk("spiritofadventure_bernina")
                expectVarbit("spiritofadventure_mountain_hint", 1)
                // The Mountain Climber: Bernard asks for a fire, then names his mother.
                talk("spiritofadventure_bernard", at = BERNARD)
                expectVarbit("spiritofadventure_fire_hint", 1)
                expectState(2)
                give("logs")
                give("tinderbox")
                // The fire the player would light (Firemaking isn't loaded in this test).
                placeLoc("fire", at = FIRE)
                talk("spiritofadventure_bernard")
                expectState(3)
                // Arranging a Meetup: Bernina heads up the mountain.
                talk("spiritofadventure_bernina")
                expectState(4)
                // Reconciliation: interpreting for Bernina; she fades and Bernard heads up.
                talk("spiritofadventure_bernard")
                expectComplete()
                // Laid to Rest: Bernard at the Proudspire's summit.
                talk("spiritofadventure_bernard_top", at = BERNARD_TOP)
                expectComplete()
            }
        )

    private companion object {
        val SOA = miniquest("Spirit of Adventure", "spiritofadventure", 6)

        val BERNINA = coords("0_23_51_23_53")
        val JASPER = coords("0_25_51_29_37")
        val BERNARD = coords("0_24_50_46_24")
        val FIRE = coords("0_24_50_45_23")
        val BERNARD_TOP = coords("0_24_50_34_32")
    }
}
