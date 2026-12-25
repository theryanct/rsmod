package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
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
 * so a rune crossbow loaded with them did nothing. Each value comes from the cache's named spotanims; what the cache
 * names none for is a gap, listed here by name.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RangedAmmoProjectileTest {
    class Deps @Inject constructor()

    /** A rune crossbow shoots broad bolts and amethyst broad bolts at an npc: a roll that hurts, a bolt used up. */
    @Test
    fun GameTestState.`a rune crossbow fires both broad bolts, and amethyst darts are thrown`() {
        val state = this
        for (shot in SHOTS) {
            runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
                val npc = setUp(state, shot)
                val before = ammoCount(shot)
                val hp = npc.hitpoints
                val heard = ArrayList<String>()
                player.opNpc2(npc)
                var ticks = 0
                while (ticks++ < FIGHT_TICKS && npc.hitpoints == hp) {
                    advance(ticks = 1)
                    heard += client.mapOf(MessageGame::message)
                    check(heard.none { it.startsWith("You are unable to") || it.startsWith("The bow fails") }) { "${shot.label}: $heard" }
                }
                check(npc.hitpoints < hp) { "${shot.label}: no damage in $FIGHT_TICKS ticks; heard $heard" }
                check(ammoCount(shot) < before) { "${shot.label}: nothing used up (${ammoCount(shot)} of $before)" }
            }
        }
    }

    /**
     * Every ammunition a crossbow, bow or ballista in the game accepts, and every thrown weapon, has a travel spotanim,
     * but for [GAPS]: no spotanim of its own named in the cache, or a weapon handled apart from the generic path.
     */
    @Test
    fun GameTestState.`every accepted ammunition and thrown weapon has a travel spotanim, but the named gaps`() {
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
        val missing = (accepted + thrown).filter { it.paramOrNull(params.proj_travel) == null }.map(::name).toSortedSet()
        val newGaps = missing - GAPS
        val stale = GAPS - missing
        check(newGaps.isEmpty()) { "accepted, no travel spotanim, not a named gap: $newGaps" }
        check(stale.isEmpty()) { "named gaps that have one now (take them out): $stale" }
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
        advance(ticks = 2)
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
                Shot("amethyst darts", "amethyst_dart", null),
            )

        /**
         * No travel spotanim of their own named in the cache: unlit fire arrows (lit ones fire), the seeking, fake and
         * Castle Wars arrows, the grapples, the Spine, the Sage's axe, Morrigan's throwing axe (bh). Handled apart from
         * the generic path (WeaponRegistry): the blowpipes, Tonalztics of Ralos.
         */
        val GAPS: Set<String> =
            sortedSetOf(
                "unlitarrow", "iron_unlitarrow", "steel_unlitarrow", "mithril_unlitarrow", "adamant_unlitarrow",
                "rune_unlitarrow", "amethyst_unlitarrow", "dragon_unlitarrow",
                "fake_bronze_arrow", "fake_iron_arrow", "fake_steel_arrow", "fake_mithril_arrow", "fake_adamant_arrow",
                "fake_rune_arrow", "fake_amethyst_arrow", "fake_dragon_arrow",
                "seeking_bronze_arrow", "seeking_iron_arrow", "seeking_steel_arrow", "seeking_mithril_arrow",
                "seeking_adamant_arrow", "seeking_rune_arrow", "seeking_amethyst_arrow", "seeking_dragon_arrow",
                "seeking_slayer_broad_arrows", "castlewars_arrow",
                "hallowed_grapple", "xbows_grapple_tip_bolt_mithril_rope",
                "sotfa_forest_talon", "league_executioner_weapon", "morrigans_thrownaxe_bh",
                "camphor_blowpipe", "camphor_blowpipe_empty", "drygore_blowpipe", "drygore_blowpipe_loaded",
                "ironwood_blowpipe", "ironwood_blowpipe_empty", "rosewood_blowpipe", "rosewood_blowpipe_empty",
                "toxic_blowpipe", "toxic_blowpipe_loaded", "toxic_blowpipe_loaded_ornament", "toxic_blowpipe_ornament",
                "tonalztics_of_ralos_charged", "tonalztics_of_ralos_uncharged",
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
