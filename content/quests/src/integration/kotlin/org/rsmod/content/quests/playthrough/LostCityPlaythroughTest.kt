package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.lostcity.LostCity
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.map.CoordGrid

/**
 * Lost City, one step per OSRS Wiki Quick guide step: the warrior at the Lumbridge Swamp camp,
 * Shamus's tree, the monks' boat to Entrana, the dungeon ladder, the Tree Spirit, the Dramen branch
 * and staff, and the swamp shed into Zanaris.
 *
 * Not driven: the zombies' bronze axe drop (given after the boat, which turns away weapons).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LostCityPlaythroughTest {
    @Test
    fun GameTestState.`lost city playthrough`() =
        runPlaythrough(
            playthrough(LOST_CITY, LostCity::class, TempSpawnsScript::class, NpcHitScript::class, NpcDeathScript::class) {
                setLevel("woodcutting", 36)
                setLevel("crafting", 31)
                // The tree spirit comes straight at the player.
                for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 99)
                // Quick guide 1: the warrior at the adventurers' camp.
                talk(
                    "warrioradventurerpg",
                    at = WARRIOR,
                    options =
                        listOf(
                            "What are you camped out here for?",
                            "Who's Zanaris?",
                            "If it's hidden how are you planning to find it?",
                            "Looks like you don't know either.",
                            "Yes.",
                        ),
                )
                expectState(LostCity.STARTED)
                // Quick guide 2: "Chop" the tree; Shamus jumps down.
                locOp("leprechauntree", "Chop", near = SHAMUS_TREE)
                // Quick guide 3: Shamus.
                talk(
                    "zanarisleprechaun",
                    at = SHAMUS,
                    options = listOf("How does it fit in a shed then?"),
                    scripted = true,
                )
                expectState(LostCity.MET_SHAMUS)
                // Quick guide 4-5: a Monk of Entrana at Port Sarim (no weapons or armour carried).
                npcOp("shipmonk", "Take-boat", at = PORT_SARIM_MONK, expectDialogue = false)
                // Quick guide 6: the ladder by the cave monk.
                locOp("entranaladdertop", "Climb-down", near = CAVE_MONK)
                // Quick guide 7: a zombie's bronze axe (drop not driven).
                give("bronze_axe")
                // Quick guide 8: chopping the tree summons the Tree Spirit.
                // Strict doesn't log out in the middle of this fight: a logout takes the spirit away, and PersonalQuestBossTest
                // has that one.
                timedRun("a logout takes the tree spirit away") {
                    locOp("dramentree", "Chop down", near = DRAMEN_TREE, expectDialogue = true)
                    // Quick guide 9: kill the Tree Spirit.
                    killSpawned("tree_spirit", near = SPIRIT)
                    expectState(LostCity.SPIRIT_DEAD)
                }
                // Quick guide 10: a branch, then the knife makes the staff.
                locOp("dramentree", "Chop down", near = DRAMEN_TREE)
                expectCarrying("dramen_branch")
                give("knife")
                useOnHeld("knife", "dramen_branch")
                expectCarrying("dramen_staff")
                expectNotCarrying("dramen_branch")
                // Quick guide 11-12: wield the staff and enter the swamp shed.
                wear("dramen_staff")
                locOp("zanarisdoor", "Open", near = SHED)
                expectComplete()
            }
        )

    private companion object {
        val WARRIOR = coords("0_49_50_13_7")
        /** Shamus's tree by the camp (Wiki map). */
        val SHAMUS_TREE = CoordGrid(3138, 3211, 0)
        /** Where Shamus lands when he jumps down. */
        val SHAMUS = CoordGrid(3139, 3211, 0)
        val PORT_SARIM_MONK = coords("0_47_50_39_35")
        /** The cave monk by the dungeon ladder (Wiki map). */
        val CAVE_MONK = CoordGrid(2820, 3374, 0)
        val DRAMEN_TREE = CoordGrid(2860, 9734, 0)
        val SPIRIT = CoordGrid(2860, 9736, 0)
        /** The Lumbridge Swamp shed (Wiki map). */
        val SHED = CoordGrid(3203, 3169, 0)
    }
}
