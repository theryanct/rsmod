package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.vorkath.VorkathScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.playthrough.VorkathStrictRouteTest.Companion.climbIn
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player

/**
 * The boss Vorkath is for players who completed Dragon Slayer II (Vorkath.wiki:100, "After completing Dragon Slayer II,
 * players may fight Vorkath again, with increased stats and rewards"; Vorkath_Strategies.wiki:2), once the quest's
 * release is open: a quest visit crosses his crater (the keys to the forge, a destroyed key at 135) and his poke refuses
 * it by a line; his Attack can't be clicked asleep (the sleeping form has Poke only) and starts nothing. A completed
 * player wakes him, and with the release closed everyone does, as before. The quest's own Vorkath
 * (Ds2QuestVorkathTest) wakes by the quest's event, never by this poke.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class Ds2VorkathBossGateTest {
    /** The release flag as this test found it: put back afterwards, whether the flag ships on or off. */
    private var found = false

    @BeforeEach
    fun note() {
        found = DragonSlayerII.Ds2Release.open
    }

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = found
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`with the release open a quest visit's poke never wakes the boss, a completed player's does`() {
        PlaythroughMode.strict = true
        DragonSlayerII.Ds2Release.open = true
        var world: GameTestScope? = null
        with(VorkathStrictRouteTest) {
            runPlaythrough(
                playthrough(COOKS_ASSISTANT, CooksAssistant::class, VorkathMultiwayScript::class) {
                    // A quest visit past the quest's Vorkath (frem 30 on: the crater is the boss's own, asleep).
                    standAt(SAFE_LOGOUT, teleport = true)
                    setVarbit(QUEST, DragonSlayerII.KEYS)
                    setVarbit(FREM, Ds2Ungael.DEFEATED)
                    climbIn()
                    server("at 125, 130 and 135 (no dragon key) the poke and the Attack leave him asleep") { player ->
                        val scope = checkNotNull(world)
                        val npc = asleep(scope)
                        for ((state, frem) in VISITS) {
                            setVar(scope, player, QUEST, state)
                            setVar(scope, player, FREM, frem)
                            with(scope) { player.opNpc1(npc) }
                            val said = idleIn(scope, POKE_TICKS)
                            stillAsleep(npc, "a poke at $state")
                            check(said.any { Ds2Ungael.POKE_REFUSED in it }) { "a poke at $state: no refusal line; messages: $said" }
                            with(scope) { player.opNpc2(npc) }
                            idleIn(scope, POKE_TICKS)
                            stillAsleep(npc, "an Attack at $state")
                        }
                    }
                    setVarbit(QUEST, DS2_COMPLETE)
                    server("completed, the poke wakes him") { player -> wakes(checkNotNull(world), player) }
                }
            ) {
                world = this
            }
        }
    }

    @Test
    fun GameTestState.`with the release closed a quest visit's poke wakes the boss as before`() {
        PlaythroughMode.strict = true
        DragonSlayerII.Ds2Release.open = false
        var world: GameTestScope? = null
        with(VorkathStrictRouteTest) {
            runPlaythrough(
                playthrough(COOKS_ASSISTANT, CooksAssistant::class, VorkathMultiwayScript::class) {
                    standAt(SAFE_LOGOUT, teleport = true)
                    setVarbit(QUEST, DragonSlayerII.FORGE)
                    setVarbit(FREM, Ds2Ungael.PIECE)
                    climbIn()
                    server("closed, the poke wakes him") { player -> wakes(checkNotNull(world), player) }
                }
            ) {
                world = this
            }
        }
    }

    private fun wakes(scope: GameTestScope, player: Player) {
        val npc = VorkathStrictRouteTest.asleep(scope)
        val script = checkNotNull(VorkathScript.live) { "his script isn't running" }
        with(scope) { player.opNpc1(npc) }
        var t = 0
        while (script.fightOf(npc) == null && t++ < POKE_TICKS) scope.advance()
        checkNotNull(script.fightOf(npc)) { "the poke didn't wake him: shown ${npc.transmog?.internalName}" }
        check(npc.transmog == null) { "awake, he still shows ${npc.transmog?.internalName}" }
    }

    private fun stillAsleep(npc: Npc, what: String) {
        val script = checkNotNull(VorkathScript.live) { "his script isn't running" }
        check(script.fightOf(npc) == null) { "$what woke him" }
        check(npc.transmog?.internalName == VorkathScript.SLEEPING) { "$what: he shows ${npc.transmog?.internalName}" }
    }

    /** Advances [ticks] and returns the game messages sent meanwhile (a server step ticks itself, outside the runner's capture). */
    private fun idleIn(scope: GameTestScope, ticks: Int): List<String> {
        val said = mutableListOf<String>()
        repeat(ticks) {
            scope.advance()
            said += scope.client.filterIsInstance<MessageGame>().map { it.message }
        }
        return said
    }

    private fun GameTestState.setVar(scope: GameTestScope, player: Player, name: String, value: Int) {
        VarPlayerIntMapSetter.set(player, cacheTypes.varbits.values.first { it.internalName == name }, value)
    }

    private companion object {
        /** A quest visit's states, each with the ds2_frem it has there; 135 with no dragon key carried. */
        val VISITS = listOf(DragonSlayerII.KEYS to Ds2Ungael.DEFEATED, DragonSlayerII.FORGE to Ds2Ungael.PIECE, DragonSlayerII.KEY_FORGED to Ds2Ungael.OPENED_DOOR)
        /** Ticks for a poke to reach him and wake him. */
        const val POKE_TICKS = 8
    }
}
