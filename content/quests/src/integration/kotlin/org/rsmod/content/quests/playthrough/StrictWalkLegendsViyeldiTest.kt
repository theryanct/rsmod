package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.doors.DoorScript
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.legends.LegendsQuest
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.map.CoordGrid

/**
 * Legends' Quest strict step 172 (run 52148031609): from the Viyeldi caves' rope landing the walker found no route to San
 * Tojalon. It crossed a rocky ledge (Climb-over, LegendsQuest.crossPath) into a pocket at 2376,4717 and had no way on.
 * This walks it in strict mode from where the rope puts the player. PROBE output: every loc near the landing (VIYELDI-LOCS).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkLegendsViyeldiTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - from the viyeldi rope landing to san tojalon`() {
        var world: org.rsmod.api.testing.scope.GameTestScope? = null
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(LEGENDS_QUEST, LegendsQuest::class, TempSpawnsScript::class, DoorScript::class) {
                setLevel("agility", 50)
                setLevel("hitpoints", 99)
                forceState(LegendsQuest.IN_VIYELDI)
                standAt(LegendsQuest.VIYELDI_LANDING, teleport = true)
                server("the locs near the landing") { player ->
                    val scope = checkNotNull(world)
                    val seen = HashSet<String>()
                    for (dx in -24..24 step 8) for (dz in -24..24 step 8) {
                        for (loc in scope.findLocs(LegendsQuest.VIYELDI_LANDING.translate(dx, dz))) {
                            val key = "${loc.id}@${loc.coords}"
                            if (!seen.add(key)) continue
                            val type = scope.locTypes[loc]
                            val ops = type.op.filterNotNull().filter { it.isNotBlank() }
                            if (ops.isEmpty()) continue
                            println("VIYELDI-LOCS ${loc.id} ${type.internalName} at ${loc.coords.x},${loc.coords.z} size ${type.width}x${type.length} shape ${loc.shape} angle ${loc.angle} ops $ops")
                        }
                    }
                    println("VIYELDI-LOCS player at ${player.coords.x},${player.coords.z}")
                }
                preloadZone(GRID_CENTRE, radius = 24)
                server("the walkable grid") { player ->
                    val flags = collision
                    val blocked = org.rsmod.routefinder.flag.CollisionFlag.LOC or org.rsmod.routefinder.flag.CollisionFlag.BLOCK_WALK
                    for (z in GRID_CENTRE.z + 20 downTo GRID_CENTRE.z - 16) {
                        val row = StringBuilder()
                        for (x in GRID_CENTRE.x - 22..GRID_CENTRE.x + 22) {
                            row.append(
                                when {
                                    x == player.coords.x && z == player.coords.z -> 'P'
                                    !flags.isZoneAllocated(x, z, 0) -> ' '
                                    (flags[x, z, 0] and blocked) != 0 -> '#'
                                    else -> '.'
                                }
                            )
                        }
                        println("VIYELDI-GRID $z $row")
                    }
                    println("VIYELDI-GRID x from ${GRID_CENTRE.x - 22}")
                }
                standAt(SAN_TOJALON_SIDE)
                expectNear(SAN_TOJALON_SIDE, radius = 2)
            }
        ) {
            world = this
        }
    }

    private companion object {
        /** LegendsQuestPlaythroughTest WARRIORS: San Tojalon's spawn 2393,4713, the floor's tile beside him. */
        val SAN_TOJALON_SIDE = CoordGrid(2392, 4712, 0)
        val GRID_CENTRE = CoordGrid(2386, 4714, 0)
    }
}
