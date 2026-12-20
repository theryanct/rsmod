package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.FIND_DIAMONDS
import org.rsmod.content.quests.deserttreasure.DesertTreasureIce
import org.rsmod.content.quests.deserttreasure.DesertTreasureSmoke
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid

/** Desert Treasure's Fareed and Kamil: what hurts them, what each does of his own, and a real fight where he stands. */
@Execution(ExecutionMode.SAME_THREAD)
class DesertTreasureBossFightTest {
    @Test
    fun GameTestState.`of all spells only water hurts Fareed and only fire hurts Kamil`() {
        for ((name, only) in listOf(FAREED to "47_water_blast", KAMIL to "59_fire_blast")) {
            withHim(name) { boss ->
                fun lost(type: HitType, spell: String? = null): Int {
                    boss.hitpoints = FULL
                    hit(boss, type, spell)
                    return FULL - boss.hitpoints
                }
                assertEquals(5, lost(HitType.Melee), "$name: melee")
                assertEquals(5, lost(HitType.Ranged), "$name: ranged")
                for (spell in listOf("41_wind_blast", "47_water_blast", "53_earth_blast", "59_fire_blast")) {
                    assertEquals(if (spell == only) 5 else 0, lost(HitType.Magic, spell), "$name: $spell")
                }
                assertEquals(0, lost(HitType.Magic), "$name: magic without an element, as a trident's")
            }
        }
    }

    /** From afar only the spell: 5 twice and frozen each time, and after the second he stands next to the player. */
    @Test
    fun GameTestState.`Kamil freezes from afar and comes next to the player`() =
        FinaleHits.recorded { hits ->
            withHim(KAMIL, distance = 7) { boss ->
                boss.infoProtocol = ShownNpcInfo
                player.setBaseLevel(stats.hitpoints, 99)
                player.setCurrentLevel(stats.hitpoints, 99)
                boss.opPlayer2(player)
                var frozen = false
                for (i in 1..20) {
                    advance()
                    frozen = frozen || player.isFrozen()
                    if (boss.coords.chebyshevDistance(player.coords) == 1) break
                }
                assertEquals(1, boss.coords.chebyshevDistance(player.coords), "tiles from the player")
                assertEquals(listOf(5, 5, 5, 5), hits.all.map { it.damage }, "his two spells")
                assertEquals(true, frozen, "frozen")
            }
        }

    @Test
    fun GameTestState.`who hits him close by without ice gloves loses the weapon`() = withHim(FAREED) { boss ->
        wear(Wearpos.RightHand, "rune_scimitar")
        hit(boss, HitType.Melee)
        assertEquals(null, player.worn[Wearpos.RightHand.slot], "in hand")
        assertEquals(1, player.inv.count { it?.id == PlaythroughNames.obj("rune_scimitar") }, "in the inventory")
    }

    @Test
    fun GameTestState.`ice gloves, smiths gloves with ice and distance each keep it in hand`() {
        for (gloves in listOf("ice_gloves", "smithing_uniform_gloves_ice")) {
            withHim(FAREED) { boss ->
                wear(Wearpos.RightHand, "rune_scimitar")
                wear(Wearpos.Hands, gloves)
                hit(boss, HitType.Melee)
                assertEquals(PlaythroughNames.obj("rune_scimitar"), player.worn[Wearpos.RightHand.slot]?.id, gloves)
            }
        }
        withHim(FAREED, distance = 6) { boss ->
            wear(Wearpos.RightHand, "yew_shortbow")
            hit(boss, HitType.Ranged)
            assertEquals(PlaythroughNames.obj("yew_shortbow"), player.worn[Wearpos.RightHand.slot]?.id, "from afar")
        }
    }

    @Test
    fun GameTestState.`Fareed is beaten with the medium set and ice gloves`() =
        beaten(FAREED, CoordGrid(3315, 9375, 0), 3264..3327, 9344..9407, gloves = "ice_gloves", ready = {}) {
            expectVarbit("fd_killed_firewarrior", 1)
            expectCarrying("fd_diamond_fire")
        }

    @Test
    fun GameTestState.`Kamil is beaten with the medium set`() =
        beaten(
            KAMIL, CoordGrid(2863, 3757, 0), 2816..2879, 3712..3775, gloves = null,
            ready = { setVarbit("fd_icewarrior_subquest", DesertTreasureIce.DEAL) },
        ) {
            expectVarbit("fd_icewarrior_subquest", DesertTreasureIce.KAMIL_DEAD)
        }

    private fun GameTestState.beaten(
        name: String,
        at: CoordGrid,
        xs: IntRange,
        zs: IntRange,
        gloves: String?,
        ready: PlaythroughBuilder.() -> Unit,
        won: PlaythroughBuilder.() -> Unit,
    ) {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val set = CombatGear.MEDIUM_MELEE
        val gear = CombatGear("medium melee${if (gloves != null) " with $gloves" else ""}", set.stats, set.weapon, set.armour + listOfNotNull(gloves), set.food)
        val kit =
            FightKit(
                gear, "Wiki, Desert Treasure I: combat 70 recommended; the medium set is 89", food = 12, pray = "protect_from_melee", restores = 4,
            )
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(DESERT_TREASURE, DesertTreasureSmoke::class, DesertTreasureIce::class, Herblore::class, FightWorld::class, CaveMap::class) {
                combat = true
                forceState(FIND_DIAMONDS)
                ready()
                with(kit) { pack() }
                standAt(at.translate(-2, 0), teleport = true)
                server("he is beaten") {
                    val boss = scope.spawnNpc(at, scope.npcTypes.values.first { it.internalName == name })
                    assertEquals(FULL, boss.hitpoints, "hitpoints")
                    val fight = RealFight(scope, food = gear.food)
                    fight.fight(boss, kit.pray, maxTicks = 2000)
                    println("WON-FIGHT $name: ${fight.result}; $kit")
                }
                idle(8)
                won()
            }
        ) {
            scope = this
            CaveMap.load(map, xs, zs)
        }
    }

    /** The player on an empty field, [distance] tiles from him; he doesn't fight back. */
    private fun GameTestState.withHim(name: String, distance: Int = 1, block: GameTestScope.(Npc) -> Unit) {
        val scripts = CombatScripts.scripts + listOf(FightWorld::class, DesertTreasureSmoke::class, DesertTreasureIce::class)
        val modules = StrictScripts.childModule(all = false, extra = CombatScripts.MODULES)
        runInjectedGameTest(PlainQuestBossBaselineTest.Deps::class, modules, *scripts.toTypedArray()) {
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(FIELD.translate(dx, dz))
            player.placeAt(FIELD)
            block(spawnNpc(FIELD.translate(distance, 0), npcTypes.values.first { it.internalName == name }))
        }
    }

    private fun GameTestScope.wear(slot: Wearpos, obj: String) {
        player.worn[slot.slot] = InvObj(objTypes.types.getValue(PlaythroughNames.obj(obj)), 1)
    }

    private fun GameTestScope.hit(boss: Npc, type: HitType, spell: String? = null) {
        val rune = spell?.let { objTypes.types.getValue(PlaythroughNames.obj(it)) }
        boss.queueHit(player, 1, type, 5, FightWorld.modifier, sourceSecondary = rune)
        advance(ticks = 3)
    }

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        const val FAREED = "firediamond_firewarrior"
        const val KAMIL = "icediamond_icewarrior"
        const val FULL = 130
        val FIELD = CoordGrid(6400, 6400)
    }
}
