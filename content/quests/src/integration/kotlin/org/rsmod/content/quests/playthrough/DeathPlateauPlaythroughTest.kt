package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.deathplateau.DeathPlateau
import org.rsmod.content.quests.deathplateau.DeathPlateau.Companion.DEATH_PLATEAU
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Death Plateau, one step per Quick guide step.
 *
 * One chain 0 -> 80 (tools/ci/full_runner.py): Harold's gamble is played through the real count
 * input ("#200", his whole purse) with the test random seeded so his coin flip goes to the player
 * (DeathPlateau.gambleWith: `random.of(1, 2) == 1`). Not covered: the Blurberry special, the
 * stone balls' pick-up around the castle (given), Tenzing's door and chicken pen, walking up the
 * trail, and losing the certificate or the map.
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
                relog()
                // 2: Eohric, the castle's head servant.
                talk(
                    "death_headservant",
                    at = coords("1_45_55_20_45"), // 2900,3565,1 (moved off the loc: fix/spawns-unreachable)
                    options = listOf("I'm looking for the guard that was on last night."),
                )
                expectState(DeathPlateau.EOHRIC)
                relog()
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
                relog()
                // 4: Eohric again: Harold's weakness.
                talk("death_headservant", at = coords("1_45_55_20_45"))
                expectState(DeathPlateau.WEAKNESS)
                relog()
                // 5-6: an Asgarnian ale gets him talking.
                give("asgarnian_ale")
                talk(
                    "death_guard_equiproom",
                    at = harold,
                    options = listOf("Where were you when you last had the combination?"),
                )
                expectNotCarrying("asgarnian_ale")
                expectState(DeathPlateau.ALE)
                relog()
                // 7-8: another ale, then the gamble: bet his whole purse (200) and win (seeded);
                // he runs out of money and writes an IOU for the rest (50 -> 55).
                give("asgarnian_ale")
                give("coins", HAROLD_PURSE)
                // Every roll reads 1 (`random.of(1, 2) == 1`: the player wins), so a gamble done
                // again after a closed chat wins too instead of drawing the next seeded number.
                fillRandom(1)
                talk(
                    "death_guard_equiproom",
                    at = harold,
                    options = listOf("Would you like to gamble?", "#$HAROLD_PURSE"),
                )
                expectState(DeathPlateau.IOU)
                expectCarrying("death_iou")
                clearPins()
                relog()
                heldOp("death_iou", "Read", expectDialogue = true)
                expectState(DeathPlateau.COMBINATION)
                relog()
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
                relog()
                locOp("death_castledoor", "Open", near = CoordGrid(2894, 3566, 0), radius = 0)
                expectState(DeathPlateau.EQUIPMENT)
                // The archer who was locked in upstairs (Wiki transcript) thanks you.
                talk("death_archer_trapped", at = coords("1_45_55_12_38"))
                expectHeard("Thank goodness you opened that door!")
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
        ) {
            // Every roll reads 1: Harold's coin flip (`random.of(1, 2) == 1`) goes to the player.
            random.fill(1, SEEDED_ROLLS)
        }

    /** Wiki: Tenzing has another pair of climbing boots for who lost them. */
    @Test
    fun GameTestState.`death plateau lost climbing boots`() =
        runPlaythrough(
            playthrough(DEATH_PLATEAU, DeathPlateau::class) {
                atTheBoots(BOOTS_GIVEN)
                talk("death_sherpa", at = TENZING)
                expectHeard("These are expensive, do not lose another pair!")
                expectCarrying("death_climbingboots")
                // With them in the backpack he gives no more.
                talk("death_sherpa", at = TENZING)
                expectHeard("No, not yet.")
                expectCarrying("death_climbingboots", 1)
            }
        )

    /** Lost after Dunstan spiked them: new boots, and Dunstan spikes those without a certificate. */
    @Test
    fun GameTestState.`death plateau lost spiked boots`() =
        runPlaythrough(
            playthrough(DEATH_PLATEAU, DeathPlateau::class) {
                atTheBoots(BOOTS_GIVEN or BOOTS_SPIKED)
                talk("death_sherpa", at = TENZING)
                expectCarrying("death_climbingboots")
                talk("death_smithy", at = DUNSTAN)
                expectHeard("I don't have the iron bar.")
                give("iron_bar")
                talk("death_smithy", at = DUNSTAN)
                expectCarrying("death_spikedboots")
                expectNotCarrying("death_climbingboots")
                expectNotCarrying("iron_bar")
                give("bread", 10)
                give("trout", 10)
                talk("death_sherpa", at = TENZING)
                expectCarrying("death_secretwaymap")
            }
        )

    /** Wiki: with spiked boots in the bank Dunstan makes no other pair, and hints that you own one. */
    @Test
    fun GameTestState.`death plateau no second spiked boots while a pair is banked`() =
        runPlaythrough(
            playthrough(DEATH_PLATEAU, DeathPlateau::class) {
                atTheBoots(BOOTS_GIVEN or BOOTS_SPIKED)
                server("the spiked boots in the bank") { player ->
                    val bank = player.invMap.getOrPut(cacheTypes.invs[invs.bank])
                    bank[0] = InvObj(cacheTypes.objs.getValue(PlaythroughNames.obj("death_spikedboots")), 1)
                }
                talk("death_sherpa", at = TENZING)
                expectHeard("I don't have the: Spiked boots. Ten loaves of bread. Ten cooked trout.")
                expectNotCarrying("death_climbingboots")
                give("death_climbingboots")
                give("iron_bar")
                talk("death_smithy", at = DUNSTAN)
                expectHeard("I see you've got the spiked boots. Are you going to take them to the Sherpa?")
                expectNotCarrying("death_spikedboots")
                expectCarrying("iron_bar")
            }
        )

    /** Denulth wants the combination at the end; Harold writes it out again (Wiki). */
    @Test
    fun GameTestState.`death plateau lost combination at the end`() =
        runPlaythrough(
            playthrough(DEATH_PLATEAU, DeathPlateau::class) {
                atTheBoots(BOOTS_GIVEN or BOOTS_SPIKED or MAP_GIVEN)
                give("death_secretwaymap")
                talk("death_ig_commander", at = DENULTH)
                expectHeard("I have opened the door but I don't have the combination on me.")
                expectState(DeathPlateau.EQUIPMENT)
                talk("death_guard_equiproom", at = HAROLD)
                expectHeard("I've lost the IOU you gave me.")
                expectCarrying("death_combination")
                talk("death_ig_commander", at = DENULTH)
                expectComplete()
                expectNotCarrying("death_combination")
            }
        )

    /** Not read yet: Harold writes the IOU again, and it can be read as the first one. */
    @Test
    fun GameTestState.`death plateau lost IOU before reading it`() =
        runPlaythrough(
            playthrough(DEATH_PLATEAU, DeathPlateau::class) {
                forceState(DeathPlateau.IOU)
                talk("death_guard_equiproom", at = HAROLD)
                expectCarrying("death_iou")
                expectNotHeard("map of the secret way")
                heldOp("death_iou", "Read", expectDialogue = true)
                expectState(DeathPlateau.COMBINATION)
            }
        )

    /** The equipment room open, the IOU read and Saba talked to, plus [flags]. */
    private fun PlaythroughBuilder.atTheBoots(flags: Int) {
        forceState(DeathPlateau.EQUIPMENT)
        setVarp("dp_progress", IOU_READ or SABA_TALKED or flags)
    }

    private companion object {
        val DENULTH = CoordGrid(2896, 3528, 0)
        val HAROLD = CoordGrid(2905, 3539, 1)
        val TENZING = CoordGrid(2821, 3556, 0)
        val DUNSTAN = CoordGrid(2919, 3574, 0)

        // DeathPlateau's dp_progress bits.
        const val IOU_READ = 1 shl 5
        const val BOOTS_GIVEN = 1 shl 7
        const val SABA_TALKED = 1 shl 16
        const val BOOTS_SPIKED = 1 shl 17
        const val MAP_GIVEN = 1 shl 18

        /** The test random's sequence capacity (GameTestScope.VariableGameRandom). */
        const val SEEDED_ROLLS = 128

        /** DeathPlateau.HAROLD_PURSE: a bet this size empties it in one win (the IOU). */
        const val HAROLD_PURSE = 200
    }
}
