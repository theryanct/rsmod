package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.isValidTarget
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * A spec boss's queued hits land on time while one of his specials runs (#1208). A queue handler
 * that waits with `delay()` holds the npc "delayed", and a delayed npc runs none of its queues, so
 * every hit on him (the player's included) waited until the special ended. One test per wait in
 * [BossSpecEngine]: the telegraph (Brutus's slam, `telegraph_ticks = 4`), an `aoe_target` landing
 * (the Crazy archaeologist's Rain of knowledge, `land_ticks = 4`) and a burrow (the Giant Mole,
 * her out anim's length). Each queues a 1-tick hit once the special is under way and expects it
 * within [ON_TIME] ticks; each first checks that the wait is longer than that, so the test can't
 * pass just because the special was short.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossSpecQueuedHitsTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val seqTypes: SeqTypeList)

    @Test
    fun GameTestState.`a hit lands on time during a telegraph`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val slam = BossSpecLoader.loadAll().first { it.key == "brutus" }.specials.first { it.name == "slam" }
            check(slam.telegraphTicks > ON_TIME) { "slam telegraph ${slam.telegraphTicks} is not longer than $ON_TIME" }
            val boss = setUp("cowboss")
            forced("slam") {
                boss.opPlayer2(player, deps.ai)
                awaitFired(boss, "brutus:slam")
            }
            assertHitOnTime(boss, "brutus:slam (telegraph ${slam.telegraphTicks})")
        }

    @Test
    fun GameTestState.`a hit lands on time while thrown projectiles land`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val rain =
                BossSpecLoader.loadAll().first { it.key == "crazy_archaeologist" }.specials.first { it.name == "rain_of_knowledge" }
            val landTicks = (rain.params["land_ticks"] as Number).toInt()
            check(landTicks > ON_TIME) { "rain land_ticks $landTicks is not longer than $ON_TIME" }
            val boss = setUp("crazy_archaeologist")
            forced("rain_of_knowledge") {
                boss.opPlayer2(player, deps.ai)
                awaitFired(boss, "crazy_archaeologist:rain_of_knowledge")
            }
            assertHitOnTime(boss, "crazy_archaeologist:rain_of_knowledge (land $landTicks)")
        }

    @Test
    fun GameTestState.`a hit already in flight lands on time while she burrows`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val burrow = BossSpecLoader.loadAll().first { it.key == "giant_mole" }.specials.first { it.name == "burrow" }
            val down = deps.seqTypes.values.first { it.internalName == burrow.params["out_anim"] }
            check(down.tickDuration > ON_TIME + 1) { "burrow out anim ${down.tickDuration} ticks is too short to tell" }
            for (s in burrow.params["spots"] as List<*>) {
                val c = (s as List<*>).map { (it as Number).toInt() }
                allocZoneCollision(CoordGrid(c[0], c[1], c.getOrElse(2) { 0 }))
            }
            val boss = setUp("mole_giant")
            // Her burrow rolls on a player hit while she is at 5-50% (specs/giant_mole.toml).
            boss.hitpoints = boss.baseHitpointsLvl * 40 / 100
            forced("burrow") {
                boss.queueHit(player, 1, HitType.Melee, 0)
                awaitFired(boss, "giant_mole:burrow")
                // The burrow is queued for the next tick: let it start digging.
                advance(ticks = 1)
            }
            assertHitOnTime(boss, "giant_mole:burrow (out anim ${down.tickDuration})")
        }

    /** A cannon or another player must not pick her while she is underground; after, they may. */
    @Test
    fun GameTestState.`while she burrows nothing can target her`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val burrow = BossSpecLoader.loadAll().first { it.key == "giant_mole" }.specials.first { it.name == "burrow" }
            val down = deps.seqTypes.values.first { it.internalName == burrow.params["out_anim"] }
            for (s in burrow.params["spots"] as List<*>) {
                val c = (s as List<*>).map { (it as Number).toInt() }
                allocZoneCollision(CoordGrid(c[0], c[1], c.getOrElse(2) { 0 }))
            }
            val boss = setUp("mole_giant")
            boss.hitpoints = boss.baseHitpointsLvl * 40 / 100
            check(boss.isValidTarget()) { "she was not a valid target before the burrow" }
            forced("burrow") {
                boss.queueHit(player, 1, HitType.Melee, 0)
                awaitFired(boss, "giant_mole:burrow")
                advance(ticks = 1)
            }
            val surface = boss.coords
            var digging = 0
            while (boss.coords == surface && digging <= down.tickDuration + 2) {
                assertTrue(!boss.isValidTarget()) { "a valid target $digging tick(s) into the dig" }
                advance(ticks = 1)
                digging++
            }
            assertTrue(boss.coords != surface) { "she never surfaced" }
            check(digging > 1) { "the dig lasted $digging tick(s): too short to tell" }
            advance(ticks = 1)
            assertTrue(boss.isValidTarget()) { "still no valid target after surfacing at ${boss.coords}" }
        }

    /** Entering her empty lair resets her; mid-dig, she must not surface elsewhere afterwards. */
    @Test
    fun GameTestState.`an arena reset ends a burrow`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val spec = BossSpecLoader.loadAll().first { it.key == "giant_mole" }
            val burrow = spec.specials.first { it.name == "burrow" }
            val down = deps.seqTypes.values.first { it.internalName == burrow.params["out_anim"] }
            for (s in burrow.params["spots"] as List<*>) {
                val c = (s as List<*>).map { (it as Number).toInt() }
                allocZoneCollision(CoordGrid(c[0], c[1], c.getOrElse(2) { 0 }))
            }
            for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(MOLE_SPAWN.translate(dx, dz))
            player.placeAt(MOLE_SPAWN.translate(3, 0))
            player.setBossAutoPrayer(false)
            advance(ticks = 2)
            // Off her spawn tile, so the reset's move back is visible.
            val boss = spawnNpc(MOLE_SPAWN.translate(4, 0), npcTypes.values.first { it.internalName == "mole_giant" })
            boss.infoProtocol = ObservedNpcInfo
            boss.hitpoints = boss.baseHitpointsLvl * 40 / 100
            forced("burrow") {
                boss.queueHit(player, 1, HitType.Melee, 0)
                awaitFired(boss, "giant_mole:burrow")
                advance(ticks = 1)
            }
            check(!boss.isValidTarget()) { "she is not digging" }
            val anims = BossSpecEngine.relocationAnims.size
            BossArenas.enter(player, "giant_mole")
            assertTrue(boss.coords == MOLE_SPAWN) { "not back on her spawn: ${boss.coords}" }
            assertTrue(boss.hitpoints == boss.baseHitpointsLvl) { "not healed: hp=${boss.hitpoints}" }
            assertTrue(boss.isValidTarget()) { "still no valid target after the reset" }
            advance(ticks = down.tickDuration + 2)
            assertTrue(BossSpecEngine.relocationAnims.size == anims) {
                "the old burrow still surfaced her: ${BossSpecEngine.relocationAnims.drop(anims)}"
            }
        }

    @Test
    fun GameTestState.`held by a telegraph he neither walks after his target nor retaliates`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val slam = BossSpecLoader.loadAll().first { it.key == "brutus" }.specials.first { it.name == "slam" }
            val boss = setUp("cowboss")
            forced("slam") {
                boss.opPlayer2(player, deps.ai)
                awaitFired(boss, "brutus:slam")
            }
            // Out of his reach, and his retaliation queued: unheld, he would walk to the player.
            player.placeAt(player.coords.translate(AWAY, 0))
            boss.queueCombatRetaliate(player)
            val at = boss.coords
            repeat(slam.telegraphTicks - 1) { tick ->
                advance(ticks = 1)
                assertTrue(boss.coords == at) {
                    "tick ${tick + 1} of the slam telegraph he moved $at -> ${boss.coords} (mode ${boss.mode})"
                }
            }
        }

    @Test
    fun GameTestState.`when a held special ends he goes back to attacking his target`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val slam = BossSpecLoader.loadAll().first { it.key == "brutus" }.specials.first { it.name == "slam" }
            val boss = setUp("cowboss")
            forced("slam") {
                boss.opPlayer2(player, deps.ai)
                awaitFired(boss, "brutus:slam")
            }
            check(boss.mode == NpcMode.None) { "not held during the slam telegraph; mode ${boss.mode}" }
            // The slam repeats its telegraph (`repeats = [3, 3]`): he is held for all of them.
            val repeats = (slam.params["repeats"] as List<*>).maxOf { (it as Number).toInt() }
            val held = slam.telegraphTicks * repeats
            // Nobody hits him during the special: only the engine can put him back on his target.
            var ticks = 0
            while (boss.mode == NpcMode.None && ticks <= held + 1) {
                advance(ticks = 1)
                ticks++
            }
            assertTrue(boss.mode == NpcMode.OpPlayer2) {
                "after the slam (held $held ticks) his mode is ${boss.mode} after $ticks tick(s), " +
                    "not back on his target"
            }
        }

    @Test
    fun GameTestState.`outside a special he retaliates as any npc does`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            // The mole: not aggressive (no hunt to walk her in), at full health (no burrow), and her
            // type has the engine's retaliate handler (she has a waiting special).
            val boss = setUp("mole_giant")
            player.placeAt(player.coords.translate(AWAY, 0))
            advance(ticks = 2)
            val at = boss.coords
            check(boss.mode != NpcMode.OpPlayer2) { "she engaged before any retaliation; mode ${boss.mode}" }
            boss.queueCombatRetaliate(player)
            advanceUntil({ boss.coords != at }, timeoutTicks = RETALIATE_TICKS) {
                "he never retaliated (walked to the player) outside a special; mode ${boss.mode} at ${boss.coords}"
            }
            assertTrue(boss.mode == NpcMode.OpPlayer2) { "retaliation mode ${boss.mode}" }
        }

    @Test
    fun GameTestState.`a burrow cut short (queue cleared, as on respawn) does not stop the next`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val burrow = BossSpecLoader.loadAll().first { it.key == "giant_mole" }.specials.first { it.name == "burrow" }
            for (s in burrow.params["spots"] as List<*>) {
                val c = (s as List<*>).map { (it as Number).toInt() }
                allocZoneCollision(CoordGrid(c[0], c[1], c.getOrElse(2) { 0 }))
            }
            val boss = setUp("mole_giant")
            boss.hitpoints = boss.baseHitpointsLvl * 40 / 100
            forced("burrow") {
                boss.queueHit(player, 1, HitType.Melee, 0)
                awaitFired(boss, "giant_mole:burrow")
                advance(ticks = 1)
                // Npc.setRespawnValues clears every queue: the burrow never finishes.
                boss.queueList.clear()
                boss.showAllOps()
                advance(ticks = 2)
                BossSpecEngine.fired.clear()
                boss.queueHit(player, 1, HitType.Melee, 0)
                advanceUntil({ "giant_mole:burrow" in BossSpecEngine.fired }, timeoutTicks = 4) {
                    "she never burrowed again after a burrow cut short; at ${boss.coords}"
                }
            }
        }

    /** A [HIT]-damage hit queued now (1-tick delay) must take his hitpoints within [ON_TIME] ticks. */
    private fun GameTestScope.assertHitOnTime(boss: Npc, what: String) {
        val before = boss.hitpoints
        check(before > HIT) { "boss hp $before too low for a $HIT hit" }
        boss.queueHit(player, 1, HitType.Typeless, HIT)
        var ticks = 0
        while (boss.hitpoints == before && ticks < LATE) {
            advance(ticks = 1)
            ticks++
        }
        assertTrue(before - boss.hitpoints == HIT && ticks <= ON_TIME) {
            "during $what a 1-tick hit of $HIT took ${before - boss.hitpoints} after $ticks tick(s) " +
                "(on time is <= $ON_TIME); boss delayed=${boss.isDelayed} at ${boss.coords}"
        }
    }

    private fun GameTestScope.setUp(name: String): Npc {
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == name }
        val boss = spawnNpc(player.coords.translate(-type.size, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
    }

    private inline fun forced(special: String, block: () -> Unit) {
        BossSpecEngine.fired.clear()
        BossSpecEngine.alwaysTrigger = true
        BossSpecEngine.forceSpecial = special
        try {
            block()
        } finally {
            BossSpecEngine.alwaysTrigger = false
            BossSpecEngine.forceSpecial = null
        }
    }

    private fun GameTestScope.awaitFired(boss: Npc, tag: String) =
        advanceUntil({ tag in BossSpecEngine.fired }, timeoutTicks = FIGHT_TICKS) {
            "$tag never fired; boss hp=${boss.hitpoints} at ${boss.coords}, fired=${BossSpecEngine.fired}"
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
        val SPOT = CoordGrid(6400, 6400)
        /** From specs/giant_mole.toml. */
        val MOLE_SPAWN = CoordGrid(1759, 5189)
        const val PLAYER_HP = 99
        const val FIGHT_TICKS = 60
        const val HIT = 5
        /** A 1-tick hit lands within 2 ticks when the npc runs its queues (1 tick of slack). */
        const val ON_TIME = 2
        const val LATE = 20
        /** Tiles east the player steps during a telegraph: out of Brutus's melee reach. */
        const val AWAY = 4
        const val RETALIATE_TICKS = 5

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
                PrayerTabScript::class,
                BossToolkitScript::class,
                BossSpecEngineScript::class,
            )
    }
}
