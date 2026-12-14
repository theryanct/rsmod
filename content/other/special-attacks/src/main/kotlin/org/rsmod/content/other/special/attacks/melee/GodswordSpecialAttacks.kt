package org.rsmod.content.other.special.attacks.melee

import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.freeze.freeze
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.combat.MeleeSpecialAttack
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.spot.SpotanimType
import org.rsmod.game.type.varbit.VarBitType

/**
 * The four godsword specials (Wiki "Armadyl/Bandos/Saradomin/Zamorak godsword", Special attack).
 * Each takes 50% energy (the cache's sa_energy_requirements), doubles accuracy and always rolls
 * against slash defence; the max hit gets the hidden godsword 1.1x (rounded down), then:
 * - The Judgement (AGS): a further 1.25x.
 * - Warstrike (BGS): a further 1.1x; drains the target's levels by the damage dealt, in order
 *   Defence, Strength, Prayer, Attack, Magic, Ranged (a stat must reach 0 before the next drains).
 * - Healing Blade (SGS): on a successful hit, heals half the damage in Hitpoints (min 10) and a
 *   quarter in Prayer (min 5), rounded up.
 * - Ice Cleave (ZGS): on a successful hit, freezes the target for 32 ticks (npcs by their Wiki
 *   freeze resistance, see api/npc freeze).
 * Golden special (LMS, Justine's shop): once a godsword's `bh_unlocks_*gs_spec` varbit is set its
 * special plays the ornate animation and gold spotanim (Wiki: toggleable at Justine's; there is no
 * toggle here yet, an unlock is always on). Ornamented godswords (`*gsg`) share their special.
 */
class GodswordSpecialAttacks : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        for (sword in Godsword.entries) {
            val special = GodswordSpecial(manager, sword)
            for (obj in sword.objs()) registerMelee(obj, special)
        }
    }

    enum class Godsword(val extraMaxHit: Double) {
        Armadyl(1.25),
        Bandos(1.1),
        Saradomin(1.0),
        Zamorak(1.0);

        fun objs(): List<ObjType> =
            when (this) {
                Armadyl -> listOf(GodswordObjs.ags, GodswordObjs.agsg)
                Bandos -> listOf(GodswordObjs.bgs, GodswordObjs.bgsg)
                Saradomin -> listOf(GodswordObjs.sgs, GodswordObjs.sgsg)
                Zamorak -> listOf(GodswordObjs.zgs, GodswordObjs.zgsg)
            }

        fun golden(): VarBitType =
            when (this) {
                Armadyl -> GodswordVarBits.golden_ags
                Bandos -> GodswordVarBits.golden_bgs
                Saradomin -> GodswordVarBits.golden_sgs
                Zamorak -> GodswordVarBits.golden_zgs
            }

        fun seq(golden: Boolean): SeqType =
            when (this) {
                Armadyl -> if (golden) GodswordSeqs.ags_gold else GodswordSeqs.ags
                Bandos -> if (golden) GodswordSeqs.bgs_gold else GodswordSeqs.bgs
                Saradomin -> if (golden) GodswordSeqs.sgs_gold else GodswordSeqs.sgs
                Zamorak -> if (golden) GodswordSeqs.zgs_gold else GodswordSeqs.zgs
            }

        fun spot(golden: Boolean): SpotanimType =
            when (this) {
                Armadyl -> if (golden) GodswordSpots.ags_gold else GodswordSpots.ags
                Bandos -> if (golden) GodswordSpots.bgs_gold else GodswordSpots.bgs
                Saradomin -> if (golden) GodswordSpots.sgs_gold else GodswordSpots.sgs
                Zamorak -> if (golden) GodswordSpots.zgs_gold else GodswordSpots.zgs
            }
    }

    private class GodswordSpecial(private val manager: SpecialAttackManager, private val sword: Godsword) :
        MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee): Boolean {
            special(target, attack)
            return true
        }

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee): Boolean {
            special(target, attack)
            return true
        }

        private fun ProtectedAccess.special(target: PathingEntity, attack: CombatAttack.Melee) {
            val golden = player.vars[sword.golden()] != 0
            anim(sword.seq(golden))
            spotanim(sword.spot(golden), height = 0, slot = constants.spotanim_slot_combat)
            val hit =
                manager.rollMeleeAccuracy(
                    source = this,
                    target = target,
                    attackType = attack.type,
                    attackStyle = attack.style,
                    blockType = MeleeAttackType.Slash,
                    multiplier = ACCURACY,
                )
            val maxHit =
                godswordMaxHit(
                    manager.calculateMeleeMaxHit(this, target, attack.type, attack.style, multiplier = 1.0),
                    sword.extraMaxHit,
                )
            val damage = if (hit) random.of(0, maxHit) else 0
            // Xp follows the queued (modified) hit; the effects below keep the rolled damage. For the
            // SGS heal that is Wiki "Kurask" (its healing "will still activate as if damage had been
            // dealt"); the BGS drain and ZGS freeze are unchanged (Authored: the Wiki is silent).
            val queued = manager.queueMeleeHit(this, target, damage)
            manager.giveCombatXp(this, target, attack, queued.damage)
            if (hit) {
                when (sword) {
                    Godsword.Armadyl -> Unit
                    Godsword.Bandos -> warstrike(target, damage)
                    Godsword.Saradomin -> healingBlade(damage)
                    Godsword.Zamorak ->
                        when (target) {
                            is Player -> target.freeze(FREEZE_TICKS, source = player)
                            is Npc -> target.freeze(FREEZE_TICKS)
                        }
                }
            }
            manager.continueCombat(this, target)
        }

        private fun ProtectedAccess.healingBlade(damage: Int) {
            val (hp, prayer) = healingBladeRestore(damage)
            statHeal(stats.hitpoints, hp, 0)
            statHeal(stats.prayer, prayer, 0)
        }

        private fun warstrike(target: PathingEntity, damage: Int) {
            var left = damage
            when (target) {
                is Npc -> {
                    for (stat in NPC_DRAIN_ORDER) {
                        if (left <= 0) break
                        val level = target.level(stat)
                        val drain = minOf(level, left)
                        target.setLevel(stat, level - drain)
                        left -= drain
                    }
                }
                is Player -> {
                    for (stat in PLAYER_DRAIN_ORDER) {
                        if (left <= 0) break
                        val type = stat()
                        val drain = minOf(target.stat(type), left)
                        if (drain > 0) target.statSub(type, drain, 0)
                        left -= drain
                    }
                }
            }
        }
    }

    companion object {
        const val ACCURACY = 2.0
        const val GODSWORD_MAX_HIT = 1.1
        const val FREEZE_TICKS = 32
        const val HEAL_MIN = 10
        const val PRAYER_MIN = 5

        /** Wiki: the hidden 1.1x, rounded down, then the sword's own multiplier (rounded down). */
        fun godswordMaxHit(base: Int, extra: Double): Int = ((base * GODSWORD_MAX_HIT).toInt() * extra).toInt()

        /** Healing Blade: half the damage in Hitpoints (min 10), a quarter in Prayer (min 5), rounded up. */
        fun healingBladeRestore(damage: Int): Pair<Int, Int> =
            maxOf(HEAL_MIN, (damage + 1) / 2) to maxOf(PRAYER_MIN, (damage + 3) / 4)

        /** Warstrike's drain order without Prayer (npcs have none). */
        private val NPC_DRAIN_ORDER = listOf("defence", "strength", "attack", "magic", "ranged")
        private val PLAYER_DRAIN_ORDER =
            listOf({ stats.defence }, { stats.strength }, { stats.prayer }, { stats.attack }, { stats.magic }, { stats.ranged })

        private fun Npc.level(stat: String): Int =
            when (stat) {
                "defence" -> defenceLvl
                "strength" -> strengthLvl
                "attack" -> attackLvl
                "magic" -> magicLvl
                else -> rangedLvl
            }

        private fun Npc.setLevel(stat: String, value: Int) {
            when (stat) {
                "defence" -> defenceLvl = value
                "strength" -> strengthLvl = value
                "attack" -> attackLvl = value
                "magic" -> magicLvl = value
                else -> rangedLvl = value
            }
        }
    }
}

internal object GodswordObjs : ObjReferences() {
    val ags = find("ags")
    val bgs = find("bgs")
    val sgs = find("sgs")
    val zgs = find("zgs")
    val agsg = find("agsg")
    val bgsg = find("bgsg")
    val sgsg = find("sgsg")
    val zgsg = find("zgsg")
}

internal object GodswordSeqs : SeqReferences() {
    val ags = find("ags_special_player")
    val ags_gold = find("ags_special_ornate_player")
    val bgs = find("bgs_special_player")
    val bgs_gold = find("bgs_special_ornate_player")
    val sgs = find("sgs_special_player")
    val sgs_gold = find("sgs_special_ornate_player")
    val zgs = find("zgs_special_player")
    val zgs_gold = find("zgs_special_ornate_player")
}

internal object GodswordSpots : SpotanimReferences() {
    val ags = find("dh_sword_update_armadyl_special_spotanim")
    val ags_gold = find("armadyl_special_spotanim_gold")
    val bgs = find("dh_sword_update_bandos_special_spotanim")
    val bgs_gold = find("bandos_special_spotanim_gold")
    val sgs = find("dh_sword_update_saradomin_special_spotanim")
    val sgs_gold = find("saradomin_special_spotanim_gold")
    val zgs = find("dh_sword_update_zamorak_special_spotanim")
    val zgs_gold = find("zamorak_special_spotanim_gold")
}

/** LMS golden special unlocks (Justine's shop; set by the team-rewards shop, permanent). */
internal object GodswordVarBits : VarBitReferences() {
    val golden_ags = find("bh_unlocks_ags_spec")
    val golden_bgs = find("bh_unlocks_bgs_spec")
    val golden_sgs = find("bh_unlocks_sgs_spec")
    val golden_zgs = find("bh_unlocks_zgs_spec")
}
