package org.rsmod.content.quests.fightarena

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.caught
import org.rsmod.content.quests.framework.pinned

/**
 * Every saved progress number of Fight Arena means what Quest Helper says it means.
 *
 * Not pinned: BOUNCER_DOWN (11). Quest Helper has the player leave the arena there; ours makes them
 * kill General Khazard first (rsmod-backlog).
 */
class FightArenaProgressTest {
    @Test
    fun `fight arena follows quest helper`() =
        pinned(
            "fightarena",
            FightArena.STARTED to "searchChest",
            FightArena.ARMOUR to "talkToGuard",
            FightArena.HEARD_BREW to "buyKhaliBrew",
            FightArena.KEYS to "openCell",
            FightArena.SAMMY_FREE to "killOgre",
            FightArena.OGRE_DOWN to "talkToKhazard",
            FightArena.JAILED to "talkToHengrad",
            FightArena.SCORPION_DOWN to "killBouncer",
            FightArena.KHAZARD_DOWN to "endQuest",
        )

    @Test
    fun `bringing the brew is the same number as buying it`() =
        pinned("fightarena", FightArena.HEARD_BREW to "giveKhaliBrew")

    @Test
    fun `the old number is caught`() = caught("fightarena", 4 to "giveKhaliBrew")
}
