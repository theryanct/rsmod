package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.QuestStateMigrationScript
import org.rsmod.content.quests.touristtrap.TouristTrap
import org.rsmod.content.quests.touristtrap.TouristTrap.Companion.TOURIST_TRAP
import org.rsmod.content.quests.touristtrap.TtCamp

/**
 * The Tourist Trap, one step per OSRS Wiki Quick guide step. Npc coords are the world spawns; loc
 * searches start at the coords `TtCamp` documents (the mine carts at 3303,9417 and 3318,9430).
 *
 * The chain lockpick's roll is pinned to a success, and so are the experimental anvil's dart tip
 * (Smithing 20) and the feathers on it (Fletching 10): the prototype dart is made, not given. Not
 * driven: the camp gate / mine door / mine cart rides (the runner teleports next to each target).
 */
@Execution(ExecutionMode.SAME_THREAD)
class TouristTrapPlaythroughTest {
    @Test
    fun GameTestState.`tourist trap playthrough`() =
        runPlaythrough(
            playthrough(
                TOURIST_TRAP,
                TouristTrap::class,
                TtCamp::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            ) {
                // Getting started: Irena, south of the Shantay Pass.
                talk(
                    "tourtrap_qip_irena_multi_sad",
                    at = IRENA,
                    options = listOf("What's the matter?", "Yes."),
                )
                expectState(1)
                // Getting into the camp: the Mercenary Captain picks a fight, and drops the key.
                talk(
                    "desertminingcaptain",
                    at = CAPTAIN,
                    options =
                        listOf(
                            "Wow! A real captain!",
                            "I'd love to work for a tough guy like you!",
                            "Can't I do something for a strong Captain like you?",
                            "Sorry Sir, I don't think I can do that.",
                            "It's a funny captain who can't fight his own battles!",
                        ),
                )
                expectState(2)
                kill("desertminingcaptain")
                expectState(4)
                expectCarrying("metal_key")
                // Getting into the mine: the male slave by the mine doors.
                talk(
                    "tourtrap_qip_mineslave_clothes_multi",
                    at = SLAVE,
                    options =
                        listOf(
                            "I've just arrived.",
                            "Oh yes, that sounds interesting.",
                            "What's that then?",
                            "I can try to undo them for you.",
                            "It's funny you should say that...",
                        ),
                )
                expectState(5)
                // The lockpick roll (random.of(3) == 0 fails: pinned to 1, a success), then the trade.
                give("desert_shirt")
                give("desert_robe")
                give("desert_boots")
                pinRandom(1, 1, 1, 1)
                talk(
                    "tourtrap_qip_mineslave_clothes_multi",
                    options = listOf("Yeah, okay, let's give it a go.", "Yes, I'll trade."),
                )
                expectState(8)
                expectCarrying("slave_shirt")
                expectCarrying("slave_robe")
                expectCarrying("slave_boots")
                expectNotCarrying("desert_shirt")
                expectNotCarrying("desert_robe")
                expectNotCarrying("desert_boots")
                wear("slave_shirt")
                wear("slave_robe")
                wear("slave_boots")
                // The guard at the cave entrance wants a Tenti pineapple.
                talk(
                    "tourtrap_qip_desert_mining_guard_still_1",
                    at = CAVE_GUARD,
                    options =
                        listOf(
                            "I'd like to mine in a different area.",
                            "Yes sir, you're quite right sir.",
                            "Yes sir, we understand each other perfectly.",
                        ),
                )
                expectState(10)
                // The plans: Al Shabim's key, Captain Siad distracted, the chest.
                talk(
                    "al_shabim",
                    at = SHABIM,
                    options = listOf("I am looking for a pineapple.", "Yes, I'm interested."),
                )
                expectState(11)
                expectCarrying("thbedobinkey")
                locOp("capt_siad_bookcase", "Search", near = SIAD, expectDialogue = true)
                talk(
                    "capt_siad",
                    at = SIAD,
                    options =
                        listOf(
                            "I wanted to have a chat?",
                            "You seem to have a lot of books!",
                            "So, you're interested in sailing?",
                            "I could tell by the cut of your jib.",
                        ),
                )
                locOp("captain_siads_chest_closed", "Open", near = SIAD, expectDialogue = true)
                expectState(12)
                expectCarrying("thcaptplans")
                // Al Shabim sees the plans (the anvil needs a bar, 10 feathers and a hammer).
                give("bronze_bar")
                give("feather", 10)
                give("hammer")
                talk(
                    "al_shabim",
                    options = listOf("Yes, I'm very interested.", "Yes, I'm kind of curious."),
                )
                expectState(13)
                // The experimental anvil in the north tent: the bar -> the prototype dart tip
                // (Smithing 20, TouristTrap.SMITHING_LEVEL). One roll, the randomDouble success
                // check, pinned to 0 (0.0 < the chance: success, so no waste roll follows).
                setLevel("smithing", 20)
                setLevel("fletching", 10)
                pinRandom(0)
                useOnLoc(
                    "bronze_bar",
                    "experimental_anvil",
                    near = ANVIL,
                    options = listOf("Yes. I'd like to try."),
                    expectDialogue = true,
                )
                expectCarrying("thprotodarttip")
                expectNotCarrying("bronze_bar")
                // Ten feathers on the tip: the prototype dart (Fletching 10,
                // TouristTrap.FLETCHING_LEVEL). One roll, pinned to 0 (success).
                pinRandom(0)
                useOnHeld("thprotodarttip", "feather", expectDialogue = true)
                expectCarrying("thprotodart")
                expectNotCarrying("thprotodarttip")
                expectNotCarrying("feather")
                // Interruption: close the dart hand-in right after the dart is shown. The trade is
                // whole (pineapple, darts, state) and a re-talk is the post-trade chat.
                talkAndClose("al_shabim", closeAfter = 2)
                expectState(16)
                expectNotCarrying("thprotodart")
                expectNotCarrying("thcaptplans")
                expectNotCarrying("thbedobinkey")
                expectCarrying("tentipineapple")
                expectCarrying("bronze_dart", 6)
                talk("al_shabim", options = listOf("Goodbye!"))
                expectState(16)
                expectCarrying("tentipineapple")
                // Finding Ana: the pineapple for the guard, a barrel, Ana in the barrel.
                useOnNpc("tentipineapple", "tourtrap_qip_desert_mining_guard_still_1")
                expectState(17)
                expectNotCarrying("tentipineapple")
                locOp(
                    "thminebarrel_empty",
                    "Search",
                    near = WEST_CART,
                    radius = 10,
                    options = listOf("Yeah, cool!"),
                    expectDialogue = true,
                )
                expectCarrying("thminebarrel_empty")
                useOnNpc("thminebarrel_empty", "tourtrap_qip_ana_multi", at = ANA)
                expectState(18)
                expectNotCarrying("thminebarrel_empty")
                expectCarrying("thanainabarrel")
                // Saving Ana: the eastern mine cart, the full barrel, the winch bucket.
                useOnLoc(
                    "thanainabarrel",
                    "touristtrap_minecart",
                    near = EAST_CART,
                    radius = 3,
                    expectDialogue = true,
                )
                expectState(19)
                expectNotCarrying("thanainabarrel")
                locOp(
                    "thminebarrel_full",
                    "Search",
                    near = WEST_CART,
                    radius = 10,
                    expectDialogue = true,
                )
                expectState(20)
                expectCarrying("thanainabarrel")
                useOnLoc(
                    "thanainabarrel",
                    "tourtrap_qip_ropepullthingy2",
                    near = WEST_CART,
                    radius = 24,
                    options = listOf("Yes please.", "I said you were very gregarious!"),
                    expectDialogue = true,
                )
                expectState(21)
                expectNotCarrying("thanainabarrel")
                // On the surface: the winch, the barrel beside it, the wooden cart, the driver.
                locOp(
                    "tourtrap_qip_ropepullthingy",
                    "Operate",
                    near = CAMP_SOUTH_WEST,
                    radius = 16,
                    expectDialogue = true,
                )
                expectState(22)
                locOp(
                    "thminebarrel_ana_winchside",
                    "Search",
                    near = CAMP_SOUTH_WEST,
                    radius = 16,
                    expectDialogue = true,
                )
                expectState(23)
                expectCarrying("thanainabarrel")
                useOnLoc(
                    "thanainabarrel",
                    "tourtrap_qip_cart_normal",
                    near = CAMP_CENTRE,
                    radius = 16,
                    expectDialogue = true,
                )
                expectState(24)
                expectNotCarrying("thanainabarrel")
                talk(
                    "mining_cart_driver",
                    at = DRIVER,
                    options =
                        listOf(
                            "Nice cart.",
                            "One wagon wheel says to the other, 'I'll see you around'.",
                            "'One good turn deserves another'",
                            "Fired... no, shot perhaps!",
                            "In for a penny in for a pound.",
                            "Well, you see, it's like this...",
                            "Prison riot in ten minutes, get your cart out of here!",
                            "You can't leave me here, I'll get killed!",
                        ),
                )
                expectState(25)
                locOp(
                    "tourtrap_qip_cart_normal",
                    "Search",
                    near = CAMP_CENTRE,
                    radius = 16,
                    options = listOf("Yes, I'll get on."),
                    expectDialogue = true,
                )
                expectState(26)
                expectCarrying("thanainabarrel")
                // Back to Irena: Ana's key and the two reward skills.
                talk("tourtrap_qip_irena_multi_sad", options = listOf("Fletching.", "Agility."))
                expectComplete()
                expectCarrying("thgoodminekey")
                expectNotCarrying("thanainabarrel")
            }
        )

    /** Declining Irena's start prompt leaves the quest unstarted. */
    @Test
    fun GameTestState.`tourist trap declined start`() =
        runPlaythrough(
            playthrough(TOURIST_TRAP, TouristTrap::class, TtCamp::class) {
                talk(
                    "tourtrap_qip_irena_multi_sad",
                    at = IRENA,
                    options = listOf("What's the matter?", "No."),
                )
                expectState(0)
            }
        )

    /** #1265: with Al Shabim's permission the journal said "Take the dart" before there was one. */
    @Test
    fun GameTestState.`tourist trap journal asks for the dart before bringing it`() =
        runPlaythrough(
            playthrough(TOURIST_TRAP, TouristTrap::class, TtCamp::class) {
                forceState(TouristTrap.PLANS)
                expectJournal("show Al Shabim the plans")
                forceState(TouristTrap.ANVIL_OK)
                expectJournal("Use the anvil in the northern tent")
                give("thprotodart")
                expectJournal("Take the dart to Al Shabim")
                forceState(TouristTrap.ESCAPED)
                expectJournal("Head back to Irena")
            }
        )

    @Test
    fun GameTestState.`tourist trap old saves are translated once`() =
        runPlaythrough(
            playthrough(TOURIST_TRAP, TouristTrap::class, TtCamp::class, QuestStateMigrationScript::class) {
                oldSave(11, TouristTrap.SHABIM_KEY)
                oldSave(13, TouristTrap.PLANS)
                oldSave(14, TouristTrap.ANVIL_OK)
                oldSave(16, TouristTrap.PINEAPPLE)
                oldSave(25, TouristTrap.DRIVER_OK)
                oldSave(27, TouristTrap.ESCAPED)
                oldSave(28, TouristTrap.KEY_GIVEN)
                oldSave(29, TouristTrap.FIRST_SKILL)
                oldSave(30, TouristTrap.COMPLETE)
            }
        )

    /** A save from before the numbers moved: [old] becomes [new] at login, and a second login keeps it. */
    private fun PlaythroughBuilder.oldSave(old: Int, new: Int) {
        setVarp("desertrescue", old)
        setVarp("quest_state_migrations", 0)
        relogHere(restart = false)
        expectState(new)
        relogHere(restart = false)
        expectState(new)
    }

    /** The journal's current (dark blue) line contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val current = QuestJournalText.currentText(player, TOURIST_TRAP.listRow)
            check(text in current) { "journal shows '$current', expected '$text'" }
        }
    }

    private companion object {
        val IRENA = coords("0_51_48_39_40")
        val CAPTAIN = coords("0_51_47_6_21")
        val SLAVE = coords("0_51_47_39_17")
        val CAVE_GUARD = coords("0_51_147_15_6")
        val SHABIM = coords("0_49_47_35_21")
        /** Quest Helper useAnvil (qh_steps.tsv): the experimental anvil at (3171,3048). */
        val ANVIL = coords("0_49_47_35_40")
        val SIAD = coords("1_51_47_27_25")
        val ANA = coords("0_51_147_38_58")
        val DRIVER = coords("0_51_47_24_15")
        /** The barrel-room mine cart (3303,9417) and the eastern room's (3318,9430). */
        val WEST_CART = coords("0_51_147_39_9")
        val EAST_CART = coords("0_51_147_54_22")
        /** The camp's south-west corner (the winch) and its centre (the wooden cart). */
        val CAMP_SOUTH_WEST = coords("0_51_47_14_10")
        val CAMP_CENTRE = coords("0_51_47_26_18")
    }
}
