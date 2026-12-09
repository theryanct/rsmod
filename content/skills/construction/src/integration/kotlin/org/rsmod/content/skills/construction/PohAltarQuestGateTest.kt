package org.rsmod.content.skills.construction

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/**
 * Quest unlock gates on the POH spellbook altars (Ryan 12-08: every quest unlock is locked until the
 * quest is done; unlock_probes.py listed these as never refused in a test). Table-driven: each row is
 * one altar op that switches to a quest-unlocked spellbook. Before the quest: refused with the
 * authored line and the book is unchanged. With the quest done: the book switches.
 *
 * Desert Treasure's Ancients row lands with skilling's quest-unlock gates (b221).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohAltarQuestGateTest {
    private class Row(
        val name: String,
        val loc: String,
        /** Loc op label (case-insensitive), or null for op 1 (PohFurniture binds single altars' Venerate there). */
        val op: String?,
        val questVarbit: String,
        val complete: Int,
        val book: Int,
        val refusal: String,
    )

    private val rows =
        listOf(
            Row(
                "lunar altar",
                "poh_altar_lunar",
                null,
                "lunar_quest_main",
                LUNAR_DIPLOMACY_COMPLETE,
                LUNARS,
                "You need to complete Lunar Diplomacy to use the Lunar spellbook.",
            ),
            Row(
                "occult altar, Lunar",
                "poh_altar_occult_standard",
                "Lunar",
                "lunar_quest_main",
                LUNAR_DIPLOMACY_COMPLETE,
                LUNARS,
                "You need to complete Lunar Diplomacy to use the Lunar spellbook.",
            ),
        )

    @Test
    fun GameTestState.`quest-unlocked spellbook altars refuse before the quest and switch after`() {
        for (row in rows) {
            runGameTest(PohFurniture::class) {
                allocZoneCollision(TILE)
                player.teleport(TILE)
                advance(ticks = 1)
                val type = loc(row.loc)
                val opIndex = row.op?.let { label -> type.op.indexOfFirst { it?.equals(label, ignoreCase = true) == true } + 1 } ?: 1
                check(opIndex in 1..5) { "${row.name}: ${row.loc} has no '${row.op}' op (ops ${type.op.toList()})" }
                val quest = varbit(row.questVarbit)
                val altar = placeMapLoc(TILE.translate(1, 0), type)

                player.setVarBit(quest, row.complete - 1)
                println("DIAG ${row.name}: opIndex=$opIndex ops=${type.op.toList()} quest=${quest.internalName} base=${quest.baseVar.internalName} bits=${quest.lsb}..${quest.msb} set=${player.vars[quest]} player=${player.coords} altar=${altar.coords} book=${player.vars[varbits.spellbook]}")
                op(opIndex, altar)
                advance(ticks = 6)
                println("DIAG ${row.name} packets: " + client.outgoingMessages.map { it::class.simpleName + (if (it is net.rsprot.protocol.game.outgoing.misc.player.MessageGame) "(" + it.message + ")" else "") })
                println("DIAG ${row.name} after locked op: player=${player.coords} book=${player.vars[varbits.spellbook]} msgs=${client.mapOf(net.rsprot.protocol.game.outgoing.misc.player.MessageGame::message)}")
                player.setVarBit(quest, row.complete)
                op(opIndex, altar)
                println("DIAG ${row.name} after open op: book=${player.vars[varbits.spellbook]} msgs=${client.mapOf(net.rsprot.protocol.game.outgoing.misc.player.MessageGame::message)}")
                player.setVarBit(quest, row.complete - 1)
                player.setVarBit(varbits.spellbook, STANDARD)
                // Book first: if it switched, the site is not gated in practice (a real bug, not a test gap).
                assertEquals(STANDARD, player.vars[varbits.spellbook], "${row.name}: book switched before the quest (op $opIndex)")
                assertMessageSent(row.refusal)

                player.setVarBit(quest, row.complete)
                op(opIndex, altar)
                assertEquals(row.book, player.vars[varbits.spellbook], "${row.name}: book not switched after the quest")
            }
        }
    }

    private fun GameTestScope.op(index: Int, altar: org.rsmod.game.loc.BoundLocInfo) {
        when (index) {
            1 -> player.opLoc1(altar)
            2 -> player.opLoc2(altar)
            3 -> player.opLoc3(altar)
            4 -> player.opLoc4(altar)
            else -> player.opLoc5(altar)
        }
        advance(ticks = 4)
    }

    private fun GameTestState.loc(name: String): UnpackedLocType =
        cacheTypes.locs.types.values.first { it.internalName == name }

    private fun GameTestState.varbit(name: String) = cacheTypes.varbits.types.values.first { it.internalName == name }

    private companion object {
        const val STANDARD = 0
        const val LUNARS = 2
        /** PohFurniture's LUNAR_DIPLOMACY_COMPLETE (cache end state of lunar_quest_main). */
        const val LUNAR_DIPLOMACY_COMPLETE = 190
        val TILE = CoordGrid(0, 50, 50, 10, 10)
    }
}
