package org.rsmod.content.bosses

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.fightcaves.FightCaveVarps
import org.rsmod.content.bosses.fightcaves.FightCavesScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The TzHaar Fight Cave (FightCavesScript; Wiki "TzHaar Fight Cave"): the wave table, entering
 * starts wave 1, clearing a wave brings the next, a Tz-Kek splits, a relog restarts the wave,
 * Jad's death gives the fire cape and 8,032 Tokkul, and death is safe with the Tokkul earned.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FightCavesTest {
    @Test
    fun `waves follow the wiki table`() {
        fun short(wave: Int) = FightCavesScript.composition(wave).map { it.removePrefix("tzhaar_fightcave_swarm_") }
        check(short(1) == listOf("1a")) { "1: ${short(1)}" }
        check(short(2) == listOf("1a", "1b")) { "2: ${short(2)}" }
        check(short(5) == listOf("2a", "1a", "1b")) { "5: ${short(5)}" }
        check(short(13) == listOf("3a", "2a", "2b")) { "13: ${short(13)}" }
        check(short(29) == listOf("4a", "3a", "3b")) { "29: ${short(29)}" }
        check(short(30) == listOf("4a", "4b")) { "30: ${short(30)}" }
        check(short(61) == listOf("5a", "4a", "4b")) { "61: ${short(61)}" }
        check(short(62) == listOf("5a", "5b")) { "62: ${short(62)}" }
        check(short(63) == listOf("boss")) { "63: ${short(63)}" }
    }

    @Test
    fun GameTestState.`entering starts wave 1 and clearing it brings wave 2`() =
        runGameTest(*SCRIPTS) {
            enter()
            val first = awaitWave(1)
            check(first.map { it.type.internalName } == listOf("tzhaar_fightcave_swarm_1a")) { "wave 1: ${names(first)}" }
            killAll(first)
            val second = awaitWave(2)
            check(second.size == 2 && second.all { it.type.internalName!!.startsWith("tzhaar_fightcave_swarm_1") }) {
                "wave 2: ${names(second)}"
            }
        }

    @Test
    fun GameTestState.`a tz-kek splits in two when it dies`() =
        runGameTest(*SCRIPTS) {
            enter()
            setWave(3)
            val kek = awaitWave(3)
            check(names(kek) == listOf("tzhaar_fightcave_swarm_2a")) { "wave 3: ${names(kek)}" }
            killAll(kek)
            advanceUntil({ caveNpcs().count { it.type.internalName == "tzhaar_fightcave_swarm_2spawn" } == 2 }, timeoutTicks = 12) {
                "no split: ${names(caveNpcs())}"
            }
            check(wave() == 3) { "the wave moved on before the small ones died (wave ${wave()})" }
        }

    @Test
    fun GameTestState.`a relog restarts the wave in the middle of the cave`() =
        runGameTest(*SCRIPTS) {
            enter()
            setWave(4)
            awaitWave(4)
            relog()
            check(caveNpcs().isEmpty()) { "monsters left after logout: ${names(caveNpcs())}" }
            check(player.coords.chebyshevDistance(CENTRE) <= 8) { "logged in at ${player.coords}" }
            val again = awaitWave(4)
            check(names(again) == listOf("tzhaar_fightcave_swarm_2a", "tzhaar_fightcave_swarm_1a")) { "wave 4 again: ${names(again)}" }
        }

    @Test
    fun GameTestState.`killing jad gives the fire cape and 8032 tokkul outside`() =
        runGameTest(*SCRIPTS) {
            enter()
            setWave(63)
            val jad = awaitWave(63)
            check(names(jad) == listOf("tzhaar_fightcave_swarm_boss")) { "wave 63: ${names(jad)}" }
            killAll(jad)
            advanceUntil({ wave() == 0 && !inCave(player.coords) }, timeoutTicks = 20) { "no reward: at ${player.coords}, wave ${wave()}" }
            check(player.count(obj("tzhaar_cape_fire")) == 1) { "no fire cape" }
            check(player.count(obj("tzhaar_token")) == 8_032) { "tokkul ${player.count(obj("tzhaar_token"))}" }
            check(caveNpcs().isEmpty()) { "left behind: ${names(caveNpcs())}" }
        }

    @Test
    fun GameTestState.`dying is safe and pays the tokkul for the waves cleared`() =
        runGameTest(*SCRIPTS) {
            enter()
            setWave(11)
            awaitWave(11)
            player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
            // Death sequence (~6 ticks), then the reward queue.
            advanceUntil({ player.count(obj("tzhaar_token")) > 0 }, timeoutTicks = 30) { "no tokkul after death; at ${player.coords}" }
            check(!inCave(player.coords)) { "still in the cave at ${player.coords}" }
            // 10 waves cleared: 10 x 11.
            check(player.count(obj("tzhaar_token")) == 110) { "tokkul ${player.count(obj("tzhaar_token"))}" }
            check(wave() == 0) { "state left: wave ${wave()}" }
            check(caveNpcs().isEmpty()) { "left behind: ${names(caveNpcs())}" }
        }

    /* Helpers */

    private fun GameTestScope.enter() {
        for (x in 2360..2440 step 8) for (z in 5048..5128 step 8) allocZoneCollision(CoordGrid(x, z, 0))
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(ENTRANCE.translate(dx, dz))
        val type = findLocTypes { it.internalName == "tzhaar_fightcave_wall_entrance" }.first()
        val loc = placeMapLoc(ENTRANCE, type)
        // South of the loc's footprint (placeMapLoc adds its collision).
        player.placeAt(ENTRANCE.translate(0, -1))
        when (type.op.indexOfFirst { it.equals("Enter", ignoreCase = true) } + 1) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            else -> player.opLoc5(loc)
        }
        advanceUntil({ inCave(player.coords) }, timeoutTicks = 15) { "did not enter: at ${player.coords}, ops ${type.op.toList()}" }
    }

    private fun GameTestScope.wave(): Int = player.vars[FightCaveVarps.state] and 0x7f

    /** Before the first wave spawns: start at [wave] instead (rotation kept). */
    private fun GameTestScope.setWave(wave: Int) {
        val state = player.vars[FightCaveVarps.state]
        player.setVarp(FightCaveVarps.state, (state and 0x7f.inv()) or wave)
    }

    private fun GameTestScope.awaitWave(wave: Int): List<Npc> {
        val expected = FightCavesScript.composition(wave).size
        advanceUntil({ wave() == wave && caveNpcs().size == expected }, timeoutTicks = 20) {
            "wave $wave not spawned: state wave ${wave()}, npcs ${names(caveNpcs())}"
        }
        return caveNpcs()
    }

    private fun GameTestScope.killAll(npcs: List<Npc>) {
        for (npc in npcs) npc.queueHit(player, 1, HitType.Melee, npc.hitpoints)
    }

    private fun GameTestScope.caveNpcs(): List<Npc> {
        val out = ArrayList<Npc>()
        for (x in 2368..2431) for (z in 5056..5119) {
            out += npcRepo.findAll(CoordGrid(x, z, 0)).filter { it.type.internalName?.startsWith("tzhaar_fightcave_swarm") == true }
        }
        return out.sortedByDescending { it.type.internalName }.sortedBy { order(it) }
    }

    /** Highest monster first, as the script spawns them. */
    private fun order(npc: Npc): Int =
        when {
            npc.type.internalName!!.endsWith("boss") -> 0
            else -> 9 - (npc.type.internalName!!.removePrefix("tzhaar_fightcave_swarm_").first().digitToIntOrNull() ?: 9)
        }

    private fun names(npcs: List<Npc>): List<String?> = npcs.map { it.type.internalName }

    private fun GameTestScope.obj(name: String) = objTypes.values.first { it.internalName == name }

    private fun inCave(c: CoordGrid): Boolean = FightCavesScript.inCave(c)

    private companion object {
        val ENTRANCE = CoordGrid(2437, 5166, 0)
        val CENTRE = CoordGrid(2400, 5088, 0)

        /** No npc combat: the monsters stand still, the tests deal every hit. */
        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PlayerDeathScript::class,
                FightCavesScript::class,
            )
    }
}
