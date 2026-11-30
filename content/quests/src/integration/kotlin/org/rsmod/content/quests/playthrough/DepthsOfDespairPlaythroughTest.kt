package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.depthsofdespair.DepthsOfDespair
import org.rsmod.content.quests.depthsofdespair.DepthsOfDespair.Companion.DEPTHS_OF_DESPAIR
import org.rsmod.content.quests.framework.ArceuusLibraryShelves
import org.rsmod.content.skills.agility.Agility
import org.rsmod.map.CoordGrid

/**
 * The Depths of Despair, one step per OSRS Wiki Quick guide step, through the real ops: Lord
 * Kandur (Client of Kourend + 18 Agility), Chef Olivia, Galana, the Varlamore Envoy from its bay's
 * bookcase (ArceuusLibraryShelves; the bay is fixed per account, so one bookcase of each of the 9
 * floor/bay pairs is searched), the book read, the Crabclaw Caves (cave, crevice, Agility's
 * stepping stone and rock shortcut rows, the tunnel entrance), Artur, the Sand Snake, the chest,
 * Artur heading home and the Accord handed in. Interruption: a close part-way through the hand-in.
 * Lost items: the book (its bookcase) and the Accord (the chest) come back.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DepthsOfDespairPlaythroughTest {
    @Test
    fun GameTestState.`depths of despair playthrough`() =
        runPlaythrough(
            playthrough(DEPTHS_OF_DESPAIR, *SCRIPTS) {
                completeOtherQuest(CLIENT_OF_KOUREND)
                setLevel("agility", 18)
                // Quick guide 1: Lord Kandur in his house west of the Vinery.
                talk("hosidiusquest_lord", at = LORD, options = listOf("Anything I can help you with?", "Yes."))
                expectState(1)
                // 2: Chef Olivia in the kitchen.
                talk("hosidiusquest_chef", at = OLIVIA)
                expectState(2)
                // 3-4: Galana names the bay.
                talk("hosidiusquest_librarian", at = GALANA)
                expectState(3)
                // 5: the book (one bookcase per floor/bay; only this account's bay holds it), read.
                library()
                expectCarrying("hosidiusquest_book")
                heldOp("hosidiusquest_book", "Read", expectDialogue = true)
                expectState(4)
                // 6: the Crabclaw Caves, south of the Woodcutting Guild.
                locOp("hosidiusquest_cave_entrance", "Enter", near = CAVE_ENTRANCE)
                expectState(6)
                expectNear(CoordGrid(1646, 9848, 0), radius = 1)
                caves()
                // 7: down the tunnel entrance.
                locOp("hosidiusquest_rope_top", "Climb-down", near = ROPE_TOP, from = CoordGrid(1673, 9799, 0))
                expectState(7)
                expectNear(CoordGrid(1678, 9746, 0), radius = 1)
                // 8: Artur.
                talk("hosidiusquest_son_caves", at = ARTUR)
                expectState(8)
                // 9: over the rocks, the Sand Snake.
                locOp("hosidiusquest_rock_snake", "Climb", near = SNAKE_ROCK, from = CoordGrid(1686, 9755, 0))
                expectNear(CoordGrid(1688, 9755, 0), radius = 1)
                kill("hosidiusquest_snake", at = SNAKE)
                expectState(9)
                // 10: the chest.
                locOp("hosidiusquest_chest", "Search", near = CHEST, expectDialogue = true)
                expectState(10)
                expectCarrying("hosidiusquest_accord")
                // Artur heads home (the transcript's talk after emptying the chest).
                talk("hosidiusquest_son_caves", options = listOf("I won't. Now let's get going."))
                expectState(10)
                expectVarbit("hosidiusquest_artur_vis", 1)
                expectVarbit("hosidiusquest_artur_vis", 1)
                // 11: back to Lord Kandur. Interruption: closed part-way through the hand-in.
                // The Accord changed hands at the "has the accord" branch: the close still completes.
                talkAndClose("hosidiusquest_lord", closeAfter = 5)
                expectComplete()
                expectNotCarrying("hosidiusquest_accord")
                talk("hosidiusquest_lord", options = listOf("Goodbye."))
                expectCarrying("veos_memoirs_hos_page")
                expectCarrying("coins", 4000)
            }
        )

    /** The book and the Accord come back when lost; Lord Kandur re-gives the memoir page. */
    @Test
    fun GameTestState.`depths of despair lost items`() =
        runPlaythrough(
            playthrough(DEPTHS_OF_DESPAIR, *SCRIPTS) {
                completeOtherQuest(CLIENT_OF_KOUREND)
                setLevel("agility", 18)
                // Past Galana (her bay hint is spoken, not stored): the book from its bookcase.
                forceState(3)
                library()
                expectCarrying("hosidiusquest_book")
                // Past the snake: the chest gives the Accord whenever it isn't carried.
                forceState(9)
                locOp("hosidiusquest_chest", "Search", near = CHEST, expectDialogue = true)
                expectCarrying("hosidiusquest_accord")
            }
        )

    private fun PlaythroughBuilder.library() {
        for (shelf in SHELVES) locOp(BOOKCASE, "Search", near = shelf, radius = 1)
    }

    /** The crevice (south), the stepping stones (west) and the rocks (west) to the tunnel. */
    private fun PlaythroughBuilder.caves() {
        locOp("hosidiusquest_crackin", "Enter", near = CoordGrid(1711, 9823, 0), from = CoordGrid(1711, 9824, 0))
        expectNear(CoordGrid(1711, 9820, 0), radius = 1)
        locOp("hosidiusquest_stone", "Cross", near = CoordGrid(1706, 9800, 0), from = CoordGrid(1708, 9800, 0))
        expectNear(CoordGrid(1702, 9800, 0), radius = 1)
        locOp("hosidiusquest_rock", "Climb", near = CoordGrid(1688, 9801, 0), from = CoordGrid(1689, 9801, 0))
        expectNear(CoordGrid(1687, 9801, 0), radius = 1)
    }

    private companion object {
        val SCRIPTS =
            arrayOf(
                DepthsOfDespair::class,
                ArceuusLibraryShelves::class,
                Agility::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            )

        /* World spawns (content/quests npcs.toml). */
        val LORD = coords("0_27_55_54_52")
        val OLIVIA = coords("0_27_55_48_47")
        val GALANA = coords("0_25_59_49_48")
        val ARTUR = coords("0_26_152_18_24")
        val SNAKE = coords("0_26_152_30_28")

        val CAVE_ENTRANCE = CoordGrid(1644, 3449, 0)
        val ROPE_TOP = CoordGrid(1671, 9799, 0)
        val SNAKE_ROCK = CoordGrid(1687, 9755, 0)
        val CHEST = CoordGrid(1700, 9753, 0)

        const val BOOKCASE = "archeuus_library_bookcase_g1_end_right_01"
        /** One bookcase per bay (north east, north west, south west) on each floor (cache map). */
        val SHELVES =
            listOf(
                CoordGrid(1646, 3814, 0),
                CoordGrid(1610, 3814, 0),
                CoordGrid(1607, 3786, 0),
                CoordGrid(1641, 3825, 1),
                CoordGrid(1620, 3821, 1),
                CoordGrid(1610, 3790, 1),
                CoordGrid(1655, 3820, 2),
                CoordGrid(1615, 3820, 2),
                CoordGrid(1617, 3794, 2),
            )
    }
}
