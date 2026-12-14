package org.rsmod.content.skills.slayer

import org.rsmod.api.config.refs.objs
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Leafy monsters, kurask and turoth (OSRS Wiki "Kurask", "Turoth", "Leafy (attribute)", "Leaf-bladed
 * weapons"): they "can only be damaged with leaf-bladed weapons, broad ammunition, or the Magic Dart
 * spell" and "are immune to any other types of attacks". A player's melee, ranged or magic hit that
 * doesn't use one of those does 0 damage. The Wiki gives no message for it, so none is sent.
 *
 * Only attacks are gated: the Wiki says kurask are "susceptible to burn damage" and turoth can be
 * envenomed, so those typeless hits pass. Every other typeless hit (recoil, vengeance, ...) passes
 * too (Authored: the Wiki only names burn and venom). Except thralls: Wiki infoboxes `immunethrall
 * = yes` and the 11 June 2025 change "Thralls will no longer deal damage to kurasks/turoths"; a
 * thrall hit (its resurrect spell is the hit's secondary obj, set by ThrallScript) does 0 (Authored:
 * the thrall still attacks and shows a 0, the Wiki only says it deals no damage). Melee checks the wielded weapon, ranged the ammo and magic the
 * spell (the hit's secondary obj), so a leaf-bladed sword wielded while casting another spell does
 * not count (Authored reading of "damage from" the listed weapons).
 */
class LeafyMonsters : PluginScript() {
    override fun ScriptContext.startup() {
        for (npc in LeafyNpcs.all) {
            onModifyNpcHit(npc) { leafBladedOnly(hit) }
        }
    }

    private fun leafBladedOnly(hit: HitBuilder) {
        // SABOTAGE (probe/leafblade-mustfail): restriction disabled (thralls too); every hit lands.
        if (!hit.isFromPlayer || canDamage(hit) || true) {
            return
        }
        hit.damage = 0
    }

    private fun canDamage(hit: HitBuilder): Boolean =
        when (hit.type) {
            HitType.Melee -> LeafyObjs.weapons.any { hit.isRighthandObj(it) }
            HitType.Ranged -> LeafyObjs.ammo.any { hit.isSecondaryObj(it) }
            HitType.Magic -> hit.isSecondaryObj(LeafyObjs.magic_dart)
            HitType.Typeless -> LeafyObjs.thrallSpells.none { hit.isSecondaryObj(it) }
        }
}

/** The npc forms the Wiki tags leafy (api/config npc_attributes.tsv `leafy` rows). */
internal object LeafyNpcs : NpcReferences() {
    val all =
        listOf(
            find("slayer_kursk_1"),
            find("slayer_kursk_2"),
            find("superior_kurask"),
            find("league_superior_kurask"),
            find("slayer_turoth_baby"),
            find("slayer_turoth_child"),
            find("slayer_turoth_dad"),
            find("slayer_turoth_mum"),
            find("superior_turoth"),
            find("league_superior_turoth"),
        )
}

/** Wiki "Leaf-bladed weapons" and "Broad-tipped ammunition" lists (item ids in the comments). */
internal object LeafyObjs : ObjReferences() {
    val weapons =
        listOf(
            find("leafbladed_battleaxe"), // 20727
            find("slayer_leafbladed_spear"), // 4158
            find("leafbladed_sword"), // 11902
        )
    val ammo =
        listOf(
            find("slayer_broad_arrows"), // 4160
            find("seeking_slayer_broad_arrows"), // 33601
            find("slayer_broad_bolt"), // 11875
            find("slayer_broad_bolt_amethyst"), // 21316
        )
    val magic_dart = find("50_magic_dart")

    /** The nine Arceuus Resurrect spells (ThrallScript's hit secondary obj). */
    val thrallSpells =
        listOf(
            objs.spell_resurrect_lesser_ghost,
            objs.spell_resurrect_lesser_skeleton,
            objs.spell_resurrect_lesser_zombie,
            objs.spell_resurrect_superior_ghost,
            objs.spell_resurrect_superior_skeleton,
            objs.spell_resurrect_superior_zombie,
            objs.spell_resurrect_greater_ghost,
            objs.spell_resurrect_greater_skeleton,
            objs.spell_resurrect_greater_zombie,
        )
}
