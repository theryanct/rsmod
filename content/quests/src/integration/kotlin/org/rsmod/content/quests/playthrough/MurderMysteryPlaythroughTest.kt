package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.murdermystery.MurderMystery
import org.rsmod.content.quests.murdermystery.MurderMystery.Companion.MURDER_MYSTERY
import org.rsmod.map.CoordGrid

/**
 * Murder Mystery, one step per Quick guide step. The guard rolls the culprit (server varp
 * `murder_progress`, no varbit to pin it), so the steps work for any of the six: the window gives
 * the culprit's thread by itself, every poisoned spot is investigated (only the culprit's sets the
 * lie flag) and every Sinclair's print is compared with the dagger's. A match uses up the unknown
 * print, so one is given before each later compare.
 *
 * Not covered: questioning the Sinclairs and the servants (no step depends on it), the gossip, the
 * dog gate, taking the dagger and the pungent pot from the ground (the dagger is given), the
 * wrong-accusation branches and the guard's partial-evidence chat.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MurderMysteryPlaythroughTest {
    @Test
    fun GameTestState.`murder mystery playthrough`() =
        runPlaythrough(
            playthrough(MURDER_MYSTERY, MurderMystery::class) {
                val guard = coords("0_42_55_54_42") // 2742,3562
                val flourBarrel = CoordGrid(2733, 3582, 0)
                // Quick guide 1: the guard at the Sinclair Mansion.
                talk("murderguard", at = guard, options = listOf("Yes."))
                expectState(MurderMystery.STARTED)
                // 2: the criminal's dagger (given) and the thread on the smashed window.
                give("murderweapon")
                locOp(
                    "kr_mansion_window_multi_01",
                    "Investigate",
                    near = CoordGrid(2748, 3577, 0),
                    radius = 1,
                )
                // 3: the six silver items from the Sinclairs' barrels.
                val barrels =
                    listOf(
                        Triple("murderbarrela", CoordGrid(2733, 3575, 0), "murdernecklace"),
                        Triple("murderbarrelb", CoordGrid(2735, 3579, 0), "murdercup"),
                        Triple("murderbarrelc", CoordGrid(2733, 3580, 1), "murderbottle"),
                        Triple("murderbarreld", CoordGrid(2733, 3577, 1), "murderbook"),
                        Triple("murderbarrele", CoordGrid(2747, 3581, 1), "murderneedle"),
                        Triple("murderbarrelf", CoordGrid(2747, 3577, 1), "murderpot"),
                    )
                for ((barrel, at, silver) in barrels) {
                    locOp(barrel, "Search", near = at, radius = 0, expectDialogue = true)
                    expectCarrying(silver)
                }
                // 4: the poison salesman in Seers' Village: all six bought poison.
                talk(
                    "poison_salesman",
                    at = coords("0_42_54_6_38"), // 2694,3494
                    options = listOf("Who did you sell Poison to at the house?"),
                )
                // 5: where each says they used it; the culprit's spot is untouched.
                val poisoned =
                    listOf(
                        "murdercompost" to CoordGrid(2730, 3572, 0),
                        "murderhive" to CoordGrid(2730, 3559, 0),
                        "murderdrain" to CoordGrid(2736, 3573, 0),
                        "murderweb" to CoordGrid(2740, 3574, 1),
                        "murderfountain" to CoordGrid(2747, 3563, 0),
                        "murdersign" to CoordGrid(2746, 3573, 0),
                    )
                for ((spot, at) in poisoned) {
                    locOp(spot, "Investigate", near = at, radius = 0, expectDialogue = true)
                }
                // 6: flypaper from the sacks, one per print (the dagger and six silver items).
                repeat(7) {
                    locOp(
                        "murdersacks",
                        "Investigate",
                        near = CoordGrid(2731, 3582, 0),
                        options = listOf("Yes, it might be useful."),
                        radius = 1,
                        expectDialogue = true,
                    )
                }
                expectCarrying("murderpaper", 7)
                // 7: flour from the barrel on each item, then flypaper on the dusted item.
                give("pot_empty")
                val items =
                    listOf("murderweapon" to "murderweapondust") +
                        barrels.map { (_, _, silver) -> silver to "${silver}dust" }
                for ((item, dusted) in items) {
                    useOnLoc("pot_empty", "flourbarrel", near = flourBarrel, radius = 0)
                    expectCarrying("pot_flour")
                    useOnHeld("pot_flour", item)
                    expectCarrying(dusted)
                    useOnHeld("murderpaper", dusted)
                }
                expectCarrying("murderfingerprint1")
                // 8: each Sinclair's print against the unknown one; the killer's matches.
                for ((index, letter) in listOf("a", "b", "c", "d", "e", "f").withIndex()) {
                    if (index > 0) give("murderfingerprint1")
                    expectCarrying("murderfingerprint$letter")
                    useOnHeld(
                        "murderfingerprint$letter",
                        "murderfingerprint1",
                        expectDialogue = true,
                    )
                }
                expectCarrying("murderfingerprint")
                // 9: the thread, the lie and the print to the guard.
                talk("murderguard", at = guard, options = listOf("I know who did it!"))
                expectComplete()
                expectNotCarrying("murderfingerprint")
                expectCarrying("coins", 2000)
            }
        )
}
