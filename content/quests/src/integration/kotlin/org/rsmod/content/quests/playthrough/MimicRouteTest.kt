package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.mimic.MimicScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The way to The Mimic on the real map with every live script (bosses specs/the_mimic.toml [arena]): from the street
 * outside Watson's house through its front door and up its stairs (strict walks, with their real clicks) to the strange
 * casket on the first floor; its Search lands in his room and brings him up at his spawn (on_entry); the player's blows
 * land on him; the keyhole's Exit leads back beside the casket, and the walk goes down and out again. Once the room is
 * empty he goes.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class MimicRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - up to the casket, in, blows on him, out by the keyhole and back down`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(STREET, teleport = true)
                server("combat stats 99, hitpoints 99, the boss as the Wiki has him, no prayer flicked") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                    for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
                        player.statMap.setBaseLevel(stat, 99.toByte())
                        player.statMap.setCurrentLevel(stat, 99.toByte())
                    }
                    with(checkNotNull(world)) {
                        player.setBaseLevel(stats.hitpoints, HELD_HP)
                        player.setCurrentLevel(stats.hitpoints, HELD_HP)
                    }
                }
                locOp(CASKET, "Search", near = CASKET_AT, radius = 0)
                expectNear(ROOM_LAND, radius = 0, walkable = true)
                server("one Mimic at his spawn, and the player's blows land on him") { player ->
                    val scope = checkNotNull(world)
                    val found = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).filter { it.type.internalName == MimicScript.MAIN }.toList()
                    check(found.size == 1 && found[0].coords == SPAWN) { "want one Mimic at $SPAWN, found ${found.map { it.coords }}" }
                    val boss = found[0]
                    val start = boss.hitpoints
                    with(scope) {
                        player.setCurrentLevel(stats.hitpoints, HELD_HP)
                        player.opNpc2(boss)
                    }
                    var t = 0
                    var resends = 0
                    while (boss.hitpoints >= start && t++ < FIGHT_TICKS) {
                        with(scope) {
                            player.setCurrentLevel(stats.hitpoints, HELD_HP)
                            // As a player clicks again once an attack ends (also after his step onto them).
                            if (player.interaction == null) {
                                resends++
                                player.opNpc2(boss)
                            }
                        }
                        scope.advance()
                    }
                    println("MIMIC-ROUTE-FIGHT $t ticks, attack sent again $resends times")
                    check(boss.hitpoints < start) {
                        "no blow of the player's hurt him in $FIGHT_TICKS ticks; he is at ${boss.coords} hp ${boss.hitpoints}, " +
                            "the player at ${player.coords} hp ${player.hitpoints}, interaction ${player.interaction}"
                    }
                    with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                }
                locOp(KEYHOLE, "Exit", near = KEYHOLE_AT, radius = 1)
                expectNear(OUT_LAND, radius = 0, walkable = true)
                standAt(STREET)
                server("the room empty, he is gone") { _ ->
                    val scope = checkNotNull(world)
                    var waited = 0
                    fun left() = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).filter { it.type.internalName == MimicScript.MAIN }.toList()
                    while (left().isNotEmpty() && waited++ < RESET_TICKS) scope.advance()
                    check(left().isEmpty()) { "he stayed after the room emptied: ${left().map { it.coords }}" }
                }
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private companion object {
        const val CASKET = "trail_mimic_enabler"
        const val KEYHOLE = "mimic_door_light"
        /** The cache's map: the casket on Watson's first floor, over his front door (1645,3569); the keyhole in the room. */
        val CASKET_AT = CoordGrid(1645, 3569, 1)
        val KEYHOLE_AT = CoordGrid(2719, 4311, 1)
        /** South of Watson's front door (the door at 1645,3569 on level 0), on the grass. */
        val STREET = CoordGrid(1645, 3567, 0)
        /** specs/the_mimic.toml [arena]: entry land, spawn (his south-west tile), exit land. */
        val ROOM_LAND = CoordGrid(2719, 4314, 1)
        val SPAWN = CoordGrid(2718, 4317, 1)
        val OUT_LAND = CoordGrid(1645, 3570, 1)
        const val FIGHT_TICKS = 60
        /** The arena's inside check (every 4 ticks) and its reset, with room. */
        const val RESET_TICKS = 12
        const val HELD_HP = 99
    }
}
