package org.rsmod.content.quests.fremennikisles

import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.shops.ShopDirectory
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.BRIDGES_DONE
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.FREMENNIK_ISLES
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType

/**
 * The Fremennik Isles on Jatizso, the King's taxes (states 160-230; transcript "Return to Jatizso"
 * to "Returning with beard taxes", then Vanligga's favour):
 * - 160 the King appoints you tax collector; Thorkel hands over the empty tax bag -> 200.
 * - 200 the Window Tax, 1,000 a window, once per building (Wiki): the armour hut (Raum or Hring)
 *   8,000, the weapon hut (Skuli) 6,000, the fish shop (Flosi or Keepa) 5,000, the eating hall
 *   (Vanligga) 5,000, or you pay hers yourself. The amount is typed in (too low or too high is
 *   refused). All four buildings -> the King's Beard Tax, 210.
 * - 210 the Beard Tax, 1,000 each from Raum, Hring, Skuli, Flosi and Keepa -> the King (or Thorkel)
 *   takes the bag (29,000), 230.
 * - From 230 Vanligga, if you paid her tax (or refund it, 5,000), sells contraband yak produce.
 *
 * The bag's total is the server varp `fris_tax_bag`; the bag shown fills up with it (the cache's
 * empty / light / normal / hefty / bulging bags; the thresholds are authored). A lost bag is
 * replaced by the King with its total.
 */
internal class FremennikIslesTax(
    private val dialogue: QuestDialogue,
    private val eric: QuestDialogue,
    private val objRepo: ObjRepository,
    private val court: Map<String, NpcType>,
    private val rewrite: ProtectedAccess.(String) -> String,
) {
    /** The taxpayers: the building they pay window tax for and their `taxcollected` varbit. */
    enum class Payer(
        val building: Building,
        val bit: () -> VarBitType,
        val window: String?,
        val beard: String?,
    ) {
        Flosi(Building.Fish, { FrisTaxVarBits.fishmonger }, "Flosi Dalksson", "Flosi Dalksson (2)"),
        Keepa(Building.Fish, { FrisTaxVarBits.cook }, "Keepa Kettilon", "Keepa Kettilon (2)"),
        Vanligga(Building.Hall, { FrisTaxVarBits.pub }, "Vanligga Gastfrihet", null),
        Skuli(Building.Weapons, { FrisTaxVarBits.weapon }, "Skuli Myrka", "Skuli Myrka (2)"),
        Raum(Building.Armour, { FrisTaxVarBits.armour }, "Raum Urda-Stein", "Raum Urda-Stein (2)"),
        /** No window lines of his own: the armour hut's are Raum's. */
        Hring(Building.Armour, { FrisTaxVarBits.ore }, "Raum Urda-Stein", "Hring Hring"),
    }

    /** Wiki: windows x 1,000 per building. */
    enum class Building(val tax: Int) {
        Armour(8000),
        Weapons(6000),
        Fish(5000),
        Hall(5000),
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(FREMENNIK_ISLES)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(FREMENNIK_ISLES, value)
    }

    private fun ProtectedAccess.hooks(
        conditions: Map<String, () -> Boolean> = emptyMap(),
        boxes: Map<String, suspend () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        actions: Map<String, suspend () -> Unit> = emptyMap(),
    ) =
        SimpleQuestHooks(
            conditions = conditions,
            boxes = boxes,
            options = options,
            actions = actions,
            rewrites = { rewrite(it) },
        )

    private fun ProtectedAccess.hasSpace(): Boolean = inv.freeSpace() > 0

    /* The bag */

    private val ProtectedAccess.total: Int
        get() = player.vars[FrisTaxVarps.bag]

    private fun bagFor(total: Int): ObjType =
        when {
            total <= 0 -> FrisTaxObjs.bag_empty
            total <= 8000 -> FrisTaxObjs.bag_light
            total <= 16000 -> FrisTaxObjs.bag_normal
            total < FULL -> FrisTaxObjs.bag_hefty
            else -> FrisTaxObjs.bag_bulging
        }

    private fun ProtectedAccess.carriesBag(): Boolean =
        FrisTaxObjs.bags.any { invTotal(inv, it) > 0 }

    private fun ProtectedAccess.bankedBag(): Boolean =
        FrisTaxObjs.bags.any { invTotal(bank, it) > 0 }

    /** Drops every copy of the bag (carried or banked) and gives the one for the current total. */
    private fun ProtectedAccess.refreshBag() {
        for (bag in FrisTaxObjs.bags) {
            invTotal(inv, bag).takeIf { it > 0 }?.let { invDel(inv, bag, it) }
            invTotal(bank, bag).takeIf { it > 0 }?.let { invDel(bank, bag, it) }
        }
        invAddOrDrop(objRepo, bagFor(total))
    }

    private fun ProtectedAccess.addTax(amount: Int) {
        VarPlayerIntMapSetter.set(player, FrisTaxVarps.bag, total + amount)
        refreshBag()
    }

    private fun ProtectedAccess.removeBag() {
        for (bag in FrisTaxObjs.bags) {
            invTotal(inv, bag).takeIf { it > 0 }?.let { invDel(inv, bag, it) }
            invTotal(bank, bag).takeIf { it > 0 }?.let { invDel(bank, bag, it) }
        }
        VarPlayerIntMapSetter.set(player, FrisTaxVarps.bag, 0)
    }

    /** The bag's Check-tax op ("Checking empty tax bag"). */
    suspend fun ProtectedAccess.checkBag() {
        mesbox("The bag contains $total gold pieces.")
    }

    private fun ProtectedAccess.clearPayers() {
        for (payer in Payer.entries) VarPlayerIntMapSetter.set(player, payer.bit(), 0)
    }

    private fun ProtectedAccess.paid(payer: Payer): Boolean = player.vars[payer.bit()] != 0

    private fun ProtectedAccess.buildingPaid(building: Building): Boolean =
        Payer.entries.any { it.building == building && paid(it) }

    private fun ProtectedAccess.windowsDone(): Boolean = Building.entries.all { buildingPaid(it) }

    private fun ProtectedAccess.beardsDone(): Boolean =
        Payer.entries.filter { it.beard != null }.all { paid(it) }

    /**
     * The bag must be carried to report or collect: banked, the King sends you for it; lost, he
     * replaces it ("Reclaiming tax bag if lost").
     */
    private suspend fun ProtectedAccess.bagAtHand(npc: Npc): Boolean {
        if (carriesBag()) return true
        if (bankedBag()) {
            runQuestSection(
                npc,
                dialogue,
                "Talking to King Sorvott with the tax bag in the bank",
                hooks(),
                court,
            )
            return false
        }
        val space = hasSpace()
        runQuestSection(
            npc,
            dialogue,
            "Reclaiming tax bag if lost",
            hooks(
                conditions =
                    mapOf(
                        "Without free inventory space:" to { !space },
                        "With free inventory space:" to { space },
                    )
            ),
            court,
        )
        if (space) refreshBag()
        return false
    }

    /* The court */

    suspend fun ProtectedAccess.king(npc: Npc) {
        when (state) {
            in BRIDGES_DONE until WINDOWS -> appoint(npc)
            WINDOWS ->
                if (bagAtHand(npc)) {
                    if (windowsDone()) windowsIn(npc)
                    else
                        runQuestSection(
                            npc,
                            dialogue,
                            "Talking to King Sorvott again",
                            hooks(),
                            court,
                        )
                }
            BEARDS ->
                if (bagAtHand(npc)) {
                    if (beardsDone()) beardsIn(npc)
                    else
                        runQuestSection(
                            npc,
                            dialogue,
                            "Talking to King Sorvott again (2)",
                            hooks(),
                            court,
                        )
                }
            SPY_AGAIN ->
                runQuestSection(npc, dialogue, "Talking to King Sorvott again (3)", hooks(), court)
            in PERFORM_AGAIN until REPORTED_AGAIN ->
                runQuestSection(npc, dialogue, "Talking to King Sorvott (4)", hooks(), court)
            REPORTED_AGAIN -> decree(npc)
            DECREE -> decreeAgain(npc)
            in TROLLS until KING_DEAD_STAGE ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to King Sorvott after the start of the battle",
                    hooks(),
                    court,
                )
            in KING_DEAD_STAGE until COMPLETE_STAGE ->
                runQuestSection(npc, dialogue, "Talking to King Sorvott (6)", hooks(), court)
            else -> runQuestSection(npc, dialogue, "Talking to King Sorvott (5)", hooks(), court)
        }
    }

    /* The decree (260-270) */

    private fun ProtectedAccess.hasDecree(): Boolean =
        invTotal(inv, FrisTaxObjs.decree) > 0 || invTotal(bank, FrisTaxObjs.decree) > 0

    /** 260: "Returning to King Sorvott": the outburst, then his decree for Mawnis -> 270. */
    private suspend fun ProtectedAccess.decree(npc: Npc) {
        val space = hasSpace()
        val hooks =
            hooks(
                conditions =
                    mapOf(
                        "With a full inventory:" to { !space },
                        "With open inventory space:" to { space },
                    ),
                boxes =
                    mapOf(
                        DECREE_HANDED to
                            suspend {
                                giveDecree()
                                false
                            }
                    ),
            )
        runQuestSection(npc, dialogue, "Returning to King Sorvott", hooks, court)
    }

    /** 270: "Talking to King Sorvott again": a lost decree is written out again. */
    private suspend fun ProtectedAccess.decreeAgain(npc: Npc) {
        val has = hasDecree()
        val space = hasSpace()
        val hooks =
            hooks(
                conditions =
                    mapOf(
                        "If the player has the decree:" to { has },
                        "If the decree was lost:" to { !has },
                        "With a full inventory:" to { !space },
                        "With open inventory space:" to { space },
                    ),
                boxes =
                    mapOf(
                        DECREE_AGAIN to
                            suspend {
                                giveDecree()
                                false
                            }
                    ),
            )
        runQuestSection(npc, dialogue, "Talking to King Sorvott again (4)", hooks, court)
    }

    private fun ProtectedAccess.giveDecree() {
        if (!hasDecree()) invAddOrDrop(objRepo, FrisTaxObjs.decree)
        if (state == REPORTED_AGAIN) setState(DECREE)
    }

    suspend fun ProtectedAccess.thorkel(npc: Npc) {
        when (state) {
            in BRIDGES_DONE until WINDOWS ->
                runQuestSection(npc, dialogue, "Talking to Thorkel (5)", hooks(), court)
            WINDOWS ->
                if (windowsDone() && carriesBag()) windowsIn(npc)
                else runQuestSection(npc, dialogue, "Talking to Thorkel (6)", hooks(), court)
            BEARDS ->
                if (beardsDone() && carriesBag()) beardsIn(npc)
                else runQuestSection(npc, dialogue, "Talking to Thorkel (7)", hooks(), court)
            else -> runQuestSection(npc, dialogue, "Talking to Thorkel (8)", hooks(), court)
        }
    }

    /** The tax bag used on the King: a full round reports; else "before it's full". */
    suspend fun ProtectedAccess.bagOnKing(npc: Npc) {
        if (bagFull()) king(npc) else bagNotFull(npc)
    }

    /** Thorkel takes a full bag himself (Wiki transcript: "talk to me or the King"). */
    suspend fun ProtectedAccess.bagOnThorkel(npc: Npc) {
        if (bagFull()) thorkel(npc) else bagNotFull(npc)
    }

    private fun ProtectedAccess.bagFull(): Boolean =
        (state == WINDOWS && windowsDone()) || (state == BEARDS && beardsDone())

    private suspend fun ProtectedAccess.bagNotFull(npc: Npc) {
        runQuestSection(npc, dialogue, "Using the tax bag on Thorkel before it's full", hooks(), court)
    }

    /** 160: "Talking to King Sorvott (2)"; with space Thorkel hands over the empty bag -> 200. */
    private suspend fun ProtectedAccess.appoint(npc: Npc) {
        val space = hasSpace()
        val handed = BAG_HANDED
        runQuestSection(
            npc,
            dialogue,
            "Talking to King Sorvott (2)",
            hooks(
                conditions =
                    mapOf(
                        "Without free inventory space:" to { !space },
                        "With free inventory space:" to { space },
                    ),
                boxes =
                    mapOf(
                        handed to
                            suspend {
                                if (state < WINDOWS) {
                                    VarPlayerIntMapSetter.set(player, FrisTaxVarps.bag, 0)
                                    clearPayers()
                                    refreshBag()
                                    setState(WINDOWS)
                                }
                                true
                            }
                    ),
            ),
            court,
        )
    }

    /** "Returning with the window taxes": not quite enough; the Beard Tax -> 210. */
    private suspend fun ProtectedAccess.windowsIn(npc: Npc) {
        runQuestSection(npc, dialogue, "Talking to King Sorvott (3)", hooks(), court)
        if (state == WINDOWS) {
            clearPayers()
            setState(BEARDS)
        }
    }

    /** "Returning with beard taxes": enough at last; the bag goes to the treasury -> 230. */
    private suspend fun ProtectedAccess.beardsIn(npc: Npc) {
        runQuestSection(npc, dialogue, "Talking to King Sorvott or Thorkel", hooks(), court)
        if (state == BEARDS) {
            removeBag()
            setState(SPY_AGAIN)
        }
    }

    /* The taxpayers */

    /** True when [payer] took the talk (a tax round), false for their usual dialogue. */
    suspend fun ProtectedAccess.taxpayer(npc: Npc, payer: Payer): Boolean {
        when (state) {
            WINDOWS -> {
                if (buildingPaid(payer.building)) {
                    runQuestSection(npc, dialogue, "Talking to a taxed merchant again", hooks())
                    return true
                }
                if (!bagAtHandToCollect()) return true
                windowTax(npc, payer)
                return true
            }
            BEARDS -> {
                val section = payer.beard ?: return false
                if (paid(payer)) {
                    runQuestSection(npc, dialogue, "Talking to a taxed merchant again (2)", hooks())
                    return true
                }
                if (!bagAtHandToCollect()) return true
                val box = "${section.removeSuffix(" (2)")} puts 1000gp into the tax bag."
                runQuestSection(
                    npc,
                    dialogue,
                    section,
                    hooks(
                        boxes =
                            mapOf(
                                box to
                                    suspend {
                                        if (!paid(payer)) {
                                            VarPlayerIntMapSetter.set(player, payer.bit(), 1)
                                            addTax(BEARD_TAX)
                                        }
                                        true
                                    }
                            )
                    ),
                )
                return true
            }
        }
        if (payer == Payer.Vanligga && state >= SPY_AGAIN) {
            vanliggaFavour(npc)
            return true
        }
        return false
    }

    /** "Something odd": no bag to put the tax in; a replacement if there's room. */
    private suspend fun ProtectedAccess.bagAtHandToCollect(): Boolean {
        if (carriesBag()) return true
        mesbox("Something odd has happened to your taxbag.")
        if (!hasSpace()) {
            mesbox("Please clear some space in your inventory for your replacement tax bag.")
            mesbox("Then try collecting tax again.")
            return false
        }
        refreshBag()
        return true
    }

    /**
     * A window-tax section: the lines up to the amount, the amount typed in, then its outcome
     * ("Inputting too low / too high / the right amount"). Vanligga's tax can be paid for her.
     */
    private suspend fun ProtectedAccess.windowTax(npc: Npc, payer: Payer) {
        val title = payer.window ?: return
        val nodes = dialogue.section(title)
        val split = nodes.indexOfFirst { it is Node.Cond }.takeIf { it >= 0 } ?: nodes.size
        startDialogue(npc) { QuestDialogueRunner(hooks()).run(this, nodes.take(split)) }
        val amount = countDialog()
        val due = payer.building.tax
        var paidHerself = false
        var coinsOnHand = false
        // The box names the section's speaker (Hring pays through Raum's lines).
        val box = "$title puts ${due}gp into the tax bag."
        val collect = suspend {
            if (!buildingPaid(payer.building)) {
                VarPlayerIntMapSetter.set(player, payer.bit(), 1)
                addTax(due)
            }
            true
        }
        val hooks =
            hooks(
                conditions =
                    mapOf(
                        "Inputting too low an amount:" to { amount < due },
                        "Inputting too high an amount:" to { amount > due },
                        "Inputting the right amount:" to { amount == due },
                        "Without 5000 coins in your inventory:" to { !coinsOnHand },
                        "With at least 5000 coins in your inventory:" to { coinsOnHand },
                    ),
                boxes = mapOf(box to collect),
                options =
                    mapOf(
                        "I suppose I could pay the tax for you." to
                            suspend {
                                coinsOnHand = invTotal(inv, FrisTaxObjs.coins) >= due
                                if (coinsOnHand && invDel(inv, FrisTaxObjs.coins, due).success) {
                                    paidHerself = true
                                    VarPlayerIntMapSetter.set(player, FrisTaxVarBits.favour, 1)
                                    VarPlayerIntMapSetter.set(player, payer.bit(), 1)
                                    addTax(due)
                                }
                            }
                    ),
            )
        startDialogue(npc) { QuestDialogueRunner(hooks).run(this, nodes.drop(split)) }
        check(!paidHerself || paid(payer))
    }

    /**
     * 230+: "Talking to Vanligga". Taxed, she can be refunded (5,000) to win her trust; then (or if
     * you paid her tax) she offers her contraband yak produce.
     */
    private suspend fun ProtectedAccess.vanliggaFavour(npc: Npc) {
        val friend = player.vars[FrisTaxVarBits.favour] != 0
        var refunded = false
        val hooks =
            hooks(
                conditions =
                    mapOf(
                        "If the player collected tax from Vanligga:" to { !friend },
                        "If the player paid the tax for Vanligga:" to { friend },
                        "Without 5000 coins in your inventory:" to { !refunded },
                        "With at least 5000 coins in your inventory:" to { refunded },
                    ),
                options =
                    mapOf(
                        "Do you know what? I'll give you a refund." to
                            suspend {
                                if (
                                    invTotal(inv, FrisTaxObjs.coins) >= REFUND &&
                                        invDel(inv, FrisTaxObjs.coins, REFUND).success
                                ) {
                                    refunded = true
                                    VarPlayerIntMapSetter.set(player, FrisTaxVarBits.favour, 1)
                                }
                            }
                    ),
                actions =
                    mapOf(
                        "" to
                            suspend {
                                ShopDirectory.open(this, CONTRABAND)
                                Unit
                            }
                    ),
            )
        runQuestSection(npc, dialogue, "Talking to Vanligga", hooks)
    }

    /* Eric */

    suspend fun ProtectedAccess.eric(npc: Npc) {
        when (state) {
            WINDOWS ->
                runQuestSection(npc, eric, "Collecting the window tax during The Fremennik Isles")
            BEARDS ->
                if (!hasSpace()) {
                    startDialogue(npc) {
                        chatPlayer(
                            neutral,
                            "Hello, I'm the tax collector. I'm taxing beards and I can't help noticing you have a beard.",
                        )
                        chatNpc(
                            neutral,
                            "What? I'm a beggar. Do I look as if I have any money? Look, take everything I own why don't you?",
                        )
                        chatNpc(
                            neutral,
                            "You ask me for tax but your bag is so full of stuff you can't even hold the pittance that is the whole of my belongings! Go away and leave me to beg in peace.",
                        )
                    }
                } else {
                    val hooks =
                        hooks(
                            boxes =
                                mapOf(
                                    "The beggar throws a cabbage at you with disdain." to
                                        suspend {
                                            invAddOrDrop(objRepo, FrisTaxObjs.cabbage)
                                            true
                                        }
                                )
                        )
                    runQuestSection(
                        npc,
                        eric,
                        "Collecting the beard tax during The Fremennik Isles",
                        hooks,
                    )
                }
            else -> runQuestSection(npc, eric, "Standard dialogue")
        }
    }

    companion object {
        /* Quest Helper stage values. */
        const val WINDOWS = 200
        const val BEARDS = 210
        const val SPY_AGAIN = 230
        /* The second spy round and the decree (Quest Helper 235-280). */
        const val PERFORM_AGAIN = 235
        const val PERFORMED_AGAIN = 240
        const val REPORTED_AGAIN = 260
        const val DECREE = 270
        const val DECREE_GIVEN = 275
        /** Mawnis has the decree: the champion's gear (yak-hide armour, shield) is next. */
        const val GEAR = 280
        /** The yak-hide armour shown to Mawnis: the Neitiznot shield is next. */
        const val SHIELD = 290
        /** Sworn in as Champion of Neitiznot: the troll caves are next. */
        const val TROLLS = 300
        private const val KING_DEAD_STAGE = 320
        private const val COMPLETE_STAGE = 340

        const val BEARD_TAX = 1000
        /** Wiki: "The tax bag now contains 29,000 coins." */
        const val FULL = 29000
        const val REFUND = 5000
        const val CONTRABAND = "Contraband yak produce."
        private const val DECREE_HANDED = "King Sorvott hands you a document."
        private const val DECREE_AGAIN = "King Sorvott hands you a sealed document."
        private const val BAG_HANDED =
            "Thorkel Silkbeard hands you an empty money bag, which bears the symbol of King Sorvott IV."
    }
}

internal object FrisTaxObjs : ObjReferences() {
    val coins = find("coins")
    val cabbage = find("cabbage")
    /** The royal decree (its internal name is the cache's). */
    val decree = find("frisd_reciept")
    val bag_empty = find("frisd_taxbag_empty")
    val bag_light = find("frisd_taxbag_light")
    val bag_normal = find("frisd_taxbag_normal")
    val bag_hefty = find("frisd_taxbag_hefty")
    val bag_bulging = find("frisd_taxbag_bulging")
    val bags = listOf(bag_empty, bag_light, bag_normal, bag_hefty, bag_bulging)
}

internal object FrisTaxVarBits : VarBitReferences() {
    val weapon = find("frisd_weaponmerchant_taxcollected")
    val ore = find("frisd_oremerchant_taxcollected")
    val fishmonger = find("frisd_fishmonger_taxcollected")
    val armour = find("frisd_armourmerchant_taxcollected")
    val pub = find("frisd_pub_taxcollected")
    val cook = find("frisd_cook_taxcollected")
    /** 1 once you paid Vanligga's window tax (or refunded it): her contraband store opens. */
    val favour = find("frisd_pub_favours")
}

internal object FrisTaxVarps : VarpReferences() {
    /** Server varp (65594): the tax bag's total. */
    val bag = find("fris_tax_bag")
}
