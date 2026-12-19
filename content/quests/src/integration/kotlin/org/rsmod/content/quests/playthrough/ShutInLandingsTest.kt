package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.hauntedmine.HauntedMine
import org.rsmod.content.quests.hauntedmine.HauntedMine.Companion.HAUNTED_MINE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeTomb
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeTrek
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.content.quests.spiritsoftheelid.SpiritsOfTheElid
import org.rsmod.content.quests.spiritsoftheelid.SpiritsOfTheElid.Companion.SPIRITS_OF_THE_ELID
import org.rsmod.content.quests.watchtower.Watchtower
import org.rsmod.content.quests.watchtower.Watchtower.Companion.WATCHTOWER
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Landings on a solid tile with solid tiles all around (rsmod-backlog#1287): the player would be shut in. Each test uses
 * the real object, then looks for a way on foot, on the real map, to any tile [AWAY] tiles off.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ShutInLandingsTest {
    @Test
    fun GameTestState.`elid's cave lets the player walk in`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SPIRITS_OF_THE_ELID, SpiritsOfTheElid::class) {
                give("rope")
                useOnLoc("rope", "desert_water_cave_root", near = CoordGrid(3369, 3132, 0), radius = 1)
                walksOut(real, level = 0, z = 9000..9999)
            }
        )
    }

    @Test
    fun GameTestState.`elid's cave lets the player walk away outside`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SPIRITS_OF_THE_ELID, SpiritsOfTheElid::class) {
                locOp("elid_underground_exit", "Leave", near = CoordGrid(3347, 9533, 0), radius = 1)
                walksOut(real, level = 0, z = 3000..3999)
            }
        )
    }

    @Test
    fun GameTestState.`toban's ladder lets the player walk away`() {
        val real = realMap()
        runPlaythrough(
            playthrough(WATCHTOWER, Watchtower::class) {
                locOp("tobanladderdown", "Climb-down", near = CoordGrid(2575, 3029, 0), radius = 1)
                walksOut(real, level = 0, z = 2900..3010)
            }
        )
    }

    @Test
    fun GameTestState.`the ogre enclave's exit lets the player walk away`() {
        val real = realMap()
        runPlaythrough(
            playthrough(WATCHTOWER, Watchtower::class) {
                locOp("enclavecave", "Enter", near = CoordGrid(2598, 9468, 0), radius = 1)
                walksOut(real, level = 0, z = 2900..3999)
            }
        )
    }

    @Test fun GameTestState.`skavid cave 1's exit lets the player walk away`() = skavidExit(1, CoordGrid(2497, 9418, 0))

    @Test fun GameTestState.`skavid cave 2's exit lets the player walk away`() = skavidExit(2, CoordGrid(2532, 9470, 0))

    @Test fun GameTestState.`skavid cave 3's exit lets the player walk away`() = skavidExit(3, CoordGrid(2518, 9456, 0))

    @Test fun GameTestState.`skavid cave 4's exit lets the player walk away`() = skavidExit(4, CoordGrid(2497, 9451, 0))

    @Test fun GameTestState.`skavid cave 5's exit lets the player walk away`() = skavidExit(5, CoordGrid(2504, 9442, 0))

    @Test fun GameTestState.`skavid cave 6's exit lets the player walk away`() = skavidExit(6, CoordGrid(2521, 9411, 0))

    private fun GameTestState.skavidExit(cave: Int, at: CoordGrid) {
        val real = realMap()
        runPlaythrough(
            playthrough(WATCHTOWER, Watchtower::class) {
                locOp("cave${cave}exit", "Leave", near = at, radius = 0)
                walksOut(real, level = 0, z = 2900..3999)
            }
        )
    }

    @Test
    fun GameTestState.`the haunted mine's main entrance lets the player walk in`() {
        val real = realMap()
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                locOp("hauntedmine_main_entrance", "Walk-down", near = CoordGrid(3452, 3243, 0), radius = 1)
                walksOut(real, level = 0, z = 4400..4700)
            }
        )
    }

    @Test
    fun GameTestState.`the haunted mine's crystal stairs let the player walk away`() {
        val real = realMap()
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                give("glowing_fungus")
                locOp("hauntedmine_dark_stairs_top", "Walk-down", near = CoordGrid(2692, 4436, 0), radius = 1)
                walksOut(real, level = 0, z = 4400..4700)
            }
        )
    }

    @Test
    fun GameTestState.`the haunted mine's other stairs let the player walk away`() {
        val real = realMap()
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                locOp("hauntedmine_dark_stairs_top", "Walk-down", near = CoordGrid(2746, 4436, 0), radius = 1)
                walksOut(real, level = 0, z = 4400..4700)
            }
        )
    }

    @Test
    fun GameTestState.`ivandis' tomb lets the player walk away outside`() {
        val real = realMap()
        runPlaythrough(
            playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyreque::class, InAidOfTheMyrequeTomb::class) {
                locOp("burgh_ivandis_tomb_exit", "Enter", near = CoordGrid(3491, 9877, 0), radius = 1)
                walksOut(real, level = 0, z = 9820..9850)
            }
        )
    }

    @Test
    fun GameTestState.`ivan's ambush lets the player walk away`() {
        val real = realMap()
        runPlaythrough(
            playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyreque::class, InAidOfTheMyrequeTrek::class) {
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                setVarbit("myreque_2_quest", InAidOfTheMyreque.MEMBERS_TOLD)
                talk("route_ivan_strom", at = CoordGrid(3507, 9840, 0))
                expectState(InAidOfTheMyreque.TREKKING)
                walksOut(real, level = 0, z = 3400..3500)
            }
        )
    }

    private fun GameTestState.realMap(): CollisionFlagMap = checkNotNull(realCollision()) { "no real map loaded" }

    /** The object moved the player to [level] and a z in [z] (so the click did work), and some tile [AWAY] off is in reach. */
    private fun PlaythroughBuilder.walksOut(real: CollisionFlagMap, level: Int, z: IntRange) {
        server("can walk away") { player ->
            val at = player.coords
            check(at.level == level && at.z in z) { "SETUP: at $at, not moved to z $z" }
            val routes = RouteFinding(real)
            val ring =
                (-AWAY..AWAY).flatMap { dx -> (-AWAY..AWAY).map { dz -> at.translate(dx, dz) } }
                    .filter { it.chebyshevDistance(at) == AWAY }
            val out =
                ring.firstOrNull {
                    val route = routes.findRoute(level = level, srcX = at.x, srcZ = at.z, destX = it.x, destZ = it.z, moveNear = false)
                    route.success && !route.alternative
                }
            check(out != null) { "shut in at $at: no way on foot to any tile $AWAY away" }
        }
    }

    private companion object {
        const val AWAY = 4
    }
}
