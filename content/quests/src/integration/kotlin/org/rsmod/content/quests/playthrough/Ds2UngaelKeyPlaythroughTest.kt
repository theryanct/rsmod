package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.vorkath.VorkathScript
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2FossilMap
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.playthrough.Ds2Chapters.NORTH_CHUNKS
import org.rsmod.content.quests.playthrough.Ds2Chapters.NORTH_CHUNKS_AT
import org.rsmod.content.quests.playthrough.Ds2Chapters.NORTH_LAND
import org.rsmod.content.quests.playthrough.Ds2Chapters.NORTH_OUT
import org.rsmod.content.quests.playthrough.Ds2Chapters.brundtToUngael
import org.rsmod.content.quests.playthrough.Ds2Chapters.climbNorth
import org.rsmod.content.quests.playthrough.Ds2Chapters.questVorkath
import org.rsmod.content.quests.playthrough.Ds2Chapters.ungaelLab
import org.rsmod.content.quests.playthrough.VorkathStrictRouteTest.Companion.climbIn
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * Dragon Slayer II's Fremennik key piece, strict (every live script): its own class and sweeps row, apart from
 * DragonSlayerIIPlaythroughTest's chapters, whose helpers and tiles it uses.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2UngaelKeyPlaythroughTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    /** The release flag as this test found it (read before @BeforeEach): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun resetMap() {
        Ds2FossilMap.testLayout = null
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
    }

    /**
     * The Fremennik key piece: Brundt, Torfinn's trip, the quest's Vorkath fought for real in his crater (strict: every live
     * script, the boss's crater and its fight), then the laboratory. The kit (VorkathStrictRouteTest's: Wiki
     * "Vorkath/Strategies") is packed before the chunks; inside he is on the player at once.
     */
    @Test
    fun GameTestState.`dragon slayer ii ungael key piece`() {
        with(DragonSlayerIIPlaythroughTest) {
            PlaythroughMode.strict = true
            var world: GameTestScope? = null
            val floor = VorkathStrictRouteTest.walkableFloor(checkNotNull(realCollision()) { "no real collision loaded" })
            val crumble = cacheTypes.components.values.first { it.internalName == VorkathStrictRouteTest.Dodge.CRUMBLE_UNDEAD }
            runPlaythrough(
                playthrough(DRAGON_SLAYER_II, *UNGAEL_SCRIPTS, VorkathMultiwayScript::class) {
                    requirements()
                    setVarbit("ds2", DragonSlayerII.KEYS)
                    setLevel("hitpoints", 99)
                    brundtToUngael(staged = true)
                    questVorkath({ checkNotNull(world) }, floor, crumble, staged = true)
                    ungaelLab(staged = true)
                }
            ) {
                world = this
            }
        }
    }

    /**
     * The crater's north ice chunks on foot (strict), past the quest's Vorkath: from Ungael's landing over the south
     * chunks, across his crater (his own, asleep) and out over the north ones; into the laboratory and out; back in over
     * the north chunks while another player fights the quest's Vorkath (refused with the line the south chunks give,
     * the player left on the lab side's tile); then, the crater free, in from the north, across, out over the south
     * chunks and home by the boat.
     */
    @Test
    fun GameTestState.`dragon slayer ii the crater's north ice chunks both ways, and closed while the quest's vorkath fights another`() {
        with(DragonSlayerIIPlaythroughTest) {
            PlaythroughMode.strict = true
            var world: GameTestScope? = null
            var fighter: Player? = null
            runPlaythrough(
                playthrough(DRAGON_SLAYER_II, *UNGAEL_SCRIPTS, VorkathMultiwayScript::class) {
                    requirements()
                    setVarbit("ds2", DragonSlayerII.KEYS)
                    setVarbit("ds2_frem", Ds2Ungael.PIECE)
                    setLevel("hitpoints", 99)
                    standAt(Ds2Ungael.ARRIVAL, teleport = true)
                    climbIn()
                    standAt(NORTH_LAND)
                    climbNorth(out = true)
                    standAt(Ds2Ungael.LAB_OUT)
                    locOp("ungael_lab_entrance", "Enter", near = LAB_ENTRANCE_AT, radius = 0)
                    expectNear(Ds2Ungael.LAB_IN, radius = 2)
                    locOp("ungael_lab_exit", "Enter", near = LAB_EXIT_AT, radius = 0)
                    expectNear(Ds2Ungael.LAB_OUT, radius = 0, walkable = true)
                    server("another player over the south chunks, the quest's Vorkath awake on them") { _ ->
                        val scope = checkNotNull(world)
                        fighter = questFighter(scope)
                    }
                    locOp(NORTH_CHUNKS, "Climb-over", near = NORTH_CHUNKS_AT, radius = 0)
                    // A game message (Ds2Ungael.enterCrater's mes), not a chat page.
                    expectMessage(Ds2Ungael.CRATER_TAKEN)
                    expectNear(NORTH_OUT, radius = 1, walkable = true)
                    server("the other player out of the crater, the quest's Vorkath gone") { _ ->
                        val scope = checkNotNull(world)
                        val other = checkNotNull(fighter)
                        with(scope) { other.teleport(AWAY) }
                        var t = 0
                        while (questVorkathUp(scope) && t++ < GONE_TICKS) scope.advance()
                        check(!questVorkathUp(scope)) { "the quest's Vorkath stayed after the other player left" }
                    }
                    climbNorth(out = false)
                    standAt(VorkathStrictRouteTest.ENTRY_LAND)
                    locOp(VorkathStrictRouteTest.CHUNKS, "Climb-over", near = VorkathStrictRouteTest.CHUNKS_AT, radius = 0)
                    expectNear(VorkathStrictRouteTest.SAFE_LOGOUT, radius = 0, walkable = true)
                    locOp(VorkathStrictRouteTest.BOAT, "Travel", near = VorkathStrictRouteTest.BOAT_AT, radius = 2)
                    expectNear(VorkathStrictRouteTest.RELLEKKA, radius = 2, walkable = true)
                }
            ) {
                world = this
            }
        }
    }

    /**
     * Another player at the quest's fight (Brundt's word given, Vorkath not yet beaten) over the south chunks from their
     * outside: the crater's claim puts them in and wakes the quest's Vorkath on them.
     */
    private fun GameTestState.questFighter(scope: GameTestScope): Player =
        with(scope) {
            val other = registerPlayer(coords = VorkathStrictRouteTest.SAFE_LOGOUT)
            for ((name, value) in listOf("ds2" to DragonSlayerII.KEYS, "ds2_frem" to Ds2Ungael.TALKED)) {
                VarPlayerIntMapSetter.set(other, cacheTypes.varbits.values.first { it.internalName == name }, value)
            }
            other.setBaseLevel(stats.hitpoints, BASE_HP)
            other.setCurrentLevel(stats.hitpoints, FIGHTER_HP)
            val info = findLocs(VorkathStrictRouteTest.CHUNKS_AT).first { locTypes[it].internalName == VorkathStrictRouteTest.CHUNKS }
            other.opLoc1(BoundLocInfo(info, locTypes[info]))
            var t = 0
            while (!questVorkathUp(scope) && t++ < GONE_TICKS) advance()
            check(questVorkathUp(scope) && other.coords == Ds2Ungael.CRATER_LAND) { "the other player's quest fight didn't start: at ${other.coords}" }
            other
        }

    private fun questVorkathUp(scope: GameTestScope): Boolean =
        scope.npcRepo.findAll(ZoneKey.from(VorkathStrictRouteTest.SPAWN), 2).any { it.type.internalName == VorkathScript.QUEST_MAIN && it.isSlotAssigned }

    private companion object {
        /** Ungael's lab: the cave entrance (3x3) and the way out inside (3x2), their south-west tiles in the map. */
        val LAB_ENTRANCE_AT = CoordGrid(2248, 4077, 0)
        val LAB_EXIT_AT = CoordGrid(2257, 10481, 0)
        /** The other player's base Hitpoints: a real level, no more than 99. */
        const val BASE_HP = 99
        /** The other player's current Hitpoints, a boost over [BASE_HP]: the quest's Vorkath's few ticks on them can't kill. */
        const val FIGHTER_HP = 250
        const val GONE_TICKS = 30
        /** Where the other player goes once done: off the island (Rellekka's docks), clear of the main player's way. */
        val AWAY = CoordGrid(2644, 3700, 0)
    }
}
