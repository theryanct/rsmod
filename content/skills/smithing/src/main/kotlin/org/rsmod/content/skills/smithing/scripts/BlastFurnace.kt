package org.rsmod.content.skills.smithing.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseSmithingLvl
import org.rsmod.api.player.stat.smithingLvl
import org.rsmod.api.player.ui.SkillMultiProduct
import org.rsmod.api.player.ui.SkillMultiVerb
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Blast Furnace, Keldagrim (OSRS Wiki), played solo with the coffer: while the coffer holds coins
 * the dwarves run the belt, pump and stove (12 gp per tick drained while in the basement), so
 * Put-ore-on sends the inventory's ore and coal into the pot, which melts it straight into the bar
 * dispenser using half the usual coal. Bars come out hot: cool them with a bucket of water or take
 * them with ice gloves. Smithing below 60 must pay the foreman 2,500 gp per 10 minutes.
 *
 * Contents and coffer are saved in custom varps (the cache's blast_furnace_* varps are not saved)
 * and mirrored to the cache varbits, which drive the HUD and the dispenser/coffer multilocs.
 * Not yet: manual pedal/pump/stoke without coffer, breakdowns, coal bag, perfect gold, lead/nickel.
 *
 * Logout (rsmod-backlog#821): the Wiki says only coal still on the conveyor belt is lost when the
 * player logs out ("Logging out or disconnecting while only coal is upon the conveyor belt results in
 * permanent loss of that coal"). Here nothing rides the belt: Put-ore-on puts the coal straight into
 * the pot, where it stays across a logout, as coal that has reached the pot does in OSRS.
 */
class BlastFurnace
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    /** One store slot: an ore (or coal) in the pot or a bar in the dispenser. */
    private class Slot(val key: String, val obj: ObjType, val varp: VarpType, val mirror: VarBitType)

    private class Bar(
        val bar: String,
        val primary: String,
        val secondary: String?,
        val coal: Int,
        val level: Int,
        val xp: Double,
    )

    /** Wiki: half the furnace's coal; xp as a furnace (gold 56.2 with goldsmith gauntlets). Melt order. */
    private val bars =
        listOf(
            Bar("runite", "runite_ore", null, 4, 85, 50.0),
            Bar("adamantite", "adamantite_ore", null, 3, 70, 37.5),
            Bar("mithril", "mithril_ore", null, 2, 50, 30.0),
            Bar("steel", "iron_ore", null, 1, 30, 17.5),
            Bar("gold", "gold_ore", null, 0, 40, 22.5),
            Bar("silver", "silver_ore", null, 0, 20, 13.7),
            Bar("bronze", "copper_ore", "tin_ore", 0, 1, 6.2),
        )

    private val ores by lazy { BfData.ORES.map { slot(it, ore = true) } }
    private val barSlots by lazy { BfData.BARS.map { slot(it, ore = false) } }

    private fun slot(name: String, ore: Boolean): Slot {
        val obj = BfObjs.byName.getValue(if (ore) name else "${name}_bar")
        val key = if (ore) name else "${name}_bars"
        return Slot(key, obj, BfVarps.byName.getValue("bf_$key"), BfVarBits.byName.getValue("blast_furnace_$key"))
    }

    private fun ore(name: String): Slot = ores.first { it.key == name }

    private fun barSlot(name: String): Slot = barSlots.first { it.key == "${name}_bars" }

    override fun ScriptContext.startup() {
        bindLoc(BfLocs.keldagrim_stairs, "Climb-down") { enter() }
        bindLoc(BfLocs.stairs_up, "Climb-up") { exit() }
        bindLoc(BfLocs.belt, "Put-ore-on") { putOre() }
        bindLoc(BfLocs.pot, "Check") { checkPot() }
        bindLoc(BfLocs.sink, "Fill-bucket") { fillBucket() }
        for (dispenser in listOf(BfLocs.dispenser_full, BfLocs.dispenser_cooled)) {
            bindLoc(dispenser, "Take") { takeBars() }
        }
        for (dispenser in listOf(BfLocs.dispenser_empty, BfLocs.dispenser_full, BfLocs.dispenser_cooled)) {
            bindLoc(dispenser, "Check") { checkDispenser() }
        }
        onOpLocU(BfLocs.dispenser, BfObjs.bucket_water) { coolBars() }
        for (coffer in listOf(BfLocs.coffer_empty, BfLocs.coffer_full)) bindLoc(coffer, "Use") { useCoffer() }
        bindNpc(BfNpcs.foreman, "Talk-to") { talkForeman(it) }
        bindNpc(BfNpcs.foreman, "Pay") { payForeman(it) }
        onPlayerSoftTimer(BfTimers.tick) { tick(player) }
        onPlayerLogin {
            // Bars left in the dispenser have cooled by the next login.
            sync(player, cooled = true)
            if (inBasement(player)) player.softTimer(BfTimers.tick, TICK_INTERVAL)
        }
    }

    private fun locOp(type: LocType, label: String): Int =
        locTypes[type].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1

    private fun ScriptContext.bindLoc(type: LocType, label: String, action: suspend ProtectedAccess.() -> Unit) {
        val op = locOp(type, label)
        if (op <= 0 || isLocOpBound(type, op)) return
        when (op) {
            1 -> onOpLoc1(type) { action() }
            2 -> onOpLoc2(type) { action() }
            3 -> onOpLoc3(type) { action() }
        }
    }

    private fun ScriptContext.bindNpc(type: NpcType, label: String, action: suspend ProtectedAccess.(Npc) -> Unit) {
        val op = npcTypes[type].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op <= 0 || isNpcOpBound(type, op)) return
        when (op) {
            1 -> onOpNpc1(type) { action(it.npc) }
            3 -> onOpNpc3(type) { action(it.npc) }
        }
    }

    /* State */

    private fun Player.get(slot: Slot): Int = vars[slot.varp]

    private fun Player.put(slot: Slot, value: Int) {
        VarPlayerIntMapSetter.set(this, slot.varp, value)
        VarPlayerIntMapSetter.set(this, slot.mirror, value.coerceIn(0, 255))
    }

    private fun Player.coffer(): Int = vars[BfVarps.coffer]

    private fun Player.setCoffer(value: Int) {
        val gp = value.coerceAtLeast(0)
        VarPlayerIntMapSetter.set(this, BfVarps.coffer, gp)
        VarPlayerIntMapSetter.set(this, BfVarBits.coffer, gp)
        VarPlayerIntMapSetter.set(this, BfVarBits.coins_in_coffer, if (gp > 0) 1 else 0)
    }

    private fun Player.barsTotal(): Int = barSlots.sumOf { get(it) }

    private fun Player.setDispenser(state: Int) = VarPlayerIntMapSetter.set(this, BfVarBits.bars_hot, state)

    private fun sync(player: Player, cooled: Boolean = false) {
        for (slot in ores + barSlots) player.put(slot, player.get(slot))
        player.setCoffer(player.coffer())
        if (cooled) player.setDispenser(if (player.barsTotal() > 0) DISPENSER_COOLED else DISPENSER_EMPTY)
    }

    private fun inBasement(player: Player): Boolean {
        val c = player.coords
        return c.x in BASEMENT_X && c.z in BASEMENT_Z
    }

    /* Access */

    private fun ProtectedAccess.enter() {
        telejump(BASEMENT_ARRIVAL)
        ifOpenOverlay(BfInterfaces.hud)
        sync(player)
        player.softTimer(BfTimers.tick, TICK_INTERVAL)
    }

    private fun ProtectedAccess.exit() {
        ifCloseSub(BfInterfaces.hud)
        player.clearSoftTimer(BfTimers.tick)
        telejump(RAIL_TERMINUS)
    }

    /* Coffer: 12 gp per tick while in the basement (Wiki); bars cool on their own after a while. */

    private val cooling = HashMap<Int, Int>()

    private fun tick(player: Player) {
        if (!inBasement(player)) {
            player.clearSoftTimer(BfTimers.tick)
            return
        }
        val gp = player.coffer()
        if (gp > 0) {
            val left = (gp - COFFER_PER_TICK * TICK_INTERVAL).coerceAtLeast(0)
            player.setCoffer(left)
            if (left == 0) player.mes("The coffer is empty. The dwarves have stopped working.")
        }
        val key = player.uid.packed
        val hot = cooling[key] ?: return
        if (hot - TICK_INTERVAL <= 0) {
            cooling.remove(key)
            if (player.vars[BfVarBits.bars_hot] == DISPENSER_HOT) player.setDispenser(DISPENSER_COOLED)
        } else {
            cooling[key] = hot - TICK_INTERVAL
        }
    }

    private suspend fun ProtectedAccess.useCoffer() {
        val gp = player.coffer()
        var choice = 0
        startDialogue {
            choice =
                choice3(
                    "Deposit coins.",
                    1,
                    "Withdraw coins.",
                    2,
                    "Cancel.",
                    0,
                )
        }
        when (choice) {
            1 -> {
                val carried = invTotal(inv, BfObjs.coins)
                if (carried <= 0) {
                    mes("You don't have any coins to deposit.")
                    return
                }
                val amount = minOf(countDialog("Deposit how much? (The coffer holds ${"%,d".format(gp)} gp.)"), carried)
                if (amount <= 0) return
                invDel(inv, BfObjs.coins, amount)
                player.setCoffer(gp + amount)
                mes("You deposit ${"%,d".format(amount)} coins into the coffer.")
            }
            2 -> {
                if (gp <= 0) {
                    mes("The coffer is empty.")
                    return
                }
                val amount = minOf(countDialog("Withdraw how much? (The coffer holds ${"%,d".format(gp)} gp.)"), gp)
                if (amount <= 0) return
                player.setCoffer(gp - amount)
                invAdd(inv, BfObjs.coins, amount)
                mes("You withdraw ${"%,d".format(amount)} coins from the coffer.")
            }
        }
    }

    /*
     * Foreman fee (Smithing < 60): 2,500 gp per 10 minutes of real time. The expiry is saved in
     * custom varp `bf_foreman_until` (seconds since [FEE_EPOCH_SECONDS]) so paid time survives a
     * logout or a server restart.
     */

    private fun ProtectedAccess.mayUseFurnace(): Boolean {
        if (player.baseSmithingLvl >= FREE_LEVEL) return true
        return nowFeeSeconds() < player.vars[BfVarps.foreman_until]
    }

    // Wiki "Transcript:Blast Furnace Foreman", standard dialogue and the right-click Pay option. Not
    // built: the Blast Furnace Plan interface he opens while explaining, and the chromium ingot option.
    private suspend fun ProtectedAccess.talkForeman(npc: Npc) {
        startDialogue(npc) {
            chatNpc(angry, "You! Get to work!")
            if (!choice2("What?", true, "Okay.", false)) {
                chatPlayer(neutral, "Okay.")
                return@startDialogue
            }
            chatPlayer(quiz, "What?")
            chatNpc(neutral, "You are here to help work the blast furnace, aren't you?")
            val pick =
                choice4(
                    "What's the blast furnace?", 1,
                    "How can I help work the blast furnace?", 2,
                    "Can I use the furnace to smelt ore?", 3,
                    "Maybe some other time.", 4,
                )
            val next =
                if (pick != 1) {
                    pick
                } else {
                    chatPlayer(quiz, "What's the blast furnace?")
                    chatNpc(happy, "The blast furnace is the pinnacle of dwarven metal- processing! Ore goes in the top and comes out as metal bars almost at once! And it's so efficient it only takes half as much coal to purify it as a regular furnace.")
                    chatNpc(neutral, "But we've got a bit of a labour shortage at the moment, which is why I have to rely on immigrant workers to keep the furnace going. So, are you here to start work?")
                    choice3(
                        "How can I help work the blast furnace?", 2,
                        "Can I use the furnace to smelt ore?", 3,
                        "Maybe some other time.", 4,
                    )
                }
            when (next) {
                2 -> foremanHelp()
                3 -> foremanSmelt()
                else -> foremanLater()
            }
        }
    }

    private suspend fun Dialogue.foremanHelp() {
        chatPlayer(quiz, "How can I help work the blast furnace?")
        chatNpc(neutral, "The blast furnace will only work if there is a group of people keeping it going. Let me explain...")
        chatNpc(neutral, "Firstly, the stove needs to be kept filled with coal. If this runs out the furnace will not work.")
        chatNpc(neutral, "Secondly, someone needs to operate the pump that keeps the hot air blast circulating through the furnace.")
        chatNpc(neutral, "Thirdly, someone needs to keep an eye on the temperature gauge. They should tell the pumper to start or stop so that the temperature stays in the right range.")
        chatNpc(neutral, "Lastly, someone needs to be on the pedals to power the conveyor belt that puts ore into the furnace.")
        chatNpc(neutral, "Someone will also need to be on standby with a hammer in case the machine breaks!")
        chatNpc(neutral, "While that's going, anyone else can put their ore on the conveyor belt to have it smelted.")
        when (choice3("So what do I get out of it?", 1, "Okay I'll get to work.", 2, "Maybe some other time.", 3)) {
            1 -> foremanReward()
            2 -> foremanWork()
            else -> foremanLater()
        }
    }

    private suspend fun Dialogue.foremanReward() {
        chatPlayer(quiz, "So what do I get out of it?")
        chatNpc(happy, "Keeping the furnace going is valuable experience in itself!")
        chatNpc(neutral, "Keeping the stove alight will train your Firemaking, working the pump will train your Strength, pedalling the conveyor belt will train your Agility and repairing the furnace will train Crafting.")
        chatNpc(neutral, "Plus, everyone working the furnace will get a bit of experience in Smithing whenever anyone smelts ore in it.")
        when (choice3("So I don't actually get paid then?", 1, "Okay, I'll get to work.", 2, "Maybe some other time.", 3)) {
            1 -> {
                chatPlayer(quiz, "So I don't actually get paid then?")
                chatNpc(angry, "I offer you the privilege of working on the greatest example of dwarven engineering and you want to be PAID?")
                chatNpc(neutral, "If you co-operate with a group of people you can all get your smelting done pretty quickly. Or perhaps some humans who need to do some smelting will pay you, since you humans are all so obsessed with money.")
                val pick =
                    choice3(
                        "Okay, I'll get to work.", 2,
                        "Maybe some other time.", 3,
                        "No wonder you have a labour shortage if you don't pay your workers!", 1,
                    )
                if (pick == 1) {
                    chatPlayer(angry, "No wonder you have a labour shortage if you don't pay your workers!")
                    chatNpc(neutral, "What would be the point of making money if I gave it all away to menial workers?")
                    chatNpc(shifty, "I mean... Money isn't important! What about the greater glory of dwarven engineering? What about the satisfaction of helping others? What about the XP?")
                    if (choice2("Okay, I'll get to work.", true, "Maybe some other time.", false)) foremanWork() else foremanLater()
                } else if (pick == 2) {
                    foremanWork()
                } else {
                    foremanLater()
                }
            }
            2 -> foremanWork()
            else -> foremanLater()
        }
    }

    private suspend fun Dialogue.foremanWork() {
        chatPlayer(happy, "Okay, I'll get to work.")
        chatNpc(happy, "Splendid!")
    }

    private suspend fun Dialogue.foremanLater() {
        chatPlayer(neutral, "Maybe some other time.")
        chatNpc(angry, "Well if you're not here to work, go hang around somewhere else!")
    }

    private suspend fun Dialogue.foremanSmelt() {
        chatPlayer(quiz, "Can I use the furnace to smelt ore?")
        chatNpc(neutral, "You can, although you'll need to find some people to work it for you as well. But the furnace is very delicate so I charge a fee for anyone who doesn't have level 60 smithing.")
        val claims = choice2("I have level 60!", true, "I don't have level 60.", false)
        if (claims && player.baseSmithingLvl >= FREE_LEVEL) {
            chatPlayer(happy, "I have level 60!")
            chatNpc(happy, "A human has level 60 smithing? How extraordinary!")
            chatNpc(neutral, "Feel free to use the furnace. Remember, you only need half as much coal as with a regular furnace.")
            // Fremennik Hard: "Obtain the Blast Furnace Foreman's permission to use the Blast
            // Furnace for free." (Wiki: 60 Smithing, then talk to him).
            diaries.complete(player, DiaryTask.FremennikFreeBlastFurnace)
            return
        }
        // Authored (no source): claiming level 60 without it goes on to the fee.
        chatPlayer(neutral, if (claims) "I have level 60!" else "I don't have level 60.")
        chatNpc(neutral, "Hmm, well, I'll let you use the furnace if you want, but you must pay a fee of ${"%,d".format(FEE)} coins.")
        val pick =
            if (BfObjs.charos_a in player.worn) {
                choice3(
                    "Okay.", 1,
                    "Maybe some other time.", 2,
                    "[Charm] How about I give you $CHARM_FEE coins and I work extra hard?", 3,
                )
            } else {
                choice2("Okay.", 1, "Maybe some other time.", 2)
            }
        when (pick) {
            1 -> {
                chatPlayer(neutral, "Okay, here you are.")
                if (access.invTotal(access.inv, BfObjs.coins) < FEE) {
                    chatNpc(quiz, "Where?")
                    chatPlayer(sad, "Actually I don't have enough money on me.")
                    chatNpc(angry, "Well go get it then.")
                    return
                }
                access.payFee(FEE)
                chatNpc(neutral, "Okay, you can use the furnace for ten minutes. Remember, you only need half as much coal as with a regular furnace.")
            }
            3 -> {
                chatPlayer(happy, "How about I give you $CHARM_FEE coins and I work extra hard?")
                chatNpc(neutral, "You'll have to work hard enough for two humans if I agree...")
                chatPlayer(happy, "Oh, three humans, easily!")
                chatNpc(neutral, "Well, okay then - ${CHARM_FEE}GP it is.")
                if (access.invTotal(access.inv, BfObjs.coins) < CHARM_FEE) {
                    chatPlayer(sad, "Actually I don't have enough money on me.")
                    chatNpc(angry, "Well why did you try and haggle with me then? You'd better go and get some - you're not using the blast furnace for free.")
                    return
                }
                access.payFee(CHARM_FEE)
                chatNpc(neutral, "Okay, you can use the furnace for ten minutes. Remember, you only need half as much coal as with a regular furnace. And I want to see you doing the work of four humans!")
            }
            else -> foremanLater()
        }
    }

    private suspend fun ProtectedAccess.payForeman(npc: Npc) {
        startDialogue(npc) {
            if (player.baseSmithingLvl >= FREE_LEVEL) {
                chatNpc(happy, "You are an experienced smith, you may use the furnace free of charge!")
                chatNpc(neutral, "Remember, you only need half as much coal as with a regular furnace.")
                diaries.complete(player, DiaryTask.FremennikFreeBlastFurnace)
                return@startDialogue
            }
            if (access.invTotal(access.inv, BfObjs.coins) < FEE) {
                chatNpc(quiz, "What is this? The fee to use the furnace is ${"%,d".format(FEE)} coins.")
                chatPlayer(sad, "I don't have enough money on me.")
                chatNpc(angry, "Well go and get it then.")
                return@startDialogue
            }
            if (!choice2("Yes", true, "No", false, title = "Pay ${"%,d".format(FEE)} coins to use the Blast Furnace?")) {
                return@startDialogue
            }
            access.payFee(FEE)
            chatNpc(neutral, "Okay, you can use the furnace for ten minutes. Remember, you only need half as much coal as with a regular furnace.")
        }
    }

    /** Ten more minutes on the furnace for [fee] coins (the time adds on to any left). */
    private fun ProtectedAccess.payFee(fee: Int) {
        invDel(inv, BfObjs.coins, fee)
        val until = maxOf(nowFeeSeconds(), player.vars[BfVarps.foreman_until]) + FEE_SECONDS
        VarPlayerIntMapSetter.set(player, BfVarps.foreman_until, until)
    }

    /* Belt, pot, dispenser */

    private fun ProtectedAccess.putOre() {
        if (!mayUseFurnace()) {
            mes("You need to pay the foreman before you can use the furnace.")
            return
        }
        if (player.coffer() <= 0) {
            mes("The conveyor belt isn't moving. Put some coins in the coffer to pay the dwarves.")
            return
        }
        var moved = 0
        for (slot in ores) {
            val carried = invTotal(inv, slot.obj)
            if (carried <= 0) continue
            val cap = if (slot.key == "coal" || slot.key == "tin_ore") STACK_CAP else ORE_CAP
            val room = cap - player.get(slot)
            val amount = minOf(carried, room)
            if (amount <= 0) continue
            invDel(inv, slot.obj, amount)
            player.put(slot, player.get(slot) + amount)
            moved += amount
        }
        if (moved == 0) {
            mes("You don't have any ore the furnace can use, or the pot is full.")
            return
        }
        anim(BfSeqs.put_ore)
        mes("You put the ore on the conveyor belt.")
        melt()
    }

    private fun ProtectedAccess.melt() {
        val gauntlets = player.worn[Wearpos.Hands.slot]?.id == objTypes[BfObjs.goldsmith_gauntlets].id
        var made = 0
        for (bar in bars) {
            val primary = ore(bar.primary)
            val secondary = bar.secondary?.let { ore(it) }
            val target = barSlot(bar.bar)
            val ironOnly = bar.bar == "steel" && player.smithingLvl < bar.level
            if (player.smithingLvl < (if (bar.bar == "steel") IRON_LEVEL else bar.level)) continue
            while (player.get(primary) > 0) {
                // Wiki: iron with no coal in the pot (or below level 30) comes out as iron bars.
                val asIron = bar.bar == "steel" && (ironOnly || player.get(ore("coal")) < bar.coal)
                if (!asIron && player.get(ore("coal")) < bar.coal) break
                if (secondary != null && player.get(secondary) <= 0) break
                val out = if (asIron) barSlot("iron") else target
                if (player.get(out) >= BAR_CAP) break
                player.put(primary, player.get(primary) - 1)
                secondary?.let { player.put(it, player.get(it) - 1) }
                if (!asIron && bar.coal > 0) player.put(ore("coal"), player.get(ore("coal")) - bar.coal)
                player.put(out, player.get(out) + 1)
                val xp =
                    when {
                        asIron -> IRON_XP
                        bar.bar == "gold" && gauntlets -> GOLD_GAUNTLETS_XP
                        else -> bar.xp
                    }
                statAdvance(stats.smithing, xp * xpMods.get(player, stats.smithing))
                made++
            }
        }
        if (made > 0) {
            player.setDispenser(DISPENSER_HOT)
            cooling[player.uid.packed] = COOL_TICKS
        }
    }

    private fun ProtectedAccess.checkPot() {
        val parts = ores.filter { player.get(it) > 0 }.map { "${player.get(it)} ${objTypes[it.obj].name.lowercase()}" }
        mes(if (parts.isEmpty()) "The melting pot is empty." else "The melting pot holds: ${parts.joinToString(", ")}.")
    }

    private fun ProtectedAccess.checkDispenser() {
        val parts = barSlots.filter { player.get(it) > 0 }.map { "${player.get(it)} ${objTypes[it.obj].name.lowercase()}" }
        mes(if (parts.isEmpty()) "The bar dispenser is empty." else "The bar dispenser holds: ${parts.joinToString(", ")}.")
    }

    private fun ProtectedAccess.fillBucket() {
        if (BfObjs.bucket_empty !in inv) {
            mes("You need an empty bucket.")
            return
        }
        invDel(inv, BfObjs.bucket_empty)
        invAdd(inv, BfObjs.bucket_water)
        mes("You fill the bucket from the sink.")
    }

    private fun ProtectedAccess.coolBars() {
        if (player.vars[BfVarBits.bars_hot] != DISPENSER_HOT) {
            mes("The bars don't need cooling.")
            return
        }
        invDel(inv, BfObjs.bucket_water)
        invAdd(inv, BfObjs.bucket_empty)
        player.setDispenser(DISPENSER_COOLED)
        cooling.remove(player.uid.packed)
        mes("You pour water over the bars, cooling them.")
    }

    private fun ProtectedAccess.wearsIceGloves(): Boolean {
        val hands = player.worn[Wearpos.Hands.slot] ?: return false
        return BfObjs.ice_gloves_all.any { objTypes[it].id == hands.id }
    }

    private suspend fun ProtectedAccess.takeBars() {
        val stocked = barSlots.filter { player.get(it) > 0 }
        if (stocked.isEmpty()) {
            mes("The bar dispenser is empty.")
            return
        }
        if (player.vars[BfVarBits.bars_hot] == DISPENSER_HOT && !wearsIceGloves()) {
            mes("The bars are still molten! You need to cool them down or wear ice gloves.")
            return
        }
        val products = stocked.map { SkillMultiProduct(it.obj, objTypes[it.obj].name, available = true) }
        val choice =
            skillMulti(
                verb = SkillMultiVerb.MAKE,
                title = "What would you like to take?",
                products = products,
                maxQuantity = stocked.maxOf { player.get(it) }.coerceIn(1, 28),
            )
        val slot = stocked[choice.index]
        val amount = minOf(choice.quantity, player.get(slot), inv.freeSpace())
        if (amount <= 0) {
            mes("You don't have enough inventory space.")
            return
        }
        player.put(slot, player.get(slot) - amount)
        invAdd(inv, slot.obj, amount)
        mes("You take $amount ${objTypes[slot.obj].name.lowercase()}${if (amount == 1) "" else "s"} from the dispenser.")
        if (player.barsTotal() == 0) player.setDispenser(DISPENSER_EMPTY)
    }

    private companion object {
        val BASEMENT_X = 1920..1983
        val BASEMENT_Z = 4928..4991
        // Not in the cache: stair landing tiles (check in-game).
        val BASEMENT_ARRIVAL = CoordGrid(1940, 4958, 0)
        /** Beside the factory's stairs (2930,10196). */
        val RAIL_TERMINUS = CoordGrid(2931, 10196, 0)

        const val TICK_INTERVAL = 10
        const val COFFER_PER_TICK = 12
        const val FREE_LEVEL = 60
        const val FEE = 2500
        /** Wiki transcript: "[Charm] How about I give you 1250 coins" (Ring of charos(a) worn). */
        const val CHARM_FEE = 1250
        const val FEE_SECONDS = 10 * 60
        /** 2026-01-01T00:00Z: keeps the saved expiry (seconds) well inside an Int. */
        const val FEE_EPOCH_SECONDS = 1_767_225_600L

        fun nowFeeSeconds(): Int = (System.currentTimeMillis() / 1000L - FEE_EPOCH_SECONDS).toInt()

        const val ORE_CAP = 28
        const val STACK_CAP = 254
        const val BAR_CAP = 28
        const val IRON_XP = 12.5
        const val IRON_LEVEL = 15
        const val GOLD_GAUNTLETS_XP = 56.2

        // Authored: hot bars cool by themselves after 60 ticks.
        const val COOL_TICKS = 60
        const val DISPENSER_EMPTY = 0
        const val DISPENSER_HOT = 2
        const val DISPENSER_COOLED = 3
    }
}

internal object BfData {
    val ORES =
        listOf("coal", "tin_ore", "copper_ore", "iron_ore", "mithril_ore", "adamantite_ore", "runite_ore", "gold_ore", "silver_ore")
    val BARS = listOf("bronze", "iron", "steel", "mithril", "adamantite", "runite", "gold", "silver")
    val STORE_KEYS: List<String> = ORES + BARS.map { "${it}_bars" }
}

internal object BfLocs : LocReferences() {
    val keldagrim_stairs = find("dwarf_keldagrim_factory_stairs")
    val stairs_up = find("blast_furnace_stairs_up")
    val belt = find("blast_furnace_conveyer_belt_clickable")
    val pot = find("blast_furnace_chimney")
    val sink = find("blast_furnace_sink")
    val dispenser = find("blast_furnace_dispenser")
    val dispenser_empty = find("blast_furnace_ore_dispenser_empty")
    val dispenser_full = find("blast_furnace_ore_dispenser_full")
    val dispenser_cooled = find("blast_furnace_ore_dispenser_cooled")
    val coffer_empty = find("blast_furnace_automata_coffer_empty")
    val coffer_full = find("blast_furnace_automata_coffer_full")
}

internal object BfNpcs : NpcReferences() {
    val foreman = find("blast_furnace_instructor")
}

internal object BfObjs : ObjReferences() {
    val coins = find("coins")
    val charos_a = find("ring_of_charos_unlocked")
    val bucket_empty = find("bucket_empty")
    val bucket_water = find("bucket_water")
    val goldsmith_gauntlets = find("gauntlets_of_goldsmithing")
    val ice_gloves_all = listOf(find("ice_gloves"), find("smithing_uniform_gloves_ice"))
    val byName: Map<String, ObjType> =
        (BfData.ORES + BfData.BARS.map { "${it}_bar" }).associateWith { find(it) }
}

internal object BfSeqs : org.rsmod.api.type.refs.seq.SeqReferences() {
    val put_ore = find("human_pickuptable")
}

internal object BfInterfaces : InterfaceReferences() {
    val hud = find("blast_furnace_hud")
}

internal object BfVarBits : VarBitReferences() {
    val bars_hot = find("blast_furnace_bars_hot")
    val coffer = find("blast_furnace_coffer")
    val coins_in_coffer = find("blast_furnace_coinsincoffer")
    val byName: Map<String, VarBitType> =
        BfData.STORE_KEYS.map { "blast_furnace_$it" }.associateWith { find(it) }
}

/** Skilling symbol range (65541-65558). Saved per character. */
object BfVarpBuilds : VarpBuilder() {
    init {
        build("bf_coffer")
        for (key in BfData.STORE_KEYS) build("bf_$key")
        // 65979 (skilling free set): foreman fee expiry, see BlastFurnace.mayUseFurnace.
        build("bf_foreman_until")
    }
}

internal object BfVarps : VarpReferences() {
    val coffer = find("bf_coffer")
    val foreman_until = find("bf_foreman_until")
    val byName: Map<String, VarpType> = BfData.STORE_KEYS.map { "bf_$it" }.associateWith { find(it) }
}

internal object BfTimers : TimerReferences() {
    /** Custom timer (65505, skilling range). */
    val tick = find("blast_furnace_tick")
}

/** Foreman and the coffer dwarves (Wiki pins; nobody else spawns them). */
object BfNpcSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<BlastFurnace>("blast_furnace_npcs.toml")
    }
}
