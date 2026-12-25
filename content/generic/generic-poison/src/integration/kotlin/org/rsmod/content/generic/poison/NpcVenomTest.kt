package org.rsmod.content.generic.poison

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varns
import org.rsmod.api.death.NpcDropsEvent
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.npc.hit.modifier.StandardNpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.poison.POISON_HIT_INTERVAL
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Venom on npcs (WeaponPoison, OSRS Wiki "Venom" and "Serpentine helm"): the numbers and chances directly, the
 * immunity data against the cache, and real fights with the noxious halberd: venom's rising hits, poison instead on a
 * venom-immune boss, nothing on one immune to both, and a boss that dies by venom pays out to the player who applied it.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NpcVenomTest {
    class Deps @Inject constructor(val modifier: StandardNpcHitModifier)

    @AfterEach
    fun resetSeam() {
        WeaponPoison.forceRoll = false
    }

    @Test
    fun `venom hits 6 and 2 more each time, at most 20`() {
        // Wiki "Venom damage": D(t) = (t + 1)(t + 6) for t up to 7, then 20 more each hit.
        val hits = WeaponPoison.venomHits(10)
        assertEquals(listOf(6, 8, 10, 12, 14, 16, 18, 20, 20, 20), hits)
        for (t in 0..7) assertEquals((t + 1) * (t + 6), hits.take(t + 1).sum(), "D($t)")
        assertEquals(20 * 9 - 36, hits.sum(), "D(9)")
    }

    @Test
    fun GameTestState.`the chances by weapon and helm are the wiki's`() = runBasicGameTest {
        fun id(name: String) = cacheTypes.objs.values.first { it.internalName == name }.id
        val melee = HitType.Melee
        val own = listOf("toxic_tots_charged" to HitType.Magic, "toxic_tots_i_charged_orn" to HitType.Magic, "toxic_sotd_charged" to HitType.Magic, "toxic_sotd_charged" to HitType.Melee, "toxic_blowpipe_loaded" to HitType.Ranged)
        for ((name, type) in own) {
            assertEquals(4, WeaponPoison.venomChance(id(name), type, helm = false, poisonedWeapon = false), "$name $type")
            assertEquals(1, WeaponPoison.venomChance(id(name), type, helm = true, poisonedWeapon = false), "$name $type + helm")
        }
        // A hit of another style the player deals with it in hand (a cannon's ranged) is not the weapon's.
        val other = listOf("toxic_tots_charged" to HitType.Ranged, "toxic_tots_charged" to HitType.Melee, "toxic_sotd_charged" to HitType.Ranged, "toxic_blowpipe_loaded" to HitType.Magic, "toxic_blowpipe_loaded" to HitType.Melee)
        for ((name, type) in other) {
            assertNull(WeaponPoison.venomChance(id(name), type, helm = true, poisonedWeapon = false), "$name $type")
        }
        val halberd = id("noxious_halberd")
        assertEquals(3, WeaponPoison.venomChance(halberd, melee, helm = false, poisonedWeapon = false), "halberd 33%")
        assertEquals(2, WeaponPoison.venomChance(halberd, melee, helm = true, poisonedWeapon = false), "halberd + helm 50%")
        val dagger = id("bronze_dagger")
        assertEquals(6, WeaponPoison.venomChance(dagger, melee, helm = true, poisonedWeapon = false), "helm, plain melee 1/6")
        assertEquals(2, WeaponPoison.venomChance(id("bronze_dagger_p"), melee, helm = true, poisonedWeapon = true), "helm, poisoned 1/2")
        assertNull(WeaponPoison.venomChance(dagger, melee, helm = false, poisonedWeapon = false), "nothing envenoms")
        assertNull(WeaponPoison.venomChance(id("bronze_dagger_p"), melee, helm = false, poisonedWeapon = true), "poison is no venom")
        assertNull(WeaponPoison.venomChance(id("shortbow"), HitType.Ranged, helm = true, poisonedWeapon = false), "helm: melee only")
    }

    /** The table lists only what the cache's param doesn't cover, and only poisonable npcs. */
    @Test
    fun GameTestState.`the venom table adds only what the cache's param misses`() = runBasicGameTest {
        val byName = cacheTypes.npcs.values.associateBy { it.internalName }
        assertEquals(41, VenomImmunity.names.size)
        for (name in VenomImmunity.names) {
            val type = checkNotNull(byName[name]) { "$name is no cache npc" }
            assertEquals(0, type.paramOrNull(params.venom_immunity) ?: 0, "$name: the param already marks it")
            assertTrue(type.paramOrNull(params.poison_immunity) != 1 && !PoisonImmunity.isImmune(name)) { "$name is poison-immune" }
        }
    }

    @Test
    fun GameTestState.`the noxious halberd envenoms in a real fight, its hits rising by 2`() = fight("man") { npc, impacts ->
        assertEquals(WeaponPoison.VENOM_START, WeaponPoison.venomOf(npc), "envenomed")
        assertNull(WeaponPoison.severityOf(npc), "venom, not poison")
        WeaponPoison.forceRoll = false
        npc.hitpoints = HP
        keepInCombat(npc, ticks = 2 * POISON_HIT_INTERVAL + 2)
        val venom = impacts.filter { it.first == HitType.Typeless }.map { it.second }
        assertEquals(listOf(6, 8), venom.take(2), "venom hits: $impacts")
    }

    @Test
    fun GameTestState.`a venom-immune boss is poisoned instead`() = fight("mole_giant") { npc, _ ->
        assertNull(WeaponPoison.venomOf(npc), "the Giant Mole is immune to venom")
        assertEquals(WeaponPoison.VENOM_AS_POISON, WeaponPoison.severityOf(npc), "poisoned instead")
    }

    @Test
    fun GameTestState.`a boss immune to both gets nothing`() = fight("godwars_bandos_avatar", rolls = 2) { npc, _ ->
        assertNull(WeaponPoison.venomOf(npc), "Graardor envenomed")
        assertNull(WeaponPoison.severityOf(npc), "Graardor poisoned")
    }

    /** Wiki: venom damage is the player's; the King Black Dragon dies by venom alone and pays out to them. */
    @Test
    fun GameTestState.`a boss killed by venom alone pays out to the player who applied it`() = fight("king_dragon") { npc, _ ->
        WeaponPoison.forceRoll = false
        // The player stops: only venom hits from now on.
        player.clearInteraction()
        player.placeAt(SPOT.translate(8, 0))
        val killed = ArrayList<NpcKilledEvent>()
        val drops = ArrayList<NpcDropsEvent>()
        eventBus.subscribeUnbound(NpcKilledEvent::class.java) { if (this.npc === npc) killed += this }
        eventBus.subscribeUnbound(NpcDropsEvent::class.java) { if (this.npc === npc) drops += this }
        npc.hitpoints = KILL_HP
        keepInCombat(npc, ticks = 2 * POISON_HIT_INTERVAL + 10)
        assertEquals(listOf(player), killed.map { it.hero }, "the kill is the player's")
        assertTrue(drops.singleOrNull()?.let { it.hero === player && it.drops.isNotEmpty() } == true) { "drops: $drops" }
        assertNull(WeaponPoison.venomOf(npc), "dead: its venom is dropped")
    }

    /** Venom's hit cut to 0 by the npc (a boss's shield: here its Modify event) credits the player nothing. */
    @Test
    fun GameTestState.`a venom hit cut to 0 credits no hero points`() = fight("man") { npc, impacts ->
        WeaponPoison.forceRoll = false
        player.clearInteraction()
        player.placeAt(SPOT.translate(8, 0))
        // Modify is keyed by the npc's type; the handler checks this one npc, so it leaves every other man alone.
        eventBus.subscribeKeyed(NpcHitEvents.Modify::class.java, npc.visType.id.toLong()) {
            if (this.npc === npc && hit.type == HitType.Typeless) hit.damage = 0
        }
        // A melee hit still on its way lands first.
        advance(ticks = 2)
        npc.hitpoints = HP
        val before = points(npc)
        val seen = impacts.size
        keepInCombat(npc, ticks = 2 * POISON_HIT_INTERVAL + 2)
        assertTrue(impacts.drop(seen).count { it.first == HitType.Typeless } >= 2) { "venom hits: $impacts" }
        assertEquals(before, points(npc), "hero points after venom hits cut to 0")
        assertEquals(HP, npc.hitpoints, "nothing dealt")
    }

    /** Out of combat venom's timer stops (Mod Ash 2019), and 54 s out of combat clears it (Wiki changes, 2023). */
    @Test
    fun GameTestState.`out of combat venom pauses, then clears after 54 seconds`() = fight("man") { npc, impacts ->
        WeaponPoison.forceRoll = false
        player.clearInteraction()
        player.placeAt(SPOT.translate(8, 0))
        npc.hitpoints = HP
        npc.vars[varns.lastattack] = npc.currentMapClock
        val seen = impacts.size
        // Paused: past two of its 30-tick hits, nothing hits and its next hit is still the first's.
        advance(ticks = 2 * POISON_HIT_INTERVAL + 2)
        assertEquals(0, impacts.drop(seen).count { it.first == HitType.Typeless }, "venom hits out of combat: $impacts")
        assertEquals(WeaponPoison.VENOM_START, WeaponPoison.venomOf(npc), "paused, not cleared")
        // Its first timer tick 54 s (90 ticks) past the end of combat clears it.
        advance(ticks = 2 * POISON_HIT_INTERVAL)
        assertNull(WeaponPoison.venomOf(npc), "cleared after 54 s out of combat")
        assertEquals(HP, npc.hitpoints, "it never hit")
    }

    /** Wiki "Serpentine helm": with a plain melee weapon, 1 in 6 (the roll forced here) envenoms in a real fight. */
    @Test
    fun GameTestState.`the serpentine helm envenoms with a plain melee weapon`() =
        fight("man", weapon = "bronze_dagger", hat = "serpentine_helm_charged") { npc, _ ->
            assertEquals(WeaponPoison.VENOM_START, WeaponPoison.venomOf(npc), "envenomed by the helm")
        }

    /**
     * A cannon's hit is the player's ranged hit with their weapon in hand: holding a trident or a blowpipe it never
     * envenoms (the hit names the cannonball as its ammo); the weapons' own hits do.
     */
    @Test
    fun GameTestState.`a cannon's hit doesn't envenom whatever the player holds`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            WeaponPoison.forceRoll = true
            try {
                fun obj(name: String) = state.cacheTypes.objs.values.first { it.internalName == name }
                for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
                player.placeAt(SPOT)
                advance(ticks = 2)
                val man = state.cacheTypes.npcs.values.first { it.internalName == "man" }
                for ((weapon, own) in listOf("toxic_tots_charged" to HitType.Magic, "toxic_blowpipe_loaded" to HitType.Ranged)) {
                    player.worn[Wearpos.RightHand.slot] = InvObj(obj(weapon))
                    val npc = spawnNpc(player.coords.translate(-2, 0), man)
                    npc.baseHitpointsLvl = HP
                    npc.hitpoints = HP
                    npc.queueHit(player, 1, HitType.Ranged, 5, deps.modifier, sourceSecondary = obj("mcannonball"))
                    npc.queueHit(player, 1, HitType.Ranged, 5, deps.modifier, sourceSecondary = obj("granite_cannonball"))
                    advance(ticks = 3)
                    assertNull(WeaponPoison.venomOf(npc), "$weapon: a cannon's hits envenomed")
                    npc.queueHit(player, 1, own, 5, deps.modifier)
                    advance(ticks = 3)
                    assertEquals(WeaponPoison.VENOM_START, WeaponPoison.venomOf(npc), "$weapon: its own $own hit")
                }
            } finally {
                WeaponPoison.forceRoll = false
            }
        }
    }

    private fun points(npc: Npc): Int = npc.heroPoints.toMutableList().sumOf { it.points }

    /*
     * A fight goes on (the npc's last attack refreshed every tick), so venom keeps hitting; this test's npcs never hit
     * back (no retaliation script), so the player stays where the test puts them.
     */
    private fun GameTestScope.keepInCombat(npc: Npc, ticks: Int) {
        repeat(ticks) {
            if (npc.hitpoints > 0) npc.vars[varns.lastattack] = npc.currentMapClock
            advance(ticks = 1)
        }
    }

    /**
     * The noxious halberd's melee on [name] with the roll forced, until [rolls] damaging hits have landed; then
     * [body] with the hits seen so far.
     */
    private fun GameTestState.fight(
        name: String,
        rolls: Int = 1,
        weapon: String = "noxious_halberd",
        hat: String? = null,
        body: GameTestScope.(Npc, MutableList<Pair<HitType, Int>>) -> Unit,
    ) {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            WeaponPoison.forceRoll = true
            try {
                for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
                player.placeAt(SPOT)
                for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence)) {
                    player.setBaseLevel(stat, 99)
                    player.setCurrentLevel(stat, 99)
                }
                player.worn[Wearpos.RightHand.slot] = InvObj(state.cacheTypes.objs.values.first { it.internalName == weapon })
                if (hat != null) player.worn[Wearpos.Hat.slot] = InvObj(state.cacheTypes.objs.values.first { it.internalName == hat })
                advance(ticks = 10)
                val type = state.cacheTypes.npcs.values.first { it.internalName == name }
                val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
                npc.infoProtocol = ObservedNpcInfo
                npc.baseHitpointsLvl = HP
                npc.hitpoints = HP
                npc.defenceLvl = 1
                npc.baseDefenceLvl = 1
                val impacts = ArrayList<Pair<HitType, Int>>()
                eventBus.subscribeUnbound(NpcHitEvents.AnyImpact::class.java) {
                    if (this.npc === npc) impacts += hit.type to hit.damage
                }
                player.opNpc2(npc)
                advanceUntil({ impacts.count { it.first == HitType.Melee && it.second > 0 } >= rolls }, timeoutTicks = 60) {
                    "fewer than $rolls damaging hits: $impacts"
                }
                body(npc, impacts)
            } finally {
                WeaponPoison.forceRoll = false
            }
        }
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val HP = 5000
        /** Two venom hits: 6 + 8. */
        const val KILL_HP = 14

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        /** No retaliation: the npcs never hit back. */
        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                WeaponPoison::class,
            )
    }
}
