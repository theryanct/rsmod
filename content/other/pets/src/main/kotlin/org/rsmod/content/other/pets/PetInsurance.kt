package org.rsmod.content.other.pets

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.interf.InterfaceReferences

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
 * Not included: Reclaim (the list's op; reclaims are free on the Wiki since 2025-09-10, but the
 * server side of the click isn't sourced), the reclaim fee coffer / credits.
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

    /** Opens the Pet Insurance list with the player's insured / had pets. */
    fun open(access: ProtectedAccess) {
        val args = PetHooks.insuranceArgs(access)
        access.ifOpenMainModal(PetInsuranceInterfaces.pet_insurance)
        access.runClientScript(INIT_SCRIPT, *args.toTypedArray())
    }
}

internal object PetInsuranceInterfaces : InterfaceReferences() {
    val pet_insurance = find("pet_insurance")
}
