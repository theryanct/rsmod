package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.aggie.Aggie
import org.rsmod.content.quests.princeali.PrinceAliRescue
import org.rsmod.content.quests.princeali.PrinceAliRescue.Companion.PRINCE_ALI_RESCUE

/**
 * Prince Ali Rescue, one step per OSRS Wiki Quick guide step: Hassan and Osman in Al Kharid; Ned's
 * wig, Aggie's yellow dye and skin paste (Aggie is her own script, loaded here); Keli's key
 * imprint; Joe's three beers; Keli tied up with a rope; the cell door; the Prince; Hassan's reward.
 *
 * This server keeps the original key route: the imprint and a bronze bar go to Osman, and Leela
 * hands over the copy once the disguise is ready (the Quick guide's furnace step is not in the
 * quest script). Not covered: buying the rope / skirt / beers, gathering the paste ingredients
 * (given), and Ned's rope sale.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PrinceAliRescuePlaythroughTest {
    @Test
    fun GameTestState.`prince ali rescue playthrough`() =
        runPlaythrough(
            playthrough(PRINCE_ALI_RESCUE, PrinceAliRescue::class, Aggie::class) {
                toCellOpened()
                // Quick guide: the Prince takes the disguise and escapes.
                talk("prince_ali_prison", at = PRINCE)
                expectState(PrinceAliRescue.ESCAPED)
                disguiseTaken()
                // Quick guide: report back to Hassan.
                talk("hassan", at = HASSAN)
                expectComplete()
                expectCarrying("coins", REWARD_COINS)
            }
        )

    /**
     * Interruption: closing the chat at the Prince's escape box keeps the disguise (it is taken
     * after the chat); talking again frees him.
     */
    @Test
    fun GameTestState.`prince ali rescue close the disguise hand-in then talk again`() =
        runPlaythrough(
            playthrough(PRINCE_ALI_RESCUE, PrinceAliRescue::class, Aggie::class) {
                toCellOpened()
                talk("prince_ali_prison", at = PRINCE, closeAt = CloseAt.Box)
                expectState(PrinceAliRescue.KELI_TIED)
                expectCarrying("blondwig")
                expectCarrying("skinpaste")
                expectCarrying("pink_skirt")
                expectCarrying("princeskey")
                talk("prince_ali_prison")
                expectState(PrinceAliRescue.ESCAPED)
                disguiseTaken()
            }
        )

    /**
     * Regression (use-on hand-in, multinpc): the soft clay used on Lady Keli takes the imprint
     * like Talk-to does. The world spawns her `princequest` multinpc base `lady_keli`; the
     * binding is on the `lady_keli_vis` child her Talk-to uses (NpcU resolves the child first).
     */
    @Test
    fun GameTestState.`prince ali rescue use the soft clay on keli`() =
        runPlaythrough(
            playthrough(PRINCE_ALI_RESCUE, PrinceAliRescue::class, Aggie::class) {
                // Skips Hassan and Osman (covered by the playthrough).
                forceState(PrinceAliRescue.BRIEFED)
                give("softclay")
                useOnNpc("softclay", "lady_keli", at = KELI, options = KELI_KEY)
                expectNotCarrying("softclay")
                expectCarrying("keyprint")
            }
        )

    /** Quick guide: Hassan, Osman, the disguise, the key, Joe, Keli and the cell door. */
    private fun PlaythroughBuilder.toCellOpened() {
        // Getting started: Chancellor Hassan in the Al Kharid palace.
        talk(
            "hassan",
            at = HASSAN,
            options = listOf("Is there anything I can help you with?", "Yes."),
        )
        expectState(PrinceAliRescue.STARTED)
        // Osman, just north of the palace.
        talk("osman", at = OSMAN, options = listOf("No. I think I know everything I need to."))
        expectState(PrinceAliRescue.BRIEFED)
        // Leela in Draynor (first meeting).
        talk("leela", at = LEELA, options = listOf("Don't think so. I'll go and prepare."))
        // Obtaining a disguise: Ned's wig from 3 balls of wool.
        give("ball_of_wool", 3)
        talk(
            "ned",
            at = NED,
            options =
                listOf(
                    "Could you make other things apart from rope?",
                    "How about some sort of wig?",
                    // "I have them here. Please make me a wig." is the only option: auto-picked.
                ),
        )
        expectNotCarrying("ball_of_wool")
        expectCarrying("plainwig")
        // Aggie's yellow dye (2 onions, 5 coins) and skin paste.
        give("onion", 2)
        give("coins", DYE_PRICE)
        talk(
            "aggie",
            at = AGGIE,
            options =
                listOf(
                    "Can you make dyes for me please?",
                    // Aggie's Wiki dye talk (Transcript:Aggie).
                    "What do you need to make yellow dye?",
                    "Okay, make me some yellow dye please.",
                ),
        )
        expectCarrying("yellowdye")
        give("ashes")
        give("pot_flour")
        give("bucket_water")
        give("redberries")
        talk(
            "aggie",
            options = listOf("Can you make skin paste?", "Yes please. Mix me some skin paste."),
        )
        expectCarrying("skinpaste")
        useOnHeld("yellowdye", "plainwig")
        expectCarrying("blondwig")
        expectNotCarrying("plainwig")
        // The pink skirt (Thessalia's, bought: given).
        give("pink_skirt")
        // Obtaining a key: Keli shows it; the soft clay takes the imprint.
        give("softclay")
        talk("lady_keli", at = KELI, options = KELI_KEY)
        expectNotCarrying("softclay")
        expectCarrying("keyprint")
        // The imprint and a bronze bar to Osman, who has the copy sent to Leela.
        give("bronze_bar")
        talk("osman", at = OSMAN, options = listOf("I'll get going."))
        expectState(PrinceAliRescue.KEY_MADE)
        expectNotCarrying("keyprint")
        expectNotCarrying("bronze_bar")
        // Leela, with the whole disguise: the key, and the guard to deal with.
        talk("leela", at = LEELA)
        expectCarrying("princeskey")
        // Breaking out: three beers for Joe.
        give("beer", JOE_BEERS)
        talk("joe", at = JOE, options = listOf("I have some beer here. Fancy one?"))
        expectState(PrinceAliRescue.JOE_DRUNK)
        expectNotCarrying("beer")
        // The rope on Lady Keli.
        give("rope")
        useOnNpc("rope", "lady_keli", at = KELI)
        expectState(PrinceAliRescue.KELI_TIED)
        expectNotCarrying("rope")
        // The key on the cell door.
        useOnLoc("princeskey", "alidoor", near = PRINCE, radius = 5)
    }

    private fun PlaythroughBuilder.disguiseTaken() {
        expectNotCarrying("blondwig")
        expectNotCarrying("skinpaste")
        expectNotCarrying("pink_skirt")
        expectNotCarrying("princeskey")
    }

    private companion object {
        val HASSAN = coords("0_51_49_38_27")
        val OSMAN = coords("0_51_49_22_44")
        val LEELA = coords("0_48_50_41_62")
        val NED = coords("0_48_50_27_59")
        val AGGIE = coords("0_48_50_14_58")
        val KELI = coords("0_48_50_56_44")
        val JOE = coords("0_48_50_53_46")
        val PRINCE = coords("0_48_50_52_41")
        val KELI_KEY =
            listOf(
                "Heard of you? You're famous in Gielinor!",
                "What's your latest plan then?",
                "How do you know someone won't try to free him?",
                "Could I see the key please?",
                "Could I touch the key for a moment please?",
            )
        const val DYE_PRICE = 5
        const val JOE_BEERS = 3
        const val REWARD_COINS = 700
    }
}
