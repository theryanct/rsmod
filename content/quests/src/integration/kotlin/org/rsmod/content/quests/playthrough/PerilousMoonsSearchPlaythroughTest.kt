package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons chapter 7, the talisman search (17 -> 23), strict, on the real map: Locate on the infused talismans
 * tells the way to the spot along each one's axis, at the spot Eyatlalli appears (18) and leaves (19), and back by the
 * monolith Jessamine's talk ends at 23 with Zuma gone. A chat closed part-way and a relog keep the stage reached and
 * the next talk picks up at its line; Attala and Eyatlalli join the same scene; lost infused talismans still come back
 * from the blacksmith at 18.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsSearchPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    @Test
    fun GameTestState.`perilous moons the talismans lead to the spot, eyatlalli, and jessamine sends for the ritual`() {
        PlaythroughMode.strict = true
        val state = this
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                searching(state)
                // In the antechamber the spot is east and south.
                heldOp(EARTH, "Locate")
                expectMessage("The talisman pulls you to the east.")
                heldOp(WATER, "Locate")
                expectMessage("The talisman pulls you to the south.")
                // Out in Cam Torum they lie still.
                standAt(CAM_TORUM, teleport = true)
                heldOp(EARTH, "Locate")
                expectMessage("The talisman doesn't pull in any direction here.")
                // In the spot's column, north of it.
                standAt(NORTH_OF_SPOT, teleport = true)
                heldOp(EARTH, "Locate")
                expectMessage("The talisman doesn't pull east or west.")
                heldOp(WATER, "Locate")
                expectMessage("The talisman pulls you to the south.")
                expectState(PerilousMoons.SEARCH)
                // The spot: Eyatlalli's scene, 18 when she appears, 19 when she leaves.
                standAt(SPOT)
                heldOp(WATER, "Locate", expectDialogue = true)
                expectState(PerilousMoons.SHAKING)
                heldOp(EARTH, "Locate")
                expectMessage("The talisman lies still in your hand.")
                // Back by the monolith: Jessamine's talk, to the ritual items.
                standAt(JESS.translate(0, -2), teleport = true)
                talk(JESS_VIS, at = JESS)
                expectState(PerilousMoons.RITUAL_ITEMS)
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons the search scene and jessamine's talk closed part-way keep their stage`() {
        PlaythroughMode.strict = true
        val state = this
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                searching(state)
                standAt(SPOT, teleport = true)
                // Closed on the first page: 18, and Locate plays it again.
                heldOp(EARTH, "Locate", expectDialogue = true, closeAt = CloseAt.AfterPages(1))
                expectState(PerilousMoons.EYATLALLI_FOUND)
                relogHere()
                expectState(PerilousMoons.EYATLALLI_FOUND)
                // Lost both at 18: the blacksmith hands them back.
                server("both infused talismans lost") { for (obj in INFUSED) drop(it, obj) }
                standAt(SMITH.translate(0, -1), teleport = true)
                talk(SMITH_NPC, at = SMITH)
                for (obj in INFUSED) expectCarrying(obj)
                standAt(SPOT, teleport = true)
                // Closed on her last line: she has gone, 19.
                heldOp(EARTH, "Locate", expectDialogue = true, closeAt = CloseAt.AfterPages(SCENE_PAGES - 1))
                expectState(PerilousMoons.SHAKING)
                relogHere()
                expectState(PerilousMoons.SHAKING)
                // Jessamine closed after "Zuma did something": 21; Attala picks up there.
                standAt(JESS.translate(0, -2), teleport = true)
                talkAndClose(JESS_VIS, closeAfter = ZUMA_GONE_PAGE, at = JESS)
                expectState(SHAKING_3)
                relogHere()
                expectState(SHAKING_3)
                standAt(ATTALA.translate(0, -2), teleport = true)
                talk(ATTALA_VIS, at = ATTALA)
                expectState(PerilousMoons.RITUAL_ITEMS)
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons eyatlalli joins jessamine's scene after she appears`() {
        PlaythroughMode.strict = true
        val state = this
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                searching(state)
                forceState(PerilousMoons.SHAKING)
                standAt(EYATLALLI.translate(0, -2), teleport = true)
                talk(EYATLALLI_VIS, at = EYATLALLI)
                expectState(PerilousMoons.RITUAL_ITEMS)
                // Then her own "Talking to Eyatlalli again".
                talk(EYATLALLI_VIS, at = EYATLALLI, options = listOf("Goodbye."))
                expectState(PerilousMoons.RITUAL_ITEMS)
            }
        )
    }

    /** 17 with the infused talismans, Attala told (the return var), standing by Jessamine. */
    private fun PlaythroughBuilder.searching(state: GameTestState) {
        forceState(PerilousMoons.SEARCH)
        for (camp in listOf("pmoon_camp_1", "pmoon_camp_2", "pmoon_camp_3")) setVarbit(camp, 1)
        setVarbit(RETURN_VAR, 1)
        worldNpc("pmoon_jessica_dungeon", JESS)
        worldNpc("pmoon_attala_dungeon", ATTALA)
        server("the infused talismans") { player -> with(state) { for (obj in INFUSED) give(player, obj) } }
        standAt(JESS.translate(0, -2), teleport = true)
    }

    private fun GameTestState.objType(name: String) = cacheTypes.objs.getValue(PlaythroughNames.obj(name))

    private fun GameTestState.give(player: Player, name: String) {
        player.inv[player.inv.objs.indexOfFirst { it == null }] = InvObj(objType(name), 1)
    }

    private fun GameTestState.drop(player: Player, name: String) {
        val id = objType(name).id
        val slot = player.inv.objs.indexOfFirst { it?.id == id }
        check(slot >= 0) { "no $name to lose" }
        player.inv[slot] = null
    }

    private companion object {
        const val JESS_VIS = "pmoon_jessica_vis"
        const val ATTALA_VIS = "pmoon_attala_vis"
        const val EYATLALLI_VIS = "pmoon_eyatlalli_vis"
        const val SMITH_NPC = "cam_torum_shop_blacksmith"
        const val RETURN_VAR = "pmoon_talisman_return_dialogue"
        const val EARTH = "infused_earth_talisman"
        const val WATER = "infused_water_talisman"
        val INFUSED = listOf(EARTH, WATER)

        /** "Locating the talismans at the correct position": 17 lines, one page each. */
        const val SCENE_PAGES = 17

        /** "Talking to Jessamine after meeting Eyatlalli" up to "Zuma did something..." (its 11th line). */
        const val ZUMA_GONE_PAGE = 11
        const val SHAKING_3 = 21

        /** The quests' npcs.toml spawns (dungeon forms). */
        val JESS = CoordGrid(1440, 9639, 1)
        val ATTALA = CoordGrid(1433, 9632, 1)
        val EYATLALLI = CoordGrid(1445, 9639, 1)
        val SMITH = CoordGrid(1448, 9585, 1)

        /** Quest Helper's spot (the middle of its 3x3), a tile north of it in its column, and Cam Torum by the forge. */
        val SPOT = CoordGrid(1525, 9580, 0)
        val NORTH_OF_SPOT = CoordGrid(1525, 9584, 0)
        val CAM_TORUM = CoordGrid(1448, 9584, 1)
    }
}
