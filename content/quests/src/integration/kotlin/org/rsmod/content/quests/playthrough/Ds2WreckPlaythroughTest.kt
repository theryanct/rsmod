package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.dragonslayer2.Ds2Voyage
import org.rsmod.content.quests.dragonslayer2.Ds2VoyageHooks
import org.rsmod.map.zone.ZoneKey

/**
 * Dragon Slayer II's wreck and the battle past it (180 on), strict (every live script), on the real map: the way back
 * to land (Brundt's Escape on the wreck) and the squares the battle uses, static and used by nothing else.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2WreckPlaythroughTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = false
        PlaythroughMode.reset()
    }

    /**
     * Brundt's Escape on the wreck: "No" and a confirmation closed early leave the player on the wreck; "Yes" puts
     * them at Torfinn's dock with the stage kept, and Torfinn takes them back to the wreck. A relog on the wreck keeps
     * Brundt there.
     */
    @Test
    fun GameTestState.`dragon slayer ii brundt's escape takes the player from the wreck to rellekka (stage set by hand)`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2VoyagePlaythroughTest.VOYAGE_SCRIPTS) {
                onTheWreck()
                expectNpc(BRUNDT, near = Ds2VoyageHooks.WRECK_BRUNDT, radius = 1)
                npcOp(BRUNDT, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_NO), at = Ds2VoyageHooks.WRECK_BRUNDT)
                expectNear(Ds2VoyageHooks.WRECK, radius = NEAR_BRUNDT)
                expectState(Ds2Voyage.WRECKED)
                npcOp(BRUNDT, "Escape", at = Ds2VoyageHooks.WRECK_BRUNDT, closeAt = CloseAt.AfterPages(0))
                expectNear(Ds2VoyageHooks.WRECK, radius = NEAR_BRUNDT)
                expectState(Ds2Voyage.WRECKED)
                relogHere()
                expectNpc(BRUNDT, near = Ds2VoyageHooks.WRECK_BRUNDT, radius = 1)
                npcOp(BRUNDT, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2VoyageHooks.WRECK_BRUNDT)
                expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                expectState(Ds2Voyage.WRECKED)
                standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
                talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
                expectNear(Ds2VoyageHooks.WRECK, radius = 0)
                expectState(Ds2Voyage.WRECKED)
            }
        )
    }

    /**
     * The battle's squares (the wrecks, Varrock's grand ship and Galvek's, x 1600-1727, z 5632-5759) are the map's own:
     * loaded, the wreck's tile and Brundt's walkable, and no npc in them but the quest's Brundt (nothing else uses them).
     */
    @Test
    fun GameTestState.`dragon slayer ii the battle's squares are static and used by nothing else`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2VoyagePlaythroughTest.VOYAGE_SCRIPTS) {
                onTheWreck()
                server("only the quest's Brundt in the battle's squares") { _ ->
                    val scope = checkNotNull(world)
                    val found = ArrayList<String>()
                    for (level in 0..3) for (x in SQUARES_X step ZONE) for (z in SQUARES_Z step ZONE) {
                        for (npc in scope.npcRepo.findAll(ZoneKey.from(org.rsmod.map.CoordGrid(x, z, level)))) {
                            if (npc.type.internalName != BRUNDT) found += "${npc.type.internalName}@${npc.coords}"
                        }
                    }
                    check(found.isEmpty()) { "npcs in the battle's squares: $found" }
                }
            }
        ) {
            world = this
        }
    }

    private fun PlaythroughBuilder.onTheWreck() {
        with(DragonSlayerIIPlaythroughTest) { requirements() }
        setVarbit("ds2", Ds2Voyage.WRECKED)
        setVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
        standAt(Ds2VoyageHooks.WRECK, teleport = true)
        expectNear(Ds2VoyageHooks.WRECK, radius = 0, walkable = true)
    }

    companion object {
        const val BRUNDT = "ds2_fleet_brundt"
        /** The player walks up to Brundt for his op, so stays this close to the wreck's tile. */
        const val NEAR_BRUNDT = 4
        const val ZONE = 8
        val SQUARES_X = 1600..1727
        val SQUARES_Z = 5632..5759
    }
}
