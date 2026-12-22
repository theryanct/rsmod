package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.contact.Contact
import org.rsmod.content.quests.contact.Contact.Companion.CONTACT
import org.rsmod.content.quests.contact.ContactDungeon
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.content.quests.princeali.PrinceAliRescue
import org.rsmod.content.quests.princeali.PrinceAliRescue.Companion.PRINCE_ALI_RESCUE
import org.rsmod.map.CoordGrid

/**
 * Strict play of Contact! stops at step 25 (B4 strict run 50774040529): no route from Kaleef's body to Maisa. The Wiki puts
 * her "at the other end of a gaping chasm" (Quest Helper: "Talk to Maisa on the west side of the chasm"), and the real map
 * agrees: a walk from Kaleef's body (717 tiles) and one from her spawn (223 tiles) never meet (probe 50807150312). The
 * nearest tiles on the player's side are 8 from her spawn, with line of sight. So she is talked to across the chasm, as
 * from behind a counter; here a player walks to the chasm's edge and talks to her from there.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class ContactMaisaAcrossTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - maisa talked to across the chasm from kaleef's side`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(CONTACT, Contact::class, ContactDungeon::class, PrinceAliRescue::class, IcthlarinsLittleHelper::class) {
                // A light that never goes out, as ContactPlaythroughTest: unlit, the chasm's insects bite until the player
                // dies (red 50810765093 respawned in Lumbridge and routed from there). First, as there: the strict warm-up
                // relogs then absorb the collection log's login catch-up for it (50813235630 flagged it on a later relog).
                give("wint_torch")
                setLevel("hitpoints", 99)
                completeOtherQuest(ICTHLARINS_LITTLE_HELPER)
                completeOtherQuest(PRINCE_ALI_RESCUE)
                forceState(Contact.PARCHMENT_READ)
                standAt(STRICT_STOP, teleport = true)
                // Quick guide: Maisa, "Draynor Village", "Leela".
                talk("contact_maisa_multi", at = MAISA, from = CHASM_EDGE, options = listOf("Draynor Village.", "Leela."))
                expectState(Contact.MAISA_AGREED)
            }
        )
    }

    private companion object {
        /** B4 strict run 50774040529, Contact step 25: "no route from 0_35_67_46_27", beside Kaleef's body (its own tile
         * 2284,4315 is blocked). */
        val STRICT_STOP = coords("0_35_67_46_27")
        /** ContactPlaythroughTest MAISA (her spawn, 0_35_67_13_32). */
        val MAISA = CoordGrid(2253, 4320, 0)
        /** The chasm's edge on Kaleef's side nearest her (probe 50807150312: 8 tiles off, line of sight). */
        val CHASM_EDGE = CoordGrid(2261, 4322, 0)
    }
}
