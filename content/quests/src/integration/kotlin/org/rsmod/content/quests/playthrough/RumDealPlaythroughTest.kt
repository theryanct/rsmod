package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.rumdeal.BraindeathIsland
import org.rsmod.content.quests.rumdeal.RumDeal
import org.rsmod.content.quests.rumdeal.RumDeal.Companion.RUM_DEAL
import org.rsmod.content.quests.zogre.ZogreFleshEaters.Companion.ZOGRE
import org.rsmod.map.CoordGrid

/**
 * Rum Deal, one step per OSRS Wiki Quick guide step. The start (Pirate Pete) needs Zogre Flesh
 * Eaters and Priest in Peril complete, which the DSL can't set (Priest in Peril is a varp quest),
 * so the main playthrough starts from the seeded "knocked out" state (1) at Captain Braindeath.
 * Loc coords are the rev 243 map placements (tools/agility/maplocs.py).
 *
 * Not driven: the 5-minute blindweed growth (soft timer: `deal_farming` set to grown), fishing
 * (a random slugling / karamthulhu catch: sluglings given), the fever spider body's ground take
 * (no take script loaded: given after the kill) and the fights (kill events).
 */
@Execution(ExecutionMode.SAME_THREAD)
class RumDealPlaythroughTest {
    @Test
    fun GameTestState.`rum deal start`() =
        runPlaythrough(
            playthrough(RUM_DEAL, RumDeal::class, BraindeathIsland::class) {
                strictTeleportArea(2112..2175, 5056..5183, "Braindeath Island: Pirate Pete's quest boat in and out")
                // Requirements: Zogre Flesh Eaters, Priest in Peril, 42 Slayer.
                completeOtherQuest(ZOGRE)
                completeOtherQuest(PRIEST_IN_PERIL)
                setLevel("slayer", 42)
                talk(
                    "deal_pete",
                    at = PETE,
                    options =
                        listOf("Yes!", "Of course, I fear no demon!", "Nonsense! Keep the money!"),
                    // A chat closed after the knock-out: you wake by Captain Braindeath.
                    resumeNpc = "deal_captian_braindeath" to BRAINDEATH,
                )
                expectState(3)
                expectCarrying("deal_blindweed_seed")
            }
        )

    @Test
    fun GameTestState.`rum deal playthrough`() =
        runPlaythrough(
            playthrough(RUM_DEAL, RumDeal::class, BraindeathIsland::class) {
                strictTeleportArea(2112..2175, 5056..5183, "Braindeath Island: Pirate Pete's quest boat in and out")
                setLevel("farming", 40)
                setLevel("fishing", 50)
                setLevel("prayer", 47)
                setLevel("crafting", 42)
                setLevel("slayer", 42)
                // Seeded: Pete has knocked you out and rowed you over (see the class doc).
                forceState(2)
                // Finish talking to Captain Braindeath: the blindweed seed.
                talk("deal_captian_braindeath", at = BRAINDEATH)
                expectState(3)
                expectCarrying("deal_blindweed_seed")
                // Blindweed: rake, plant (rake and dibber from the leprechaun), grow, pick.
                give("rake")
                give("dibber")
                useOnLoc("rake", "deal_blindweed_weeds3", near = PATCH)
                expectVarbit("deal_farming", 3)
                useOnLoc("deal_blindweed_seed", "deal_blindweed_empty", near = PATCH)
                expectVarbit("deal_farming", 4)
                expectNotCarrying("deal_blindweed_seed")
                // The growth timer (see the class doc).
                setVarbit("deal_farming", 5)
                locOp("deal_blindweed_fullygrown", "Pick", near = PATCH)
                expectCarrying("deal_blindweed")
                expectVarbit("deal_farming", 3)
                talk("deal_captian_braindeath")
                expectState(3)
                // The blindweed in the hopper (top floor).
                useOnLoc("deal_blindweed", "deal_hopper", near = HOPPER, expectDialogue = true)
                expectState(7)
                expectNotCarrying("deal_blindweed")
                // Stagnant water: Braindeath hands over a bucket; fill it at the lake.
                talk("deal_captian_braindeath")
                expectState(8)
                expectCarrying("bucket_empty")
                useOnLoc("bucket_empty", "deal_stagnant", near = LAKE, expectDialogue = true)
                expectCarrying("deal_stagnant_bucket")
                useOnLoc("deal_stagnant_bucket", "deal_hopper", near = HOPPER, expectDialogue = true)
                expectState(10)
                expectCarrying("bucket_empty")
                // Sluglings: the fishbowl and net, five catches (given) in the pressure barrel.
                talk("deal_captian_braindeath")
                expectState(11)
                expectCarrying("fishbowl_net")
                give("deal_slugling", 5)
                repeat(5) {
                    useOnLoc("deal_slugling", "deal_pressure", near = HOPPER, expectDialogue = true)
                }
                expectVarbit("deal_barrel", 5)
                expectNotCarrying("deal_slugling")
                locOp("deal_lever_up", "Pull", near = HOPPER, expectDialogue = true)
                expectState(12)
                expectVarbit("deal_multi_hopper", 1)
                // The evil spirit: the wrench, Davey's blessing, the controls, the kill.
                talk("deal_captian_braindeath")
                expectState(13)
                expectCarrying("deal_wrench")
                talk("deal_davey", at = DAVEY)
                expectCarrying("deal_wrench_blessed")
                expectNotCarrying("deal_wrench")
                expectState(13)
                // The holy wrench on the controls: see `rum deal evil spirit`.
            }
        )

    /**
     * The holy wrench on the possessed controls summons the evil spirit, which chases the player.
     * The spawn tile is `nearestWalkable(player + (1, 0), radius = 2)` (RumDeal.smiteControls),
     * which can return the player's own tile (or the blocked pin when nothing is free); the chase
     * then asks for a 0,0 step and StepValidator throws "Invalid step tile offset: 0, 0".
     */
    @Test
    fun GameTestState.`rum deal evil spirit`() =
        runPlaythrough(
            playthrough(RUM_DEAL, RumDeal::class, BraindeathIsland::class) {
                strictTeleportArea(2112..2175, 5056..5183, "Braindeath Island: Pirate Pete's quest boat in and out")
                // Seeded: the lever pulled (controls possessed) and the wrench blessed.
                forceState(13)
                setVarbit("deal_multi_hopper", 1)
                give("deal_wrench_blessed")
                useOnLoc(
                    "deal_wrench_blessed",
                    "deal_brew_control_spin",
                    near = CONTROL,
                    expectDialogue = true,
                )
                expectState(13)
                npcKilled("deal_evil_spirit", at = CONTROL, scripted = true)
                expectState(14)
                expectVarbit("deal_multi_hopper", 0)
            }
        )

    /** From the banished spirit (9) to the end. */
    @Test
    fun GameTestState.`rum deal after the evil spirit`() =
        runPlaythrough(
            playthrough(RUM_DEAL, RumDeal::class, BraindeathIsland::class) {
                strictTeleportArea(2112..2175, 5056..5183, "Braindeath Island: Pirate Pete's quest boat in and out")
                // Seeded: the evil spirit banished; the holy wrench and the water bucket kept.
                forceState(14)
                give("deal_wrench_blessed")
                give("bucket_empty")
                // The spider carcass: a fever spider in the basement, its body in the hopper.
                talk("deal_captian_braindeath", at = BRAINDEATH)
                expectState(15)
                npcKilled("deal_fever_spiders1", at = FEVER_SPIDER)
                give("deal_spider_body")
                useOnLoc("deal_spider_body", "deal_hopper", near = HOPPER, expectDialogue = true)
                expectState(16)
                expectNotCarrying("deal_spider_body")
                // Finishing up: the 'rum' from the output tap, to Captain Donnie, back to Braindeath.
                talk("deal_captian_braindeath")
                expectState(17)
                expectCarrying("bucket_empty")
                locOp("deal_brewvat_tap", "Turn", near = TAP, expectDialogue = true)
                expectCarrying("deal_bucket_swill")
                talk("deal_captian_donnie", at = DONNIE)
                expectState(18)
                expectNotCarrying("deal_bucket_swill")
                talk("deal_captian_braindeath")
                expectComplete()
                expectCarrying("deal_wrench_blessed")
            }
        )

    private companion object {
        val PETE = coords("0_57_55_32_15")
        val BRAINDEATH = coords("1_33_79_32_53")
        val DAVEY = coords("1_33_79_20_44")
        val DONNIE = coords("0_33_79_36_23")
        val FEVER_SPIDER = coords("0_33_79_28_37")
        /** `deal_blindweed` (the patch multiloc). */
        val PATCH = CoordGrid(2162, 5069, 0)
        /** The hopper (2142,5102), pressure barrel (2141,5102) and lever (2141,5103), top floor. */
        val HOPPER = CoordGrid(2142, 5102, 2)
        /** `deal_multicontrol`, the brewing control. */
        val CONTROL = CoordGrid(2143, 5100, 1)
        val TAP = CoordGrid(2142, 5093, 1)
        val LAKE = CoordGrid(2134, 5162, 0)
    }
}
