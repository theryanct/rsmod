package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.vampyreslayer.VampyreSlayer
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj

/** Count Draynor's own rules, by his OSRS Wiki page: garlic, healing 1 every 5 ticks, and the stake and hammer. */
@Execution(ExecutionMode.SAME_THREAD)
class CountDraynorFightTest {
    @Test
    fun GameTestState.`garlic weakens him as soon as he is attacked`() = withHim { count ->
        give("garlic")
        val heard = ArrayList<String>()
        tick(heard, 5)
        assertEquals(listOf(30, 25, 30, 35), levels(count), "before the attack")
        player.opNpc2(count)
        for (i in 1..10) {
            tick(heard)
            if (count.attackLvl < 30) break
        }
        assertEquals(listOf(20, 15, 0, 25), levels(count), "attack, strength, defence and hitpoints")
        assertEquals(1, heard.count { WEAKENS in it }, "messages: $heard")
    }

    @Test
    fun GameTestState.`without garlic he keeps his levels`() = withHim { count ->
        val heard = ArrayList<String>()
        player.opNpc2(count)
        repeat(10) {
            tick(heard)
            assertEquals(listOf(30, 25, 30), levels(count).take(3))
        }
        assertTrue(heard.none { WEAKENS in it }, "messages: $heard")
    }

    /** Wiki: "manually casting spells will not work". */
    @Test
    fun GameTestState.`a spell cast by hand doesn't bring the garlic out`() = withHim { count ->
        player.setBaseLevel(stats.magic, 99)
        player.setCurrentLevel(stats.magic, 99)
        give("garlic")
        give("airrune", 10)
        give("mindrune", 10)
        FinaleHits.recorded { hits ->
            CaveMap.cast(player, "wind_strike", count)
            repeat(10) {
                advance()
                assertEquals(listOf(30, 25, 30), levels(count).take(3))
            }
            // Not by the runes: a test player has Infinite Runes.
            assertTrue(hits.atNpcs.any { it.type == HitType.Magic }, "the spell never hit him: ${hits.atNpcs.map { it.type }}")
        }
    }

    /** Wiki: 10 levels are back after 50 ticks, and his Defence of 30 after 150; only a full level is drained again. */
    @Test
    fun GameTestState.`the garlic works again for each level once that is back to full`() = withHim { count ->
        give("garlic")
        player.opNpc2(count)
        val weakened = ArrayList<Int>()
        val defence = ArrayList<Int>()
        for (tick in 1..170) {
            // Hurt, so the fight doesn't end and the garlic doesn't hurt him again.
            count.hitpoints = 20
            if (player.interaction == null) player.opNpc2(count)
            val heard = ArrayList<String>()
            tick(heard)
            if (heard.any { WEAKENS in it }) weakened += tick
            defence += count.defenceLvl
        }
        assertEquals(4, weakened.size, "ticks of the message: $weakened")
        for ((one, next) in weakened.zipWithNext()) assertTrue(next - one in 46..51, "ticks of the message: $weakened")
        assertEquals(0, defence[weakened[0] - 1], "Defence at first")
        val drainedAgain = defence.drop(weakened[0]).zipWithNext().count { (one, next) -> next < one }
        assertEquals(1, drainedAgain, "times his Defence was drained again: $defence")
        assertTrue(defence.indexOfLast { it >= 29 } in 135..158, "Defence: $defence")
    }

    @Test
    fun GameTestState.`he and his levels heal 1 every 5 ticks`() = withHim { count ->
        val low = listOf(10, 5, 0, 10)
        count.attackLvl = low[0]
        count.strengthLvl = low[1]
        count.defenceLvl = low[2]
        count.hitpoints = low[3]
        leftToHimself(count, ticks = 75)
        val gained = levels(count).zip(low) { now, then -> now - then }
        assertTrue(gained.all { it in 14..16 }, "attack, strength, defence and hitpoints came back by $gained")
        leftToHimself(count, ticks = 100)
        assertEquals(listOf(30, 25, 30, 35), levels(count), "full, and never above it")
    }

    /** Wiki: "Garlic will also increase all damage you deal by 1." */
    @Test
    fun GameTestState.`garlic adds 1 to what hurts him, and nothing to a miss`() = withHim { count ->
        fun damage(hit: Int): Int = count.queueHit(player, 1, HitType.Melee, hit, FightWorld.modifier).damage
        assertEquals(listOf(5, 0), listOf(damage(5), damage(0)), "without garlic")
        give("garlic")
        assertEquals(listOf(6, 0), listOf(damage(5), damage(0)), "with garlic")
    }

    @Test
    fun GameTestState.`without a stake he is back at full health`() = withHim { count ->
        give("hammer")
        val heard = lastBlow(count)
        assertEquals(35, count.hitpoints, "hitpoints; messages: $heard")
        assertEquals(listOf(REGENERATES), heard.filter { RED in it })
        stays(count)
    }

    @Test
    fun GameTestState.`with a stake but no hammer he is too`() = withHim { count ->
        give("stake")
        val heard = lastBlow(count)
        assertEquals(35, count.hitpoints, "hitpoints; messages: $heard")
        assertEquals(listOf(NO_HAMMER, REGENERATES), heard.filter { RED in it })
        stays(count)
        assertEquals(1, player.inv.count { it?.id == PlaythroughNames.obj("stake") }, "stakes kept")
    }

    @Test
    fun GameTestState.`with both he dies`() = withHim { count ->
        give("stake")
        give("hammer")
        lastBlow(count)
        advance(ticks = 10)
        assertTrue(!count.isSlotAssigned || count.hitpoints == 0, "he lives: ${count.hitpoints} hitpoints")
    }

    private fun GameTestScope.stays(count: Npc) {
        advance(ticks = 10)
        assertTrue(count.isSlotAssigned && count.hitpoints == 35, "he died, or lost his health again: ${count.hitpoints}")
    }

    /** A hit for more than he has, up to the tick it lands; what the player is told. */
    private fun GameTestScope.lastBlow(count: Npc): List<String> {
        val heard = ArrayList<String>()
        count.heroPoints(player, 35)
        count.queueHit(player, 1, HitType.Melee, 99, FightWorld.modifier)
        tick(heard, 2)
        return heard
    }

    private fun levels(count: Npc) = listOf(count.attackLvl, count.strengthLvl, count.defenceLvl, count.hitpoints)

    private fun GameTestScope.tick(heard: MutableList<String>, ticks: Int = 1) =
        repeat(ticks) {
            player.setCurrentLevel(stats.hitpoints, 99)
            advance()
            heard += client.filterIsInstance<MessageGame>().map { it.message }
        }

    private fun GameTestScope.give(obj: String, count: Int = 1) {
        val slot = player.inv.indices.first { player.inv[it] == null }
        player.inv[slot] = InvObj(objTypes.types.getValue(PlaythroughNames.obj(obj)), count)
    }

    private fun GameTestState.withHim(block: GameTestScope.(Npc) -> Unit) =
        onBossField("count_draynor", listOf(VampyreSlayer::class, CaveMap::class), block = block)

    private companion object {
        const val WEAKENS = "The vampyre seems to weaken."
        const val RED = "<col=ff0000>"
        const val REGENERATES = "<col=ff0000>The vampyre seems to regenerate!</col>"
        const val NO_HAMMER = "<col=ff0000>You're unable to push the stake far enough in!</col>"
    }
}
