package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.pets.Pets
import org.rsmod.content.quests.gertrudescat.GertrudesCat
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.ratcatchers.Ratcatchers
import org.rsmod.content.quests.ratcatchers.Ratcatchers.Companion.RATCATCHERS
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

    private companion object {
        const val CAT = "growncatobject"
        /** gertrude spawn, quests npcs.toml 0_49_53_15_17. */
        val GERTRUDE = CoordGrid(3151, 3409, 0)
        /** vc_grimesquit spawn, world-spawns 0_50_154_43_10. */
        val SISTERS = CoordGrid(3243, 9866, 0)
        val RAT = CoordGrid(3241, 9863, 0)
    }
}
