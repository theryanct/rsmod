package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.interfaces.ge.scripts.GrandExchangeScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.lostcity.Zanaris
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik.Companion.RFD_AMIK
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.map.CoordGrid

/**
 * Recipe for Disaster: Freeing Sir Amik Varze, per the OSRS Wiki walkthrough: Inspect Sir Amik,
 * the Cook's recipe ("Protecting Sir Amik Varze"), the Wise Old Man on the Evil Chicken, the
 * brulee (milk + cream, cornflour, a Kharazi vanilla pod), the Chicken Shrine's lair (the Evil
 * Chicken's egg, a black dragon's token), cinnamon, K'klik's flambe (ice gloves) and Sir Amik.
 *
 * Not driven: the fights (kill events), making cornflour (given), reaching Zanaris and the
 * Kharazi Jungle (teleported).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdSirAmikPlaythroughTest {
    @Test
    fun GameTestState.`freeing sir amik varze playthrough`() =
        runPlaythrough(
            playthrough(RFD_AMIK, RfdAmik::class, RecipeForDisaster::class, Zanaris::class, TempSpawnsScript::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                // Recipe for Disaster needs it; from then on the Cook asks which quest to speak about.
                completeOtherQuest(COOKS_ASSISTANT)
                for (quest in listOf(FAMILY_CREST, HEROES_QUEST, SHILO_VILLAGE, UNDERGROUND_PASS, WATERFALL_QUEST)) {
                    completeOtherQuest(quest)
                }
                setOtherQuestState(LEGENDS_QUEST, 1)

                standAt(DINING, teleport = true)
                // Wiki: 107 quest points as well as the quests.
                setQuestPoints(106)
                locOp("hundred_varze_base", "Inspect", near = STATUE, radius = 1)
                expectMessage("You don't have the requirements to help Sir Amik Varze.")
                expectState(0)
                setQuestPoints(107)
                locOp("hundred_varze_base", "Inspect", near = STATUE, radius = 1, expectDialogue = true)
                expectState(RfdAmik.AMIK_INSPECTED)

                standAt(KITCHEN, teleport = true)
                talk(
                    "cook",
                    at = COOK,
                    options =
                        listOf(
                            "Speak about Freeing Sir Amik Varze",
                            "More...",
                            "More...",
                            "Protecting Sir Amik Varze",
                            "Protecting the Dwarf",
                        ),
                )
                expectState(RfdAmik.COOK_TOLD)

                talk(
                    "wom_multi",
                    at = WOM,
                    options = listOf("I'd just like to ask you something.", "Strange beasts", "The Evil Chicken", "Thanks, maybe some other time."),
                )

                // The brulee base.
                give("bucket_milk")
                give("pot_of_cream")
                useOnHeld("bucket_milk", "pot_of_cream", expectDialogue = true)
                expectCarrying("chickenquest_milky_mixture")
                give("chickenquest_pot_cornflour")
                useOnHeld("chickenquest_pot_cornflour", "chickenquest_milky_mixture", expectDialogue = true)
                expectCarrying("chickenquest_cornflour_milky_mixture")
                standAt(VANILLA_SIDE, teleport = true)
                locOp("chickenquest_vanilla_plant", "Search", near = VANILLA, radius = 2, expectDialogue = true)
                expectCarrying("chickenquest_vanilla_pod")
                useOnHeld("chickenquest_vanilla_pod", "chickenquest_cornflour_milky_mixture", expectDialogue = true)
                expectCarrying("chickenquest_brulee_mixture")

                // The Evil Chicken's lair: its egg and a black dragon's token.
                give("raw_chicken")
                standAt(SHRINE_SIDE, teleport = true)
                useOnLoc("raw_chicken", "fairy_chicken_shrine", near = SHRINE, radius = 2)
                killSpawned("chickenquest_evil_chicken", near = CHICKEN)
                pickUp("chickenquest_evil_chicken_egg", near = CHICKEN)
                kill("black_dragon", at = DRAGON)
                pickUp("chickenquest_dragon_coin", near = DRAGON)

                useOnHeld("chickenquest_evil_chicken_egg", "chickenquest_brulee_mixture", expectDialogue = true)
                give("dramen_branch")
                give("pestle_and_mortar")
                useOnHeld("pestle_and_mortar", "dramen_branch", expectDialogue = true)
                useOnHeld("chickenquest_cinamon", "chickenquest_brulee_mixture_egg", expectDialogue = true)
                expectCarrying("chickenquest_brulee_mixture_cinamon")

                // K'klik, in the lair (Zanaris), with ice gloves on.
                give("ice_gloves")
                wear("ice_gloves")
                heldOp("chickenquest_dragon_coin", "Rub", options = listOf("Please flambe this creme brulee for me."), expectDialogue = true)
                expectCarrying("chickenquest_brulee_mixture_supreme")
                expectNotCarrying("chickenquest_dragon_coin")

                standAt(DINING, teleport = true)
                useOnLoc("chickenquest_brulee_mixture_supreme", "hundred_varze_base", near = STATUE, radius = 1, expectDialogue = true)
                expectComplete()
            }
        )

    @Test
    fun GameTestState.`kklik without ice gloves keeps the token until there is a brulee`() =
        runPlaythrough(
            playthrough(RFD_AMIK, RfdAmik::class, RecipeForDisaster::class, Zanaris::class, TempSpawnsScript::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdAmik.COOK_TOLD)
                setLevel("hitpoints", 99)
                give("raw_chicken")
                standAt(SHRINE_SIDE, teleport = true)
                useOnLoc("raw_chicken", "fairy_chicken_shrine", near = SHRINE, radius = 2)
                kill("black_dragon", at = DRAGON)
                pickUp("chickenquest_dragon_coin", near = DRAGON)
                val goAhead = listOf("Please flambe this creme brulee for me.", "Go ahead, I'll be fine.")
                heldOp("chickenquest_dragon_coin", "Rub", options = goAhead, expectDialogue = true)
                expectNotHeard("The dragon's token has vanished from your backpack.")
                expectMessage("You don't have a brulee ready to flambe.")
                expectCarrying("chickenquest_dragon_coin")

                give("chickenquest_brulee_mixture_cinamon")
                heldOp("chickenquest_dragon_coin", "Rub", options = goAhead, expectDialogue = true)
                expectHeard("The dragon's token has vanished from your backpack.")
                expectCarrying("chickenquest_brulee_mixture_supreme")
                expectNotCarrying("chickenquest_dragon_coin")
            }
        )

    @Test
    fun GameTestState.`a lost egg comes back from the nest once there is room`() =
        runPlaythrough(
            playthrough(RFD_AMIK, RfdAmik::class, RecipeForDisaster::class, Zanaris::class, TempSpawnsScript::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdAmik.COOK_TOLD)
                setVarbit("chickenquest_wom_warning", 1)
                setVarbit("chickenquest_chicken_dead", 1)
                preloadZone(RfdAmik.NEST_AT, radius = 2) // the empty nest on the real map
                give("raw_chicken")
                standAt(SHRINE_SIDE, teleport = true)
                useOnLoc("raw_chicken", "fairy_chicken_shrine", near = SHRINE, radius = 2)
                give("pot_empty", 28) // a full pack: the shrine took the chicken
                locOp("chickenquest_evil_chicken_nest", "Search", near = RfdAmik.NEST_AT, radius = 1)
                expectMessage("You don't have enough inventory space.")
                expectNotCarrying("chickenquest_evil_chicken_egg")
                server("room for one") { player -> player.inv[0] = null }
                locOp("chickenquest_evil_chicken_nest", "Search", near = RfdAmik.NEST_AT, radius = 1, expectDialogue = true)
                expectCarrying("chickenquest_evil_chicken_egg")
            }
        )

    /** Nothing mills sweetcorn here, so the pot the recipe needs must be for sale. */
    @Test
    fun GameTestState.`the grand exchange sells a pot of cornflour`() =
        runPlaythrough(
            playthrough(RFD_AMIK, RfdAmik::class, RecipeForDisaster::class, GrandExchangeScript::class) {
                give("coins", 100_000)
                // The last offer, so Repeat Offer sets it up without the client's item search.
                setVarp("ge_last_offer_item", POT_OF_CORNFLOUR)
                setVarp("ge_last_offer_quantity", 1)
                npcOp("ge_clerk_1", "Exchange", at = CLERK, expectDialogue = false)
                ifButton("ge_offers:collectall", sub = 1) // Repeat Offer
                ifButton("ge_offers:setup_confirm")
                expectMessage("Grand Exchange: Finished buying 1 x Pot of cornflour.")
                ifButton("ge_offers:collectall", sub = 0)
                expectCarrying("chickenquest_pot_cornflour")
            }
        )

    private companion object {
        /** `chickenquest_pot_cornflour`. */
        const val POT_OF_CORNFLOUR = 7468
        val CLERK = coords("0_49_54_28_32")
        val STATUE = CoordGrid(1865, 5321, 0)
        val DINING = CoordGrid(1863, 5322, 0)
        val KITCHEN = CoordGrid(3209, 3214, 0)
        val COOK = coords("0_50_50_8_15")
        val WOM = coords("0_48_50_17_54")
        val VANILLA = CoordGrid(2816, 2895, 0)
        val VANILLA_SIDE = CoordGrid(2815, 2895, 0)
        val SHRINE = CoordGrid(2453, 4477, 0)
        val SHRINE_SIDE = CoordGrid(2453, 4475, 0)
        val CHICKEN = CoordGrid(2455, 4399, 0)
        val DRAGON = coords("0_38_68_30_20")
    }
}
