package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.banks.BankBooth
import org.rsmod.content.interfaces.bank.scripts.BankInvScript
import org.rsmod.content.interfaces.bank.scripts.BankOpenScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * [KitBank]'s strict case, apart from [KitBankTest] so that class needs no sweeps row: strict loads every script
 * (tools/ci/sweeps.tsv names this class for that). The same Seers' Village booth.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class KitBankStrictTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    /**
     * A stocked untradeable from the collection log is logged as the account's own (stockBank), so a relog's login
     * sync (CollectionLogScript.syncOwned) has nothing to catch up: the relog changes nothing (the strict relog check,
     * as it is). Before, the whole quest's first relog read collection_count 0 -> 1 as a change. Strict, as the whole
     * quest is: every script loads, the collection log's own (CollectionLogScript, which records the stocking) with it.
     */
    @Test
    fun GameTestState.`a stocked untradeable from the collection log is logged, so a relog changes nothing`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        val bank = KitBank(LOGGED_STOCK, cacheTypes.invs[invs.bank]) { checkNotNull(world) }
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, BankBooth::class, BankOpenScript::class, BankInvScript::class) {
                with(bank) { stockBank() }
                standAt(SEERS_BANK, teleport = true)
                server("the stocked $LOGGED_ITEM is in the collection log") { player ->
                    val id = PlaythroughNames.obj(LOGGED_ITEM)
                    check((player.collectionLog.obtained[id] ?: 0) > 0) { "not logged: ${player.collectionLog.obtained}" }
                }
                relog()
                relog()
            }
        ) {
            world = this
        }
    }

    private companion object {
        /** Untradeable and in the collection log (TzKal-Zuk's page). */
        const val LOGGED_ITEM = "infernal_cape"
        const val COINS = 100
        val LOGGED_STOCK: List<Pair<String, Int>> = listOf(LOGGED_ITEM to 2, "coins" to COINS)
        /** Seers' Village bank (Quest Helper's zone 2721-2730 x 3490-3495), inside it. */
        val SEERS_BANK = CoordGrid(2725, 3492, 0)
    }
}
