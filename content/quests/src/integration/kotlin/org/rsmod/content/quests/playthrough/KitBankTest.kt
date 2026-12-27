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
 * [KitBank] at a real booth (Seers' Village): a stocked bank, one visit that swaps in a kit and leaves two non-stock
 * items behind, a second that takes them back. Its slots are worked out at build time; a wrong one is a red here.
 *
 * Not proven from the map yet: that Seers' booths are `kr_bankbooth` (the local cache's map keys couldn't be read). This
 * test's first run proves it or goes red on the booth.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class KitBankTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`a kit swap at a booth by the bank's own buttons, and the items left come back`() {
        var world: GameTestScope? = null
        val bank = KitBank(STOCK, cacheTypes.invs[invs.bank]) { checkNotNull(world) }
        val kit = Ds2WreckPlaythroughTest.GEAR
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, BankBooth::class, BankOpenScript::class, BankInvScript::class) {
                // The bank's worn-bonus panel reads the weapon's attack style (WeaponAttackStylesScript): the game's
                // combat scripts, as in the world.
                combat = true
                // The kit's levels, so the bank's Wear/Wield takes it (HeldEquipOp checks each piece's requirement).
                setCombatStats(kit.stats)
                with(bank) { stockBank() }
                standAt(SEERS_BANK, teleport = true)
                give("coins", COINS)
                give(GalvekFightTest.RANGING_POTION)
                with(bank) {
                    visit(
                        BOOTH,
                        SEERS_BANK,
                        "the kit in, the two others left",
                        radius = BOOTH_RADIUS,
                        carried = listOf("coins" to COINS, GalvekFightTest.RANGING_POTION to 1),
                        take = (kit.armour + kit.weapon).map { it to 1 },
                        toWear = kit.armour + kit.weapon,
                        leave = listOf("coins", GalvekFightTest.RANGING_POTION),
                        takeAfter = listOf(kit.food to FOOD),
                    )
                }
                expectNotCarrying("coins")
                with(bank) {
                    visit(
                        BOOTH,
                        SEERS_BANK,
                        "the two others back",
                        radius = BOOTH_RADIUS,
                        take = listOf(kit.food to 1, "coins" to COINS, GalvekFightTest.RANGING_POTION to 1),
                    )
                }
                expectCarrying("coins", COINS)
                expectCarrying(GalvekFightTest.RANGING_POTION)
                expectCarrying(kit.food)
            }
        ) {
            world = this
        }
    }

    @Test
    fun GameTestState.`a visit that keeps the set on swaps one weapon and fetches a quest item, an ordinary one takes it all off`() {
        var world: GameTestScope? = null
        val bank = KitBank(KEEP_STOCK, cacheTypes.invs[invs.bank]) { checkNotNull(world) }
        val kit = Ds2WreckPlaythroughTest.GEAR
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, BankBooth::class, BankOpenScript::class, BankInvScript::class) {
                combat = true
                setCombatStats(kit.stats)
                with(bank) { stockBank() }
                standAt(SEERS_BANK, teleport = true)
                give("coins", COINS)
                with(bank) {
                    visit(
                        BOOTH,
                        SEERS_BANK,
                        "the kit on, the coins left",
                        radius = BOOTH_RADIUS,
                        carried = listOf("coins" to COINS),
                        take = (kit.armour + kit.weapon).map { it to 1 },
                        toWear = kit.armour + kit.weapon,
                        leave = listOf("coins"),
                        takeAfter = listOf(kit.food to FOOD),
                    )
                }
                give(GalvekFightTest.RANGING_POTION)
                with(bank) {
                    visit(
                        BOOTH,
                        SEERS_BANK,
                        "the set kept on, the weapon swapped, the coins back",
                        radius = BOOTH_RADIUS,
                        carried = listOf(GalvekFightTest.RANGING_POTION to 1),
                        take = listOf(SWAP_WEAPON to 1, "coins" to COINS),
                        toWear = listOf(SWAP_WEAPON),
                        leave = listOf(GalvekFightTest.RANGING_POTION),
                        takeAfter = listOf(kit.food to FOOD),
                        keepWorn = true,
                    )
                }
                server("the set is on, the swapped weapon in, the old one carried") { player ->
                    val worn = player.worn.indices.mapNotNull { player.worn[it]?.id }.toSet()
                    val want = (kit.armour + SWAP_WEAPON).map { PlaythroughNames.obj(it) }.toSet()
                    check(worn == want) { "worn $worn, want $want" }
                }
                expectCarrying(kit.weapon)
                expectCarrying("coins", COINS)
                expectCarrying(kit.food, FOOD)
                expectNotCarrying(GalvekFightTest.RANGING_POTION)
                with(bank) {
                    visit(
                        BOOTH,
                        SEERS_BANK,
                        "an ordinary visit: everything off",
                        radius = BOOTH_RADIUS,
                        carried = listOf("coins" to COINS),
                        take = listOf(kit.food to 1),
                        leave = listOf("coins"),
                    )
                }
                server("an ordinary visit deposits the worn set") { player ->
                    val worn = player.worn.indices.mapNotNull { player.worn[it] }
                    check(worn.isEmpty()) { "still worn: $worn" }
                }
                expectCarrying(kit.food)
            }
        ) {
            world = this
        }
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
        val LOGGED_STOCK: List<Pair<String, Int>> = listOf(LOGGED_ITEM to 2, "coins" to COINS)
        /** Seers' Village bank (Quest Helper's zone 2721-2730 x 3490-3495), inside it. */
        val SEERS_BANK = CoordGrid(2725, 3492, 0)
        /** Its booths. */
        const val BOOTH = "kr_bankbooth"
        const val BOOTH_RADIUS = 5
        const val COINS = 100
        const val FOOD = 12
        val STOCK: List<Pair<String, Int>> =
            Ds2WreckPlaythroughTest.GEAR.let { kit -> (kit.armour + kit.weapon).map { it to 2 } + listOf(kit.food to 30) }
        /** A one-handed weapon in place of the kit's (the defender stays on), behind no quest: a dragon scimitar wants Monkey Madness I. */
        const val SWAP_WEAPON = "rune_scimitar"
        val KEEP_STOCK: List<Pair<String, Int>> = STOCK + listOf(SWAP_WEAPON to 2)
    }
}
