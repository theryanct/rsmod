package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.enchantedkey.EnchantedKey
import org.rsmod.content.quests.enchantedkey.EnchantedKey.Companion.ENCHANTED_KEY
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.makinghistory.MakingHistory
import org.rsmod.content.quests.makinghistory.MakingHistory.Companion.MAKING_HISTORY
import org.rsmod.map.CoordGrid

/**
 * The Enchanted Key (miniquest), per the OSRS Wiki walkthrough: after Making History, Feel the
 * enchanted key towards each of the eleven treasure sites and dig there with a spade; the last one
 * completes it and the key dissolves. Erin (the silver merchant) sells a lost key for 500 coins.
 *
 * Not driven: the travel between sites (the player is put a few squares off each spot, then on
 * it). After each find the next site is a random one of those left; the test sets that pick
 * (`makinghistory_minikeynxt_old`) to the Wiki table's order before each site, like the other
 * quests' random picks. Making History's own state is set up as a finished quest (the journal
 * delivered: `makinghistory_trader_prog` 4).
 */
@Execution(ExecutionMode.SAME_THREAD)
class EnchantedKeyPlaythroughTest {
    @Test
    fun GameTestState.`the enchanted key playthrough`() =
        runPlaythrough(
            playthrough(ENCHANTED_KEY, *SCRIPTS) {
                setup()
                // Erin points you at the key you already have.
                talk("silver_merchant_ardougne", at = ERIN)
                expectHeard("You know you can use that enchanted key you have all over Gielinor.")
                // Begin: Feel the key after Making History.
                heldOp(KEY, "Feel")
                expectState(EnchantedKey.STARTED)
                for ((index, spot) in EnchantedKey.SPOTS.withIndex()) {
                    // The next site (a random pick of those left; the first is always Rellekka).
                    if (index > 0) setVarbit(NEXT, index)
                    // A walkable tile ~20 squares east (north of West Ardougne +20 is blocked).
                    val farX = if (index == WEST_ARDOUGNE) spot.x + 21 else spot.x + 20
                    standAt(CoordGrid(farX, spot.z - 7, spot.level))
                    heldOp(KEY, "Feel")
                    standAt(CoordGrid(spot.x + 6, spot.z, spot.level))
                    heldOp(KEY, "Feel")
                    standAt(spot)
                    heldOp(KEY, "Feel")
                    heldOp("spade", "Dig")
                    if (index < EnchantedKey.SPOTS.lastIndex) {
                        expectVarbit(FOUND, (1 shl (index + 1)) - 1)
                        expectState(EnchantedKey.STARTED)
                    }
                    // The found sites are kept over a logout (no quest-state change marks it).
                    if (index == 4) {
                        relog()
                        expectVarbit(FOUND, 0b11111)
                    }
                }
                expectComplete()
                expectNotCarrying(KEY)
                expectCarrying("makinghistory_saradomin_polestaff")
                expectCarrying("makinghistory_guthix_polestaff")
                expectCarrying("makinghistory_zamorak_polestaff")
                expectCarrying("cert_blankrune_high", 263)
                expectCarrying("cert_iron_ore", 60)
                expectCarrying("cert_mithril_ore", 30)
                expectCarrying("lawrune", 30)
                expectCarrying("steel_arrow", 40)
                // Erin hears the key dissolved.
                talk("silver_merchant_ardougne", at = ERIN)
                expectHeard("It dissolved!")
            }
        )

    /** A dig off the spot, or without the key, finds nothing. */
    @Test
    fun GameTestState.`the enchanted key dig off the spot`() =
        runPlaythrough(
            playthrough(ENCHANTED_KEY, *SCRIPTS) {
                setup()
                heldOp(KEY, "Feel")
                expectState(EnchantedKey.STARTED)
                val rellekka = EnchantedKey.SPOTS[0]
                standAt(CoordGrid(rellekka.x + 5, rellekka.z, 0))
                heldOp("spade", "Dig")
                expectVarbit(FOUND, 0)
                standAt(rellekka)
                heldOp("spade", "Dig")
                expectVarbit(FOUND, 1)
                expectCarrying("steel_arrow", 20)
            }
        )

    /** Interruption: lose the key part-way; leave Erin before paying, then buy it back. */
    @Test
    fun GameTestState.`the enchanted key lost key bought back`() =
        runPlaythrough(
            playthrough(ENCHANTED_KEY, *SCRIPTS) {
                setup()
                heldOp(KEY, "Feel")
                expectState(EnchantedKey.STARTED)
                standAt(EnchantedKey.SPOTS[0])
                heldOp("spade", "Dig")
                expectVarbit(FOUND, 1)
                server("lose the key") { player ->
                    val id = PlaythroughNames.obj(KEY)
                    for (slot in player.inv.indices) if (player.inv[slot]?.id == id) player.inv[slot] = null
                }
                expectNotCarrying(KEY)
                give("coins", 500)
                talkAndClose("silver_merchant_ardougne", closeAfter = 3, at = ERIN)
                expectNotCarrying(KEY)
                expectCarrying("coins", 500)
                talk("silver_merchant_ardougne", options = listOf("Yes please."))
                expectCarrying(KEY)
                expectNotCarrying("coins")
                // Without the money he says so.
                server("lose the key again") { player ->
                    val id = PlaythroughNames.obj(KEY)
                    for (slot in player.inv.indices) if (player.inv[slot]?.id == id) player.inv[slot] = null
                }
                talk("silver_merchant_ardougne", options = listOf("Yes please."))
                expectHeard("You don't have enough money, sorry.")
                expectNotCarrying(KEY)
                expectVarbit(FOUND, 1)
                expectState(EnchantedKey.STARTED)
            }
        )

    /** Making History done (journal delivered), with its key and a spade. */
    private fun PlaythroughBuilder.setup() {
        completeOtherQuest(MAKING_HISTORY)
        setVarbit("makinghistory_trader_prog", 4)
        give(KEY)
        give("spade")
    }

    private companion object {
        const val KEY = "makinghistory_key"
        const val FOUND = "makinghistory_locstatus"
        const val NEXT = "makinghistory_minikeynxt_old"
        /** SITES index of "North of West Ardougne" (its +20,-7 tile 2437,3375 is not walkable). */
        const val WEST_ARDOUGNE = 2

        val SCRIPTS = arrayOf(EnchantedKey::class, MakingHistory::class, SpadeDig::class)

        /** Erin's world spawn (East Ardougne market; as UiPlaythroughTest's Making History). */
        val ERIN = coords("0_41_51_34_51")
    }
}
