package org.rsmod.api.combat

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.manager.PlayerAccuracyOverrides
import org.rsmod.api.combat.manager.PlayerAttackManager
import org.rsmod.api.combat.scripts.BoltEffectsScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.npc.freeze.isStunned
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * rsmod-backlog#1453: enchanted bolts rolled by [BoltEffects] with the chance roll pinned (the Wiki pages "Ruby bolts
 * (e)", "Onyx bolts (e)", "Corporeal Beast/Strategies", "Gemstone Crab/Strategies"):
 * - ruby: a fifth of the npc's hitpoints up to 100, the cost a tenth of the player's taken at once; nothing below 10
 *   hitpoints; the Kandarin Hard diary's claim takes the chance from 60 to 66 in 1000; the Corporeal Beast halves it
 *   before the cap;
 * - onyx: the heal is a quarter of the damage the landed hit dealt (BoltEffectsScript), not of the roll;
 * - opal and pearl: the bonus on top of the hit, pearl's larger against a fiery npc; jade stuns no npc; sapphire restores
 *   an eightieth of the npc's ranged level in prayer as the hit lands (the pages "Opal bolts (e)", "Pearl bolts (e)",
 *   "Sapphire bolts (e)", "Stun (status)");
 * - against a player, topaz's drain acts on its own hit whichever of the two players the tick processes first (the
 *   review of 7938eac1c: a target processed after the shooter counts the new hit down in the shooter's tick, so it
 *   lands a tick before the shot's delay; PlayerQueueProcessor).
 */
@Execution(ExecutionMode.SAME_THREAD)
class BoltEffectsTest {
    class Deps
    @Inject
    constructor(val bolts: BoltEffects, val diaries: AchievementDiaries, val attacks: PlayerAttackManager)

    @AfterEach
    fun clearOverrides() {
        PlayerAccuracyOverrides.clear()
    }

    @Test
    fun GameTestState.`a ruby proc hits a fifth of the npc's hitpoints up to 100 and takes a tenth of the player's at once`() =
        runInjectedGameTest(Deps::class, BoltTestModule, *SCRIPTS) { deps ->
            val npc = setUp(playerHp = 95)
            npc.hitpoints = 600
            random.next = 0 // under 60 in 1000: the effect
            assertEquals(100, shoot(deps, npc, RUBY), "capped at 100")
            assertEquals(86, player.hitpoints, "95 - 9, taken as the bolt is fired")
            npc.hitpoints = 200
            random.next = 0
            assertEquals(40, shoot(deps, npc, RUBY))
            assertEquals(78, player.hitpoints, "86 - 8")
        }

    @Test
    fun GameTestState.`a player with 1 to 9 hitpoints can't spare one and fires a normal ruby bolt`() =
        runInjectedGameTest(Deps::class, BoltTestModule, *SCRIPTS) { deps ->
            val npc = setUp(playerHp = 9)
            for (hp in 1..9) {
                player.setCurrentLevel(stats.hitpoints, hp)
                npc.hitpoints = 600
                random.next = 0
                shoot(deps, npc, RUBY)
                advance(ticks = 2)
                assertEquals(hp, player.hitpoints, "no cost at $hp hitpoints")
            }
        }

    @Test
    fun GameTestState.`the Kandarin Hard diary's claim takes the ruby's chance from 60 to 66 in 1000`() =
        runInjectedGameTest(Deps::class, BoltTestModule, *SCRIPTS) { deps ->
            val npc = setUp(playerHp = 90)
            npc.hitpoints = 600
            random.next = 65 // not under 60
            shoot(deps, npc, RUBY)
            assertEquals(90, player.hitpoints, "no effect without the diary")
            deps.diaries.setClaimed(player, DiaryRegion.Kandarin, DiaryTier.Hard)
            random.next = 65 // under 66
            assertEquals(100, shoot(deps, npc, RUBY))
            assertEquals(81, player.hitpoints, "90 - 9")
        }

    @Test
    fun GameTestState.`the Corporeal Beast halves a ruby proc before the cap of 100`() =
        runInjectedGameTest(Deps::class, BoltTestModule, *SCRIPTS) { deps ->
            val corp = setUp(playerHp = 99, npcName = "corp_beast")
            corp.hitpoints = 500
            random.next = 0
            assertEquals(50, shoot(deps, corp, RUBY), "500 / 5 = 100, halved: 50 (the cap alone would give 100)")
            corp.hitpoints = 2000
            random.next = 0
            assertEquals(100, shoot(deps, corp, RUBY), "2000 / 5 = 400, halved: 200, capped: 100")
        }

    @Test
    fun GameTestState.`an onyx proc heals a quarter of the damage the hit dealt, not of the roll`() =
        runInjectedGameTest(Deps::class, BoltTestModule, *SCRIPTS) { deps ->
            val npc = setUp(playerHp = 50)
            // A sure hit at the player's max: the rolled damage is known and well over the npc's 4 hitpoints.
            PlayerAccuracyOverrides.registerSureHit(OWNER) { _, _ -> true }
            PlayerAccuracyOverrides.registerMaxHit(OWNER) { _, _, _, _ -> true }
            // Base = hitpoints: a fresh npc's regen clock is 0, so its next tick would heal 1 toward a higher
            // base (NpcRegenProcessor) and the npc would have 5 when the hit lands.
            npc.baseHitpointsLvl = 4
            npc.hitpoints = 4
            random.next = 0 // under 110 in 1000: the effect
            val rolled = shoot(deps, npc, ONYX)
            check(rolled >= 8) { "rolled $rolled: too low to tell the roll's quarter from the dealt one's" }
            assertEquals(50, player.hitpoints, "no heal before the hit lands")
            assertEquals(4, land(deps, npc, ONYX, rolled), "the hit dealt the npc's last 4")
            assertEquals(0, npc.hitpoints)
            assertEquals(51, player.hitpoints, "a quarter of the 4 dealt (the roll's quarter would be ${rolled / 4})")
        }

    @Test
    fun GameTestState.`an opal proc adds a tenth of the ranged level on top of the hit`() =
        runInjectedGameTest(Deps::class, BoltTestModule, *SCRIPTS) { deps ->
            val npc = setUp(playerHp = 99)
            npc.hitpoints = 500
            val max = maxHit(deps, npc, OPAL)
            random.next = 0 // under 50 in 1000: the effect
            assertEquals(max + 9, shoot(deps, npc, OPAL), "99 / 10 = 9 on the max hit $max")
        }

    @Test
    fun GameTestState.`a pearl proc adds a fifteenth of the ranged level against a fiery npc and a twentieth otherwise`() =
        runInjectedGameTest(Deps::class, BoltTestModule, *SCRIPTS) { deps ->
            val cow = setUp(playerHp = 99)
            cow.hitpoints = 500
            val cowMax = maxHit(deps, cow, PEARL)
            random.next = 0 // under 60 in 1000
            assertEquals(cowMax + 4, shoot(deps, cow, PEARL), "99 / 20 = 4")
            val giant = spawnNpc(SPOT.translate(0, 3), npcTypes.values.first { it.internalName == "firegiant" })
            giant.baseHitpointsLvl = 2000
            giant.hitpoints = 500
            val giantMax = maxHit(deps, giant, PEARL)
            random.next = 0
            assertEquals(giantMax + 6, shoot(deps, giant, PEARL), "fiery: 99 / 15 = 6")
        }

    @Test
    fun GameTestState.`a jade bolt never stuns an npc`() =
        runInjectedGameTest(Deps::class, BoltTestModule, *SCRIPTS) { deps ->
            val npc = setUp(playerHp = 99)
            npc.hitpoints = 500
            repeat(3) {
                random.next = 0 // the lowest roll: any effect would proc
                land(deps, npc, JADE, shoot(deps, npc, JADE))
                assertFalse(npc.isStunned(), "stunned by a jade bolt")
            }
        }

    @Test
    fun GameTestState.`a sapphire proc restores an eightieth of the npc's ranged level in prayer as the hit lands`() =
        runInjectedGameTest(Deps::class, BoltTestModule, *SCRIPTS) { deps ->
            val npc = setUp(playerHp = 99)
            player.setBaseLevel(stats.prayer, 99)
            player.setCurrentLevel(stats.prayer, 10)
            npc.hitpoints = 500
            npc.baseRangedLvl = 160
            npc.rangedLvl = 160
            PlayerAccuracyOverrides.registerSureHit(OWNER) { _, _ -> true }
            random.next = 0 // under 250 in 1000: the effect
            val rolled = shoot(deps, npc, SAPPHIRE)
            assertEquals(10, player.prayerLvl, "nothing before the hit lands")
            assertEquals(rolled, land(deps, npc, SAPPHIRE, rolled), "the hit landed whole")
            assertEquals(12, player.prayerLvl, "160 / 10 / 8 = 2")
        }

    @Test
    fun GameTestState.`a topaz proc drains the target player's magic with its own hit when the target is processed after the shooter`() =
        runInjectedGameTest(Deps::class, BoltTestModule, *SCRIPTS) { deps ->
            topazOnPlayer(deps, targetFirst = false)
        }

    @Test
    fun GameTestState.`a topaz proc drains the target player's magic with its own hit when the target is processed first`() =
        runInjectedGameTest(Deps::class, BoltTestModule, *SCRIPTS) { deps -> topazOnPlayer(deps, targetFirst = true) }

    /**
     * A topaz proc on a second player: Magic 99 -> 98 when this shot's hit lands, not before, and not again on the next
     * (plain) shot's hit. The shot is made between ticks at map clock C, so the target's queues first count at C + 1:
     * that is the order where the tick processed the target before the shooter, and the hit lands at C + delay. With
     * [targetFirst] false the test does what PlayerQueueProcessor does to a target processed after the shooter in the
     * shooter's own tick: each entry not yet counted at C counts down once (processedCycle = C), so the hit lands at
     * C + delay - 1.
     */
    private fun GameTestScope.topazOnPlayer(deps: Deps, targetFirst: Boolean) {
        setUp(playerHp = 99)
        val target = registerPlayer(SPOT.translate(0, 2))
        target.setBaseLevel(stats.hitpoints, 99)
        target.setCurrentLevel(stats.hitpoints, 99)
        target.setBaseLevel(stats.magic, 99)
        target.setCurrentLevel(stats.magic, 99)
        advance(ticks = 1)
        random.next = 0 // under 40 in 1000: the effect (rolled whether or not the shot hits)
        val shot = shootAt(deps, target, TOPAZ, serverDelay = 2)
        if (!targetFirst) {
            val queues = checkNotNull(target.queueList.iterator()) { "the hit wasn't queued" }
            while (queues.hasNext()) {
                val queue = queues.next()
                if (queue.processedCycle != target.currentMapClock) {
                    queue.processedCycle = target.currentMapClock
                    queue.remainingCycles--
                }
            }
            queues.cleanUp()
        }
        var landedAt = -1
        eventBus.subscribeUnbound(org.rsmod.api.player.events.PlayerHitEvents.AnyImpact::class.java) {
            if (hit === shot) landedAt = player.currentMapClock
        }
        val shotAt = player.currentMapClock
        repeat(4) {
            if (landedAt == -1) assertEquals(99, target.magicLvl, "drained before the hit landed (tick ${it + 1})")
            advance(ticks = 1)
        }
        check(landedAt != -1) { "the hit never landed" }
        val early = if (targetFirst) 0 else 1
        assertEquals(shotAt + 2 - early, landedAt, "the landing tick this order gives")
        assertEquals(98, target.magicLvl, "drained by 1 with its own hit")
        random.next = 999 // no effect
        shootAt(deps, target, TOPAZ, serverDelay = 2)
        advance(ticks = 4)
        assertEquals(98, target.magicLvl, "not drained again by the next shot")
    }

    private fun GameTestScope.shootAt(deps: Deps, target: PathingEntity, bolt: String, serverDelay: Int): org.rsmod.game.hit.Hit {
        val damage = shootAny(deps, target, bolt, serverDelay)
        return deps.bolts.queueShot(player, target, obj(bolt), damage, clientDelay = 0, serverDelay = serverDelay)
    }

    /** The max hit with [bolt], its effect not rolled: a sure hit at the max ([PlayerAccuracyOverrides]). */
    private fun GameTestScope.maxHit(deps: Deps, npc: Npc, bolt: String): Int {
        PlayerAccuracyOverrides.registerSureHit(OWNER) { _, _ -> true }
        PlayerAccuracyOverrides.registerMaxHit(OWNER) { _, _, _, _ -> true }
        random.next = 999 // over every chance: no effect
        return shoot(deps, npc, bolt)
    }

    private fun GameTestScope.setUp(playerHp: Int, npcName: String = "cow"): Npc {
        allocZoneCollision(SPOT)
        player.placeAt(SPOT.translate(-4, 0))
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, playerHp)
        player.setBaseLevel(stats.ranged, 99)
        player.setCurrentLevel(stats.ranged, 99)
        advance(ticks = 1)
        val npc = spawnNpc(SPOT, npcTypes.values.first { it.internalName == npcName })
        // Every case's hitpoints stay at or under this base: the headbar is drawn from hitpoints over the base, and a
        // fill over 255 throws before the hit's events go out.
        npc.baseHitpointsLvl = 2000
        return npc
    }

    /** Queues [damage] as the shot's hit and lets it land: the damage its landing dealt (it fails if it never landed). */
    private fun GameTestScope.land(deps: Deps, npc: Npc, bolt: String, damage: Int): Int {
        val shot = deps.bolts.queueShot(player, npc, obj(bolt), damage, clientDelay = 0, serverDelay = 1)
        var dealt = -1
        // Its own Hit, or the processor's copy cut to the npc's last hitpoints (only the damage changed).
        eventBus.subscribeUnbound(NpcHitEvents.AnyImpact::class.java) {
            if (hit === shot || hit == shot.copy(hitmark = shot.hitmark.copy(damage = hit.damage))) dealt = hit.damage
        }
        advance(ticks = 3)
        check(dealt >= 0) { "the shot's hit never landed" }
        return dealt
    }

    private fun GameTestScope.shoot(deps: Deps, npc: Npc, bolt: String): Int = shootAny(deps, npc, bolt, serverDelay = 1)

    private fun GameTestScope.shootAny(deps: Deps, target: PathingEntity, bolt: String, serverDelay: Int): Int {
        val crossbow = obj("xbows_crossbow_runite")
        val attack = CombatAttack.Ranged(InvObj(crossbow), type = null, style = null)
        return deps.bolts.rollDamage(player, target, attack, obj(bolt), clientDelay = 0, serverDelay = serverDelay)
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = objTypes.values.first { it.internalName == name }

    /** The weapon style and type tables a normal shot's accuracy and max hit read (as TormentedDemonFightTest). */
    private object BoltTestModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                // Land the queued hits (onyx, sapphire, topaz): without them no hit reaches its target.
                NpcHitScript::class,
                PlayerHitScript::class,
                BoltEffectsScript::class,
            )
        val SPOT = CoordGrid(0, 50, 50, 20, 20)
        const val OWNER = "BoltEffectsTest"
        const val RUBY = "xbows_crossbow_bolts_adamantite_tipped_ruby_enchanted"
        const val ONYX = "xbows_crossbow_bolts_runite_tipped_onyx_enchanted"
        const val OPAL = "xbows_crossbow_bolts_bronze_tipped_opal_enchanted"
        const val PEARL = "xbows_crossbow_bolts_iron_tipped_pearl_enchanted"
        const val JADE = "xbows_crossbow_bolts_blurite_tipped_jade_enchanted"
        const val SAPPHIRE = "xbows_crossbow_bolts_mithril_tipped_sapphire_enchanted"
        const val TOPAZ = "xbows_crossbow_bolts_steel_tipped_redtopaz_enchanted"
    }
}
