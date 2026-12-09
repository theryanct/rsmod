package org.rsmod.content.other.special.weapons.magic

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The Wiki's formulas and worked max hits, quoted from the cached pages (~/code/wiki-cache).
 */
class PoweredStaffMaxHitTest {
    /**
     * Trident_of_the_Seas.wiki:148 "Max Hit = floor(MagicLevel / 3) - 5"; :151 "starting at 20 with
     * level 75 Magic ... up to a maximum of 36 at level 123+"; "always has a max hit of at least 1".
     */
    @Test
    fun `trident of the seas`() {
        assertEquals(20, PoweredStaffMaxHits.seas(75))
        assertEquals(28, PoweredStaffMaxHits.seas(99))
        assertEquals(36, PoweredStaffMaxHits.seas(123))
        assertEquals(1, PoweredStaffMaxHits.seas(0))
    }

    /**
     * Trident_of_the_Swamp.wiki:128 "Max Hit = floor(MagicLevel / 3) - 2"; :131 "starting at 24 with
     * level 78 Magic ... up to a maximum of 39 at level 123".
     */
    @Test
    fun `trident of the swamp`() {
        assertEquals(24, PoweredStaffMaxHits.swamp(78))
        assertEquals(31, PoweredStaffMaxHits.swamp(99))
        assertEquals(39, PoweredStaffMaxHits.swamp(123))
    }

    /**
     * Sanguinesti_staff.wiki:111 "Max Hit = floor(MagicLevel / 3)" (no -1); :114 "starting at 27
     * with level 82 Magic ... up to a maximum of 41 at level 123". (The trident page's "+4 over the
     * seas" comparison is older and disagrees.)
     */
    @Test
    fun `sanguinesti staff`() {
        assertEquals(27, PoweredStaffMaxHits.sanguinesti(82))
        assertEquals(33, PoweredStaffMaxHits.sanguinesti(99))
        assertEquals(41, PoweredStaffMaxHits.sanguinesti(123))
    }

    /** Thammarons_sceptre.wiki:95 "Max Hit = floor(Magic / 3) - 8" (no worked example on the page). */
    @Test
    fun `thammaron's sceptre`() {
        assertEquals(25, PoweredStaffMaxHits.thammaron(99))
    }

    /**
     * Accursed_sceptre.wiki:125 "Max Hit = Magic / 3 - 6"; :128 "starting at 17 with level 70 Magic,
     * increasing by one at 72 ... up to a maximum of 35 at level 123".
     */
    @Test
    fun `accursed sceptre`() {
        assertEquals(17, PoweredStaffMaxHits.accursed(70))
        assertEquals(18, PoweredStaffMaxHits.accursed(72))
        assertEquals(35, PoweredStaffMaxHits.accursed(123))
    }

    /**
     * Warped_sceptre.wiki:98 "Max Hit = floor((8 * Magic Level + 96) / 37)"; :95 "starting at 16
     * with level 62, up to a maximum of 24 at level 99".
     */
    @Test
    fun `warped sceptre`() {
        assertEquals(16, PoweredStaffMaxHits.warped(62))
        assertEquals(24, PoweredStaffMaxHits.warped(99))
    }
}
