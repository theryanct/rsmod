package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.barcrawl.Barcrawl.Companion.BARCRAWL
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.map.CoordGrid

/**
 * Horror from the Deep, one step per OSRS Wiki Quick guide step: Larrissa, Gunnjorn's key, the two
 * planks on the broken bridge, Larrissa again, the Lighthouse door, the bookcase, the lighting
 * mechanism (swamp tar, molten glass, tinderbox), the basement's strange wall (four runes, a sword
 * and an arrow), Jossik down the cave ladder, the dagannoth and its mother, then Jossik's casket.
 * Loc coords are the real map's (the runner takes the closest loc of that name; the basement is
 * a link-below level, so its locs read level 0).
 *
 * Fights aren't simulated (`npcKilled`); the Agility 35 pipe to Gunnjorn is the agility course's
 * business (the quest code doesn't check it), so the key is asked for directly.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HorrorFromTheDeepPlaythroughTest {
    @Test
    fun GameTestState.`horror from the deep playthrough`() =
        runPlaythrough(
            playthrough(HORROR_FROM_THE_DEEP, HorrorFromTheDeep::class, TempSpawnsScript::class) {
                completeOtherQuest(BARCRAWL)
                start()
                keyAndBridge()
                talk("horror_girlfriend_prequest", at = LARRISSA)
                expectState(HorrorFromTheDeep.DOOR_UNLOCKED)
                expectVarbit("horrorlighthouseentrance", 1)
                lighthouse()
                // The cave below the wall: Jossik, the dagannoth, then its mother.
                locOp(CAVE_LADDER, "Climb", near = CAVE_LADDER_TOP, radius = 1)
                talk("horror_lighthousekeeeper_injured", at = JOSSIK_CAVE)
                expectState(HorrorFromTheDeep.JOSSIK_FOUND)
                // A server restart mid-fight (the dagannoth is gone): talking to Jossik again
                // sends a new one (fights aren't simulated: the kill is still npcKilled).
                relogHere()
                expectState(HorrorFromTheDeep.JOSSIK_FOUND)
                expectNpc("horror_dagannoth_jr4", near = JOSSIK_CAVE, radius = 8, present = false)
                talk("horror_lighthousekeeeper_injured", at = JOSSIK_CAVE)
                expectNpc("horror_dagannoth_jr4", near = JOSSIK_CAVE, radius = 8)
                npcKilled("horror_dagannoth_jr4", at = MONSTER)
                expectState(HorrorFromTheDeep.BABY_DEAD)
                // The runner has logged the player out and in, which takes her away: Jossik brings her back.
                talk("horror_lighthousekeeeper_injured", at = JOSSIK_CAVE)
                npcKilled("horror_dagganoth_air", at = MONSTER, scripted = true)
                // Jossik, back in the Lighthouse, opens the casket. Closed-chat sweep: a kill can't be
                // redone; after the mother's death chat is closed (state 9) this talk completes the
                // quest, as that chat tells the player to follow him upstairs. In the plain run the
                // quest is already complete here (the casket is its reward, swapped for the book).
                talk("horror_lighthousekeeeper_well", at = JOSSIK_HOME, options = listOf("Saradomin"))
                expectComplete()
                expectNotCarrying("horror_casket")
                expectCarrying("unfinished_saradominbook")
            }
        )

    /**
     * Interruption: walking off from Gunnjorn keeps no key until he finishes; closing Larrissa's
     * key-and-bridge chat leaves the door locked; closing the wall's confirm keeps the rune.
     */
    @Test
    fun GameTestState.`horror from the deep close at each hand-in`() =
        runPlaythrough(
            playthrough(HORROR_FROM_THE_DEEP, HorrorFromTheDeep::class, TempSpawnsScript::class) {
                completeOtherQuest(BARCRAWL)
                start()
                talkAndClose("gunnjorn", closeAfter = 1, at = GUNNJORN)
                expectNotCarrying("horror_key")
                talk("gunnjorn")
                expectCarrying("horror_key")
                bridge()
                talkAndClose("horror_girlfriend_prequest", closeAfter = 1, at = LARRISSA)
                expectState(HorrorFromTheDeep.STARTED)
                expectVarbit("horrorlighthouseentrance", 0)
                talk("horror_girlfriend_prequest")
                expectState(HorrorFromTheDeep.DOOR_UNLOCKED)
                lightUp()
                give("firerune")
                useOnLoc("firerune", WALL, near = WALL_AT, radius = 2, closeAt = CloseAt.AfterPages(1))
                expectCarrying("firerune")
                expectVarbit("horrorfire", 0)
                useOnLoc("firerune", WALL, near = WALL_AT, radius = 2, options = listOf("Yes"))
                expectNotCarrying("firerune")
                expectVarbit("horrorfire", 1)
            }
        )

    /** Requirements: Larrissa won't hand out the quest before Alfred Grimhand's Barcrawl. */
    @Test
    fun GameTestState.`horror from the deep requirements`() =
        runPlaythrough(
            playthrough(HORROR_FROM_THE_DEEP, HorrorFromTheDeep::class, TempSpawnsScript::class) {
                talk("horror_girlfriend_prequest", at = LARRISSA)
                expectState(0)
                completeOtherQuest(BARCRAWL)
                start()
            }
        )

    internal companion object {
        /** Quick guide: Larrissa, outside the Lighthouse. */
        private fun PlaythroughBuilder.start() {
            talk(
                "horror_girlfriend_prequest",
                at = LARRISSA,
                options = listOf("With what?", "But how can I help?", "Yes.", "I'll see what I can do"),
            )
            expectState(HorrorFromTheDeep.STARTED)
        }

        /** Gunnjorn's key (Barbarian Outpost agility course) and the bridge. */
        private fun PlaythroughBuilder.keyAndBridge() {
            talk("gunnjorn", at = GUNNJORN)
            expectCarrying("horror_key")
            expectVarbit("horroragilitykey", 1)
            bridge()
        }

        /** A plank, a hammer and 30 steel nails on each side of the broken bridge. */
        private fun PlaythroughBuilder.bridge() {
            give("hammer")
            give("woodplank", 2)
            give("nails", 60)
            useOnLoc("woodplank", "horror_broken_bridge_left_spot", near = BRIDGE_LEFT, radius = 1)
            expectVarbit("horrorbridgeleft", 1)
            useOnLoc("woodplank", "horror_broken_bridge_right_spot", near = BRIDGE_RIGHT, radius = 1)
            expectVarbit("horrorbridgeright", 1)
            expectNotCarrying("woodplank")
            expectNotCarrying("nails")
        }

        /** The Lighthouse: the door, the books, the lighting mechanism and the strange wall. */
        private fun PlaythroughBuilder.lighthouse() {
            lightUp()
            for (obj in listOf("firerune", "airrune", "earthrune", "waterrune", "bronze_sword", "bronze_arrow")) {
                give(obj)
                useOnLoc(obj, WALL, near = WALL_AT, radius = 2, options = listOf("Yes"))
                expectNotCarrying(obj)
            }
            // Closed-chat sweep: a close on the last placing box leaves every slot filled and the
            // door shut; using any rune on the wall again opens it (useOnWall checks the wall after
            // "already filled"). With the door already open (plain run) the wall ignores it.
            give("firerune")
            useOnLoc("firerune", WALL, near = WALL_AT, radius = 2)
            expectState(HorrorFromTheDeep.WALL_OPEN)
            expectVarbit("horrordoor", 1)
            locOp("horror_far_left_door", "Open", near = FAR_LEFT_DOOR, radius = 1, side = Side.South)
        }

        /** Into the Lighthouse, the books, the lighting mechanism, then down to the basement. */
        private fun PlaythroughBuilder.lightUp() {
            locOp("horror_lighthouse_doorway", "Walk-through", near = DOORWAY, radius = 1, side = Side.South)
            expectState(HorrorFromTheDeep.INSIDE)
            locOp("horror_bookcase", "Search", near = BOOKCASE, radius = 1, options = listOf("Take all three books"))
            expectCarrying("horror_diary1")
            expectCarrying("horror_diary2")
            expectCarrying("horror_diary3")
            give("swamp_tar")
            give("molten_glass")
            give("tinderbox")
            useOnLoc("swamp_tar", "horror_lighthouse_cog", near = COG, radius = 1)
            expectVarbit("horrortar", 1)
            useOnLoc("molten_glass", "horror_lighthouse_cog", near = COG, radius = 1)
            expectVarbit("horrorglass", 1)
            useOnLoc("tinderbox", "horror_lighthouse_cog", near = COG, radius = 1)
            expectState(HorrorFromTheDeep.LIGHT_FIXED)
            // The basement: four runes, a sword and an arrow in the strange wall.
            locOp("horror_ladder_top", "Climb", near = LADDER_DOWN, radius = 1)
            expectNear(CoordGrid(2518, 9994, 0), radius = 0)
        }

        /** Up to the mother dagannoth's spawn (for HorrorFromTheDeepMotherTest, outside the sweep). */
        internal fun PlaythroughBuilder.toMother() {
            completeOtherQuest(BARCRAWL)
            start()
            keyAndBridge()
            talk("horror_girlfriend_prequest", at = LARRISSA)
            expectState(HorrorFromTheDeep.DOOR_UNLOCKED)
            lighthouse()
            locOp(CAVE_LADDER, "Climb", near = CAVE_LADDER_TOP, radius = 1)
            talk("horror_lighthousekeeeper_injured", at = JOSSIK_CAVE)
            expectState(HorrorFromTheDeep.JOSSIK_FOUND)
            npcKilled("horror_dagannoth_jr4", at = MONSTER)
            expectState(HorrorFromTheDeep.BABY_DEAD)
        }

        /** World spawns. */
        val LARRISSA = coords("0_39_56_12_50")
        val GUNNJORN = coords("0_39_55_43_29")
        val JOSSIK_HOME = coords("1_39_56_13_57")
        /** Real map locs. */
        val BRIDGE_LEFT = CoordGrid(2596, 3608, 0)
        val BRIDGE_RIGHT = CoordGrid(2598, 3608, 0)
        val DOORWAY = CoordGrid(2509, 3636, 0)
        val BOOKCASE = CoordGrid(2508, 3644, 1)
        val COG = CoordGrid(2507, 3639, 2)
        val LADDER_DOWN = CoordGrid(2509, 3644, 0)
        const val WALL = "horror_mid_left_door"
        val WALL_AT = CoordGrid(2514, 10003, 0)
        val FAR_LEFT_DOOR = CoordGrid(2513, 10003, 0)
        /** The cave ladder multiloc (shown as its pre-quest variant). */
        const val CAVE_LADDER = "horror_ladder_top2_prequest"
        val CAVE_LADDER_TOP = CoordGrid(2515, 10006, 0)
        /** Jossik and the monsters in the cave below (the quest spawns them beside the ladder). */
        val JOSSIK_CAVE = CoordGrid(2516, 10009, 0)
        val MONSTER = CoordGrid(2514, 10010, 0)
    }
}
