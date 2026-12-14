package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.mesanims
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.constructionLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.Inventory
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * POH servants (Construction P2a, OSRS Wiki "Servant", Transcript:Rick/Maid/Cook (servant)/
 * Butler/Demon butler/Chief servant):
 * - Hire at the Servants' Guild in East Ardougne (the five servants and the Chief servant are
 *   spawned there): the servant's Construction level, a second bedroom with a bed, nobody hired yet
 *   and the fee in the inventory. The Chief servant explains and dismisses.
 * - In the house the servant waits by the player on entry; the dining room bell-pull ("Ring") calls
 *   them. Talk-to: fetch building materials from the bank (the Wiki's list, up to the servant's
 *   capacity) or, for the cook / butler / demon butler, take the inventory's logs to the sawmill
 *   (the sawmill's fees, paid now). The servant is gone for their trip time (Rick 100 ticks ..
 *   demon butler 12) and the goods come back into the inventory (or the bank, if it's full or the
 *   player has left the house). The trip doesn't hold a logout back: logging out mid-trip banks the
 *   goods and the servant is home on the next visit (see [settleOnLogout]). Firing the servant
 *   banks what they carry at once (Wiki). No room in the bank or the inventory: the rest is left
 *   at the player's feet outside an instance, else the servant holds it until there's room
 *   (authored, see [deliver]); goods are never overwritten by a new trip.
 * - Every 8 paid trips the servant asks for their fee again; the bedroom's servant's money bag
 *   ("Use": add or take coins) pays it first. Authored: the in-house greetings of Rick, the Maid
 *   and the Cook (the Wiki has no in-house transcript for them); tea / dinner / drinks / greeting
 *   guests aren't offered.
 */
class PohServants
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val invTypes: InvTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    /** The servant waiting in each player's house, by player uid. */
    private val inHouse = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        for (servant in Servant.entries) {
            with(QuestTalk) { default(npcTypes, servant.npc()) { talk(servant, it) } }
        }
        with(QuestTalk) { default(npcTypes, PohServantNpcs.chief) { talkChief(it) } }
        for (bell in PohServantLocs.bellpulls) {
            if (!isLocOpBound(bell, 1)) onOpLoc1(bell) { ring() }
        }
        val bag = PohServantLocs.moneybag
        if (!isLocOpBound(bag, 1)) onOpLoc1(bag) { moneyBag() }
        onPlayerQueueWithArgs<Int>(PohServantQueues.trip) {
            if (it.args == FIRED_SETTLE) settleFired(player) else tripBack()
        }
        onPlayerLogout { settleOnLogout(player) }
        onPlayerLogin { settleOnLogin(player) }
        PohServantTrips.send = { player, obj, count -> send(player, obj, count) }
        PohServantTrips.fire = { player -> fire(player) }
        PohHouseApi.onEnter += { player, arrive -> spawnInHouse(player, arrive) }
        PohHouseApi.onLeave += { player -> removeFromHouse(player) }
        // Wiki "Servant": held items "will be deposited in the bank if the player leaves the
        // house". Bank only: this also runs at logout / login, so nothing is dropped here.
        PohHouseApi.onLeave += { player -> deliver(player, toInv = false, dropAt = null) }
        // House Options "Call Servant": the same as ringing a bell-pull (Wiki "Settings").
        PohHouseApi.callServant = { access -> access.ring() }
    }

    /* Saved state: poh_servant = servant (bits 0-2, index + 1), paid trips (3-6), trip out (7),
     * last task (8-15: material index + 1, 255 = sawmill). */

    private fun hired(player: Player): Servant? =
        Servant.entries.getOrNull((player.vars[PohServantVarps.state] and 7) - 1)

    private fun trips(player: Player): Int = (player.vars[PohServantVarps.state] ushr 3) and 15

    private fun away(player: Player): Boolean =
        (player.vars[PohServantVarps.state] ushr 7) and 1 == 1

    private fun setState(player: Player, servant: Servant?, trips: Int, away: Boolean) {
        val value =
            (servant?.let { it.ordinal + 1 } ?: 0) or
                (trips.coerceIn(0, 15) shl 3) or
                ((if (away) 1 else 0) shl 7)
        VarPlayerIntMapSetter.set(player, PohServantVarps.state, value)
    }

    /* The Servants' Guild. */

    private suspend fun ProtectedAccess.talk(servant: Servant, npc: Npc) {
        if (PohHouseApi.inHouse(player) && hired(player) == servant) {
            houseTalk(servant, npc, rang = false)
            return
        }
        chatNpc(npc, mesanims.happy, servant.offer)
        when (
            choice3(
                "What can you do?",
                1,
                "Tell me about your previous jobs",
                2,
                "You're hired!",
                3,
            )
        ) {
            1 -> {
                chatPlayer(mesanims.neutral, "What can you do?")
                for (line in servant.can) chatNpc(npc, mesanims.neutral, line)
            }
            2 -> {
                chatPlayer(mesanims.neutral, "Tell me about your previous jobs.")
                for (line in servant.jobs) chatNpc(npc, mesanims.neutral, line)
            }
            3 -> hire(servant, npc)
        }
    }

    private suspend fun ProtectedAccess.hire(servant: Servant, npc: Npc) {
        when {
            player.constructionLvl < servant.level -> {
                chatNpc(
                    npc,
                    mesanims.neutral,
                    servant.tooLow.replace("[level]", player.constructionLvl.toString()),
                )
                return
            }
            hired(player) != null -> {
                mesbox("You already have a servant.")
                return
            }
            PohHouseApi.bedroomsWithBeds(player) < 2 -> {
                mesbox("You need a second bedroom with a bed for your servant to sleep in.")
                return
            }
            invTotal(inv, PohServantObjs.coins) < servant.fee -> {
                chatPlayer(
                    mesanims.neutral,
                    "You're hired... well, I don't have the money on me, but can I owe you? I'm good for it, honest.",
                )
                chatNpc(npc, mesanims.neutral, servant.noMoney)
                return
            }
        }
        invDel(inv, PohServantObjs.coins, count = servant.fee)
        setState(player, servant, trips = 0, away = false)
        chatPlayer(mesanims.happy, "You're hired!")
        chatNpc(npc, mesanims.happy, servant.hired)
    }

    private suspend fun ProtectedAccess.talkChief(npc: Npc) {
        chatNpc(npc, mesanims.happy, "Welcome to the Ardougne Domestic Service Agency!")
        val has = hired(player) != null
        val picked =
            choice3(
                if (has) "I'd like to dismiss my servant, please." else "Tell me about servants.",
                1,
                "Can I hire a servant?",
                2,
                "Thank you.",
                3,
            )
        when (picked) {
            1 ->
                if (has) {
                    chatPlayer(mesanims.neutral, "I'd like to dismiss my servant, please.")
                    chatNpc(npc, mesanims.sad, "Oh dear, are you sure?")
                    if (
                        choice2(
                            "Yes, I want to dismiss my servant.",
                            true,
                            "No, I'll keep my servant for now.",
                            false,
                        )
                    ) {
                        chatPlayer(mesanims.neutral, "Yes, I want to dismiss my servant.")
                        fire(player)
                        chatNpc(npc, mesanims.neutral, "Very well, you no longer have a servant.")
                    } else {
                        chatPlayer(mesanims.neutral, "No, I'll keep my servant for now.")
                    }
                } else {
                    chatPlayer(mesanims.neutral, "Tell me about servants.")
                    for (line in CHIEF_ABOUT) chatNpc(npc, mesanims.neutral, line)
                }
            2 -> {
                chatPlayer(mesanims.neutral, "Can I hire a servant?")
                when {
                    PohHouseApi.bedroomsWithBeds(player) < 2 ->
                        chatNpc(npc, mesanims.neutral, CHIEF_NO_ROOM)
                    has ->
                        chatNpc(
                            npc,
                            mesanims.neutral,
                            "According to our records, one of our people is already working for you. If you want to hire a different one you will have to dismiss them.",
                        )
                    else ->
                        chatNpc(
                            npc,
                            mesanims.happy,
                            "Certainly! We have a number of servants here now looking for work. Why not have a chat to them and see which one you would like to hire?",
                        )
                }
            }
            else -> chatPlayer(mesanims.neutral, "Thank you.")
        }
    }

    /**
     * Wiki "Servant": "Any items that the servant is holding will be deposited in the bank if the
     * player leaves the house or if the servant is fired." A trip under way ends here: its goods
     * are banked at once and its queue is cleared, so it can't come back later (or carry a new
     * servant's goods home early).
     */
    private fun fire(player: Player) {
        removeFromHouse(player)
        player.clearQueue(PohServantQueues.trip)
        setState(player, null, trips = 0, away = false)
        pending.remove(player.goodsKey)?.let { hold(player, it) }
        // Fired in a dialogue (the Chief servant, or "You're fired!"): its modal is still open, so
        // the bank (a protected inv) can't be written yet. The goods are banked once the dialogue
        // ends (the trip queue waits for protected access), else at once.
        if (player.isAccessProtected) {
            player.longQueueDiscard(PohServantQueues.trip, 1, FIRED_SETTLE)
        } else {
            settleFired(player)
        }
    }

    private fun settleFired(player: Player) {
        deliver(player, toInv = false, dropAt = openGround(player))
    }

    /* In the house. */

    private fun spawnInHouse(player: Player, arrive: CoordGrid) {
        removeFromHouse(player)
        val servant = hired(player) ?: return
        if (away(player) || PohHouseApi.bedroomsWithBeds(player) < 2) return
        val npc = Npc(npcTypes[servant.npc()], arrive.translate(1, 0))
        npcRepo.add(npc, HOUSE_LIFETIME)
        inHouse[player.uid.packed] = npc
    }

    private fun removeFromHouse(player: Player) {
        val npc = inHouse.remove(player.uid.packed) ?: return
        if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    private suspend fun ProtectedAccess.ring() {
        val servant = hired(player)
        if (servant == null || away(player)) {
            mes("Nobody answers the bell.") // Authored.
            return
        }
        // The servant comes to the bell: (re)placed beside the player.
        spawnInHouse(player, player.coords)
        val here = inHouse[player.uid.packed] ?: return
        houseTalk(servant, here, rang = true)
    }

    private suspend fun ProtectedAccess.houseTalk(servant: Servant, npc: Npc, rang: Boolean) {
        if (away(player)) return
        chatNpc(npc, mesanims.neutral, if (rang) servant.rang else servant.yes)
        if (trips(player) >= TRIPS_PER_FEE && !payWages(servant, npc)) return
        val bank = "Go to the bank..."
        val sawmill = "Go to the sawmill..."
        val options =
            listOfNotNull(bank, if (servant.sawmill) sawmill else null, "You're fired!", "Nothing.")
        when (options.getOrNull(menu("Select an Option", hotkeys = true, choices = options))) {
            bank -> fetch(servant, npc)
            sawmill -> sawmill(servant, npc)
            "You're fired!" -> {
                chatPlayer(mesanims.angry, "You're fired!")
                chatNpc(npc, mesanims.sad, servant.fired)
                fire(player)
            }
        }
    }

    /** Wages every [TRIPS_PER_FEE] trips: the money bag first, then the inventory. */
    private suspend fun ProtectedAccess.payWages(servant: Servant, npc: Npc): Boolean {
        val bag = vars[PohServantVarps.moneybag]
        if (bag >= servant.fee) {
            VarPlayerIntMapSetter.set(player, PohServantVarps.moneybag, bag - servant.fee)
            setState(player, servant, trips = 0, away = false)
            mes("Your servant takes their fee from the money bag.") // Authored.
            return true
        }
        chatNpc(
            npc,
            mesanims.neutral,
            "If you do not pay me I will have to give you my notice. My fee is ${"%,d".format(servant.fee)} coins.",
        )
        val picked =
            choice3(
                "Okay, here's ${"%,d".format(servant.fee)} coins.",
                1,
                "I'll pay you later.",
                2,
                "You're fired!",
                3,
            )
        when (picked) {
            1 -> {
                if (invTotal(inv, PohServantObjs.coins) < servant.fee) {
                    mes("You don't have enough coins.") // Authored.
                    return false
                }
                invDel(inv, PohServantObjs.coins, count = servant.fee)
                setState(player, servant, trips = 0, away = false)
                chatNpc(npc, mesanims.happy, "Thank you.")
                return true
            }
            3 -> {
                chatPlayer(mesanims.angry, "You're fired!")
                chatNpc(npc, mesanims.neutral, "Very well.")
                fire(player)
            }
        }
        return false
    }

    private suspend fun ProtectedAccess.fetch(servant: Servant, npc: Npc) {
        val names = PohServantObjs.materials.map { objTypes[it].name }
        val picked =
            menu("Bring something from the bank", hotkeys = true, choices = names + "Cancel")
        val material = PohServantObjs.materials.getOrNull(picked) ?: return
        val wanted = countDialog("Enter amount:").coerceAtMost(servant.capacity)
        if (wanted <= 0) return
        val have = invTotal(bank, material)
        if (have <= 0) {
            mes(
                "You don't have any ${objTypes[material].name.lowercase()} in your bank."
            ) // Authored.
            return
        }
        val count = minOf(wanted, have)
        invDel(bank, material, count = count, strict = false)
        leave(servant, npc, material, count)
    }

    private suspend fun ProtectedAccess.sawmill(servant: Servant, npc: Npc) {
        val (log, plank) =
            PohServantObjs.sawmill.entries.firstOrNull { invTotal(inv, it.key) > 0 }?.toPair()
                ?: run {
                    chatNpc(
                        npc,
                        mesanims.neutral,
                        "Certainly. If you would care to give me the logs?",
                    )
                    return
                }
        val fee = PohServantObjs.fees.getValue(plank)
        val affordable = invTotal(inv, PohServantObjs.coins) / fee
        val count = minOf(invTotal(inv, log), servant.capacity, affordable)
        if (count <= 0) {
            mes("You need ${"%,d".format(fee)} coins per plank for the sawmill.") // Authored.
            return
        }
        invDel(inv, log, count = count, strict = false)
        invDel(inv, PohServantObjs.coins, count = count * fee)
        leave(servant, npc, plank, count)
    }

    /** The servant goes, carrying [count] x [obj] back after their trip. */
    private fun ProtectedAccess.leave(servant: Servant, npc: Npc, obj: ObjType, count: Int) {
        depart(player, servant, obj, count)
    }

    /**
     * The trip is a discardable queue (longQueueDiscard): a Normal queue held the logout back for
     * the whole trip (PlayerLogoutProcess waits on every queue but LongDiscard; Rick: 100 ticks,
     * backlog#19). What the servant carries is settled by [settleOnLogout] instead.
     */
    private fun depart(player: Player, servant: Servant, obj: ObjType, count: Int) {
        // An earlier trip's goods still in flight are kept, never overwritten (backlog#1204).
        pending.remove(player.goodsKey)?.let { hold(player, it) }
        setState(player, servant, trips = trips(player) + 1, away = true)
        removeFromHouse(player)
        pending[player.goodsKey] = obj to count
        player.longQueueDiscard(PohServantQueues.trip, servant.tripTicks, obj.id)
        player.mes("Your servant sets off.") // Authored.
    }

    /** [PohServantTrips.send]: the hired servant, if home, leaves with the goods. */
    private fun send(player: Player, obj: ObjType, count: Int): Boolean {
        val servant = hired(player) ?: return false
        if (away(player) || count <= 0) return false
        depart(player, servant, obj, count)
        return true
    }

    /**
     * Goods on their way back, by [goodsKey]: the userId, which a relog keeps (the slot uid
     * doesn't); a uid stand-in where it was never set (engine test scopes), as Pets' petKey.
     */
    private val pending = HashMap<Long, Pair<ObjType, Int>>()

    /**
     * Goods the servant holds because nothing could take them (a full bank and inventory, inside
     * the house or at a logout), by [goodsKey]; handed over by [deliver]. In memory only.
     */
    private val held = HashMap<Long, MutableList<Pair<ObjType, Int>>>()

    private fun hold(player: Player, goods: Pair<ObjType, Int>) {
        held.getOrPut(player.goodsKey) { ArrayList() } += goods
    }

    /**
     * Where goods nobody can take may be dropped: the player's tile, but never in an instance (the
     * house is one, rebuilt as a new region on every entry, so a drop there is gone once the player
     * leaves). Null: the servant holds on to them.
     */
    private fun openGround(player: Player): CoordGrid? =
        if (RegionRegistry.inWorkingArea(player.coords)) null else player.coords

    private val Player.goodsKey: Long
        get() = runCatching { userId }.getOrElse { -1L - uid.packed }

    /**
     * Logout mid-trip (the trip queue is discarded): the goods go into the bank and the servant is
     * home again (the saved away bit is cleared), so nothing is lost and the servant answers on
     * the next visit. The fee and the materials were already paid when the servant left; this
     * completes that trip.
     *
     * Wiki "Servant" (Payment): items the servant holds are deposited in the bank if the player
     * leaves the house. The page says nothing about logging out: treating a logout as leaving the
     * house is authored. A bank that can't take it all: the rest goes into the inventory (authored).
     * Neither can take it (a full bank and a full inventory): the servant holds the rest
     * ([held]; authored, the Wiki has servants keeping "items to claim" but says nothing of a full
     * bank) and it's handed over at the next login (see [settleOnLogin]). That is in memory only:
     * a server restart before then loses it (backlog#1204; keeping it needs a save-format change).
     */
    private fun settleOnLogout(player: Player) {
        val goods = pending.remove(player.goodsKey)
        if (goods != null) {
            val servant = hired(player)
            val paid = if (servant == null) 0 else trips(player)
            setState(player, servant, trips = paid, away = false)
            hold(player, goods)
        }
        deliver(player, toInv = true, bankFirst = true, dropAt = null)
    }

    /** Goods held over a logout (nowhere to put them) are handed over on login. */
    private fun settleOnLogin(player: Player) {
        deliver(player, toInv = true, bankFirst = true, dropAt = openGround(player))
    }

    private fun ProtectedAccess.tripBack() {
        val goods = pending.remove(player.goodsKey) ?: return
        hold(player, goods)
        val servant = hired(player)
        if (servant != null) setState(player, servant, trips = trips(player), away = false)
        val inHouseNow = PohHouseApi.inHouse(player)
        deliver(player, toInv = inHouseNow, dropAt = openGround(player))
        if (inHouseNow && servant != null) {
            spawnInHouse(player, player.coords)
            mes("Your servant returns with your goods.") // Authored.
        }
    }

    /**
     * Hands over the goods in [held]: into the inventory (when [toInv]) and the bank, in that order
     * or bank first ([bankFirst]). Whatever neither can take (backlog#1204: both full) is dropped
     * at [dropAt] (the repo's overflow convention, invAddOrDrop) or, where that's null (in the
     * house, at a logout), the servant keeps holding it. Authored: the Wiki doesn't say. Nothing
     * is lost in a running server.
     */
    private fun deliver(
        player: Player,
        toInv: Boolean,
        bankFirst: Boolean = false,
        dropAt: CoordGrid?,
    ) {
        val goods = held.remove(player.goodsKey) ?: return
        val bank = player.invMap.getOrPut(invTypes[invs.bank])
        val kept = ArrayList<Pair<ObjType, Int>>()
        var dropped = false
        for ((obj, count) in goods) {
            var left = count
            if (bankFirst) left -= addUpTo(player, bank, obj, left)
            if (toInv && left > 0) {
                val room = if (objTypes[obj].isStackable) left else player.inv.freeSpace()
                left -= addUpTo(player, player.inv, obj, minOf(left, room))
            }
            if (!bankFirst && left > 0) left -= addUpTo(player, bank, obj, left)
            if (left <= 0) continue
            if (dropAt != null) {
                player.invAddOrDrop(objRepo, obj, count = left, coords = dropAt)
                dropped = true
            } else {
                kept += obj to left
            }
        }
        if (kept.isNotEmpty()) held[player.goodsKey] = kept
        if (dropped) {
            player.mes("Your servant leaves what you have no room for at your feet.") // Authored.
        }
        if (kept.isNotEmpty()) {
            player.mes("Your servant holds on to what you have no room for.") // Authored.
        }
    }

    /** Adds up to [count] x [obj] to [into] (non-strict); returns how many went in. */
    private fun addUpTo(player: Player, into: Inventory, obj: ObjType, count: Int): Int {
        if (count <= 0) return 0
        val type = objTypes[obj]
        val before = into.count(type)
        player.invAdd(into, obj, count = count, strict = false)
        return into.count(type) - before
    }

    /** Fills the servant's money bag ("Use"): add coins from the inventory or take them out. */
    private suspend fun ProtectedAccess.moneyBag() {
        val bag = vars[PohServantVarps.moneybag]
        mes("The money bag holds ${"%,d".format(bag)} coins.") // Authored.
        when (choice3("Put coins in", 1, "Take coins out", 2, "Cancel", 0)) {
            1 -> {
                val held = invTotal(inv, PohServantObjs.coins)
                val count = minOf(countDialog("How many coins?"), held, MONEYBAG_MAX - bag)
                if (count <= 0) return
                invDel(inv, PohServantObjs.coins, count = count)
                VarPlayerIntMapSetter.set(player, PohServantVarps.moneybag, bag + count)
            }
            2 -> {
                val count = minOf(countDialog("How many coins?"), bag)
                if (count <= 0) return
                if (invAdd(inv, PohServantObjs.coins, count = count, strict = false).success) {
                    VarPlayerIntMapSetter.set(player, PohServantVarps.moneybag, bag - count)
                }
            }
        }
    }

    private enum class Servant(
        val npc: () -> NpcType,
        val level: Int,
        val fee: Int,
        val capacity: Int,
        val tripTicks: Int,
        val sawmill: Boolean,
        val offer: String,
        val can: List<String>,
        val jobs: List<String>,
        val tooLow: String,
        val noMoney: String,
        val hired: String,
        val yes: String,
        val rang: String,
        val fired: String,
    ) {
        Rick(
            { PohServantNpcs.rick },
            20,
            500,
            6,
            100,
            false,
            "'Allo mate! Got a job going? Only 500 coins!",
            listOf(
                "I'm a great cook, me! I used to work with a rat-catcher, I used to cook for him. There's a dozen different ways you can cook rat!"
            ),
            listOf(
                "Well, city warder Bravek once threw a chair at me and yelled at me to get him a hangover cure. So I made it and I think it worked, 'cause then he threw another chair at me and that one hit!"
            ),
            "Sorry mate, but I'm not allowed to work for anyone without level 20 Construction. It's a safety 'azard!",
            "Nice try, mate, but I don't start work without cash up front.",
            "Cheers, mate! Look forward to working with you!",
            "Yes, mate?",
            "You rang, mate?",
            "Fair enough, mate.",
        ),
        Maid(
            { PohServantNpcs.maid },
            25,
            1000,
            10,
            50,
            false,
            "Oh! Please hire me! I'm very good, well, I'm not bad, and my fee's only 1000 coins.",
            listOf(
                "Well, I can, um. I can cook meals and make tea and everything, and I can even take things to and from the bank for you. I won't make any mistakes this time and everything will be fine!"
            ),
            listOf(
                "Oh! Oh! I, well, I, er. It wasn't really my fault, I mean, it was, but not really. I mean, how was I to know that that plate was so valuable?",
                "It won't happen again, I promise.",
            ),
            "Oh! Oh dear! I'm terribly sorry, but I'm not allowed to work for anyone unless they have level 25 Construction. If a house is poorly made I might damage it by mistake!",
            "Oh... I'm terribly sorry, but I'd really prefer to be paid before I start work.",
            "Oh! Oh, thank you, thank you!",
            "Yes?",
            "You rang?",
            "Oh! Oh dear...",
        ),
        Cook(
            { PohServantNpcs.cook },
            30,
            3000,
            16,
            28,
            true,
            "You're not aristocracy but I suppose you'd do. Do you want a good cook for 3000 coins?",
            listOf(
                "I am the finest cook in all Gielinor! I can also make good time going to the bank or the sawmill."
            ),
            listOf(
                "I used to be the cook for the old Duke of Lumbridge. Visiting dignitaries praised me for my fine banquets!",
                "But then someone found a rule that said that only one family could hold that post.",
                "Overnight I was fired and replaced by some fool who can't even bake a cake without help!",
            ),
            "Hmph! I don't work for just anyone, you know! I refuse to work for someone who's below level 30 Construction!",
            "Are you having a laugh? No cash up front, no cook.",
            "Alright. I can start work immediately.",
            "What?",
            "You rang?",
            "Hmph!",
        ),
        Butler(
            { PohServantNpcs.butler },
            40,
            5000,
            20,
            20,
            true,
            "Good day. Would you care to hire a good butler for 5000 coins?",
            listOf(
                "I can fulfill all your domestic service needs with efficiency and impeccable manners. I hate to boast, but I can say with confidence that no mortal can make trips to the bank faster than me."
            ),
            listOf(
                "From a humble beginning as a dish-washer I have worked my way up through the ranks of domestic service in the households of nobles from Varrock and Ardougne.",
                "I have usually worked in the large households of the aristocracy, but now that a number of private persons are building their own houses I decided to offer them my services.",
            ),
            "I must respectfully decline. I offer a very exclusive service and will only work for people with over level 40 Construction.",
            "I regret that I cannot agree to begin my duties until I have been paid.",
            "Thank you. I can start work immediately.",
            "Yes?",
            "You rang?",
            "Very well.",
        ),
        DemonButler(
            { PohServantNpcs.demon },
            50,
            10000,
            26,
            12,
            true,
            "Greetings! I am Alathazdrar, butler to the Demon Lords, and I offer thee my services for a mere 10000 coins!",
            listOf(
                "I have learned my trade under the leash of some of the harshest masters of the Demon Dimensions. I can cook to satisfy the most infernal stomachs, and fly on wings of flame to deposit thine items in the bank or bring",
                "planks from the sawmill in seconds.",
            ),
            listOf(
                "For millennia I have served and waited on the mighty Demon Lords of the Infernal Dimensions.",
                "But the incessant shadows and hellfire weary me, so I have come to serve mortal masters in the realms of light.",
            ),
            "You, a mere mortal with level [level] Construction, wish to employ ME, butler to Great Ones of the Outer Darkness? Ha ha ha! I refuse to work for anyone below level 50 Construction.",
            "I regret, Master, that I must insist on payment up front.",
            "I shall devote my every art to thy service, my Master.",
            "Yes, Master?",
            "Thou rang, Master?",
            "As thou wishest, Master.",
        ),
    }

    private companion object {
        const val TRIPS_PER_FEE = 8
        /** The trip queue's arg for banking a fired servant's goods (trips carry an obj id). */
        const val FIRED_SETTLE = -1
        const val HOUSE_LIFETIME = Int.MAX_VALUE
        const val MONEYBAG_MAX = 1_000_000_000

        val CHIEF_ABOUT =
            listOf(
                "Do you need help around your house? Our trained, efficient workers are ready to serve you.",
                "They can cook meals for you and your friends, make tea, serve drinks, greet guests, and even take items to and from the bank for you.",
                "The more expensive servants will be able to make trips to the bank more quickly. Some of them can also go to the sawmill to change logs to planks for you.",
                "Remember, you'll need to keep paying your servant. You pay them once when you hire them, and then they'll periodically ask for wages. You can dismiss your servant at any time.",
            )
        const val CHIEF_NO_ROOM =
            "First you'll need to make sure you have a servant's room. A servant will automatically take the second-best bedroom, leaving the best for yourself, of course! So you will need to build two bedrooms in your house."
    }
}

/**
 * The servant's bank / sawmill trip, bound by [PohServants] at startup: [send] is what the house
 * dialogue does once the goods are taken (bank) or the logs and fee paid (sawmill). Public so the
 * integration tests can start a trip without the house dialogue (the npc and its menus need a built
 * house with two bedrooms).
 */
object PohServantTrips {
    /** The hired servant, if home, leaves carrying `count` x `obj`; false if none could go. */
    var send: (Player, ObjType, Int) -> Boolean = { _, _, _ -> false }

    /** Fires the hired servant (the "You're fired!" / Chief servant dismissal). */
    var fire: (Player) -> Unit = {}
}

/** Construction's house, for the servants (set up by [Construction] at startup). */
internal object PohHouseApi {
    var bedroomsWithBeds: (Player) -> Int = { 0 }
    var inHouse: (Player) -> Boolean = { false }
    var inBuildMode: (Player) -> Boolean = { false }
    /** The middle tile of each menagerie with a pet house built, in the player's live house. */
    var menageries: (Player) -> List<CoordGrid> = { emptyList() }
    /** Every loc on a furniture hotspot tile in the player's live house. */
    var furnitureLocs: (Player) -> List<LocInfo> = { emptyList() }
    /** Called with the player and their arrival tile after entering their house. */
    val onEnter = ArrayList<(Player, CoordGrid) -> Unit>()
    val onLeave = ArrayList<(Player) -> Unit>()
    /** House Options "Call Servant" (bound by [PohServants]). */
    var callServant: suspend (ProtectedAccess) -> Unit = {}
}

internal object PohServantNpcs : NpcReferences() {
    val rick = find("poh_servant_dogsbody")
    val maid = find("poh_servant_waiter_woman")
    val cook = find("poh_servant_cook_woman")
    val butler = find("poh_servant_maitre_d_man")
    val demon = find("poh_servant_demon")
    val chief = find("poh_chief_servant")
}

object PohServantLocs : LocReferences() {
    val bellpulls = listOf(find("poh_bellpull_1"), find("poh_bellpull_2"), find("poh_bellpull_3"))
    val moneybag = find("poh_servant_moneybag")
}

internal object PohServantObjs : ObjReferences() {
    val coins = find("coins")

    /** Wiki: what a servant fetches from the bank. */
    val materials =
        listOf(
            find("woodplank"),
            find("plank_oak"),
            find("plank_teak"),
            find("plank_mahogany"),
            find("softclay"),
            find("limestonebrick"),
            find("steel_bar"),
            find("cloth"),
            find("gold_leaf"),
            find("marble_block"),
            find("poh_magic_crystal"),
        )

    private val sawmillPairs =
        listOf(
            find("logs") to find("woodplank"),
            find("oak_logs") to find("plank_oak"),
            find("teak_logs") to find("plank_teak"),
            find("mahogany_logs") to find("plank_mahogany"),
        )

    /** Built after type resolution (hashed type keys are unresolved at init). */
    val sawmill by lazy { sawmillPairs.toMap() }

    /** The sawmill's fee per plank (Sawmill.kt, Wiki). */
    private val feesPairs =
        listOf(
            find("woodplank") to 100,
            find("plank_oak") to 250,
            find("plank_teak") to 500,
            find("plank_mahogany") to 1500,
        )

    /** Built after type resolution (hashed type keys are unresolved at init). */
    val fees: Map<ObjType, Int> by lazy { feesPairs.toMap() }
}

internal object PohServantVarpBuilds : VarpBuilder() {
    init {
        build("poh_servant")
        build("poh_servant_moneybag")
    }
}

/** Saved per character (skilling 65691-65692). */
internal object PohServantVarps : VarpReferences() {
    val state = find("poh_servant")
    val moneybag = find("poh_servant_moneybag")
}

/** Custom queue (skilling 65519): the servant's trip back. */
internal object PohServantQueues : QueueReferences() {
    val trip = find("poh_servant_trip")
}

/** The Servants' Guild, East Ardougne (Wiki map 2667, 3332). */
object PohServantSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<PohServants>("servants_guild_npcs.toml")
    }
}
