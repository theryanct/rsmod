package org.rsmod.content.bosses

import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * One kill of a God Wars general, as GraardorFightTest and ZilyanaFightTest check theirs: [fighters] attack until he falls
 * (their hitpoints back to full each tick: food), his death plays out, his always-drop [always] is on his chamber's floor
 * (noted or not: test players have "Noted combat drops" on, PlayerFeatures.NotedDrops), and he is back on [spawn] at full
 * hitpoints after [respawn] ticks (each general's Wiki infobox: 150) and no more than 2 later (not sourced, as theirs).
 */
internal object GodWarsKills {
    fun GameTestScope.killOnce(
        objRepo: ObjRepository,
        boss: Npc,
        fighters: List<Player>,
        kill: Int,
        spawn: CoordGrid,
        roomX: IntRange,
        roomZ: IntRange,
        always: String,
        respawn: Int,
    ): String {
        check(boss.isVisible && boss.hitpoints == boss.baseHitpointsLvl) { "kill $kill: he starts with ${boss.hitpoints}/${boss.baseHitpointsLvl}" }
        val names = setOf(always, "cert_$always")
        // How many there are, not how many piles: noted drops stack, so a second kill's noted drop joins the first pile
        // (focused 52392387943: kill 2 saw 1 pile, 1 before, for all four generals).
        fun count(): Int = roomX.sumOf { x -> roomZ.sumOf { z -> objRepo.findAll(CoordGrid(x, z, spawn.level)).filter { objTypes[it].internalName in names }.sumOf { it.count } } }
        val before = count()
        var ticks = 0
        while (boss.isVisible && boss.hitpoints > 0) {
            check(ticks < KILL_TIMEOUT) { "kill $kill: not dead after $ticks ticks, ${boss.hitpoints} left" }
            for (p in fighters) {
                p.setCurrentLevel(stats.hitpoints, p.baseHitpointsLvl)
                if (ticks % REENGAGE == 0) p.opNpc2(boss)
            }
            advance(ticks = 1)
            ticks++
        }
        check(boss.hitpoints <= 0) { "kill $kill: the fight ended with him alive (${boss.hitpoints})" }
        advanceUntil({ !boss.isVisible }, timeoutTicks = DEATH_TICKS) { "kill $kill: his death didn't end" }
        check(count() > before) { "kill $kill: no new $always in his chamber (${count()}, $before before)" }
        var gone = 0
        while (!boss.isVisible) {
            check(gone <= respawn + SLACK) { "kill $kill: not back $gone ticks after his death" }
            advance(ticks = 1)
            gone++
        }
        check(gone >= respawn) { "kill $kill: back after $gone ticks, under $respawn" }
        check(boss.coords == spawn && boss.hitpoints == boss.baseHitpointsLvl) {
            "kill $kill: back at ${boss.coords} with ${boss.hitpoints}, not $spawn at full"
        }
        return "kill $kill: $ticks ticks, back after $gone ticks"
    }

    private const val KILL_TIMEOUT = 1500
    private const val REENGAGE = 4
    private const val DEATH_TICKS = 20
    /** Not sourced: as GraardorFightTest's SLACK. */
    private const val SLACK = 2
}
