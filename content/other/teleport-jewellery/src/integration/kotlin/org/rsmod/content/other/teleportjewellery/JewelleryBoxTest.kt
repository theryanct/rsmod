package org.rsmod.content.other.teleportjewellery

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid

/**
 * Construction P2a utilities (Wiki "Jewellery box"): every box variant's "Teleport Menu" is bound
 * and opens the real jewellery box interface, and each tier offers its own jewellery.
 */
@Execution(ExecutionMode.SAME_THREAD)
class JewelleryBoxTest {
    @Test
    fun GameTestState.`every jewellery box variant's Teleport Menu is bound`() =
        runGameTest(JewelleryBoxScript::class) {
            val problems = mutableListOf<String>()
            for (name in BOXES) {
                val box = loc(name)
                val variants = listOf(box.id) + box.multiLoc.map { it.toInt() and 0xFFFF }.filter { it != 0xFFFF }
                for (id in variants.distinct()) {
                    val type = cacheTypes.locs.types[id] ?: continue
                    val op = type.op.indexOfFirst { it.equals("Teleport Menu", ignoreCase = true) } + 1
                    if (op == 0) continue
                    if (!eventBus.contains(locOp(op), type.id.toLong())) problems += "${type.internalName} op$op"
                }
            }
            assertTrue(problems.isEmpty()) { "Unbound jewellery box Teleport Menu ops: $problems" }
        }

    /** The mounted glory's four destination ops and every amulet mount variant's op 1 are bound. */
    @Test
    fun GameTestState.`mounted glory and amulet mounts teleport`() =
        runGameTest(JewelleryBoxScript::class) {
            val problems = mutableListOf<String>()
            val glory = loc("poh_trophy_amuletofglory_4")
            for (op in 1..4) if (!eventBus.contains(locOp(op), glory.id.toLong())) problems += "glory op$op"
            for (name in MOUNT_VARIANTS) {
                if (!eventBus.contains(locOp(1), loc(name).id.toLong())) problems += "$name op1"
            }
            assertTrue(problems.isEmpty()) { "Unbound mount ops: $problems" }
        }

    class Deps @Inject constructor(val resume: ResumePauseButtonHandler)

    /**
     * Ryan's P2 (2026-12-06, RuneLite's teleport-menu plugins): Teleport Menu opens the real
     * poh_jewellery_box interface, runs its init clientscript (1685) with the box tier, and the
     * client's resume_pausebutton for the glory box's first button goes to Edgeville: cs2
     * poh_jewellery_box_activate resumes on poh_jewellery_box:universe, sub = the destination's
     * index over all 27 (Edgeville = 23).
     */
    @Test
    fun GameTestState.`an ornate jewellery box opens the real interface and teleports`() =
        runInjectedGameTest(Deps::class, null, JewelleryBoxScript::class) { deps ->
            allocZoneCollision(TILE)
            allocZoneCollision(EDGEVILLE)
            player.teleport(TILE)
            advance(ticks = 1)
            val box = placeMapLoc(TILE.translate(1, 0), loc("poh_jewellery_box_3"))
            client.clearOutgoing()
            player.opLoc2(box)
            val sent = mutableListOf<RunClientScript>()
            repeat(4) {
                advance(ticks = 1)
                sent += client.filterIsInstance<RunClientScript>()
            }
            val universe = component("poh_jewellery_box:universe")
            val open = player.ui.containsModal(cacheTypes.interfaces.getValue(universe.interfaceId))
            assertTrue(open) { "poh_jewellery_box should be open" }
            val init = sent.lastOrNull { it.id == BOX_INIT } ?: error("cs2 $BOX_INIT not sent: ${sent.map { it.id }}")
            assertTrue(init.values.first() == 3) { "init tier: ${init.values}" }
            client.queue(deps.resume, ResumePauseButton(CombinedId(universe.interfaceId, universe.component), EDGEVILLE_INDEX))
            advance(ticks = 8)
            assertTrue(player.coords.chebyshevDistance(EDGEVILLE) <= 3) { "glory Edgeville: at ${player.coords}" }
        }

    /** Wiki "Mythical cape (mounted)": the quest hall trophy's Teleport goes to the Myths' Guild (Dragon Slayer II completed). */
    @Test
    fun GameTestState.`the mounted mythical cape teleports to the myths' guild`() =
        runGameTest(MythicalCapeScript::class) {
            allocZoneCollision(TILE)
            allocZoneCollision(MythicalCapeScript.MYTHS_GUILD)
            completedDs2(cacheTypes.varbits)
            player.teleport(TILE)
            advance(ticks = 1)
            val type = loc("poh_trophy_mythical_cape")
            val op = type.op.indexOfFirst { it.equals("Teleport", ignoreCase = true) } + 1
            assertTrue(op in 1..5) { "poh_trophy_mythical_cape ops: ${type.op.toList()}" }
            val mount = placeMapLoc(TILE.translate(1, 0), type)
            when (op) {
                1 -> player.opLoc1(mount)
                2 -> player.opLoc2(mount)
                3 -> player.opLoc3(mount)
                4 -> player.opLoc4(mount)
                else -> player.opLoc5(mount)
            }
            advance(ticks = 8)
            val at = player.coords
            assertTrue(at.chebyshevDistance(MythicalCapeScript.MYTHS_GUILD) <= 3) { "mythical cape mount: at $at" }
        }

    /**
     * Dragon Slayer II completed: once its release is open the cape's teleports are only for those who completed it
     * (content/quests QuestEquipRequirements registers MythicalCapeGate; every module's tests boot that module).
     */
    private fun GameTestScope.completedDs2(varbits: VarBitTypeList) {
        VarPlayerIntMapSetter.set(player, varbits.values.first { it.internalName == DS2 }, DS2_COMPLETE)
    }

    private fun GameTestState.component(name: String) =
        cacheTypes.components.values.first { it.internalName == name }

    private fun GameTestState.loc(name: String): UnpackedLocType =
        cacheTypes.locs.types.values.first { it.internalName == name }

    private fun locOp(op: Int): Class<out LocEvents.Op> =
        when (op) {
            1 -> LocEvents.Op1::class.java
            2 -> LocEvents.Op2::class.java
            3 -> LocEvents.Op3::class.java
            4 -> LocEvents.Op4::class.java
            else -> LocEvents.Op5::class.java
        }

    private companion object {
        /** Dragon Slayer II's quest varbit and its completed state (DragonSlayerII.COMPLETE, content/quests). */
        const val DS2 = "ds2"
        const val DS2_COMPLETE = 215
        val BOXES = listOf("poh_jewellery_box_1", "poh_jewellery_box_2", "poh_jewellery_box_3")
        val MOUNT_VARIANTS =
            listOf(
                "poh_amulet_xeric_lookout",
                "poh_amulet_xeric_glade",
                "poh_amulet_xeric_inferno",
                "poh_amulet_xeric_heart",
                "poh_amulet_xeric_honour",
                "poh_amulet_dig_digsite",
                "poh_amulet_dig_fossil",
                "poh_amulet_dig_lithkren",
            )
        val TILE = CoordGrid(0, 50, 50, 10, 10)
        /** jewellery.tsv amulet_of_glory 1. */
        val EDGEVILLE = CoordGrid(3087, 3496, 0)
        const val BOX_INIT = 1685
        const val EDGEVILLE_INDEX = 23
    }
}
