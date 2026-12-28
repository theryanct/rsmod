package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.fightcaves.FightCavesScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.wildbears.WildBearsScript
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.banked
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.recipefordisaster.finale.AgrithNaNa
import org.rsmod.content.quests.recipefordisaster.finale.CulinaromancerFight
import org.rsmod.content.quests.recipefordisaster.finale.Dessourt
import org.rsmod.content.quests.recipefordisaster.finale.Flambeed
import org.rsmod.content.quests.recipefordisaster.finale.GelatinnothMother
import org.rsmod.content.quests.recipefordisaster.finale.Karamel
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Bosses fight exactly as they did when they were recorded ([BossFightLog], `boss-baseline/<boss>.txt`): the
 * finale's bosses before they moved to the boss template, and the eleven bosses that use the template's attack
 * code or its delayed specials before that code was shared. The random numbers are the same every time, so any difference is a change
 * in what a player notices.
 *
 * Set by hand: where the player stands, their levels and equipment (given back every tick), and the
 * protection prayers, which the finale's arena doesn't let a player turn on. The eleven bosses stand on an empty
 * field, without their own lairs, deaths or second forms' scripts.
 *
 * To record a boss on purpose: run its test, and keep what it prints between BOSS-BASELINE-BEGIN and -END.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossBaselineTest {
    @Test fun GameTestState.flambeed_fights_as_recorded() = recorded(FLAMBEED)

    @Test fun GameTestState.karamel_fights_as_recorded() = recorded(KARAMEL)

    @Test fun GameTestState.culinaromancer_fights_as_recorded() = recorded(CULINAROMANCER)

    @Test fun GameTestState.agrith_na_na_fights_as_recorded() = recorded(AGRITH)

    @Test fun GameTestState.dessourt_fights_as_recorded() = recorded(DESSOURT)

    @Test fun GameTestState.gelatinnoth_mother_fights_as_recorded() = recorded(MOTHER)

    @Test fun GameTestState.chaos_elemental_fights_as_recorded() = recorded("chaoselemental")

    @Test fun GameTestState.chaos_fanatic_fights_as_recorded() = recorded("chaos_fanatic")

    @Test fun GameTestState.crazy_archaeologist_fights_as_recorded() = recorded("crazy_archaeologist")

    @Test fun GameTestState.brutus_fights_as_recorded() = recorded("cowboss")

    @Test fun GameTestState.vetion_fights_as_recorded() = recorded("vetion", "vetion_2")

    @Test fun GameTestState.calvarion_fights_as_recorded() = recorded("vetion_single", "vetion_2_single")

    @Test fun GameTestState.ahrim_fights_as_recorded() = recorded("barrows_ahrim")

    @Test fun GameTestState.guthan_fights_as_recorded() = recorded("barrows_guthan")

    @Test fun GameTestState.karil_fights_as_recorded() = recorded("barrows_karil")

    @Test fun GameTestState.torag_fights_as_recorded() = recorded("barrows_torag")

    @Test fun GameTestState.verac_fights_as_recorded() = recorded("barrows_verac")

    @Test fun GameTestState.callisto_fights_as_recorded() = recorded("callisto")

    @Test fun GameTestState.artio_fights_as_recorded() = recorded("callisto_singles")

    @Test fun GameTestState.tztok_jad_fights_as_recorded() = recorded(JAD, series = ENGINE_SERIES + JAD_PRAYER_SERIES)

    /** The recorder itself: a few attacks of every boss, twice the same, and nothing it should see missing. */
    @Test
    fun GameTestState.quick_recording_is_the_same_twice() {
        val found = Faults()
        for (boss in FINALE_BOSSES) {
            found.compare(boss.name) { boss.series.map { fight(boss, it.short()) } }
        }
        for (name in ENGINE_BOSSES) found.compare(name) { ENGINE_SERIES.map { fight(name, null, it.short()) } }
        found.compare("vetion_2") { listOf(fight("vetion", "vetion_2", ENGINE_SERIES.first().short())) }
        found.check()
    }

    /**
     * The boss engine runs along with a quest's boss, as it does live: each listens to the attacks itself, and
     * neither may do the other's effects, so everything happens once.
     */
    @Test
    fun GameTestState.the_boss_engine_leaves_a_quest_boss_alone() {
        for (boss in FINALE_BOSSES) {
            val series = boss.series.first().short()
            val alone = fight(boss, series)
            val together = fight(boss, series, BossToolkitScript::class, BossSpecEngineScript::class)
            assertEquals(alone.lines, together.lines, boss.name)
        }
    }

    private class Faults {
        private val faults = ArrayList<String>()

        fun compare(boss: String, record: () -> List<BossFightLog>) {
            val started = System.nanoTime()
            val once = record()
            val seconds = (System.nanoTime() - started) / 1e9
            once.flatMap { it.table.print() }.forEach(::println)
            once.first().lines.take(40).forEach(::println)
            println("$boss: ${once.sumOf { it.table.ticks }} ticks in $seconds s")
            val again = record()
            if (once.map { it.lines } != again.map { it.lines }) faults += "$boss: the second recording differs"
            for (fight in once) if (fight.nextToTheBoss && fight.table.attacks < SHORT) faults += "$boss: ${fight.table.print().first()}"
            if (once.sumOf { it.table.count("anim: ") } == 0) faults += "$boss: no animations"
            if (boss in THROWERS && once.sumOf { it.table.count("projectile: ") } == 0) faults += "$boss: no projectiles"
        }

        fun check() = assertEquals(emptyList<String>(), faults)
    }

    /* The finale's bosses, in their own arena */

    private class FinaleBossCase(
        val name: String,
        val npc: String,
        val script: KClass<out PluginScript>,
        val beaten: Int,
        val series: List<FightSeries>,
    )

    private fun GameTestState.recorded(case: FinaleBossCase) =
        BossBaseline.check(case.name, case.series.map { fight(case, it) })

    private fun GameTestState.fight(case: FinaleBossCase, series: FightSeries, vararg more: KClass<out PluginScript>): BossFightLog {
        var log: BossFightLog? = null
        finale(case.script, FightWorld::class, *more) {
            combat = true
            readyForFinale(beaten = case.beaten)
            enterArena()
            server("record ${series.name}") {
                val boss = checkNotNull(FinaleSight.npc(case.npc)) { "${case.name} isn't here" }
                val weapon = series.worn.getValue(Wearpos.RightHand)
                val weaponAt = { player: org.rsmod.game.entity.Player ->
                    "floor ${FinaleSight.onFloor(weapon)} bank ${player.banked(weapon)}"
                }
                log = BossFightLog(RfdFinaleSteps.scope, boss, FightWorld.repo, series, ARENA_CORNERS, weaponAt).record()
            }
        }
        return checkNotNull(log) { "${case.name}: ${series.name} wasn't recorded" }
    }

    /* The bosses of the template's attack code, on an empty field */

    class Deps @Inject constructor()

    private fun GameTestState.recorded(npc: String, secondForm: String? = null, series: List<FightSeries> = ENGINE_SERIES) {
        val fights = series.map { fight(npc, null, it) }
        val second = secondForm?.let { form -> series.map { fight(npc, form, it) } }.orEmpty()
        BossBaseline.check(npc, fights + second)
    }

    private fun GameTestState.fight(npc: String, form: String?, series: FightSeries): BossFightLog {
        var log: BossFightLog? = null
        val scripts =
            CombatScripts.scripts + listOf(BossToolkitScript::class, BossSpecEngineScript::class, FightWorld::class) +
                OWN_SCRIPTS[npc].orEmpty()
        val modules = StrictScripts.childModule(all = false, extra = CombatScripts.MODULES)
        runInjectedGameTest(Deps::class, modules, *scripts.toTypedArray()) {
            for (dx in -32..32 step 8) for (dz in -32..32 step 8) allocZoneCollision(FIELD.translate(dx, dz))
            player.placeAt(FIELD)
            player.setBossDifficulty(BossDifficulty.Normal)
            player.setBossAutoPrayer(false)
            // Auto Retaliate off: only the boss fights.
            player.setVarp(varps.option_nodef, 1)
            advance(ticks = 5)
            val type = npcTypes.values.first { it.internalName == npc }
            val boss = spawnNpc(FIELD.translate(2, 0), type)
            boss.infoProtocol = ShownNpcInfo
            BossArenas.adopt(boss)
            if (form != null) {
                val second = npcTypes.values.first { it.internalName == form }
                boss.transmog(second, Int.MAX_VALUE)
                boss.copyStats(second)
            }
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
        const val SHORT = 8
        const val WHIP = "abyssal_whip"
        val FIELD = CoordGrid(6400, 6400)
        val ARENA_CORNERS = listOf(1893 to 5348, 1907 to 5348, 1893 to 5362, 1907 to 5362).map { (x, z) -> CoordGrid(x, z, 2) }

        val ENGINE_BOSSES =
            listOf(
                "chaoselemental", "chaos_fanatic", "crazy_archaeologist", "cowboss", "vetion", "vetion_single",
                "barrows_ahrim", "barrows_guthan", "barrows_karil", "barrows_torag", "barrows_verac",
                "callisto", "callisto_singles", JAD,
            )

        const val JAD = "tzhaar_fightcave_swarm_boss"

        /** A boss whose attacks are his own script's, not the boss engine's: Callisto and Artio choose in WildBears. */
        val OWN_SCRIPTS: Map<String, List<KClass<out PluginScript>>> =
            mapOf(
                "callisto" to listOf(WildBearsScript::class),
                "callisto_singles" to listOf(WildBearsScript::class),
                JAD to listOf(FightCavesScript::class),
            )

        /** Bosses known to throw or shoot something the player sees. */
        val THROWERS = setOf("flambeed", "karamel", "culinaromancer", "agrith_na_na", "dessourt", "gelatinnoth_mother")

        val LOW_DEFENCE = CombatStats(attack = 60, strength = 60, defence = 1, hitpoints = 99, ranged = 60, magic = 1, prayer = 60)
        val ARMOURED = CombatStats(attack = 75, strength = 75, defence = 75, hitpoints = 99, ranged = 75, magic = 75, prayer = 75)
        val LEVEL_TWELVE = CombatStats(attack = 12, strength = 12, defence = 12, hitpoints = 99, ranged = 12, magic = 12, prayer = 12)

        val BARE = mapOf(Wearpos.RightHand to WHIP)
        val CHARGED = mapOf(Wearpos.RightHand to "toxic_blowpipe_loaded")
        val RUNE =
            mapOf(
                Wearpos.Hat to "rune_full_helm",
                Wearpos.Torso to "rune_platebody",
                Wearpos.Legs to "rune_platelegs",
                Wearpos.LeftHand to "rune_kiteshield",
                Wearpos.RightHand to WHIP,
            )

        val COMMON =
            listOf(
                FightSeries("near, no defence, from start 1", near = true, attacks = 800, levels = LOW_DEFENCE),
                FightSeries("near, no defence, from start 2", near = true, attacks = 800, levels = LOW_DEFENCE, start = 101),
                FightSeries("near, no defence, from start 3", near = true, attacks = 800, levels = LOW_DEFENCE, start = 202),
                FightSeries("away, no defence, from start 1", near = false, attacks = 400, levels = LOW_DEFENCE),
                FightSeries("away, no defence, from start 2", near = false, attacks = 400, levels = LOW_DEFENCE, start = 101),
                FightSeries("away, no defence, from start 3", near = false, attacks = 400, levels = LOW_DEFENCE, start = 202),
                FightSeries("near, rune armour, levels 75", near = true, attacks = 200, levels = ARMOURED, worn = RUNE),
                FightSeries("near, protection prayers", near = true, attacks = 200, levels = LOW_DEFENCE, protected = true),
                FightSeries("away, protection prayers", near = false, attacks = 100, levels = LOW_DEFENCE, protected = true),
                FightSeries("near, the player fights back", near = true, attacks = 200, levels = CombatStats.END_GAME, fightsBack = true),
            )

        val FLAMBEED =
            FinaleBossCase(
                "flambeed", "hundred_minion2", Flambeed::class, beaten = 1,
                series =
                    COMMON +
                        listOf(
                            FightSeries("near, ice gloves", near = true, attacks = 100, levels = LOW_DEFENCE, worn = BARE + (Wearpos.Hands to "ice_gloves")),
                            FightSeries("near, full inventory", near = true, attacks = 20, levels = LOW_DEFENCE, fullInventory = true),
                            FightSeries("near, full inventory, a weapon that can't lie on the floor", near = true, attacks = 20, levels = LOW_DEFENCE, fullInventory = true, worn = CHARGED, charge = 1),
                        ),
            )

        val KARAMEL =
            FinaleBossCase(
                "karamel", "hundred_minion3", Karamel::class, beaten = 2,
                series = COMMON + FightSeries("away, levels from 12 and not restored", near = false, attacks = 60, levels = LEVEL_TWELVE, restoreLevels = false),
            )

        val CULINAROMANCER =
            FinaleBossCase("culinaromancer", "hundred_culinaromancer_final", CulinaromancerFight::class, beaten = 5, series = COMMON)

        /**
         * [COMMON] from starts a million random numbers apart (a stretch uses a few thousand), so these are
         * separate stretches, and one in which the player keeps coming close and going away.
         */
        val APART =
            COMMON.map { if (it.start == 0) it else it.from(it.start / 101 * 1_000_000) } +
                FightSeries("near and away by turns", near = true, attacks = 300, levels = LOW_DEFENCE, switchEvery = 12)

        val AGRITH = FinaleBossCase("agrith_na_na", "hundred_minion1", AgrithNaNa::class, beaten = 0, series = APART)

        val DESSOURT = FinaleBossCase("dessourt", "hundred_minion4", Dessourt::class, beaten = 3, series = APART)

        /** Each kind of attack once; the game knows recoil and poison only as damage of no type. */
        val EVERY_ATTACK =
            listOf(
                Strike("Wind Strike", HitType.Magic, "01_wind_strike"),
                Strike("Water Wave", HitType.Magic, "65_water_wave"),
                Strike("melee", HitType.Melee),
                Strike("Earth Bolt", HitType.Magic, "29_earth_bolt"),
                Strike("Fire Blast", HitType.Magic, "59_fire_blast"),
                Strike("ranged", HitType.Ranged),
                Strike("Wind Surge", HitType.Magic, "81_wind_surge"),
                Strike("Magic Dart", HitType.Magic, "50_magic_dart"),
                Strike("recoil", HitType.Typeless),
                Strike("poison", HitType.Typeless, byPlayer = false),
            )

        /** Light hits leave her colours their full time; hard ones change them early, some still on their way. */
        val MOTHER =
            FinaleBossCase(
                "gelatinnoth_mother", "hundred_minion5_air", GelatinnothMother::class, beaten = 4,
                series =
                    APART +
                        listOf(
                            FightSeries("near, every attack on every colour", near = true, attacks = 100, levels = LOW_DEFENCE, strikes = EVERY_ATTACK, strikeDamage = 5),
                            FightSeries("near, hard hits that land 4 ticks later", near = true, attacks = 100, levels = LOW_DEFENCE, strikes = EVERY_ATTACK, strikeDamage = 30, strikeDelay = 4),
                        ),
            )

        val FINALE_BOSSES = listOf(FLAMBEED, KARAMEL, CULINAROMANCER, AGRITH, DESSOURT, MOTHER)

        val ENGINE_SERIES =
            listOf(
                FightSeries("near, no defence", near = true, attacks = 400, levels = LOW_DEFENCE, worn = RUNE),
                FightSeries("away, no defence", near = false, attacks = 200, levels = LOW_DEFENCE, worn = RUNE, start = 101),
                FightSeries("near, levels 75, protection prayers", near = true, attacks = 200, levels = ARMOURED, worn = RUNE, protected = true),
                FightSeries("near, full inventory", near = true, attacks = 100, levels = LOW_DEFENCE, worn = RUNE, fullInventory = true),
            )

        /**
         * Jad (Wiki "TzTok-Jad", Strategy): "switch to Protect from Missiles or Protect from Magic once the respective
         * warning animation is identified"; his spec's hits land 3 ticks after the anim. Each prayer is clicked 1, 2 or 3 ticks after his anim; and the other way, on
         * at the anim and off 2 ticks after, before the hit lands (TzTokJadFightTest's four timings).
         */
        val JAD_PRAYER_SERIES =
            listOf(
                FightSeries("away, every prayer on 1 tick after his anim", near = false, attacks = 100, levels = ARMOURED, worn = RUNE, afterAnim = 1),
                FightSeries("away, every prayer on 2 ticks after his anim", near = false, attacks = 100, levels = ARMOURED, worn = RUNE, afterAnim = 2),
                FightSeries("away, every prayer on 3 ticks after his anim", near = false, attacks = 100, levels = ARMOURED, worn = RUNE, afterAnim = 3),
                FightSeries("away, every prayer off 2 ticks after his anim", near = false, attacks = 100, levels = ARMOURED, worn = RUNE, afterAnim = 2, prayAfterAnim = false),
            )

        fun FightSeries.short() = copy(attacks = SHORT)

        fun FightSeries.from(start: Int) = copy(start = start)

        private fun FightSeries.copy(attacks: Int = this.attacks, start: Int = this.start) =
            FightSeries(
                name, near, attacks = attacks, levels = levels, start = start, worn = worn, charge = charge,
                fullInventory = fullInventory, protected = protected, restoreLevels = restoreLevels, fightsBack = fightsBack,
                switchEvery = switchEvery, strikes = strikes, strikeDamage = strikeDamage, strikeDelay = strikeDelay,
                afterAnim = afterAnim, prayAfterAnim = prayAfterAnim,
            )
    }
}

/** The running test world's own sender of projectiles and rules for hits on npcs, for [BossFightLog]. */
internal class FightWorld
@Inject
constructor(private val world: WorldRepository, private val hitModifier: NpcHitModifier) : PluginScript() {
    override fun ScriptContext.startup() {
        repo = world
        modifier = hitModifier
    }

    companion object {
        lateinit var repo: WorldRepository
            private set

        lateinit var modifier: NpcHitModifier
            private set
    }
}
