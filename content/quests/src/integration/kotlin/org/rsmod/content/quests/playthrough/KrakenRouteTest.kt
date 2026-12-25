package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The Kraken's room on the real map with every live script (bosses specs/kraken.toml [arena]): from the cove, where
 * his room's exit lands, the crevice's Enter lands in his room and the arena spawns him (on_entry) with his four
 * tentacles. Earth Wave by hand, from where the player walks to (the spell's range): each small whirlpool raises its
 * tentacle, then the large one raises him, and a cast hurts him. The crevice's Use leads back out to the cove.
 * Not walked: the cove's own cave from the surface (its entrance and exit locs have no transport rows yet).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class KrakenRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - into his room by the crevice, his tentacles and him raised by spells, and back out`() {
        PlaythroughMode.strict = true
        val earthWave = cacheTypes.components.values.first { it.internalName == EARTH_WAVE }
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(COVE_LAND, teleport = true)
                server("magic 99, slayer 87, hitpoints 99, Earth Wave's runes, Auto Retaliate off") { player ->
                    with(checkNotNull(world)) {
                        for (stat in listOf(stats.magic, stats.hitpoints)) {
                            player.setBaseLevel(stat, 99)
                            player.setCurrentLevel(stat, 99)
                        }
                        // Wiki: Slayer 87 to hurt him or his tentacles.
                        player.setBaseLevel(stats.slayer, SLAYER_LEVEL)
                        player.setCurrentLevel(stats.slayer, SLAYER_LEVEL)
                        player.setVarp(varps.option_nodef, 1)
                        for ((slot, rune) in listOf("earthrune", "airrune", "bloodrune").withIndex()) {
                            player.inv[slot] = InvObj(objTypes.values.first { it.internalName == rune }, RUNES)
                        }
                    }
                }
                locOp(ENTRANCE, "Enter", near = ENTRANCE_AT, radius = 1)
                expectNear(ROOM_LAND, radius = 0, walkable = true)
                server("each tentacle, then he, rises to a spell; then a spell hurts him") { player ->
                    val scope = checkNotNull(world)
                    val near = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).toList()
                    val krakens = near.filter { it.type.internalName == KRAKEN }
                    check(krakens.size == 1 && krakens[0].coords == SPAWN) { "want one Kraken at $SPAWN, found ${krakens.map { it.coords }}" }
                    val kraken = krakens[0]
                    val tentacles = near.filter { it.type.internalName == TENTACLE && it.hitpoints > 0 }
                    check(tentacles.size == 4) { "want 4 tentacles, found ${tentacles.map { it.coords }}" }
                    var ticks = 0
                    var casts = 0
                    fun castUntil(target: Npc, what: String, done: () -> Boolean) {
                        var t = 0
                        while (!done() && t++ < CAST_TICKS) {
                            with(scope) {
                                player.setCurrentLevel(stats.hitpoints, HELD_HP)
                                if (player.interaction == null) {
                                    casts++
                                    player.castOnNpc(target, earthWave)
                                }
                            }
                            scope.advance()
                            ticks++
                        }
                        check(done()) {
                            "$what: not in $CAST_TICKS ticks; ${target.type.internalName} at ${target.coords} shown " +
                                "${target.transmog?.internalName}; the player at ${player.coords}, interaction ${player.interaction}"
                        }
                    }
                    for (tentacle in tentacles) castUntil(tentacle, "tentacle at ${tentacle.coords} rose") { tentacle.transmog == null }
                    castUntil(kraken, "he rose") { kraken.transmog == null }
                    val start = kraken.hitpoints
                    castUntil(kraken, "a spell hurt him") { kraken.hitpoints < start }
                    println("KRAKEN-ROUTE-FIGHT $ticks ticks, $casts casts, the player at ${player.coords}")
                    with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                }
                locOp(EXIT, "Use", near = EXIT_AT, radius = 1)
                expectNear(COVE_LAND, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private companion object {
        const val ENTRANCE = "slayer_cave_kraken_boss_entrance"
        const val EXIT = "slayer_cave_kraken_boss_exit"
        const val KRAKEN = "slayer_kraken_boss"
        const val TENTACLE = "slayer_kraken_boss_tentacle"
        const val EARTH_WAVE = "magic_spellbook:earth_wave"
        /** specs/kraken.toml [arena]: the crevice (2280,10017, its tile's south edge) and the room's exit (2280,10021). */
        val ENTRANCE_AT = CoordGrid(2280, 10017, 0)
        val EXIT_AT = CoordGrid(2280, 10021, 0)
        /** specs/kraken.toml [arena]: entry land, exit land (in the cove), his spawn. */
        val ROOM_LAND = CoordGrid(2280, 10022, 0)
        val COVE_LAND = CoordGrid(2280, 10016, 0)
        val SPAWN = CoordGrid(2278, 10034, 0)
        const val SLAYER_LEVEL = 87
        const val RUNES = 500
        /** A cast every 5 ticks, the walk to range and the projectile: one target well within this. */
        const val CAST_TICKS = 40
        /** Held each tick: the tentacles' hits (2 at most) and his (28) never matter. */
        const val HELD_HP = 99
    }
}
