package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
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
import org.rsmod.api.player.poison.VENOM_BASE
import org.rsmod.api.player.poison.poisonValue
import org.rsmod.api.player.poison.setPoisonValue
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.specials.SpecialAttack
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRegistry
import org.rsmod.api.specials.energy.SpecialAttackEnergy
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.weapons.WeaponMap
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.content.other.special.attacks.melee.BloodSacrificeScript
import org.rsmod.content.other.special.attacks.melee.BloodSacrificeSpecialAttack
import org.rsmod.content.other.special.attacks.melee.HastaBlessedSwordSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.VirulenceSpecialAttack
import org.rsmod.content.other.special.attacks.melee.VirulenceWeapon
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Item 5d's specials, one real fight each (PvN combat, the spec registry; hits counted through the
 * CombatHooks listener). Every roll is pinned to 1 (random.fill): an accuracy roll of 1 lands and a
 * damage roll returns 1, so a landed special hit shows as a 1 (Virulence: its floor + 1).
 */
@Execution(ExecutionMode.SAME_THREAD)
class ItemSpecials5dTest {
    class Deps @Inject constructor(val specials: SpecialAttackRegistry)

    @Test
    fun GameTestState.`unleash lands one hit and drains the whole bar`() {
        val state = this
        // Wiki: +5% accuracy and +2.5% damage per 5% used; 100% doubles accuracy, +50% damage.
        assertEquals(20, HastaBlessedSwordSpecialAttacks.unleashSteps(1000))
        assertEquals(2.0, HastaBlessedSwordSpecialAttacks.unleashAccuracy(20), 1e-9)
        assertEquals(1.5, HastaBlessedSwordSpecialAttacks.unleashDamage(20), 1e-9)
        assertEquals(14, HastaBlessedSwordSpecialAttacks.unleashSteps(735))
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            for (hasta in HASTAE) {
                assertTrue(
                    deps.specials[InvObj(obj(state, hasta))] is SpecialAttack.Combat,
                    "$hasta registered",
                )
                assertEquals(50, cacheEnergy(state, hasta), "$hasta cache energy (5%)")
            }
            val npc = setUp(state, "brut_dragon_spear", energy = 735)
            val hits = recordHits { fire(state, npc, start = 735) }
            assertEquals(
                listOf(1),
                hits[npc].orEmpty().map { it.damage },
                "one landed hit on the target",
            )
            assertEquals(0, energy(state), "the whole bar (73.5%) is spent")
        }
    }

    @Test
    fun GameTestState.`saradomin's lightning lands one hit for 65 percent, rolled vs magic`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            assertEquals(650, cacheEnergy(state, "blessed_saradomin_sword"))
            val npc = setUp(state, "blessed_saradomin_sword")
            val hits = recordHits { fire(state, npc, start = 1000) }
            assertEquals(
                listOf(HitType.Melee to 1),
                hits[npc].orEmpty().map { it.type to it.damage },
                "hits",
            )
            assertEquals(350, energy(state), "65% spent")
            // The same pinned roll of 1 against a Magic defence no attack roll reaches: a miss,
            // though the npc's Defence (Slash) is still 1 (the normal attacks above land on it).
            npc.magicLvl = HUGE_MAGIC
            varp(state, "sa_energy", 1000)
            varp(state, "sa_attack", 1)
            val again = recordHits { fire(state, npc, start = 1000) }
            assertEquals(
                listOf(HitType.Melee to 0),
                again[npc].orEmpty().map { it.type to it.damage },
                "missed against Magic defence",
            )
            assertEquals(350, energy(state), "65% spent again")
        }
    }

    @Test
    fun GameTestState.`virulence cures venom and floors the next accurate hit`() {
        val state = this
        assertEquals(16, VirulenceSpecialAttack.virulenceDamage(16, 40, 0))
        assertEquals(40, VirulenceSpecialAttack.virulenceDamage(16, 40, 24))
        assertEquals(
            20,
            VirulenceSpecialAttack.virulenceDamage(20, 12, 5),
            "a buff above the max hit",
        )
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val npc = setUp(state, "noxious_halberd", armed = false)
            val special =
                deps.specials[InvObj(obj(state, "noxious_halberd"))] as SpecialAttack.Instant
            assertEquals(500, special.energyInHundreds, "cache energy")
            assertFalse(activate(special), "not usable unpoisoned")
            // Venom value 5 past its base: the next venom hitsplat is (5 + 3) x 2 = 16.
            player.setPoisonValue(VENOM_BASE + 5)
            assertTrue(activate(special), "usable while envenomed")
            assertEquals(0, player.poisonValue, "venom cured, no immunity")
            assertEquals(16, VirulenceSpecialAttack.buffOf(player), "buff = the venom hitsplat")
            assertEquals(500, energy(state), "50% spent")
            val hits = recordHits {
                random.fill(1, PINNED_ROLLS)
                player.opNpc2(npc)
                advanceUntil({ VirulenceSpecialAttack.buffOf(player) == null }, timeoutTicks = 10) {
                    "the buffed attack never landed"
                }
                random.clearQueued()
            }
            assertEquals(
                listOf(17),
                hits[npc].orEmpty().map { it.damage },
                "one hit: 16 floor + pinned 1",
            )
            assertEquals(500, energy(state), "no more energy spent")
        }
    }

    @Test
    fun GameTestState.`blood sacrifice lands a hit then the 25 sacrifice for 50 percent`() {
        val state = this
        // Item page: 15% of the target's max Hitpoints, capped 25 (npcs) / 15 (players), never
        // above dealt.
        assertEquals(25, BloodSacrificeSpecialAttack.bloodSacrificeHeal(25, 200, player = false))
        assertEquals(15, BloodSacrificeSpecialAttack.bloodSacrificeHeal(25, 100, player = false))
        assertEquals(15, BloodSacrificeSpecialAttack.bloodSacrificeHeal(25, 200, player = true))
        assertEquals(10, BloodSacrificeSpecialAttack.bloodSacrificeHeal(10, 200, player = false))
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            assertEquals(500, cacheEnergy(state, "ancient_godsword"))
            val npc = setUp(state, "ancient_godsword")
            val hits = recordHits {
                fire(state, npc, start = 1000)
                random.fill(1, PINNED_ROLLS)
                advanceUntil({ npc.typeless() > 0 }, timeoutTicks = 12) { "no sacrifice hit" }
                random.clearQueued()
            }
            val onNpc = hits[npc].orEmpty()
            assertEquals(
                HitType.Melee to 1,
                onNpc.first().let { it.type to it.damage },
                "the special's hit",
            )
            assertEquals(
                listOf(25),
                onNpc.filter { it.type == HitType.Typeless }.map { it.damage },
                "sacrifice",
            )
            assertEquals(500, energy(state), "50% spent")
        }
    }

    @Test
    fun GameTestState
        .`blood sacrifice heals what it dealt and reaches a large target's far side`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *QUIET_SCRIPTS) { _ ->
            val npc = setUp(state, "ancient_godsword", npcName = "cow")
            assertEquals(2, npc.size, "a size-2 target")
            val hits = recordHits {
                fire(state, npc, start = 1000)
                // Stop fighting; stand 4 tiles east of the cow's east edge (5 from its south-west
                // tile): still inside the five tiles, measured size-aware.
                player.clearInteraction()
                npc.noneMode()
                player.placeAt(npc.coords.translate(npc.size + 3, 0))
                advance(ticks = 2)
                // 10 left: the 25 deals 10, so the heal is 10 (below 15% of 200 and the 25 cap).
                npc.hitpoints = 10
                player.setCurrentLevel(stats.hitpoints, 50)
                advanceUntil({ npc.typeless() > 0 }, timeoutTicks = 12) { "no sacrifice hit" }
                assertEquals(50, player.hitpoints, "no heal before the sacrifice lands")
                advanceUntil({ player.hitpoints != 50 }, timeoutTicks = 3) { "no heal" }
                assertEquals(0, npc.hitpoints, "the sacrifice dealt the last 10")
            }
            assertEquals(1, hits[npc].orEmpty().count { it.type == HitType.Typeless }, "sacrifice")
            assertEquals(60, player.hitpoints, "healed the 10 dealt")
            assertEquals(500, energy(state), "50% spent")
        }
    }

    @Test
    fun GameTestState.`blood sacrifice on a player heals at most the damage dealt`() {
        val state = this
        // 5 Hitpoints left: 15% of 99 (14) is under the 15 PvP cap, the 5 dealt is under both.
        assertEquals(5, BloodSacrificeSpecialAttack.bloodSacrificeHeal(5, 99, player = true))
        runInjectedGameTest(Deps::class, FightModule, *QUIET_SCRIPTS) { _ ->
            setUp(state, "ancient_godsword")
            val victim = registerPlayer(player.coords.translate(1, 0))
            victim.setBaseLevel(stats.hitpoints, 99)
            victim.setCurrentLevel(stats.hitpoints, 5)
            player.setCurrentLevel(stats.hitpoints, 50)
            val hits = recordHits {
                BloodSacrificeSpecialAttack.mark(player, victim)
                advanceUntil({ player.hitpoints != 50 }, timeoutTicks = 12) { "no heal" }
            }
            assertEquals(
                1,
                hits[victim].orEmpty().count { it.type == HitType.Typeless },
                "one sacrifice hit",
            )
            assertEquals(55, player.hitpoints, "healed the 5 dealt, not 14")
        }
    }

    /**
     * Attacks [npc] with the special armed and every roll pinned to 1, until energy leaves [start].
     */
    private fun GameTestScope.fire(state: GameTestState, npc: Npc, start: Int) {
        random.fill(1, PINNED_ROLLS)
        player.opNpc2(npc)
        advanceUntil({ energy(state) < start }, timeoutTicks = 10) { "no special fired" }
        random.clearQueued()
    }

    /** As the combat tab's special bar: activate, then take the registered energy on success. */
    private fun GameTestScope.activate(special: SpecialAttack.Instant): Boolean {
        var activated = false
        player.withProtectedAccess { activated = with(special.special) { activate() } }
        if (activated) SpecialAttackEnergy().takeSpecialEnergy(player, special.energyInHundreds)
        return activated
    }

    private fun obj(state: GameTestState, name: String) =
        state.cacheTypes.objs.values.first { it.internalName == name }

    private fun cacheEnergy(state: GameTestState, weapon: String): Int? {
        val energyEnum =
            state.cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        return energyEnum.primitiveMap[obj(state, weapon).id] as? Int
    }

    private fun GameTestScope.setUp(
        state: GameTestState,
        weapon: String,
        energy: Int = 1000,
        armed: Boolean = true,
        npcName: String = "man",
    ): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        player.worn[Wearpos.RightHand.slot] = InvObj(obj(state, weapon))
        varp(state, "sa_energy", energy)
        varp(state, "sa_attack", if (armed) 1 else 0)
        advance(ticks = 10)
        val type = state.cacheTypes.npcs.values.first { it.internalName == npcName }
        val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseHitpointsLvl = 200
        npc.hitpoints = 200
        return npc
    }

    private fun GameTestScope.varp(state: GameTestState, name: String, value: Int) =
        VarPlayerIntMapSetter.set(
            player,
            state.cacheTypes.varps.values.first { it.internalName == name },
            value,
        )

    private fun GameTestScope.energy(state: GameTestState): Int =
        player.vars[state.cacheTypes.varps.values.first { it.internalName == "sa_energy" }]

    private var recorded: MutableMap<PathingEntity, MutableList<Hit>> = mutableMapOf()

    private fun Npc.typeless(): Int = recorded[this].orEmpty().count { it.type == HitType.Typeless }

    /** Hits queued while [block] runs, per target (npcs and the player). */
    private inline fun recordHits(block: () -> Unit): Map<PathingEntity, List<Hit>> {
        val counts = mutableMapOf<PathingEntity, MutableList<Hit>>()
        recorded = counts
        val previous = CombatHooks.listener
        CombatHooks.listener =
            object : CombatListener {
                override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
                    counts.getOrPut(target) { mutableListOf() } += hit
                }

                override fun accuracy(
                    source: PathingEntity,
                    target: PathingEntity,
                    style: String,
                    success: Boolean,
                ) = Unit

                override fun maxHit(
                    source: PathingEntity,
                    target: PathingEntity,
                    style: String,
                    max: Int,
                ) = Unit

                override fun attackDelay(player: Player, cycles: Int) = Unit

                override fun special(
                    source: PathingEntity,
                    name: String,
                    trigger: Map<String, Any?>,
                ) = Unit
            }
        try {
            block()
        } finally {
            CombatHooks.listener = previous
        }
        return counts
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(org.rsmod.api.specials.SpecialAttackModule())
            install(WeaponModule())
            val specials = Multibinder.newSetBinder(binder(), SpecialAttackMap::class.java)
            specials.addBinding().to(HastaBlessedSwordSpecialAttacks::class.java)
            specials.addBinding().to(VirulenceSpecialAttack::class.java)
            specials.addBinding().to(BloodSacrificeSpecialAttack::class.java)
            Multibinder.newSetBinder(binder(), WeaponMap::class.java)
                .addBinding()
                .to(VirulenceWeapon::class.java)
        }
    }

    private companion object {
        val SPOT = CoordGrid(3264, 3200)
        const val PINNED_ROLLS = 400
        const val HUGE_MAGIC = 10_000_000

        val HASTAE =
            listOf(
                "brut_dragon_spear",
                "brut_dragon_spear_p",
                "brut_dragon_spear_p+",
                "brut_dragon_spear_p++",
                "brut_dragon_spear_kp",
            )

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName(name).kotlin as KClass<out PluginScript>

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
                BloodSacrificeScript::class,
            )

        /** Without npc retaliation: the target never fights back. */
        val QUIET_SCRIPTS: Array<KClass<out PluginScript>> =
            SCRIPTS.filter { it.qualifiedName?.endsWith("NpcRetaliateScript") != true }
                .toTypedArray()
    }
}
