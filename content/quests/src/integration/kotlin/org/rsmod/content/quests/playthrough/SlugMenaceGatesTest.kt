package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.slugmenace.SlugMenace
import org.rsmod.content.quests.slugmenace.SlugMenace.Companion.SLUG_MENACE
import org.rsmod.map.CoordGrid

/**
 * The Slug Menace at Quest Helper's stage 11 (the glue in hand through the Slug Prince's death): the
 * door runes need the glued page, and the lost-page re-issues stop once all five runes are used
 * (`slug2_used_runes` = 31: the fight). Each must-fail has a pass control on the same setup.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SlugMenaceGatesTest {
    private fun GameTestState.runeOnDoors(fixedPage: Int, used: Int) =
        runPlaythrough(
            playthrough(SLUG_MENACE, SlugMenace::class, TempSpawnsScript::class) {
                forceState(SlugMenace.GLUE_MADE)
                setVarbit("slug2_fixed_page", fixedPage)
                give("slug2_crystal_ball")
                give("slug2_rune_air")
                standAt(BY_DOORS, teleport = true)
                useOnLoc("slug2_rune_air", "slug2_cave_doors_closed", near = DOORS, expectDialogue = fixedPage == 0)
                expectVarbit("slug2_used_air_rune", used)
                if (used == 0) expectCarrying("slug2_rune_air") else expectNotCarrying("slug2_rune_air")
            }
        )

    /** Must-fail: at 11 before the page is glued, a rune only burns (the rune stays, no glyph lit). */
    @Test fun GameTestState.`rune on the doors before the page is glued is refused`() = runeOnDoors(fixedPage = 0, used = 0)

    /** Control: with the page glued the same rune sinks into the doors. */
    @Test fun GameTestState.`rune on the doors after the page is glued is taken`() = runeOnDoors(fixedPage = 1, used = 1)

    private fun GameTestState.pageHandback(runesUsed: Int) =
        runPlaythrough(
            playthrough(SLUG_MENACE, SlugMenace::class, TempSpawnsScript::class) {
                forceState(SlugMenace.GLUE_MADE)
                setVarbit("slug2_fixed_page", 1)
                setVarbit("slug2_used_runes", runesUsed)
                give("slug2_crystal_ball")
                talk("slug2_oniall", at = ONIALL)
                if (runesUsed == ALL_RUNES) expectNotCarrying("slug2_page3") else expectCarrying("slug2_page3")
            }
        )

    /** Must-fail: once all five runes are used (the fight), O'Niall no longer re-issues the glued page. */
    @Test fun GameTestState.`no page 3 handback after the runes are used`() = pageHandback(ALL_RUNES)

    /** Control: a lost glued page before the doors is handed back. */
    @Test fun GameTestState.`page 3 handback before the runes are used`() = pageHandback(0)

    private companion object {
        const val ALL_RUNES = 31
        val ONIALL = coords("0_42_51_52_46")
        val DOORS = CoordGrid(2348, 5093, 0)
        val BY_DOORS = CoordGrid(2350, 5093, 0)
    }
}
