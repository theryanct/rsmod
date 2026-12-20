@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.clientofkourend.KharedstsMemoirs
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.TALE_OF_THE_RIGHTEOUS
import org.rsmod.content.quests.taleoftherighteous.TotrCave
import org.rsmod.content.quests.taleoftherighteous.TotrPrison
import org.rsmod.map.CoordGrid

/**
 * Tale of the Righteous, one step per OSRS Wiki Quick guide step, through the real ops: Phileas,
 * Archeio's teleport, Pagida's prison, the strange device (pushed west, wind strike from the north
 * on the yellow crystal, a sword from the south on the cyan one, pushed east, a shortbow from the
 * south on the magenta one), the cell gate and the carving, Phileas, Lord Shiro, Duffy on the
 * summit, the rope on the crevice, both boulders (pickaxe, push), the magic gate (the Corrupt
 * Lizardman's kill is its kill event: combat isn't under test), the Unstable Altar, Duffy, the
 * cave pair, Shiro, Phileas' house (its area trigger, queued as the engine does on entry: the test
 * world has no map areas) and Shiro's reward; then the memoir page in Kharedst's memoirs and its
 * Shayzien teleport. The runner relogs after every state change (auto-relog).
 */
@Execution(ExecutionMode.SAME_THREAD)
class TaleOfTheRighteousPlaythroughTest {
    @Test
    fun GameTestState.`tale of the righteous playthrough`() =
        runPlaythrough(
            playthrough(TALE_OF_THE_RIGHTEOUS, TaleOfTheRighteous::class, TotrPrison::class, TotrCave::class, KharedstsMemoirs::class, TempSpawnsScript::class) {
                completeOtherQuest(CLIENT_OF_KOUREND)
                setLevel("strength", 16)
                setLevel("mining", 10)
                // Getting started: Phileas Rimor in his house west of the Cloak and Stagger.
                talk("phileas_rimor", at = PHILEAS, options = listOf("Do you need help with anything?", "Yes."))
                expectState(1)
                talk("phileas_rimor")
                expectState(1)

                // The archive: Archeio in the Arceuus Library, then Pagida.
                talk("raidquest_library_archive_guardian", at = ARCHEIO, options = listOf("Yes please!"))
                expectNear(ARCHIVE, radius = 2)
                talk("raidquest_library_historian", at = ISTORIA, options = listOf("I have a question about King Shayzien VII."))
                talk(
                    "raidquest_library_traphunter",
                    at = PAGIDA,
                    options = listOf("I have a question about King Shayzien VII.", "Yes please."),
                )
                expectState(2)
                expectNear(PRISON, radius = 2)

                // The prison: the device starts on the cross's centre (sw 1577,10199).
                give("airrune", 5)
                give("mindrune", 5)
                give("bronze_sword")
                give("shortbow")
                give("bronze_arrow", 20)
                npcOpFrom("shayzienquest_puzzle_piece", "Push", dx = 2, dz = 0)
                castOnNpcFrom("magic_spellbook:wind_strike", "shayzienquest_puzzle_piece", dx = 0, dz = 2)
                wear("bronze_sword")
                npcOpFrom("shayzienquest_puzzle_piece", "Attack", dx = 0, dz = -1)
                npcOpFrom("shayzienquest_puzzle_piece", "Push", dx = -1, dz = 0)
                wear("shortbow")
                wear("bronze_arrow")
                npcOpFrom("shayzienquest_puzzle_piece", "Attack", dx = 0, dz = -1)
                expectState(4)
                locOp("shayzienquest_prisondoor_r", "Open", near = GATE, side = Side.South)
                locOp("shayzienquest_prison_skeleton_main", "Investigate", near = SKELETON, expectDialogue = true)
                expectState(5)
                locOp("shayzienquest_prison_portal", "Enter", near = PORTAL)
                expectNear(ARCHIVE, radius = 2)

                // Another expedition: Phileas, Lord Shiro, Duffy on the summit.
                talk("phileas_rimor")
                expectState(6)
                talk("shiro_shayzien", at = SHIRO)
                expectState(7)
                talk("raids_temple_duffy", at = SUMMIT_DUFFY)
                expectState(8)

                // The crevice and the cave.
                give("rope")
                useOnLoc("rope", "shayzienquest_cave_norope", near = CREVICE, options = listOf("Yes."), expectDialogue = true)
                expectState(9)
                expectNotCarrying("rope")
                give("bronze_pickaxe")
                locOp("shayzienquest_blockage", "Mine", near = BLOCKAGE, side = Side.West)
                locOp("shayzienquest_boulder", "Push", near = BOULDER, side = Side.North)
                locOp("shayzienquest_cave_door", "Pass", near = MAGIC_GATE, side = Side.North)
                npcKilled("shayzienquest_lizardman_boss", at = LIZARD, scripted = true)
                expectState(10)
                locOp("shayzienquest_cave_door", "Pass", near = MAGIC_GATE, side = Side.North)
                locOp("shayzienquest_lab_altar", "Inspect", near = ALTAR, expectDialogue = true)
                expectState(11)
                locOp("shayzienquest_lab_exit", "Climb", near = EXIT_ROPE)
                talk("raids_temple_duffy")
                expectState(12)
                talk("shayzienquest_duffy", at = CAVE_DUFFY)
                expectState(13)
                talk("shayzienquest_gnosi", at = CAVE_GNOSI)
                expectState(14)

                // Finishing up: Shiro, Phileas' trashed house, Shiro.
                talk("shiro_shayzien")
                expectState(15)
                standAt(INSIDE_HOUSE)
                server("walk into Phileas' house (area totr_phileas_house)") { it.engineQueueArea(PHILEAS_HOUSE_AREA) }
                expectState(16)
                // The player's line on entering ("Err, this doesn't look good..."): clicked on.
                pauseButton("chat_right:continue", -1)
                talk("shiro_shayzien")
                expectComplete()
                expectCarrying("coins", 8000)
                expectCarrying("veos_memoirs_shay_page")

                // Istoria's 3-op form (multinpc akd 30-32) talks like the 2-op one.
                setVarbit("akd", 30)
                talk("raidquest_library_historian", at = ISTORIA, options = listOf("Goodbye."))
                expectHeard("Welcome to the Grand Library Historical Archive.")

                // The reward page: in the memoirs, its Shayzien teleport.
                give("veos_kharedsts_memoirs")
                useOnHeld("veos_memoirs_shay_page", "veos_kharedsts_memoirs")
                expectNotCarrying("veos_memoirs_shay_page")
                expectVarbit("shayzien_page", 1)
                heldOp("veos_kharedsts_memoirs", "Reminisce")
                expectNear(HEARSAY, radius = 4)
            }
        )

    /** A save from before 12-20, when the solved puzzle saved 3 (rsmod-backlog#1367): Pagida lets you in, the gate opens, and the skeleton is next. */
    @Test
    fun GameTestState.`a saved 3 still has the puzzle solved`() =
        runPlaythrough(
            playthrough(TALE_OF_THE_RIGHTEOUS, TaleOfTheRighteous::class, TotrPrison::class, TempSpawnsScript::class) {
                forceState(3)
                standAt(ARCHIVE, teleport = true)
                talk(
                    "raidquest_library_traphunter",
                    at = PAGIDA,
                    options = listOf("I have a question about King Shayzien VII.", "Yes please."),
                )
                expectState(3)
                expectNear(PRISON, radius = 2)
                locOp("shayzienquest_prisondoor_r", "Open", near = GATE, side = Side.South)
                locOp("shayzienquest_prison_skeleton_main", "Investigate", near = SKELETON, expectDialogue = true)
                expectState(5)
            }
        )

    private companion object {
        val PHILEAS = coords("0_24_55_6_51")
        val ARCHEIO = coords("0_25_59_24_32")
        val ISTORIA = coords("0_24_159_16_48")
        val PAGIDA = coords("0_24_159_18_45")
        val SHIRO = coords("1_23_56_14_51")
        val SUMMIT_DUFFY = coords("0_19_55_63_45")
        val CAVE_DUFFY = coords("0_18_155_17_16")
        val CAVE_GNOSI = coords("0_18_155_22_16")
        /** TotrPrison's arrivals. */
        val ARCHIVE = CoordGrid(1551, 10214, 0)
        val PRISON = CoordGrid(1588, 10200, 0)
        val GATE = CoordGrid(1577, 10209, 0)
        val SKELETON = CoordGrid(1576, 10213, 0)
        val PORTAL = CoordGrid(1590, 10199, 0)
        val CREVICE = CoordGrid(1214, 3558, 0)
        val BLOCKAGE = CoordGrid(1180, 9972, 0)
        val BOULDER = CoordGrid(1200, 9958, 0)
        val MAGIC_GATE = CoordGrid(1171, 9946, 0)
        val LIZARD = CoordGrid(1172, 9950, 0)
        val ALTAR = CoordGrid(1171, 9928, 0)
        val EXIT_ROPE = CoordGrid(1168, 9973, 0)
        val INSIDE_HOUSE = CoordGrid(1542, 3570, 0)
        /** Kharedst's memoirs' History and Hearsay pin (OSRS Wiki). */
        val HEARSAY = CoordGrid(1478, 3576, 0)
        /** `totr_phileas_house` in area.sym. */
        const val PHILEAS_HOUSE_AREA: Short = 32761
    }
}
