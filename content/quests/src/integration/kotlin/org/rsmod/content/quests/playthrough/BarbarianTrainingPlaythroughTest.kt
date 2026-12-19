package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.barbariantraining.BarbarianCavern
import org.rsmod.content.quests.barbariantraining.BarbarianPyres
import org.rsmod.content.quests.barbariantraining.BarbarianTraining
import org.rsmod.content.quests.barbariantraining.BarbarianTraining.Companion.BARBARIAN_TRAINING
import org.rsmod.content.quests.barbariantraining.BarbarianWhirlpool
import org.rsmod.content.quests.taibwowannaitrio.TaiBwoWannaiTrio.Companion.TAI_BWO_WANNAI_TRIO
import org.rsmod.content.skills.firemaking.scripts.Firemaking
import org.rsmod.content.skills.prayer.scripts.BoneBurying
import org.rsmod.map.CoordGrid

/**
 * Barbarian Training (miniquest), in the OSRS Wiki Quick guide's order: heavy rod and barehanded
 * fishing, bow lighting and a pyre ship (through the whirlpool into the Ancient Cavern), both
 * Farming lessons, spears and hastae (after Tai Bwo Wannai Trio), and the attack mix.
 *
 * Real op paths: every Otto conversation, his bed, the bow on oak logs (Firemaking.kt), the dive
 * and the pyre site's Construct. Set instead of driven (the runner can't): the random leaping /
 * barehanded catches (`brut_fishing_r` / `brut_fishing_s` 1 -> 2, Fishing.kt), the planting and
 * pot smashing (Farming.kt needs a weeded patch), the spear and hasta (BarbarianSmithing's make-x
 * interface), the mithril dragon's chewed bones (3/128 drop) and the attack mix (Herblore make-x).
 * Each lesson's hand-in is also closed part-way once, then finished. Relog: not in the runner yet.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BarbarianTrainingPlaythroughTest {
    @Test
    fun GameTestState.`barbarian training playthrough`() =
        runPlaythrough(
            playthrough(BARBARIAN_TRAINING, *SCRIPTS) {
                // Fishing: heavy rod (Quick guide 1-5).
                talk(OTTO, at = OTTO_AT, options = listOf("You think so?", ROD, NO_MORE))
                expectState(1)
                expectVarbit("brut_fishing_r", 1)
                locOp("brut_barbarian_bed", "Search", near = OTTO_AT, radius = 10)
                expectCarrying("brut_fishing_rod")
                setVarbit("brut_fishing_r", 2)
                // Interruption: close the report on its first page (greeting and menu count as pages).
                talkAndClose(OTTO, closeAfter = 2, options = listOf("I've fished with a barbarian rod!"))
                expectVarbit("brut_fishing_r", 3)
                expectState(2)
                // Barehanded fishing (6-8).
                talk(OTTO, options = listOf(HARPOONS, NO_MORE))
                expectVarbit("brut_fishing_s", 1)
                setVarbit("brut_fishing_s", 2)
                talk(OTTO, options = listOf("I've fished with my hands!", NO_MORE))
                expectState(3)

                // Firemaking: lighting oak logs with a bow (9-11).
                talk(OTTO, options = listOf(FIREMAKING, NO_MORE))
                expectVarbit("brut_fire", 1)
                setLevel("firemaking", 35)
                give("oak_logs")
                give("shortbow")
                useOnHeld("oak_logs", "shortbow")
                idle(LIGHT_WAIT) // Lighting retries run on a weak queue (Firemaking.kt).
                expectVarbit("brut_fire", 2)
                expectNotCarrying("oak_logs")
                talk(OTTO, options = listOf("I've set fire to logs with a bow!", NO_MORE))
                expectState(4)
                // Pyre ships (12-14): the lesson, the dive, the bones, the pyre.
                talk(OTTO, options = listOf(PYRE, NO_MORE))
                expectVarbit("brut_craft_ship", 1)
                locOp(
                    "brut_whirlpool",
                    "Dive in",
                    near = WHIRLPOOL,
                    options = listOf("Yes, I wish to enter the unknown."),
                    expectDialogue = true,
                )
                expectNear(CAVERN_ENTRY, radius = 2)
                expectVarbit("brut_tried_pool", 1)
                give("brut_barbarian_bones")
                give("logs")
                give("bronze_axe")
                give("tinderbox")
                setLevel("crafting", 11)
                locOp("brut_burned_ground", "Construct", near = PYRE_SITE, radius = 4)
                expectVarbit("brut_craft_ship", 2)
                expectNotCarrying("brut_barbarian_bones")
                expectNotCarrying("logs")
                talkAndClose(OTTO, closeAfter = 4, options = listOf(TRAINING, "I've created a pyre ship!"))
                expectVarbit("brut_craft_ship", 3)
                expectState(5)
                // After the pyre lesson Otto has a book for the caverns.
                talk(OTTO, options = listOf("Do you have anything for me?", GOODBYE))
                expectCarrying("brut_logbook")

                // Farming: barehanded planting (15-17) and pot smashing (18-20).
                talk(OTTO, options = listOf(TRAINING, AGRICULTURE, NO_MORE))
                expectVarbit("brut_farming_planting", 1)
                setVarbit("brut_farming_planting", 2)
                talk(OTTO, options = listOf(TRAINING, "I've planted seeds with my fists!", NO_MORE))
                expectState(6)
                talk(OTTO, options = listOf(TRAINING, SMASHING, NO_MORE))
                expectVarbit("brut_farming_smashing", 1)
                setVarbit("brut_farming_smashing", 2)
                // The toggle is set after the player's first line: a close before it leaves the lesson
                // reported and the toggle off. Not stuck: Otto's menu then offers to turn it back on
                // (the closed-chat sweep's re-talk picks that).
                talk(
                    OTTO,
                    options = listOf(TRAINING, "I've smashed a pot whilst farming!", NO_MORE),
                    resume = listOf("I'd like to smash my pots when planting trees again."),
                )
                expectState(7)
                expectVarbit("brut_smash_pots_automatically", 1)

                // Smithing (21-26): not before Tai Bwo Wannai Trio (requirement), then spear, hasta.
                talk(OTTO, options = listOf(TRAINING, SPEARS, NO_MORE))
                expectVarbit("brut_smith_spear", 0)
                completeOtherQuest(TAI_BWO_WANNAI_TRIO)
                talk(OTTO, options = listOf(TRAINING, SPEARS, NO_MORE))
                expectVarbit("brut_smith_spear", 1)
                setVarbit("brut_smith_spear", 2)
                talk(OTTO, options = listOf(TRAINING, SPEARS, NO_MORE))
                expectVarbit("brut_smith_spear", 3)
                expectState(8)
                talk(OTTO, options = listOf(TRAINING, HASTAE, NO_MORE))
                expectVarbit("brut_smith_hasta", 1)
                setVarbit("brut_smith_hasta", 2)
                talk(OTTO, options = listOf(TRAINING, HASTAE, NO_MORE))
                expectState(9)

                // Herblore (27-29): the lesson, the mix, the hand-in (the last lesson).
                talk(OTTO, options = listOf(TRAINING, HERBLORE, NO_MORE))
                expectVarbit("brut_herb_potion", 1)
                give("brutal_2dose1attack")
                // Interruption: close at the hand-in; the mix and the lesson change hands together.
                talkAndClose(OTTO, closeAfter = 4, options = listOf(TRAINING, "I've made a barbarian potion!"))
                expectNotCarrying("brutal_2dose1attack")
                expectVarbit("brut_herb_potion", 2)
                expectState(9)
                // Talking again finishes it: "And with that, your training is done."
                talk(OTTO)
                expectComplete()
                // Done: the greeting changes and the top menu stays.
                talk(OTTO, options = listOf("Could you tell me more of these spirits you continually refer to?", GOODBYE))
                expectComplete()
            }
        )

    /** Requirement: Firemaking 35 to light oak logs with a bow (Wiki); 34 is turned away. */
    @Test
    fun GameTestState.`bow lighting needs firemaking 35`() =
        runPlaythrough(
            playthrough(BARBARIAN_TRAINING, *SCRIPTS) {
                // Untaught, a bow does nothing.
                give("oak_logs")
                give("shortbow")
                setLevel("firemaking", 99)
                useOnHeld("oak_logs", "shortbow")
                expectCarrying("oak_logs")
                expectVarbit("brut_fire", 0)
                setVarbit("brut_fire", 1)
                setLevel("firemaking", 34)
                useOnHeld("oak_logs", "shortbow")
                expectCarrying("oak_logs")
                expectVarbit("brut_fire", 1)
                setLevel("firemaking", 35)
                useOnHeld("oak_logs", "shortbow")
                idle(LIGHT_WAIT) // Lighting retries run on a weak queue (Firemaking.kt).
                expectNotCarrying("oak_logs")
                expectVarbit("brut_fire", 2)
            }
        )

    /** Requirement: Crafting and Firemaking 11 for a pyre ship of normal logs (Wiki table). */
    @Test
    fun GameTestState.`pyre ship needs crafting 11`() =
        runPlaythrough(
            playthrough(BARBARIAN_TRAINING, *SCRIPTS) {
                setVarbit("brut_fire", 3)
                setVarbit("brut_craft_ship", 1)
                give("brut_barbarian_bones")
                give("logs")
                give("bronze_axe")
                give("tinderbox")
                setLevel("firemaking", 11)
                setLevel("crafting", 10)
                locOp("brut_burned_ground", "Construct", near = PYRE_SITE, radius = 4)
                expectCarrying("brut_barbarian_bones")
                expectVarbit("brut_craft_ship", 1)
                setLevel("crafting", 11)
                locOp("brut_burned_ground", "Construct", near = PYRE_SITE, radius = 4)
                expectNotCarrying("brut_barbarian_bones")
                expectVarbit("brut_craft_ship", 2)
            }
        )

    /** Before the pyre lesson the whirlpool sweeps the player down the falls instead. */
    @Test
    fun GameTestState.`whirlpool before the pyre lesson`() =
        runPlaythrough(
            playthrough(BARBARIAN_TRAINING, *SCRIPTS) {
                locOp("brut_whirlpool", "Dive in", near = WHIRLPOOL)
                expectNear(RIVER_BANK, radius = 2)
                expectVarbit("brut_tried_pool", 0)
            }
        )

    /** The pyre's bonus: with the Firemaking lessons reported, a bone buried uses one stored bonus. */
    @Test
    fun GameTestState.`pyre bonus on buried bones`() =
        runPlaythrough(
            playthrough(BARBARIAN_TRAINING, *SCRIPTS) {
                setVarbit("brut_craft_ship", 3)
                setVarbit("brut_prayer_total", 2)
                give("bones")
                heldOp("bones", "Bury")
                expectNotCarrying("bones")
                expectVarbit("brut_prayer_total", 1)
            }
        )

    /** A cavern skeleton can be rummaged (the outcome is random; the run must settle). */
    @Test
    fun GameTestState.`rummage a cavern skeleton`() =
        runPlaythrough(
            playthrough(BARBARIAN_TRAINING, *SCRIPTS) {
                setLevel("hitpoints", 99)
                locOp("brut_skel_floor1", "Rummage", near = SKELETON, radius = 3)
                expectState(0)
            }
        )

    private companion object {
        /** Up to 10 four-tick lighting attempts. */
        const val LIGHT_WAIT = 40

        /** Wiki "Skeleton (Ancient Cavern)": 1757,5353. */
        val SKELETON = CoordGrid(1757, 5353, 0)

        val SCRIPTS =
            arrayOf(
                BarbarianTraining::class,
                BarbarianPyres::class,
                BarbarianWhirlpool::class,
                BarbarianCavern::class,
                Firemaking::class,
                BoneBurying::class,
            )

        const val OTTO = "brut_otto"
        const val ROD = "What can I learn about the use of a fishing rod?"
        const val HARPOONS = "Please teach me of your cunning with harpoons."
        const val FIREMAKING = "I'm ready for your firemaking wisdom. Please instruct me."
        const val PYRE = "I have completed firemaking with a bow. What follows this?"
        const val AGRICULTURE = "How can I use my strength in the ways of agriculture?"
        const val SMASHING = "Are there any other fist related farming activities I can learn?"
        const val SPEARS = "Tell me more about the use of spears."
        const val HASTAE = "What of the one-handed spears of which you spoke?"
        const val HERBLORE = "What was that secret knowledge of herblore we talked of?"
        const val TRAINING = "Let's talk about my training."
        const val NO_MORE = "I have no more questions at this time."
        const val GOODBYE = "I'd better get going."

        /** Otto's world spawn (npcs_members_infobox.toml). */
        val OTTO_AT = coords("0_39_54_6_33")
        /** Wiki "Whirlpool (Baxtorian Falls)" map: 2512,3509. */
        val WHIRLPOOL = CoordGrid(2512, 3509, 0)
        /** Wiki "Funeral pyre (Barbarian)" pyre sites: 2503,3498-3499 (by Otto's Grotto). */
        val PYRE_SITE = CoordGrid(2503, 3498, 0)
        val CAVERN_ENTRY = CoordGrid(1768, 5366, 1)
        val RIVER_BANK = CoordGrid(2531, 3446, 0)
    }
}
