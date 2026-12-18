package org.rsmod.content.other.special.attacks.boost

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.spotanims
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.synths
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBoost
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.other.special.attacks.configs.special_seqs
import org.rsmod.content.other.special.attacks.configs.special_spots
import org.rsmod.game.entity.Player
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.spot.SpotanimType

/**
 * Instant specials (fired by the special bar button) still missing from StatBoostSpecialAttacks.
 * Numbers come from the OSRS Wiki and energy from the cache (all 100%).
 *
 * - Lumber Up, Fishstabber and Rock Knocker on the felling axes, the uncharged infernal tools and
 *   the Trailblazer (Reloaded) tools: +3 to the skill, as the tools already registered. The Wiki
 *   says a fully degraded infernal tool "behaves the same as a dragon [tool], including its special
 *   attack". The felling axes play the existing Lumber Up seq: the cache has two 2h-axe special
 *   seqs and no source says which the client uses.
 * - Rampage (dragon battleaxe): Attack, Defence, Ranged and Magic each drop by 10% of their current
 *   level (rounded down), then Strength rises by 10 + a quarter of the total drained (rounded
 *   down), not stacking on an existing boost.
 * - Sanctuary (Excalibur): +8 Defence. OSRS has no diary-enhanced version (Wiki: never added).
 */
class MoreStatBoostSpecialAttacks @Inject constructor(private val worldRepo: WorldRepository) :
    SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        registerInstant(BoostObjs.dragon_felling_axe, ::lumberUpRed)
        registerInstant(BoostObjs.crystal_felling_axe, ::lumberUpSilver)
        registerInstant(BoostObjs.third_age_felling_axe, ::lumberUpSilver)
        registerInstant(BoostObjs.infernal_axe_uncharged, ::lumberUpRed)
        registerInstant(BoostObjs.trailblazer_axe_uncharged, ::lumberUpRed)
        registerInstant(BoostObjs.trailblazer_reloaded_axe, ::lumberUpRed)
        registerInstant(BoostObjs.trailblazer_reloaded_axe_uncharged, ::lumberUpRed)
        registerInstant(BoostObjs.trailblazer_reloaded_dragon_axe, ::lumberUpRed)

        registerInstant(BoostObjs.infernal_harpoon_uncharged, ::fishstabberInfernal)
        registerInstant(BoostObjs.trailblazer_reloaded_harpoon, ::fishstabberTrailblazerReloaded)
        registerInstant(BoostObjs.trailblazer_reloaded_harpoon_uncharged, ::fishstabberTrailblazerReloaded)
        registerInstant(BoostObjs.trailblazer_reloaded_dragon_harpoon, ::fishstabberTrailblazerReloaded)

        registerInstant(BoostObjs.trailblazer_reloaded_pickaxe, ::rockKnockerTrailblazerReloaded)
        registerInstant(BoostObjs.trailblazer_reloaded_pickaxe_uncharged, ::rockKnockerTrailblazerReloaded)
        registerInstant(BoostObjs.trailblazer_reloaded_dragon_pickaxe, ::rockKnockerTrailblazerReloaded)

        registerInstant(BoostObjs.dragon_battleaxe, ::rampage)
        registerInstant(BoostObjs.excalibur, ::sanctuary)
    }

    private fun lumberUpRed(access: ProtectedAccess): Boolean = access.lumberUp(special_spots.lumber_up_red)

    private fun lumberUpSilver(access: ProtectedAccess): Boolean = access.lumberUp(special_spots.lumber_up_silver)

    private fun ProtectedAccess.lumberUp(spot: SpotanimType): Boolean {
        statBoost(stats.woodcutting, constant = 3, percent = 0)
        say("Chop chop!")
        anim(special_seqs.lumber_up)
        spotanim(spot, height = 96, slot = constants.spotanim_slot_combat)
        soundArea(worldRepo, coords, synths.clobber, radius = 1)
        return true
    }

    private fun fishstabberInfernal(access: ProtectedAccess): Boolean =
        access.fishstabber(special_seqs.fishstabber_infernal_harpoon)

    private fun fishstabberTrailblazerReloaded(access: ProtectedAccess): Boolean =
        access.fishstabber(BoostSeqs.fishstabber_trailblazer_reloaded)

    private fun ProtectedAccess.fishstabber(seq: SeqType): Boolean {
        statBoost(stats.fishing, constant = 3, percent = 0)
        say("Here fishy fishies!")
        anim(seq)
        spotanim(spotanims.sp_attackglow_red)
        soundArea(worldRepo, coords, synths.rampage, radius = 1)
        return true
    }

    private fun rockKnockerTrailblazerReloaded(access: ProtectedAccess): Boolean {
        access.statBoost(stats.mining, constant = 3, percent = 0)
        access.say("Smashing!")
        access.anim(BoostSeqs.rockknocker_trailblazer_reloaded)
        access.soundArea(worldRepo, access.coords, synths.found_gem, radius = 1)
        return true
    }

    private fun rampage(access: ProtectedAccess): Boolean {
        rampage(access.player)
        access.say("Raarrrrrgggggghhhhhhh!")
        access.anim(BoostSeqs.rampage)
        access.soundArea(worldRepo, access.coords, synths.rampage, radius = 1)
        return true
    }

    private fun sanctuary(access: ProtectedAccess): Boolean {
        access.statBoost(stats.defence, constant = SANCTUARY_BOOST, percent = 0)
        access.anim(BoostSeqs.sanctuary)
        return true
    }

    companion object {
        const val SANCTUARY_BOOST: Int = 8

        /** Rampage's drain of one stat: 10% of its current level, rounded down. */
        fun rampageDrain(current: Int): Int = current / 10

        /** Rampage's Strength boost: 10 + a quarter of the total drained, rounded down. */
        fun rampageBoost(totalDrained: Int): Int = 10 + totalDrained / 4

        fun rampage(player: Player) {
            var drained = 0
            for (stat in listOf(stats.attack, stats.defence, stats.ranged, stats.magic)) {
                val drain = rampageDrain(player.stat(stat))
                if (drain > 0) player.statSub(stat, drain, 0)
                drained += drain
            }
            player.statBoost(stats.strength, constant = rampageBoost(drained), percent = 0)
        }
    }
}

internal object BoostObjs : ObjReferences() {
    val dragon_felling_axe = find("dragon_axe_2h")
    val crystal_felling_axe = find("crystal_axe_2h")
    val third_age_felling_axe = find("3a_axe_2h")
    val infernal_axe_uncharged = find("infernal_axe_empty")
    val trailblazer_axe_uncharged = find("trailblazer_axe_empty")
    val trailblazer_reloaded_axe = find("trailblazer_reloaded_axe")
    val trailblazer_reloaded_axe_uncharged = find("trailblazer_reloaded_axe_empty")
    val trailblazer_reloaded_dragon_axe = find("trailblazer_reloaded_axe_no_infernal")
    val infernal_harpoon_uncharged = find("infernal_harpoon_empty")
    val trailblazer_reloaded_harpoon = find("trailblazer_reloaded_harpoon")
    val trailblazer_reloaded_harpoon_uncharged = find("trailblazer_reloaded_harpoon_empty")
    val trailblazer_reloaded_dragon_harpoon = find("trailblazer_reloaded_harpoon_no_infernal")
    val trailblazer_reloaded_pickaxe = find("trailblazer_reloaded_pickaxe")
    val trailblazer_reloaded_pickaxe_uncharged = find("trailblazer_reloaded_pickaxe_empty")
    val trailblazer_reloaded_dragon_pickaxe = find("trailblazer_reloaded_pickaxe_no_infernal")
    val dragon_battleaxe = find("dragon_battleaxe")
    val excalibur = find("excalibur")
}

internal object BoostSeqs : SeqReferences() {
    val fishstabber_trailblazer_reloaded = find("fishstabber_trailblazer_reloaded")
    val rockknocker_trailblazer_reloaded = find("rockknocker_trailblazer_reloaded")
    val rampage = find("rampage")
    val sanctuary = find("sanctuary")
}
