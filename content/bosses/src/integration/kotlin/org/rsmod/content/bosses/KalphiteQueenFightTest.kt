package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.interact.LocUInteractions
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.kq.KalphiteQueenScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Kalphite Queen with the real combat scripts (Normal = exact Wiki stats): the crawling form's
 * death raises the airborne form at full health; the airborne form's death counts the kill and
 * resets her. A rope used on the lair's burrow entrance is tied for good and used up once.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KalphiteQueenFightTest {
    class Deps @Inject constructor(val locU: LocUInteractions, val varBits: VarBitTypeList)

    @Test
    fun GameTestState.`the crawling form rises as the airborne form, whose death counts the kill`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class) { _ ->
            val queen = setUp()
            queen.hitpoints = 1
            player.opNpc2(queen)
            holdUntil({ queen.transmog != null }, HOLD_TICKS) {
                "the crawling form never became the airborne form; ${state(queen)}"
            }
            val airborne = npcTypes.values.first { it.internalName == "kalphite_flyingqueen" }
            assertTrue(queen.visType.id == airborne.id) { "transmog is not the airborne form; ${state(queen)}" }
            assertTrue(queen.hitpoints == airborne.hitpoints) { "airborne form not at full health; ${state(queen)}" }
            assertTrue(player.collectionLog.kills["kalphite queen"] == null) { "the first form counted a kill" }

            holdUntil({ false }, TRANSFORM_TICKS, fail = false) { "" }
            queen.hitpoints = 1
            player.opNpc2(queen)
            holdUntil({ player.collectionLog.kills["kalphite queen"] == 1 }, HOLD_TICKS) {
                "Kalphite Queen kill count not +1: ${player.collectionLog.kills}; ${state(queen)}"
            }
            // Her reset follows the airborne death sequence (anim + drops), not the kill tick.
            holdUntil({ queen.transmog == null }, KILL_TICKS) {
                "she did not reset to the crawling form; ${state(queen)}"
            }
        }

    /**
     * rsmod-backlog#1249: her reset hook (the airborne form back to crawling) survives BossArenaScript
     * starting after her script, as the scripts start here. Entering the empty lair resets her
     * (`on_enter_if_empty`).
     */
    @Test
    fun GameTestState.`an arena reset brings the airborne form back when her script starts first`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            val queen = setUp()
            queen.hitpoints = 1
            player.opNpc2(queen)
            holdUntil({ queen.transmog != null }, HOLD_TICKS) {
                "the crawling form never became the airborne form; ${state(queen)}"
            }
            BossArenas.enter(player, KQ_KEY)
            assertTrue(queen.transmog == null) { "the arena reset left her airborne (hook lost); ${state(queen)}" }
        }

    @Test
    fun GameTestState.`a rope on the burrow entrance is tied once and stays`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            allocZoneCollision(BURROW)
            player.placeAt(BURROW.translate(-1, 0))
            val parent = locTypes.values.first { it.internalName == "kalphite_burrow_entrance" }
            val rope = objTypes.values.first { it.internalName == "rope" }
            val loc = placeMapLoc(BURROW, parent)
            player.inv[0] = InvObj(rope, 2)
            player.withProtectedAccess {
                deps.locU.interactOp(this, loc, loc, locTypes[loc], rope, player.inv, 0)
            }
            advance(ticks = 2)
            val varbit = deps.varBits.values.first { it.internalName == "kalphite_rope_1" }
            assertTrue(player.vars[varbit] == 1) { "the rope was not tied (varbit ${player.vars[varbit]})" }
            assertTrue(player.count(rope) == 1) { "tying used ${2 - player.count(rope)} ropes, not 1" }

            // Tied for good: the entrance now shows its with-rope form, which takes no rope.
            player.withProtectedAccess {
                deps.locU.interactOp(this, loc, loc, locTypes[loc], rope, player.inv, 0)
            }
            advance(ticks = 2)
            assertTrue(player.count(rope) == 1) { "a second rope was used on a tied entrance" }
        }

    private fun GameTestScope.setUp(): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints, stats.prayer)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "kalphite_queen" }
        val queen = spawnNpc(player.coords.translate(-type.size, 0), type)
        queen.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(queen)
        return queen
    }

    /**
     * Advances until [done] (or [ticks]), keeping the player at full health each tick: the fight's
     * forms and kill count are under test, not whether the player survives her (CI run 47725357295:
     * the player died before her reset).
     */
    private fun GameTestScope.holdUntil(done: () -> Boolean, ticks: Int, fail: Boolean = true, message: () -> String) {
        var n = 0
        while (!done() && n < ticks) {
            player.setCurrentLevel(stats.hitpoints, 99)
            advance(ticks = 1)
            n++
        }
        if (fail) check(done(), message)
    }

    private fun GameTestScope.state(queen: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords} queen hp=${queen.hitpoints} " +
            "vis=${queen.visType.internalName} at ${queen.coords} interaction=${queen.interaction}"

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
        val BURROW = CoordGrid(6464, 6400)
        const val KILL_TICKS = 60
        /** Unarmed hits on her (high defence) are rare: room for the first landed hit (run 47728520924). */
        const val HOLD_TICKS = 300
        const val TRANSFORM_TICKS = 20
        const val KQ_KEY = "kalphite_queen"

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
                KalphiteQueenScript::class,
            )
    }
}
