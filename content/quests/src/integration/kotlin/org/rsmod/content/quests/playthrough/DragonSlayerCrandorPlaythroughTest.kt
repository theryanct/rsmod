package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.SelfStartingBosses
import org.rsmod.content.quests.dragonslayer.DragonSlayer
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * Dragon Slayer I from Crandor on: Elvarg in a real fight, and her head to Oziach. A class of its own so that strict mode
 * plays this part too: the whole quest (F2pPart2PlaythroughTest) stops there earlier, in Melzar's Maze.
 *
 * Every fight is won with the anti-dragon shield, which the quest gives, and with food; without prayer or potions.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DragonSlayerCrandorPlaythroughTest {
    private lateinit var scope: GameTestScope

    @Test
    fun GameTestState.`from crandor to the end of the quest`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER, DragonSlayer::class, SelfStartingBosses::class) {
                combat = true
                forceState(DragonSlayer.WRECKED)
                give("coins", 100) // the boat home
                with(LOW) { pack() }
                standAt(BEACH, teleport = true) // where the voyage ends
                locOp("dragon_slayer_qip_ruin_entrance", "Enter", near = HOLE, radius = 3)
                locOp(LAIR_WALL, "Climb-over", near = WALL, radius = 1, from = WALL.translateX(-1))
                fightToDeath("elvarg", LOW.gear.stats, at = ELVARG, maxTicks = 2000, food = LOW.gear.food)
                expectState(DragonSlayer.ELVARG_DEAD)
                expectCarrying(HEAD)
                locOp(LAIR_WALL, "Climb-over", near = WALL, radius = 1, from = WALL.translateX(1))
                talk("oziach", at = OZIACH)
                expectComplete()
            }
        )

    @Test fun GameTestState.`she is beaten with the low set`() = beatenWith(LOW)

    @Test fun GameTestState.`she is beaten with the medium set`() = beatenWith(MEDIUM)

    @Test fun GameTestState.`she is beaten with the end game set`() = beatenWith(END_GAME)

    /** Seven tiles away: until now she walked up to the player, or did nothing if she couldn't. */
    @Test
    fun GameTestState.`from a distance she answers every attack with fire, and can be beaten`() =
        FinaleHits.recorded { hits ->
            beatenWith(MEDIUM_RANGED, from = AFAR) {
                val types = hits.all.map { it.type }.toSet()
                assertEquals(setOf(HitType.Typeless), types, "what she attacked with")
                assertTrue(hits.all.maxOf { it.damage } in 1..10, "through the shield: ${hits.all.map { it.damage }}")
            }
        }

    /** She sees who comes close, and attacks. The death costs no progress, and she is there again for a second try. */
    @Test
    fun GameTestState.`a player she kills can come back, and gets the head`() {
        var fell = false
        crandor {
            setLevel("hitpoints", 40)
            setVarp("option_nodef", 1)
            standAt(NEAR, teleport = true)
            idle(20) // in a new test world's first ticks everyone counts as just out of a fight
            worldNpc(ELVARG_BASE, at = ELVARG)
            timedRun("she is fighting the player") {
                server("one hitpoint left, and she sees the player") {
                    it.setFeature(Feature.InfiniteHealth, false)
                    it.statMap.setCurrentLevel(stats.hitpoints, 1.toByte())
                    elvarg().infoProtocol = ShownNpcInfo
                }
                repeat(DEATH_WITHIN) {
                    server("until the death is over", keepModal = true) { player -> if (player.hitpoints <= 0) fell = true }
                }
            }
            server("died, and back in Lumbridge") { player ->
                assertTrue(fell, "she never killed the player")
                assertTrue(player.coords.chebyshevDistance(LUMBRIDGE) <= 2, "at ${player.coords}")
                assertEquals(DragonSlayer.WRECKED, player.questState(DRAGON_SLAYER), "quest state")
            }
            expectMessage("Oh dear, you are dead!")
            expectNotCarrying(HEAD)
            with(LOW) { pack() }
            standAt(NEAR, teleport = true)
            server("she is beaten after all") { beat(realFight(LOW), LOW) }
            won()
        }
    }

    /**
     * She attacks on sight from 10 tiles, and the tile outside the stalagmites is 7 from her spawn: the hunt needs a line of
     * sight, and the stalagmites have to block it. The control from inside the wall shows that she does attack there.
     */
    @Test
    fun GameTestState.`she doesn't breathe over the wall, but does attack inside it`() =
        FinaleHits.recorded { hits ->
            crandor {
                setVarp("option_nodef", 1)
                standAt(WALL.translateX(-1), teleport = true)
                idle(20) // in a new test world's first ticks everyone counts as just out of a fight
                worldNpc(ELVARG_BASE, at = ELVARG)
                server("outside the wall, no hit") { player ->
                    elvarg().infoProtocol = ShownNpcInfo
                    repeat(WALL_TICKS) {
                        player.restored()
                        scope.advance()
                    }
                    println("OUTSIDE-WALL ${FinaleSight.look(player, ELVARG_BASE)}")
                    assertEquals(emptyList<Int>(), hits.all.map { it.damage }, "her hits over the wall")
                }
                server("inside the wall, she attacks") { player ->
                    with(scope) { player.telejump(NEAR) }
                    repeat(WALL_TICKS) {
                        player.restored()
                        scope.advance()
                    }
                    assertTrue(hits.all.isNotEmpty(), "no attack inside: ${FinaleSight.look(player, ELVARG_BASE)}")
                }
            }
        }

    @Test
    fun GameTestState.`a logout in the middle of the fight costs nothing`() = crandor {
        with(MEDIUM) { pack() }
        standAt(NEAR, teleport = true)
        worldNpc(ELVARG_BASE, at = ELVARG)
        lateinit var fight: RealFight
        timedRun("the logout comes in the middle of the fight") {
            server("half beaten") {
                fight = realFight(MEDIUM)
                fight.fight(elvarg(), maxTicks = 2000) { it.hitpoints <= 40 }
                assertTrue(elvarg().hitpoints > 0, "already dead: this test shows nothing")
            }
            relogHere(restart = false)
            server("back, with nothing lost") {
                assertEquals(DragonSlayer.WRECKED, it.questState(DRAGON_SLAYER), "quest state")
            }
            expectNotCarrying(HEAD)
            server("she is beaten after the logout") { beat(fight, MEDIUM) }
        }
        won()
    }

    /** [from]: where the player stands; the fight is on the real map of her lair. */
    private fun GameTestState.beatenWith(kit: FightKit, from: CoordGrid = NEAR, verify: () -> Unit = {}) = crandor {
        with(kit) { pack() }
        standAt(from, teleport = true)
        worldNpc(ELVARG_BASE, at = ELVARG)
        server("she is beaten with $kit") {
            assertEquals(80, elvarg().hitpoints, "hitpoints")
            beat(realFight(kit), kit)
            verify()
        }
        won()
    }

    private fun PlaythroughBuilder.won() {
        idle(2)
        expectState(DragonSlayer.ELVARG_DEAD)
        expectCarrying(HEAD)
    }

    private fun GameTestState.crandor(steps: PlaythroughBuilder.() -> Unit) {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        runPlaythrough(
            playthrough(
                DRAGON_SLAYER, DragonSlayer::class, SelfStartingBosses::class, Herblore::class, PlayerDeathScript::class, FinaleSight::class,
                CaveMap::class,
            ) {
                combat = true
                forceState(DragonSlayer.WRECKED)
                steps()
            }
        ) {
            scope = this
            CaveMap.load(map, 2816..2879, 9600..9663)
        }
    }

    private fun realFight(kit: FightKit) = RealFight(scope, food = kit.gear.food, attack = { attack(it) })

    private fun beat(fight: RealFight, kit: FightKit) {
        val npc = elvarg()
        npc.infoProtocol = ShownNpcInfo
        fight.fight(npc, kit.pray, maxTicks = 2000)
        // The quest hears of it when she has finished dying.
        for (i in 1..DIES_WITHIN) if (npc.isSlotAssigned && npc.hitpoints <= 0) scope.advance()
        println("WON-FIGHT $ELVARG_BASE: ${fight.result}; $kit")
    }

    private fun elvarg(): Npc = checkNotNull(FinaleSight.npc(ELVARG_BASE)) { "she isn't here" }

    /** The world's npc has no options of its own; the player sees `elvarg_alive`, and clicks its Attack. */
    private fun attack(npc: Npc) {
        val seen = scope.npcTypes.values.first { it.internalName == "elvarg_alive" }
        check(seen.op[1].equals("Attack", ignoreCase = true)) { "her options: ${seen.op.toList()}" }
        with(scope) { player.opNpc2(npc) }
    }

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        const val ELVARG_BASE = "elvarg"
        const val HEAD = "dragon_slayer_qip_elvargs_head"
        /** Her first breath comes within a few ticks and nearly always does damage; then the death and the respawn. */
        const val DEATH_WITHIN = 60
        const val DIES_WITHIN = 20
        /** Long enough for her to see the player and attack, as she does within a few ticks inside the wall. */
        const val WALL_TICKS = 30

        /** Her spawn's south-west tile; she covers 4 by 4. */
        val ELVARG = CoordGrid(2852, 9637, 0)
        val NEAR = CoordGrid(2849, 9637, 0)
        /** Seven tiles from her east side, as far as a crossbow shoots. */
        val AFAR = CoordGrid(2862, 9637, 0)
        val BEACH = CoordGrid(2849, 3239, 0)
        val HOLE = CoordGrid(2833, 3255, 0)
        /** The stalagmites at the west side of her lair. */
        const val LAIR_WALL = "dragon_slayer_qip_stalagtite_jump"
        val WALL = CoordGrid(2846, 9636, 0)
        val OZIACH = CoordGrid(3070, 3517, 0)
        val LUMBRIDGE = CoordGrid(3221, 3218, 0)

        /** [gear] with the quest's shield in place of what is in the left hand. */
        fun shielded(gear: CombatGear, offhand: String) =
            CombatGear(
                "${gear.name} with the anti-dragon shield", gear.stats, gear.weapon,
                gear.armour.map { if (it == offhand) "antidragonbreathshield" else it }.also { check(it != gear.armour) { "no $offhand in $gear" } },
                gear.food, gear.ammo,
            )

        const val WHY = "Wiki, Dragon Slayer I: the shield is the quest's own, and combat 45 recommended"
        val LOW = FightKit(shielded(CombatGear.LOW_MELEE, "rune_kiteshield"), "$WHY; the low set is 51", food = 17)
        val MEDIUM = FightKit(shielded(CombatGear.MEDIUM_MELEE, "dragon_parryingdagger"), "$WHY; the medium set is 89", food = 12)
        val END_GAME = FightKit(shielded(CombatGear.END_GAME_MELEE, "infernal_defender"), "$WHY; the end game set", food = 5)
        val MEDIUM_RANGED = FightKit(shielded(CombatGear.MEDIUM_RANGED, "odium_ward"), "$WHY; the medium set is 89", food = 17)
    }
}
