package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael

/**
 * The Wiki's gate on Ungael (Vorkath/Strategies: "Completion of Dragon Slayer II for access to Ungael"), Ds2Ungael's,
 * once the quest's release is open: Torfinn's trip and the crater's ice chunks refuse a player who hasn't completed the
 * quest, by a line, never silence (Torfinn's own Wiki line from before the quest; the chunks' is authored). The quest's
 * own visit goes (Brundt's word through the forge: the quest's Vorkath, then the laboratory past him; a lost item fetched
 * again, Ds2LostKeyItemsTest), a completed player
 * goes, and the way back is never refused. With the release closed everyone goes, as before.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class Ds2UngaelGateTest {
    /** The release flag as this test found it (read before @BeforeEach): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`with the release open torfinn refuses a player who has not completed the quest, and takes one who has`() {
        PlaythroughMode.strict = true
        DragonSlayerII.Ds2Release.open = true
        with(VorkathStrictRouteTest) {
            runPlaythrough(
                playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                    standAt(RELLEKKA, teleport = true)
                    worldNpc(TORFINN, TORFINN_AT)
                    // Never started; the key remade and still owned (135); past the Ancient Doors (140), before the fleet:
                    // refused. The forge (130) and a destroyed key at 135 go (Ds2LostKeyItemsTest).
                    for ((quest, frem) in listOf(0 to 0, DragonSlayerII.KEY_FORGED to Ds2Ungael.OPENED_DOOR, DragonSlayerII.DOORS_OPEN to Ds2Ungael.OPENED_DOOR)) {
                        setVarbit(QUEST, quest)
                        setVarbit(FREM, frem)
                        if (quest == DragonSlayerII.KEY_FORGED) give("dragonkin_key")
                        talk(TORFINN, at = TORFINN_AT)
                        expectHeard(TORFINN_BEFORE)
                        expectNotHeard(OFFER)
                        expectNear(RELLEKKA, radius = 2)
                    }
                    setVarbit(QUEST, DS2_COMPLETE)
                    toUngael()
                    expectNear(UNGAEL, radius = 2, walkable = true)
                }
            )
        }
    }

    @Test
    fun GameTestState.`with the release open the chunks refuse a player who has not completed the quest, the way back never`() {
        PlaythroughMode.strict = true
        DragonSlayerII.Ds2Release.open = true
        with(VorkathStrictRouteTest) {
            runPlaythrough(
                playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                    // On Ungael from before the gate (sailed while the release was closed).
                    standAt(SAFE_LOGOUT, teleport = true)
                    setVarbit(QUEST, 0)
                    setVarbit(FREM, 0)
                    locOp(CHUNKS, "Climb-over", near = CHUNKS_AT, radius = 0)
                    expectMessage(Ds2Ungael.CRATER_GATED)
                    expectNear(SAFE_LOGOUT, radius = 1)
                    // The way back: the boat on Ungael's shore takes them to Rellekka.
                    locOp(BOAT, "Travel", near = BOAT_AT, radius = 2)
                    expectNear(RELLEKKA, radius = 2, walkable = true)
                }
            )
        }
    }

    @Test
    fun GameTestState.`with the release open the quest's laboratory visit and a completed player climb in`() {
        PlaythroughMode.strict = true
        DragonSlayerII.Ds2Release.open = true
        with(VorkathStrictRouteTest) {
            runPlaythrough(
                playthrough(COOKS_ASSISTANT, CooksAssistant::class, VorkathMultiwayScript::class) {
                    // Past the quest's Vorkath, at the keys: the way north to the laboratory is through his crater.
                    standAt(SAFE_LOGOUT, teleport = true)
                    setVarbit(QUEST, DragonSlayerII.KEYS)
                    setVarbit(FREM, Ds2Ungael.DEFEATED)
                    climbIn()
                    locOp(CHUNKS, "Climb-over", near = CHUNKS_AT, radius = 0)
                    expectNear(SAFE_LOGOUT, radius = 0, walkable = true)
                    // The arena's inside check (bosses BossArenas.INSIDE_CHECK_TICKS, 4) sees the crater empty and resets
                    // him: straight back in, the first visit's Vorkath was still out (probe 52145042415, "Vorkath is
                    // already out.").
                    idle(ARENA_RESET_TICKS)
                    setVarbit(QUEST, DS2_COMPLETE)
                    climbIn()
                }
            )
        }
    }

    @Test
    fun GameTestState.`with the release closed everyone sails and climbs in as before`() {
        PlaythroughMode.strict = true
        DragonSlayerII.Ds2Release.open = false
        with(VorkathStrictRouteTest) {
            runPlaythrough(
                playthrough(COOKS_ASSISTANT, CooksAssistant::class, VorkathMultiwayScript::class) {
                    standAt(RELLEKKA, teleport = true)
                    setVarbit(QUEST, 0)
                    setVarbit(FREM, 0)
                    toUngael()
                    climbIn()
                }
            )
        }
    }

    private companion object {
        /** Transcript:Torfinn, "Before The Fremennik Trials" (a fresh player hasn't done them). */
        const val TORFINN_BEFORE = "Watch yourself, outerlander."
        /** specs/vorkath.toml: the docks' Talk-to offer. */
        const val OFFER = "I can sail you to Ungael, if you want to face the dragon there."
        /** Two of the arena's 4-tick inside checks (internal to content/bosses), for the empty crater's reset. */
        const val ARENA_RESET_TICKS = 9
    }
}
