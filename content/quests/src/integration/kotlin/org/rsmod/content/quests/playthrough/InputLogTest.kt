package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.incoming.buttons.If3Button
import net.rsprot.protocol.game.incoming.buttons.IfSubOp
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.player.output.InputLog
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.teleportjewellery.TeleportJewelleryScript
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.util.UncheckedType

/**
 * input.log (Ryan 2026-11-29): every gameplay packet gives exactly ONE `INPUT tag=...` line,
 * tagged by what handling hit. Real packets through the real handlers.
 */
@OptIn(UncheckedType::class)
@Execution(ExecutionMode.SAME_THREAD)
class InputLogTest {
    @Test
    fun GameTestState.`each gameplay packet logs exactly one tagged input line`() {
        resetQuestTalk()
        // HeldOpScript is the inventory click bridge (If3Button/IfSubOp on inv_items -> held ops).
        val scripts = arrayOf(TeleportJewelleryScript::class, HeldOpScript::class)
        runInjectedGameTest(PlaythroughDeps::class, null, *scripts) { deps ->
            val lines = ArrayList<String>()
            InputLog.sink = { lines += it }
            try {
                // A resume with no dialog open: UNHANDLED.
                expectOne(lines, "UNHANDLED", "ResumePauseButton") {
                    val chat = PlaythroughNames.component("chatbox:chatmodal")
                    client.queue(
                        deps.resumePauseButton,
                        ResumePauseButton(CombinedId(chat ushr 16, chat and 0xFFFF), 0),
                    )
                }
                // A click on a component of an interface that isn't open: UNHANDLED.
                expectOne(lines, "UNHANDLED", "If3Button") {
                    val packed = PlaythroughNames.component("questjournal:close")
                    client.queue(
                        deps.if3Button,
                        If3Button(
                            CombinedId(packed ushr 16, packed and 0xFFFF),
                            -1,
                            obj = -1,
                            op = 1,
                        ),
                    )
                }
                // Inventory Rub > Burthorpe on a games necklace: handled, OK.
                expectOne(lines, "OK", "IfSubOp") {
                    player.ifOpenOverlay(interfaces.inventory, components.toplevel_target_side3)
                    val necklace = PlaythroughNames.obj("necklace_of_minigames_8")
                    player.inv[0] = InvObj(necklace, 1)
                    val packed = PlaythroughNames.component("inventory:items")
                    client.queue(
                        deps.ifSubOp,
                        IfSubOp(
                            combinedId = CombinedId(packed ushr 16, packed and 0xFFFF),
                            sub = 0,
                            obj = necklace,
                            op = 6,
                            subop = 0,
                        ),
                    )
                }
            } finally {
                InputLog.sink = null
            }
        }
    }

    private fun GameTestScope.expectOne(
        lines: MutableList<String>,
        tag: String,
        packet: String,
        send: GameTestScope.() -> Unit,
    ) {
        lines.clear()
        send()
        advance(ticks = 6)
        val mine = lines.filter { " packet=$packet " in it }
        assertEquals(1, mine.size, "expected one INPUT line for $packet, got: $lines")
        val line = mine.single()
        assertEquals(true, line.startsWith("INPUT tag=$tag "), "wrong tag: $line")
    }
}
