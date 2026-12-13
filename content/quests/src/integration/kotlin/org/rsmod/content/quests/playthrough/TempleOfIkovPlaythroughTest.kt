package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.templeofikov.IkovDungeon
import org.rsmod.content.quests.templeofikov.TempleOfIkov
import org.rsmod.content.quests.templeofikov.TempleOfIkov.Companion.TEMPLE_OF_IKOV
import org.rsmod.map.CoordGrid

/**
 * Temple of Ikov, one step per OSRS Wiki Quick guide step: Lucien's start, the lever and the south
 * gate, the trap lever, the Fire Warrior, Winelda, then the good path (the guardians, Lucien
 * killed) and the evil path (the staff handed to Lucien, from a seeded state). Loc coords are the
 * rev 243 map placements (tools/agility/maplocs.py).
 *
 * Not driven: the boots cellar (the web slash and plain ground takes aren't loaded, so the boots
 * and the lever are given), the unsteady bridge (a 1-tick timer teleport) and the fights (kills
 * are published as kill events). The ice arrow chest's three rolls are pinned.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TempleOfIkovPlaythroughTest {
    @Test
    fun GameTestState.`temple of ikov good path playthrough`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_IKOV, TempleOfIkov::class, IkovDungeon::class) {
                // Requirements: 42 Thieving, 40 Ranged.
                setLevel("thieving", 42)
                setLevel("ranged", 40)
                // Starting: Lucien in the Flying Horse Inn gives the Pendant of Lucien.
                talk(
                    "ikov_lucien1",
                    at = LUCIEN_PUB,
                    options = listOf("Why can't you get it yourself?", "Yes."),
                )
                expectState(10)
                expectCarrying("ikov_pendantoflucien")
                // The boots of lightness (see the class doc: given) and the pendant worn.
                give("ikov_bootsoflightness")
                wear("ikov_bootsoflightness")
                expectNotCarrying("ikov_bootsoflightness")
                wear("ikov_pendantoflucien")
                expectNotCarrying("ikov_pendantoflucien")
                // The north gate with the pendant on.
                locOp("ikov_dooroffearl", "Open", near = FEAR_GATE)
                // Across the bridge for the lever (given), fitted to the bracket and pulled.
                give("ikov_lever")
                useOnLoc("ikov_lever", "ikov_leverbracket", near = BRACKET, expectDialogue = true)
                expectNotCarrying("ikov_lever")
                locOp("ikov_mendedlever", "Pull", near = BRACKET, expectDialogue = true)
                expectState(20)
                // Ice arrows from the chests: which of the six holds them is random.of(0, 5), then
                // random.of(1, 5) arrows and the next full chest: pinned to the first chest, 5 arrows.
                pinRandom(0, 5, 0)
                locOp("ikov_chestclosed", "Open", near = ICE_CHEST, radius = 1)
                locOp("ikov_chestopen", "Search", near = ICE_CHEST, radius = 1, expectDialogue = true)
                expectCarrying("ice_arrow", 5)
                // Killing the Fire Warrior: the trap lever (42 Thieving), then the warrior.
                locOp("ikov_traplever", "Search for traps", near = TRAP_LEVER, expectDialogue = true)
                locOp("ikov_traplever", "Pull", near = TRAP_LEVER)
                npcKilled("ikov_firewarrior", at = WARRIOR, scripted = true)
                expectState(40)
                // Winelda takes 20 limpwurt roots and teleports you over the lava.
                give("limpwurt_root", 20)
                talk("ikov_winelda", at = WINELDA)
                expectState(60)
                expectNotCarrying("limpwurt_root")
                // Good path: pendant off, a guardian cleanses you.
                unequip("ikov_pendantoflucien")
                talk(
                    "ikov_guardianmale",
                    at = GUARDIAN,
                    options =
                        listOf(
                            "I seek the Staff of Armadyl.",
                            "Lucien will give me a grand reward for it!",
                            "You're right, it's time for my yearly bath.",
                            "Ok! I'll help!",
                        ),
                )
                expectState(70)
                expectCarrying("ikov_pendantofarmardyl")
                expectVarbit("ikov_lucien_vis", 2)
                // Kill Lucien at his house wearing the Armadyl pendant.
                wear("ikov_pendantofarmardyl")
                npcKilled("ikov_lucien2", at = LUCIEN_HOUSE)
                expectComplete()
                expectVarbit("ikov_lucien_vis", 3)
            }
        )

    /** Evil path, from Winelda's crossing: a guardian killed, the staff taken and handed over. */
    @Test
    fun GameTestState.`temple of ikov evil path`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_IKOV, TempleOfIkov::class, IkovDungeon::class) {
                forceState(60)
                npcKilled("ikov_guardianmale", at = GUARDIAN)
                pickUp("ikov_staffofarmardyl", near = STAFF_TABLE, radius = 1)
                expectCarrying("ikov_staffofarmardyl")
                expectVarbit("ikov_lucien_vis", 1)
                talk("ikov_lucien2", at = LUCIEN_HOUSE, options = listOf("Yes! Here it is."))
                expectComplete()
                expectNotCarrying("ikov_staffofarmardyl")
            }
        )

    /** Turning Lucien down leaves the quest unstarted and no pendant. */
    @Test
    fun GameTestState.`temple of ikov declined start`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_IKOV, TempleOfIkov::class, IkovDungeon::class) {
                setLevel("thieving", 42)
                setLevel("ranged", 40)
                talk(
                    "ikov_lucien1",
                    at = LUCIEN_PUB,
                    options = listOf("Why can't you get it yourself?", "No."),
                )
                expectState(0)
                expectNotCarrying("ikov_pendantoflucien")
            }
        )

    private companion object {
        val LUCIEN_PUB = coords("0_40_51_14_57")
        val LUCIEN_HOUSE = coords("0_48_54_50_27")
        val WINELDA = coords("0_41_154_31_20")
        val GUARDIAN = coords("0_41_154_12_54")
        val FEAR_GATE = CoordGrid(2662, 9815, 0)
        val BRACKET = CoordGrid(2671, 9804, 0)
        val TRAP_LEVER = CoordGrid(2665, 9855, 0)
        val ICE_CHEST = CoordGrid(2710, 9850, 0)
        /** The Fire Warrior's summoning room (IkovDungeon.WARRIOR_SPAWN). */
        val WARRIOR = CoordGrid(2646, 9867, 0)
        /** The staff's table spot (TempleOfIkov.STAFF_TABLE). */
        val STAFF_TABLE = CoordGrid(2638, 9906, 0)
    }
}
