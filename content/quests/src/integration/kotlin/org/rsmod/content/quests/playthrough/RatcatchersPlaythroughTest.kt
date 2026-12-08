package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.pets.Pets
import org.rsmod.content.quests.gertrudescat.GertrudesCat
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.ratcatchers.Ratcatchers
import org.rsmod.content.quests.ratcatchers.Ratcatchers.Companion.RATCATCHERS
import org.rsmod.content.quests.ratcatchers.RatcatchersMansion
import org.rsmod.map.CoordGrid

/**
 * Ratcatchers, part 1 (stages 0-20): Gertrude, Grimesquit and Phingspet, the cat's 8 sewer rats
 * (7 set up server-side, the 8th caught with Chase Vermin) and the rat pole.
 */
class RatcatchersPlaythroughTest {
    @Test
    fun GameTestState.`part 1 gertrude, the sisters and the cat's rats`() {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, GertrudesCat::class, Pets::class) {
                completeOtherQuest(GERTRUDES_CAT)
                give(CAT)
                talk("gertrude_post", at = GERTRUDE, options = listOf("Yes.", "I'll be off. See you another time."))
                expectState(Ratcatchers.TOLD)

                standAt(SISTERS.translate(0, -2), teleport = true)
                heldOp(CAT, "Drop", expectDialogue = false)
                idle(2)
                talk("vc_grimesquit", at = SISTERS)
                expectState(Ratcatchers.TASK_SET)

                setVarbit("ratcatch_ometer", Ratcatchers.RATS_NEEDED - 1)
                server("a sewer rat beside the cat") { _ ->
                    val scope = world!!
                    val rat = scope.npcTypes.values.first { it.internalName == "rat" }
                    scope.allocZoneCollision(RAT)
                    scope.spawnNpc(RAT, rat)
                }
                pinRandom(0) // the cat's catch roll: 0 catches it
                npcOp("growncat", "Chase", at = SISTERS.translate(0, -2)) // opens "Upon catching the 8th rat"
                idle(6)
                expectState(Ratcatchers.RATS_CAUGHT)

                talk("vc_grimesquit", at = SISTERS)
                expectState(Ratcatchers.SENT_TO_JIMMY)
                expectCarrying("vc_rat_pole")
            }
        ) {
            world = this
        }
    }

    @Test
    fun GameTestState.`part 2 jimmy, the mansion and the six rats`() {
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, RatcatchersMansion::class, GertrudesCat::class, Pets::class) {
                completeOtherQuest(GERTRUDES_CAT)
                setVarbit("ratcatch_var", Ratcatchers.SENT_TO_JIMMY)
                give(CAT)
                standAt(JIMMY.translate(0, -1), teleport = true)
                heldOp(CAT, "Drop", expectDialogue = false)
                idle(2)
                talk("vc_jimmy_dazzler", at = JIMMY)
                expectState(RatcatchersMansion.DIRECTED)
                expectCarrying("ratcatchers_party_directions")

                heldOp("ratcatchers_party_directions", "Read", options = listOf("Follow the directions to the house."))
                idle(2)
                expectNear(RatcatchersMansion.ENTRY, radius = 0)

                standAt(TRELLIS_OUTSIDE, teleport = true)
                locOp("vc_trellis_base", "Climb-up", near = TRELLIS, radius = 1)
                idle(2)
                expectState(RatcatchersMansion.CATCHING)
                expectNear(TRELLIS_TOP, radius = 0)

                // Five rats already caught; the sixth (in the kitchen below the ladder) ends the task.
                for (i in 1..5) setVarbit("vc_raton_off$i", 1)
                standAt(LAST_RAT.translate(0, -2), teleport = true)
                idle(3)
                pinRandom(0) // the catch roll: 0 is under the cat's 75%
                npcOp("growncat", "Chase", at = LAST_RAT.translate(0, -2)) // opens "After catching the final rat"
                idle(6)
                expectState(Ratcatchers.MANOR_CLEARED)

                standAt(JIMMY.translate(0, -1), teleport = true)
                idle(3)
                talk("vc_jimmy_dazzler", at = JIMMY)
                expectState(Ratcatchers.SENT_TO_JACK)
                expectCarrying("ratpits_manual")
            }
        )
    }

    @Test
    fun GameTestState.`a guard who sees you sends you back, the rats stay caught`() {
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, RatcatchersMansion::class, GertrudesCat::class, Pets::class) {
                completeOtherQuest(GERTRUDES_CAT)
                setVarbit("ratcatch_var", RatcatchersMansion.DIRECTED)
                setVarbit("vc_raton_off1", 1)
                give(CAT)
                give("ratcatchers_party_directions")
                standAt(JIMMY.translate(0, -1), teleport = true)
                heldOp(CAT, "Drop", expectDialogue = false)
                idle(2)
                heldOp("ratcatchers_party_directions", "Read", options = listOf("Follow the directions to the house."))
                idle(2)
                // On the south-west guard's own tile (his first stop): seen without a line-of-sight
                // check (test zones have no collision).
                standAt(SOUTH_WEST_GUARD, teleport = true)
                idle(3)
                expectNear(RatcatchersMansion.ENTRY, radius = 0)
                expectVarbit("vc_raton_off1", 1)
            }
        )
    }

    private companion object {
        const val CAT = "growncatobject"
        /** gertrude spawn, quests npcs.toml 0_49_53_15_17. */
        val GERTRUDE = CoordGrid(3151, 3409, 0)
        /** vc_grimesquit spawn, world-spawns 0_50_154_43_10. */
        val SISTERS = CoordGrid(3243, 9866, 0)
        val RAT = CoordGrid(3241, 9863, 0)
        /** vc_jimmy_dazzler spawn, world-spawns (Wiki 2562,3320). */
        val JIMMY = CoordGrid(2562, 3320, 0)
        /** vc_trellis_base (cache map 2844,5105); outside is north of it, the top is upstairs. */
        val TRELLIS = CoordGrid(2844, 5105, 0)
        val TRELLIS_OUTSIDE = CoordGrid(2844, 5106, 0)
        val TRELLIS_TOP = CoordGrid(2844, 5104, 1)
        /** RatcatchersMansion.RAT_SPOTS[5]. */
        val LAST_RAT = CoordGrid(2861, 5096, 0)
        /** ratcatcher_guard_left_front's spawn stop (Wiki pin 2840,5067). */
        val SOUTH_WEST_GUARD = CoordGrid(2840, 5067, 0)
    }
}
