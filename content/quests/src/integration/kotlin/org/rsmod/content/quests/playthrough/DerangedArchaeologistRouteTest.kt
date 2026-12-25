package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.StepValidator

/**
 * The Deranged archaeologist's lair on the real map with every live script (bosses specs/deranged_archaeologist.toml
 * [arena]): from where the Sticky Swamp mushtree lands (travel/mushtrees MyceliumNetwork) the player walks south through
 * the Tar Swamp to the decaying trunk, whose Climb lands inside his lair; the world's own Deranged archaeologist (the
 * boss module's spawns.toml) takes the player's blows; the trunk's Climb leads back out. Every move is a real click or a
 * strict walk. Also, from the real map's collision: every tile a player can walk to from his spawn without the trunk is
 * in the spec's arena box, and the outside landing is not one of them (the lair is closed but for the trunk). Prints
 * DERANGED-LAIR: the walkable tiles' box as found.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class DerangedArchaeologistRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - through the swamp and over the trunk, a fight with the world's archaeologist, and back out`() {
        PlaythroughMode.strict = true
        assertTrue(WorldNpcSpawns.all.any { it.npc == BOSS && it.coords == SPAWN }, "no world spawn of $BOSS at $SPAWN")
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(MUSHTREE_LAND, teleport = true)
                server("combat stats 99, hitpoints 99") { player ->
                    for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
                        player.statMap.setBaseLevel(stat, 99.toByte())
                        player.statMap.setCurrentLevel(stat, 99.toByte())
                    }
                    with(checkNotNull(world)) {
                        player.setBaseLevel(stats.hitpoints, HELD_HP)
                        player.setCurrentLevel(stats.hitpoints, HELD_HP)
                    }
                }
                locOp(TRUNK, "Climb", near = TRUNK_AT, radius = 0)
                expectNear(LAIR_LAND, radius = 0, walkable = true)
                worldNpc(BOSS, SPAWN)
                expectNpc(BOSS, near = SPAWN, radius = 0)
                server("the player's blows land on the one Deranged archaeologist at his spawn") { player ->
                    val scope = checkNotNull(world)
                    val found = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 3).filter { it.type.internalName == BOSS }.toList()
                    check(found.size == 1 && found[0].coords == SPAWN) { "want one archaeologist at $SPAWN, found ${found.map { it.coords }}" }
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
                            if (player.interaction == null) {
                                resends++
                                player.opNpc2(boss)
                            }
                        }
                        scope.advance()
                    }
                    println("DERANGED-ROUTE-FIGHT $t ticks, attack sent again $resends times")
                    check(boss.hitpoints < start) {
                        "no blow of the player's hurt him in $FIGHT_TICKS ticks; he is at ${boss.coords} hp ${boss.hitpoints}, " +
                            "the player at ${player.coords} hp ${player.hitpoints}, interaction ${player.interaction}"
                    }
                    check(resends <= MAX_RESENDS) { "the attack was sent again $resends times (at most $MAX_RESENDS)" }
                    with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                }
                locOp(TRUNK, "Climb", near = TRUNK_AT, radius = 0)
                expectNear(OUT_LAND, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    @Test
    fun GameTestState.`the lair is closed but for the trunk, and inside the spec's arena box`() {
        runBotScope { _, _, real ->
            val flags = checkNotNull(real) { "no real collision loaded" }
            val steps = StepValidator(flags)
            val seen = hashSetOf(SPAWN)
            val queue = ArrayDeque(listOf(SPAWN))
            while (queue.isNotEmpty() && seen.size < MAX_TILES) {
                val at = queue.removeFirst()
                for ((dx, dz) in CARDINALS) {
                    val next = at.translate(dx, dz)
                    if (next in seen || !flags.isZoneAllocated(next.x, next.z, next.level)) continue
                    if (!steps.canTravel(at.level, at.x, at.z, dx, dz)) continue
                    seen += next
                    queue += next
                }
            }
            val xs = seen.map { it.x }
            val zs = seen.map { it.z }
            println("DERANGED-LAIR ${seen.size} tiles, x ${xs.min()}..${xs.max()}, z ${zs.min()}..${zs.max()}; in it: lair land ${LAIR_LAND in seen}, out land ${OUT_LAND in seen}")
            assertTrue(seen.size < MAX_TILES) { "${seen.size} tiles walkable from his spawn: the lair is open to the swamp" }
            assertTrue(LAIR_LAND in seen) { "the trunk's inside landing $LAIR_LAND isn't walkable from his spawn" }
            assertTrue(OUT_LAND !in seen) { "the trunk's outside landing $OUT_LAND is walkable from his spawn without the trunk" }
            val outside = seen.filter { it.x !in AREA_X || it.z !in AREA_Z }
            assertTrue(outside.isEmpty()) { "${outside.size} walkable tiles outside the arena box $AREA_X x $AREA_Z: ${outside.take(10)}" }
        }
    }

    private companion object {
        const val TRUNK = "fossil_flora_swamp_fallen_trunk"
        const val BOSS = "fossil_crazy_archaeologist"
        /** The trunk's one placement (cache: 1x2, rotation 3). */
        val TRUNK_AT = CoordGrid(3682, 3716, 0)
        /** travel/mushtrees MyceliumNetwork: where "3. Sticky Swamp" lands. */
        val MUSHTREE_LAND = CoordGrid(3676, 3755, 0)
        /** specs/deranged_archaeologist.toml [arena]: entry land, exit land (also safe_logout), his spawn, the box. */
        val LAIR_LAND = CoordGrid(3682, 3715, 0)
        val OUT_LAND = CoordGrid(3682, 3717, 0)
        val SPAWN = CoordGrid(3683, 3706, 0)
        val AREA_X = 3670..3696
        val AREA_Z = 3694..3715
        val CARDINALS = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
        /** Far more than the arena box holds (27 x 22): reaching it means the lair is open. */
        const val MAX_TILES = 2000
        const val FIGHT_TICKS = 60
        const val MAX_RESENDS = 3
        const val HELD_HP = 99
    }
}
