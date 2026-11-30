package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.deathplateau.DeathPlateau
import org.rsmod.content.quests.deathplateau.DeathPlateau.Companion.DEATH_PLATEAU
import org.rsmod.map.CoordGrid

/**
 * Death Plateau, one step per Quick guide step.
 *
 * Not covered: gambling with Harold. "Would you like to gamble?" opens a count input, which the
 * runner can't drive yet, so his IOU is given. Also not covered: the Blurberry special, the stone
 * balls' pick-up around the castle (given), Tenzing's door and chicken pen, walking up the trail,
 * and the lost-item branches (certificate, map).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DeathPlateauPlaythroughTest {
    @Test
    fun GameTestState.`death plateau playthrough`() =
        runPlaythrough(
            playthrough(DEATH_PLATEAU, DeathPlateau::class) {
                val denulth = coords("0_45_55_16_8") // 2896,3528
                val harold = coords("1_45_55_25_19") // 2905,3539,1
                val tenzing = coords("0_44_55_5_36") // 2821,3556
                val dunstan = coords("0_45_55_39_54") // 2919,3574
                // Quick guide 1: Denulth in Burthorpe.
                talk(
                    "death_ig_commander",
                    at = denulth,
                    options = listOf("Do you have any quests for me?", "Yes."),
                )
                expectState(DeathPlateau.STARTED)
                // 2: Eohric, the castle's head servant.
                talk(
                    "death_headservant",
                    at = coords("1_45_55_20_45"), // 2900,3565,1 (moved off the loc: fix/spawns-unreachable)
                    options = listOf("I'm looking for the guard that was on last night."),
                )
                expectState(DeathPlateau.EOHRIC)
                // 3: Harold, upstairs in the Toad and Chicken.
                locOp(
                    "death_harold_door",
                    "Open",
                    near = CoordGrid(2906, 3543, 1),
                    radius = 0,
                    expectDialogue = true,
                )
                talk(
                    "death_guard_equiproom",
                    at = harold,
                    options = listOf("You're the guard that was on duty last night?"),
                )
                expectState(DeathPlateau.HAROLD)
                // 4: Eohric again: Harold's weakness.
                talk("death_headservant", at = coords("1_45_55_20_45"))
                expectState(DeathPlateau.WEAKNESS)
                // 5-6: an Asgarnian ale gets him talking.
                give("asgarnian_ale")
                talk(
                    "death_guard_equiproom",
                    at = harold,
                    options = listOf("Where were you when you last had the combination?"),
                )
                expectNotCarrying("asgarnian_ale")
                expectState(DeathPlateau.ALE)
                // 7-8: the gamble for his IOU isn't driven (count input): skip the win.
                forceState(DeathPlateau.IOU)
                give("death_iou")
                heldOp("death_iou", "Read", expectDialogue = true)
                expectState(DeathPlateau.COMBINATION)
                // 5: the five stone balls on the castle's mechanism, then the equipment room.
                val balls =
                    listOf(
                        Triple(
                            "death_cannonball_red",
                            "death_stone_mechanism_side",
                            CoordGrid(2894, 3563, 0),
                        ),
                        Triple(
                            "death_cannonball_blue",
                            "death_stone_mechanism_corner",
                            CoordGrid(2894, 3562, 0),
                        ),
                        Triple(
                            "death_cannonball_yellow",
                            "death_stone_mechanism_corner",
                            CoordGrid(2895, 3562, 0),
                        ),
                        Triple(
                            "death_cannonball_purple",
                            "death_stone_mechanism_side",
                            CoordGrid(2895, 3563, 0),
                        ),
                        Triple(
                            "death_cannonball_green",
                            "death_stone_mechanism_corner",
                            CoordGrid(2895, 3564, 0),
                        ),
                    )
                for ((ball, stone, spot) in balls) {
                    give(ball)
                    useOnLoc(ball, stone, near = spot, radius = 0)
                    expectNotCarrying(ball)
                }
                // Quest Helper 60 -> 70: the last ball completes the combination (Wiki: "The
                // equipment room door has unlocked."); the door then opens.
                expectState(DeathPlateau.EQUIPMENT)
                locOp("death_castledoor", "Open", near = CoordGrid(2894, 3566, 0), radius = 0)
                expectState(DeathPlateau.EQUIPMENT)
                // 6: Saba, in his cave: a Sherpa knows the way.
                talk(
                    "death_hermit",
                    at = coords("0_35_74_30_23"),
                    options = listOf("Do you know of another way up Death Plateau?"),
                )
                expectState(DeathPlateau.EQUIPMENT) // OSRS keeps 70 until the end.
                // 7: Tenzing wants bread, trout and his climbing boots spiked.
                talk("death_sherpa", at = tenzing, options = listOf("OK, I'll get those for you."))
                expectCarrying("death_climbingboots")
                // 8: Dunstan wants his son in the Imperial Guard: Denulth's certificate.
                talk("death_smithy", at = dunstan)
                talk("death_ig_commander", at = denulth)
                expectCarrying("death_entrancecert")
                give("iron_bar")
                talk("death_smithy", at = dunstan)
                expectState(DeathPlateau.EQUIPMENT)
                expectCarrying("death_spikedboots")
                expectNotCarrying("death_entrancecert")
                // 9: the spiked boots, ten bread and ten trout to Tenzing: the map.
                give("bread", 10)
                give("trout", 10)
                talk("death_sherpa", at = tenzing)
                expectState(DeathPlateau.EQUIPMENT)
                expectCarrying("death_secretwaymap")
                expectNotCarrying("bread")
                // 10: the map and the combination to Denulth.
                talk("death_ig_commander", at = denulth)
                expectComplete()
                expectCarrying("steel_claws")
            }
        )
}
