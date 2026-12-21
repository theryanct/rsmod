package org.rsmod.content.quests.trollstronghold

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * The progress numbers Troll Stronghold saves mean what Quest Helper's TrollStronghold.java says: at each, a step the player
 * does next (Quest Helper lists all its conditional steps under every number from 10 to 40).
 */
class TrollStrongholdProgressTest {
    @Test
    fun `troll stronghold's kotlin follows quest helper`() =
        pinned(
            "trollstronghold",
            TrollStronghold.STARTED to "fightDad",
            TrollStronghold.DAD to "killGeneral",
            TrollStronghold.PRISON to "getTwigKey",
            TrollStronghold.FREED to "goToDunstan",
        )
}
