package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.game.outgoing.zone.payload.MapProjAnimV2
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.ranged.RangedAmmunition
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.categories
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.registry.zone.ZoneUpdateMap
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.special.attacks.ranged.StandardRangedSpecialAttacks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Ammunition that a weapon accepts can be fired: PvNCombat stops with "You are unable to fire your ammunition." when
 * the ammo (or the thrown weapon) has no `proj_travel` spotanim (objs.toml's `projectile_travel`). Broad bolts had none,
 * so a rune crossbow loaded with them did nothing; "The bow fails to fire." without an attack anim. Each value comes
 * from the cache's named spotanims and seqs, but the brutal arrows': the cache names none of their own, so they take the
 * ogre arrow's (242/243), unproven. What can't be fired yet is a gap, listed here by name with what it lacks.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RangedAmmoProjectileTest {
    class Deps @Inject constructor(val world: WorldRepository)

    /**
     * A rune crossbow shoots broad bolts and amethyst broad bolts, a comp ogre bow brutal arrows, and amethyst darts are
     * thrown, at an npc: each sends its own travel projectile, a roll hurts it, and the ammunition is used up.
     */
    @Test
    fun GameTestState.`each shot of the list is fired with its own projectile`() {
        val state = this
        for (shot in SHOTS) {
            runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
                val npc = setUp(state, shot)
                val zones = zoneUpdates(deps.world)
                val fired = state.cacheTypes.objs.values.first { it.internalName == (shot.ammo ?: shot.weapon) }
                val travel = checkNotNull(fired.paramOrNull(params.proj_travel)) { "${shot.label}: no travel spotanim" }.id
                zones.clear()
                val before = ammoCount(shot)
                val hp = npc.hitpoints
                val heard = ArrayList<String>()
                val sent = ArrayList<Int>()
                player.opNpc2(npc)
                var ticks = 0
                while (ticks++ < FIGHT_TICKS && (npc.hitpoints == hp || travel !in sent)) {
                    advance(ticks = 1)
                    heard += client.mapOf(MessageGame::message)
                    for (zone in zones.updatedZones.values) for (update in zone) if (update is MapProjAnimV2) sent += update.id
                    zones.clear()
                    check(heard.none { it.startsWith("You are unable to") || it.startsWith("The bow fails") }) { "${shot.label}: $heard" }
                }
                check(travel in sent) { "${shot.label}: no projectile $travel in $FIGHT_TICKS ticks; sent $sent; heard $heard" }
                check(npc.hitpoints < hp) { "${shot.label}: no damage in $FIGHT_TICKS ticks; heard $heard" }
                check(ammoCount(shot) < before) { "${shot.label}: nothing used up (${ammoCount(shot)} of $before)" }
                println("AMMO-SHOT ${shot.label}: projectiles $sent, npc ${npc.hitpoints} of $hp, ammo ${ammoCount(shot)} of $before")
            }
        }
    }

    /** The list projectiles are sent to: the test world's own, not shared, so read from the world (as BossFightLog). */
    private fun zoneUpdates(world: WorldRepository): ZoneUpdateMap {
        val field = WorldRepository::class.java.getDeclaredField("zoneUpdates")
        field.isAccessible = true
        return field.get(world) as ZoneUpdateMap
    }

    /**
     * Every ammunition a crossbow, bow or ballista in the game accepts has a travel spotanim, and every thrown weapon a
     * travel spotanim, a projectile type and an attack anim (PvNCombat refuses a shot without any of them), but for
     * [GAPS], each with exactly what it lacks.
     */
    @Test
    fun GameTestState.`every accepted ammunition and thrown weapon can be fired, but the named gaps`() {
        val objs = cacheTypes.objs.values.filter { !it.isCert && !it.isPlaceholder }
        val crossbows = objs.filter { it.isCategoryType(categories.crossbow) }
        val bows = objs.filter { it.isCategoryType(categories.bow) }
        val ballistas = objs.filter { it.isCategoryType(categories.ballista) }
        check(crossbows.isNotEmpty() && bows.isNotEmpty() && ballistas.isNotEmpty()) { "no weapons read" }
        val valid = RangedAmmunition.Validation.Valid
        val quiver = objs.filter { it.wearpos1 == Wearpos.Quiver.slot }
        val accepted =
            quiver.filter { ammo ->
                crossbows.any { RangedAmmunition.validateBolts(it, ammo) == valid } ||
                    bows.any { RangedAmmunition.validateArrows(it, ammo) == valid } ||
                    ballistas.any { RangedAmmunition.validateJavelins(it, ammo) == valid }
            }
        val thrown = objs.filter { it.isCategoryType(categories.throwing_weapon) && it.wearpos1 == Wearpos.RightHand.slot }
        check(accepted.any { it.internalName == "slayer_broad_bolt" }) { "broad bolts aren't among the accepted: the check reads nothing" }
        fun lacks(obj: UnpackedObjType, thrownWeapon: Boolean): Set<String> =
            buildSet {
                if (obj.paramOrNull(params.proj_travel) == null) add(TRAVEL)
                if (thrownWeapon && obj.paramOrNull(params.proj_type) == null) add(PROJ_TYPE)
                if (thrownWeapon && obj.paramOrNull(params.attack_anim_stance1) == null) add(ANIM)
            }
        val missing = sortedMapOf<String, Set<String>>()
        for (obj in accepted) lacks(obj, thrownWeapon = false).takeIf { it.isNotEmpty() }?.let { missing[name(obj)] = it }
        for (obj in thrown) lacks(obj, thrownWeapon = true).takeIf { it.isNotEmpty() }?.let { missing[name(obj)] = it }
        val newGaps = missing.filter { (obj, lack) -> GAPS[obj] != lack }
        val stale = GAPS.filterKeys { it !in missing }
        check(newGaps.isEmpty()) { "can't be fired, not named so (named: ${newGaps.keys.associateWith { GAPS[it] }}): $newGaps" }
        check(stale.isEmpty()) { "named gaps that can be fired now (take them out): $stale" }
    }

    private fun name(obj: UnpackedObjType): String = obj.internalName ?: "obj_${obj.id}"

    private fun GameTestScope.ammoCount(shot: Shot): Int =
        if (shot.ammo == null) player.worn[Wearpos.RightHand.slot]?.count ?: 0 else player.worn[Wearpos.Quiver.slot]?.count ?: 0

    private fun GameTestScope.setUp(state: GameTestState, shot: Shot): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        for (stat in listOf(stats.ranged, stats.hitpoints, stats.defence, stats.slayer)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        fun obj(name: String) = state.cacheTypes.objs.values.first { it.internalName == name }
        if (shot.ammo == null) {
            player.worn[Wearpos.RightHand.slot] = InvObj(obj(shot.weapon), count = COUNT)
        } else {
            player.worn[Wearpos.RightHand.slot] = InvObj(obj(shot.weapon))
            player.worn[Wearpos.Quiver.slot] = InvObj(obj(shot.ammo), count = COUNT)
        }
        // Near clock 0 a fresh player reads as in combat ("I'm already under attack.", PvNCombatScript), as
        // StandardRangedSpecialTest waits out.
        advance(ticks = 10)
        val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(-type.size - 2, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseDefenceLvl = 1
        npc.defenceLvl = 1
        npc.baseHitpointsLvl = 200
        npc.hitpoints = 200
        return npc
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            // As StandardRangedSpecialTest: the combat script reads the special-attack registry.
            install(org.rsmod.api.specials.SpecialAttackModule())
            Multibinder.newSetBinder(binder(), SpecialAttackMap::class.java)
                .addBinding()
                .to(StandardRangedSpecialAttacks::class.java)
        }
    }

    /** A weapon and its quiver ammo (null: the weapon is thrown). */
    data class Shot(val label: String, val weapon: String, val ammo: String?)

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val COUNT = 100
        /** Attacks at defence 1 with 99 Ranged: a hit lands in a few shots. */
        const val FIGHT_TICKS = 40

        val SHOTS =
            listOf(
                Shot("broad bolts", "xbows_crossbow_runite", "slayer_broad_bolt"),
                Shot("amethyst broad bolts", "xbows_crossbow_runite", "slayer_broad_bolt_amethyst"),
                Shot("brutal arrows", "zogre_bow", "zogre_brutal_rune"),
                Shot("amethyst darts", "amethyst_dart", null),
            )

        const val TRAVEL = "travel spotanim"
        const val PROJ_TYPE = "projectile type"
        const val ANIM = "attack anim"

        private fun gaps(lack: Set<String>, vararg names: String) = names.map { it to lack }

        /**
         * Can't be fired today, each with what it lacks:
         * - No travel spotanim of their own named in the cache: unlit fire arrows (lit ones fire), the seeking, fake and
         *   Castle Wars arrows, the grapples.
         * - The Spine: the cache's venator talon spotanims (3988/3990) may be its own, not proven, and nothing names an
         *   attack anim or a projectile type for it either. Blisterwood stake, the hunter's spear, holy water: no attack
         *   anim of their own named in the cache (the stake no projectile type either). The Sage's axe: its spotanims
         *   are named (executioners_taxe), but of the two candidate anims, relics_executioner_attack (10649) and
         *   relics_executioner_attack_slower (10651), nothing proves which it uses.
         * - Open: Tonalztics of Ralos. No WeaponMap handles it (the only ones are Virulence, Tumeken's shadow, the
         *   powered staves, the dark bow and the loaded blowpipes).
         * - The loaded toxic and blazing blowpipes have no travel spotanim of their own: they fire the loaded dart's
         *   (ToxicBlowpipeWeapons), so they stay listed here for the obj's own params.
         */
        val GAPS: Map<String, Set<String>> =
            sortedMapOf(
                *(gaps(
                        setOf(TRAVEL),
                        "unlitarrow", "iron_unlitarrow", "steel_unlitarrow", "mithril_unlitarrow", "adamant_unlitarrow",
                        "rune_unlitarrow", "amethyst_unlitarrow", "dragon_unlitarrow",
                        "fake_bronze_arrow", "fake_iron_arrow", "fake_steel_arrow", "fake_mithril_arrow",
                        "fake_adamant_arrow", "fake_rune_arrow", "fake_amethyst_arrow", "fake_dragon_arrow",
                        "seeking_bronze_arrow", "seeking_iron_arrow", "seeking_steel_arrow", "seeking_mithril_arrow",
                        "seeking_adamant_arrow", "seeking_rune_arrow", "seeking_amethyst_arrow", "seeking_dragon_arrow",
                        "seeking_slayer_broad_arrows", "castlewars_arrow",
                        "hallowed_grapple", "xbows_grapple_tip_bolt_mithril_rope",
                        "tonalztics_of_ralos_charged", "tonalztics_of_ralos_uncharged",
                        "toxic_blowpipe_loaded", "toxic_blowpipe_loaded_ornament",
                    ) +
                    gaps(setOf(TRAVEL, PROJ_TYPE, ANIM), "sotfa_forest_talon") +
                    gaps(setOf(PROJ_TYPE, ANIM), "blisterwood_stake") +
                    gaps(setOf(ANIM), "hg_hunter_spear", "holy_water", "league_executioner_weapon") +
                    gaps(
                        setOf(TRAVEL, PROJ_TYPE, ANIM),
                        "camphor_blowpipe", "camphor_blowpipe_empty", "ironwood_blowpipe", "ironwood_blowpipe_empty",
                        "rosewood_blowpipe", "rosewood_blowpipe_empty",
                    ) +
                    gaps(
                        setOf(TRAVEL, ANIM),
                        "drygore_blowpipe", "drygore_blowpipe_loaded", "toxic_blowpipe", "toxic_blowpipe_ornament",
                    ))
                    .toTypedArray()
            )

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
                script("org.rsmod.api.combat.scripts.NpcRetaliateScript"),
                script("org.rsmod.api.specials.scripts.SpecialAttackScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
            )
    }
}
