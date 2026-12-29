package org.rsmod.api.combat.weapon

import org.rsmod.api.config.npc.NpcAttributeTable
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.WeaponCategory

/**
 * Melee against a flying npc: one with the Wiki's `flying` attribute for the form the player sees
 * ([NpcAttributeTable], `npc_attributes.tsv`). Wiki "Monster attribute", Flying: "Cannot be damaged with melee
 * attacks, except for halberds." Wiki "Aviansie": "immune to being directly targeted by melee attacks except for
 * salamanders and halberds"; Wiki "Kree'arra": "he and his bodyguards cannot be attacked with Melee, except when
 * using Halberds or Salamanders". Halberds are the engine's [WeaponCategory.Polearm].
 *
 * The one place every melee attack on an npc asks (PvNCombat's melee and the granite maul's Quick Smash,
 * rsmod-backlog#1139). Asked before anything is spent: a refused attack costs no special energy and no attack delay.
 *
 * Not modelled: the Wiki's indirect hits ("the scythe of Vitur or the special attack of dinh's bulwark on a primary
 * target").
 */
public object FlyingMelee {
    /**
     * Wiki "Aviansie": "The Aviansie is flying too high for you to attack using melee." The Wiki gives the same words at
     * the Armadylean spiritual warrior and no other wording for any flying npc, so every one says it.
     */
    public const val MESSAGE: String = "The Aviansie is flying too high for you to attack using melee."

    /** Whether a melee attack with [weapon] (null: unarmed) on [npc] is refused. */
    public fun refuses(npc: Npc, weapon: UnpackedObjType?): Boolean {
        if (!NpcAttributeTable.has(npc.visType.internalName, NpcAttributeTable.FLYING)) return false
        val category = WeaponCategory.getOrUnarmed(weapon?.weaponCategory)
        return category != WeaponCategory.Polearm && category != WeaponCategory.Salamander
    }
}
