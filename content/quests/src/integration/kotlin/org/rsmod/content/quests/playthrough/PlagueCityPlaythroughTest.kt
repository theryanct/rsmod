package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.biohazard.Biohazard
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.plaguecity.PlagueCity
import org.rsmod.content.quests.plaguecity.PlagueCity.Companion.PLAGUE_CITY
import org.rsmod.map.CoordGrid

/**
 * Plague City, one step per Quick guide step (the spade's Dig is SpadeDig's script, loaded here).
 *
 * Not covered: gathering (dwellberries, buckets of water, the hangover cure's ingredients, Elena's
 * picture from Edmond's house are given), Alrena's spare gas masks, the mourners' and citizens'
 * chatter, Bravek's door and the Clerk's other branches, the manhole back out and the plague house
 * stairs (the runner teleports next to each target), and reading the teleport scroll.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PlagueCityPlaythroughTest {
    /** Ryan (live): complete (29) but plaguecity_elena_at_home 0, so Elena hid and Biohazard
     * couldn't start. A relog fixes the bit up. */
    @Test
    fun GameTestState.`completed plague city shows elena at home after a relog`() =
        runPlaythrough(
            playthrough(PLAGUE_CITY, PlagueCity::class) {
                forceState(PlagueCity.COMPLETE)
                setVarbit("plaguecity_elena_at_home", 0)
                relogHere(restart = false)
                expectVarbit("plaguecity_elena_at_home", 1)
            }
        )

    @Test
    fun GameTestState.`plague city playthrough`() =
        runPlaythrough(
            // Biohazard: Kilron's standard talk is its default for him.
            playthrough(PLAGUE_CITY, PlagueCity::class, SpadeDig::class, Biohazard::class) {
                val edmond = coords("0_40_52_8_4") // 2568,3332
                val alrena = coords("0_40_52_13_5") // 2573,3333
                val mud = CoordGrid(2566, 3332, 0)
                val pipe = CoordGrid(2514, 9736, 0)
                val plagueHouse = CoordGrid(2536, 3272, 0)
                val basement = CoordGrid(2537, 9671, 0)
                // Quick guide 1: Edmond, East Ardougne (north-west).
                talk("edmond_top", at = edmond, options = listOf("What's happened to her?", "Yes."))
                expectState(1)
                // 2: dwellberries to Alrena for a gas mask.
                talk("alrena", at = alrena)
                expectState(1)
                give("dwellberries")
                talk("alrena", at = alrena)
                expectState(2)
                expectNotCarrying("dwellberries")
                expectCarrying("gasmask")
                // 3: Edmond's plan: soften the mud patch.
                talk("edmond_top", at = edmond)
                expectState(3)
                // 4: four buckets of water on the mud patch.
                give("bucket_water", 4)
                repeat(4) { useOnLoc("bucket_water", "plague_mud", near = mud, radius = 3) }
                expectState(7)
                expectNotCarrying("bucket_water")
                expectCarrying("bucket_empty", 4)
                // 5: dig through into the sewer; Edmond follows.
                give("spade")
                heldOp("spade", "Dig")
                expectState(8)
                expectVarbit("plaguecity_dug_mud_pile", 1)
                // 6: the grill won't budge; tie a rope to it and Edmond pulls it off.
                locOp("plague_grill_vis", "Open", near = pipe)
                expectVarbit("plaguecity_checked_grill", 1)
                give("rope")
                useOnLoc("rope", "plague_grill_vis", near = pipe)
                expectState(9)
                expectNotCarrying("rope")
                talk("edmond_bottom", at = coords("0_39_152_21_29")) // 2517,9757
                expectState(10)
                // 7: wear the gas mask and climb the pipe into West Ardougne.
                wear("gasmask")
                locOp("plaguesewerpipe_open", "Climb-up", near = pipe)
                expectVarbit("plaguecity_can_see_edmond_up_top", 0)
                // Kilron, by the wall on the West Ardougne side (Wiki 2556,3267): a player first
                // reaches him here, Biohazard not started, so no quest wants him and his Wiki
                // "Standard dialogue, Before Plague City" plays (Biohazard's default for him).
                talk("kilron", at = coords("0_39_51_60_3"))
                expectState(10)
                // 8: Jethick wants a picture of Elena; it's in Edmond's house.
                val jethick = coords("0_39_51_44_41") // 2540,3305
                talk("jethick", at = jethick)
                expectVarbit("plaguecity_picture_asked", 1)
                give("elena_picture")
                talk("jethick", at = jethick, options = listOf("Yes, I'll return it for you."))
                expectState(20)
                expectCarrying("turnip_book")
                // 9: the book back to Ted Rehnison; Milli, upstairs, saw where Elena was taken.
                talk("ted_rehnison", at = coords("0_39_52_35_0")) // 2531,3328
                expectState(21)
                expectNotCarrying("turnip_book")
                talk("milli", at = coords("1_39_52_35_3")) // 2531,3331,1
                expectState(23)
                // 10: the plague house door; the mourner turns you away.
                locOp(
                    "plagueelenadoorshut_vis",
                    "Open",
                    near = plagueHouse,
                    options = listOf("Thanks for the warning."),
                )
                expectState(24)
                // 11: the Clerk lets you see Bravek.
                talk(
                    "clerk",
                    at = coords("0_39_51_30_52"), // 2526,3316
                    options =
                        listOf(
                            "Who is through that door?",
                            "This is urgent though! Someone's been kidnapped!",
                        ),
                )
                expectState(25)
                // 12: Bravek's hangover-cure recipe.
                val bravek = coords("0_39_51_38_51") // 2534,3315
                talk(
                    "bravek",
                    at = bravek,
                    options =
                        listOf(
                            "This is really important though!",
                            "Do you know what's in the cure?",
                        ),
                )
                expectState(26)
                expectCarrying("scruffy_note")
                // 13: the cure: chocolate dust and snape grass into a bucket of milk.
                give("chocolate_dust")
                give("bucket_milk")
                give("snape_grass")
                useOnHeld("chocolate_dust", "bucket_milk")
                expectCarrying("chocolaty_milk")
                useOnHeld("snape_grass", "chocolaty_milk")
                expectCarrying("hangover_cure")
                // 14: the cure to Bravek, then his warrant.
                talk("bravek", at = bravek, options = listOf("They won't listen to me!"))
                expectState(27) // QH 27: the warrant, Elena still in the plague house
                expectNotCarrying("hangover_cure")
                expectCarrying("warrant")
                // 15: past the mourner with the warrant; the key in the barrel west of the stairs
                // (Wiki; its real loc at 2534,3268, not in the basement); down to Elena.
                locOp("plagueelenadoorshut_vis", "Open", near = plagueHouse)
                locOp("plaguekeybarrel", "Search", near = CoordGrid(2534, 3268, 0), radius = 0)
                expectCarrying("elenakey")
                locOp("plaguehousestairsdown", "Walk-down", near = CoordGrid(2536, 3268, 0), radius = 0)
                expectNear(basement, radius = 4)
                locOp("elenagateshut", "Open", near = basement)
                talk("elenap", at = coords("0_39_151_45_7")) // 2541,9671
                expectState(28)
                expectNotCarrying("elenakey")
                expectVarbit("plaguecity_elena_at_home", 1)
                // 16: back to Edmond.
                talk("edmond_top", at = edmond)
                expectComplete()
                expectCarrying("ardougnescroll")
            }
        )
}
