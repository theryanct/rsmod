package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.poison.poisonValue
import org.rsmod.api.player.poison.setPoisonValue
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.contact.Contact
import org.rsmod.content.quests.contact.Contact.Companion.CONTACT
import org.rsmod.content.quests.contact.ContactDungeon
import org.rsmod.content.quests.contact.ContactFightLog
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.content.quests.princeali.PrinceAliRescue
import org.rsmod.content.quests.princeali.PrinceAliRescue.Companion.PRINCE_ALI_RESCUE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * The Giant Scarab (boss spec giant_scarab, hooks in ContactDungeon): its minions come in the Wiki's order ("magic, then
 * ranged, then melee"), two at most alive; out of melee distance it poisons through antipoison ("mystically poisoned").
 */
@Execution(ExecutionMode.SAME_THREAD)
class GiantScarabFightTest {
    @Test
    fun GameTestState.`the scarab calls a mage, a bow rider and a lance rider in turn, two at most alive`() = inTheFight { player ->
        val called = ArrayList<String>()
        var mostAlive = 0
        for (tick in 1..WAIT) {
            keepUp(player)
            scope.advance()
            val minions = ContactFightLog.spawned.filter { it.isSlotAssigned && it.type.internalName in MINIONS }
            for (m in minions) if (seen.add(m)) called += m.type.internalName!!
            mostAlive = maxOf(mostAlive, minions.size)
            // The first stays alive a while so the cap shows; then each goes, to make room for the next.
            if (minions.size == 2 && tick > HOLD) scope.npcRepo.del(minions.first(), Int.MAX_VALUE)
            if (called.size >= 4) break
        }
        assertEquals(MINIONS + MINIONS.take(1), called.take(4), "minions in order; fight log ${ContactFightLog.events}")
        assertEquals(2, mostAlive, "the most alive at once")
    }

    /** Wiki: "If the player is out of melee distance from the scarab ... negating the player's anti-poison timer". */
    @Test
    fun GameTestState.`from afar its poison goes through antipoison, beside it the antipoison holds`() = inTheFight { player ->
        val boss = ContactFightLog.spawned.last { it.type.internalName == BOSS_NPC && it.isSlotAssigned }
        // Beside it: the antipoison holds (its own poison of 9 on a hit respects it).
        player.coords = beside(boss)
        val beside = fightFor(player, boss, ticks = 40, antipoison = true)
        assertTrue(player.poisonValue <= 0, "beside it: poison value ${player.poisonValue}")
        assertTrue(beside.none { MYSTIC in it }, "beside it: $beside")
        // From afar: poisoned at 9 at once, through the antipoison.
        player.coords = boss.coords.translate(-AFAR, 0)
        val afar = fightFor(player, boss, ticks = 40, antipoison = true) { player.poisonValue > 0 }
        assertTrue(afar.any { MYSTIC in it }, "from afar: $afar")
        assertEquals(POISON_9, player.poisonValue, "from afar: poisoned at 9")
    }

    private val seen = HashSet<Npc>()

    private lateinit var scope: GameTestScope

    /** The player in the chasm with the fight on (state 90), and [check] run there. */
    private fun GameTestState.inTheFight(check: (Player) -> Unit) {
        seen.clear()
        ContactFightLog.spawned.clear()
        runPlaythrough(
            playthrough(CONTACT, Contact::class, ContactDungeon::class, PrinceAliRescue::class, IcthlarinsLittleHelper::class) {
                completeOtherQuest(ICTHLARINS_LITTLE_HELPER)
                completeOtherQuest(PRINCE_ALI_RESCUE)
                give("wint_torch")
                setLevel("hitpoints", 99)
                setLevel("defence", 99)
                forceState(Contact.OSMAN_INSIDE)
                setVarbit("contact_people_vis", 1)
                setVarbit("contact_been_downstairs", 1)
                standAt(CHASM_LADDER.translateZ(1), teleport = true)
                locOp("contact_ug_boss_ladder", "Climb-down", near = CHASM_LADDER, from = CHASM_LADDER.translateZ(1), expectDialogue = true)
                expectState(Contact.FIGHT)
                server("the fight") { player -> check(player) }
            }
        ) {
            scope = this
        }
    }

    /** [ticks] of the fight with the player kept alive, or until [done]; the game messages seen. */
    private fun fightFor(player: Player, boss: Npc, ticks: Int, antipoison: Boolean, done: () -> Boolean = { false }): List<String> {
        val seenMes = ArrayList<String>()
        if (antipoison) player.setPoisonValue(-ANTIPOISON)
        for (tick in 1..ticks) {
            keepUp(player)
            scope.advance()
            seenMes += scope.client.filterIsInstance<MessageGame>().map { it.message }
            if (done()) break
        }
        assertTrue(boss.isSlotAssigned, "the scarab is still there")
        return seenMes
    }

    private fun keepUp(player: Player) {
        with(scope) { player.setCurrentLevel(stats.hitpoints, 99) }
    }

    /** The tile west of the scarab's south-west tile. */
    private fun beside(boss: Npc): CoordGrid = boss.coords.translate(-1, 0)

    private companion object {
        val CHASM_LADDER = CoordGrid(2116, 4365, 2)
        const val BOSS_NPC = "contact_scarab_boss"
        /** Wiki order: the mage, the bow rider, the lance rider. */
        val MINIONS = listOf("contact_insectoid_mage_b", "contact_locust_bow_b", "contact_locust_lance_b")
        const val MYSTIC = "mystically poisoned"
        /** Long enough for four calls at 25 ticks (ours) apart. */
        const val WAIT = 400
        /** Two alive held this long first. */
        const val HOLD = 120
        const val AFAR = 5
        /** An antipoison's immunity: this many 30-tick periods. */
        const val ANTIPOISON = 10
        /** Poison of 9 a hit (the poison value is 5 a point of damage). */
        const val POISON_9 = 45
    }
}
