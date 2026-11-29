package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.witchshouse.WitchsHouse
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.DEFEATED
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.DOOR_UNLOCKED
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.STARTED
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.WITCHS_HOUSE
import org.rsmod.map.CoordGrid

/**
 * Witch's House played from scratch along the OSRS Wiki Quick guide route. The boy's coords are
 * his world spawn (`content/quests/.../npcs.toml`), option labels come from
 * `witchs_house.dialogue`. Loc searches start at the coords `WitchsHouse` and the shortest-path
 * transports document (front door 2900,3473; ladder 2906,3476 / basement 2906,9876; mouse spot
 * 2903,3467; experiment spot 2936,3464); the fountain and garden door have no documented tile, so
 * they are searched with a wide radius around the garden. If a loc isn't within the radius the
 * runner places one and logs WARN.
 *
 * Given, not gathered: the cheese and the leather gloves (the basement boxes' random gloves are
 * not implemented, per the quest KDoc). The magnet is taken from the cupboard as on the Wiki.
 * Ladders are skipped: the runner teleports next to each target.
 *
 * NOT DRIVEN (the playthrough stops at DEFEATED): "Take the ball". The ball is a ground obj
 * (world spawn at 2935,3460) taken through `onOpObj3`, and the playthrough DSL has no ground-obj
 * op step. Giving the ball would skip the quest's own guard in `takeBall`, so the hand-in to the
 * boy and `expectComplete()` are left out rather than faked.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WitchsHousePlaythroughTest {
    @Test
    fun GameTestState.`witch's house playthrough`() =
        runPlaythrough(
            playthrough(
                WITCHS_HOUSE,
                WitchsHouse::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            ) {
                // Entering the house 1: the boy by Taverley's hedge.
                talk("ballboy", at = BOY, options = listOf("What's the matter?", "Yes."))
                expectState(STARTED)
                // Talking again before the ball changes nothing.
                talk("ballboy", at = BOY)
                expectState(STARTED)

                // Entering the house 2-3: the front door is locked until the key under the
                // potted plant is found.
                locOp("witchhousedoor", "Open", near = FRONT_DOOR, radius = 4)
                expectNotCarrying("witches_doorkey")
                locOp("witchpot", "Look-under", near = FRONT_DOOR, expectDialogue = true)
                expectCarrying("witches_doorkey")
                locOp("witchhousedoor", "Open", near = FRONT_DOOR, radius = 4)
                expectState(STARTED)

                // The garden door is locked until the mouse is magnetised.
                locOp(
                    "witchbackdoor",
                    "Open",
                    near = HOUSE_MIDDLE,
                    radius = 10,
                    expectDialogue = true,
                )
                expectState(STARTED)

                // Entering the house 5-6: basement gate shocks bare hands; wear leather gloves.
                locOp("shockgatel", "Open", near = BASEMENT, radius = 12, expectDialogue = true)
                give("leather_gloves")
                wear("leather_gloves")
                expectNotCarrying("leather_gloves")
                locOp("shockgatel", "Open", near = BASEMENT, radius = 12)

                // Entering the house 7: open and search the cupboard for the magnet.
                locOp("magnetcbshut", "Open", near = BASEMENT, radius = 12)
                locOp("magnetcbopen", "Search", near = BASEMENT, radius = 12, expectDialogue = true)
                expectCarrying("magnet")
                expectState(STARTED)

                // Entering the house 8-10: cheese at the mouse hole in the small southern room
                // (the Wiki says "drop cheese"; the quest binds cheese-on-mouse-hole), then the
                // magnet on the mouse. The runner spawns its own witchrat next to the player.
                give("cheese")
                useOnLoc(
                    "cheese",
                    "witchmousehole",
                    near = MOUSE_SPOT,
                    radius = 6,
                    expectDialogue = true,
                )
                expectNotCarrying("cheese")
                useOnNpc("magnet", "witchrat", at = MOUSE_SPOT)
                expectNotCarrying("magnet")
                expectState(DOOR_UNLOCKED)

                // Retrieving the ball 1-2: through the garden door, check the fountain.
                locOp("witchbackdoor", "Open", near = HOUSE_MIDDLE, radius = 10)
                locOp("witchfountain", "Check", near = GARDEN, radius = 16, expectDialogue = true)
                expectCarrying("witches_shedkey")
                // Checking again with the key only reminds you.
                locOp("witchfountain", "Check", near = GARDEN, radius = 16, expectDialogue = true)
                expectCarrying("witches_shedkey")
                expectState(DOOR_UNLOCKED)

                // Retrieving the ball 3: the shed door (the Wiki's "use the key on the door" is
                // not bound; Open with the key in the inventory is). Entering spawns the glob.
                locOp("witchsheddoor", "Open", near = EXPERIMENT_SPOT, radius = 8)
                expectState(DOOR_UNLOCKED)

                // Retrieving the ball 4: all four forms. Each death spawns the next form (quest
                // code); kill() spawns and one-shots a fresh one of each at the shed spot.
                kill("shapeshifterglob", at = EXPERIMENT_SPOT)
                expectState(DOOR_UNLOCKED)
                kill("shapeshifterspider", at = EXPERIMENT_SPOT)
                expectState(DOOR_UNLOCKED)
                kill("shapeshifterbear", at = EXPERIMENT_SPOT)
                expectState(DOOR_UNLOCKED)
                kill("shapeshifterwolf", at = EXPERIMENT_SPOT)
                expectState(DEFEATED)

                // Finishing up 1 ("Take the ball") cannot be driven: no ground-obj op step in the
                // DSL (see class KDoc). Without the ball the boy only asks after it.
                talk("ballboy", at = BOY)
                expectState(DEFEATED)
                expectNotCarrying("ball")
            }
        )

    private companion object {
        /** ballboy world spawn. */
        val BOY = coords("0_45_54_48_0")
        /** Front door (shortest-path transports: 2900,3473 <-> 2901,3473), potted plant beside. */
        val FRONT_DOOR = CoordGrid(2901, 3473, 0)
        /** Inside the house (WitchsHouse HOUSE_X 2901..2907, HOUSE_Z 3466..3476). */
        val HOUSE_MIDDLE = CoordGrid(2905, 3471, 0)
        /** WitchsHouse BASEMENT (ladder landing). */
        val BASEMENT = CoordGrid(2906, 9876, 0)
        /** WitchsHouse MOUSE_SPOT. */
        val MOUSE_SPOT = CoordGrid(2903, 3467, 0)
        /** The garden east of the house. */
        val GARDEN = CoordGrid(2918, 3470, 0)
        /** WitchsHouse EXPERIMENT_SPOT (inside the shed). */
        val EXPERIMENT_SPOT = CoordGrid(2936, 3464, 0)
    }
}
