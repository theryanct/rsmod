package org.rsmod.content.quests.bonevoyage

import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.content.quests.bonevoyage.BoneVoyage.Companion.DIGSITE_QUAY
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Fossil Island's rowboats and the dive (rsmod-backlog#609).
 *
 * Wiki "Rowboat (Fossil Island)": the main island's boats "can take players to the north of the island, to
 * the Museum Camp, to the canal barge, to the Digsite, or out to sea on the tiny island with a bank", and
 * the bank island's boat (Travel, Dive) "can be used to dive into the underwater area". Wiki "Underwater":
 * the fishbowl helmet and diving apparatus "are not required to dive", so Dive asks for nothing.
 *
 * Ours (not Wiki): every place is open from the start. On the Wiki a place opens once you have rowed
 * there; that needs a saved value the cache doesn't give, so it isn't built. The canal barge isn't
 * offered (no source gives its landing). The bank island's Travel stays the hand transport row (to the
 * north). Oxygen and drowning aren't built: without them a dive does no harm.
 *
 * Tiles: the north, camp and bank-island tiles are Shortest Path's boats.tsv ends. The dive lands at
 * [UNDERWATER_LANDING], Authored: beside the Wiki's anchor rope (3731,10282, plane 1), proven by the
 * floor check. The rope's Climb goes "to the surface, on the bank chest island" (Wiki "Anchor rope"),
 * so a logout or restart underwater leaves you beside the way up.
 *
 * Bound from [BoneVoyage]'s startup: the quest's own script, not a second one.
 */
internal object FossilRowboats {
    fun ScriptContext.bindRowboats() {
        onOpLoc1(FossilBoatLocs.camp) {
            arriveDelay()
            startDialogue {
                // Authored options (not Wiki): the places are "Rowboat (Fossil Island)"'s list, the words ours.
                val dest =
                    choice3(
                        "The Digsite",
                        DIGSITE_QUAY,
                        "The north of the island",
                        NORTH,
                        "Out to sea",
                        BANK_ISLAND,
                        title = ROW_TITLE,
                    )
                telejump(dest)
            }
        }
        onOpLoc1(FossilBoatLocs.north) {
            arriveDelay()
            startDialogue {
                // Authored options (not Wiki): as the camp boat's.
                telejump(choice2("The Museum Camp", CAMP, "Out to sea", BANK_ISLAND, title = ROW_TITLE))
            }
        }
        onOpLoc2(FossilBoatLocs.diving) {
            arriveDelay()
            telejump(UNDERWATER_LANDING)
        }
        onOpLoc1(FossilBoatLocs.anchor_rope) {
            arriveDelay()
            telejump(BANK_ISLAND)
        }
    }

    /** Authored (not Wiki): the menu's title; the places are the Wiki's. */
    const val ROW_TITLE = "Where would you like to row to?" // Authored (not Wiki).

    /** Shortest Path boats.tsv: the camp boat's end. */
    val CAMP: CoordGrid = CoordGrid(3724, 3807, 0)

    /** Shortest Path boats.tsv: the north boat's end. */
    val NORTH: CoordGrid = CoordGrid(3734, 3893, 0)

    /** Shortest Path boats.tsv: the north boat's arrival on the bank island. */
    val BANK_ISLAND: CoordGrid = CoordGrid(3764, 3899, 0)

    /** Authored: the tile beside the anchor rope (Wiki: 3731,10282, plane 1). */
    val UNDERWATER_LANDING: CoordGrid = CoordGrid(3731, 10281, 1)
}

internal object FossilBoatLocs : LocReferences() {
    val camp = find("fossil_rowboat_camp")
    val north = find("fossil_rowboat_north")
    val diving = find("fossil_rowboat_diving")
    val anchor_rope = find("fossil_underwater_rope")
}
