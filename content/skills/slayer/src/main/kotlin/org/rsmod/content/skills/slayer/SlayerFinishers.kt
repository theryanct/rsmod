package org.rsmod.content.skills.slayer

import jakarta.inject.Inject
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.invtx.invDel
import org.rsmod.api.npc.queueDeath
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcHit
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Slayer monsters that need a finishing item (gargoyles are in [Gargoyles]). Damage never takes
 * them below 1 Hitpoint; the item, used on them at or under the threshold, kills them. With the
 * Slayer reward unlock (slayer_unlock bits, Wiki "Slayer Rewards") and the item in the inventory, a
 * player's hit that takes them that low finishes them automatically.
 *
 * Rockslugs (Wiki "Rockslug", "Bag of salt"): "A bag of salt must be used on it when it has 4 or
 * less Hitpoints"; "If used on a rockslug with 5 or more Hitpoints, the bag will be consumed but have
 * no effect". Slug Salter (bit 1) salts it "when it falls below 4 Hitpoints" ([SALT_AUTO_HP] = 3; the
 * Wiki's numbers differ, the monster page's literal wording is used). "A brine sabre can be used to
 * kill them without the need for bags of salt": a melee hit with a wielded brine sabre is not held at
 * 1 (Authored: only melee hits count). Not built: "If a rockslug's health is reduced to 1 but a bag of
 * salt is not used on it, the rockslug will stop retaliating and wander off." The giant rockslug
 * superior is not included (its Wiki page does not mention salt).
 *
 * Desert lizards (Wiki "Lizard", "Desert Lizard", "Small Lizard", "Ice cooler"): an ice cooler
 * "must be used when it has less than 5 Hitpoints"; used at 5 or more it "will be consumed but have
 * no effect". Reptile Freezer (bit 2) ices them "when it falls below 5 Hitpoints". The lizard, desert
 * lizard and small lizard forms (Wiki ids); sulphur, grimy and moss lizards "do not require ice
 * coolers" and are not included.
 *
 * Zygomites (Wiki "Zygomite", "Ancient Zygomite", "Fungicide spray", "Fungicide"): "Players must use
 * fungicide spray on Zygomites once they are under 8 hitpoints" ([SPRAY_HP] = 7; the "Fungicide
 * spray" page says "8 or less", the monster page is used). Each kill uses one charge (the spray is
 * "reloaded every ten kills"; the charge is the obj: slayer_spray_pump_10 .. _0). A spray used above
 * the threshold, or an empty one, does nothing and uses no charge (Authored: the Wiki gives no rule).
 * 'Shroom Sprayer (bit 3) finishes them "if the player has fungicide spray and fungicide in their
 * inventory" (Wiki "Slayer Rewards", taken literally: a charged spray and a fungicide; the fungicide
 * is not used), using "Fungicide spray with the lowest amount of charges" (Wiki "Fungicide spray"
 * changes, 10 March 2016). Fungicide used on a spray that isn't full makes it a 10-charge spray and
 * is used up ("Each fungicide fills the fungicide spray with 10 charges", "10 being the maximum").
 * Topping up a partly used spray (1-9 charges) is an authored reading of the Wiki: the "Fungicide"
 * page only mentions refilling empty sprays (Authored (not Wiki)).
 *
 * The Wiki gives no game messages for these, so none are sent.
 */
class SlayerFinishers @Inject constructor(private val playerList: PlayerList) : PluginScript() {
    override fun ScriptContext.startup() {
        for (slug in FinisherNpcs.rockslugs) {
            onModifyNpcHit(slug) { if (!isBrineSabreHit(hit)) keepAlive(npc, hit) }
            onNpcHit(slug) {
                val player = finishingPlayer(npc, hit, SALT_AUTO_HP)
                if (player != null && player.hasSlayerUnlock(SLUG_SALTER_BIT)) {
                    autoUse(npc, player, FinisherObjs.bag_of_salt)
                }
            }
            onOpNpcU(slug, FinisherObjs.bag_of_salt) { useUp(it.npc, FinisherObjs.bag_of_salt, SALT_HP) }
        }
        for (lizard in FinisherNpcs.lizards) {
            onModifyNpcHit(lizard) { keepAlive(npc, hit) }
            onNpcHit(lizard) {
                val player = finishingPlayer(npc, hit, COOLER_HP)
                if (player != null && player.hasSlayerUnlock(REPTILE_FREEZER_BIT)) {
                    autoUse(npc, player, FinisherObjs.ice_cooler)
                }
            }
            onOpNpcU(lizard, FinisherObjs.ice_cooler) { useUp(it.npc, FinisherObjs.ice_cooler, COOLER_HP) }
        }
        for (zygomite in FinisherNpcs.zygomites) {
            onModifyNpcHit(zygomite) { keepAlive(npc, hit) }
            onNpcHit(zygomite) {
                val player = finishingPlayer(npc, hit, SPRAY_HP)
                if (player != null && player.hasSlayerUnlock(SHROOM_SPRAYER_BIT)) {
                    autoSpray(npc, player)
                }
            }
            for (charges in 1..FULL) {
                val spray = FinisherObjs.sprays[charges]
                onOpNpcU(zygomite, spray) { useSpray(it.npc, it.invSlot, charges) }
            }
        }
        for (charges in 0 until FULL) {
            onOpHeldU(FinisherObjs.fungicide, FinisherObjs.sprays[charges]) {
                refill(it.firstSlot, it.secondSlot)
            }
        }
    }

    /** Hits never take the monster below 1 Hitpoint. */
    private fun keepAlive(npc: Npc, hit: HitBuilder) {
        if (hit.damage >= npc.hitpoints) {
            hit.damage = (npc.hitpoints - 1).coerceAtLeast(0)
        }
    }

    private fun isBrineSabreHit(hit: HitBuilder): Boolean =
        hit.isFromPlayer && hit.type == HitType.Melee && hit.isRighthandObj(FinisherObjs.brine_sabre)

    /** The player whose [hit] took [npc] to [threshold] or fewer Hitpoints (and not to 0). */
    private fun finishingPlayer(npc: Npc, hit: Hit, threshold: Int): Player? {
        if (!hit.isFromPlayer || npc.hitpoints > threshold || npc.hitpoints <= 0) {
            return null
        }
        return hit.resolvePlayerSource(playerList)
    }

    private fun autoUse(npc: Npc, player: Player, item: ObjType) {
        if (player.invDel(player.inv, item, 1).success) {
            finish(npc)
        }
    }

    /** Salt or ice cooler used on the monster: used up either way, kills at [threshold] or fewer. */
    private fun ProtectedAccess.useUp(npc: Npc, item: ObjType, threshold: Int) {
        if (npc.hitpoints <= 0 || !invDel(inv, item, 1).success) {
            return
        }
        if (npc.hitpoints <= threshold) {
            finish(npc)
        }
    }

    private fun ProtectedAccess.useSpray(npc: Npc, slot: Int, charges: Int) {
        if (npc.hitpoints <= 0 || npc.hitpoints > SPRAY_HP) {
            return
        }
        if (useCharge(player, slot, charges)) {
            finish(npc)
        }
    }

    private fun autoSpray(npc: Npc, player: Player) {
        if (player.inv.none { it?.id == FinisherObjs.fungicide.id }) {
            return
        }
        for (charges in 1..FULL) {
            val spray = FinisherObjs.sprays[charges]
            val slot = player.inv.indexOfFirst { it?.id == spray.id }
            if (slot < 0) {
                continue
            }
            if (useCharge(player, slot, charges)) {
                finish(npc)
            }
            return
        }
    }

    /** The spray in [slot] (holding [charges]) becomes the one with a charge fewer. */
    private fun useCharge(player: Player, slot: Int, charges: Int): Boolean {
        val spray = FinisherObjs.sprays[charges]
        if (!player.invDel(player.inv, spray, 1, slot = slot).success) {
            return false
        }
        player.invAdd(player.inv, FinisherObjs.sprays[charges - 1], 1, slot = slot)
        return true
    }

    private fun ProtectedAccess.refill(fungicideSlot: Int, spraySlot: Int) {
        if (!invDel(inv, FinisherObjs.fungicide, 1, slot = fungicideSlot).success) {
            return
        }
        invReplace(inv, spraySlot, 1, FinisherObjs.sprays[FULL])
    }

    private fun finish(npc: Npc) {
        npc.hitpoints = 0
        npc.queueDeath()
    }

    internal companion object {
        /** Wiki "Rockslug": "4 or less Hitpoints"; "Bag of salt": "less than 5". */
        const val SALT_HP = 4
        /** Wiki "Rockslug": Slug Salter salts it "when it falls below 4 Hitpoints". */
        const val SALT_AUTO_HP = 3
        /** Wiki "Desert Lizard"/"Ice cooler": "less than 5 Hitpoints" (and the perk "below 5"). */
        const val COOLER_HP = 4
        /** Wiki "Zygomite": "under 8 hitpoints". */
        const val SPRAY_HP = 7
        const val FULL = 10
        /** slayer_unlock "Slug Salter", "Reptile Freezer", "'Shroom Sprayer" (slayer_unlocks.tsv). */
        const val SLUG_SALTER_BIT = 1
        const val REPTILE_FREEZER_BIT = 2
        const val SHROOM_SPRAYER_BIT = 3
    }
}

/** The Wiki's npc ids for each monster (ids in the comments). */
internal object FinisherNpcs : NpcReferences() {
    val rockslugs: List<NpcType> =
        listOf(
            find("slayer_rockslug"), // 421
            find("slayer_rockslug_baby"), // 422
            find("slayer_rockslug_crypt_of_tonali"), // 14423
        )
    val lizards: List<NpcType> =
        listOf(
            find("slayer_lizard_massive"), // 458, Lizard
            find("slayer_lizard_large1_green"), // 459, Desert Lizard
            find("slayer_lizard_large1_green_lowrange"), // 12003, Desert Lizard
            find("slayer_lizard_large2_sandy"), // 460, Desert Lizard
            find("slayer_lizard_large3_sandy"), // 461, Desert Lizard
            find("slayer_lizard_small1_green"), // 462, Small Lizard
            find("slayer_lizard_small1_green_lowrange"), // 12004, Small Lizard
            find("slayer_lizard_small2_sandy"), // 463, Small Lizard
        )
    val zygomites: List<NpcType> =
        listOf(
            find("slayer_mutated_zygomite_adolescent"), // 537, level 74
            find("slayer_mutated_zygomite_adult"), // 1024, level 86
            // 7797, Ancient Zygomite. Its Wiki page gives no hitpoint threshold: [SPRAY_HP] is
            // borrowed from Zygomite (Authored (not Wiki)).
            find("fossil_zygomite"),
        )
}

internal object FinisherObjs : ObjReferences() {
    val bag_of_salt = find("slayer_bag_of_salt") // 4161
    val ice_cooler = find("slayer_icy_water") // 6696
    val fungicide = find("slayer_fungicide") // 7432
    val brine_sabre = find("olaf2_brine_sabre") // 11037

    /** Fungicide spray by charges: index n is "Fungicide spray n" (7431 .. 7421). */
    val sprays: List<ObjType> =
        listOf(
            find("slayer_spray_pump_0"),
            find("slayer_spray_pump_1"),
            find("slayer_spray_pump_2"),
            find("slayer_spray_pump_3"),
            find("slayer_spray_pump_4"),
            find("slayer_spray_pump_5"),
            find("slayer_spray_pump_6"),
            find("slayer_spray_pump_7"),
            find("slayer_spray_pump_8"),
            find("slayer_spray_pump_9"),
            find("slayer_spray_pump_10"),
        )
}
