package org.rsmod.content.quests.dragonslayer2

import org.rsmod.map.CoordGrid

/**
 * Dragon Slayer II: "A World United" (Wiki; Quest Helper ds2 155-170):
 * - 155: King Roald gathers his soldiers and sends you to the other leaders (ds2 160);
 * - 160: Brundt, Sir Amik Varze and King Lathas each agree (`ds2_brundt` / `ds2_amik` /
 *   `ds2_lathas` 1, Quest Helper recruitedX); with all three, ds2 161: Bob and Jardric wait in
 *   Varrock Castle;
 * - 161: the dining room door: the meeting (dialogue + teleports, as the vault), ds2 165;
 * - 165: Bob outside: Galvek must die; to the fleet (ds2 170, Quest Helper takeBoatToUngael).
 *
 * It all plays from the spec (dragon_slayer_ii.toml: the talks, the door, Bob's and Jardric's spawns; the meeting's
 * own chatheads are its [talk.speakers]); the other topics and the locked door are DragonSlayerIIHooks'. The tiles
 * below are the spec's, which the playthrough checks.
 *
 * Song of the Elves and Darkness of Hallowvale aren't built: their "completed" branches never
 * hold (King Lathas, not Thoros). Bob and Jardric's spots by the dining room are Quest Helper's
 * (3222,3476); Jardric beside him is authored.
 */
object Ds2Leaders {
    /** Varrock Castle's dining room door (Quest Helper enterVarrockDiningRoom 3222,3479). */
    val DINING_DOOR: CoordGrid = CoordGrid(3222, 3479, 0) // Quest Helper DragonSlayerII.java:962 (3222,3479,0).
    val DINING_ROOM: CoordGrid = CoordGrid(3222, 3480, 0) // Authored: inside the door, by the table.
    val OUTSIDE_DINING: CoordGrid = CoordGrid(3222, 3478, 0) // Authored.
    /** Quest Helper talkToBobAfterDiningRoom. */
    val BOB_AT: CoordGrid = CoordGrid(3222, 3476, 0) // Quest Helper DragonSlayerII.java:963 (3222,3476,0).
    val JARDRIC_AT: CoordGrid = CoordGrid(3224, 3476, 0) // Authored.
}
