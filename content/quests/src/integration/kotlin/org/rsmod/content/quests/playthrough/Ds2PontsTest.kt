package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.map.CoordGrid

/**
 * Ponts the Bridgemaster (Wiki Transcript:Ponts the Bridgemaster; the spec's default talk), by the Myths' Guild basement's barrier on the
 * ogresses' side: his three questions end in "No."; before Dragon Slayer II is done he sends the player to Alec, after it
 * he lets it go. He stands on the basement's level (1), where the barrier is: the talk walks to his world spawn. The
 * barrier's own rules are Ds2MythsGuildTest's.
 *
 * Same-thread: the release flag and the quest framework's registries are global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2PontsTest {
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`ponts sends a player who hasn't finished the quest to alec before and during it, and lets a finished one go`() {
        DragonSlayerII.Ds2Release.open = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                server("the player is named $NAME") { player -> player.displayName = NAME }
                forceState(0)
                standAt(PONTS_SIDE, teleport = true)
                talk(PONTS, options = listOf("My name is '$NAME of Varrock'.", "Umm, Ardougne?"), at = PONTS_AT)
                expectHeard("What... is the capital of Kandarin?")
                expectHeard(TO_ALEC)
                expectNotHeard(WORTHY)

                forceState(DragonSlayerII.ONEIROMANCER)
                standAt(PONTS_SIDE, teleport = true)
                talk(PONTS, options = listOf("My name is '$NAME of Lumbridge'.", "Blue!"), at = PONTS_AT)
                expectHeard("Stop! Who ever passes this bridge must answer me these questions three.")
                expectHeard("What... is your favorite colour?")
                expectHeard(TO_ALEC)
                expectHeard("Fare thee well.")
                expectNotHeard(WORTHY)
                expectNear(PONTS_SIDE, radius = 3)

                forceState(DragonSlayerII.COMPLETE)
                standAt(PONTS_SIDE, teleport = true)
                talk(PONTS, options = listOf("My name is '$NAME of Falador'.", "Chompy or Jubbly?"), at = PONTS_AT)
                expectHeard("What... is the air-speed velocity of an unladen chompy?")
                expectHeard("11 meters per second, or 24 miles an hour.")
                expectHeard(WORTHY)
                expectNotHeard(TO_ALEC)
            }
        )
    }

    private companion object {
        val SCRIPTS = DragonSlayerIIPlaythroughTest.SCRIPTS

        const val NAME = "Tester"
        const val PONTS = "myths_guild_dungeon_guard"
        const val WORTHY = "Oh go on then. I suppose you have proven yourself worthy."
        const val TO_ALEC = "You should speak to Alec the Guildmaster, he sorts out that kind of thing."

        /** His world spawn (npcs_infobox.toml), on the basement's level beside the barrier's east side. */
        val PONTS_AT = CoordGrid(1970, 8988, 1)
        /** The barrier's east (Ponts') side, as Ds2MythsGuildTest. */
        val PONTS_SIDE = CoordGrid(1969, 8986, 1)
    }
}
