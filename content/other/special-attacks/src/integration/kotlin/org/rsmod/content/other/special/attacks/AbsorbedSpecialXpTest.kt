package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varns
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.poison.VENOM_BASE
import org.rsmod.api.player.poison.setPoisonValue
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.specials.SpecialAttack
import org.rsmod.api.specials.SpecialAttackRegistry
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.content.other.special.attacks.melee.VirulenceSpecialAttack
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Backlog #1226 across the special attacks: a special whose hits the target absorbs pays no xp
 * (Wiki "Combat": xp comes "from dealing damage"). Each special is used twice with every roll
 * pinned to [ROLL]: on a man without armour, where it must pay xp (so its hit did land), and on one
 * whose flat armour absorbs every hit, where it must pay none in any combat stat.
 *
 * The exact xp for a hit cut in part is pinned in SpecialAttackXpTest and CombatXpFollowsHitTest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AbsorbedSpecialXpTest {
    class Deps @Inject constructor(val specials: SpecialAttackRegistry)

    @Test
    fun GameTestState.`every damaging special pays xp only for damage dealt`() {
        val state = this
        val unarmoured = WEAPONS.associate { it.obj to specialXp(state, it, flatArmour = 0) }
        assertEquals(emptyMap<String, Int>(), unarmoured.filterValues { it <= 0 }, "specials that gave no xp without armour")
        val absorbed = WEAPONS.associate { it.obj to specialXp(state, it, flatArmour = ABSORB) }
        assertEquals(emptyMap<String, Int>(), absorbed.filterValues { it != 0 }, "fine xp given for absorbed hits")
    }

    @Test
    fun GameTestState.`quick smash pays xp only for damage dealt`() {
        val state = this
        fun smashXp(flatArmour: Int): Int {
            var gained = 0
            runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
                val npc = setUp(state, Weapon("granite_maul"), flatArmour, armed = false)
                pin()
                // The special needs an attack in progress: one normal hit first.
                player.opNpc2(npc)
                advanceUntil({ player.actionDelay > player.currentMapClock }, timeoutTicks = 10) { "no normal attack" }
                val special = deps.specials[InvObj(obj(state, "granite_maul"))] as SpecialAttack.Instant
                val before = combatXp()
                var activated = false
                player.withProtectedAccess { activated = with(special.special) { activate() } }
                assertTrue(activated, "Quick Smash activated")
                gained = combatXp() - before
                random.clearQueued()
            }
            return gained
        }
        assertTrue(smashXp(flatArmour = 0) > 0, "no xp without armour")
        assertEquals(0, smashXp(flatArmour = ABSORB), "fine xp for an absorbed Quick Smash")
    }

    @Test
    fun GameTestState.`a virulence hit pays xp only for damage dealt`() {
        val state = this
        fun virulenceXp(flatArmour: Int): Int {
            var gained = 0
            runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
                val npc = setUp(state, Weapon("noxious_halberd"), flatArmour, armed = false)
                val special = deps.specials[InvObj(obj(state, "noxious_halberd"))] as SpecialAttack.Instant
                player.setPoisonValue(VENOM_BASE + 5)
                var activated = false
                player.withProtectedAccess { activated = with(special.special) { activate() } }
                assertTrue(activated, "Virulence activated")
                val before = combatXp()
                pin()
                player.opNpc2(npc)
                advanceUntil({ VirulenceSpecialAttack.buffOf(player) == null }, timeoutTicks = 10) { "the buffed attack never landed" }
                gained = combatXp() - before
                random.clearQueued()
            }
            return gained
        }
        assertTrue(virulenceXp(flatArmour = 0) > 0, "no xp without armour")
        assertEquals(0, virulenceXp(flatArmour = ABSORB), "fine xp for an absorbed Virulence hit")
    }

    /** The fine xp [weapon]'s special gives, over every combat stat, up to the tick it is used. */
    private fun specialXp(state: GameTestState, weapon: Weapon, flatArmour: Int): Int {
        var gained = 0
        state.runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon, flatArmour, armed = true)
            val before = combatXp()
            pin()
            player.opNpc2(npc)
            advanceUntil({ energy(state) < FULL }, timeoutTicks = 10) { "${weapon.obj}: no special fired" }
            gained = combatXp() - before
            random.clearQueued()
        }
        return gained
    }

    private fun GameTestScope.setUp(state: GameTestState, weapon: Weapon, flatArmour: Int, armed: Boolean): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        for (stat in COMBAT_STATS) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        val count = if (weapon.thrown) AMMO else 1
        player.worn[Wearpos.RightHand.slot] = InvObj(obj(state, weapon.obj), count = count)
        if (weapon.ammo != null) player.worn[Wearpos.Quiver.slot] = InvObj(obj(state, weapon.ammo), count = AMMO)
        if (weapon.blueMoonSet) {
            player.worn[Wearpos.Hat.slot] = InvObj(obj(state, "frost_moon_helm"))
            player.worn[Wearpos.Torso.slot] = InvObj(obj(state, "frost_moon_chestplate"))
            player.worn[Wearpos.Legs.slot] = InvObj(obj(state, "frost_moon_tassets"))
        }
        varp(state, "sa_energy", FULL)
        varp(state, "sa_attack", if (armed) 1 else 0)
        advance(ticks = 10)
        val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseHitpointsLvl = NPC_HP
        npc.hitpoints = NPC_HP
        npc.regenClock = Int.MAX_VALUE
        // AiSpawnScript (not loaded here) sets this at spawn.
        npc.combatXpMultiplier = 1000
        npc.vars[varns.flat_armour] = flatArmour
        return npc
    }

    private fun GameTestScope.pin() = repeat(PINS) { random.next = ROLL }

    private fun GameTestScope.combatXp(): Int = COMBAT_STATS.sumOf { player.statMap.getFineXP(it) }

    private fun obj(state: GameTestState, name: String) = state.cacheTypes.objs.values.first { it.internalName == name }

    private fun GameTestScope.varp(state: GameTestState, name: String, value: Int) =
        VarPlayerIntMapSetter.set(player, state.cacheTypes.varps.values.first { it.internalName == name }, value)

    private fun GameTestScope.energy(state: GameTestState): Int =
        player.vars[state.cacheTypes.varps.values.first { it.internalName == "sa_energy" }]

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    /** Every special the server registers (the content module), as it registers them. */
    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(org.rsmod.api.specials.SpecialAttackModule())
            install(WeaponModule())
            install(SpecialAttackModule())
        }
    }

    private data class Weapon(
        val obj: String,
        val ammo: String? = null,
        val thrown: Boolean = false,
        val blueMoonSet: Boolean = false,
    )

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val ROLL = 5
        const val ABSORB = 200
        const val PINS = 64
        const val NPC_HP = 500
        const val AMMO = 100
        const val FULL = 1000

        val COMBAT_STATS
            get() = listOf(stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic, stats.hitpoints)

        /** One weapon for each place a special pays xp. */
        val WEAPONS =
            listOf(
                Weapon("abyssal_tentacle"),
                Weapon("frostmoon_spear", blueMoonSet = true),
                // The dual macuahuitl (blood moon set needed) pays through the same function.
                Weapon("crimson_kisten"),
                Weapon("ancient_godsword"),
                Weapon("ags"),
                Weapon("darklight"),
                Weapon("voidwaker"),
                Weapon("brut_dragon_spear"),
                Weapon("blessed_saradomin_sword"),
                // Its melee hit and its lightning (Magic xp).
                Weapon("saradomin_sword"),
                Weapon("dragon_dagger"),
                Weapon("abyssal_dagger"),
                Weapon("dragon_2h_sword"),
                Weapon("darkbow", ammo = "rune_arrow"),
                Weapon("magic_shortbow", ammo = "rune_arrow"),
                Weapon("dragon_knife", thrown = true),
            )

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
                script("org.rsmod.api.combat.scripts.NpcRetaliateScript"),
                script("org.rsmod.api.specials.scripts.SpecialAttackScript"),
                script("org.rsmod.api.weapons.scripts.WeaponScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
            )
    }
}
