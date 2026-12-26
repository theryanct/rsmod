package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2FossilMap
import org.rsmod.map.CoordGrid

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

    @AfterEach
    fun resetMap() {
        Ds2FossilMap.testLayout = null
        DragonSlayerII.Ds2Release.open = false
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
                    standAt(BRUNDT.translate(0, -1), teleport = true)
                    // Every live script: his Lunar Diplomacy and Fremennik Trials talks are offered too, so the quest is picked first.
                    talk("viking_brundt_child", at = BRUNDT, options = listOf("Speak about Dragon Slayer II", "Ask about the dragonkin fortress."))
                    expectHeard("Go see Torfinn on the docks. He can take you to Ungael.")
                    expectVarbit("ds2_frem", Ds2Ungael.TALKED)

                    standAt(TORFINN.translate(0, -1), teleport = true)
                    talk("torfinn_no_travel", at = TORFINN, options = listOf("I'm ready."))
                    expectNear(Ds2Ungael.ARRIVAL, radius = 2)
                    // The kit before the chunks: inside he wakes and attacks at once.
                    setVarp("option_nodef", 1)
                    with(VorkathStrictRouteTest.KIT) { pack() }
                    give(VorkathStrictRouteTest.VENOM_CURE + "4", VorkathStrictRouteTest.VENOM_CURE_POTIONS)
                    give(VorkathStrictRouteTest.ANTIFIRE, VorkathStrictRouteTest.ANTIFIRES)
                    for ((rune, count) in VorkathStrictRouteTest.CRUMBLE_RUNES) give(rune, count)
                    setVarp("com_mode", VorkathStrictRouteTest.RAPID)
                    heldOp(VorkathStrictRouteTest.ANTIFIRE, "Drink")
                    locOp(VorkathStrictRouteTest.CHUNKS, "Climb-over", near = VorkathStrictRouteTest.CHUNKS_AT, radius = 0)
                    expectNear(Ds2Ungael.CRATER_LAND, radius = 0, walkable = true)
                    server("the quest's Vorkath, awake, killed as a player kills him") { _ ->
                        val fought = VorkathStrictRouteTest.fightQuestVorkath(checkNotNull(world), floor, crumble)
                        println("WON-FIGHT vorkath_quest: $fought; the kit of VorkathStrictRouteTest")
                    }
                    idle(10)
                    expectVarbit("ds2_frem", Ds2Ungael.DEFEATED)
                    locOp(VorkathStrictRouteTest.CHUNKS, "Climb-over", near = VorkathStrictRouteTest.CHUNKS_AT, radius = 0)
                    expectNear(VorkathStrictRouteTest.SAFE_LOGOUT, radius = 0, walkable = true)

                    // Past him, the laboratory: a note, then the lever, the door and the chest.
                    standAt(UNGAEL_LAB_DOOR.translate(0, -1), teleport = true)
                    locOp("ungael_lab_entrance", UNGAEL_ENTER, near = UNGAEL_LAB_DOOR)
                    expectNear(Ds2Ungael.LAB_IN, radius = 2)
                    standAt(CoordGrid(2254, 10466, 0), teleport = true)
                    locOp("ungael_lab_machine_notes", "Inspect", near = CoordGrid(2254, 10465, 0), radius = 1)
                    expectCarrying("ds2_ungael_notes_1")
                    standAt(CoordGrid(2260, 10463, 0), teleport = true)
                    locOp("ungael_lab_lever_off", "Pull", near = CoordGrid(2260, 10464, 0), radius = 1)
                    standAt(CoordGrid(2287, 10465, 0), teleport = true)
                    locOp("ungael_lab_door", "Open", near = CoordGrid(2288, 10465, 0), radius = 1)
                    standAt(CoordGrid(2292, 10465, 0), teleport = true)
                    locOp("ungael_lab_chest_open_quest", "Search", near = CoordGrid(2292, 10466, 0), radius = 1)
                    expectCarrying("dragonkin_key_frem")
                    expectCarrying("ancient_cavern_key")
                    expectVarbit("ds2_frem", Ds2Ungael.PIECE)
                    expectState(DragonSlayerII.KEYS + 1)
                }
            ) {
                world = this
            }
        }
    }
}
