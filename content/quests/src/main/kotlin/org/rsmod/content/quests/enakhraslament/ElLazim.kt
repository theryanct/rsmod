package org.rsmod.content.quests.enakhraslament

import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.BONEGUARD_FREED
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.COMPLETE
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.FALLEN
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.HELPING
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.IN_TEMPLE
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.carries
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType

/**
 * Lazim inside the temple (OSRS Wiki transcript): by the fallen statue (`enakh_where_is_lazim` 1)
 * he hands back the statue's head and lost limbs and answers the pedestal question; by the pedestal
 * (2, from stage 40) he explains the barrier, then waits for the "treasure"; after the quest he
 * returns a lost Camulet and sells its unlimited charges (1,000,000 coins).
 */
internal object ElLazimTemple {
    private val quest
        get() = ElDialogue.quest

    private const val FURTHER = "How do I get further into the temple?"
    private const val HEAD = "Do you know where the statue's head is?"
    private const val LIMBS = "Could you make these stone limbs easier to carry?"
    private const val PEDESTAL = "Can you help me with this pedestal I've found?"
    private const val UPGRADE_COST = 1_000_000

    private class Limb(val obj: () -> ObjType, val taken: () -> VarBitType, val lock: () -> VarBitType, val cond: String)

    private val limbs =
        listOf(
            Limb({ ElObjs.arm_right }, { ElVarBits.right_arm_taken }, { ElVarBits.right_armlock }, "If the player lost the right arm:"),
            Limb({ ElObjs.arm_left }, { ElVarBits.left_arm_taken }, { ElVarBits.left_armlock }, "If the player lost the left arm:"),
            Limb({ ElObjs.leg_left }, { ElVarBits.left_leg_taken }, { ElVarBits.left_leglock }, "If the player lost the left leg:"),
            // (sic) the Wiki's condition reads "right left".
            Limb({ ElObjs.leg_right }, { ElVarBits.right_leg_taken }, { ElVarBits.right_leglock }, "If the player lost the right left:"),
        )

    suspend fun ProtectedAccess.talkStatueRoom(npc: Npc, objRepo: ObjRepository) {
        val stage = elStage
        if (stage < FALLEN) return
        if (stage == FALLEN) {
            elSection(npc, "Talking to Lazim inside the temple")
            setElStage(IN_TEMPLE)
            return
        }
        val lost = limbs.firstOrNull { elVar(it.taken()) == 1 && elVar(it.lock()) == 0 && !elOwns(it.obj()) }
        if (lost != null) {
            if (inv.isFull()) return
            val nodes = quest.section("Talking to Lazim after losing the stone limbs")
            val branch = nodes.firstOrNull { it is Node.Cond && it.text == lost.cond }?.children.orEmpty()
            elNodes(npc, branch)
            player.invAddOrDrop(objRepo, lost.obj())
            return
        }
        templeMenu(npc, objRepo)
    }

    /** The statue head Lazim kept (the one carved for the statue). */
    private val ProtectedAccess.statueHead: ObjType
        get() = ElObjs.heads[elVar(ElVarBits.choose_head)]

    private suspend fun ProtectedAccess.templeMenu(npc: Npc, objRepo: ObjRepository) {
        val handed = elVar(ElVarBits.handed_head) == 1
        val has = carries(statueHead)
        var giveHead = false
        val headBranch =
            if (!handed) {
                quest.branch("Talking to Lazim again", HEAD)
            } else {
                quest.branch("Talking to Lazim after getting the stone head once", HEAD)
            }
        val pedestalBranch =
            if (elVar(ElVarBits.wrong_head_on_pedestal) == 1) {
                quest.branch("Talking to Lazim after trying to use the statue's head on the pedestal", PEDESTAL)
            } else {
                quest.branch("Talking to Lazim after going upstairs", PEDESTAL)
            }
        val menu = ArrayList<Node>()
        menu += Node.Select("Select an Option")
        menu += option(FURTHER, quest.branch("Talking to Lazim again", FURTHER))
        if (limbs.any { carries(it.obj()) }) menu += option(LIMBS, quest.branch("Talking to Lazim while holding the stone limbs", LIMBS))
        menu += option(HEAD, headBranch)
        if (elVar(ElVarBits.all_sigillocks) != 0) menu += option(PEDESTAL, pedestalBranch)
        val hooks =
            elHooks(
                conditions =
                    mapOf(
                        "If the player lost the stone head:" to { !has },
                        "If the player still has the stone heead:" to { has },
                        "If the player never got the statue's head:" to { !handed },
                        "If the player still has the statue's head:" to { handed && has },
                        "If the player lost the statue's head:" to { handed && !has },
                    ),
                options =
                    mapOf(
                        HEAD to { giveHead = !has },
                        PEDESTAL to { if (elVar(ElVarBits.wrong_head_on_pedestal) == 0) giveHead = !has },
                    ),
            )
        elNodes(npc, menu, hooks)
        if (giveHead && !carries(statueHead)) {
            player.invAddOrDrop(objRepo, statueHead)
            setElVar(ElVarBits.handed_head, 1)
        }
    }

    private fun option(label: String, children: List<Node>): Node = Node.Option(label).copyWith(children)

    suspend fun ProtectedAccess.talkUpstairs(npc: Npc, objRepo: ObjRepository) {
        val stage = elStage
        val allRooms = elVar(ElVarBits.pedestal) and ElTemple.ROOM_BITS == ElTemple.ROOM_BITS
        when {
            stage >= COMPLETE -> afterQuest(npc, objRepo)
            stage >= HELPING -> elSection(npc, "Talking to Lazim after before building the wall")
            stage >= BONEGUARD_FREED || allRooms -> elSection(npc, "Talking to Lazim after unlocking the gate")
            else -> elSection(npc, "Talking to Lazim on the middle floor")
        }
    }

    private suspend fun ProtectedAccess.afterQuest(npc: Npc, objRepo: ObjRepository) {
        if (elVar(ElVarBits.questend_smackdown) == 0) {
            elSection(npc, "Talking to Lazim after the quest")
            setElVar(ElVarBits.questend_smackdown, 1)
            return
        }
        val owns = elOwns(ElObjs.camulet)
        val onHand = carries(ElObjs.camulet) || invTotal(worn, ElObjs.camulet) > 0
        val full = inv.isFull()
        val unlimited = elVar(ElVarBits.camulet_charge) == ElTemple.UNLIMITED
        val rich = invTotal(inv, ElObjs.coins) >= UPGRADE_COST
        var returned = false
        var paid = false
        val hooks =
            elHooks(
                conditions =
                    mapOf(
                        "If the player lost the camulet:" to { !owns },
                        "If the player has no inventory space:" to { full },
                        "If the player has inventory space:" to { !full },
                        "If the player unlocked unlimited charges:" to { unlimited },
                        "If the player has the amulet in the bank:" to { !onHand },
                        "If the player has the amulet:" to { onHand },
                        "If the player doesn't have the coins:" to { !rich },
                    ),
                options = mapOf("Okay, here's one million coins." to { paid = true }),
                boxes = mapOf("Lazim returns the Camulet to you." to { returned = true; false }),
            )
        elSection(npc, "Talking to Lazim again after the quest", hooks)
        if (returned && !elOwns(ElObjs.camulet)) player.invAddOrDrop(objRepo, ElObjs.camulet)
        if (paid && invTotal(inv, ElObjs.coins) >= UPGRADE_COST) {
            invDel(inv, ElObjs.coins, UPGRADE_COST)
            setElVar(ElVarBits.camulet_charge, ElTemple.UNLIMITED)
        }
    }
}
