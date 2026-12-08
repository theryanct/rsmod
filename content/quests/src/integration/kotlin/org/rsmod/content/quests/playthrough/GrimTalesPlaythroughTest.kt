package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.grimtales.GrimTales
import org.rsmod.content.quests.grimtales.GrimTales.Companion.GRIM_TALES
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.WITCHS_HOUSE
import org.rsmod.map.CoordGrid

/**
 * Grim Tales (OSRS Wiki walkthrough; Quest Helper GrimTales). Part 1: Sylas, Grimgnash's bedtime
 * story (the Wiki's winning story) and the feather.
 */
class GrimTalesPlaythroughTest {
    @Test
    fun GameTestState.`part 1 sylas and grimgnash's feather`() {
        runPlaythrough(
            playthrough(GRIM_TALES, GrimTales::class) {
                setOtherQuestState(WITCHS_HOUSE, WITCHS_HOUSE.complete)
                setLevel("farming", 45)
                setLevel("herblore", 52)
                setLevel("thieving", 58)
                setLevel("agility", 59)
                setLevel("woodcutting", 71)
                talk("grim_sylas", at = SYLAS, options = listOf("I should be off, I think."))
                expectState(GrimTales.ITEMS)

                standAt(GRIMGNASH.translate(2, 0), teleport = true)
                talk(
                    "grim_grimgnash",
                    at = GRIMGNASH,
                    options =
                        listOf(
                            "I heard you were a great and mighty Griffin!",
                            "There once was a graveyard filled with undead.",
                            "There lived a skeleton named Skullrot.",
                            "Skullrot was insane!",
                            "Skullrot hungrily grabbed the gnome's hair.",
                            "Started to strangle the poor gnome.",
                            "He saw a hole he could just fit through.",
                        ),
                )
                expectVarbit("grim_griffin_asleep", 1)
                locOp("grim_feather_pile", "Take", near = FEATHERS, radius = 2)
                expectCarrying("grim_griffin_feather")

                standAt(SYLAS.translate(0, -1), teleport = true)
                talk("grim_sylas", at = SYLAS, options = listOf("I should be off, I think."))
                expectVarbit("grim_given_feather", 1)
            }
        )
    }

    private companion object {
        /** grim_sylas spawn, world-spawns 0_45_53_11_62. */
        val SYLAS = CoordGrid(2891, 3454, 0)
        /** grim_grimgnash spawn, world-spawns 0_44_54_49_54; his feather pile (QH 2864,3510). */
        val GRIMGNASH = CoordGrid(2865, 3510, 0)
        val FEATHERS = CoordGrid(2864, 3510, 0)
    }
}
