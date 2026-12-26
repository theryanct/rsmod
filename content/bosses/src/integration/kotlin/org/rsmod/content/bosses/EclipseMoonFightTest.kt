@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.manager.PlayerAccuracyOverrides
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.freeze.FrozenClicks
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.moons.EclipseMoon
import org.rsmod.content.bosses.moons.LunarChestScript
import org.rsmod.content.bosses.moons.Moon
import org.rsmod.content.bosses.moons.MoonsOfPerilScript
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossHitOnHimEvent
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Eclipse Moon (specs/eclipse_moon.toml, moons/MoonsOfPeril.kt, moons/EclipseMoon.kt) in her chamber, spawned by the
 * arena (on_entry), with the real combat scripts. Wiki "Eclipse Moon", "Moons of Peril/Strategies" (Eclipse Moon):
 * - Her curse makes a player's attacks glance: "reduce your max hit by 12 (8 during the Clone phase) ... a random chance
 *   scaling up to 100% at 100 stacks of the curse". The cut is on her own fight's max hit only.
 * - Flat armour 6, "reduced to 4 during her Clone special attack", where "Only melee weapons will damage the boss".
 * - Searing Rays: behind the shield a ray hurts her (never below 1); in the open it hurts the player and adds curse.
 * - Clones: the player is bound; facing a clone parries it (an attack back at her), else it hits.
 * - She stands on her spawn; her kill sends the player to the Earthbound Cavern (no Blood Moon kill yet).
 */
@Execution(ExecutionMode.SAME_THREAD)
class EclipseMoonFightTest {
    class Deps
    @Inject
    constructor(
        val npcs: NpcList,
        val npcTypes: NpcTypeList,
        val clock: MapClock,
        val varbits: VarBitTypeList,
        val ai: AiPlayerInteractions,
    )

    /* The curse's glance (PlayerAccuracyOverrides.registerMaxHitCut) */

    @Test
    fun GameTestState.`at 100 curse every attack glances, at 0 none does`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fighter = script().fighter(fight(boss), player)
            fighter.curse = EclipseMoon.GLANCE_ALWAYS
            repeat(ROLLS) { check(cut(boss) == MAX - EclipseMoon.GLANCE) { "a max of $MAX at 100 curse: ${cut(boss)}" } }
            assertMessageSent(EclipseMoon.GLANCE_MESSAGE)
            fighter.curse = 0
            repeat(ROLLS) { check(cut(boss) == MAX) { "a max of $MAX at 0 curse: ${cut(boss)}" } }
        }

    @Test
    fun GameTestState.`in her Clones a glance takes 8`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            special(fight, clones = true)
            script().fighter(fight, player).curse = EclipseMoon.GLANCE_ALWAYS
            check(cut(boss) == MAX - EclipseMoon.GLANCE_CLONES) { "a max of $MAX in her Clones: ${cut(boss)}" }
        }

    /** Her rule answers for her own fight alone: another npc's max is untouched at 100 curse; a cut of 0 is no rule. */
    @Test
    fun GameTestState.`her glance never cuts another npc's max, and a cut of 0 is no rule`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            script().fighter(fight(boss), player).curse = EclipseMoon.GLANCE_ALWAYS
            val other = Npc(deps.npcTypes.values.first { it.internalName == OTHER_NPC }, boss.coords.translate(0, -10))
            repeat(ROLLS) { check(cut(other) == MAX) { "$OTHER_NPC's max of $MAX cut to ${cut(other)}" } }
            script().fighter(fight(boss), player).curse = 0
            PlayerAccuracyOverrides.registerMaxHitCut(ZERO_RULE) { _, _, _ -> 0 }
            try {
                check(cut(other) == MAX) { "a cut of 0 changed $OTHER_NPC's max: ${cut(other)}" }
                check(cut(boss) == MAX) { "a cut of 0 changed her max: ${cut(boss)}" }
            } finally {
                PlayerAccuracyOverrides.remove(ZERO_RULE)
            }
        }

    /* Her armour and her hit_hook */

    @Test
    fun GameTestState.`her armour takes 6, and 4 in her Clones, where only melee hurts her`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            check(taken(boss, HitType.Melee) == HIT - 6) { "melee outside her Clones" }
            check(taken(boss, HitType.Ranged) == HIT - 6) { "ranged outside her Clones" }
            special(fight(boss), clones = true)
            check(taken(boss, HitType.Melee) == HIT - EclipseMoon.CLONES_ARMOUR) { "melee in her Clones" }
            check(taken(boss, HitType.Ranged) == 0) { "ranged hurt her in her Clones" }
            check(taken(boss, HitType.Magic) == 0) { "magic hurt her in her Clones" }
        }

    /** The Blue Moon, without a hit_hook: her -5 armour as before, and no hook asked. */
    @Test
    fun GameTestState.`a Moon without the hit_hook key is unchanged`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, HookRecorder::class) { deps ->
            val boss = enter(deps, Moon.Blue)
            hooked.clear()
            check(taken(boss, HitType.Melee) == HIT + 5) { "the Blue Moon's melee" }
            check(taken(boss, HitType.Magic) == HIT) { "the Blue Moon's magic" }
            check(hooked.isEmpty()) { "a hit_hook was asked for the Blue Moon: $hooked" }
        }

    /** hit_hook beside another rule for hits on him is refused, and one that isn't a hook's name isn't read. */
    @Test
    fun `a hit_hook that could never work is refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("hooked", text)).joinToString("; ")
        check("hit_hook" !in problems(HOOKED)) { "the good spec: ${problems(HOOKED)}" }
        val beside = HOOKED.replace("hit_hook = \"h\"\n", "hit_hook = \"h\"\nhurt_by = [\"melee\"]\n")
        check("hit_hook can't go with" in problems(beside)) { "hit_hook beside hurt_by: ${problems(beside)}" }
        val notAName = runCatching { BossSpecLoader.parseText("hooked", HOOKED.replace("hit_hook = \"h\"", "hit_hook = 3")) }
        check(notAName.exceptionOrNull() is BossSpecException) { "a hit_hook of 3 was read: $notAName" }
    }

    /* Searing Rays */

    @Test
    fun GameTestState.`searing rays hurt her behind the shield and the player in the open`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            special(fight, clones = false)
            val shield = checkNotNull(script().shieldOf(fight)) { "no shield" }
            check(player.coords == behind(shield.coords)) { "shoved to ${player.coords}, not behind the shield at ${shield.coords}" }
            val herStart = boss.hitpoints
            repeat(RAY_WATCH) {
                player.placeAt(behind(shield.coords))
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                check(player.hitpoints == PLAYER_HP) { "a ray hit the player behind the shield" }
            }
            check(boss.hitpoints < herStart) { "no ray hurt her while the player stood behind the shield" }
            val curse = script().fighter(fight, player).curse
            var hurt = false
            repeat(RAY_WATCH) {
                player.placeAt(Moon.Eclipse.southWest.translate(-OPEN, -OPEN))
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                if (player.hitpoints < PLAYER_HP) hurt = true
            }
            check(hurt) { "no ray hit the player in the open" }
            check(script().fighter(fight, player).curse > curse) { "the rays added no curse" }
        }

    /* Clones */

    @Test
    fun GameTestState.`bound in her Clones, a clone faced is parried and one not faced hits`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, AttackRecorder::class) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            strong()
            PlayerAccuracyOverrides.registerMaxHit(MAX_RULE) { _, npc, _, _ -> npc === boss }
            try {
                // Only her script's hold keeps her from attacking (and retaliating on the parry) from here on.
                boss.actionDelay = 0
                special(fight, clones = true)
                check(player.isFrozen()) { "not bound in her Clones" }
                attacks.clear()
                // Faced: parried, the player's attack goes back at her.
                val faced = nextClone(fight)
                FrozenClicks.record(player, player.coords.translate(dir(faced).first * 3, dir(faced).second * 3))
                val herBefore = boss.hitpoints
                val hp = player.hitpoints
                waitFor(fight, faced)
                check(player.hitpoints == hp) { "a faced clone hit the player" }
                check(boss.hitpoints < herBefore) { "the parry's attack never hurt her" }
                // Not faced: it hits.
                val next = nextClone(fight)
                FrozenClicks.record(player, player.coords.translate(-dir(next).first * 3, -dir(next).second * 3))
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                waitFor(fight, next)
                check(player.hitpoints < PLAYER_HP) { "a clone not faced never hit" }
                check(attacks.isEmpty()) { "she attacked in her Clones: ${attacks.size}" }
            } finally {
                PlayerAccuracyOverrides.remove(MAX_RULE)
            }
        }

    /* She and her kill */

    @Test
    fun GameTestState.`she stays on her spawn with the player under her`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val spawn = boss.coords
            check(spawn == Moon.Eclipse.southWest) { "she spawned at $spawn, not ${Moon.Eclipse.southWest}" }
            boss.opPlayer2(player, deps.ai)
            player.placeAt(spawn.translate(MoonsOfPerilScript.MOON_SIZE / 2, MoonsOfPerilScript.MOON_SIZE / 2))
            repeat(UNDER_TICKS) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                check(boss.coords == spawn) { "she moved to ${boss.coords} from $spawn" }
            }
        }

    @Test
    fun GameTestState.`her kill marks her subdued and leads to the Earthbound Cavern`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            boss.hitpoints = 1
            boss.heroPoints(player, 1)
            boss.queueHit(player, 1, HitType.Magic, 1)
            advance(ticks = DEATH_TICKS + MoonsOfPerilScript.LEAVE_TICKS)
            check(player.vars[deps.varbits.values.first { it.internalName == SUBDUED }] == 1) { "not subdued" }
            check(player.coords == MoonsOfPerilScript.EARTHBOUND_CAMP) { "at ${player.coords} after her kill" }
        }

    /** Every attack of hers (NvPCombat's NpcAttackHitEvent). */
    class AttackRecorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> { if (npc.type.internalName == MAIN) attacks += this }
        }
    }

    /** Every hit_hook asked. */
    class HookRecorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<BossHitOnHimEvent> { hooked += name }
        }
    }

    private fun GameTestScope.cut(npc: Npc): Int = PlayerAccuracyOverrides.cutMaxHit(player, npc, "melee", MAX)

    /** What a [type] hit of [HIT] from the player takes off [boss]. */
    private fun GameTestScope.taken(boss: Npc, type: HitType): Int {
        boss.hitpoints = boss.baseHitpointsLvl
        boss.queueHit(player, 1, type, HIT)
        advance(ticks = HIT_TICKS)
        return boss.baseHitpointsLvl - boss.hitpoints
    }

    private fun GameTestScope.strong() {
        for (stat in listOf(stats.attack, stats.strength)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
    }

    private fun GameTestScope.special(fight: MoonsOfPerilScript.Fight, clones: Boolean) {
        fight.fullMoonNext = clones
        script().special(fight)
    }

    private fun GameTestScope.nextClone(fight: MoonsOfPerilScript.Fight): Npc {
        repeat(CLONE_WAIT) {
            script().clonesOf(fight).firstOrNull()?.let { return it }
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            advance(ticks = 1)
        }
        error("no clone came in $CLONE_WAIT ticks")
    }

    /** Until [clone] has attacked (it goes), and its hit has landed. */
    private fun GameTestScope.waitFor(fight: MoonsOfPerilScript.Fight, clone: Npc) {
        repeat(CLONE_WAIT) {
            if (clone !in script().clonesOf(fight)) {
                advance(ticks = HIT_TICKS)
                return
            }
            advance(ticks = 1)
        }
        error("the clone never attacked")
    }

    private fun GameTestScope.dir(clone: Npc): Pair<Int, Int> =
        (clone.coords.x - player.coords.x).sign to (clone.coords.z - player.coords.z).sign

    /** One step further from her than the shield's tile (diagonal at a corner). */
    private fun behind(shield: CoordGrid): CoordGrid {
        val sw = Moon.Eclipse.southWest
        val last = MoonsOfPerilScript.MOON_SIZE - 1
        val dx = if (shield.x < sw.x) -1 else if (shield.x > sw.x + last) 1 else 0
        val dz = if (shield.z < sw.z) -1 else if (shield.z > sw.z + last) 1 else 0
        check(max(abs(dx), abs(dz)) == 1) { "the shield at $shield is on her" }
        return shield.translate(dx, dz)
    }

    private fun script(): MoonsOfPerilScript = checkNotNull(MoonsOfPerilScript.live) { "the Moons' script isn't running" }

    private fun fight(boss: Npc): MoonsOfPerilScript.Fight = checkNotNull(script().fightOf(boss)) { "no fight" }

    private fun GameTestScope.enter(deps: Deps, moon: Moon = Moon.Eclipse): Npc {
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = CLOCK_WARMUP)
        BossArenas.enter(player, moon.key)
        val name = if (moon == Moon.Eclipse) MAIN else BLUE
        val boss =
            checkNotNull(deps.npcs.firstOrNull { it.type.internalName == name && it.isSlotAssigned && it.hitpoints > 0 }) {
                "no $name spawned"
            }
        boss.infoProtocol = ObservedNpcInfo
        boss.regenClock = Int.MAX_VALUE
        // The tests' own hits only: she makes none of hers.
        // A finite hold: canRetaliate adds to her action delay, and Int.MAX_VALUE would overflow there.
        boss.actionDelay = deps.clock.cycle + TEST_HOLD
        checkNotNull(script().fightOf(boss)) { "her arena's spawn started no fight" }
        player.placeAt(script().glyph(fight(boss)))
        return boss
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        const val MAIN = "pmoon_boss_eclipse_moon"
        const val BLUE = "pmoon_boss_blue_moon"
        const val SUBDUED = "pmoon_boss_eclipse_dead"
        const val OTHER_NPC = "chaos_fanatic"
        const val ZERO_RULE = "EclipseMoonFightTest.zero"
        const val MAX_RULE = "EclipseMoonFightTest.max"
        const val PLAYER_HP = 99
        /** Longer than any test here. */
        const val TEST_HOLD = 100_000
        const val CLOCK_WARMUP = 10
        const val MAX = 40
        const val ROLLS = 50
        const val HIT = 20
        const val HIT_TICKS = 2
        /** A few of her rays (specs/eclipse_moon.toml ray_every_ticks 2). */
        const val RAY_WATCH = 10
        /** How far south-west of her 5x5 the open tile is: off the shield's ring and the tile behind it. */
        const val OPEN = 6
        /** Her clones' spawn and attack, with room (clone_every_ticks 3, clone_attack_ticks 2). */
        const val CLONE_WAIT = 12
        const val UNDER_TICKS = 12
        /** Her death seq, the hit's tick and room. */
        const val DEATH_TICKS = 10
        val attacks = mutableListOf<NpcAttackHitEvent>()
        val hooked = mutableListOf<String>()

        /** A spec with the hit_hook key and nothing else for hits on him. */
        val HOOKED: String =
            "key = \"hooked\"\ndisplay = \"Hooked\"\nindex = 97\nkc_key = \"keys\"\nwiki_page = \"Keys\"\n" +
                "hooks = [\"spec_attacks\", \"h\"]\n[npc]\nmain = \"$OTHER_NPC\"\nhit_hook = \"h\"\n" +
                "[stats.normal]\nhitpoints = 485\n" +
                "[[attacks]]\nname = \"magic\"\nstyle = \"magic\"\nmax_hit = 48\nrange = 10\nspeed = 5\n"

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("PvNCombatScript"),
                script("NvPCombatScript"),
                script("NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PlayerDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                LunarChestScript::class,
                BossSpecEngineScript::class,
                BossArenaScript::class,
                BossMovesScript::class,
                MoonsOfPerilScript::class,
            )
    }
}
