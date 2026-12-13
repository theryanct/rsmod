package org.rsmod.content.generic.npcs.townsfolk.test

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.game.outgoing.interfaces.IfSetText
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.player.ui.ifCloseModals
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.npcs.townsfolk.TownsfolkScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid

/**
 * Townsfolk specifics: the Talk-to that depends on the spawn (Transcript:Man's Varrock inn and
 * Falador house men) or is one message (Darkfrost and Burthorpe guards), and GenericPerson's D2
 * option text. advance() clears the captured packets every tick, so every read polls inside
 * advanceUntil.
 */
class TownsfolkSpecificsTest {
    class Deps
    @Inject
    constructor(val npcTypes: NpcTypeList, val resume: ResumePauseButtonHandler)

    @Test
    fun GameTestState.`an inn-floor varrock man is drunk and a street one is a plain man`() =
        runInjectedGameTest(Deps::class, null, TownsfolkScript::class) { deps ->
            // Blue Moon Inn 1st floor (Man.wiki LocLine 3231,3395): Transcript:Man L153.
            talkTo(deps, "varrock_man1", CoordGrid(3231, 3395, 1))
            assertHeard("Hello.")
            continueChat(deps, components.chat_right_pbutton)
            assertHeard("... whassup?")
            player.ifCloseModals(eventBus)
            // A street spawn (Man.wiki LocLine 3194,3396): the standard opener, Transcript:Man L6.
            talkTo(deps, "varrock_man1", CoordGrid(3194, 3396, 0))
            assertHeard("Hello, how's it going?")
        }

    @Test
    fun GameTestState.`the falador pink-cap man gives his own directions`() =
        runInjectedGameTest(Deps::class, null, TownsfolkScript::class) { deps ->
            // Man.wiki LocLine 3047,3365, just south of the Party Room: Transcript:Man L144-145.
            talkTo(deps, "falador_man3", CoordGrid(3047, 3365, 0))
            assertHeard("Hello.")
            continueChat(deps, components.chat_right_pbutton)
            assertHeardPart("What brings you to this end of town?")
        }

    @Test
    fun GameTestState.`the darkfrost and burthorpe guards answer with their one message`() =
        runInjectedGameTest(Deps::class, null, TownsfolkScript::class) { deps ->
            talkTo(deps, "huey_lobby_guard", CoordGrid(0, 50, 50, 20, 20))
            assertHeard("The guard stares at you suspiciously.")
            player.ifCloseModals(eventBus)
            talkTo(deps, "death_guard1", CoordGrid(0, 50, 50, 30, 20))
            val want = "The guard won't talk whilst on duty."
            advanceUntil(
                { client.filterIsInstance<MessageGame>().any { it.message == want } },
                timeoutTicks = 10,
            ) {
                "Burthorpe guard: no game message '$want'"
            }
        }

    @Test
    fun GameTestState.`a plain man offers the wiki's d2 trade option`() =
        runInjectedGameTest(Deps::class, null, TownsfolkScript::class) { deps ->
            talkTo(deps, "varrock_man1", CoordGrid(3194, 3396, 0))
            assertHeard("Hello, how's it going?")
            // After the opener: the 1/128 flyer roll (1 = no flyer), then the pool pick (2 = D2).
            random.next = 1
            random.next = 2
            continueChat(deps, components.chat_right_pbutton)
            assertHeard("How can I help you?")
            continueChat(deps, components.chat_left_pbutton)
            var labels: List<String>? = null
            advanceUntil(
                {
                    val menu =
                        client.filterIsInstance<RunClientScript>().lastOrNull {
                            it.id == CHATBOX_MULTI_SCRIPT
                        }
                    labels = (menu?.values?.getOrNull(1) as? String)?.split('|')
                    labels != null
                },
                timeoutTicks = 10,
            ) {
                "D2: no option menu"
            }
            assertTrue(labels!!.contains("Do you want to trade?")) { "D2 options: $labels" }
            assertFalse(labels!!.contains("Do you wish to trade?")) { "D2 options: $labels" }
        }

    private val heard = mutableListOf<String>()

    private fun GameTestScope.talkTo(deps: Deps, name: String, at: CoordGrid): Npc {
        val type = deps.npcTypes.values.first { it.internalName == name }
        val stand = at.translateX(-1)
        allocZoneCollision(at)
        allocZoneCollision(stand)
        val npc = spawnNpc(at, type) { mode = NpcMode.None }
        player.teleport(stand)
        heard.clear()
        player.opNpc1(npc)
        return npc
    }

    private fun GameTestScope.continueChat(deps: Deps, button: ComponentType) {
        heard.clear()
        val id = CombinedId(button.interfaceId, button.component)
        client.queue(deps.resume, ResumePauseButton(id, -1))
    }

    private fun GameTestScope.assertHeard(line: String) =
        pollHeard(line) { text -> text == line }

    private fun GameTestScope.assertHeardPart(part: String) =
        pollHeard(part) { text -> part in text }

    private fun GameTestScope.pollHeard(want: String, match: (String) -> Boolean) {
        advanceUntil(
            {
                heard += client.filterIsInstance<IfSetText>().map { it.text.replace("<br>", " ") }
                heard.any(match)
            },
            timeoutTicks = 10,
        ) {
            "never shown '$want'; shown: $heard"
        }
    }

    private companion object {
        const val CHATBOX_MULTI_SCRIPT = 58
    }
}
