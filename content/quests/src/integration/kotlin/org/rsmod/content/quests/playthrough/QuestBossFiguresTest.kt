package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.config.refs.varps
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.gettingahead.GettingAhead
import org.rsmod.content.quests.idesofmilk.IdesOfMilk
import org.rsmod.content.quests.magearena.MageArena
import org.rsmod.content.quests.trollromance.TrollRomance
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * How hard and how often Arrg, Kolodion's five forms, the Headless Beast and the bull hit, in figures ([BossFightLog]), on an empty field with
 * their quest's script loaded. They choose between attacks, so a recording can't match line by line: the figures are
 * compared with what is written down in their tests.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestBossFiguresTest {
    /**
     * His melee against the 2,000 attacks a series recorded at 17cdc7b72, when it was all he had: one
     * every 4 ticks, 38 at most, damage in 92.05% (average of those 19.29) without defence and in 12.60% (18.81) in rune. The rocks
     * and the attacks through prayer are new; how often they come is ours (ArrgRulesTest).
     */
    @Test
    fun GameTestState.figures_of_arrg() {
        val (open, rune, protected, away) = figures("trollromance_arrg_attackable", TrollRomance::class, ARRG_SERIES)
        for ((table, hurts, average) in listOf(Triple(open, 92.05, 19.29), Triple(rune, 12.60, 18.81))) {
            val melee = table.damage("Melee")
            assertEquals(setOf(4), table.ticksBetweenAttacks(), "ticks between attacks")
            assertEquals(setOf(38), table.maxHits["melee"]?.toSet(), "the melee maximum the game works out")
            assertEquals(hurts, percent(melee.count { it > 0 }, melee.size), 4.0, "% of melee that does damage")
            assertEquals(average, melee.filter { it > 0 }.average(), average * 0.15, "average of melee that does damage")
        }
        assertEquals(58.33, percent(open.damage("Melee").size, open.attacks), 2.0, "% normal melee")
        assertEquals(29.17, percent(open.damage("Ranged").size, open.attacks), 2.0, "% normal rocks")
        assertEquals(12.50, percent(open.damage("Typeless").size, open.attacks), 2.0, "% able to go through prayer")
        val highest = listOf("Melee", "Ranged", "Typeless").map { open.damage(it).max() }
        assertEquals(listOf(38, 30, 38), highest, "the highest melee, rock and attack through prayer")
        assertEquals(33.33, percent(open.count("projectile: 276"), open.attacks), 2.0, "% with a rock in the air")
        assertEquals(open.count("projectile: 276"), open.count("anim: troll_rock_throw"), "throws and rocks")
        assertEquals(open.attacks - open.count("projectile: 276"), open.count("anim: troll_attack"), "swings")
        for (blocked in listOf("Melee", "Ranged")) {
            assertTrue(protected.damage(blocked).size > 1_000, blocked)
            assertEquals(0, protected.damage(blocked).max(), "$blocked against protection prayers")
        }
        val through = protected.damage("Typeless")
        assertEquals(50.0, percent(through.count { it > 0 }, through.size), 8.0, "% of those able to that do damage")
        assertEquals(0, away.attacks, "attacks at a player he isn't next to")
    }

    @Test
    fun GameTestState.figures_of_kolodion_the_human() = kolodion("kolhuman", "human_caststrike", speed = 7, open = 79.45, rune = 17.50)

    @Test
    fun GameTestState.figures_of_kolodion_the_ogre() = kolodion("kologre", "giant_attack", speed = 7, open = 89.20, rune = 43.30)

    @Test
    fun GameTestState.figures_of_kolodion_the_spider() = kolodion("kolspider", "spider_update_attack_large", speed = 7, open = 91.25, rune = 58.00)

    @Test
    fun GameTestState.figures_of_kolodion_the_ghost() = kolodion("kolethereal", "human_caststrike", speed = 7, open = 86.45, rune = 28.25)

    /** His Magic was 80, and with that 91.95% and 61.25%; now it is the Wiki's 400, and the numbers are the accuracy formula's. */
    @Test
    fun GameTestState.figures_of_kolodion_the_demon() = kolodion("koldemon", "demon_attack", speed = 4, open = 94.2, rune = 87.8)

    /**
     * [open] and [rune]: in how many % of his attacks a series of 2,000 recorded at 17cdc7b72 did damage, without
     * defence and in rune. He had one spell then; that he has three, equally often, is ours (KolodionRulesTest).
     */
    private fun GameTestState.kolodion(npc: String, anim: String, speed: Int, open: Double, rune: Double) {
        val tables = figures(npc, MageArena::class, KOLODION_SERIES)
        val (bare, armoured, protected, away) = tables
        for ((table, hurts) in listOf(bare to open, armoured to rune)) {
            val spells = table.damage("Magic")
            assertEquals(table.attacks, spells.size, "nothing but magic")
            assertEquals(setOf(speed), table.ticksBetweenAttacks(), "ticks between attacks")
            assertEquals(20, spells.max(), "the hardest hit")
            assertEquals(hurts, percent(spells.count { it > 0 }, spells.size), 5.0, "% that does damage")
            assertEquals(10.5, spells.filter { it > 0 }.average(), 1.5, "average of those")
            for (spell in GOD_SPELLS) assertEquals(33.33, percent(table.count("effect on player: $spell"), table.attacks), 4.0, "% with effect $spell")
        }
        assertEquals(0, protected.damage("Magic").max(), "against Protect from Magic")
        assertEquals(away.attacks, away.damage("Magic").size, "from afar")
        for (table in tables) {
            assertEquals(table.attacks, table.count("anim: $anim"), "casts")
            assertEquals(0, table.count("projectile"), "projectiles")
            for (other in listOf("levels drained", "frozen", "run energy", "special energy")) assertEquals(0, table.count(other), other)
        }
    }

    /**
     * His melee against 2,000 attacks a series recorded at d914bccd1, when it was all he had: damage in 84.90% (4.65 on
     * average, misses counted) without defence and in 10.75% in rune. The rock is new: after 4 or 5 attacks (ours), 12 to
     * 16 to a player who stays (Wiki).
     */
    @Test
    fun GameTestState.figures_of_the_headless_beast() {
        val logs = recordings("ga_beast", GettingAhead::class, KOLODION_SERIES)
        melee(logs, open = 84.90, average = 4.65, rune = 10.75, most = 10)
        for (log in logs.filter { it.near }) {
            assertEquals((12..16).toSet(), log.hits("Typeless").toSet(), "what a rock does")
            assertEquals(setOf(4, 5), log.attacksBefore("anim bear_headless_beast_stomp").toSet(), "attacks before a rock")
        }
        assertEquals(0, logs.last().table.count("anim: "), "what he does when he can't reach them")
    }

    /**
     * His melee against 2,000 attacks a series recorded at d914bccd1, when it was all he had: damage in 59.40% (1.21 on
     * average, misses counted) without defence and in 2.40% in rune. The specials are new: the first after three attacks,
     * the others after 1 to 6, in turn (Wiki), 15 to 19 to a player with 99 Hitpoints who stays.
     */
    @Test
    fun GameTestState.figures_of_the_bull() {
        val logs = recordings("cowboss_unnamed", IdesOfMilk::class, KOLODION_SERIES)
        melee(logs, open = 59.40, average = 1.21, rune = 2.40, most = 3)
        for (log in logs.filter { it.near }) {
            assertEquals((15..19).toSet(), log.hits("Typeless").toSet(), "what a special does")
            assertEquals(3, log.attacksBefore("shout ").first(), "attacks before the first special")
            assertEquals((1..6).toSet(), log.attacksBefore("shout ").drop(1).toSet(), "attacks before each other special")
            // The same warning again without an attack between them: one special.
            val specials = ArrayList<Pair<String, Int>>()
            var attacked = true
            for (line in log.lines) {
                if (line.startsWith("hit Melee")) attacked = true
                if (!line.startsWith("shout ")) continue
                if (attacked) specials += line to 1 else specials += specials.removeLast().let { it.first to it.second + 1 }
                attacked = false
            }
            assertEquals(setOf(1), specials.filter { "growls" in it.first }.map { it.second }.toSet(), "charges at a time")
            // The last one may have been cut short.
            assertEquals((1..3).toSet(), specials.dropLast(1).filter { "snorts" in it.first }.map { it.second }.toSet(), "stomps at a time")
            // Later he may stand at the edge of the test field, where he can't charge any more.
            for ((one, next) in specials.take(12).zipWithNext()) assertTrue(one.first != next.first, "in turn: ${specials.take(12)}")
            val warned = log.table.count("shout: ")
            assertTrue(log.hits("Typeless").size in warned - 1..warned, "$warned warnings, ${log.hits("Typeless").size} hits")
        }
        assertEquals(0, logs.last().table.count("shout: "), "warnings when he can't reach them")
    }

    /** [open] and [rune]: in how many % of his swings he does damage, without defence and in rune. */
    private fun melee(logs: List<Recording>, open: Double, average: Double, rune: Double, most: Int) {
        val (bare, armoured, protected, away) = logs.map { it.hits("Melee") }
        assertEquals(open, percent(bare.count { it > 0 }, bare.size), 4.0, "% of melee that does damage")
        assertEquals(average, bare.average(), average * 0.1, "average of all melee")
        assertEquals(rune, percent(armoured.count { it > 0 }, armoured.size), 3.0, "% of melee that does damage in rune")
        assertEquals(most, bare.max(), "the hardest melee")
        assertEquals(0, protected.max(), "melee against Protect from Melee")
        assertEquals(0, away.size, "attacks at a player he isn't next to")
        assertEquals(0, logs.last().table.attacks, "anything at a player he isn't next to")
    }

    /** What is kept of a series: not the log itself, which holds a whole game world. [lines] are without their ticks. */
    private class Recording(val near: Boolean, val table: BossFightTable, val lines: List<String>) {
        fun hits(type: String): List<Int> =
            lines.filter { it.startsWith("hit $type ") }.map { it.removePrefix("hit $type ").substringBefore(' ').toInt() }

        /**
         * How many swings there are before each line beginning with [special], unless there are none. Counted by their
         * hits: the animation of a special that lands on the same tick covers a swing's.
         */
        fun attacksBefore(special: String): List<Int> {
            val counts = ArrayList<Int>()
            var attacks = 0
            for (line in lines) {
                if (line.startsWith("hit Melee")) attacks++
                if (line.startsWith(special) && attacks > 0) {
                    counts += attacks
                    attacks = 0
                }
            }
            return counts
        }
    }

    /**
     * Wiki "Mage Arena I": Iban Blast beats all five forms "in as few as 50 casts, even at level 60 Magic wearing only
     * Mystic robes", and at level 70 and up "only around 100" blast or wave spells do. Ours is below the first, so the
     * Wiki doesn't settle how the demon resists spells. With his Defence level (KolodionNpcEditor, ours) the fight stays
     * as long as it was with his old 80 Magic, some 37 casts; with 400 it is about 80. Iban Blast's 25 at most are 12.5 on
     * average; counted without what the last hit on a form has too much.
     */
    @Test
    fun GameTestState.`a level 60 mage needs about as many casts of Iban Blast as before for all five forms`() {
        val scripts = CombatScripts.scripts + listOf(TempSpawnsScript::class, MageArena::class)
        val modules = StrictScripts.childModule(all = false, extra = CombatScripts.MODULES)
        runInjectedGameTest(Deps::class, modules, *scripts.toTypedArray()) { deps ->
            allocZoneCollision(FIELD)
            player.placeAt(FIELD)
            for ((stat, level) in MAGE.levels) player.setBaseLevel(stat, level)
            for ((stat, level) in MAGE.levels) player.setCurrentLevel(stat, level)
            fun obj(name: String) = objTypes.values.first { it.internalName == name }
            for ((pos, name) in MYSTIC) player.worn[pos.slot] = InvObj(obj(name))
            val casts =
                listOf("kolhuman", "kologre", "kolspider", "kolethereal", "koldemon").associateWith { form ->
                    val npc = spawnNpc(FIELD.translate(2, 0), npcTypes.values.first { it.internalName == form })
                    val lands = deps.accuracy.getSpellHitChance(player, npc, obj("50_iban_blast"), null, false) / 10_000.0
                    val hits = deps.accuracy.getMagicHitChance(npc, player) / 10_000.0
                    println("$form: Iban Blast lands ${lands * 100}%, his spells ${hits * 100}%")
                    npc.baseHitpointsLvl / (12.5 * lands)
                }
            println("casts $casts, ${casts.values.sum()} in all")
            assertTrue(casts.values.sum() in 35.0..60.0, "$casts")
        }
    }

    private fun percent(part: Int, all: Int): Double = part * 100.0 / all

    class Deps @Inject constructor(val accuracy: AccuracyFormulae)

    private fun GameTestState.figures(
        npc: String,
        quest: KClass<out PluginScript>,
        all: List<FightSeries>,
    ): List<BossFightTable> = recordings(npc, quest, all).map { it.table }

    private fun GameTestState.recordings(
        npc: String,
        quest: KClass<out PluginScript>,
        all: List<FightSeries>,
    ): List<Recording> {
        println("FIGURES-BEGIN $npc")
        val logs = all.map { series ->
            val log = fight(npc, quest, series)
            log.table.print().forEach(::println)
            log.lines.take(SHOWN).forEach { println("    $it") }
            if (series.near) assertEquals(series.attacks, log.table.attacks, "$npc, ${series.name}: attacks")
            Recording(log.nextToTheBoss, log.table, log.lines.map { it.substringAfter(' ') })
        }
        println("FIGURES-END $npc")
        return logs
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

        /** The cache's saradomin_lightning, gunthix_claw and zamorak_flame. */
        val GOD_SPELLS = listOf(76, 77, 78)
        val MAGE = CombatStats(attack = 40, strength = 40, defence = 40, hitpoints = 60, ranged = 1, magic = 60, prayer = 37)
        val MYSTIC =
            mapOf(
                Wearpos.Hat to "mystic_hat",
                Wearpos.Torso to "mystic_robe_top",
                Wearpos.Legs to "mystic_robe_bottom",
                Wearpos.Hands to "mystic_gloves",
                Wearpos.Feet to "mystic_boots",
                Wearpos.RightHand to "ibanstaff",
            )

        val KOLODION_SERIES =
            listOf(
                FightSeries("near, no defence", near = true, attacks = 2_000, levels = LOW_DEFENCE),
                FightSeries("near, rune armour, levels 75", near = true, attacks = 2_000, levels = ARMOURED, worn = RUNE, start = 1_000_000),
                FightSeries("near, protection prayers", near = true, attacks = 300, levels = LOW_DEFENCE, protected = true, start = 2_000_000),
                FightSeries("away, no defence", near = false, attacks = 50, levels = LOW_DEFENCE, start = 3_000_000),
            )
        val ARRG_SERIES =
            listOf(
                FightSeries("near, no defence", near = true, attacks = 10_000, levels = LOW_DEFENCE),
                FightSeries("near, rune armour, levels 75", near = true, attacks = 10_000, levels = ARMOURED, worn = RUNE, start = 1_000_000),
                FightSeries("near, protection prayers", near = true, attacks = 4_000, levels = LOW_DEFENCE, protected = true, start = 2_000_000),
                FightSeries("away, no defence", near = false, attacks = 100, levels = LOW_DEFENCE, start = 3_000_000),
            )
    }
}
