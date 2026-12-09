package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.righthand
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.gwd.GodWarsFight
import org.rsmod.content.bosses.gwd.GodWarsGeneralsScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The God Wars generals' hook with the real combat scripts (Wiki General Graardor, Commander
 * Zilyana, K'ril Tsutsaroth and their /Strategies): Graardor's slam and Zilyana's magic hit players
 * in the chamber and the matching protection prayer blocks them, K'ril's magic hits his target and
 * his prayer smash goes through Protect from Melee, Kree'arra's tornadoes hit from range and knock
 * back (he flies in only when nobody attacks him, and only a halberd melees him), and bodyguards go
 * for the player who hit their general.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GodWarsGeneralsFightTest {
    class Deps @Inject constructor(val npcs: NpcList, val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`Graardor's slam hits the player in his chamber`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            val boss = setUp(GRAARDOR, protectMelee = true)
            player.opNpc2(boss)
            advanceUntil({ player.hitpoints < 99 }, timeoutTicks = HIT_TICKS) { "no slam damage: ${state(boss)}" }
            check(GodWarsFight.roomHits >= 1) { "damage without a slam: ${state(boss)}" }
        }

    @Test
    fun GameTestState.`Protect from Missiles blocks Graardor's slam`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            val boss = setUp(GRAARDOR, protectMelee = false)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            player.opNpc2(boss)
            advanceUntil({ GodWarsFight.roomHits >= 3 }, timeoutTicks = HIT_TICKS) { "fewer than 3 slams: ${state(boss)}" }
            advance(ticks = 2)
            check(player.hitpoints == 99) { "a slam went through Protect from Missiles: ${state(boss)}" }
        }

    @Test
    fun GameTestState.`Zilyana's magic hits the player in her chamber`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            val boss = setUp(ZILYANA, protectMelee = true)
            player.opNpc2(boss)
            advanceUntil({ player.hitpoints < 99 }, timeoutTicks = HIT_TICKS) { "no magic damage: ${state(boss)}" }
            check(GodWarsFight.roomHits >= 1) { "damage without her magic: ${state(boss)}" }
            check(99 - player.hitpoints >= 10) { "her magic hits 10-20: ${state(boss)}" }
        }

    @Test
    fun GameTestState.`Protect from Magic blocks Zilyana's magic`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            val boss = setUp(ZILYANA, protectMelee = false)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            player.opNpc2(boss)
            advanceUntil({ GodWarsFight.roomHits >= 3 }, timeoutTicks = HIT_TICKS) { "fewer than 3 casts: ${state(boss)}" }
            advance(ticks = 2)
            check(player.hitpoints == 99) { "her magic went through Protect from Magic: ${state(boss)}" }
        }

    @Test
    fun GameTestState.`K'ril's magic hits his target`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            val boss = setUp(KRIL, protectMelee = true)
            GodWarsFight.forceSmash = false
            player.opNpc2(boss)
            advanceUntil({ player.hitpoints < 99 }, timeoutTicks = HIT_TICKS) { "no magic damage: ${state(boss)}" }
            check(GodWarsFight.roomHits >= 1) { "damage without his magic: ${state(boss)}" }
            check(99 - player.hitpoints >= 10) { "his magic hits 10-30: ${state(boss)}" }
        }

    @Test
    fun GameTestState.`K'ril's prayer smash goes through Protect from Melee and halves prayer`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            val boss = setUp(KRIL, protectMelee = true)
            GodWarsFight.forceRoom = false
            GodWarsFight.forceSmash = true
            player.opNpc2(boss)
            advanceUntil({ GodWarsFight.smashes >= 1 }, timeoutTicks = HIT_TICKS) { "no smash: ${state(boss)}" }
            check(player.prayerLvl <= 50) { "prayer not halved: ${player.prayerLvl}; ${state(boss)}" }
            advanceUntil({ player.hitpoints < 99 }, timeoutTicks = 4) { "the smash did not hit through the prayer: ${state(boss)}" }
            check(99 - player.hitpoints >= 35) { "the smash hits 35-49: ${state(boss)}" }
        }

    @Test
    fun GameTestState.`Kree'arra's tornadoes hit from range and knock the player back`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val boss = setUp(KREE, protectMelee = false)
            GodWarsFight.forceTargeted = true
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ GodWarsFight.knockbacks >= 1 }, timeoutTicks = HIT_TICKS) { "no knockback: ${state(boss)}" }
            check(player.coords.x < KREE.playerAt.x) { "not pushed west, away from him: ${state(boss)}" }
            check(GodWarsFight.roomHits >= 1) { "a knockback without a tornado: ${state(boss)}" }
            check(boss.coords.chebyshevDistance(KREE.spawn) <= 2) { "he flew in while targeted: ${state(boss)}" }
        }

    @Test
    fun GameTestState.`nobody attacking Kree'arra brings him in to claw`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val boss = setUp(KREE, protectMelee = false)
            GodWarsFight.forceTargeted = false
            boss.opPlayer2(player, deps.ai)
            // Diag (nightly 48187659271: he stayed on his spawn with apRange 1): per tick.
            val trace = mutableListOf<String>()
            advanceUntil({
                trace += "${boss.mode}@${boss.coords.x},${boss.coords.z}/ap${boss.interaction?.apRange}/moved${boss.hasMovedThisCycle}"
                NpcAttackChoosers.meleeReach(boss, player)
            }, timeoutTicks = HIT_TICKS) {
                "he never flew in: ${state(boss)}; move=${boss.type.moveRestrict} walk=${boss.type.blockWalk} " +
                    "maxRange=${boss.type.maxRange} wander=${boss.type.wanderRange} chase=${boss.visType.giveChase} " +
                    "visRange=${boss.visType.attackRange} route=${boss.routeRequest} trace=${trace.distinct()} first=${trace.take(5)}"
            }
            check(GodWarsFight.roomHits == 0) { "a tornado while nobody attacked him: ${state(boss)}" }
        }

    @Test
    fun GameTestState.`Kree'arra can't be meleed without a halberd`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            val boss = setUp(KREE, protectMelee = false)
            // Beside him, not under him; his tornadoes knock the player back (clearing the attack),
            // so the attack is re-issued until the refusal shows (CI 48184789763).
            player.placeAt(boss.coords.translate(-1, 0))
            val refusal = "Kree'arra is flying too high for you to attack using melee."
            for (attempt in 0 until 6) {
                if (refusal in messages()) break
                player.opNpc2(boss)
                advance(ticks = 2)
            }
            check(refusal in messages()) { "no refusal (${messages()}): ${state(boss)}" }
            check(boss.hitpoints == boss.baseHitpointsLvl) { "an unarmed punch landed: ${state(boss)}" }
            player.righthand = InvObj(objTypes.values.first { it.internalName == "dragon_halberd" })
            val refusals = messages().count { it == refusal }
            player.opNpc2(boss)
            advance(ticks = 6)
            check(messages().count { it == refusal } == refusals) { "a halberd was refused (${messages()}): ${state(boss)}" }
        }

    @Test
    fun GameTestState.`Graardor's bodyguards go for the player who hit him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val boss = setUp(GRAARDOR, protectMelee = true)
            GodWarsFight.forceRoom = false
            val type = npcTypes.values.first { it.internalName == "godwars_sergeant_goblin1" }
            val guard = spawnNpc(STRONGSTACK, type)
            guard.infoProtocol = ObservedNpcInfo
            player.opNpc2(boss)
            advanceUntil({ (guard.interaction as? InteractionPlayer)?.target === player }, timeoutTicks = HIT_TICKS) {
                "Strongstack never went for the attacker: guard ${guard.coords} ${guard.interaction}; ${state(boss)}"
            }
        }

    private class General(val npc: String, val spawn: CoordGrid, val playerAt: CoordGrid)

    /** Spawns [general] with the player next to it; the room attack forced on. */
    private fun GameTestScope.setUp(general: General, protectMelee: Boolean): Npc {
        GodWarsFight.reset()
        GodWarsFight.forceRoom = true
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(general.spawn.translate(dx, dz))
        player.placeAt(general.playerAt)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.prayer)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        // Defence 1: the room attack lands. Protect from Melee: only the room attack does damage.
        player.setBaseLevel(stats.defence, 1)
        player.setCurrentLevel(stats.defence, 1)
        player.setBaseLevel(stats.magic, 1)
        player.setCurrentLevel(stats.magic, 1)
        if (protectMelee) VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == general.npc }
        val boss = spawnNpc(general.spawn, type)
        boss.infoProtocol = ObservedNpcInfo
        return boss
    }

    private fun GameTestScope.messages(): List<String> = client.filterIsInstance<MessageGame>().map { it.message }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}, boss hp=${boss.hitpoints} at ${boss.coords} " +
            "interaction=${boss.interaction}, roomHits=${GodWarsFight.roomHits}, knockbacks=${GodWarsFight.knockbacks}"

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
        /** Wiki spawns (GWD map): Graardor (level 2, size 4) and Zilyana (level 0, size 2). */
        val GRAARDOR = General("godwars_bandos_avatar", CoordGrid(2872, 5358, 2), CoordGrid(2871, 5359, 2))
        val KRIL = General("godwars_zamorak_avatar", CoordGrid(2925, 5322, 2), CoordGrid(2924, 5322, 2))
        val ZILYANA = General("godwars_saradomin_avatar", CoordGrid(2897, 5269, 0), CoordGrid(2896, 5269, 0))
        /** Kree'arra (level 2, size 5) with the player 5 tiles west, a free tile behind them. */
        val KREE = General("godwars_armadyl_avatar", CoordGrid(2832, 5302, 2), CoordGrid(2827, 5303, 2))
        val STRONGSTACK = CoordGrid(2866, 5358, 2)
        const val HIT_TICKS = 60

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
                GodWarsGeneralsScript::class,
            )
    }
}
