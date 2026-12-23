package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid

/**
 * `every_attacks` (rsmod-backlog#1337, for Cerberus): a special on fixed attacks of the fight, counted from its first
 * attack, gated by `hp_below`, one per attack by `priority`, `skip_percent` a plain attack instead. The count is
 * driven here the way the engine does: [BossSpecAttacks.countFightAttack] for a plain attack (NpcAttackHitEvent),
 * [BossSpecAttacks.countSpecialAttack] when the due special is the attack.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossEveryAttacksTest {
    class Deps @Inject constructor(val attacks: BossSpecAttacks, val npcTypes: NpcTypeList)

    @Test
    fun GameTestState.`the lowest priority fires on its attack and the others due on it don't come later`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val (spec, boss) = deps.fight(COUNTED)
            boss.hitpoints = MID
            val fired = fight(deps.attacks, boss, attacks = 22)
            // Triple: every 10 from attack 1 (1, 11, 21). Souls: every 7 (7, 14, 21). On 21 both are due: triple's
            // priority is lower, and souls doesn't come on 22 instead.
            assertTrue(fired == mapOf(1 to "triple", 7 to "souls", 11 to "triple", 14 to "souls", 21 to "triple")) { "fired: $fired" }
            assertTrue(deps.attacks.fightAttacks(boss) == 22) { "counted ${deps.attacks.fightAttacks(boss)}" }
            deps.attacks.resetFight(spec)
        }

    @Test
    fun GameTestState.`hitpoints exactly at hp_below aren't below it, and healing back above stops it`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val (spec, boss) = deps.fight(COUNTED)
            boss.hitpoints = HP_BELOW
            val at = fight(deps.attacks, boss, attacks = 7)
            assertTrue(at[7] == null) { "souls at hitpoints = hp_below: $at" }
            boss.hitpoints = HP_BELOW - 1
            val below = fight(deps.attacks, boss, attacks = 7)
            assertTrue(below[14] == "souls") { "souls below hp_below: $below" }
            boss.hitpoints = HP_BELOW + 50
            val healed = fight(deps.attacks, boss, attacks = 7)
            assertTrue("souls" !in healed.values) { "souls after healing above hp_below: $healed" }
            deps.attacks.resetFight(spec)
        }

    @Test
    fun GameTestState.`the count starts again with the fight`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val (spec, boss) = deps.fight(COUNTED)
            boss.hitpoints = MID
            fight(deps.attacks, boss, attacks = 5)
            assertTrue(deps.attacks.fightAttacks(boss) == 5) { "counted ${deps.attacks.fightAttacks(boss)}" }
            deps.attacks.resetFight(spec)
            assertTrue(deps.attacks.fightAttacks(boss) == 0) { "reset kept ${deps.attacks.fightAttacks(boss)}" }
            val fired = fight(deps.attacks, boss, attacks = 7)
            assertTrue(fired[1] == "triple" && fired[7] == "souls" && fired.size == 2) { "after the reset: $fired" }
            deps.attacks.resetFight(spec)
        }

    /**
     * A world boss with no [arena] (the Tormented Demon: his fire bomb is his 10th attack): killed mid-fight, the one
     * that respawns counts from his first attack again. BossArenas indexed its spawn hooks only for specs with an
     * [arena], so this count went on into the respawn (W2 12-22).
     */
    @Test
    fun GameTestState.`a boss with no arena counts from his first attack again after a respawn`() =
        runInjectedGameTest(Deps::class, Module, BossArenaScript::class, NpcDeathScript::class) { deps ->
            val spec = BossSpecLoader.loadAll().first { it.key == "tormented_demon" }
            check(spec.arena.southWest == null) { "the Tormented Demon has an [arena] now: pick another spec" }
            deps.attacks.registerCounted(spec)
            for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(WORLD.translate(dx, dz))
            val td = Npc(deps.npcTypes.values.first { it.internalName == spec.npc.main }, WORLD)
            npcRepo.add(td, Int.MAX_VALUE)
            repeat(4) { deps.attacks.countFightAttack(td) }
            assertTrue(deps.attacks.fightAttacks(td) == 4) { "counted ${deps.attacks.fightAttacks(td)}" }
            npcRepo.despawn(td, RESPAWN_TICKS)
            advance(ticks = RESPAWN_TICKS + 2)
            assertTrue(td.isSlotAssigned) { "no respawn" }
            assertTrue(deps.attacks.fightAttacks(td) == 0) { "the respawn kept ${deps.attacks.fightAttacks(td)} attacks" }
            deps.attacks.countFightAttack(td)
            assertTrue(deps.attacks.fightAttacks(td) == 1) { "after the respawn: ${deps.attacks.fightAttacks(td)}" }
            deps.attacks.resetFight(spec)
        }

    @Test
    fun GameTestState.`skip_percent 0 never skips and 100 always does`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            for ((percent, fires) in listOf(0 to true, 100 to false)) {
                val (spec, boss) = deps.fight(COUNTED.replace("skip_percent = 50", "skip_percent = $percent"))
                boss.hitpoints = LOW
                val fired = fight(deps.attacks, boss, attacks = 30)
                assertTrue(fired.values.contains("lava") == fires) { "skip_percent $percent: $fired" }
                deps.attacks.resetFight(spec)
            }
        }

    @Test
    fun `every_attacks that could never work is refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("counted", text)).joinToString("; ")
        check(problems(COUNTED).isEmpty()) { "the good spec: ${problems(COUNTED)}" }
        val bad =
            mapOf(
                "at is from 0" to COUNTED.replace("every_attacks = 10, at = 1", "every_attacks = 10, at = 10"),
                "every_attacks is a number from 1" to COUNTED.replace("every_attacks = 10, at = 1", "every_attacks = 0"),
                "skip_percent is from 0 to 100" to COUNTED.replace("skip_percent = 50", "skip_percent = 101"),
                "hp_below is from 1" to COUNTED.replace("hp_below = 400", "hp_below = 601"),
                "different priorities" to COUNTED.replace("priority = 2", "priority = 1"),
                "needs every_attacks" to COUNTED.replace("every_attacks = 7, hp_below", "on_attack_percent = 5, hp_below"),
                "can't go with after_attacks" to
                    COUNTED + "[[specials]]\nname = \"later\"\ntrigger = { after_attacks = [3, 5] }\neffect = \"aoe_tiles\"\n" +
                        "telegraph_ticks = 2\nparams = { damage = [1, 2] }\n",
                "exactly one attack" to COUNTED.replace("special = \"lava\"\n", ""),
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
    }

    /** The boss of [text], registered with [attacks]; a fresh npc that never fought. */
    private fun Deps.fight(text: String): Pair<BossSpec, Npc> {
        val spec = BossSpecLoader.parseText("counted", text)
        attacks.registerCounted(spec)
        attacks.resetFight(spec)
        val npc = Npc(npcTypes.values.first { it.internalName == spec.npc.main }, CoordGrid(3200, 3200))
        return spec to npc
    }

    /**
     * [attacks] more attacks of [boss], each the special due on it or a plain one, counted the engine's way. The
     * special fired on each attack, by its number in the fight (from 1).
     */
    private fun fight(engine: BossSpecAttacks, boss: Npc, attacks: Int): Map<Int, String> {
        val fired = LinkedHashMap<Int, String>()
        BossSpecEngine.alwaysTrigger = false
        repeat(attacks) {
            val n = engine.fightAttacks(boss) + 1
            val due = engine.dueSpecial(boss)
            if (due != null) {
                fired[n] = due.name
                engine.countSpecialAttack(boss, due)
            } else {
                engine.countFightAttack(boss)
            }
        }
        return fired
    }

    private object Module : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private fun assertTrue(ok: Boolean, message: () -> String) = check(ok, message)

    private companion object {
        /** Open map, far from any boss arena. */
        val WORLD = CoordGrid(4100, 4400)
        const val RESPAWN_TICKS = 3
        const val HP_BELOW = 400
        /** Below every hp_below of [COUNTED]. */
        const val LOW = 100
        /** Below souls' hp_below, above lava's. */
        const val MID = 300

        /**
         * Shaped like Cerberus (600 hitpoints): a triple attack every 10 attacks from the first, souls every 7 below 400
         * hitpoints, lava every 10 at attack 5 below 200, half of them skipped.
         */
        const val COUNTED =
            "key = \"counted\"\nindex = 99\ndisplay = \"Counted\"\nkc_key = \"counted\"\nwiki_page = \"Counted\"\nhooks = [\"spec_attacks\"]\n" +
                "[npc]\nmain = \"cerberus_attacking\"\n[stats.normal]\nhitpoints = 600\n" +
                "[[attacks]]\nname = \"bite\"\nstyle = \"melee_slash\"\nmax_hit = 23\nspeed = 6\n" +
                "[[attacks]]\nname = \"triple_attack\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 10\nspeed = 6\nspecial = \"triple\"\n" +
                "[[attacks]]\nname = \"souls_attack\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 10\nspeed = 6\nspecial = \"souls\"\n" +
                "[[attacks]]\nname = \"lava_attack\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 10\nspeed = 6\nspecial = \"lava\"\n" +
                "[[specials]]\nname = \"triple\"\ntrigger = { every_attacks = 10, at = 1, priority = 1 }\neffect = \"aoe_tiles\"\n" +
                "telegraph_ticks = 2\nparams = { damage = [1, 2] }\n" +
                "[[specials]]\nname = \"souls\"\ntrigger = { every_attacks = 7, hp_below = 400, priority = 2 }\neffect = \"aoe_tiles\"\n" +
                "telegraph_ticks = 2\nparams = { damage = [1, 2] }\n" +
                "[[specials]]\nname = \"lava\"\ntrigger = { every_attacks = 10, at = 5, hp_below = 200, priority = 3, skip_percent = 50 }\n" +
                "effect = \"aoe_tiles\"\ntelegraph_ticks = 2\nparams = { damage = [1, 2] }\n"
    }
}
