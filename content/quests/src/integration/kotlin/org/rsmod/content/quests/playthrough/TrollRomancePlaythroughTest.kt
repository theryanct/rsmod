package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.trollromance.TrollRomance
import org.rsmod.content.quests.trollromance.TrollRomance.Companion.TROLL_ROMANCE
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.map.CoordGrid

/**
 * Troll Romance, one step per OSRS Wiki Quick guide step, from state 0 to complete through the real
 * ops: Ug and Aga in the Troll Stronghold, Tenzing, Dunstan's sled, the wax, the ice trolls' cave
 * and crevasse, the sled ride down to the Trollweiss, Ug, Arrg in the troll arena and Ug again.
 * Every Quest Helper value the quest writes is asserted in order (5, 10, 15, 20, 22, 25, 30, 35,
 * 40, 45), with a relog after each stage.
 *
 * Npcs are their world spawns (Ug, Aga, Tenzing, Dunstan) and the quest's npcs.toml (Arrg). Loc
 * coords are the real map's (the cave entrance, the crevasse, the slope barriers, the flowers).
 * Arrg is the personal `trollromance_arrg_attackable` the quest spawns in the arena: it is killed
 * with `killSpawned` (combat isn't under test).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TrollRomancePlaythroughTest {
    @Test
    fun GameTestState.`troll romance playthrough`() =
        runPlaythrough(
            playthrough(TROLL_ROMANCE, TrollRomance::class) {
                completeOtherQuest(TROLL_STRONGHOLD)
                setLevel("agility", 28)
                // Arrg attacks at once in the arena: enough hitpoints to outlast the one-hit kill.
                setLevel("hitpoints", 99)

                // Hitch 1: Ug, south-west corner of the stronghold's middle level.
                talk("trollromance_ug", at = UG, options = listOf(UG_START, "Yes."))
                expectState(TrollRomance.STARTED)
                relog()
                expectState(TrollRomance.STARTED)
                // Hitch 2: Aga in the room to the north. Her inner menu's "Errr... I've got to
                // go." is `below` (the menu re-shows); the Ug answer ends the chat.
                talk(
                    "trollromance_aga",
                    at = AGA,
                    options = listOf("So... how's your... um... love life?", "So... what do you think about Ug?"),
                )
                expectState(TrollRomance.TALKED_AGA)
                relog()
                // Hitch 3: Ug again (QH has no value for this visit).
                talk("trollromance_ug")
                expectHeard("Trollweiss")
                expectState(TrollRomance.TALKED_AGA)

                // Survival Techniques 1: Tenzing, west of the Warriors' Guild.
                talk(
                    "death_sherpa",
                    at = TENZING,
                    options = listOf("What would I need to make such a sled?"),
                )
                expectState(TrollRomance.TENZING)
                relog()
                // 2: Dunstan in north-eastern Burthorpe ("I need a sled!!" -> "Yes.").
                talk("death_smithy", at = DUNSTAN, options = listOf("Yes."))
                expectState(TrollRomance.MATERIALS)
                relog()
                // 3: back with the logs, the iron bar and the rope: the sled.
                give("maple_logs")
                give("iron_bar")
                give("rope")
                talk("death_smithy", options = listOf("See you!"))
                expectState(TrollRomance.SLED)
                expectCarrying("trollromance_toboggon")
                expectNotCarrying("maple_logs")
                expectNotCarrying("iron_bar")
                expectNotCarrying("rope")
                relog()
                // 4-5: swamp tar on the bucket of wax (cake tin held), the wax on the sled.
                give("swamp_tar")
                give("bucket_wax")
                give("cake_tin")
                useOnHeld("swamp_tar", "bucket_wax", expectDialogue = true)
                expectCarrying("trollromance_wax")
                expectNotCarrying("cake_tin")
                useOnHeld("trollromance_wax", "trollromance_toboggon", expectDialogue = true)
                expectState(TrollRomance.WAXED)
                expectCarrying("trollromance_toboggon_waxed")
                expectNotCarrying("trollromance_toboggon")
                relog()

                // Sledding 1-3: the cave north-west of Trollheim, through to the crevasse.
                locOp("trollromance_caveentrance", "Enter", near = CAVE_ENTRANCE, radius = 2)
                expectNear(CAVE_SOUTH, radius = 1)
                locOp("trollromance_snow_cavewall_crevis", "Enter", near = CREVASSE, radius = 3)
                expectNear(MOUNTAIN_TOP, radius = 1)
                // 4: wield the sled ("Ride") and slide down the slope to the south.
                heldOp("trollromance_toboggon_waxed", "Ride")
                server("the sled is worn (Ride = wield, Wiki)") { p ->
                    assertTrue(p.worn.any { it?.id == SLED_ID }, "worn=${p.worn.mapNotNull { it?.id }} inv=${p.inv.mapNotNull { it?.id }}")
                }
                locOp("trollromance_piste_walk_barrier_down", "Slide", near = UPPER_SLOPE, radius = 3, expectDialogue = true)
                expectNear(FLOWER_LANDING, radius = 1)
                // 5: west to the rare flowers.
                locOp("trollromance_rareflowers", "Pick", near = FLOWERS, radius = 4)
                expectState(TrollRomance.FLOWER)
                expectCarrying("trollromance_rare_flower")
                relog()

                // The Things We Do For Love 1: the Trollweiss to Ug.
                talk("trollromance_ug", at = UG)
                expectState(TrollRomance.FLOWER_GIVEN)
                expectNotCarrying("trollromance_rare_flower")
                relog()
                // 2-3: challenge Arrg (by Aga); he takes it to the arena and attacks.
                talk("trollromance_arrg", at = ARRG, options = listOf("I am here to kill you!"))
                // (auto-retaliate may step towards Arrg, 4 tiles north)
                expectNear(ARENA_PLAYER, radius = 5)
                expectNpc("trollromance_arrg_attackable", near = ARENA_ARRG)
                killSpawned("trollromance_arrg_attackable", near = ARENA_ARRG)
                expectState(TrollRomance.ARRG_DEAD)
                relog()
                // 4: back to Ug: the reward.
                talk("trollromance_ug", at = UG)
                expectComplete()
                expectState(TrollRomance.COMPLETE)
                expectCarrying("uncut_diamond")
                expectCarrying("uncut_ruby", 2)
                expectCarrying("uncut_emerald", 4)
                relog()
                expectComplete()
            }
        )

    /**
     * Requirements: Ug won't start it before Troll Stronghold (he will with it), and the slope
     * turns you back below 28 Agility (allowed at 28).
     */
    @Test
    fun GameTestState.`troll romance requirements`() =
        runPlaythrough(
            playthrough(TROLL_ROMANCE, TrollRomance::class) {
                talk("trollromance_ug", at = UG)
                expectState(0)
                completeOtherQuest(TROLL_STRONGHOLD)
                talk("trollromance_ug", options = listOf(UG_START, "Yes."))
                expectState(TrollRomance.STARTED)
                // The slope: a waxed sled wielded (the sled isn't part of this check).
                give("trollromance_toboggon_waxed")
                heldOp("trollromance_toboggon_waxed", "Ride")
                server("the sled is worn (Ride = wield, Wiki)") { p ->
                    assertTrue(p.worn.any { it?.id == SLED_ID }, "worn=${p.worn.mapNotNull { it?.id }} inv=${p.inv.mapNotNull { it?.id }}")
                }
                setLevel("agility", 27)
                locOp("trollromance_piste_walk_barrier_down", "Slide", near = UPPER_SLOPE, radius = 3)
                expectNear(UPPER_SLOPE, radius = 3)
                setLevel("agility", 28)
                locOp("trollromance_piste_walk_barrier_down", "Slide", near = UPPER_SLOPE, radius = 3, expectDialogue = true)
                expectNear(FLOWER_LANDING, radius = 1)
            }
        )

    private companion object {
        /** trollromance_toboggon_waxed (obj.sym). */
        const val SLED_ID = 4084
        const val UG_START = "Awww, you poor troll. What seems to be the problem?"

        val UG = coords("1_44_157_11_17")
        val AGA = coords("1_44_157_12_52")
        /** The quest's npcs.toml spawn, by Aga. */
        val ARRG = coords("1_44_157_12_47")
        val TENZING = coords("0_44_55_5_36")
        val DUNSTAN = coords("0_45_55_39_54")

        /** Real map locs (maplocs): the cave entrance, the crevasse, the barriers, a flower. */
        val CAVE_ENTRANCE = CoordGrid(2820, 3743, 0)
        val CREVASSE = CoordGrid(2772, 10233, 0)
        val UPPER_SLOPE = CoordGrid(2772, 3835, 0)
        val FLOWERS = CoordGrid(2777, 3784, 0)

        /** TrollRomance's landing tiles. */
        val CAVE_SOUTH = CoordGrid(2803, 10188, 0)
        val MOUNTAIN_TOP = CoordGrid(2779, 3866, 0)
        val FLOWER_LANDING = CoordGrid(2783, 3785, 0)
        val ARENA_PLAYER = CoordGrid(2915, 3610, 0)
        val ARENA_ARRG = CoordGrid(2915, 3614, 0)
    }
}
