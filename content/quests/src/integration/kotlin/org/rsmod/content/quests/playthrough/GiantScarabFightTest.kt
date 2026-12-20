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
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.map.CoordGrid

/**
 * The Giant Scarab (boss spec giant_scarab, hooks in ContactDungeon): its minions come in the Wiki's order ("magic, then
 * ranged, then melee"), two at most alive; out of melee distance it poisons through antipoison ("mystically poisoned").
 */
@Execution(ExecutionMode.SAME_THREAD)
class GiantScarabFightTest {
    /**
     * Run 50681810030: the runner's auto-relog ends the fight (a logout ends it, ContactDungeon), so the fight is a timed
     * run, and the ticks pass in idle steps, not inside a server step.
     */
    @Test
    fun GameTestState.`the scarab calls a mage, a bow rider and a lance rider in turn, two at most alive`() {
        ContactFightLog.events.clear()
        ContactFightLog.spawned.clear()
        val state = this
        lateinit var scope: GameTestScope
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
                timedRun("the Giant Scarab's fight: a logout ends it") {
                    locOp("contact_ug_boss_ladder", "Climb-down", near = CHASM_LADDER, from = CHASM_LADDER.translateZ(1), expectDialogue = true)
                    expectState(Contact.FIGHT)
                    // The player lands 21 tiles from it and, after the cut scene, it stays at its spawn (trace, run 50689235530):
                    // the player clicks Attack on it, as one would, and it calls its minions after its attacks.
                    server("attack the scarab") { player ->
                        val boss = ContactFightLog.spawned.last { it.isSlotAssigned && it.type.internalName == BOSS_NPC }
                        with(scope) { player.opNpc2(boss) }
                        // TRACE (removed before review): what the scarab does after the click.
                        CombatHooks.listener = Tracer
                        snap(player, "after click")
                        val c = state.collision
                        val b = boss.coords
                        TRACE +=
                            "flags around the scarab (x ${b.x - 2}..${b.x + 4}, z ${b.z + 4} down to ${b.z - 2}): " +
                                (b.z + 4 downTo b.z - 2).joinToString(" / ") { z ->
                                    (b.x - 2..b.x + 4).joinToString(",") { x -> if (c.isZoneAllocated(x, z, 0)) Integer.toHexString(c[x, z, 0]) else "-" }
                                }
                    }
                    // Two calls 25 ticks apart (ours), then the cap of 2 holds the third back.
                    for (part in 1..CAP_PARTS) {
                        server("keep the player up") { player -> snap(player, "part $part"); keepUp(scope, player) }
                        idle(PART_TICKS)
                    }
                    server("two called, in order, and no third") { player ->
                        snap(player, "check")
                        CombatHooks.listener = null
                        assertEquals(MINIONS.take(2), called(), "with 2 alive; fight log ${ContactFightLog.events}; TRACE " + TRACE.joinToString(" | "))
                        assertEquals(2, alive().size, "alive; fight log ${ContactFightLog.events}")
                        scope.npcRepo.del(alive().first(), Int.MAX_VALUE)
                        keepUp(scope, player)
                    }
                    for (part in 1..NEXT_PARTS) {
                        server("keep the player up") { player -> keepUp(scope, player) }
                        idle(PART_TICKS)
                    }
                    server("the third is the lance rider") { _ ->
                        assertEquals(MINIONS, called().take(3), "fight log ${ContactFightLog.events}")
                    }
                }
            }
        ) {
            scope = this
        }
    }

    /** The minions called so far, oldest first (ContactFightLog notes "called <npc>, <n> alive"). */
    private fun called(): List<String> =
        ContactFightLog.events.mapNotNull { Regex("^called (\\w+),").find(it)?.groupValues?.get(1) }

    private fun alive(): List<Npc> = ContactFightLog.spawned.filter { it.isSlotAssigned && it.type.internalName in MINIONS }

    /** Wiki: "If the player is out of melee distance from the scarab ... negating the player's anti-poison timer". */
    @Test
    fun GameTestState.`from afar its poison goes through antipoison`() =
        onBossField(BOSS_NPC, ContactDungeon::class, distance = AFAR) { boss ->
            player.setPoisonValue(-ANTIPOISON)
            val messages = ArrayList<String>()
            val log =
                fightsPlayer(boss, ticks = 40) {
                    messages += client.filterIsInstance<MessageGame>().map { it.message }
                    player.poisonValue > 0
                }
            assertTrue(messages.any { MYSTIC in it }, "from afar: $messages $log")
            assertEquals(POISON_9, player.poisonValue, "from afar: poisoned at 9")
        }

    @Test
    fun GameTestState.`beside it the antipoison holds`() =
        onBossField(BOSS_NPC, ContactDungeon::class) { boss ->
            player.setPoisonValue(-ANTIPOISON)
            val messages = ArrayList<String>()
            fightsPlayer(boss, ticks = 60) {
                messages += client.filterIsInstance<MessageGame>().map { it.message }
                false
            }
            assertTrue(player.poisonValue <= 0, "beside it: poison value ${player.poisonValue}")
            assertTrue(messages.none { MYSTIC in it }, "beside it: $messages")
        }

    // TRACE (removed before review).
    private val TRACE = ArrayList<String>()

    private fun snap(player: Player, at: String) {
        val boss = ContactFightLog.spawned.lastOrNull { it.type.internalName == BOSS_NPC }
        TRACE +=
            "$at: player ${player.coords} int=${player.interaction?.javaClass?.simpleName}; boss ${boss?.coords} " +
                "slot=${boss?.isSlotAssigned} hp=${boss?.hitpoints} int=${boss?.interaction}; combat ${Tracer.seen.joinToString(",")}"
        Tracer.seen.clear()
    }

    private object Tracer : CombatListener {
        val seen = ArrayList<String>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            seen += "hit->${if (target is Player) "P" else "N"} ${hit.type} ${hit.damage}"
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
            seen += "max ${if (source is Player) "P" else "N"} $style $max"
        }

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
            seen += "special $name"
        }
    }

    private fun keepUp(scope: GameTestScope, player: Player) {
        with(scope) { player.setCurrentLevel(stats.hitpoints, 99) }
    }

    private companion object {
        val CHASM_LADDER = CoordGrid(2116, 4365, 2)
        const val BOSS_NPC = "contact_scarab_boss"
        /** Wiki order: the mage, the bow rider, the lance rider. */
        val MINIONS = listOf("contact_insectoid_mage_b", "contact_locust_bow_b", "contact_locust_lance_b")
        const val MYSTIC = "mystically poisoned"
        /** 4 x 25 ticks: two calls 25 ticks (ours) apart, then long enough that a third would have come. */
        const val CAP_PARTS = 4
        const val PART_TICKS = 25
        /** After one goes: the next call within two more of its 25 ticks. */
        const val NEXT_PARTS = 2
        const val AFAR = 5
        /** An antipoison's immunity: this many 30-tick periods. */
        const val ANTIPOISON = 10
        /** Poison of 9 a hit (the poison value is 5 a point of damage). */
        const val POISON_9 = 45
    }
}
