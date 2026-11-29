package org.rsmod.content.minigames.mta

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.invtx.invDel
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.ui.ifSetHide
import org.rsmod.api.player.ui.ifSetText
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.content.skills.magic.utility.AlchemyHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

// Authored: this whole file is new for branch 2 (feat/mta-alchemy).
/**
 * Mage Training Arena, branch 2: the Alchemists' Playground (OSRS Wiki: Mage Training
 * Arena/Alchemists' Playground, Alchemy Guardian, Transcript:Alchemy Guardian, Coin Collector).
 *
 * - Six cupboards (the cache places magictraining_alchem_cupboard0..5, open by default since the
 *   2024 rework): Search takes one of that cupboard's item, Take-5 takes up to five. Going
 *   clockwise (0..2 up the west wall, 3..5 down the east wall) they always hold leather boots,
 *   adamant kiteshield, adamant med helm, emerald, rune longsword and nothing, in that order; every
 *   60 seconds the order is rotated to a new starting cupboard and the five items are given a new
 *   shuffle of the values 1, 5, 8, 15 and 30 coins. Sometimes one item is free to convert (no runes
 *   used). The world shares one rotation, like the real game.
 * - Low and High Level Alchemy on an arena item pay that many arena coins (magictraining_coins),
 *   the same for both spells, through [AlchemyHooks]; Low gets High's cooldown in here.
 * - The values table is the magictraining_alchem overlay: the five costs, a green arrow next to the
 *   free item and your Alchemist points (opened by [MtaArenaScript]'s HUD pass).
 * - Coin Collector: 1 Alchemist point per 100 coins plus a (remainder)% chance of one more (2024
 *   change), 2 Magic xp per coin and 10 coins per 100 into the bank. Real coins (an infinite money
 *   bag) are taken with the Wiki's message and earn nothing.
 * - Leaving by any route or logging out deposits the coins automatically; leaving also takes the
 *   arena items (inventory and worn). After a logout you are still in the room, so items stay.
 * - Coins and coin pouches can't be taken in (checked at the portal by [MtaArenaScript]).
 * - The Alchemy Guardian (2x2, static in the middle of the hall) has the Wiki transcript and
 *   announces each change overhead.
 */
class MtaAlchemyScript
@Inject
constructor(
    private val playerList: PlayerList,
    private val npcList: NpcList,
    private val random: GameRandom,
    private val invTypes: InvTypeList,
) : PluginScript() {
    /** Players seen inside the room last cycle (identity-keyed). */
    private val inside = HashSet<Player>()

    /** Players who left and still need their coins / items settled (retried each cycle). */
    private val pending = HashSet<Player>()

    private var cycle = 0

    override fun ScriptContext.startup() {
        for ((index, pair) in MtaAlchemyLocs.cupboards.withIndex()) {
            for (cupboard in pair) {
                if (!isLocOpBound(cupboard, 1)) onOpLoc1(cupboard) { takeFrom(index, 1) }
                if (!isLocOpBound(cupboard, 2)) onOpLoc2(cupboard) { takeFrom(index, TAKE_MANY) }
            }
        }
        if (!isLocOpBound(MtaAlchemyLocs.coin_collector, 1)) {
            onOpLoc1(MtaAlchemyLocs.coin_collector) { depositAtCollector() }
        }
        if (!isNpcOpBound(MtaAlchemyNpcs.guardian, 1)) {
            onOpNpc1(MtaAlchemyNpcs.guardian) { guardian(it.npc) }
        }
        AlchemyHooks.override { access, obj, _ -> alchemyAnswer(access, obj) }
        onEvent<GameLifecycle.LateCycle> { tick() }
        onPlayerLogout {
            // The 2024 change: logging out keeps your progress, so the coins are deposited. Items
            // stay only if you log out inside the room (e.g. not after a pending teleport out).
            val stay = MtaAlchemy.inRoom(player.coords)
            MtaAlchemy.settle(player, bankOf(player), random.of(100), takeItems = !stay)
            inside -= player
            pending -= player
            MtaAlchemy.hudClosed(player)
        }
    }

    /* The rotation and leaving the room */

    private fun tick() {
        if (cycle == 0) {
            MtaAlchemy.rotate(random)
        }
        cycle++
        if (cycle % ROTATION_TICKS == ROTATION_TICKS - ANNOUNCE_TICKS) {
            guardianSay("The costs are changing!")
        } else if (cycle % ROTATION_TICKS == 0) {
            MtaAlchemy.rotate(random)
            MtaAlchemy.freeItem()?.let { guardianSay("The ${it.spoken} is free to convert!") }
            MtaAlchemy.refreshAll()
        }
        for (player in playerList) {
            if (MtaAlchemy.inRoom(player.coords)) {
                inside += player
            } else if (inside.remove(player)) {
                pending += player
            }
        }
        if (pending.isNotEmpty()) {
            pending.removeIf { MtaAlchemy.settle(it, bankOf(it), random.of(100), takeItems = true) }
        }
    }

    private fun bankOf(player: Player): Inventory = player.invMap.getOrPut(invTypes[invs.bank])

    private fun guardianSay(text: String) {
        for (npc in npcList) {
            if (npc.type.id == MtaAlchemyNpcs.guardian.id && npc.isVisible && MtaAlchemy.inRoom(npc.coords)) {
                npc.say(text)
            }
        }
    }

    /* Cupboards */

    private fun ProtectedAccess.takeFrom(cupboard: Int, max: Int) {
        val item = MtaAlchemy.itemAt(cupboard)
        if (item == null) {
            // Authored (not Wiki): the empty cupboard's message isn't documented.
            mes("The cupboard is empty.")
            return
        }
        val count = minOf(max, inv.freeSpace())
        if (count <= 0) {
            // Authored (not Wiki).
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, item.obj, count)
    }

    /* Coin Collector */

    private fun ProtectedAccess.depositAtCollector() {
        val fake = invTotal(inv, objs.coins)
        if (fake > 0) {
            invDel(inv, objs.coins, fake)
            mes("You didn't create those coins from the items in this room!")
            return
        }
        if (invTotal(inv, MtaAlchemyObjs.coins) == 0) {
            // Authored (not Wiki).
            mes("You don't have any coins to deposit.")
            return
        }
        // ProtectedAccess.random (the game's GameRandom) for the bonus-point roll.
        MtaAlchemy.settle(player, bank, random.of(100), takeItems = false)
    }

    /* Alchemy (AlchemyHooks) */

    private fun alchemyAnswer(access: ProtectedAccess, obj: ObjType): AlchemyHooks.Answer? {
        if (obj.id == MtaAlchemyObjs.coins.id) {
            return AlchemyHooks.Answer.Refuse("Coins are already made of gold.")
        }
        val item = MtaAlchemyItem.entries.firstOrNull { it.obj.id == obj.id } ?: return null
        if (!MtaAlchemy.inRoom(access.player.coords)) {
            // Arena items never leave the room; one somehow outside is simply worth nothing.
            return AlchemyHooks.Answer.Pay(MtaAlchemyObjs.coins, 0, free = false)
        }
        return AlchemyHooks.Answer.Pay(
            MtaAlchemyObjs.coins,
            MtaAlchemy.value(item),
            free = MtaAlchemy.freeItem() == item,
        )
    }

    /* Alchemy Guardian (Transcript:Alchemy Guardian) */

    private suspend fun ProtectedAccess.guardian(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Hi.")
            chatNpc(neutral, "Greetings young one. What wisdom do you seek?")
            guardianOptions()
        }
    }

    private suspend fun Dialogue.guardianOptions() {
        while (true) {
            val choice =
                choice4(
                    "What do I have to do in this room?",
                    1,
                    "How will I be rewarded?",
                    2,
                    "Got any tips that may help me?",
                    3,
                    "Thanks, bye!",
                    4,
                )
            when (choice) {
                1 -> {
                    chatPlayer(quiz, "What do I have to do in this room?")
                    chatNpc(
                        neutral,
                        "In this room you will see various cupboards. It is your task to search " +
                            "the cupboards to find items to turn into gold using your low or high " +
                            "alchemy spells. You can deposit the money in the receptacle at the end of the",
                    )
                    chatNpc(
                        neutral,
                        "hall in order to receive your Alchemist Pizazz Points. This money is used " +
                            "for the upkeep of the training arena as well as magic shops all around " +
                            "Gielinor. Keep an eye on the costs of each item as these will change",
                    )
                    chatNpc(
                        neutral,
                        "from time-to-time, as will the location of the items. Occasionally one of " +
                            "the items will be indicated as costing no runestones to convert to money.",
                    )
                }
                2 -> {
                    chatPlayer(quiz, "How will I be rewarded?")
                    chatNpc(
                        neutral,
                        "You will get magic experience from casting the alchemist spells, as well " +
                            "as 1 Alchemist Pizazz Point for every 100 coins you deposit, and 10% of " +
                            "the coins you deposit will be given to you as you leave. Keep in mind that you",
                    )
                    chatNpc(neutral, "will not be able to take more than 1000 coins back out with you.")
                }
                3 -> {
                    chatPlayer(quiz, "Got any tips that may help me?")
                    chatNpc(
                        neutral,
                        "You must remember to keep an eye on the various costs of the items. If you " +
                            "watch the movements of the other players, you might be able to guess " +
                            "which are the best places to visit. You will get 1 Pizazz Point for",
                    )
                    chatNpc(neutral, "every 100 coins, so if you have 190 coins, why not get an extra 10?")
                    chatPlayer(neutral, "I see.")
                    chatNpc(
                        neutral,
                        "Oh, and a word of warning: should you decide to leave this room by a method " +
                            "other than the exit portals, you will be teleported to the entrance and " +
                            "have any items that you picked up in the room removed, but the gold",
                    )
                    chatNpc(neutral, "coins and Pizazz points you earned will be granted.")
                }
                else -> {
                    chatPlayer(neutral, "Thanks, bye!")
                    chatNpc(neutral, "Use what you've learned, young one.")
                    return
                }
            }
        }
    }

    private companion object {
        /** The Wiki: values and positions change once a minute (100 ticks) since May 2024. */
        const val ROTATION_TICKS = 100

        /** "The costs are changing!" comes just before the change. */
        const val ANNOUNCE_TICKS = 5

        const val TAKE_MANY = 5
    }
}

/** The five arena items in the cupboards' clockwise order (and the values table's row order). */
internal enum class MtaAlchemyItem(val obj: ObjType, val spoken: String) {
    // The guardian's overhead names, spelled as in the Wiki transcript.
    LeatherBoots(MtaAlchemyObjs.leather_boots, "leather boots"),
    AdamantKiteshield(MtaAlchemyObjs.adamant_kiteshield, "adamant kite shield"),
    AdamantMedHelm(MtaAlchemyObjs.adamant_med_helm, "adamant medium helm"),
    Emerald(MtaAlchemyObjs.emerald, "emerald"),
    RuneLongsword(MtaAlchemyObjs.rune_longsword, "rune long sword"),
}

/** The room's shared state: the rotation, the values table HUD and settling coins/items. */
internal object MtaAlchemy {
    private val VALUES = intArrayOf(1, 5, 8, 15, 30)

    /** Clockwise slot -> item; the sixth (index 5) is the empty cupboard. */
    private const val SLOTS = 6

    /** Which slot of the sequence cupboard 0 shows. */
    private var offset = 0
    private val values = IntArray(MtaAlchemyItem.entries.size) { VALUES[it] }
    private var free: MtaAlchemyItem? = null

    /** Players whose values table is open (identity-keyed; cleared on logout and leaving). */
    private val hud = HashSet<Player>()

    fun inRoom(coords: CoordGrid): Boolean =
        coords.level == ROOM_LEVEL &&
            coords.x in ROOM_MIN_X..ROOM_MAX_X &&
            coords.z in ROOM_MIN_Z..ROOM_MAX_Z

    fun itemAt(cupboard: Int): MtaAlchemyItem? = MtaAlchemyItem.entries.getOrNull((cupboard + offset) % SLOTS)

    fun value(item: MtaAlchemyItem): Int = values[item.ordinal]

    fun freeItem(): MtaAlchemyItem? = free

    /** New starting cupboard (never the same as before), a new value shuffle, maybe a free item. */
    fun rotate(random: GameRandom) {
        offset = (offset + 1 + random.of(SLOTS - 1)) % SLOTS
        val shuffled = VALUES.toMutableList()
        for (i in shuffled.indices.reversed()) {
            val j = random.of(i + 1)
            val swap = shuffled[i]
            shuffled[i] = shuffled[j]
            shuffled[j] = swap
        }
        for (i in values.indices) values[i] = shuffled[i]
        // Authored (not Wiki): the Wiki only says "occasionally"; one rotation in three here.
        free = if (random.randomBoolean(FREE_CHANCE)) random.pick(MtaAlchemyItem.entries) else null
    }

    /* Values table (magictraining_alchem) */

    fun isHudOpen(player: Player): Boolean = player in hud

    fun hudOpened(player: Player) {
        hud += player
        refresh(player)
    }

    fun hudClosed(player: Player) {
        hud -= player
    }

    fun refreshAll() {
        for (player in hud) refresh(player)
    }

    fun refresh(player: Player) {
        if (player !in hud) {
            return
        }
        for (item in MtaAlchemyItem.entries) {
            player.ifSetText(MtaAlchemyComponents.costs[item.ordinal], value(item).toString())
            player.ifSetHide(MtaAlchemyComponents.arrows[item.ordinal], free != item)
        }
        player.ifSetText(MtaAlchemyComponents.points, MtaPoints.get(player, MtaRoom.Alchemist).toString())
    }

    /* Depositing */

    /** Points for [coins]: 1 per 100, plus one more when [roll] (0..99) is under the remainder. */
    fun pointsFor(coins: Int, roll: Int): Int = coins / COINS_PER_POINT + if (roll < coins % COINS_PER_POINT) 1 else 0

    /**
     * Deposits every arena coin the player holds (points, Magic xp, the 10% coin reward into
     * [bank]) and, when [takeItems], removes the arena items from the inventory and worn
     * equipment. Returns false when the player's inventories are locked this cycle (try again).
     */
    fun settle(player: Player, bank: Inventory, roll: Int, takeItems: Boolean): Boolean {
        if (player.isAccessProtected) {
            return false
        }
        val coins = count(player.inv, MtaAlchemyObjs.coins)
        if (coins > 0) {
            if (player.invDel(player.inv, MtaAlchemyObjs.coins, coins).failure) {
                return false
            }
            val points = player.minigamePoints(pointsFor(coins, roll))
            MtaPoints.add(player, MtaRoom.Alchemist, points)
            player.statAdvance(stats.magic, coins * XP_PER_COIN)
            payReward(player, bank, coins / COINS_PER_REWARD)
            // Authored (not Wiki): the deposit message isn't documented.
            player.mes("You deposit $coins coins and receive $points Alchemist Pizazz Points.")
            refresh(player)
            MtaHud.refresh(player)
        }
        if (takeItems) {
            for (item in MtaAlchemyItem.entries) {
                for (inv in listOf(player.inv, player.worn)) {
                    val held = count(inv, item.obj)
                    if (held > 0 && player.invDel(inv, item.obj, held, strict = false).failure) {
                        return false
                    }
                }
            }
        }
        return true
    }

    /**
     * The coin reward goes to the bank (the Wiki). If the bank and inventory are both full it waits
     * in magictraining_alchem_coinreward (10 bits) and is paid with the next deposit.
     */
    private fun payReward(player: Player, bank: Inventory, reward: Int) {
        val owed = reward + player.vars[MtaAlchemyVarbits.coinreward]
        if (owed <= 0) {
            return
        }
        val paid =
            player.invAdd(bank, objs.coins, owed).success || player.invAdd(player.inv, objs.coins, owed).success
        VarPlayerIntMapSetter.set(player, MtaAlchemyVarbits.coinreward, if (paid) 0 else owed.coerceAtMost(REWARD_CAP))
    }

    private fun count(inv: Inventory, obj: ObjType): Int =
        inv.objs.sumOf { if (it != null && it.id == obj.id) it.count else 0 }

    private const val FREE_CHANCE = 3
    private const val COINS_PER_POINT = 100
    private const val COINS_PER_REWARD = 10
    private const val XP_PER_COIN = 2.0
    private const val REWARD_CAP = 1023

    /** The Alchemists' Playground (level 2; the other rooms are on levels 0, 1 or further north). */
    private const val ROOM_LEVEL = 2
    private const val ROOM_MIN_X = 3350
    private const val ROOM_MAX_X = 3380
    private const val ROOM_MIN_Z = 9615
    private const val ROOM_MAX_Z = 9655
}
