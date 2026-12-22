package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.player.events.PlayEmote
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.content.quests.lunardiplomacy.LunarHooks
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid

/**
 * Lunar Diplomacy's Mimic trial (LunarMimicTrial through [LunarHooks]): talk the Ethereal Mimic
 * into it, click him, copy his emote; he teleports after each correct one and after five sends you
 * back to the centre. The emote tab (EmotesScript) is not on this module's classpath, so an emote
 * is published as the tab does it: [PlayEmote] with the emote's seq.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LunarMimicPlaythroughTest {

    @Test
    fun GameTestState.`copy the mimic's five emotes and go back to the centre`() =
        runPlaythrough(
            playthrough(LD, LunarDiplomacy::class, LunarDreamTestScript::class) {
                expectLoginRelocation(
                    1720..1845,
                    5050..5120,
                    WAKE,
                    "Wiki: logging out wakes you",
                    level = 2,
                )
                forceState(LunarHooks.TRIALS)
                // Onto his island as a player gets there: the centre's spring platform (LunarHooks lands the player on a
                // free tile beside the island's platform). A teleport to ISLAND put strict play on a walled-in tile
                // (B4 strict 50774040529, step 4; probe/lunarmimic-landing 50792746102 walked this way to him).
                standAt(CENTRE_SIDE, teleport = true)
                locOp("quest_lunar_spring_music_multi", "Step-on", near = CENTRE_PLATFORM, radius = 1)
                expectNear(ISLAND, radius = 2)
                // His first spot: 1 (Cry).
                pinRandom(1)
                talk(
                    MIMIC,
                    at = HOME,
                    options = listOf("Suppose I may as well have a go."),
                    scripted = true,
                )
                expectVarbit("lunar_emote_canmimic", 1)
                expectVarbit("lunar_emote_loc", 1)
                expectNpc(MIMIC, near = spot(1), radius = 1)

                // A wrong emote: "NO no no!", nothing gained.
                emote("wave", seqs.emote_wave)
                pauseButton("chat_left:continue", -1)
                expectVarbit("lunar_emote_prog", 0)

                // Spots 1 (Cry) -> 2 (Bow) -> 4 (Wave) -> 3 (Dance) -> 5 (Think): each roll is
                // 1..4 over the other four spots.
                copy(1, seqs.emote_cry, roll = 1, prog = 1)
                expectNpc(MIMIC, near = spot(2), radius = 1)
                copy(2, seqs.emote_bow_loop, roll = 3, prog = 2)
                copy(4, seqs.emote_wave, roll = 3, prog = 3)
                copy(3, seqs.emote_dance, roll = 4, prog = 4)
                expectVarbit("lunar_emote_loc", 5)

                // The fifth: the lesson, then "Ok, back you go!".
                npcOp(MIMIC, "Talk-to", at = spot(5), expectDialogue = false, scripted = true)
                emote("think", seqs.emote_think)
                pauseButton("chat_left:continue", -1)
                pauseButton("chat_left:continue", -1)
                pauseButton("chat_right:continue", -1)
                pauseButton("chat_left:continue", -1)
                expectVarbit("lunar_emote_prog", 5)
                expectVarbit("lunar_emote_canmimic", 0)
                expectVarbit("lunar_spoken_centre", 1)
                expectNear(CENTRE_PLATFORM, radius = 2, walkable = true)
            }
        )

    /** Clicks him at [loc]'s spot and copies [seq]; the next spot is rolled from [roll]. */
    private fun PlaythroughBuilder.copy(loc: Int, seq: SeqType, roll: Int, prog: Int) {
        npcOp(MIMIC, "Talk-to", at = spot(loc), expectDialogue = false, scripted = true)
        pinRandom(roll)
        emote("for spot $loc", seq)
        pauseButton("chat_left:continue", -1)
        expectVarbit("lunar_emote_prog", prog)
    }

    private fun PlaythroughBuilder.emote(name: String, seq: SeqType) {
        server("emote $name") { player -> LunarDreamTestScript.bus.publish(PlayEmote(player, seq)) }
    }

    private companion object {

        val LD = LunarDreamTestScript.LD
        const val MIMIC = "lunar_moon_dream_music_game_man"
        val WAKE = CoordGrid(2074, 3911, 0)
        val HOME = CoordGrid(1770, 5070, 2)
        val ISLAND = CoordGrid(1774, 5069, 2) // beside the island's spring platform
        val CENTRE_SIDE = CoordGrid(1764, 5080, 2) // off the centre's Mimic platform
        val CENTRE_PLATFORM = CoordGrid(1765, 5079, 2)

        /** Quest Helper's MimicChallenge points per lunar_emote_loc. */
        fun spot(loc: Int): CoordGrid =
            when (loc) {
                1 -> CoordGrid(1769, 5058, 2)
                2 -> CoordGrid(1770, 5063, 2)
                3 -> CoordGrid(1772, 5070, 2)
                4 -> CoordGrid(1767, 5061, 2)
                else -> CoordGrid(1772, 5070, 2)
            }
    }
}
