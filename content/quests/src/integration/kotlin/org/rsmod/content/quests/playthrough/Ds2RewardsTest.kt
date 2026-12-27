package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.game.entity.Player
import org.rsmod.game.type.stat.StatType

/**
 * Dragon Slayer II's completion rewards (Wiki Rewards): 80,000 Smithing, 60,000 Mining, 50,000 Agility and 50,000
 * Thieving xp, paid once by the real ending (Alec's "Finishing up"), with a full inventory too, and not again after a
 * relog. The Wiki's "Locator orb" is Ava's, made mid-quest: a kept item ([rewards] keep), so the ending pays no orb and
 * `::questcomplete` tops it up (QuestRewardsCompletionTest checks the grant and that an owner gets no second one).
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2RewardsTest {
    /** The release flag as this test found it (read before @BeforeEach): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
    }

    @Test
    fun `the locator orb is a kept item, not a completion item`() {
        val spec = QuestSpecs.load("dragon_slayer_ii")
        assertEquals(listOf("ds2_orb"), spec.rewards.keep.map { it.obj }, "keep")
        assertEquals(emptyList<String>(), spec.rewards.items.map { it.obj }, "items")
        assertEquals(XP.mapValues { it.value.toDouble() }, spec.rewards.xp.associate { it.stat to it.amount }, "xp")
    }

    @Test
    fun GameTestState.`the ending pays the xp once, with a full inventory, and no orb`() {
        // The released game's ending (only the start reads the flag, but the test doesn't depend on the default).
        DragonSlayerII.Ds2Release.open = true
        val before = HashMap<String, Int>()
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *DragonSlayerIIPlaythroughTest.SCRIPTS) {
                with(DragonSlayerIIPlaythroughTest) { requirements() }
                setVarbit("ds2", DragonSlayerII.FINISHING)
                give("ds2_orb")
                give("bronze_bar", 27)
                server("the kept orb is registered, the inventory full, xp noted") { player ->
                    check(QuestRewards.keptItems(DRAGON_SLAYER_II).map { it.obj.internalName } == listOf("ds2_orb")) {
                        "kept items: ${QuestRewards.keptItems(DRAGON_SLAYER_II).map { it.obj.internalName }}"
                    }
                    check(player.inv.freeSpace() == 0) { "inventory not full: ${player.inv.freeSpace()} free" }
                    for (stat in XP.keys) before[stat] = player.statMap.getXP(stat(stat))
                }
                talk("alec_kincade", at = DragonSlayerIIPlaythroughTest.ALEC, options = listOf("Let's talk about my quest."))
                expectState(DragonSlayerII.COMPLETE)
                server("the xp paid, one orb still") { player -> checkPaid(player, before, "the ending") }
                relog()
                server("after a relog: nothing more") { player -> checkPaid(player, before, "after a relog") }
            }
        )
    }

    private fun checkPaid(player: Player, before: Map<String, Int>, what: String) {
        for ((stat, amount) in XP) {
            val gained = player.statMap.getXP(stat(stat)) - (before[stat] ?: 0)
            // At least the Wiki's amount (the xp modifiers apply), less than twice it: paid once.
            check(gained >= amount && gained < 2 * amount) { "$what: $stat gained $gained xp, the Wiki pays $amount" }
        }
        val orb = PlaythroughNames.obj("ds2_orb")
        val orbs = player.inv.indices.count { player.inv[it]?.id == orb } + player.worn.indices.count { player.worn[it]?.id == orb }
        check(orbs == 1) { "$what: $orbs locator orbs (one, Ava's)" }
    }

    private fun stat(name: String): StatType =
        when (name) {
            "smithing" -> stats.smithing
            "mining" -> stats.mining
            "agility" -> stats.agility
            else -> stats.thieving
        }

    private companion object {
        val XP = linkedMapOf("smithing" to 80_000, "mining" to 60_000, "agility" to 50_000, "thieving" to 50_000)
    }
}
