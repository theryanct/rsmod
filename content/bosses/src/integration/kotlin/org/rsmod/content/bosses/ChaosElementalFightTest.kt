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
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Chaos Elemental (specs/chaos_elemental.toml) with the real combat scripts: Discord hits from
 * range; Confusion (player_teleport) lands the player farther from it; Madness (unequip) moves worn
 * items into free inventory slots and is never chosen into a full inventory. Each special is forced
 * through [BossSpecEngine.forceSpecial] (its weighted spec_attacks entry).
 */
@Execution(ExecutionMode.SAME_THREAD)
class ChaosElementalFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`confusion teleports the player away`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            val start = player.coords
            // From its centre, as the engine measures "away".
            val centre = boss.coords.translate(boss.type.size / 2, boss.type.size / 2)
            val distance = { player.coords.chebyshevDistance(centre) }
            val before = distance()
            forced("confusion") {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ "chaos_elemental:confusion" in BossSpecEngine.fired }, timeoutTicks = FIGHT_TICKS) {
                    "confusion never fired; ${state(boss)} fired=${BossSpecEngine.fired}"
                }
            }
            assertTrue(player.coords != start && distance() > before) { "not moved away: $start -> ${player.coords}; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`madness unequips into free slots`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            player.worn[Wearpos.Hat.slot] = InvObj(obj("bronze_full_helm"))
            player.worn[Wearpos.Torso.slot] = InvObj(obj("bronze_platebody"))
            forced("madness") {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ "chaos_elemental:madness" in BossSpecEngine.fired }, timeoutTicks = FIGHT_TICKS) {
                    "madness never fired; ${state(boss)} fired=${BossSpecEngine.fired}"
                }
            }
            assertTrue(player.worn.none { it != null }) { "still wearing ${player.worn.filterNotNull()}" }
            assertTrue(player.inv.count { it != null } == 2) { "unequipped items not in the pack: ${player.inv.filterNotNull()}" }
        }

    /** Wiki strategies: inventory-blocking food makes it "never use its Madness attack". */
    @Test
    fun GameTestState.`a full inventory means it never uses madness`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            player.worn[Wearpos.Hat.slot] = InvObj(obj("bronze_full_helm"))
            player.fillInv()
            BossSpecEngine.fired.clear()
            boss.opPlayer2(player, deps.ai)
            repeat(FULL_PACK_TICKS) {
                advance(ticks = 1)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                keepInRange(boss)
            }
            assertTrue("chaos_elemental:madness" !in BossSpecEngine.fired) { "madness chosen into a full pack: ${BossSpecEngine.fired}" }
            assertTrue("chaos_elemental:confusion" in BossSpecEngine.fired) { "no confusion either in $FULL_PACK_TICKS ticks: ${BossSpecEngine.fired}" }
            assertTrue(player.worn.any { it != null }) { "a full pack still lost the helm" }
        }

    /**
     * One attack type per attack (Discord, Confusion or Madness), never a special on top of a
     * Discord; equal thirds from range (authored: the Wiki gives no weights), every 4 ticks.
     */
    @Test
    fun GameTestState.`over 600 attacks a third are confusion and a third madness`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, DiscordRecorder::class) { deps ->
            val boss = setUp()
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            val helm = obj("bronze_full_helm")
            discords.clear()
            BossSpecEngine.fired.clear()
            val attackTicks = ArrayList<Int>()
            var confusions = 0
            var madnesses = 0
            var stacked = 0
            fun summary() =
                "attacks=${attackTicks.size} confusion=$confusions madness=$madnesses stacked=$stacked " +
                    "first=${attackTicks.take(SHOWN)} ${state(boss)}"
            boss.opPlayer2(player, deps.ai)
            var tick = 0
            while (attackTicks.size < ATTACKS && tick < ATTACKS * 4 * 3) {
                val discordBefore = discords.size
                val firedBefore = BossSpecEngine.fired.size
                advance(ticks = 1)
                tick++
                val newFired = BossSpecEngine.fired.subList(firedBefore, BossSpecEngine.fired.size)
                val c = newFired.count { it == "chaos_elemental:confusion" }
                val m = newFired.count { it == "chaos_elemental:madness" }
                val d = discords.size - discordBefore
                confusions += c
                madnesses += m
                if (d > 0 && c + m > 0) stacked++
                repeat(d + c + m) { attackTicks += tick }
                // Confusion's teleport (and placing the player back) can drop its target: re-engage
                // after a silence, and keep those gaps out of the cadence check.
                if (tick - (attackTicks.lastOrNull() ?: 0) > IDLE_TICKS) {
                    boss.opPlayer2(player, deps.ai)
                }
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                boss.hitpoints = boss.baseHitpointsLvl
                for (slot in 0 until player.inv.size) player.inv[slot] = null
                player.worn[Wearpos.Hat.slot] = InvObj(helm)
                keepInRange(boss)
            }
            assertTrue(attackTicks.size >= ATTACKS) { "too few attacks in $tick ticks; ${summary()}" }
            val gaps = attackTicks.zipWithNext { a, b -> b - a }.filter { it in 1..IDLE_TICKS }
            val meanGap = gaps.average()
            assertTrue(gaps.size >= ATTACKS / 2 && meanGap in 3.5..4.5) {
                "mean gap between attacks = $meanGap over ${gaps.size} (speed 4); ${summary()}"
            }
            assertTrue(stacked == 0) { "a special landed with a Discord on the same tick; ${summary()}" }
            assertTrue(confusions in 150..250) { "confusion = $confusions of ${attackTicks.size} (a third ~200); ${summary()}" }
            assertTrue(madnesses in 150..250) { "madness = $madnesses of ${attackTicks.size} (a third ~200); ${summary()}" }
        }

    /** Confusion moves the player away; put them back so every attack is from range. */
    private fun GameTestScope.keepInRange(boss: Npc) {
        val home = boss.coords.translate(boss.type.size + GAP, 0)
        if (player.coords != home) player.placeAt(home)
    }

    private fun forced(special: String, body: () -> Unit) {
        BossSpecEngine.fired.clear()
        BossSpecEngine.forceSpecial = special
        try {
            body()
        } finally {
            BossSpecEngine.forceSpecial = null
        }
    }

    /** Every Discord (NvPCombat's NpcAttackHitEvent). */
    class DiscordRecorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> { if (npc.type.internalName == "chaoselemental") discords += this }
        }
    }

    private fun GameTestScope.setUp(): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "chaoselemental" }
        val boss = spawnNpc(player.coords.translate(-type.size - GAP, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.obj(name: String) = objTypes.values.first { it.internalName == name }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; boss hp=${boss.hitpoints} at ${boss.coords}"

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
        const val PLAYER_HP = 99
        const val GAP = 3
        const val FIGHT_TICKS = 40
        const val FULL_PACK_TICKS = 200
        const val ATTACKS = 600
        const val SHOWN = 30
        const val IDLE_TICKS = 8
        val discords = mutableListOf<NpcAttackHitEvent>()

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
