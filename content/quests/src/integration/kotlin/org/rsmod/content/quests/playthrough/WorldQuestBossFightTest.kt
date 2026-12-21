package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.depthsofdespair.DepthsOfDespair
import org.rsmod.content.quests.depthsofdespair.DepthsOfDespair.Companion.DEPTHS_OF_DESPAIR
import org.rsmod.content.quests.familycrest.FamilyCrest
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.blocks.QuestDropsScript
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.game.entity.Npc
import kotlin.reflect.KClass
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The two easy quest bosses who stand in the world for everyone rather than come for one player ([PersonalQuestBossTest] has
 * those), each won in a real fight in his own place: the low or medium set, food eaten from the inventory, hitpoints never
 * refilled ([RealFight]). Each prints WON-FIGHT with the ticks, his attacks, the health lost and the food eaten.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WorldQuestBossFightTest {
    /**
     * The player attacks first, so this holds whether or not he comes for the player by himself (#1360). The Wiki
     * recommends combat 15 and gives him a max hit of 3.
     */
    @Test
    fun GameTestState.`the sand snake is beaten with the low set`() {
        val kit = FightKit(CombatGear.LOW_MELEE, "Wiki, The Depths of Despair: combat 15 recommended; the low set is 51", food = 17)
        fight(DEPTHS_OF_DESPAIR, DepthsOfDespair::class, SNAKE, kit, xs = 1664..1727, zs = 9728..9791) {
            ready = {
                forceState(8) // Artur has asked for the snake (Quick guide 8).
                // Over the rocks, as in the playthrough.
                standAt(CoordGrid(1688, 9755, 0), teleport = true)
            }
            won = { expectState(9) }
        }
    }

    /**
     * Family Crest needs 59 Magic for Fire Blast, more than the low set's 40, so the medium set's levels (the Wiki recommends
     * combat 55). Every attack is one of the four blasts in turn: he dies only once each has hurt him, and he has no
     * Magic defence (Wiki). The kill drops Johnathon's piece of the crest.
     */
    @Test
    fun GameTestState.`chronozon is beaten with the four blasts`() {
        val kit = FightKit(BLASTING, "Wiki, Family Crest: combat 55 recommended and 59 Magic for Fire Blast; the medium set is 89", food = 17)
        fight(FAMILY_CREST, FamilyCrest::class, CHRONOZON, kit, xs = 3072..3135, zs = 9920..9983, spells = BLASTS) {
            ready = {
                forceState(FamilyCrest.CURED)
                for ((rune, count) in BLAST_RUNES) give(rune, count)
            }
            won = {
                pickUp("johnathon_crest", near = CHRONOZON.second, placeIfMissing = false)
                expectCarrying("johnathon_crest")
                expectState(FamilyCrest.CURED)
            }
        }
    }

    private class Setup {
        var ready: PlaythroughBuilder.() -> Unit = {}
        var won: PlaythroughBuilder.() -> Unit = {}
    }

    /**
     * [boss] fought at his world spawn ([at]) on the real map of [xs] by [zs]. Without [spells], Attack is clicked; with
     * them, each attack casts the next one.
     */
    private fun GameTestState.fight(
        quest: QuestDef,
        script: KClass<out PluginScript>,
        boss: Pair<String, CoordGrid>,
        kit: FightKit,
        xs: IntRange,
        zs: IntRange,
        spells: List<String> = emptyList(),
        setup: Setup.() -> Unit,
    ) {
        val (name, at) = boss
        val parts = Setup().apply(setup)
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(quest, script, QuestDropsScript::class, Herblore::class, FinaleSight::class, FightWorld::class, CaveMap::class) {
                combat = true
                setVarp("option_nodef", 1)
                with(kit) { pack() }
                parts.ready(this)
                server("$name is beaten with $kit") { player ->
                    val npc = FinaleSight.npc(name) ?: scope.spawnNpc(at, scope.npcTypes.values.first { it.internalName == name })
                    assertEquals(npc.baseHitpointsLvl, npc.hitpoints, "his hitpoints before the fight")
                    if (spells.isNotEmpty()) with(scope) { player.telejump(openTileNear(map, npc)) }
                    var next = 0
                    val fight =
                        if (spells.isEmpty()) {
                            RealFight(scope, food = kit.gear.food)
                        } else {
                            RealFight(scope, food = kit.gear.food, attack = { target: Npc ->
                                CaveMap.cast(player, spells[next % spells.size], target)
                                next++
                            })
                        }
                    fight.fight(npc, kit.pray, maxTicks = 2000)
                    for (i in 1..DIES_WITHIN) if (npc.isSlotAssigned) scope.advance()
                    check(!npc.isSlotAssigned) { "$name is dead, but still here" }
                    val cast = if (spells.isEmpty()) "" else "; $next casts"
                    println("WON-FIGHT $name: ${fight.result}$cast; $kit")
                }
                idle(8)
                parts.won(this)
            }
        ) {
            scope = this
            CaveMap.load(map, xs, zs, at.level)
        }
    }

    /**
     * An open tile beside [npc], for casting from where he can hit back: from 4 tiles off he never came (run 50698535723:
     * dead after 29 ticks without one attack, which RealFight refuses).
     */
    private fun openTileNear(map: CollisionFlagMap, npc: Npc): CoordGrid {
        val blocked = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
        val size = npc.type.size
        val sw = npc.coords
        for (dx in -1..size) {
            for (dz in -1..size) {
                if (dx in 0 until size && dz in 0 until size) continue
                val tile = sw.translate(dx, dz)
                if (map.isZoneAllocated(tile.x, tile.z, tile.level) && map[tile.x, tile.z, tile.level] and blocked == 0) return tile
            }
        }
        error("no open tile beside ${npc.type.internalName} at $sw")
    }

    private companion object {
        const val DIES_WITHIN = 20

        /* World spawns (content/quests npcs.toml). */
        val SNAKE = "hosidiusquest_snake" to coords("0_26_152_30_28")
        val CHRONOZON = "chronozon" to coords("0_48_155_15_17")

        val BLASTS = listOf("wind_blast", "water_blast", "earth_blast", "fire_blast")

        /** Each blast's runes, refilled after every cast ([EndlessSupplies]). */
        val BLAST_RUNES = mapOf("airrune" to 10, "waterrune" to 10, "earthrune" to 10, "firerune" to 10, "deathrune" to 10)

        /** The medium magic set's levels and robes, without a spell to autocast: each blast is cast by hand. */
        val BLASTING =
            CombatGear(
                "medium magic, each blast by hand",
                CombatStats.MEDIUM,
                weapon = CombatGear.MEDIUM_MAGIC.weapon,
                armour = CombatGear.MEDIUM_MAGIC.armour,
                food = CombatGear.MEDIUM_MAGIC.food,
            )
    }
}
