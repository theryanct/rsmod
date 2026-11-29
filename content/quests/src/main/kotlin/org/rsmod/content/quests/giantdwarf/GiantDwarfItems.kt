package org.rsmod.content.quests.giantdwarf

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpObj3
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.knightssword.KnightsSword.Companion.KNIGHTS_SWORD
import org.rsmod.content.skills.magic.utility.TelegrabHooks
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Giant Dwarf's three items fit for a king (stage 20, see [GdStages]):
 * - clothes: Vermundi, Hugi the librarian, the library ladders (book on costumes), coal and logs in
 *   her spinning machine lit with a tinderbox (16 Firemaking), 200 coins;
 * - boots: Saro, Dromund, the left boot from his table (14 Thieving), the right one by Telekinetic
 *   Grab ([TelegrabHooks]; taking it by hand sets his cat on you), paired automatically;
 * - axe: Santiri's rusted battleaxe, 3 cut sapphires (12 Crafting), Thurgo's repair (an iron bar,
 *   and the first time a redberry pie), with Hugi and Reldo pointing the way when The Knight's
 *   Sword isn't done.
 */
class GiantDwarfItems
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(GiantDwarf::class.java, "giant_dwarf") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, GdNpcs.vermundi, GIANT_DWARF, wants = { needsClothes() }) { talkVermundi(it) }
            register(npcTypes, GdNpcs.librarian, GIANT_DWARF, wants = { wantsHugiClothes() || wantsHugiImcando() }) {
                talkHugi(it)
            }
            register(npcTypes, GdNpcs.saro, GIANT_DWARF, wants = { needsBoots() }) { talkSaro(it) }
            register(npcTypes, GdNpcs.dromund, GIANT_DWARF, wants = { needsBoots() && player.gdFlag(GdFlags.SARO_TOLD) }) {
                talkDromund(it)
            }
            register(npcTypes, GdNpcs.santiri, GIANT_DWARF, wants = { player.gdState in GdStages.SCULPTOR until GdStages.COMPLETE }) {
                talkSantiri(it)
            }
            register(npcTypes, GdNpcs.thurgo, GIANT_DWARF, wants = { wantsThurgo() }) { talkThurgo(it) }
            register(npcTypes, GdNpcs.reldo, GIANT_DWARF, wants = { wantsHugiImcando() }) {
                runGd(it, section("Talking to Reldo (with The Knight's Sword incomplete)"))
            }
        }

        bindLocOp(GdLocs.bookcase_ladder, "Climb") { climbLadder() }
        bindLocU(GdLocs.spinning_machine, GdObjs.coal) { loadMachine() }
        for (log in GdObjs.logs) bindLocU(GdLocs.spinning_machine, log) { loadMachine() }
        bindLocU(GdLocs.spinning_machine, GdObjs.tinderbox) { lightMachine() }

        onOpObj3(GdObjs.left_boot) { takeLeftBoot(it.obj) }
        onOpObj3(GdObjs.right_boot) { takeRightBoot() }
        TelegrabHooks.veto { access, obj -> access.grabVeto(obj) }
        TelegrabHooks.taken { access, obj -> access.grabbed(obj) }
        for (boot in listOf(GdObjs.left_boot, GdObjs.right_boot, GdObjs.boots)) {
            onHeldOpLabel(objTypes, boot, "Wear") { wearBoots() }
        }
        onHeldOpLabel(objTypes, GdObjs.clothes, "Wear") { runGd(null, section("Wearing the clothes")) }

        for (axe in GdObjs.axes) {
            onHeldOpLabel(objTypes, axe, "Wield") {
                val restored = axe == GdObjs.axe_new
                runGd(null, section(if (restored) "Trying to wield the restored axe" else "Trying to wield the axe"))
            }
        }
        bindHeldU(GdObjs.axe_old, GdObjs.sapphire) { sapphires(GdObjs.axe_old) }
        bindHeldU(GdObjs.axe_sharpened, GdObjs.sapphire) { sapphires(GdObjs.axe_sharpened) }
    }

    private fun section(title: String): List<Node> = dialogue.section(title)

    private fun ScriptContext.bindLocOp(loc: LocType, label: String, action: suspend ProtectedAccess.() -> Unit) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(loc, op)) return
        onLocOpLabel(locTypes, loc, label) { action() }
    }

    private fun ScriptContext.bindLocU(loc: LocType, obj: ObjType, action: suspend ProtectedAccess.() -> Unit) {
        if (eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(loc.id, obj.id))) return
        onOpLocU(loc, obj) { action() }
    }

    private fun ScriptContext.bindHeldU(first: ObjType, second: ObjType, action: suspend ProtectedAccess.() -> Unit) {
        val type = HeldUEvents.Type::class.java
        if (eventBus.isClaimed(type, EventBus.composeLongKey(first.id, second.id))) return
        if (eventBus.isClaimed(type, EventBus.composeLongKey(second.id, first.id))) return
        onOpHeldU(first, second) { action() }
    }

    private val ProtectedAccess.model: Int
        get() = player.gdBit(GdVarBits.model_state)

    /* Clothes */

    private fun ProtectedAccess.needsClothes(): Boolean =
        player.gdState == GdStages.SCULPTOR && model and GdModel.CLOTHES == 0 && !carries(GdObjs.clothes)

    private fun ProtectedAccess.wantsHugiClothes(): Boolean =
        needsClothes() && player.gdFlag(GdFlags.VERMUNDI_TOLD) && player.gdBit(GdVarBits.vermundi_givenbook) == 0

    private fun ProtectedAccess.wantsHugiImcando(): Boolean =
        player.gdState == GdStages.SCULPTOR &&
            player.gdFlag(GdFlags.SANTIRI_GAVE) &&
            !player.gdFlag(GdFlags.THURGO_FIXED) &&
            !player.isQuestComplete(KNIGHTS_SWORD)

    private suspend fun ProtectedAccess.talkVermundi(npc: Npc) {
        when {
            !player.gdFlag(GdFlags.VERMUNDI_TOLD) -> {
                val hooks =
                    SimpleQuestHooks(
                        options =
                            mapOf("Yes, I'm looking for some special clothes." to { player.setGdFlag(GdFlags.VERMUNDI_TOLD) })
                    )
                runGd(npc, section("Talking to Vermundi"), hooks)
            }
            player.gdBit(GdVarBits.vermundi_givenbook) == 0 -> {
                val hugi = player.gdFlag(GdFlags.HUGI_TOLD)
                val book = carries(GdObjs.book)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has not spoken to Hugi:" to { !hugi },
                                "If the player has spoken to Hugi but did not retrieve the book:" to { hugi && !book },
                                "If the player has the book on costumes:" to { book },
                            ),
                        actions =
                            mapOf(
                                "The player gives the book to Vermundi." to {
                                    if (carries(GdObjs.book)) {
                                        invDel(inv, GdObjs.book)
                                        player.setGdBit(GdVarBits.vermundi_givenbook, 1)
                                    }
                                }
                            ),
                    )
                runGd(npc, section("Returning to Vermundi"), hooks)
            }
            else -> vermundiSpin(npc)
        }
    }

    private suspend fun ProtectedAccess.vermundiSpin(npc: Npc) {
        val loaded = player.gdFlag(GdFlags.MACHINE_LOADED)
        val lit = player.gdFlag(GdFlags.MACHINE_LIT)
        val fuel = carries(GdObjs.coal) && GdObjs.logs.any { carries(it) }
        val coins = carries(GdObjs.coins, CLOTHES_PRICE)
        var paid = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has not loaded the spinning machine:" to { !loaded },
                        "If the player has both items:" to { fuel },
                        "If the player has loaded the spinning machine but not started it:" to { loaded && !lit },
                        "If the player has started the engine on the spinning machine:" to { lit },
                    ),
                actions =
                    mapOf(
                        "" to {
                            if (!paid && carries(GdObjs.coins, CLOTHES_PRICE)) {
                                invDel(inv, GdObjs.coins, CLOTHES_PRICE)
                                invAddOrDrop(objRepo, GdObjs.clothes)
                                player.setGdFlag(GdFlags.CLOTHES_BOUGHT)
                                paid = true
                            }
                        }
                    ),
            )
        // Without 200 coins "I'll pay." stops after the player's line (authored message below).
        val nodes =
            section("Talking to Vermundi after giving her the book").prepared(random).also {
                if (!coins) {
                    val pay = it.findNode { node -> node is Node.Option && node.label == "I'll pay." }
                    val first = pay.children.first()
                    pay.children.clear()
                    pay.children += first
                    pay.children += Node.Action("end")
                }
            }
        runGd(npc, nodes, hooks)
        if (lit && !coins && !paid && !carries(GdObjs.clothes)) {
            mes("You need $CLOTHES_PRICE coins to pay for the clothes.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.talkHugi(npc: Npc) {
        if (wantsHugiClothes()) {
            val hooks =
                SimpleQuestHooks(
                    options =
                        mapOf("Do you know anything about King Alvis' clothes?" to { player.setGdFlag(GdFlags.HUGI_TOLD) })
                )
            runGd(npc, section("Talking to Hugi"), hooks)
        } else {
            runGd(npc, section("Talking to Hugi (with The Knight's Sword incomplete)"))
        }
    }

    private suspend fun ProtectedAccess.climbLadder() {
        val hugi = player.gdFlag(GdFlags.HUGI_TOLD) && needsClothes() && player.gdBit(GdVarBits.vermundi_givenbook) == 0
        val book = carries(GdObjs.book)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Before talking to the librarian:" to { !hugi },
                        "If the player is over 30kg:" to { false },
                        "If the player is under 30kg:" to { !book },
                        "If you already have the book:" to { book },
                    ),
                boxes = mapOf(BOOK_FOUND to { invAddOrDrop(objRepo, GdObjs.book); false }),
            )
        runGd(null, section("Retrieving the book"), hooks)
    }

    private suspend fun ProtectedAccess.loadMachine() {
        if (player.gdBit(GdVarBits.vermundi_givenbook) == 0 || !needsClothes()) {
            mes("Nothing interesting happens.")
            return
        }
        if (player.gdFlag(GdFlags.MACHINE_LOADED)) {
            runGd(null, section("Attempting to light the spinning machine after it is already lit"))
            return
        }
        val log = GdObjs.logs.firstOrNull { carries(it) }
        if (!carries(GdObjs.coal) || log == null) {
            mes("You need some coal and some logs to fuel the spinning machine.") // Authored (not Wiki).
            return
        }
        invDel(inv, GdObjs.coal)
        invDel(inv, log)
        player.setGdFlag(GdFlags.MACHINE_LOADED)
        runGd(null, section("Loading the spinning machine"))
    }

    private suspend fun ProtectedAccess.lightMachine() {
        if (!player.gdFlag(GdFlags.MACHINE_LOADED)) {
            mes("Nothing interesting happens.")
            return
        }
        if (player.gdFlag(GdFlags.MACHINE_LIT)) {
            runGd(null, section("Attempting to light the spinning machine after it is already lit"))
            return
        }
        val level = stat(stats.firemaking)
        // Authored odds: 16 Firemaking needed (Wiki); better the higher above it.
        val lit = level >= FIREMAKING_LEVEL && random.of(0, 99) < (50 + (level - FIREMAKING_LEVEL) * 5)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player succeeds in lighting the logs." to { lit },
                        "If the player fails to light the logs." to { !lit },
                    )
            )
        runGd(null, section("Lighting the spinning machine"), hooks)
        if (lit) player.setGdFlag(GdFlags.MACHINE_LIT)
    }

    /* Boots */

    private fun ProtectedAccess.bootsDone(): Boolean = model and GdModel.BOOTS != 0 || carries(GdObjs.boots)

    private fun ProtectedAccess.needsBoots(): Boolean = player.gdState == GdStages.SCULPTOR && !bootsDone()

    private suspend fun ProtectedAccess.talkSaro(npc: Npc) {
        val title = if (player.gdFlag(GdFlags.SARO_TOLD)) "Talking to Saro again" else "Talking to Saro"
        val hooks =
            SimpleQuestHooks(
                options = mapOf("Yes, I'm looking for a pair of special boots." to { player.setGdFlag(GdFlags.SARO_TOLD) })
            )
        runGd(npc, section(title), hooks)
    }

    private suspend fun ProtectedAccess.talkDromund(npc: Npc) {
        if (player.gdFlag(GdFlags.DROMUND_TOLD)) {
            runGd(npc, section("Talking to Dromund again"))
        } else {
            runGd(npc, section("Talking to Dromund"))
            player.setGdFlag(GdFlags.DROMUND_TOLD)
        }
    }

    /** The cases where a boot (by hand or by spell) isn't worth taking; `true` if one applied. */
    private suspend fun ProtectedAccess.bootRefused(boot: ObjType): Boolean {
        when {
            bootsDone() ->
                runGd(null, section("Trying to pick up the left or right boot while already having the exquisite boots"))
            !needsBoots() || !player.gdFlag(GdFlags.DROMUND_TOLD) ->
                runGd(null, section("Trying to take the boots before talking to Dromund"))
            carries(boot) -> runGd(null, section("Trying to pick up a boot while already having one that looks similar"))
            else -> return false
        }
        return true
    }

    private suspend fun ProtectedAccess.takeLeftBoot(obj: Obj) {
        if (bootRefused(GdObjs.left_boot)) return
        if (stat(stats.thieving) < THIEVING_LEVEL) {
            mes("You need a Thieving level of $THIEVING_LEVEL to steal this boot.") // Authored (not Wiki).
            return
        }
        val seen = random.of(0, 2) == 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is in Dromund's line of sight:" to { seen },
                        "If the player is outside Dromund's line of sight:" to { !seen },
                    )
            )
        runGd(null, section("Taking the left boot"), hooks)
        if (seen) return
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        if (!objRepo.del(obj)) {
            mes("Too late - it's gone!")
            return
        }
        invAdd(inv, GdObjs.left_boot)
        if (pairBoots()) pairedMessage()
    }

    private suspend fun ProtectedAccess.takeRightBoot() {
        if (bootRefused(GdObjs.right_boot)) return
        val hooks = SimpleQuestHooks(conditions = mapOf("If the player is inside the house:" to { true }))
        runGd(null, section("Taking the right boot"), hooks)
    }

    private suspend fun ProtectedAccess.grabVeto(obj: Obj): Boolean =
        obj.type == GdObjs.right_boot.id && bootRefused(GdObjs.right_boot)

    private suspend fun ProtectedAccess.grabbed(obj: Obj) {
        if (obj.type == GdObjs.right_boot.id && pairBoots()) pairedMessage()
    }

    private suspend fun ProtectedAccess.pairedMessage() {
        val hooks = SimpleQuestHooks(conditions = mapOf("If the player has the left and right boot:" to { true }))
        runGd(null, section("Wearing the boots"), hooks)
    }

    private suspend fun ProtectedAccess.wearBoots() {
        val pair = carries(GdObjs.left_boot) && carries(GdObjs.right_boot)
        if (pair) {
            pairBoots()
            pairedMessage()
            return
        }
        val held = carries(GdObjs.boots)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player only has one boot:" to { !held },
                        "If the player has exquisite boots:" to { held },
                    )
            )
        runGd(null, section("Wearing the boots"), hooks)
    }

    /* The axe */

    private suspend fun ProtectedAccess.talkSantiri(npc: Npc) {
        if (!player.gdFlag(GdFlags.SANTIRI_GAVE)) {
            santiriFirst(npc)
            return
        }
        val given = model and GdModel.AXE != 0
        val fixed = player.gdFlag(GdFlags.THURGO_FIXED)
        val none = GdObjs.axes.none { carries(it) }
        val lost = none && !fixed && !given
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player still has the axe:" to { carries(GdObjs.axe_old) },
                        "If the player lost the axe:" to { lost },
                        "If the player lost the axe after having Thurgo repair it:" to { none && fixed && !given },
                        "If the player still has the axe and added sapphires to it:" to { carries(GdObjs.axe_sapphires) },
                        "If the player still has the axe and has had it restored by Thurgo:" to {
                            carries(GdObjs.axe_sharpened)
                        },
                        "If the player still has the axe and has fully restored it:" to { carries(GdObjs.axe_new) },
                        "If the player has given the axe to Riki:" to { given },
                    )
            )
        runGd(npc, section("Talking to Santiri again"), hooks)
        if (lost && player.gdState == GdStages.SCULPTOR && GdObjs.axes.none { carries(it) }) {
            invAddOrDrop(objRepo, GdObjs.axe_old)
        }
    }

    private suspend fun ProtectedAccess.santiriFirst(npc: Npc) {
        val smithing = stat(stats.smithing)
        val knights = player.isQuestComplete(KNIGHTS_SWORD)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has a Smithing level between 1 and 29:" to { smithing < 30 },
                        "If the player has a Smithing level between 30 and 74:" to { smithing in 30..74 },
                        "If the player has a Smithing level between 75 and 98:" to { smithing in 75..98 },
                        "If the player has level 99 Smithing:" to { smithing >= 99 },
                        "If the player has not completed The Knight's Sword:" to { !knights },
                        "If the player has completed The Knight's Sword:" to { knights },
                    ),
                // Both Knight's Sword branches end "continues" right before he hands it over.
                actions =
                    mapOf(
                        "continues" to {
                            if (!player.gdFlag(GdFlags.SANTIRI_GAVE)) {
                                invAddOrDrop(objRepo, GdObjs.axe_old)
                                player.setGdFlag(GdFlags.SANTIRI_GAVE)
                            }
                        }
                    ),
            )
        runGd(npc, section("Talking to Santiri"), hooks)
    }

    private suspend fun ProtectedAccess.sapphires(axe: ObjType) {
        if (stat(stats.crafting) < CRAFTING_LEVEL) {
            mes("You need a Crafting level of $CRAFTING_LEVEL to do this.") // Authored (not Wiki).
            return
        }
        if (invTotal(inv, GdObjs.sapphire) < SAPPHIRES) {
            runGd(null, section("Using fewer than three sapphires on the axe"))
            return
        }
        invDel(inv, GdObjs.sapphire, SAPPHIRES)
        if (axe == GdObjs.axe_old) {
            invReplace(inv, GdObjs.axe_old, 1, GdObjs.axe_sapphires)
            runGd(null, section("Using sapphires on the axe before having Thurgo repair it"))
        } else {
            invReplace(inv, GdObjs.axe_sharpened, 1, GdObjs.axe_new)
            player.setGdBit(GdVarBits.axe_fixed_once, 1)
            runGd(null, section("Using the sapphires on the axe after having Thurgo repair it"))
        }
    }

    private fun ProtectedAccess.wantsThurgo(): Boolean {
        if (player.gdState != GdStages.SCULPTOR || model and GdModel.AXE != 0) return false
        val unrepaired = carries(GdObjs.axe_old) || carries(GdObjs.axe_sapphires)
        return unrepaired || player.gdFlag(GdFlags.THURGO_FIXED)
    }

    private suspend fun ProtectedAccess.talkThurgo(npc: Npc) {
        if (player.gdFlag(GdFlags.THURGO_FIXED)) {
            var lost = false
            val hooks = SimpleQuestHooks(options = mapOf("I've lost that axe you repaired for me." to { lost = true }))
            runGd(npc, section("Talking to Thurgo after he has repaired the axe"), hooks)
            if (lost && GdObjs.axes.none { carries(it) }) invAddOrDrop(objRepo, GdObjs.axe_sharpened)
            return
        }
        var home = false
        val hooks = thurgoHooks { home = true }
        if (player.gdBit(GdVarBits.pie_given) == 1) {
            runGd(npc, section("Talking to Thurgo after being asked for an iron bar"), hooks)
            if (carries(GdObjs.iron_bar)) {
                val rest = section("Talking to Thurgo").findNode { it is Node.Cond && it.text == HAS_BAR }.children.drop(2)
                runGd(npc, rest.prepared(random), hooks)
            }
        } else {
            runGd(npc, thurgoFirstNodes(), hooks)
        }
        if (player.gdBit(GdVarBits.pie_given) == 1 && !player.gdFlag(GdFlags.THURGO_FIXED)) {
            player.setGdFlag(GdFlags.THURGO_ASKED)
        }
        if (home) {
            telejump(collision.nearestWalkable(BLASIDAR))
            delay(1)
        }
    }

    /** "Talking to Thurgo" with the nested pie offers (a bare "below") pointing at the real one. */
    private fun ProtectedAccess.thurgoFirstNodes(): List<Node> {
        val pie = carries(GdObjs.redberry_pie)
        val nodes =
            section("Talking to Thurgo").prepared(
                random,
                exclude = { !pie && it is Node.Option && it.label == PIE_OFFER },
            )
        if (!pie) return nodes
        val real = nodes.first { it is Node.Option && it.label == PIE_OFFER }
        fun patch(list: List<Node>) {
            for (node in list) {
                if (node !== real && node is Node.Option && node.label == PIE_OFFER) {
                    node.children.clear()
                    node.children += real.children
                    continue
                }
                patch(node.children)
            }
        }
        patch(nodes.filter { it !== real })
        return nodes
    }

    private fun ProtectedAccess.thurgoHooks(goHome: () -> Unit): SimpleQuestHooks {
        val knights = player.isQuestComplete(KNIGHTS_SWORD)
        val bar = carries(GdObjs.iron_bar)
        val sapphires = carries(GdObjs.axe_sapphires)
        val repair: suspend () -> Boolean = {
            repairAxe()
            false
        }
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has not completed The Knight's Sword:" to { !knights },
                    "If the player has completed The Knight's Sword:" to { knights },
                    "If the player does not have an iron bar:" to { !bar },
                    HAS_BAR to { bar },
                    "If the sapphires haven't been added yet:" to { !sapphires },
                    "If the sapphires were already added:" to { sapphires },
                ),
            boxes =
                mapOf(
                    "You hand over the pie. Thurgo eats the pie. Thurgo pats his stomach." to {
                        if (carries(GdObjs.redberry_pie)) {
                            invDel(inv, GdObjs.redberry_pie)
                            player.setGdBit(GdVarBits.pie_given, 1)
                        }
                        false
                    },
                    "You are well on your way to restoring the axe. Do you wish to return to Keldagrim now?" to repair,
                    "You have restored the axe to its former glory! You should return to Blasidar in Keldagrim now, do you wish to return at once?" to
                        repair,
                ),
            options = mapOf("Return to Keldagrim immediately." to { goHome() }),
        )
    }

    private fun ProtectedAccess.repairAxe() {
        if (player.gdFlag(GdFlags.THURGO_FIXED) || !carries(GdObjs.iron_bar)) return
        when {
            carries(GdObjs.axe_old) -> invReplace(inv, GdObjs.axe_old, 1, GdObjs.axe_sharpened)
            carries(GdObjs.axe_sapphires) -> {
                invReplace(inv, GdObjs.axe_sapphires, 1, GdObjs.axe_new)
                player.setGdBit(GdVarBits.axe_fixed_once, 1)
            }
            else -> return
        }
        invDel(inv, GdObjs.iron_bar)
        player.setGdFlag(GdFlags.THURGO_FIXED)
        player.setGdFlag(GdFlags.THURGO_ASKED, on = false)
    }

    private companion object {
        const val CLOTHES_PRICE = 200
        const val FIREMAKING_LEVEL = 16
        const val THIEVING_LEVEL = 14
        const val CRAFTING_LEVEL = 12
        const val SAPPHIRES = 3

        const val PIE_OFFER = "Would you like a redberry pie?"
        const val HAS_BAR = "If the player has an iron bar:"
        const val BOOK_FOUND =
            "You dust off the book you just retrieved and read the title: 'Scholars Guide to Dwarven Costumes'. Just what you need! You can take this to the clothes stall in the palace market now."

        /** Blasidar's house (his spawn 2907,10205): Thurgo's "Return to Keldagrim immediately". */
        val BLASIDAR = CoordGrid(2906, 10204, 0)
    }
}
