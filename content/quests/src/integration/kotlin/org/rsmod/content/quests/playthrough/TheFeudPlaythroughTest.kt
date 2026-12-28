package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.thefeud.TheFeud
import org.rsmod.content.quests.thefeud.TheFeud.Companion.THE_FEUD
import org.rsmod.map.CoordGrid

/**
 * The Feud, one step per OSRS Wiki Quick guide step: Ali Morrisane, the desert disguise, Drunken
 * Ali's three beers, the bandits and the Menaphite thugs, Ali the Camel Man's receipts, Ali the
 * Operator's three pickpockets (the street urchin's distraction, the oak blackjack), the mayor's
 * villa (cactus, keys, stairs, the 1-1-2-3-5-8 safe), the jewels, Traitorous Ali (the barman, Ali
 * the Hag's snake and camel dung, the poisoned drink), the Tough Guy, the Bandit champion, the
 * mayor and back to Ali Morrisane. Npcs stand on their world spawns (`npcs_members*.toml`), locs
 * are the real map's (Wiki {{Map}} pins: the money pot 3355,2953, the cactus 3363,2967).
 *
 * The quest's stage constants are private, so the stages are mirrored in the companion.
 *
 * Snake charming succeeds 3 times in 4 (`random.of(1, CHARM_ODDS)`): the money pot's charm is used
 * on a desert snake with the roll pinned to succeed.
 *
 * Fights aren't simulated (`npcKilled`).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TheFeudPlaythroughTest {
    @Test
    fun GameTestState.`the feud playthrough`() =
        runPlaythrough(
            playthrough(THE_FEUD, TheFeud::class) {
                start()
                pollnivneach()
                camels()
                pickpocketing()
                jewels()
                handInJewels()
                traitor()
                snakeToHag()
                dungAndPoison()
                gangLeaders()
            }
        )

    /**
     * Interruption: walking off before each hand-in (the jewels to Ali the Operator, the snake
     * basket to Ali the Hag) keeps the item and the stage; talking again finishes the hand-in.
     */
    @Test
    fun GameTestState.`the feud close before each hand-in`() =
        runPlaythrough(
            playthrough(THE_FEUD, TheFeud::class) {
                start()
                pollnivneach()
                camels()
                pickpocketing()
                jewels()
                // The jewels box comes after four chat pages; close on the second.
                talkAndClose("feud_egyptian_minder_multi", closeAfter = 2, at = OPERATOR)
                expectState(JEWELS)
                expectCarrying("feud_mayors_jewels")
                handInJewels()
                traitor()
                useOnLoc("coins", "feud_money_bowl", near = MONEY_POT, radius = 2)
                charmSnake()
                // The basket box comes after twelve chat pages; close on the third.
                talkAndClose("feud_hag_multi", closeAfter = 3, at = HAG)
                expectState(SNAKE)
                expectCarrying("basket_with_snake")
                talk("feud_hag_multi")
                expectState(DUNG)
                expectNotCarrying("basket_with_snake")
            }
        )

    /**
     * rsmod-backlog#1217: at state POISON without the poison, Ali the Hag gives another (Transcript:The_Feud,
     * "Talking to Ali the Hag": "I lost the first batch." ... "I'll give you another batch this once.").
     */
    @Test
    fun GameTestState.`the feud hag gives another poison when it is lost`() =
        runPlaythrough(
            playthrough(THE_FEUD, TheFeud::class) {
                start()
                forceState(POISON)
                expectNotCarrying("poison_from_hag")
                talk("feud_hag_multi", at = HAG)
                expectHeard("I'll give you another batch this once.")
                expectCarrying("poison_from_hag")
                expectState(POISON)
            }
        )

    /** Requirement: Ali Morrisane won't hand out the quest below 30 Thieving; at 30 he does. */
    @Test
    fun GameTestState.`the feud requirements`() =
        runPlaythrough(
            playthrough(THE_FEUD, TheFeud::class) {
                setLevel("thieving", 29)
                talk("feud_ali_m", at = ALI_M)
                expectState(0)
                setLevel("thieving", 30)
                talk("feud_ali_m", options = START_OPTIONS)
                expectState(TheFeud.STARTED)
            }
        )

    /** Getting started: Ali Morrisane in Al Kharid (30 Thieving); the disguise from his wares. */
    private fun PlaythroughBuilder.start() {
        setLevel("thieving", 30)
        talk("feud_ali_m", at = ALI_M, options = START_OPTIONS)
        expectState(TheFeud.STARTED)
        // Buy a Kharidian headpiece and a fake beard (shops aren't loaded) and combine them.
        give("feud_karidian_fakebeard")
        give("feud_karidian_turban")
        useOnHeld("feud_karidian_fakebeard", "feud_karidian_turban")
        expectCarrying("feud_desert_disguise")
        expectNotCarrying("feud_karidian_turban")
        give("coins", COINS)
    }

    /** Pollnivneach: three beers on Drunken Ali (each talked through), then both gangs. */
    private fun PlaythroughBuilder.pollnivneach() {
        give("beer", 3)
        useOnNpc("beer", "feud_drunken_ali_multi", at = DRUNKEN_ALI)
        expectState(BEER1)
        talk("feud_drunken_ali_multi")
        useOnNpc("beer", "feud_drunken_ali_multi")
        expectState(BEER2)
        talk("feud_drunken_ali_multi")
        useOnNpc("beer", "feud_drunken_ali_multi")
        expectState(GANGS)
        expectNotCarrying("beer")
        talk("feud_drunken_ali_multi")
        // The bandits by the general store, then the Menaphite thugs west of the bar.
        talk("feud_arabian_guard_multi", at = BANDIT)
        expectState(GANGS)
        talk("feud_egyptian_doorman_multi", at = THUG)
        expectState(CAMELS)
    }

    /** Camels: both camels for 500 coins, then a receipt each to a thug and a bandit. */
    private fun PlaythroughBuilder.camels() {
        talk(
            "feud_ali_the_discount_camel_seller_multi",
            at = CAMEL_MAN,
            options =
                listOf(
                    "Are those camels around the side for sale?",
                    "What price do you want for both of them?",
                    "Would 500 gold coins for the pair of them do?",
                ),
        )
        expectState(RECEIPTS)
        expectCarrying("feud_camel_receipt", 2)
        // A hand-in closed before its end takes the receipt without the flag: Ali the Camel Man gives
        // a missing receipt again (free, at this stage), then the hand-in is done again.
        redoFirst { talk("feud_ali_the_discount_camel_seller_multi", at = CAMEL_MAN) }
        talk("feud_egyptian_doorman_multi", at = THUG)
        expectState(RECEIPTS)
        expectCarrying("feud_camel_receipt", 1)
        redoFirst { talk("feud_ali_the_discount_camel_seller_multi", at = CAMEL_MAN) }
        talk("feud_arabian_guard_multi", at = BANDIT)
        expectState(JOIN)
        expectNotCarrying("feud_camel_receipt")
    }

    /** Pickpocketing: join the Menaphites, then three villagers (urchin, then blackjack). */
    private fun PlaythroughBuilder.pickpocketing() {
        talk(
            "feud_egyptian_minder_multi",
            at = OPERATOR,
            options = listOf("Yes, of course, those bandits should be taught a lesson.", "No thanks."),
        )
        expectState(JOINED)
        // 1st villager.
        npcOp("feud_villager_multi_1", "Pickpocket", at = VILLAGER, expectDialogue = false)
        expectState(PICK1)
        // The operator's advice: a distraction ("above" re-shows his menu).
        talk(
            "feud_egyptian_minder_multi",
            options =
                listOf(
                    "Yeah, I could do with a bit of advice.",
                    "Nah, no problems here. I want to ask you about something else.",
                    "No thanks.",
                ),
        )
        expectState(PICK1)
        // 2nd villager: the street urchin (a villager within sight) distracts him.
        talk("feud_street_urchin", at = URCHIN)
        npcOp("feud_villager_multi_1", "Pickpocket", expectDialogue = false)
        expectState(PICK2)
        talk("feud_street_urchin", options = listOf("Here you go, thanks."))
        // 3rd villager: the oak blackjack, wielded (the knock-out is folded into the pickpocket).
        talk("feud_egyptian_minder_multi", options = listOf("Yeah, I could do with a bit of advice."))
        expectCarrying("blackjack_oak")
        wear("blackjack_oak")
        npcOp("feud_villager_multi_1", "Pickpocket", expectDialogue = false)
        expectState(PICK3)
    }

    /** Jewels: the operator's keys, the cactus stake-out, the villa and its safe. */
    private fun PlaythroughBuilder.jewels() {
        talk("feud_egyptian_minder_multi", at = OPERATOR)
        expectState(BURGLARY)
        expectCarrying("feud_mayors_house_keys")
        // Without the disguise and gloves the stake-out is refused.
        locOp("feud_cactus_row", "Hide-behind", near = CACTUS, expectDialogue = true)
        expectState(BURGLARY)
        give("leather_gloves")
        wear("leather_gloves")
        wear("feud_desert_disguise")
        locOp("feud_cactus_row", "Hide-behind", near = CACTUS, expectDialogue = true)
        expectState(STAKED)
        useOnLoc("feud_mayors_house_keys", "feud_closed_door_left", near = CACTUS, radius = 12)
        expectState(INSIDE)
        // The stairs in the north-east corner, then the landscape picture beside the bed.
        locOp("feud_insidestairs_base", "Climb-up", near = STAIRS, radius = 6)
        expectLevel(1)
        locOp(
            "feud_mayors_picture",
            "Search",
            near = UPSTAIRS,
            radius = 12,
            options = SAFE_CODE.map { "Turn the dial to $it" },
            expectDialogue = true,
        )
        expectState(JEWELS)
        expectCarrying("feud_mayors_jewels")
        locOp("feud_insidestairs_top", "Climb-down", near = UPSTAIRS, radius = 6)
        expectLevel(0)
    }

    /** The jewels to Ali the Operator. */
    private fun PlaythroughBuilder.handInJewels() {
        talk("feud_egyptian_minder_multi", at = OPERATOR)
        expectState(TRAITOR)
        expectNotCarrying("feud_mayors_jewels")
    }

    /** Traitor: the operator, a thug names him, the kill order, the barman, Ali the Hag. */
    private fun PlaythroughBuilder.traitor() {
        talk("feud_egyptian_minder_multi", at = OPERATOR)
        expectState(TRAITOR)
        talk("feud_egyptian_doorman_multi", at = THUG)
        expectState(TRAITOR_FOUND)
        talk("feud_egyptian_minder_multi", at = OPERATOR)
        expectState(KILL_ORDER)
        talk(
            "feud_ali_the_barman",
            at = BARMAN,
            options = listOf("I'm looking for Traitorous Ali.", "No thanks, I'm ok."),
        )
        talk("feud_hag_multi", at = HAG)
        expectState(SNAKE)
    }

    /** The snake charmer's money pot, a charmed desert snake (see the class doc), the hag. */
    private fun PlaythroughBuilder.snakeToHag() {
        useOnLoc("coins", "feud_money_bowl", near = MONEY_POT, radius = 2)
        expectCarrying("snake_flute")
        expectCarrying("basket_for_snake")
        charmSnake()
        talk("feud_hag_multi", at = HAG)
        expectState(DUNG)
        expectNotCarrying("basket_with_snake")
    }

    /**
     * The charm on a desert snake (the world spawn at 3280,2975). It fails when random.of(1, 4)
     * is 1: pinned to succeed.
     */
    private fun PlaythroughBuilder.charmSnake() {
        pinRandom(2)
        useOnNpc("snake_flute", "feud_desert_snake", at = DESERT_SNAKE)
        expectNotCarrying("basket_for_snake")
        expectCarrying("basket_with_snake")
    }

    /** The kebab seller's sauce on the camel trough, a bucket of dung, the poison in the drink. */
    private fun PlaythroughBuilder.dungAndPoison() {
        talk("feud_kebabman_multi", at = KEBAB_SELLER)
        expectCarrying("superhot_kebab_sauce")
        useOnLoc("superhot_kebab_sauce", "feud_foodtrough", near = DUNG_TILE, radius = 8)
        expectNotCarrying("superhot_kebab_sauce")
        give("bucket_empty")
        useOnLoc("bucket_empty", "feud_ugthanki_pooh", near = DUNG_TILE, radius = 2)
        expectCarrying("feud_camel_pooh_bucket")
        talk("feud_hag_multi", at = HAG)
        expectState(POISON)
        expectCarrying("poison_from_hag")
        expectNotCarrying("feud_camel_pooh_bucket")
        // The poison is used up when the drink is poisoned: a chat closed after it leaves state POISON
        // with no poison, and Ali the Hag gives another.
        redoFirst { talk("feud_hag_multi", at = HAG) }
        useOnLoc(
            "poison_from_hag",
            "feud_poison_beer_table",
            near = BAR_TABLE,
            radius = 8,
            expectDialogue = true,
        )
        expectState(POISONED)
        expectNotCarrying("poison_from_hag")
        talk("feud_egyptian_minder_multi", at = OPERATOR)
        expectState(MEET_LEADER)
    }

    /** Dealing with the thugs: the Tough Guy, the Bandit champion, the mayor, Ali Morrisane. */
    private fun PlaythroughBuilder.gangLeaders() {
        talk("feud_menap_boss", at = MENAPHITE_LEADER)
        npcKilled("feud_menap_toughguy", at = TOUGH_GUY)
        expectState(TOUGH_DEAD)
        talk("feud_villager_multi_1", at = VILLAGER, options = listOf("Ok I'll get to it."))
        expectState(BANDITS)
        talk("feud_bandit_boss", at = BANDIT_LEADER)
        npcKilled("feud_bandit_toughguy", at = CHAMPION)
        expectState(CHAMPION_DEAD)
        talk("feud_villager_multi_1", at = VILLAGER)
        expectState(MAYOR)
        talk("feud_mayor", at = MAYOR_SPAWN)
        talk("feud_ali_m", at = ALI_M, options = listOf("No, I'm really too busy."))
        expectComplete()
        // 600 given - 500 camels + 3 x 5 picked - 10 urchin - 1 pot + 500 reward.
        expectCarrying("coins", 604)
    }

    private companion object {
        /** A world spawn (npcs_members.toml `feud_desert_snake` 0_51_46_16_31). */
        val DESERT_SNAKE = CoordGrid(3280, 2975, 0)
        /** The quest's private stages (`TheFeud.Companion`). */
        const val BEER1 = 2
        const val BEER2 = 3
        const val GANGS = 4
        const val CAMELS = 5
        const val RECEIPTS = 6
        const val JOIN = 7
        const val JOINED = 8
        const val PICK1 = 9
        const val PICK2 = 10
        const val PICK3 = 11
        const val BURGLARY = 12
        const val STAKED = 13
        const val INSIDE = 14
        const val JEWELS = 15
        const val TRAITOR = 16
        const val TRAITOR_FOUND = 17
        const val KILL_ORDER = 18
        const val SNAKE = 19
        const val DUNG = 20
        const val POISON = 21
        const val POISONED = 22
        const val MEET_LEADER = 23
        const val TOUGH_DEAD = 24
        const val BANDITS = 25
        const val CHAMPION_DEAD = 26
        const val MAYOR = 27

        const val COINS = 600
        val SAFE_CODE = listOf(1, 1, 2, 3, 5, 8)
        val START_OPTIONS =
            listOf(
                "Are you really the greatest salesman in the world?",
                "I'd like to help you, but...",
                "Yes.",
                "Okay.",
            )

        /** World spawns. */
        val ALI_M = coords("0_51_50_40_11")
        val DRUNKEN_ALI = coords("0_52_46_31_14")
        val BARMAN = coords("0_52_46_33_12")
        val BANDIT = coords("0_52_46_26_50")
        val THUG = coords("0_52_46_14_14")
        val CAMEL_MAN = coords("0_52_46_21_22")
        val OPERATOR = coords("0_52_46_6_13")
        val URCHIN = coords("0_52_46_32_26")
        /** A `feud_villager_multi_1` spawn, five tiles from the urchin (his range is 10). */
        val VILLAGER = coords("0_52_46_31_31")
        val HAG = coords("0_52_46_17_43")
        val KEBAB_SELLER = coords("0_52_46_26_31")
        val MENAPHITE_LEADER = coords("0_52_46_6_12")
        val BANDIT_LEADER = coords("0_52_46_27_56")
        val MAYOR_SPAWN = coords("0_52_46_40_27")
        /** Next to the leaders, where they summon their fighters. */
        val TOUGH_GUY = coords("0_52_46_8_12")
        val CHAMPION = coords("0_52_46_29_56")

        /** Real map: Wiki pins for the money pot and the cactus outside the villa. */
        val MONEY_POT = CoordGrid(3355, 2953, 0)
        val CACTUS = CoordGrid(3363, 2967, 0)
        /** The villa's stairs (the quest's telejump tiles). */
        val STAIRS = CoordGrid(3374, 2978, 0)
        val UPSTAIRS = CoordGrid(3374, 2978, 1)
        /** Where the quest drops the fresh dung, behind the camel shop. */
        val DUNG_TILE = CoordGrid(3341, 2962, 0)
        /** Traitorous Ali's table in the Asp & Snake bar, by the barman. */
        val BAR_TABLE = CoordGrid(3360, 2957, 0)
    }
}
