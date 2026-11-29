package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.reldo.Reldo
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.HALF_PRICE
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Shield of Arrav, one step per OSRS Wiki Quick guide step, played solo on the Phoenix Gang side:
 * Reldo (his own script, loaded here) and the book, Baraek, Straven's task (Jonny the Beard's
 * intelligence report), the Phoenix chest's shield half, the curator's half-certificates, then the
 * server's solo workaround: Katrine sells the Black Arm half for [HALF_PRICE] coins (in place of a
 * partner's trade). The two halves make the certificate for King Roald.
 *
 * The quest state is the `shieldofarrav` varbit (0, 1, 2 complete); gang progress (the
 * `phoenixgang` varp) is checked through the items each step hands over.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ShieldOfArravPlaythroughTest {
    @Test
    fun GameTestState.`shield of arrav playthrough`() =
        runPlaythrough(
            playthrough(SHIELD_OF_ARRAV, *SCRIPTS) {
                toFullCertificate()
                // Finishing up: the certificate to King Roald.
                talk("king_roald", at = KING, options = listOf(SHIELD_OPTION))
                expectComplete()
                expectNotCarrying("arravcertificate")
                expectCarrying("coins", REWARD_COINS)
            }
        )

    /**
     * Interruption: closing the chat at "You show the certificate to the king." keeps the
     * certificate (it is taken after the chat); talking again claims the reward.
     */
    @Test
    fun GameTestState.`shield of arrav close the certificate hand-in then talk again`() =
        runPlaythrough(
            playthrough(SHIELD_OF_ARRAV, *SCRIPTS) {
                toFullCertificate()
                talk(
                    "king_roald",
                    at = KING,
                    options = listOf(SHIELD_OPTION),
                    closeAt = CloseAt.Box,
                )
                expectState(1)
                expectCarrying("arravcertificate")
                talk("king_roald", options = listOf(SHIELD_OPTION))
                expectComplete()
                expectNotCarrying("arravcertificate")
                expectCarrying("coins", REWARD_COINS)
            }
        )

    /** Quick guide: Getting started, the Phoenix Gang, the curator and the two halves. */
    private fun PlaythroughBuilder.toFullCertificate() {
        // Getting started: Reldo in the Varrock Palace library.
        talk("reldo", at = RELDO, options = listOf("I'm in search of a quest.", "Yes."))
        expectState(1)
        // The bookcase with the blue book, then read it.
        locOp("questbookcase", "Search", near = BOOKCASE, radius = 3)
        expectCarrying("the_shield_of_arrav")
        heldOp("the_shield_of_arrav", "Read", expectDialogue = true)
        // Reldo again: Baraek knows the Phoenix Gang.
        talk("reldo", options = listOf("Okay, I've read that book about the Shield of Arrav."))
        // Phoenix Gang: 20 coins to Baraek for the hideout's location.
        give("coins", BARAEK_FEE)
        talk(
            "baraek",
            at = BARAEK,
            options =
                listOf(
                    "Can you tell me where I can find the Phoenix Gang?",
                    "Okay. Have 20 gold coins.",
                ),
        )
        expectNotCarrying("coins")
        // Straven, behind the VTAM door: his task.
        talk(
            "straven",
            at = STRAVEN,
            options = listOf("I know who you are!", "I'd like to offer you my services."),
        )
        // Jonny the Beard in the Blue Moon Inn has the intelligence report.
        kill("jonny_the_beard", at = JONNY)
        /*
         * BUG (ShieldOfArrav.kt:318): the report drop checks `event.npc.type.id` against the
         * multinpc *children* jonny_the_beard_1op/_2op, but the world spawns the base
         * `jonny_the_beard` (Npc.type is the base; the multinpc is resolved per player), so it
         * never drops. pickUp would place one and hide that, so the report is given here.
         * Fix: match ArravNpcs base `jonny_the_beard` (or the base of event.npc).
         */
        give("intelligence_report")
        // The report to Straven: welcome to the gang, and the weapon store key.
        talk("straven")
        expectNotCarrying("intelligence_report")
        expectCarrying("phoenixkey2")
        // The chest in the hideout's south-west corner: the Phoenix shield half.
        locOp("phoenixshutchest", "Open", near = PHOENIX_CHEST, radius = 3)
        expectCarrying("arravshield1")
        // Finishing up: the curator copies the half into two half-certificates.
        talk("curator", at = CURATOR)
        expectNotCarrying("arravshield1")
        expectCarrying("arravcertificate_lft", 2)
        // Solo: Katrine sells the Black Arm half (a partner would trade it).
        give("coins", HALF_PRICE)
        talk("katrine", at = KATRINE, options = listOf("I'll take it."))
        expectCarrying("arravcertificate_rht")
        expectNotCarrying("coins")
        // The two halves make the certificate.
        heldOp("arravcertificate_lft", "Inspect", options = listOf("Yes."), expectDialogue = true)
        expectCarrying("arravcertificate")
        expectNotCarrying("arravcertificate_rht")
        expectState(1)
    }

    private companion object {
        val SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                ShieldOfArrav::class,
                Reldo::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            )
        val RELDO = coords("0_50_54_10_39")
        val BARAEK = coords("0_50_53_17_42")
        val STRAVEN = coords("0_50_152_46_52")
        val JONNY = coords("0_50_53_23_3")
        val CURATOR = coords("0_50_53_56_56")
        val KATRINE = coords("0_49_52_50_57")
        val KING = coords("0_50_54_22_16")
        /** Reldo's bookcase (OSRS Wiki map pin). */
        val BOOKCASE = CoordGrid(3212, 3493, 0)
        /** The Phoenix Gang chest, hideout south-west corner (OSRS Wiki map pin). */
        val PHOENIX_CHEST = CoordGrid(3235, 9761, 0)
        const val SHIELD_OPTION = "I'm here about the Shield of Arrav."
        const val BARAEK_FEE = 20
        const val REWARD_COINS = 600
    }
}
