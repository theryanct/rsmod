package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.varps
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.magearena.MageArena
import org.rsmod.content.quests.trollromance.TrollRomance
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * How hard and how often Kolodion's five forms and Arrg hit, in figures ([BossFightLog]), on an empty field with
 * their quest's script loaded. They choose between attacks, so a recording can't match line by line.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestBossFiguresTest {
    @Test fun GameTestState.figures_of_kolodion_the_human() { figures("kolhuman", MageArena::class) }

    @Test fun GameTestState.figures_of_kolodion_the_ogre() { figures("kologre", MageArena::class) }

    @Test fun GameTestState.figures_of_kolodion_the_spider() { figures("kolspider", MageArena::class) }

    @Test fun GameTestState.figures_of_kolodion_the_ghost() { figures("kolethereal", MageArena::class) }

    @Test fun GameTestState.figures_of_kolodion_the_demon() { figures("koldemon", MageArena::class) }

    @Test fun GameTestState.figures_of_arrg() { figures("trollromance_arrg_attackable", TrollRomance::class) }

    class Deps @Inject constructor()

    private fun GameTestState.figures(npc: String, quest: KClass<out PluginScript>) {
        println("FIGURES-BEGIN $npc")
        for (series in SERIES) {
            val log = fight(npc, quest, series)
            log.table.print().forEach(::println)
            log.lines.take(SHOWN).forEach { println("    $it") }
            if (series.near) assertEquals(series.attacks, log.table.attacks, "$npc, ${series.name}: attacks")
        }
        println("FIGURES-END $npc")
    }

    private fun GameTestState.fight(npc: String, quest: KClass<out PluginScript>, series: FightSeries): BossFightLog {
        var log: BossFightLog? = null
        val scripts = CombatScripts.scripts + listOf(FightWorld::class, TempSpawnsScript::class, quest)
        val modules = StrictScripts.childModule(all = false, extra = CombatScripts.MODULES)
        runInjectedGameTest(Deps::class, modules, *scripts.toTypedArray()) {
            for (dx in -32..32 step 8) for (dz in -32..32 step 8) allocZoneCollision(FIELD.translate(dx, dz))
            player.placeAt(FIELD)
            // Auto Retaliate off: only the boss fights.
            player.setVarp(varps.option_nodef, 1)
            advance(ticks = 5)
            val type = npcTypes.values.first { it.internalName == npc }
            println("$npc: attack ${type.attack}, strength ${type.strength}, defence ${type.defence}, ranged ${type.ranged}, magic ${type.magic}, hitpoints ${type.hitpoints}")
            val boss = spawnNpc(FIELD.translate(2, 0), type)
            boss.infoProtocol = ShownNpcInfo
            val corners = listOf(-7 to -7, -7 to 9, 9 to -7, 9 to 9).map { (dx, dz) -> FIELD.translate(dx, dz) }
            boss.opPlayer2(player)
            log =
                BossFightLog(this, boss, FightWorld.repo, series, corners, engage = { boss.opPlayer2(player) }).record()
            assertTrue(boss.isSlotAssigned, "$npc is gone")
        }
        return checkNotNull(log) { "$npc: ${series.name} wasn't recorded" }
    }

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        const val SHOWN = 25
        val FIELD = CoordGrid(6400, 6400)

        val LOW_DEFENCE = CombatStats(attack = 60, strength = 60, defence = 1, hitpoints = 99, ranged = 60, magic = 1, prayer = 60)
        val ARMOURED = CombatStats(attack = 75, strength = 75, defence = 75, hitpoints = 99, ranged = 75, magic = 75, prayer = 75)
        val RUNE =
            mapOf(
                Wearpos.Hat to "rune_full_helm",
                Wearpos.Torso to "rune_platebody",
                Wearpos.Legs to "rune_platelegs",
                Wearpos.LeftHand to "rune_kiteshield",
                Wearpos.RightHand to "abyssal_whip",
            )

        val SERIES =
            listOf(
                FightSeries("near, no defence", near = true, attacks = 2_000, levels = LOW_DEFENCE),
                FightSeries("near, rune armour, levels 75", near = true, attacks = 2_000, levels = ARMOURED, worn = RUNE, start = 1_000_000),
                FightSeries("near, protection prayers", near = true, attacks = 400, levels = LOW_DEFENCE, protected = true, start = 2_000_000),
                FightSeries("away, no defence", near = false, attacks = 100, levels = LOW_DEFENCE, start = 3_000_000),
            )
    }
}
