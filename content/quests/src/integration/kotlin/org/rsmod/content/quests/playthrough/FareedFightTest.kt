package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.FIND_DIAMONDS
import org.rsmod.content.quests.deserttreasure.DesertTreasureSmoke
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid

/** Desert Treasure's Fareed: what hurts him, when he takes the weapon, and a real fight in his own room. */
@Execution(ExecutionMode.SAME_THREAD)
class FareedFightTest {
    @Test
    fun GameTestState.`only water spells, melee and ranged hurt him`() = withHim { boss ->
        fun lost(type: HitType, spell: String? = null): Int {
            boss.hitpoints = FULL
            hit(boss, type, spell)
            return FULL - boss.hitpoints
        }
        assertEquals(5, lost(HitType.Melee), "melee")
        assertEquals(5, lost(HitType.Ranged), "ranged")
        assertEquals(5, lost(HitType.Magic, "47_water_blast"), "a water spell")
        for (spell in listOf("41_wind_blast", "53_earth_blast", "59_fire_blast")) assertEquals(0, lost(HitType.Magic, spell), spell)
        assertEquals(0, lost(HitType.Magic), "magic without an element, as a trident's")
    }

    @Test
    fun GameTestState.`who hits him close by without ice gloves loses the weapon`() = withHim { boss ->
        wear(Wearpos.RightHand, "rune_scimitar")
        hit(boss, HitType.Melee)
        assertEquals(null, player.worn[Wearpos.RightHand.slot], "in hand")
        assertEquals(1, player.inv.count { it?.id == PlaythroughNames.obj("rune_scimitar") }, "in the inventory")
    }

    @Test
    fun GameTestState.`ice gloves, smiths gloves with ice and distance each keep it in hand`() {
        for (gloves in listOf("ice_gloves", "smithing_uniform_gloves_ice")) {
            withHim { boss ->
                wear(Wearpos.RightHand, "rune_scimitar")
                wear(Wearpos.Hands, gloves)
                hit(boss, HitType.Melee)
                assertEquals(PlaythroughNames.obj("rune_scimitar"), player.worn[Wearpos.RightHand.slot]?.id, gloves)
            }
        }
        withHim(distance = 6) { boss ->
            wear(Wearpos.RightHand, "yew_shortbow")
            hit(boss, HitType.Ranged)
            assertEquals(PlaythroughNames.obj("yew_shortbow"), player.worn[Wearpos.RightHand.slot]?.id, "from afar")
        }
    }

    @Test
    fun GameTestState.`beaten with the medium set and ice gloves`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val set = CombatGear.MEDIUM_MELEE
        val gear = CombatGear("medium melee with ice gloves", set.stats, set.weapon, set.armour + "ice_gloves", set.food)
        val kit =
            FightKit(
                gear, "Wiki, Desert Treasure I: combat 70 recommended; the medium set is 89", food = 12, pray = "protect_from_melee", restores = 4,
            )
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(DESERT_TREASURE, DesertTreasureSmoke::class, Herblore::class, FightWorld::class, CaveMap::class) {
                combat = true
                forceState(FIND_DIAMONDS)
                with(kit) { pack() }
                standAt(AT.translate(-2, 0), teleport = true)
                server("he is beaten") {
                    val boss = scope.spawnNpc(AT, scope.npcTypes.values.first { it.internalName == FAREED })
                    assertEquals(FULL, boss.hitpoints, "hitpoints")
                    val fight = RealFight(scope, food = gear.food)
                    fight.fight(boss, kit.pray, maxTicks = 2000)
                    println("WON-FIGHT $FAREED: ${fight.result}; $kit")
                }
                idle(8)
                expectVarbit("fd_killed_firewarrior", 1)
                expectCarrying("fd_diamond_fire")
            }
        ) {
            scope = this
            CaveMap.load(map, 3264..3327, 9344..9407)
        }
    }

    /** The player on an empty field, [distance] tiles from him; he doesn't fight back. */
    private fun GameTestState.withHim(distance: Int = 1, block: GameTestScope.(Npc) -> Unit) {
        val scripts = CombatScripts.scripts + listOf(FightWorld::class, DesertTreasureSmoke::class)
        val modules = StrictScripts.childModule(all = false, extra = CombatScripts.MODULES)
        runInjectedGameTest(PlainQuestBossBaselineTest.Deps::class, modules, *scripts.toTypedArray()) {
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(FIELD.translate(dx, dz))
            player.placeAt(FIELD)
            block(spawnNpc(FIELD.translate(distance, 0), npcTypes.values.first { it.internalName == FAREED }))
        }
    }

    private fun GameTestScope.wear(slot: Wearpos, obj: String) {
        player.worn[slot.slot] = InvObj(PlaythroughNames.obj(obj), 1)
    }

    private fun GameTestScope.hit(boss: Npc, type: HitType, spell: String? = null) {
        val rune = spell?.let { objTypes.types.getValue(PlaythroughNames.obj(it)) }
        boss.queueHit(player, 1, type, 5, FightWorld.modifier, sourceSecondary = rune)
        advance(ticks = 3)
    }

    private companion object {
        const val FAREED = "firediamond_firewarrior"
        const val FULL = 130
        val AT = CoordGrid(3315, 9375, 0)
        val FIELD = CoordGrid(6400, 6400)
    }
}
