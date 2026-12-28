package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.hauntedmine.HauntedMine.Companion.HAUNTED_MINE
import org.rsmod.content.quests.tarnslair.TarnsLair
import org.rsmod.content.quests.tarnslair.TarnsLair.Companion.TARNS_LAIR
import org.rsmod.content.skills.herblore.Herblore

/**
 * Tarn Razorlor beaten in a real fight ([RealFight]: Attack clicked, food eaten below half, nothing refilled), with his two
 * terror dogs in the room: the mutant, then his ghost, on the same food. The Wiki's levels ("Lair of Tarn Razorlor": "fairly
 * easy with high level combat stats (60+)"), an ordinary weapon and armour (the low melee set's rune) and lobsters; no
 * prayer. The playthrough's kill step queues one killing hit, so this is the only test that has a player beat him. Prints
 * WON-FIGHT with the ticks, his attacks, the health lost and the food eaten for each.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TarnFightTest {
    @Test
    fun GameTestState.`tarn and his ghost are beaten at the wiki's 60s`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        lateinit var scope: GameTestScope
        runPlaythrough(
            // TempSpawnsScript: the owner's logout despawns his room (as live). Without it the runner's relog after the
            // door left a stale Tarn, so the door wasn't done again and the player stayed outside (focused 52374681957).
            playthrough(
                TARNS_LAIR, TarnsLair::class, TempSpawnsScript::class, Herblore::class, FinaleSight::class, FightWorld::class,
                CaveMap::class,
            ) {
                combat = true
                setVarp("option_nodef", 1)
                completeOtherQuest(HAUNTED_MINE)
                setLevel("slayer", TarnsLair.SLAYER_LEVEL)
                with(KIT) { pack() }
                standAt(TarnsLair.OUTSIDE_TARN, teleport = true)
                locOp("lotr_ruins_door_30", "Enter", near = DOOR_30, radius = 1, expectDialogue = true)
                expectState(TarnsLair.ENTERED)
                server("tarn and his ghost are beaten with $KIT") { _ ->
                    val fight = RealFight(scope, food = KIT.gear.food)
                    for (name in listOf(MUTANT, GHOST)) {
                        var npc = FinaleSight.npc(name)
                        for (i in 1..APPEARS_WITHIN) if (npc == null) scope.advance().also { npc = FinaleSight.npc(name) }
                        val boss = checkNotNull(npc) { "no $name in the room" }
                        fight.fight(boss, maxTicks = MAX_TICKS)
                        for (i in 1..DIES_WITHIN) if (boss.isSlotAssigned) scope.advance()
                        check(!boss.isSlotAssigned) { "$name is dead, but still here" }
                        println("WON-FIGHT $name: ${fight.result}; $KIT")
                    }
                }
                idle(8)
                expectState(TarnsLair.KILLED)
            }
        ) {
            scope = this
            CaveMap.load(map, 3136..3199, 4544..4671, 0)
        }
    }

    private companion object {
        const val MUTANT = "lotr_tran_razorlor_mutant"
        const val GHOST = "lotr_tran_razorlor_ghost"
        /** Ten minutes a form: a won fight is far shorter. */
        const val MAX_TICKS = 1000
        const val APPEARS_WITHIN = 20
        const val DIES_WITHIN = 20
        /** TarnsLairPlaythroughTest's door 30, south of his room. */
        val DOOR_30 = TarnsLair.OUTSIDE_TARN.translate(0, 1)

        /** The Wiki's 60s in melee, rune scimitar and rune armour (the low melee set's), lobsters; no prayer. */
        val KIT =
            FightKit(
                CombatGear(
                    "60s melee, rune",
                    CombatStats(attack = 60, strength = 60, defence = 60, hitpoints = 60, ranged = 1, magic = 1, prayer = 1),
                    weapon = CombatGear.LOW_MELEE.weapon,
                    armour = CombatGear.LOW_MELEE.armour,
                    food = CombatGear.LOW_MELEE.food,
                ),
                "Wiki, Lair of Tarn Razorlor: \"fairly easy with high level combat stats (60+)\"; rune and lobsters are ours",
                food = 17,
            )
    }
}
