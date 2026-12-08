package org.rsmod.content.minigames.mta

import jakarta.inject.Inject
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.CollectionLogObtained
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.ui.IfModalButton
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Mage Training Arena: the Rewards Guardian and the reward shop (OSRS Wiki: Rewards Guardian (Mage
 * Training Arena), Transcript:Rewards Guardian (Mage Training Arena), Pizazz points).
 *
 * - Talk-to: the Wiki transcript (the 200-coin arena book; "Can I trade..." opens the shop). Until
 *   you've met the Entrance Guardian he sends you back downstairs (also for Trade-with).
 * - The shop is the cache interface (magictraining_shop). Its cs2 draws the 25 rewards (enum 2753)
 *   and their four costs, and colours them against varps if1..if4, which hold your totals while it
 *   is open. Select (child op1) picks the reward (varbit magictraining_shop), 1/5/10/All/X set the
 *   quantity (varp makexcrafting), Confirm buys.
 * - Wands are upgrades: each one takes the previous wand as well as the points. Bones to Peaches
 *   sets magictraining_bonespeaches (no item). The rune pouch is sold only if you own none.
 */
class MtaShopScript
@Inject
constructor(private val names: NameMapping, private val objTypes: ObjTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        loadCheck()
        if (!isNpcOpBound(MtaNpcs.rewards_guardian, 1)) {
            onOpNpc1(MtaNpcs.rewards_guardian) { rewardsGuardian(it.npc) }
        }
        if (!isNpcOpBound(MtaNpcs.rewards_guardian, 4)) {
            onOpNpc4(MtaNpcs.rewards_guardian) { tradeWith(it.npc) }
        }
        onIfModalButton(MtaComponents.shop_content) { selectOrExamine(it) }
        onIfModalButton(MtaComponents.shop_make1) { setQuantity(1) }
        onIfModalButton(MtaComponents.shop_make5) { setQuantity(5) }
        onIfModalButton(MtaComponents.shop_make10) { setQuantity(10) }
        onIfModalButton(MtaComponents.shop_makeall) { setQuantity(maxQuantity()) }
        onIfModalButton(MtaComponents.shop_buyx) { setQuantity(countDialog()) }
        onIfModalButton(MtaComponents.shop_confirm) { confirm() }
    }

    /** Fails loudly at boot if a reward name doesn't resolve. */
    private fun loadCheck() {
        val all = MtaRewards.stock.flatMap { listOfNotNull(it.obj, it.upgradeFrom) }
        val missing = all.filter { names.objs[it] == null }
        check(missing.isEmpty()) { "MTA reward objs missing from the symbols: $missing" }
    }

    private fun obj(name: String): UnpackedObjType = objTypes[names.objs.getValue(name)]!!

    /* Rewards Guardian (Transcript:Rewards Guardian (Mage Training Arena)) */

    private suspend fun ProtectedAccess.rewardsGuardian(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Hi.")
            if (vars[MtaVarbits.met_guardian] == 0) {
                notMetGuardian()
                return@startDialogue
            }
            chatNpc(neutral, "Greetings. What wisdom do you seek?")
            mainMenu()
        }
    }

    private suspend fun ProtectedAccess.tradeWith(npc: Npc) {
        if (vars[MtaVarbits.met_guardian] == 0) {
            startDialogue(npc) {
                chatPlayer(neutral, "Hi.")
                notMetGuardian()
            }
            return
        }
        openShop()
    }

    private suspend fun Dialogue.notMetGuardian() {
        chatNpc(neutral, "Greetings. Have you spoken to my fellow Guardian downstairs?")
        chatPlayer(neutral, "Nope.")
        chatNpc(neutral, "Well, you need to talk to him first.")
    }

    private suspend fun Dialogue.mainMenu() {
        while (true) {
            val choice =
                choice4(
                    "Who are you?",
                    1,
                    "Can I trade my Pizazz Points please?",
                    2,
                    "Got anything else I can buy?",
                    3,
                    "Thanks, bye!",
                    4,
                )
            when (choice) {
                1 -> {
                    chatPlayer(quiz, "Who are you?")
                    chatNpc(
                        neutral,
                        "Me? I'm here to grant you rewards for any of the Pizazz Points you may " +
                            "have earned in this training arena. Like my fellow Guardians, I am " +
                            "part of the arena and live to ensure its safe running.",
                    )
                    chatPlayer(neutral, "I see.")
                }
                2 -> {
                    chatPlayer(quiz, "Can I trade my Pizazz Points please?")
                    chatNpc(happy, "Why of course.")
                    access.openShop()
                    return
                }
                3 -> if (!arenaBook()) return
                else -> {
                    chatPlayer(neutral, "Thanks, bye!")
                    chatNpc(neutral, "Use what you've learned, young one.")
                    return
                }
            }
        }
    }

    /** The arena book offer. Returns true to go back to the menu ({{tact|previous2}}). */
    private suspend fun Dialogue.arenaBook(): Boolean {
        chatPlayer(quiz, "Got anything else I can buy?")
        chatNpc(
            neutral,
            "Well, we do stock a special book that you may be interested in, which provides a " +
                "comprehensive guide to this training arena. It costs 200 coins. Would you like one?",
        )
        val book = MtaObjs.arena_book
        if (book in player.inv || book in player.worn || access.invTotal(access.bank, book) > 0) {
            chatPlayer(neutral, "No thanks, I already have one.")
            chatNpc(neutral, "Let me know if you lose it.")
            return false
        }
        val choice =
            choice2("That sounds useful. Yes please.", 1, "I don't want some dusty old book.", 2)
        if (choice == 2) {
            chatPlayer(neutral, "I don't want some dusty old book.")
            chatNpc(neutral, "It's not old and it certainly isn't dusty, but suit yourself.")
            return false
        }
        chatPlayer(happy, "That sounds useful. Yes please.")
        chatNpc(neutral, "Very good, that'll be 200 coins please!")
        if (access.invTotal(player.inv, MtaObjs.coins) < BOOK_PRICE) {
            chatPlayer(sad, "Sorry, I don't have enough money.")
            return false
        }
        if (player.inv.isFull() && access.invTotal(player.inv, MtaObjs.coins) > BOOK_PRICE) {
            // Authored (not Wiki): no free slot for the book.
            mesbox("You don't have enough inventory space for the book.")
            return false
        }
        access.invDel(player.inv, MtaObjs.coins, BOOK_PRICE)
        access.invAdd(player.inv, book)
        access.publish(CollectionLogObtained(player, book.id))
        chatNpc(neutral, "Thank you.")
        return true
    }

    /* The shop interface */

    private fun ProtectedAccess.openShop() {
        syncPoints()
        VarPlayerIntMapSetter.set(player, MtaVarbits.shop_selected, MtaRewards.NO_SELECTION)
        VarPlayerIntMapSetter.set(player, MtaVarps.quantity, 1)
        ifOpenMainModal(MtaInterfaces.shop)
        ifSetEvents(MtaComponents.shop_content, 0..MtaRewards.stock.lastIndex, IfEvent.Op1, IfEvent.Op2)
        for (button in
            listOf(
                MtaComponents.shop_make1,
                MtaComponents.shop_make5,
                MtaComponents.shop_make10,
                MtaComponents.shop_makeall,
                MtaComponents.shop_buyx,
                MtaComponents.shop_confirm,
            )) {
            ifSetEvents(button, -1..-1, IfEvent.Op1)
        }
    }

    /** Copies the totals into the shop cs2's varps (if1 T, if2 A, if3 E, if4 G). */
    private fun ProtectedAccess.syncPoints() {
        val points = MtaPoints.all(player)
        VarPlayerIntMapSetter.set(player, MtaVarps.if1, points[MtaRoom.Telekinetic.ordinal])
        VarPlayerIntMapSetter.set(player, MtaVarps.if2, points[MtaRoom.Alchemist.ordinal])
        VarPlayerIntMapSetter.set(player, MtaVarps.if3, points[MtaRoom.Enchantment.ordinal])
        VarPlayerIntMapSetter.set(player, MtaVarps.if4, points[MtaRoom.Graveyard.ordinal])
    }

    private fun ProtectedAccess.selectOrExamine(event: IfModalButton) {
        val reward = MtaRewards.stock.getOrNull(event.comsub) ?: return
        when (event.op) {
            IfButtonOp.Op1 -> {
                VarPlayerIntMapSetter.set(player, MtaVarbits.shop_selected, event.comsub)
                VarPlayerIntMapSetter.set(player, MtaVarps.quantity, 1)
            }
            IfButtonOp.Op2 -> mes(obj(reward.obj).desc)
            else -> Unit
        }
    }

    private fun ProtectedAccess.selected(): MtaReward? =
        MtaRewards.stock.getOrNull(vars[MtaVarbits.shop_selected])

    private fun ProtectedAccess.setQuantity(count: Int) {
        VarPlayerIntMapSetter.set(player, MtaVarps.quantity, count.coerceIn(0, MAX_QUANTITY))
    }

    /** "All": as many of the selected reward as the points pay for. */
    private fun ProtectedAccess.maxQuantity(): Int {
        val reward = selected() ?: return 1
        return MtaRewards.affordable(MtaPoints.all(player), reward, MAX_QUANTITY).coerceAtLeast(1)
    }

    private fun ProtectedAccess.confirm() {
        val reward = selected() ?: return
        val wanted = vars[MtaVarps.quantity].coerceAtLeast(1)
        when (reward.obj) {
            MtaRewards.PEACH_SPELL -> buyPeaches(reward)
            MtaRewards.RUNE_POUCH -> buyRunePouch(reward)
            else -> buyItems(reward, wanted)
        }
        syncPoints()
        MtaHud.refresh(player)
        MtaHat.refresh(this)
    }

    private fun ProtectedAccess.buyPeaches(reward: MtaReward) {
        if (vars[MtaVarbits.bones_to_peaches] == 1) {
            mes("You already know the Bones to Peaches spell.") // Authored (not Wiki).
            return
        }
        if (!pay(reward, 1)) return
        VarPlayerIntMapSetter.set(player, MtaVarbits.bones_to_peaches, 1)
        mes("You have learnt the Bones to Peaches spell.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.buyRunePouch(reward: MtaReward) {
        val owned = MtaObjs.rune_pouches.any { it in inv || it in worn || invTotal(bank, it) > 0 }
        if (owned) {
            mes("You already own a rune pouch.") // Authored (not Wiki).
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        if (!pay(reward, 1)) return
        val bought = obj(reward.obj)
        invAdd(inv, bought)
        publish(CollectionLogObtained(player, bought.id))
    }

    private fun ProtectedAccess.buyItems(reward: MtaReward, wanted: Int) {
        val type = obj(reward.obj)
        var count = wanted
        val previous = reward.upgradeFrom?.let(::obj)
        if (previous != null) {
            val carried = invTotal(inv, previous)
            if (carried == 0) {
                // Authored (not Wiki): the upgrade needs the previous wand handed in.
                mes("You need a ${previous.name.lowercase()} to upgrade into the ${type.name.lowercase()}.")
                return
            }
            count = minOf(count, carried)
        } else if (type.isStackable) {
            if (type !in inv && inv.isFull()) {
                mes("You don't have enough inventory space.")
                return
            }
        } else {
            count = minOf(count, inv.freeSpace())
            if (count == 0) {
                mes("You don't have enough inventory space.")
                return
            }
        }
        val affordable = MtaRewards.affordable(MtaPoints.all(player), reward, count)
        if (affordable == 0) {
            mes(NOT_ENOUGH_POINTS)
            return
        }
        MtaPoints.spend(player, reward, affordable)
        if (previous != null) {
            repeat(affordable) { invReplace(inv, previous, 1, type) }
        } else {
            invAdd(inv, type, affordable)
        }
        publish(CollectionLogObtained(player, type.id, affordable))
    }

    /** Spends [count] x [reward] if the points cover it; otherwise says so. */
    private fun ProtectedAccess.pay(reward: MtaReward, count: Int): Boolean {
        if (MtaRewards.affordable(MtaPoints.all(player), reward, count) < count) {
            mes(NOT_ENOUGH_POINTS)
            return false
        }
        MtaPoints.spend(player, reward, count)
        return true
    }

    private companion object {
        const val BOOK_PRICE = 200
        const val MAX_QUANTITY = 10_000

        /** Authored (not Wiki): the shop greys out unaffordable rewards; this covers Confirm. */
        const val NOT_ENOUGH_POINTS = "You don't have enough Pizazz Points to buy that."
    }
}
