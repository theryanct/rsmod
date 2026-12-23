package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.banks.BankBooth
import org.rsmod.content.interfaces.bank.scripts.BankInvScript
import org.rsmod.content.interfaces.bank.scripts.BankOpenScript
import org.rsmod.content.other.diaries.KandarinHardScript
import org.rsmod.content.quests.curseoftheemptylord.CurseOfTheEmptyLord
import org.rsmod.content.quests.curseoftheemptylord.CurseOfTheEmptyLord.Companion.CURSE_OF_THE_EMPTY_LORD
import org.rsmod.content.quests.playthrough.spec.runSpecPlaythrough
import org.rsmod.map.CoordGrid

/**
 * Curse of the Empty Lord on the Wiki's sequence 1, start to end: Valdez at Glarial's Tomb, Rennard at the shipwreck
 * by the Pirates' Hideout, Kharrim at the Chaos Temple, Lennissa in the Entrana church, Dhalak in the Wizards' Tower
 * library and Viggora upstairs in the Rogues' Castle, each "Tell me your story" giving a piece of the ghostly robes;
 * Viggora's completes it. Needs neither Morytania (Priest in Peril) nor the Monastery's Prayer 31. Its own class, so
 * strict walks it (one test per class).
 */
@Execution(ExecutionMode.SAME_THREAD)
class CurseOfTheEmptyLordSequence1PlaythroughTest : CotelRoute() {
    @Test
    fun GameTestState.`curse of the empty lord sequence 1 playthrough`() =
        // The bank booth's Bank op and the bank window's deposit button (the runner loads no bank scripts by itself).
        runSpecPlaythrough(
            SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class,
            BankBooth::class, BankOpenScript::class, BankInvScript::class,
        ) {
            ready(sequence = 1)
            story("secret_ghost1", VALDEZ, state = 1, piece = "secret_ghost_top", backstory = 1)
            story("secret_ghost2", RENNARD_1, state = 2, piece = "secret_ghost_gloves", backstory = 2)
            story("secret_ghost8", KHARRIM_1, state = 3, piece = "secret_ghost_boots", backstory = 3)
            // The Entrana monks refuse the robe top, gloves and boots (body, hands and feet: LostCity's check), so
            // the pieces go in the bank first (Draynor), as a player's would.
            locOp("bankbooth", "Bank", near = DRAYNOR_BOOTH, radius = 1, expectDialogue = false)
            ifButton("bankmain:depositinv")
            expectNotCarrying("secret_ghost_top")
            expectNotCarrying("secret_ghost_gloves")
            expectNotCarrying("secret_ghost_boots")
            story("secret_ghost11", LENNISSA_1, state = 4, piece = "secret_ghost_bottom", backstory = 4)
            story("secret_ghost5", DHALAK_1, state = 5, piece = "secret_ghost_hat", backstory = 5)
            talk("secret_ghost14", options = listOf(STORY), at = VIGGORA_1)
            expectComplete()
            expectCarrying("secret_ghost_cloak")
            expectVarbit("secret_ghost6_backstory", 1)
        }

    private companion object {
        /** A Draynor bank booth (cache loc bankbooth 10355). */
        val DRAYNOR_BOOTH = CoordGrid(3091, 3243, 0)
    }
}
