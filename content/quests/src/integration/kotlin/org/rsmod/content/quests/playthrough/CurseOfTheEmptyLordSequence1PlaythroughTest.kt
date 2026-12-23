package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.KandarinHardScript
import org.rsmod.content.quests.curseoftheemptylord.CurseOfTheEmptyLord
import org.rsmod.content.quests.curseoftheemptylord.CurseOfTheEmptyLord.Companion.CURSE_OF_THE_EMPTY_LORD
import org.rsmod.content.quests.playthrough.spec.runSpecPlaythrough
import org.rsmod.game.inv.InvObj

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
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1)
            story("secret_ghost1", VALDEZ, state = 1, piece = "secret_ghost_top", backstory = 1)
            story("secret_ghost2", RENNARD_1, state = 2, piece = "secret_ghost_gloves", backstory = 2)
            story("secret_ghost8", KHARRIM_1, state = 3, piece = "secret_ghost_boots", backstory = 3)
            // The Entrana monks refuse the robe top, gloves and boots (body, hands and feet: LostCity's check), so
            // the pieces go in the bank first, as a player's would. A plain setup step, not the bank window: the bank
            // has its own tests, this one is about the quest (the booth and its deposit button didn't open in this
            // runner: runs 51273218059, 51274670139).
            server("the robe top, gloves and boots into the bank") { p ->
                val bank = p.invMap.getOrPut(cacheTypes.invs[invs.bank])
                var free = 0
                for (name in listOf("secret_ghost_top", "secret_ghost_gloves", "secret_ghost_boots")) {
                    val type = cacheTypes.objs.getValue(PlaythroughNames.obj(name))
                    val slot = (0 until p.inv.size).first { p.inv[it]?.id == type.id }
                    p.inv[slot] = null
                    while (bank[free] != null) free++
                    bank[free] = InvObj(type, 1)
                }
            }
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
}
