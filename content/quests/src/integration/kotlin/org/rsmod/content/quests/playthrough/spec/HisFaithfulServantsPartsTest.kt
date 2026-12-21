package org.rsmod.content.quests.playthrough.spec

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.barrows.BarrowsScript
import org.rsmod.content.quests.hisfaithfulservants.HisFaithfulServants
import org.rsmod.content.quests.hisfaithfulservants.HisFaithfulServants.Companion.HIS_FAITHFUL_SERVANTS
import org.rsmod.content.quests.playthrough.PlaythroughBuilder
import org.rsmod.map.CoordGrid

/**
 * His Faithful Servants' parts (spec his_faithful_servants.toml): the start refused without Priest in
 * Peril, and the strange icon in the Barrows chest only with all six brothers dead, only while the
 * miniquest is on, and only with room for it (Wiki: not dropped on the floor).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HisFaithfulServantsPartsTest {
    @Test
    fun GameTestState.`the strange old man won't start it without priest in peril`() =
        runSpecPlaythrough("his_faithful_servants", HIS_FAITHFUL_SERVANTS, HisFaithfulServants::class) { spec ->
            npcOp("barrows_oldman", "Talk-to", at = spec.npcAt("barrows_oldman"), expectDialogue = false)
            expectState(0)
            expectMessage("You don't meet the requirements to start His Faithful Servants.")
        }

    @Test
    fun GameTestState.`the chest gives the icon with all six brothers dead`() =
        runSpecPlaythrough("his_faithful_servants", HIS_FAITHFUL_SERVANTS, HisFaithfulServants::class, BarrowsScript::class) { _ ->
            forceState(2)
            hfsSearchChest(HFS_BROTHERS)
            expectCarrying("barrows_icon")
        }

    @Test
    fun GameTestState.`a chest searched with a brother alive has no icon`() =
        runSpecPlaythrough("his_faithful_servants", HIS_FAITHFUL_SERVANTS, HisFaithfulServants::class, BarrowsScript::class) { _ ->
            forceState(2)
            hfsSearchChest(HFS_BROTHERS.drop(1))
            expectNotCarrying("barrows_icon")
        }

    @Test
    fun GameTestState.`a chest searched before the miniquest has no icon`() =
        runSpecPlaythrough("his_faithful_servants", HIS_FAITHFUL_SERVANTS, HisFaithfulServants::class, BarrowsScript::class) { _ ->
            hfsSearchChest(HFS_BROTHERS)
            expectNotCarrying("barrows_icon")
        }

    @Test
    fun GameTestState.`a full inventory gets no icon`() =
        runSpecPlaythrough("his_faithful_servants", HIS_FAITHFUL_SERVANTS, HisFaithfulServants::class, BarrowsScript::class) { _ ->
            forceState(2)
            give("coins", 1)
            give("bones", INVENTORY_SLOTS - 1)
            hfsSearchChest(HFS_BROTHERS)
            expectNotCarrying("barrows_icon")
        }

    private companion object {
        const val INVENTORY_SLOTS = 28
    }
}

internal val HFS_BROTHERS = listOf("ahrim", "dharok", "guthan", "karil", "torag", "verac")

private val HFS_CHEST = CoordGrid(3551, 9695, 0) // QH searchChest
private val HFS_BY_CHEST = CoordGrid(3548, 9695, 0) // the chest room floor, west of the chest
private const val HFS_MAX_POTENTIAL = 1012

/** The chest room with [brothers] killed this run and full reward potential: the open chest, searched. */
internal fun PlaythroughBuilder.hfsSearchChest(brothers: List<String>) {
    standAt(HFS_BY_CHEST, teleport = true)
    for (name in brothers) setVarbit("barrows_killed_$name", 1)
    setVarbit("barrows_killed_monster", HFS_MAX_POTENTIAL)
    setVarbit("barrows_chest_open", 1)
    placeLoc("barrows_stone_chest_open", HFS_CHEST)
    locOp("barrows_stone_chest_open", "Search", near = HFS_CHEST, radius = 1)
}
