package org.rsmod.content.other.special.attacks.ranged

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.manager.PlayerAccuracyOverrides
import org.rsmod.api.combat.manager.RangedAmmoManager
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.quiver
import org.rsmod.api.player.righthand
import org.rsmod.api.player.stat.rangedLvl
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.combat.RangedSpecialAttack
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.proj.ProjAnimType
import org.rsmod.game.type.spot.SpotanimType

/**
 * Ranged specials that fire the weapon's own ammunition (OSRS Wiki weapon pages and "Special
 * attacks"; energy is the cache's sa_energy_requirements).
 *
 * - Magic shortbow and (i), Snapshot (55% / 50%): two arrows, each rolled on its own at 10/7
 *   accuracy, with the bow-spec max hit below.
 * - Magic longbow and magic comp bow, Powershot (35%): one arrow that always hits, bow-spec max hit.
 * - Seercull, Soulshot (100%): one arrow that always hits, bow-spec max hit; the target's Magic
 *   drops by the damage, only while it is not already lowered.
 * - Light and heavy ballista (and (or)), Concentrated Shot (65%): one javelin at 125% accuracy and
 *   damage.
 * - Dragon knife (and p, p+, p++), Duality (25%): two knives, each rolled on its own, no multiplier.
 * - Dragon thrownaxe, Momentum Throw (25%): one axe at 125% accuracy. It counts as a normal attack
 *   (the weapon's delay follows). Not modelled: the Wiki's "fires on the next tick, skipping the
 *   remaining delay" (the combat script holds every attack until the delay ends).
 * - Magic comp bow: Powershot uses the magic longbow's speed, a tick slower than the comp bow.
 * - Thrown specials stop combat with "That was your last one!" after the last knife or axe, as a
 *   normal throw does.
 *
 * Bow-spec max hit (Snapshot, Powershot, Soulshot): floor(0.5 + (visible Ranged + 10) x (ammo
 * ranged strength + 64) / 640); prayers and other gear don't count. The Wiki doesn't say these
 * specials need a second arrow or knife: with one left, one is fired. Specials whose own player
 * animation isn't identified in the cache (Powershot, Soulshot, Concentrated Shot) play the
 * weapon's attack animation.
 */
class StandardRangedSpecialAttacks
@Inject
constructor(private val objTypes: ObjTypeList, private val ammunition: RangedAmmoManager) :
    SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        val shooter = Shooter(manager, ammunition, objTypes)
        for (obj in RangedSpecialObjs.magic_shortbows) registerRanged(obj, Snapshot(shooter))
        registerRanged(RangedSpecialObjs.magic_longbow, Powershot(shooter, soulshot = false))
        registerRanged(RangedSpecialObjs.magic_comp_bow, Powershot(shooter, soulshot = false, slower = true))
        registerRanged(RangedSpecialObjs.seercull, Powershot(shooter, soulshot = true))
        for (obj in RangedSpecialObjs.ballistas) registerRanged(obj, ConcentratedShot(shooter))
        for (obj in RangedSpecialObjs.dragon_knives) registerRanged(obj, Duality(shooter))
        registerRanged(RangedSpecialObjs.dragon_thrownaxe, MomentumThrow(shooter))
    }

    /** One shot's ammo: the quiver obj (bows, ballistas) or the thrown weapon itself. */
    private class Ammo(val type: UnpackedObjType, val thrown: Boolean, val travel: SpotanimType, val count: Int)

    private class Shooter(
        val manager: SpecialAttackManager,
        private val ammunition: RangedAmmoManager,
        private val objTypes: ObjTypeList,
    ) {
        /** The same checks as a normal ranged attack; null (combat stopped) when it can't fire. */
        fun ProtectedAccess.ammo(attack: CombatAttack.Ranged, thrown: Boolean): Ammo? {
            val weapon = objTypes[attack.weapon]
            val quiver = objTypes.getOrNull(player.quiver)
            if (!ammunition.attemptAmmoUsage(player, weapon, quiver)) {
                manager.stopCombat(this)
                return null
            }
            val type = if (thrown) weapon else quiver
            val travel = type?.paramOrNull(params.proj_travel)
            if (type == null || travel == null) {
                manager.stopCombat(this)
                mes("You are unable to fire your ammunition.")
                return null
            }
            val count = if (thrown) player.righthand?.count ?: 0 else player.quiver?.count ?: 0
            return Ammo(type, thrown, travel, count)
        }

        /** The weapon's attack animation and sound (a normal shot's). */
        fun ProtectedAccess.weaponAnim(attack: CombatAttack.Ranged) {
            val weapon = objTypes[attack.weapon]
            weapon.paramOrNull(params.attack_anim_stance1)?.let(::anim)
            weapon.paramOrNull(params.attack_sound_stance1)?.let(::soundSynth)
        }

        fun projanim(attack: CombatAttack.Ranged): ProjAnimType =
            objTypes[attack.weapon].paramOrNull(params.proj_type) ?: projanims.arrow

        /** Fires one projectile, spends one ammo, and queues [damage] for when it lands. */
        fun ProtectedAccess.fire(
            target: PathingEntity,
            attack: CombatAttack.Ranged,
            ammo: Ammo,
            damage: Int,
            travel: SpotanimType = ammo.travel,
            projanim: ProjAnimType = projanim(attack),
        ) {
            val proj = manager.spawnProjectile(this, target, travel, projanim)
            if (ammo.thrown) {
                ammunition.useThrownWeapon(player, ammo.type, target.coords, dropDelay = proj.serverCycles)
            } else {
                ammunition.useQuiverAmmo(player, ammo.type, target.coords, dropDelay = proj.serverCycles)
            }
            val hitAmmo: ObjType? = if (ammo.thrown) null else ammo.type
            val hit = manager.queueRangedHit(this, target, hitAmmo, damage, proj.clientCycles, proj.serverCycles)
            manager.giveCombatXp(this, target, attack, hit.damage)
        }

        /**
         * A bow-spec hit on [target]: 1..max when it lands (as the engine's landed hits), 0 otherwise. Its max is cut
         * as every ranged max is (PlayerAccuracyOverrides.cutMaxHit), as this roll doesn't go through the attack
         * manager's max.
         */
        fun ProtectedAccess.bowSpecDamage(target: PathingEntity, ammo: Ammo, landed: Boolean): Int {
            val max = bowSpecMax(player, target, player.rangedLvl, ammo.type.param(params.ranged_strength))
            return if (landed && max > 0) random.of(1, max) else 0
        }
    }

    private abstract class Standard(protected val shooter: Shooter) : RangedSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Ranged): Boolean =
            run(target, attack)

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Ranged): Boolean =
            run(target, attack)

        private fun ProtectedAccess.run(target: PathingEntity, attack: CombatAttack.Ranged): Boolean {
            if (!special(target, attack)) return false
            if (player.righthand == null) {
                // The last thrown knife or axe is gone: stop, as a normal throw does.
                mes("That was your last one!")
                return true
            }
            shooter.manager.continueCombat(this, target)
            return true
        }

        /** Fires the special; false (no energy spent) when the weapon can't fire. */
        abstract fun ProtectedAccess.special(target: PathingEntity, attack: CombatAttack.Ranged): Boolean
    }

    private class Snapshot(shooter: Shooter) : Standard(shooter) {
        override fun ProtectedAccess.special(target: PathingEntity, attack: CombatAttack.Ranged): Boolean =
            with(shooter) {
                val ammo = ammo(attack, thrown = false) ?: return false
                anim(RangedSpecialSeqs.snapshot)
                spotanim(RangedSpecialSpots.snapshot, height = 96, slot = constants.spotanim_slot_combat)
                val projs = listOf(projanims.doublearrow_one, projanims.doublearrow_two)
                for (projanim in projs.take(ammo.count.coerceIn(1, 2))) {
                    val landed =
                        manager.rollRangedAccuracy(
                            this@special,
                            target,
                            attack.type,
                            attack.style,
                            attack.type,
                            SNAPSHOT_ACCURACY,
                        )
                    fire(target, attack, ammo, bowSpecDamage(target, ammo, landed), projanim = projanim)
                }
                true
            }
    }

    private class Powershot(
        shooter: Shooter,
        private val soulshot: Boolean,
        private val slower: Boolean = false,
    ) : Standard(shooter) {
        override fun ProtectedAccess.special(target: PathingEntity, attack: CombatAttack.Ranged): Boolean =
            with(shooter) {
                val ammo = ammo(attack, thrown = false) ?: return false
                weaponAnim(attack)
                val launch = ammo.type.paramOrNull(params.proj_launch)
                spotanim(launch, height = 96, slot = constants.spotanim_slot_combat)
                val damage = bowSpecDamage(target, ammo, landed = true)
                fire(target, attack, ammo, damage)
                if (soulshot && damage > 0) drainMagic(target, damage)
                if (slower) {
                    // The combat script set this attack's delay; the magic longbow's is a tick longer.
                    val delay = player.actionDelay - player.currentMapClock
                    manager.setNextAttackDelay(this@special, delay + 1)
                }
                true
            }

        /** Soulshot: Magic down by the damage, only while it isn't already lowered. */
        private fun drainMagic(target: PathingEntity, damage: Int) {
            when (target) {
                is Npc ->
                    if (target.magicLvl >= target.baseMagicLvl) {
                        target.magicLvl = (target.magicLvl - damage).coerceAtLeast(0)
                    }
                is Player ->
                    if (target.stat(stats.magic) >= target.statBase(stats.magic)) {
                        target.statSub(stats.magic, damage, 0)
                    }
            }
        }
    }

    private class ConcentratedShot(shooter: Shooter) : Standard(shooter) {
        override fun ProtectedAccess.special(target: PathingEntity, attack: CombatAttack.Ranged): Boolean =
            with(shooter) {
                val ammo = ammo(attack, thrown = false) ?: return false
                weaponAnim(attack)
                val launch = ammo.type.paramOrNull(params.proj_launch)
                spotanim(launch, height = 96, slot = constants.spotanim_slot_combat)
                val damage =
                    manager.rollRangedDamage(
                        this@special,
                        target,
                        attack,
                        accuracyMultiplier = 1.25,
                        maxHitMultiplier = 1.25,
                    )
                fire(target, attack, ammo, damage)
                true
            }
    }

    private class Duality(shooter: Shooter) : Standard(shooter) {
        override fun ProtectedAccess.special(target: PathingEntity, attack: CombatAttack.Ranged): Boolean =
            with(shooter) {
                val ammo = ammo(attack, thrown = true) ?: return false
                val poisoned = !player.righthand.isType(RangedSpecialObjs.dragon_knife)
                anim(if (poisoned) RangedSpecialSeqs.duality_poison else RangedSpecialSeqs.duality)
                spotanim(RangedSpecialSpots.duality_launch, height = 96, slot = constants.spotanim_slot_combat)
                val travel = if (poisoned) RangedSpecialSpots.duality_travel_p else RangedSpecialSpots.duality_travel
                val projs = listOf(projanims.doublearrow_one, projanims.doublearrow_two)
                for (projanim in projs.take(ammo.count.coerceIn(1, 2))) {
                    val damage = manager.rollRangedDamage(this@special, target, attack)
                    fire(target, attack, ammo, damage, travel = travel, projanim = projanim)
                }
                true
            }
    }

    private class MomentumThrow(shooter: Shooter) : Standard(shooter) {
        override fun ProtectedAccess.special(target: PathingEntity, attack: CombatAttack.Ranged): Boolean =
            with(shooter) {
                val ammo = ammo(attack, thrown = true) ?: return false
                anim(RangedSpecialSeqs.momentum_throw)
                spotanim(RangedSpecialSpots.momentum_launch, height = 96, slot = constants.spotanim_slot_combat)
                val damage = manager.rollRangedDamage(this@special, target, attack, accuracyMultiplier = 1.25)
                fire(target, attack, ammo, damage, travel = RangedSpecialSpots.momentum_travel)
                true
            }
    }

    companion object {
        /** Snapshot's accuracy: 10/7 (the Wiki's "about 43%"). */
        const val SNAPSHOT_ACCURACY: Double = 10.0 / 7.0

        /** The Wiki's bow-spec max hit: floor(0.5 + (visible Ranged + 10) x (ammo ranged strength + 64) / 640). */
        fun bowSpecMaxHit(visibleRanged: Int, ammoRangedStrength: Int): Int =
            ((visibleRanged + 10) * (ammoRangedStrength + 64) + 320) / 640

        /** [bowSpecMaxHit] for [source]'s bow spec on [target], less any max-hit cut a rule gives it. */
        fun bowSpecMax(source: Player, target: PathingEntity, visibleRanged: Int, ammoRangedStrength: Int): Int =
            PlayerAccuracyOverrides.cutMaxHit(source, target, "ranged", bowSpecMaxHit(visibleRanged, ammoRangedStrength))
    }
}

internal object RangedSpecialObjs : ObjReferences() {
    val magic_shortbow = find("magic_shortbow")
    val magic_shortbow_i = find("magic_shortbow_i")
    val magic_longbow = find("magic_longbow")
    val magic_comp_bow = find("trail_composite_bow_magic")
    val seercull = find("daganoth_cave_magic_shortbow")
    val light_ballista = find("light_ballista")
    val heavy_ballista = find("heavy_ballista")
    val heavy_ballista_or = find("heavy_ballista_ornament")
    val dragon_knife = find("dragon_knife")
    val dragon_knife_p = find("dragon_knife_p")
    val dragon_knife_p1 = find("dragon_knife_p+")
    val dragon_knife_p2 = find("dragon_knife_p++")
    val dragon_thrownaxe = find("dragon_thrownaxe")

    val magic_shortbows: List<ObjType> = listOf(magic_shortbow, magic_shortbow_i)
    val ballistas: List<ObjType> = listOf(light_ballista, heavy_ballista, heavy_ballista_or)
    val dragon_knives: List<ObjType> = listOf(dragon_knife, dragon_knife_p, dragon_knife_p1, dragon_knife_p2)
}

internal object RangedSpecialSeqs : SeqReferences() {
    val snapshot = find("snapshot")
    val duality = find("human_dragon_tknives_spec")
    val duality_poison = find("human_dragon_tknives_spec_poison")
    val momentum_throw = find("human_dragon_taxe_spec")
}

internal object RangedSpecialSpots : SpotanimReferences() {
    val snapshot = find("sp_attack_snapshot_spotanim")
    val duality_launch = find("dragon_tknife_launch")
    val duality_travel = find("dragon_tknife_travel_spec")
    val duality_travel_p = find("dragon_tknife_travel_spec_p")
    val momentum_launch = find("dragon_taxe_launch_spec")
    val momentum_travel = find("dragon_taxe_travel_spec")
}
