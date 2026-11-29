package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.barcrawl.Barcrawl
import org.rsmod.content.quests.barcrawl.Barcrawl.Companion.BARCRAWL
import org.rsmod.map.CoordGrid

/**
 * Alfred Grimhand's Barcrawl (miniquest), one step per OSRS Wiki Quick guide step: the Barbarian
 * Outpost guard (the `barbguard1` multinpc base) and the ten bartenders. Menu labels are the
 * transcript's (Jolly Boar: "Grimhands"; Zembo and Tina: lower-case "barcrawl").
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BarcrawlPlaythroughTest {
    @Test
    fun GameTestState.`barcrawl playthrough`() =
        runPlaythrough(
            playthrough(BARCRAWL, Barcrawl::class) {
                startAndDrink()
                // Quick guide 3: the signed card back to the guard.
                talk("barbguard1", options = listOf("No thank you, I'd rather keep my vials."))
                expectComplete()
                expectNotCarrying("barcrawl_card")
            }
        )

    /** Without the price the bartender doesn't sign; with it, he does. */
    @Test
    fun GameTestState.`barcrawl bartender without the coins`() =
        runPlaythrough(
            playthrough(BARCRAWL, Barcrawl::class) {
                talk("barbguard1", at = GUARD, options = START)
                expectState(Barcrawl.STARTED)
                val blueMoon = BARS.first()
                talk(blueMoon.npc, at = blueMoon.at, options = listOf(blueMoon.option))
                give("coins", blueMoon.price)
                talk(blueMoon.npc, options = listOf(blueMoon.option))
                expectNotCarrying("coins")
                expectState(Barcrawl.STARTED)
            }
        )

    /*
     * Interruption: the guard's "You give the card to the barbarian." box deletes the card in the
     * dialogue and the miniquest completes after it (Barcrawl.kt:108 / :116), so closing there
     * loses the card. It isn't a stall: the guard hands over a new card (the signatures are kept)
     * and the next talk completes.
     */
    @Test
    fun GameTestState.`barcrawl close the hand-in then talk again`() =
        runPlaythrough(
            playthrough(BARCRAWL, Barcrawl::class) {
                startAndDrink()
                talk("barbguard1", interrupt = Interrupt.AtBox)
                talk("barbguard1")
                expectCarrying("barcrawl_card")
                talk("barbguard1", options = listOf("No thank you, I'd rather keep my vials."))
                expectComplete()
                expectNotCarrying("barcrawl_card")
            }
        )

    /** Quick guide 1-2: the guard's card, then every bar's drink (208 coins in all). */
    private fun PlaythroughBuilder.startAndDrink() {
        talk("barbguard1", at = GUARD, options = START)
        expectState(Barcrawl.STARTED)
        expectCarrying("barcrawl_card")
        give("coins", BARS.sumOf { it.price })
        for (bar in BARS) {
            val options = if (bar.option.isEmpty()) emptyList() else listOf(bar.option)
            talk(bar.npc, at = bar.at, options = options)
        }
        expectNotCarrying("coins")
        expectCarrying("barcrawl_card")
    }

    private class Bar(npc: String, at: String, val option: String, val price: Int) {
        val npc: String = npc
        val at: CoordGrid = coords(at)
    }

    private companion object {
        val GUARD = coords("0_39_55_47_49")
        val START =
            listOf(
                "I want to come through this gate.",
                "Looks can be deceiving, I am in fact a barbarian.",
            )
        const val CRAWL = "I'm doing Alfred Grimhand's Barcrawl."
        const val CRAWL_LOWER = "I'm doing Alfred Grimhand's barcrawl."
        const val CRAWL_NO_APOSTROPHE = "I'm doing Alfred Grimhands Barcrawl."

        val BARS =
            listOf(
                Bar("bluemoon_bartender", "0_50_53_26_6", CRAWL, 50),
                // Blurberry's section opens on the barcrawl line (no menu).
                Bar("blurberry", "1_38_54_51_33", "", 10),
                Bar("deadmans_bartender", "0_43_49_42_20", CRAWL, 15),
                Bar("dragon_bartender", "0_39_48_59_7", CRAWL, 12),
                Bar("flyinghorse_bartender", "0_40_51_14_59", CRAWL, 8),
                Bar("foresters_bartender", "0_42_54_4_40", CRAWL, 18),
                Bar("jollyboar_bartender", "0_51_54_13_33", CRAWL_NO_APOSTROPHE, 10),
                Bar("zembo", "0_45_49_47_9", CRAWL_LOWER, 7),
                Bar("risingsun_barmaid3", "1_46_52_13_42", CRAWL_LOWER, 70),
                Bar("rustyanchor_bartender", "0_47_50_39_57", CRAWL, 8),
            )
    }
}
