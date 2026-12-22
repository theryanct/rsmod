package org.rsmod.content.quests.playthrough.spec

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.barrows.BarrowsScript
import org.rsmod.content.quests.hisfaithfulservants.HisFaithfulServants
import org.rsmod.content.quests.hisfaithfulservants.HisFaithfulServants.Companion.HIS_FAITHFUL_SERVANTS
import org.rsmod.content.quests.playthrough.CloseAt
import org.rsmod.content.quests.playthrough.PlaythroughBuilder
import org.rsmod.content.quests.playthrough.runPlaythrough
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

    /**
     * The hand-in cut at Quest Helper's two resume points, each with a logout after it: after the icon is given (the
     * Wiki's "given-the-icon", QH 6) and after he destroys it ("destroyed-the-icon", QH 8). Ours takes the icon and
     * completes only once the talk ends (the rule's `then`), so a cut leaves the player at 2 with the icon and no
     * reward, the talk is done again from the start, and the reward comes once.
     */
    @Test
    fun GameTestState.`a hand-in cut after the give or the destroy is done again, reward once`() {
        var world: GameTestScope? = null
        /** Exactly [count] of [obj] in the inventory (expectCarrying is "at least"). */
        fun PlaythroughBuilder.holdsExactly(obj: String, count: Int) =
            server("holds exactly $count x $obj") { p ->
                val type = world!!.objTypes.values.first { it.internalName == obj }
                val held = p.inv.count(type)
                check(held == count) { "holds $held x $obj, not $count" }
            }
        runPlaythrough(
            specPlaythrough("his_faithful_servants", HIS_FAITHFUL_SERVANTS, HisFaithfulServants::class) { spec ->
            forceState(HisFaithfulServants.STARTED)
            give("barrows_icon")
            for (pages in listOf(AFTER_GIVE, AFTER_DESTROY)) {
                talk("barrows_oldman", at = spec.npcAt("barrows_oldman"), closeAt = CloseAt.AfterPages(pages))
                relogHere()
                expectState(HisFaithfulServants.STARTED)
                expectCarrying("barrows_icon")
                expectNotCarrying("hfs_reward_lamp")
                expectNotCarrying("barrows_map")
            }
            talk("barrows_oldman", at = spec.npcAt("barrows_oldman"))
            expectComplete()
            expectNotCarrying("barrows_icon")
            holdsExactly("hfs_reward_lamp", 1)
            holdsExactly("barrows_map", 1)
            // After the quest he only says "Dig, dig, dig!" (focused 51126237449): no second reward.
            talk("barrows_oldman", at = spec.npcAt("barrows_oldman"))
            expectComplete()
            holdsExactly("hfs_reward_lamp", 1)
            holdsExactly("barrows_map", 1)
            }
        ) {
            world = this
        }
    }

    private companion object {
        const val INVENTORY_SLOTS = 28
        /** Pages into the hand-in: "Icon?", "Yes, I have it here.", "At last!", the give box, then "You did it!". */
        const val AFTER_GIVE = 4
        /** ... the destroy box, "It's all little bits now.", "What? But why?", then "Yes! Needed it for him...". */
        const val AFTER_DESTROY = 8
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
