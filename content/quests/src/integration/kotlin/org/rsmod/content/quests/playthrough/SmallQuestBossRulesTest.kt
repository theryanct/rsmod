package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.stat.stat
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.corsaircurse.CorsairCurse
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.ONE_SMALL_FAVOUR
import org.rsmod.content.quests.onesmallfavour.OsfWorld
import org.rsmod.content.quests.taleoftherighteous.TotrCave
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid

/** What is special about Slagilith, the Corrupt Lizardman and Ithoi. Their whole fights are in [PersonalQuestBossTest]. */
@Execution(ExecutionMode.SAME_THREAD)
class SmallQuestBossRulesTest {
    /** Wiki, Mod Ash: "just reduces the damage to 33% if the attacker isn't wielding a pickaxe". */
    @Test
    fun GameTestState.`slagilith takes a third without a pickaxe in hand, whatever the attack`() {
        for (type in listOf(HitType.Melee, HitType.Ranged, HitType.Magic, HitType.Typeless)) {
            onBossField(SLAGILITH, OsfWorld::class) { boss ->
                wield("rune_scimitar")
                player.inv[0] = obj("adamant_pickaxe")
                assertEquals(9, taken(boss, type, 30), "$type, the pickaxe only carried")
            }
            onBossField(SLAGILITH, OsfWorld::class) { boss ->
                wield("adamant_pickaxe")
                assertEquals(30, taken(boss, type, 30), "$type, with a pickaxe")
            }
        }
    }

    /** Wiki: "unequipping your weapon after firing and equipping the pickaxe before your attack hits". */
    @Test
    fun GameTestState.`what counts for slagilith is what the player holds as the hit lands`() {
        onBossField(SLAGILITH, OsfWorld::class) { boss ->
            wield("yew_shortbow")
            assertEquals(30, taken(boss, HitType.Ranged, 30) { wield("rune_pickaxe") }, "a pickaxe in time")
        }
        onBossField(SLAGILITH, OsfWorld::class) { boss ->
            wield("rune_pickaxe")
            assertEquals(9, taken(boss, HitType.Ranged, 30) { wield("yew_shortbow") }, "the pickaxe put away too soon")
        }
    }

    @Test
    fun GameTestState.`every pickaxe works on slagilith`() {
        for (pickaxe in listOf("bronze_pickaxe", "black_pickaxe", "dragon_pickaxe", "dragon_pickaxe_pretty", "infernal_pickaxe", "crystal_pickaxe")) {
            onBossField(SLAGILITH, OsfWorld::class) { boss ->
                wield(pickaxe)
                assertEquals(30, taken(boss, HitType.Melee, 30), pickaxe)
            }
        }
    }

    /**
     * He covers four tiles. Placed by one of them he stood in the wall (from the first two tiles here) or on the player (from the
     * others), and attacked nobody. The sculpture's wall is east of x 2621.
     */
    @Test
    fun GameTestState.`slagilith appears beside the player, with all of him in the cave`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val scripts = listOf(OneSmallFavour::class, OsfWorld::class, TempSpawnsScript::class, FinaleSight::class, FightWorld::class, CaveMap::class)
        runPlaythrough(
            playthrough(ONE_SMALL_FAVOUR, *scripts.toTypedArray()) {
                combat = true
                forceState(OneSmallFavour.real(OneSmallFavour.SCROLL))
                setVarp("osf_step", OneSmallFavour.SCROLL)
                give("favour_animate_rock")
                setVarp("option_nodef", 1)
                timedRun("a logout takes him away") {
                    for ((x, z) in listOf(2621 to 9835, 2620 to 9835, 2620 to 9838, 2619 to 9840)) {
                        standAt(CoordGrid(x, z, 0), teleport = true)
                        heldOp("favour_animate_rock", "Read", expectDialogue = true)
                        server("where he is, read at $x,$z") { besideThePlayer(it) }
                        relogHere(restart = false)
                    }
                }
            }
        ) {
            CaveMap.load(map, 2560..2687, 9792..9855)
        }
    }

    private fun besideThePlayer(player: Player) {
        val boss = checkNotNull(FinaleSight.npc(SLAGILITH)) { "he isn't here" }
        val covered = (0..1).flatMap { dx -> (0..1).map { dz -> boss.coords.translate(dx, dz) } }
        assertTrue(player.coords !in covered, "he is at ${boss.coords}, on top of the player at ${player.coords}")
        assertTrue(covered.all { it.x <= 2621 }, "he is at ${boss.coords}, in or behind the wall")
        assertTrue(covered.any { it.chebyshevDistance(player.coords) == 1 }, "he is at ${boss.coords}, the player at ${player.coords}")
    }

    /** Both of its Wiki styles: crush next to the player, and ranged when it can't get there. */
    @Test
    fun GameTestState.`the corrupt lizardman also attacks from afar`() =
        FinaleHits.recorded { hits ->
            onBossField(LIZARDMAN, TotrCave::class, distance = 5) { boss ->
                val seen = fights(boss, ticks = 30) { hits.all.isNotEmpty() }
                assertEquals(HitType.Ranged, hits.all.firstOrNull()?.type, "the first attack, from 5 tiles: $seen")
            }
            hits.all.clear()
            onBossField(LIZARDMAN, TotrCave::class) { boss ->
                fights(boss, ticks = 200)
                assertTrue(hits.all.size >= 40, "${hits.all.size} attacks")
                assertEquals(setOf(HitType.Melee), hits.all.map { it.type }.toSet(), "next to the player")
                assertTrue(hits.all.all { it.damage <= 6 }, "over his max hit")
            }
        }

    /** The Wiki names the spell; that it comes in 1 attack of 5 is our estimate. As for players, it doesn't work twice. */
    @Test
    fun GameTestState.`ithoi's curse takes a twentieth of Defence, once`() =
        FinaleHits.recorded { hits ->
            onBossField(ITHOI, CorsairCurse::class) { boss ->
                player.setBaseLevel(stats.defence, 60)
                player.setCurrentLevel(stats.defence, 60)
                val defence = HashSet<Int>()
                // With the field's first 20 less than the 100 after which a drained level comes back by one.
                val seen = fights(boss, ticks = 75) { defence.add(player.stat(stats.defence)).let { false } }
                assertEquals(setOf(60, 57), defence, "Defence in 75 ticks: $seen")
                assertEquals(setOf(HitType.Magic), hits.all.map { it.type }.toSet())
                assertTrue(hits.all.all { it.damage <= 6 }, "over his max hit")
            }
        }

    /** What is gone of his hitpoints as one hit of [damage] lands; [before] that, the player does something. */
    private fun GameTestScope.taken(boss: Npc, type: HitType, damage: Int, before: GameTestScope.() -> Unit = {}): Int {
        val full = boss.hitpoints
        boss.queueHit(player, 3, type, damage, FightWorld.modifier)
        advance()
        before()
        for (i in 1..4) {
            advance()
            if (boss.hitpoints < full) return full - boss.hitpoints
        }
        return 0
    }

    private fun GameTestScope.wield(name: String) {
        player.worn[Wearpos.RightHand.slot] = obj(name)
    }

    private fun GameTestScope.obj(name: String) = InvObj(objTypes.types.getValue(PlaythroughNames.obj(name)), 1)

    private companion object {
        const val SLAGILITH = "slagilith"
        const val LIZARDMAN = "shayzienquest_lizardman_boss"
        const val ITHOI = "corscurs_navigator_combat"
    }
}
