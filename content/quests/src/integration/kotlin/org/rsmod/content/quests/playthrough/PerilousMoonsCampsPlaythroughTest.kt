package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons chapter 5, the camps (10 -> 12), strict, on the real map: the building-supplies crate by Jessamine
 * (placed by PmBuild at Quest Helper's tile) gives three building supplies, a hammer and a saw; supplies lost, or one
 * banked, are taken again only up to the camps still open; each camp counts the moment its supplies are used on its
 * stove, a relog straight after included; the third is 12, in each of three orders, with no supplies left. Outside
 * the task the crate gives nothing, the stoves take nothing, and the caverns' gathering works as now; at the task,
 * before a cavern's camp, it refuses with the Wiki's line.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsCampsPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    @Test
    fun GameTestState.`perilous moons the camps in each of three orders, lossproof, counted at once`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                for (order in ORDERS) {
                    forceState(PerilousMoons.CAMPS)
                    for (camp in CAMPS) setVarbit(camp.varbit, 0)
                    server("no supplies, tools or banked supplies left from before") { clear(it) }
                    takeFromCrate()
                    server("three supplies, a hammer and a saw") { check(it, inv = 3, bank = 0, tools = true) }
                    // Lost one: taken again, up to three.
                    server("one supply lost") { remove(it, 1) }
                    takeFromCrate()
                    server("three again") { check(it, inv = 3, bank = 0, tools = true) }
                    // One banked: the crate gives none more (two carried and one banked are the three camps).
                    server("one supply banked") { bankOne(it) }
                    takeFromCrate()
                    server("still three in all") { check(it, inv = 2, bank = 1, tools = true) }
                    server("the banked one back") { unbankOne(it) }
                    for ((i, camp) in order.withIndex()) {
                        standAt(camp.stand, teleport = true)
                        useOnLoc(SUPPLIES, STOVE, near = camp.stove)
                        expectVarbit(camp.varbit, 1)
                        // Counted at once: a logout straight after the first camp keeps it.
                        if (i == 0) {
                            relogHere()
                            expectVarbit(camp.varbit, 1)
                            expectState(PerilousMoons.CAMPS)
                        }
                    }
                    expectState(PerilousMoons.CAMPS_BUILT)
                    server("no supplies left") { check(it, inv = 0, bank = 0, tools = true) }
                    relogHere()
                    expectState(PerilousMoons.CAMPS_BUILT)
                    takeFromCrate()
                    server("the crate gives nothing at 12") { check(it, inv = 0, bank = 0, tools = true) }
                }
                // The builders in the antechamber thank the player for the camps.
                worldNpc("pmoon_digsite_workers_noplank", BUILDERS)
                talk("pmoon_digsite_workers_noplank_vis", at = BUILDERS)
                expectState(PerilousMoons.CAMPS_BUILT)
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons outside the camps' task nothing changes, at it the caverns wait for their camp`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                // Stage 0: the crate gives nothing, a supply on a stove counts nothing, the stream's bream is caught.
                takeFromCrate()
                server("nothing from the crate at 0") { check(it, inv = 0, bank = 0, tools = false) }
                give(SUPPLIES)
                standAt(STREAM.stand, teleport = true)
                useOnLoc(SUPPLIES, STOVE, near = STREAM.stove)
                expectVarbit(STREAM.varbit, 0)
                expectCarrying(SUPPLIES)
                give("big_net")
                standAt(STREAM_FISHING.translate(-1, 0), teleport = true)
                locOp("river_fishing_spot", "Fish", near = STREAM_FISHING)
                expectCarrying("bream_fish_raw")
                expectState(0)
                // At 10, before the Streambound's camp: the Wiki's refusal, no bream.
                server("no bream yet") { remove(it, 0, bream = true) }
                forceState(PerilousMoons.CAMPS)
                locOp("river_fishing_spot", "Fish", near = STREAM_FISHING, expectDialogue = true)
                expectNotCarrying("bream_fish_raw")
                expectState(PerilousMoons.CAMPS)
            }
        )
    }

    private fun PlaythroughBuilder.takeFromCrate() {
        standAt(CRATE.translate(0, -1), teleport = true)
        locOp(CRATE_LOC, "Take-from", near = CRATE, radius = 0, expectDialogue = true)
    }

    private fun GameTestState.objType(name: String) = cacheTypes.objs.getValue(PlaythroughNames.obj(name))

    private fun GameTestState.bankOf(player: Player) = player.invMap.getOrPut(cacheTypes.invs[invs.bank])

    private fun GameTestState.clear(player: Player) {
        val ids = listOf(SUPPLIES, "hammer", "poh_saw").map { objType(it).id }.toSet()
        for (inv in listOf(player.inv, bankOf(player))) {
            for (slot in inv.objs.indices) if (inv.objs[slot]?.id in ids) inv[slot] = null
        }
    }

    private fun GameTestState.remove(player: Player, count: Int, bream: Boolean = false) {
        val id = objType(if (bream) "bream_fish_raw" else SUPPLIES).id
        var left = if (bream) Int.MAX_VALUE else count
        for (slot in player.inv.objs.indices) {
            if (left == 0) break
            if (player.inv.objs[slot]?.id == id) {
                player.inv[slot] = null
                left--
            }
        }
    }

    private fun GameTestState.bankOne(player: Player) {
        remove(player, 1)
        val bank = bankOf(player)
        val free = bank.objs.indexOfFirst { it == null }
        bank[free] = InvObj(objType(SUPPLIES), 1)
    }

    private fun GameTestState.unbankOne(player: Player) {
        val bank = bankOf(player)
        val id = objType(SUPPLIES).id
        val slot = bank.objs.indexOfFirst { it?.id == id }
        bank[slot] = null
        val free = player.inv.objs.indexOfFirst { it == null }
        player.inv[free] = InvObj(objType(SUPPLIES), 1)
    }

    private fun GameTestState.check(player: Player, inv: Int, bank: Int, tools: Boolean) {
        val supplies = objType(SUPPLIES)
        val carried = player.inv.count(supplies)
        val banked = bankOf(player).count(supplies)
        check(carried == inv && banked == bank) { "supplies carried $carried (want $inv), banked $banked (want $bank)" }
        val hammer = player.inv.count(objType("hammer")) > 0
        val saw = player.inv.count(objType("poh_saw")) > 0
        check(hammer == tools && saw == tools) { "hammer $hammer saw $saw (want $tools)" }
    }

    /** A camp: its varbit, its stove (the cache map's pmoon_range) and a tile beside it. */
    private data class Camp(val varbit: String, val stove: CoordGrid, val stand: CoordGrid)

    private companion object {
        const val SUPPLIES = "pmoon_camp_supplies"
        const val STOVE = "pmoon_range"
        const val CRATE_LOC = "pmoon_camp_supplies_3"

        /** PmBuild's crate: Quest Helper's takeBuildingSupplies tile. */
        val CRATE = CoordGrid(1436, 9637, 1)
        val STREAM_FISHING = CoordGrid(1521, 9689, 0)

        /** The quests' npcs.toml spawn. */
        val BUILDERS = CoordGrid(1433, 9637, 1)

        val PRISON = Camp("pmoon_camp_1", CoordGrid(1349, 9580, 0), CoordGrid(1349, 9582, 0))
        val EARTH = Camp("pmoon_camp_2", CoordGrid(1374, 9710, 0), CoordGrid(1375, 9709, 0))
        // The Streambound camp's landing (MoonsOfPerilScript.STREAMBOUND_CAMP, where a Moon's kill puts a player).
        val STREAM = Camp("pmoon_camp_3", CoordGrid(1510, 9693, 0), CoordGrid(1512, 9692, 0))
        val CAMPS = listOf(PRISON, EARTH, STREAM)

        /** Three orders, each camp first once and last once. */
        val ORDERS = listOf(listOf(PRISON, EARTH, STREAM), listOf(STREAM, PRISON, EARTH), listOf(EARTH, STREAM, PRISON))
    }
}
