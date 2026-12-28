package org.rsmod.content.other.special.attacks.ranged

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.ranged.RangedAmmunition
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.bonus.Blowpipes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.righthand
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpWorn1
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onOpWorn5
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.combat.RangedSpecialAttack
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.utils.format.formatAmount
import org.rsmod.api.weapons.RangedWeapon
import org.rsmod.api.weapons.WeaponAttackManager
import org.rsmod.api.weapons.WeaponMap
import org.rsmod.api.weapons.WeaponRepository
import org.rsmod.content.skills.magic.utility.AlchemyHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.proj.ProjAnimType
import org.rsmod.game.type.spot.SpotanimType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The toxic blowpipe and the blazing blowpipe, its ornament kit's form (OSRS Wiki "Toxic blowpipe", "Blazing
 * blowpipe"; the cache's ops: loaded Wield, Check, Unload, Uncharge; empty Dismantle). What one holds is [Blowpipes].
 * - Loading: Zulrah's scales used on it (the empty one becomes the loaded one), unpoisoned darts used on the loaded one
 *   ("cannot be wielded if it is uncharged"), up to 16,383 of each. A different kind of dart takes the place of the
 *   loaded one, which goes back to the inventory ("swap a different type of dart into the toxic blowpipe without
 *   having to unload the darts inside first").
 * - Check (held and worn): the darts and the scales, the exact number and the percentage. Unload: the darts back.
 *   Uncharge: after its warning ("If you uncharge the blowpipe, all scales and darts will fall out."), the scales and
 *   darts back and the empty blowpipe, only with room for them. Dismantle: 20,000 scales for the empty toxic one; the
 *   empty blazing one gives back the toxic one and the kit ("can be reverted anytime, returning the blowpipe and
 *   kit"). The kit goes on an empty toxic blowpipe only ("must be emptied of scales and darts").
 * - A shot ([BlowpipeShooter]): one dart, fired as the dart's own projectile (its `proj_travel`), and its ranged
 *   strength added to the blowpipe's ([org.rsmod.api.player.bonus.WornBonuses]). An Ava's device keeps the dart as for
 *   any ammo, and a dart not kept may fall under the target, as any thrown ammo. "A 1/3 chance to not use scales
 *   when firing". Emptied of both while worn, it becomes the empty one ("except when fully depleted while equipped").
 * - Toxic Siphon (50%, the cache's energy): +100% accuracy, +50% damage, and half the damage rolled healed, rounded
 *   down, even what the target hadn't hitpoints left for, and never above the player's base Hitpoints.
 * - Against a player, a tick slower ([ToxicBlowpipe.PVP_EXTRA_TICKS]), its shot and its special: "in player versus
 *   monster encounters, its attack speed is 3 ... During player versus player combat, its attack speed is 4, or equal to
 *   a shortbow", and the 2015 change: "speed on rapid was reduced to be equal to that of a shortbow only in PvP". The
 *   Wiki's Shortbow is speed 4, 3 on rapid ({{CombatStyles|Bow|speed=4}}): 4 on accurate and longrange, 3 on rapid,
 *   each one more than against a monster.
 * - Made in Fletching: a chisel on a tanzanite fang (fletching.tsv).
 *
 * Not built (the Wiki's, named): venom on the target (the npc venom item); the dragon darts'
 * own projectile from it (no spotanim for it in the cache's names); ammo picked up going back in, and the setting for
 * it; Zulrah's scales picked up going in ("automatically be added ... when picked up"); the scales and darts falling
 * out beside it at an unprotected death (no charged item here splits its charges at death); the bank's Configure-Charges; the 1% scales and 100 darts warnings
 * (their text); 0 damage in Barbarian Assault. The loaded one never trades: the cache marks it untradeable and off
 * the Grand Exchange, which the shops and the Exchange already refuse. Authored (no source quoted): every message below;
 * alchemy refused on a loaded one (the Wiki is silent; it would take the load with it); the heal when the
 * special is fired, not when it lands; the blazing blowpipe's special plays its normal attack animation (the cache
 * names no special animation for it).
 */
public object ToxicBlowpipe {
    /** "Players can dismantle an uncharged blowpipe to receive 20,000 Zulrah's scales". */
    public const val DISMANTLE_SCALES: Int = 20_000

    public fun emptyOf(loaded: ObjType): ObjType =
        if (loaded.id == BlowpipeObjs.blazing_loaded.id) BlowpipeObjs.blazing_empty else BlowpipeObjs.toxic_empty

    public fun loadedOf(empty: ObjType): ObjType =
        if (empty.id == BlowpipeObjs.blazing_empty.id) BlowpipeObjs.blazing_loaded else BlowpipeObjs.toxic_loaded

    /** The blowpipe [obj] (empty or loaded) with [scales] scales and [count] of [dart]; empty when it holds nothing. */
    public fun holding(obj: InvObj, scales: Int, dart: ObjType?, count: Int): InvObj {
        val loaded = if (Blowpipes.LOADED.any { it.id == obj.id }) BlowpipeObjs.byId(obj.id) else loadedOf(BlowpipeObjs.byId(obj.id))
        if (scales == 0 && count == 0) return InvObj(emptyOf(loaded), 1)
        return InvObj(loaded, 1, Blowpipes.vars(obj.vars, scales, dart, count))
    }

    /** Check's text. */
    public fun checkText(obj: InvObj?, objTypes: ObjTypeList): String {
        val dart = Blowpipes.dartType(obj)
        val darts = if (dart == null) "None" else "${objTypes[dart].name} x ${Blowpipes.darts(obj).formatAmount}"
        val scales = Blowpipes.scales(obj)
        val percent = String.format(java.util.Locale.ROOT, "%.1f", scales * 100.0 / Blowpipes.MAX)
        return "Darts: $darts. Scales: ${scales.formatAmount} ($percent%)."
    }

    public const val NO_SCALES: String = "Your blowpipe needs to be charged with Zulrah's scales."

    /** Ticks added to its attack delay against a player: 4 for 3, 3 for 2 on rapid (see the class doc). */
    public const val PVP_EXTRA_TICKS: Int = 1
    public const val NO_DARTS: String = "Your blowpipe has no darts in it."
}

/** One shot from the worn blowpipe: what it needs, the dart and the scale it spends. */
internal class BlowpipeShooter(
    private val objTypes: ObjTypeList,
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
    private val worldQueues: WorldQueueList,
    private val objRepo: ObjRepository,
) {
    /** The dart to fire, or null (with its message) when the worn blowpipe has no scales or no darts. */
    fun ProtectedAccess.dart(): ObjType? {
        val blowpipe = player.righthand
        if (Blowpipes.scales(blowpipe) <= 0) {
            mes(ToxicBlowpipe.NO_SCALES)
            return null
        }
        val dart = Blowpipes.dartType(blowpipe)
        if (dart == null) {
            mes(ToxicBlowpipe.NO_DARTS)
            return null
        }
        return dart
    }

    fun travel(dart: ObjType): SpotanimType? = objTypes[dart].paramOrNull(params.proj_travel)

    fun projanim(attack: CombatAttack.Ranged): ProjAnimType = objTypes[attack.weapon].paramOrNull(params.proj_type) ?: projanims.thrown

    /**
     * After a shot or special at [target]: against a player, one tick on the delay PvPCombat set from the weapon's own
     * speed ([ToxicBlowpipe.PVP_EXTRA_TICKS]).
     */
    fun ProtectedAccess.slowerAgainstPlayers(target: PathingEntity) {
        if (target is Player) player.actionDelay += ToxicBlowpipe.PVP_EXTRA_TICKS
    }

    /** Spends the shot: a dart unless an Ava's device keeps it (and a dart not kept may fall under [target]), a scale 2 times in 3. */
    fun ProtectedAccess.spend(target: PathingEntity, dart: ObjType, dropDelay: Int) {
        val blowpipe = player.righthand ?: return
        var darts = Blowpipes.darts(blowpipe)
        var scales = Blowpipes.scales(blowpipe)
        if (!RangedAmmunition.conserveAmmo(player, objTypes, random)) {
            darts--
            if (random.randomBoolean(RangedAmmunition.DEFAULT_AMMO_DROP_RATE)) {
                RangedAmmunition.attemptAmmoDrop(
                    player = player,
                    delay = dropDelay,
                    ammoType = dart,
                    ammoCount = 1,
                    dropCoord = target.coords,
                    dropDuration = RangedAmmunition.DEFAULT_AMMO_DROP_DURATION,
                    collision = collision,
                    worldQueues = worldQueues,
                    objRepo = objRepo,
                )
            }
        }
        if (random.of(SCALE_SAVE) != 0) scales--
        val after = ToxicBlowpipe.holding(blowpipe, scales, dart, darts)
        if (after.id != blowpipe.id) {
            // Emptied: the empty blowpipe in hand, and the player's look rebuilt for it.
            player.righthand = after
        } else {
            player.worn[Wearpos.RightHand.slot] = after
        }
    }

    private companion object {
        /** "The blowpipe has a 1/3 chance to not use scales when firing". */
        const val SCALE_SAVE = 3
    }
}

/** The loaded blowpipes' normal shot. */
public class ToxicBlowpipeWeapons
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
    private val worldQueues: WorldQueueList,
    private val objRepo: ObjRepository,
) : WeaponMap {
    override fun WeaponRepository.register(manager: WeaponAttackManager) {
        val shot = Shot(manager, BlowpipeShooter(objTypes, random, collision, worldQueues, objRepo))
        for (obj in Blowpipes.LOADED) register(obj, shot)
    }

    private class Shot(private val manager: WeaponAttackManager, private val shooter: BlowpipeShooter) : RangedWeapon {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Ranged): Boolean = shoot(target, attack)

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Ranged): Boolean = shoot(target, attack)

        private fun ProtectedAccess.shoot(target: PathingEntity, attack: CombatAttack.Ranged): Boolean =
            with(shooter) {
                val dart = dart()
                val travel = dart?.let(::travel)
                if (dart == null || travel == null) {
                    if (dart != null) mes("You are unable to fire your ammunition.")
                    manager.stopCombat(this@shoot)
                    return true
                }
                manager.playWeaponFx(this@shoot, attack)
                val proj = manager.spawnProjectile(this@shoot, target, travel, projanim(attack))
                val damage = manager.rollRangedDamage(this@shoot, target, attack)
                spend(target, dart, proj.serverCycles)
                val hit = manager.queueRangedHit(this@shoot, target, null, damage, proj.clientCycles, proj.serverCycles)
                manager.giveCombatXp(this@shoot, target, attack, hit.damage)
                slowerAgainstPlayers(target)
                manager.continueCombat(this@shoot, target)
                true
            }
    }
}

/** Toxic Siphon. */
public class ToxicBlowpipeSpecialAttack
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
    private val worldQueues: WorldQueueList,
    private val objRepo: ObjRepository,
) : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        val shooter = BlowpipeShooter(objTypes, random, collision, worldQueues, objRepo)
        registerRanged(BlowpipeObjs.toxic_loaded, Siphon(manager, shooter, objTypes, BlowpipeSpots.siphon, BlowpipeSeqs.siphon))
        registerRanged(BlowpipeObjs.blazing_loaded, Siphon(manager, shooter, objTypes, BlowpipeSpots.siphon_blazing, null))
    }

    private class Siphon(
        private val manager: SpecialAttackManager,
        private val shooter: BlowpipeShooter,
        private val objTypes: ObjTypeList,
        private val travel: SpotanimType,
        /** Null: the blowpipe's own attack animation. */
        private val seq: org.rsmod.game.type.seq.SeqType?,
    ) : RangedSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Ranged): Boolean = siphon(target, attack)

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Ranged): Boolean = siphon(target, attack)

        private fun ProtectedAccess.siphon(target: PathingEntity, attack: CombatAttack.Ranged): Boolean =
            with(shooter) {
                val dart = dart()
                if (dart == null) {
                    manager.stopCombat(this@siphon)
                    return false
                }
                if (seq != null) {
                    anim(seq)
                } else {
                    objTypes[attack.weapon].paramOrNull(params.attack_anim_stance1)?.let(::anim)
                }
                spotanim(null, height = 96, slot = constants.spotanim_slot_combat)
                val proj = manager.spawnProjectile(this@siphon, target, travel, projanim(attack))
                val damage =
                    manager.rollRangedDamage(
                        this@siphon,
                        target,
                        attack,
                        accuracyMultiplier = ACCURACY,
                        maxHitMultiplier = DAMAGE,
                    )
                spend(target, dart, proj.serverCycles)
                val hit = manager.queueRangedHit(this@siphon, target, null, damage, proj.clientCycles, proj.serverCycles)
                manager.giveCombatXp(this@siphon, target, attack, hit.damage)
                slowerAgainstPlayers(target)
                // "healing the user by half of the damage dealt (rounded down)", from what was rolled; never above base.
                val heal = damage / 2
                if (heal > 0 && player.hitpoints < player.baseHitpointsLvl) statHeal(stats.hitpoints, constant = heal, percent = 0)
                manager.continueCombat(this@siphon, target)
                true
            }
    }

    public companion object {
        /** "increases accuracy by 100% and damage by 50%". */
        public const val ACCURACY: Double = 2.0
        public const val DAMAGE: Double = 1.5
    }
}

/** Loading, Check, Unload, Uncharge, Dismantle and the ornament kit. */
public class ToxicBlowpipeScript
@Inject
constructor(private val objTypes: ObjTypeList, private val objRepo: ObjRepository) : PluginScript() {
    override fun ScriptContext.startup() {
        val empties = listOf(BlowpipeObjs.toxic_empty, BlowpipeObjs.blazing_empty)
        for (blowpipe in empties + Blowpipes.LOADED) {
            onOpHeldU(BlowpipeObjs.scales, blowpipe) { addScales(it.secondSlot) }
        }
        for (dart in Blowpipes.DARTS) {
            for (blowpipe in Blowpipes.LOADED) onOpHeldU(dart, blowpipe) { addDarts(dart, it.secondSlot) }
            for (blowpipe in empties) onOpHeldU(dart, blowpipe) { mes(DARTS_NEED_SCALES) }
        }
        for (blowpipe in Blowpipes.LOADED) {
            // The cache's ops: 3 Check, 4 Unload, 5 Uncharge.
            onOpHeld3(blowpipe) { mes(ToxicBlowpipe.checkText(it.obj, objTypes)) }
            onOpHeld4(blowpipe) { unload(it.slot) }
            onOpHeld5(blowpipe) { uncharge(it.slot) }
            bindWornCheck(blowpipe)
        }
        // The cache's op 4, Dismantle, on both empty ones.
        onOpHeld4(BlowpipeObjs.toxic_empty) { dismantle(it.slot) }
        onOpHeld4(BlowpipeObjs.blazing_empty) { revert(it.slot) }
        onOpHeldU(BlowpipeObjs.kit, BlowpipeObjs.toxic_empty) { applyKit() }
        for (loaded in Blowpipes.LOADED) onOpHeldU(BlowpipeObjs.kit, loaded) { mes(KIT_NEEDS_EMPTY) }
        // Alchemy would take the scales and darts with it: a loaded one is refused (an estimate, the Wiki is silent).
        AlchemyHooks.override { _, obj, _ -> if (Blowpipes.LOADED.any { it.id == obj.id }) AlchemyHooks.Answer.Refuse(NO_ALCHEMY) else null }
    }

    /** The worn Check (the cache's wear op labelled Check). */
    private fun ScriptContext.bindWornCheck(blowpipe: ObjType) {
        val type = objTypes[blowpipe]
        val ops = listOf(params.wear_op1, params.wear_op2, params.wear_op3, params.wear_op4, params.wear_op5)
        val action: suspend ProtectedAccess.() -> Unit = { mes(ToxicBlowpipe.checkText(player.righthand, objTypes)) }
        when (ops.indexOfFirst { type.paramOrNull(it).equals("Check", ignoreCase = true) } + 1) {
            1 -> onOpWorn1(blowpipe) { action() }
            2 -> onOpWorn2(blowpipe) { action() }
            3 -> onOpWorn3(blowpipe) { action() }
            4 -> onOpWorn4(blowpipe) { action() }
            5 -> onOpWorn5(blowpipe) { action() }
        }
    }

    private fun ProtectedAccess.addScales(slot: Int) {
        val blowpipe = inv[slot] ?: return
        val held = Blowpipes.scales(blowpipe)
        val adding = minOf(Blowpipes.MAX - held, invTotal(inv, BlowpipeObjs.scales))
        if (adding <= 0) {
            mes("Your blowpipe can't hold any more scales.")
            return
        }
        if (invDel(inv, BlowpipeObjs.scales, adding).failure) return
        inv[slot] = ToxicBlowpipe.holding(blowpipe, held + adding, Blowpipes.dartType(blowpipe), Blowpipes.darts(blowpipe))
        mes("You charge your blowpipe with ${adding.formatAmount} Zulrah's scales. It now holds ${(held + adding).formatAmount}.")
    }

    private fun ProtectedAccess.addDarts(dart: ObjType, slot: Int) {
        val blowpipe = inv[slot] ?: return
        val heldType = Blowpipes.dartType(blowpipe)
        var held = Blowpipes.darts(blowpipe)
        if (heldType != null && heldType.id != dart.id) {
            // Another kind is swapped out first, back to the inventory.
            if (invAdd(inv, heldType, held).failure) {
                mes("You need more inventory space to swap the darts in your blowpipe.")
                return
            }
            held = 0
            inv[slot] = ToxicBlowpipe.holding(blowpipe, Blowpipes.scales(blowpipe), null, 0)
        }
        val current = inv[slot] ?: return
        val adding = minOf(Blowpipes.MAX - held, invTotal(inv, dart))
        if (adding <= 0) {
            mes("Your blowpipe can't hold any more darts.")
            return
        }
        if (invDel(inv, dart, adding).failure) return
        inv[slot] = ToxicBlowpipe.holding(current, Blowpipes.scales(current), dart, held + adding)
        mes("You load your blowpipe with ${adding.formatAmount} ${objTypes[dart].name.lowercase()}s.")
    }

    private fun ProtectedAccess.unload(slot: Int) {
        val blowpipe = inv[slot] ?: return
        val dart = Blowpipes.dartType(blowpipe)
        if (dart == null) {
            mes(ToxicBlowpipe.NO_DARTS)
            return
        }
        if (invAdd(inv, dart, Blowpipes.darts(blowpipe)).failure) {
            mes("You need more inventory space to unload your blowpipe.")
            return
        }
        inv[slot] = ToxicBlowpipe.holding(blowpipe, Blowpipes.scales(blowpipe), null, 0)
        mes("You unload your blowpipe.")
    }

    private suspend fun ProtectedAccess.uncharge(slot: Int) {
        val blowpipe = inv[slot] ?: return
        val scales = Blowpipes.scales(blowpipe)
        val dart = Blowpipes.dartType(blowpipe)
        val darts = Blowpipes.darts(blowpipe)
        val stacks = (if (scales > 0 && BlowpipeObjs.scales !in inv) 1 else 0) + (if (dart != null && dart !in inv) 1 else 0)
        if (inv.freeSpace() < stacks) {
            mes("You need more inventory space to uncharge your blowpipe.")
            return
        }
        val sure = choice2("Proceed.", true, "Cancel.", false, title = UNCHARGE_WARNING)
        // The dialog suspends: the blowpipe must still be there as it was.
        if (!sure || inv[slot] != blowpipe) return
        if (scales > 0 && invAdd(inv, BlowpipeObjs.scales, scales).failure) return
        if (dart != null && invAdd(inv, dart, darts).failure) {
            invDel(inv, BlowpipeObjs.scales, scales)
            return
        }
        inv[slot] = ToxicBlowpipe.holding(blowpipe, 0, null, 0)
        mes("You uncharge your blowpipe.")
    }

    private suspend fun ProtectedAccess.dismantle(slot: Int) {
        val blowpipe = inv[slot] ?: return
        val sure = choice2("Proceed.", true, "Cancel.", false, title = "Dismantle the blowpipe into 20,000 Zulrah's scales?")
        if (!sure || inv[slot] != blowpipe) return
        inv[slot] = null
        if (invAdd(inv, BlowpipeObjs.scales, ToxicBlowpipe.DISMANTLE_SCALES).failure) {
            inv[slot] = blowpipe
            mes("You need more inventory space to dismantle your blowpipe.")
            return
        }
        mes("You dismantle the blowpipe into ${ToxicBlowpipe.DISMANTLE_SCALES.formatAmount} Zulrah's scales.")
    }

    private fun ProtectedAccess.revert(slot: Int) {
        if (inv.freeSpace() < 1) {
            mes("You need a free inventory space to remove the ornament kit.")
            return
        }
        inv[slot] = InvObj(BlowpipeObjs.toxic_empty, 1)
        if (invAdd(inv, BlowpipeObjs.kit).failure) {
            inv[slot] = InvObj(BlowpipeObjs.blazing_empty, 1)
            return
        }
        mes("You remove the ornament kit from the blowpipe.")
    }

    private fun ProtectedAccess.applyKit() {
        if (invDel(inv, BlowpipeObjs.toxic_empty).failure) return
        if (invDel(inv, BlowpipeObjs.kit).failure) {
            invAdd(inv, BlowpipeObjs.toxic_empty)
            return
        }
        invAdd(inv, BlowpipeObjs.blazing_empty)
        mes("You apply the ornament kit to the blowpipe.")
    }

    private operator fun org.rsmod.game.inv.Inventory.contains(type: ObjType): Boolean = objs.any { it?.id == type.id }

    public companion object {
        public const val UNCHARGE_WARNING: String = "If you uncharge the blowpipe, all scales and darts will fall out."
        public const val DARTS_NEED_SCALES: String = "Your blowpipe needs to be charged with Zulrah's scales before you can load it with darts."
        public const val KIT_NEEDS_EMPTY: String = "The blowpipe must be emptied of scales and darts first."
        public const val NO_ALCHEMY: String = "You need to uncharge the blowpipe before you can do that."
    }
}

internal object BlowpipeObjs : ObjReferences() {
    val toxic_empty = find("toxic_blowpipe")
    val toxic_loaded = find("toxic_blowpipe_loaded")
    val blazing_empty = find("toxic_blowpipe_ornament")
    val blazing_loaded = find("toxic_blowpipe_loaded_ornament")
    val kit = find("toxic_blowpipe_ornament_kit")
    val scales = find("snakeboss_scale")

    fun byId(id: Int): ObjType = listOf(toxic_empty, toxic_loaded, blazing_empty, blazing_loaded).first { it.id == id }
}

internal object BlowpipeSeqs : SeqReferences() {
    /** The cache's name; the Wiki: "The special attack of the toxic blowpipe now has a custom animation". */
    val siphon = find("toxic_blowpipe_special_updated")
}

internal object BlowpipeSpots : SpotanimReferences() {
    /** The cache's names: the snake head the Wiki's 2015 change describes, and its Trailblazer (League 4) form. */
    val siphon = find("toxic_blowpipe_specialattack")
    val siphon_blazing = find("toxic_blowpipe_specialattack_league04")
}
