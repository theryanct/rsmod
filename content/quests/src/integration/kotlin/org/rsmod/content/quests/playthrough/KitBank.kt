package org.rsmod.content.quests.playthrough

import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.player.events.CollectionLogObtained
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.inv.UnpackedInvType
import org.rsmod.map.CoordGrid

/**
 * A kit swap the way a player makes one: a bank stocked once, in the setup, with ordinary supplies (gear, food, potions,
 * runes, tools), and at each visit a walk to a real booth and the bank's own buttons.
 *
 * The bank is a new account's: one tab, placeholders off, no setting changed. Its slots are worked out here, at build
 * time, and stay fixed whatever a fight used up:
 * - Every stock item keeps at least one spare in the bank that is never withdrawn. No withdraw-all is ever clicked, so
 *   no stock slot empties and none moves up.
 * - Each potion is stocked at every dose size, and its empty vial too, so a fight's leftovers stack onto slots that are
 *   already there.
 * - A visit empties the player with "Deposit inventory" and "Deposit worn items". A stock item stacks onto its own slot.
 *   Anything else (a quest item) is added after the stock, in the order the player carried it: inventory first, then
 *   worn. The caller names that order ([visit]'s `carried`), and a read-only check fails the visit if the player
 *   carries anything else, or in another order, before a button is clicked.
 * - Withdrawals are 1, 5 and 10 clicks (bankmain:items ops 2, 3 and 4), stock first. Quest items are taken back in
 *   whole, from the last slot to the first, so an emptied slot never moves a slot still to be clicked.
 * - Gear goes on with the bank still open, by the bank inventory's own Wear/Wield (bankside:items op 9,
 *   BankInvScript.clickBanksideExtraOp). A visit that wears gear takes only that gear, one slot each (a stack of ammo
 *   is one), into the inventory it has just emptied, so the n-th piece taken is in slot n; wearing one empties only
 *   its own slot.
 * - Opt-in, a visit with `keepWorn` leaves the worn set on: only "Deposit inventory" is clicked, and `carried` is the
 *   inventory alone. Quest items may be taken in it. It may wear one stock piece from the bank (a weapon swap), taken
 *   first so it is in slot 0; the piece it replaces lands in that slot. The check at the end holds the rest of the set
 *   to what it was, slot by slot.
 * - The bank inventory exists once the bank is first used (BankOpenScript's getOrPut); the stocking makes it the same
 *   way.
 *
 * Every stock line prints as "granted (bank)", and every click as a "bank:" line.
 */
internal class KitBank(
    stock: List<Pair<String, Int>>,
    /** The bank's inv type (`cacheTypes.invs[invs.bank]`): the scope doesn't offer the inv types. */
    private val bankType: UnpackedInvType,
    private val world: () -> GameTestScope,
) {
    private val stock: List<Pair<String, Int>> = stock.toList()

    /** The bank's slots, in order: the stock, then the quest items it holds now. */
    private val slots = ArrayList<String>()

    /** How many of each quest item (not stock) the bank holds now. */
    private val held = LinkedHashMap<String, Int>()

    /** What [visit] may withdraw of each stock item: all but the spare. */
    private val takeable = HashMap<String, Int>()

    init {
        val names = this.stock.map { it.first }
        check(names.size == names.toSet().size) { "a stock item twice: $names" }
        for ((name, count) in this.stock) {
            check(count >= 2) { "$name: stocked $count, needs one to take and a spare that stays" }
            slots += name
            takeable[name] = count - 1
        }
    }

    /** The setup's one stocking, before stage 0: each item to its slot, in order, each printed as granted. */
    fun PlaythroughBuilder.stockBank() {
        // The main tab's size, as the bank keeps it (BankTab.Main, bank_tab_main): its slots are the stock's, so a
        // deposit of something new lands after them, not at slot 0.
        setVarbit(MAIN_TAB_SIZE, stock.size)
        server("the bank stocked once, with ordinary supplies only") { player ->
            val bank = bankOf(player)
            check(bank.indices.all { bank[it] == null }) { "the bank isn't a new account's: it holds something already" }
            for ((slot, entry) in stock.withIndex()) {
                val (name, count) = entry
                val type = world().objTypes.types.getValue(PlaythroughNames.obj(name))
                bank[slot] = InvObj(type, count)
                println("granted (bank slot $slot): $count x $name")
                // An account that owns an untradeable from the collection log has it logged (the login's own sync,
                // CollectionLogScript.syncOwned, logs it otherwise, and a later relog would read that as a change).
                if (!type.stockmarket) world().eventBus.publish(CollectionLogObtained(player, type.id, count))
            }
        }
    }

    /**
     * The set the setup put on is the account's own too: each worn untradeable from the collection log is logged, as
     * [stockBank] logs the bank's, so the login's sync finds nothing new and a relog changes nothing.
     */
    fun PlaythroughBuilder.ownWorn() {
        server("the worn set is the account's own: its untradeables logged") { player ->
            for (obj in player.worn) {
                if (obj == null) continue
                val type = world().objTypes.types.getValue(obj.id)
                if (!type.stockmarket) world().eventBus.publish(CollectionLogObtained(player, type.id, obj.count))
            }
        }
    }

    /**
     * One visit at [booth] (loc name) by [near]: everything in, then [take] out (stock items or quest items held), then
     * [toWear] put on. [carried] is what the player brings that isn't stock, in inventory order and then worn order, each
     * with its count. After the visit, [carried] is either taken back or listed in [leave], so nothing goes missing.
     * [takeAfter]: more stock, withdrawn once [toWear] is on (a kit that fills the inventory only once its gear is worn).
     * [keepWorn]: the worn set stays on (see the class comment); [carried] is then the inventory alone.
     */
    fun PlaythroughBuilder.visit(
        booth: String,
        near: CoordGrid,
        why: String,
        radius: Int = 1,
        carried: List<Pair<String, Int>> = emptyList(),
        take: List<Pair<String, Int>>,
        toWear: List<String> = emptyList(),
        leave: List<String> = emptyList(),
        takeAfter: List<Pair<String, Int>> = emptyList(),
        keepWorn: Boolean = false,
    ) {
        val stockNames = stock.map { it.first }.toSet()
        val carriedNames = carried.map { it.first }
        check(carriedNames.none { it in stockNames }) { "$why: a stock item in carried: $carriedNames" }
        val takenQuest = take.filter { it.first !in stockNames }
        for ((name, count) in takenQuest) {
            val there = (held[name] ?: 0) + carried.filter { it.first == name }.sumOf { it.second }
            check(count == there) { "$why: $name is taken back in whole ($there), not $count" }
        }
        val missing = carriedNames.filter { n -> takenQuest.none { it.first == n } && n !in leave }
        check(missing.isEmpty()) { "$why: carried but neither taken back nor left: $missing" }
        val takeStock = take.filter { it.first in stockNames }
        // After the gear is on: stock only, none of it taken or worn before (its carried count is its own).
        val before = take.map { it.first } + toWear
        check(takeAfter.all { it.first in stockNames && it.first !in before }) { "$why: takeAfter is other stock: $takeAfter" }
        for ((name, count) in takeStock + takeAfter) {
            check(count <= checkNotNull(takeable[name])) { "$why: $count x $name would take the spare" }
            // What comes back later (a fight's leftovers) isn't known here: a later visit counts on none of it.
            takeable[name] = checkNotNull(takeable[name]) - count
        }
        // Worn from the bank inventory by slot: then [take] is the gear alone, in [toWear]'s order, so piece n is slot n.
        if (keepWorn) {
            // One piece at most, a stock one taken first: it is then in the inventory's slot 0 (stock is withdrawn before
            // quest items).
            check(toWear.size <= 1) { "$why: a visit that keeps the set on swaps one piece at most: $toWear" }
            check(toWear.all { it in stockNames && takeStock.firstOrNull() == (it to 1) }) {
                "$why: the piece to wear is stock, taken first and alone: $take, $toWear"
            }
        } else if (toWear.isNotEmpty()) {
            check(take.map { it.first } == toWear) { "$why: a visit that wears gear takes only it, in its order: $take, $toWear" }
            check(takenQuest.isEmpty()) { "$why: quest items with gear to wear: $takenQuest" }
        }

        println("bank: visit '$why' at $booth by $near; stock order ${stock.map { it.first }}${if (keepWorn) "; the worn set kept on" else ""}")
        // keepWorn: the worn set as it was, slot by slot, for the exact check at the end.
        var wornBefore: List<InvObj?> = emptyList()
        server("bank, $why: the player carries only stock and $carriedNames, in that order") { player ->
            val stockIds = stockNames.map { PlaythroughNames.obj(it) }.toSet()
            val inv = player.inv.indices.mapNotNull { player.inv[it] }
            wornBefore = player.worn.indices.map { player.worn[it] }
            val worn = if (keepWorn) emptyList() else player.worn.indices.mapNotNull { player.worn[it] }
            val other = (inv + worn).filter { it.id !in stockIds }
            val wanted = carried.map { PlaythroughNames.obj(it.first) to it.second }
            val seen = merged(other.map { it.id to it.count })
            check(seen == wanted) {
                "bank, $why: the player carries $seen (ids, counts, in deposit order) where the visit has $carried as ${wanted}"
            }
        }
        locOp(booth, "Bank", near = near, radius = radius)
        server("bank, $why: the booth opened the bank", keepModal = true) { player ->
            check(player.ui.containsModal(interfaces.bank_main)) {
                "bank, $why: $booth's Bank op opened no bank (modals ${player.ui.modals}); a script error is in the test's system-out (SCRIPT_ERROR)"
            }
        }
        click("bankmain:depositinv", why)
        if (!keepWorn) click("bankmain:depositworn", why)
        // What went in: stock onto its own slots, quest items after the last slot, in deposit order.
        for ((name, count) in carried) {
            if (name !in held) slots += name
            held[name] = (held[name] ?: 0) + count
        }
        val have = LinkedHashMap<String, Int>()
        for ((name, count) in takeStock) withdraw(name, count, why, have)
        // Quest items last, from the highest slot down: an emptied slot moves only those after it, already taken.
        for ((name, count) in takenQuest.sortedByDescending { slots.indexOf(it.first) }) {
            withdraw(name, count, why, have)
            slots.remove(name)
            held.remove(name)
        }
        // The bank inventory's Wear/Wield, the bank still open; each piece in its own slot (see the class comment).
        for ((slot, name) in toWear.withIndex()) click("bankside:items", why, sub = slot, op = BANKSIDE_WEAR, obj = name)
        for ((name, count) in takeAfter) withdraw(name, count, why, have)
        val worn = toWear.toSet()
        server("bank, $why: the whole kit is there") { player ->
            for ((name, count) in have) {
                val id = PlaythroughNames.obj(name)
                val n = player.inv.indices.sumOf { if (player.inv[it]?.id == id) player.inv[it]!!.count else 0 } +
                    player.worn.indices.sumOf { if (player.worn[it]?.id == id) player.worn[it]!!.count else 0 }
                check(n == count) { "bank, $why: $count x $name taken, the player has $n" }
            }
            for (name in worn) {
                val id = PlaythroughNames.obj(name)
                check(player.worn.indices.any { player.worn[it]?.id == id }) { "bank, $why: $name isn't worn" }
            }
            if (keepWorn) {
                // The set as it was, slot by slot, but for the one swapped: its old piece in the slot the new one left.
                val swapped = worn.map { PlaythroughNames.obj(it) }.toSet()
                val now = player.worn.indices.map { player.worn[it] }
                for (slot in now.indices) {
                    val was = wornBefore.getOrNull(slot)
                    val isNow = now[slot]
                    if (isNow != null && isNow.id in swapped) {
                        if (was != null) {
                            val back = player.inv[0]
                            check(back != null && back.id == was.id && back.count == was.count) {
                                "bank, $why: the swapped-out ${was.id} x ${was.count} isn't in inventory slot 0 ($back)"
                            }
                        }
                        continue
                    }
                    check(isNow?.id == was?.id && isNow?.count == was?.count) {
                        "bank, $why: worn slot $slot was $was, is $isNow; the set should have stayed on"
                    }
                }
            }
            val bank = bankOf(player)
            for (name in leave) {
                val id = PlaythroughNames.obj(name)
                check(bank.indices.any { bank[it]?.id == id }) { "bank, $why: $name left, but it isn't in the bank" }
            }
        }
    }

    /** The bank inventory, made on first use as the game makes it (BankOpenScript: invMap.getOrPut). */
    private fun bankOf(player: Player) = player.invMap.getOrPut(bankType)

    private fun PlaythroughBuilder.click(component: String, why: String, sub: Int = -1, op: Int = 1, obj: String? = null) {
        println("bank: $why: click $component${if (sub >= 0) " slot $sub op $op ($obj)" else ""}")
        ifButton(component, sub = sub, op = op, obj = obj)
    }

    private fun PlaythroughBuilder.withdraw(name: String, count: Int, why: String, have: MutableMap<String, Int>) {
        val slot = slots.indexOf(name)
        check(slot >= 0) { "$why: $name is in no slot of the bank" }
        var left = count
        while (left > 0) {
            val (op, n) = WITHDRAW.first { it.second <= left }
            click("bankmain:items", why, sub = slot, op = op, obj = name)
            left -= n
            have[name] = (have[name] ?: 0) + n
            expectCarrying(name, have.getValue(name))
        }
    }

    private companion object {
        /** bankmain:items: op 4 takes 10, op 3 takes 5, op 2 takes 1 (BankInvScript.mainInvWithdraw). */
        val WITHDRAW = listOf(4 to 10, 3 to 5, 2 to 1)

        /** bankside:items op 9: an item's extra op, Wear or Wield for gear (BankInvScript.clickBanksideExtraOp). */
        const val BANKSIDE_WEAR = 9

        /** BankVarBits.tab_size_main. */
        const val MAIN_TAB_SIZE = "bank_tab_main"


        /** Neighbouring entries of one obj as one (a stack carried in two slots deposits into one). */
        fun merged(list: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
            val out = ArrayList<Pair<Int, Int>>()
            for ((id, count) in list) {
                val i = out.indexOfFirst { it.first == id }
                if (i >= 0) out[i] = id to out[i].second + count else out += id to count
            }
            return out
        }
    }
}
