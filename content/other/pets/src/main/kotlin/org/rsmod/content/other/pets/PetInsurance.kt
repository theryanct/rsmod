package org.rsmod.content.other.pets

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.type.interf.IfEvent

/**
 * Probita's Pet Insurance list (interface pet_insurance), sent with cs2 pet_insurance_init (6126).
 * Its 15 int args, as the cs2 dumps read them (Joshua-F/osrs-dumps):
 * - 0-2: the insured pets. pet_insurance_pets line 3 counts their bits; none -> "You haven't
 *   found any pets yet". Every pet found is insured (Probita: "Every pet you've ever found is
 *   automatically insured here!"), so these are the pets in the collection log / pets-found varps.
 * - 3-5: the insured pets the player still has. pet_insurance_draw_pets line 16: insured and not
 *   had -> "Reclaimable Pets"; insured and had -> "Insured Pets" with a location.
 * - Bit of a pet: its enum 985 key (draw_pets lines 13-22). pet_insurance_pets_get_flags: key < 31
 *   -> first int, bit key; key < 62 -> second int, bit key - 31; else third int, bit key - 62.
 * - 6-14: locations, 4 bits per pet, 8 pets per int (pet_insurance_get_location: int key / 8,
 *   bits (key % 8) * 4 .. +3), named by enum 169 (1 Bank, 2 Inventory, 3 Follower, 4 Menagerie,
 *   else "Somewhere").
 * Reclaim is free. Wiki "Probita" (Pet_insurance redirects there): "they may reclaim the pet from
 * Probita at no cost."; its Changes row of 10 September 2025 ("Pet Insurance Rework & More"):
 * "Pet reclaims are now free." The client side, from the dumps:
 * - a Reclaimable row's op 1 "Reclaim" is on its rectangle, a dynamic child of pet_insurance:pets.
 *   pet_insurance_pets creates children 0-5 (headers), then draw_pets 5 children per enum 985 key
 *   (a hidden pad of 5 for keys not listed), so key k's row is child 6 + 5k ([rowKey]).
 * - the server remembers the pick in varbit pet_insurance_reclaim = key + 1: the client only ever
 *   clears it (pet_insurance_clear_vars) and pet_insurance_confirm_button_draw reads it as
 *   enum 985 key + 1 ("Confirm Reclaim" + the pet's name).
 * - Confirm is op 1 on child 0 of pet_insurance:confirm_click (pet_insurance_confirm_button).
 * Only a pet insured and not had can be reclaimed (the list's own rule). Authored (not Wiki): the
 * pet item (the enum 985 obj) goes to the inventory. Authored (not Wiki): a full inventory refuses
 * with the engine's "You don't have enough inventory space." and nothing is lost; no other
 * message. "Had" doesn't include a death pile / gravestone: PlayerDeath doesn't drop items yet,
 * so revisit this when it does.
 * Not included: the reclaim fee coffer / credits.
 */
object PetInsurance {
    const val INIT_SCRIPT = 6126
    const val PET_LIST_ENUM = 985
    const val ARG_COUNT = 15
    const val INSURED_ARG = 0
    const val OWNED_ARG = 3
    const val LOCATION_ARG = 6
    const val LOCATIONS_PER_ARG = 8
    const val LOCATION_BITS = 4
    const val LOCATION_SOMEWHERE = 0
    const val LOCATION_BANK = 1
    const val LOCATION_INVENTORY = 2
    const val LOCATION_FOLLOWER = 3
    private const val BITS_PER_WORD = 31
    private const val WORDS = 3

    /** The bitmask int (0-2) of enum 985 key [key] (pet_insurance_pets_get_flags). */
    fun word(key: Int): Int = minOf(key / BITS_PER_WORD, WORDS - 1)

    /** The bit of enum 985 key [key] in its [word]. */
    fun bit(key: Int): Int = key - word(key) * BITS_PER_WORD

    /** The enum 985 key of pet_insurance:pets child [comsub] when it is a row, else null. */
    fun rowKey(comsub: Int): Int? {
        val offset = comsub - FIRST_ROW
        if (offset < 0 || offset % CHILDREN_PER_ROW != 0) return null
        return (offset / CHILDREN_PER_ROW).takeIf { it <= LAST_KEY }
    }

    /** Opens the Pet Insurance list with the player's insured / had pets. */
    fun open(access: ProtectedAccess) {
        access.ifOpenMainModal(PetInsuranceInterfaces.pet_insurance)
        access.vars[PetInsuranceVarBits.reclaim] = 0
        access.ifSetEvents(PetInsuranceComponents.pets, FIRST_ROW..FIRST_ROW + LAST_KEY * CHILDREN_PER_ROW, IfEvent.Op1)
        access.ifSetEvents(PetInsuranceComponents.confirm_click, 0..0, IfEvent.Op1)
        refresh(access)
    }

    /** (Re)sends the list: pet_insurance_pets deletes and redraws its rows. */
    fun refresh(access: ProtectedAccess) {
        val args = PetHooks.insuranceArgs(access)
        access.runClientScript(INIT_SCRIPT, *args.toTypedArray())
    }

    private const val FIRST_ROW = 6
    private const val CHILDREN_PER_ROW = 5
    /** draw_pets loops keys 0..71. */
    private const val LAST_KEY = 71
}

internal object PetInsuranceInterfaces : InterfaceReferences() {
    val pet_insurance = find("pet_insurance")
}

internal object PetInsuranceComponents : ComponentReferences() {
    val pets = find("pet_insurance:pets")
    val confirm_click = find("pet_insurance:confirm_click")
}

internal object PetInsuranceVarBits : VarBitReferences() {
    /** The picked pet: enum 985 key + 1, 0 = none. */
    val reclaim = find("pet_insurance_reclaim")
}
