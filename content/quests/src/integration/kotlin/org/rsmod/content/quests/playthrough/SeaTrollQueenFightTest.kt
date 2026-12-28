package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.onesmallfavour.OsfItems
import org.rsmod.content.quests.swansong.SwanArmy
import org.rsmod.content.quests.swansong.SwanBoat
import org.rsmod.content.quests.swansong.SwanColony
import org.rsmod.content.quests.swansong.SwanSong
import org.rsmod.content.skills.herblore.Herblore

/**
 * The Sea Troll Queen beaten in a real fight ([RealFight]: Attack clicked, food eaten below half, Protect from Magic kept on
 * with prayer potions, nothing refilled). Wiki "Swan Song": a level 170 queen who "uses the Magic attack Water Wave and a
 * basic Melee attack where possible", can't move, and drains Prayer ("Some prayer potions"). The quest asks for no combat
 * level, so the medium melee set (combat 89) is ours; Swan Song's own 66 Magic is below its 70. The playthrough's kill step
 * queues one killing hit, so this is the only test that has a player beat her. Prints WON-FIGHT.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SeaTrollQueenFightTest {
    @Test
    fun GameTestState.`the sea troll queen is beaten with protect from magic`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(
                SWAN, SwanSong::class, SwanColony::class, SwanArmy::class, SwanBoat::class, OsfItems::class, NpcHitScript::class,
                NpcDeathScript::class, Herblore::class, FinaleSight::class, FightWorld::class, CaveMap::class,
            ) {
                combat = true
                setVarp("option_nodef", 1)
                with(KIT) { pack() }
                // Malignius has sent the player to the colony with the army (SwanSongPlaythroughTest's step 20).
                forceState(140)
                give("swan_army")
                standAt(HERMAN, teleport = true)
                talk("swan_herman", options = listOf("I'm ready. Let's fight!"))
                expectState(170)
                server("the queen is beaten with $KIT") { _ ->
                    var npc = FinaleSight.npc(QUEEN)
                    for (i in 1..APPEARS_WITHIN) if (npc == null) scope.advance().also { npc = FinaleSight.npc(QUEEN) }
                    val queen = checkNotNull(npc) { "no queen at the colony" }
                    val fight = RealFight(scope, food = KIT.gear.food)
                    fight.fight(queen, KIT.pray, maxTicks = MAX_TICKS)
                    for (i in 1..DIES_WITHIN) if (queen.isSlotAssigned) scope.advance()
                    check(!queen.isSlotAssigned) { "the queen is dead, but still here" }
                    println("WON-FIGHT $QUEEN: ${fight.result}; $KIT")
                }
                idle(8)
                expectState(180)
            }
        ) {
            scope = this
            CaveMap.load(map, 2304..2367, 3648..3711, 0)
        }
    }

    private companion object {
        val SWAN = BuiltQuests.all.single { it.name == "Swan Song" }
        const val QUEEN = "swan_seatroll_queen"
        /** Herman Caranos at the colony (content/quests npcs.toml). */
        val HERMAN = coords("0_36_57_50_33")
        const val MAX_TICKS = 1000
        const val APPEARS_WITHIN = 20
        const val DIES_WITHIN = 20

        val KIT =
            FightKit(
                CombatGear.MEDIUM_MELEE,
                "Wiki, Swan Song: a level 170 queen, Water Wave and melee, prayer potions; no combat level asked, the medium set (89) is ours",
                food = 17,
                pray = "protect_from_magic",
                restores = 4,
            )
    }
}
