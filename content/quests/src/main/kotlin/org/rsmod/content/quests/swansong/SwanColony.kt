package org.rsmod.content.quests.swansong

import jakarta.inject.Inject
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.firemakingLvl
import org.rsmod.api.player.stat.smithingLvl
import org.rsmod.api.player.tools.hasAnyTool
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onApNpc4
import org.rsmod.api.script.onApNpc5
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.ShopGates
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.swansong.SwanSong.Companion.SWAN_SONG
import org.rsmod.content.skills.fishing.FishingHooks
import org.rsmod.content.skills.fishing.QuestFishing
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Swan Song's odd jobs in the Piscatoris Fishing Colony, and the colony after the quest:
 * - Franklin Caranos: logs in the metal press's firebox (Firemaking 42 to light it), iron bars
 *   pressed into sheets (Smithing 45, 20 xp each; the bars from the colony's small furnace and the
 *   iron rocks / dead trees outside via the Smithing, Mining and Woodcutting skills), the sheets
 *   hammered onto the five broken sections of the west wall. After the quest he buys sheets.
 * - Arnold Lydspor: 5 fresh monkfish from the quest fishing spot (small net, Fishing 62, through
 *   the Fishing skill's [QuestFishing]; three sea trolls come out of the sea on the 1st, 3rd and
 *   4th catch), cooked on a range (Cooking skill, `cooking.tsv`). His bank, collection box and
 *   shop open after the quest.
 * - The colony's monkfish spots (`swan_fishingspot`) are gated until the quest is complete
 *   ([FishingHooks]).
 */
class SwanColony
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
    private val questFishing: QuestFishing,
) : PluginScript() {
    /** The fishing troll each player must kill before fishing on (a temp spawn). */
    private val fishingTrolls = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, SwanNpcs.franklin, SWAN_SONG, wants = { true }) { talkFranklin(it) }
            register(npcTypes, SwanNpcs.arnold, SWAN_SONG, wants = { true }) { talkArnold(it) }
            // Devin is spawned as the op-less `swan_boat_colonist` (shown to stage 30).
            forwardBase(npcTypes, SwanNpcs.boat_colonist, SwanNpcs.devin)
            for (colonist in listOf(SwanNpcs.devin, SwanNpcs.george, SwanNpcs.ramara)) {
                register(npcTypes, colonist, SWAN_SONG, wants = { player.swanStage == SwanStage.QUEEN_DEAD }) {
                    val section =
                        if (colonist.id == SwanNpcs.ramara.id) "Talking to Ramara du Croissant"
                        else "Talking to Everyone else"
                    // The Wiki's "Everyone else" speaker is the colonist being talked to.
                    swanSection(it, section, speakers = emptyMap())
                }
            }
        }
        ShopGates.register(SwanNpcs.arnold) { npc ->
            if (player.isQuestComplete(SWAN_SONG)) {
                true
            } else {
                swanSection(npc, "Attempting to trade with Arnold", speakers = emptyMap())
                false
            }
        }
        onApNpc4(SwanNpcs.arnold) { if (isWithinApRange(it.npc, distance = 2)) arnoldBank(it.npc) }
        onOpNpc4(SwanNpcs.arnold) { arnoldBank(it.npc) }
        onApNpc5(SwanNpcs.arnold) { if (isWithinApRange(it.npc, distance = 2)) arnoldCollect(it.npc) }
        onOpNpc5(SwanNpcs.arnold) { arnoldCollect(it.npc) }
        onOpNpcU(SwanNpcs.arnold) { usedOnArnold(it.npc, it.objType) }
        onOpNpcU(SwanNpcs.franklin, SwanObjs.iron_sheet) {
            swanSection(it.npc, "Using iron sheet on Franklin", speakers = emptyMap())
        }

        bindPress()
        bindWalls()
        onLocOpLabel(locTypes, SwanLocs.pickaxe, "Take") { takeTool(SwanObjs.pickaxe, SwanVarBits.pickaxe) }
        onLocOpLabel(locTypes, SwanLocs.hatchet, "Take") { takeTool(SwanObjs.axe, SwanVarBits.hatchet) }
        onLocOpLabel(locTypes, SwanLocs.desk, "Search") { searchDesk() }
        onHeldOpLabel(objTypes, SwanObjs.book, "Read") { readBook() }

        onLocOpLabel(locTypes, SwanLocs.fishing_spot, "Net") { fishSpot(it) }
        FishingHooks.gate(SwanNpcs.fishing_spot) { player ->
            // authored: OSRS keeps the colony shut (an instance) until the quest is done.
            if (player.isQuestComplete(SWAN_SONG)) null else "You need to complete Swan Song to fish here."
        }
        onEvent<NpcKilledEvent> { killed(this) }
    }

    private val ProtectedAccess.stage: Int
        get() = player.swanStage

    private val ProtectedAccess.franklin: Int
        get() = player.sub(SwanVarBits.franklin)

    private val ProtectedAccess.arnold: Int
        get() = player.sub(SwanVarBits.arnold)

    private fun ProtectedAccess.wallsFixed(): Int = SwanVarBits.walls.count { player.vars[it] == 1 }

    /** Carried, worn or on the tool belt. */
    private fun ProtectedAccess.hasHammer(): Boolean =
        player.hasAnyTool(listOf(SwanObjs.hammer, SwanObjs.imcando_hammer))

    /* Franklin Caranos */

    private suspend fun ProtectedAccess.talkFranklin(npc: Npc) {
        val stage = stage
        when {
            stage < SwanStage.JOBS -> swanSection(npc, "Talking to Franklin", speakers = emptyMap())
            stage == SwanStage.JOBS -> franklinJobs(npc)
            stage < SwanStage.SEEDS -> swanSection(npc, "Talking to Franklin again", speakers = emptyMap())
            stage < SwanStage.QUEEN_DEAD -> swanSection(npc, "Talking to Franklin (2)", speakers = emptyMap())
            stage == SwanStage.QUEEN_DEAD -> swanSection(npc, "Talking to Franklin (3)", speakers = emptyMap())
            else -> franklinAfter(npc)
        }
    }

    private suspend fun ProtectedAccess.franklinJobs(npc: Npc) {
        val franklin = franklin
        val arnoldDone = arnold >= SwanSub.ARNOLD_DONE
        when {
            franklin == 0 -> {
                // Saved with the tinderbox before the pages ("Anyway, take this tinderbox..."),
                // so a closed chat can't lose it.
                val had = carries(SwanObjs.tinderbox)
                player.setSub(SwanVarBits.franklin, SwanSub.FRANKLIN_ASKED)
                if (!had) give(objRepo, SwanObjs.tinderbox)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player is not carrying a tinderbox:" to { !had },
                                "If the player has a tinderbox:" to { true },
                            )
                    )
                swanSection(npc, "Helping Franklin", hooks, speakers = emptyMap())
            }
            franklin < SwanSub.FRANKLIN_LIT ->
                swanSection(npc, "Talking to Franklin before lighting the firebox", speakers = emptyMap())
            franklin == SwanSub.FRANKLIN_LIT && wallsFixed() < WALLS -> franklinWalls(npc)
            franklin == SwanSub.FRANKLIN_LIT -> {
                player.setSub(SwanVarBits.franklin, SwanSub.FRANKLIN_DONE)
                jobsFinished()
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf("Before helping Arnold:" to { !arnoldDone }, "After helping Arnold:" to { arnoldDone })
                    )
                swanSection(npc, "Talking to Franklin after fixing the wall", hooks, speakers = emptyMap())
            }
            arnoldDone -> swanSection(npc, "Talking to Franklin after helping Arnold", speakers = emptyMap())
            else -> {
                val hooks = SimpleQuestHooks(conditions = mapOf("Before helping Arnold:" to { true }))
                swanSection(npc, "Talking to Franklin after fixing the wall", hooks, speakers = emptyMap())
            }
        }
    }

    /** "How are you getting on?" with the press lit: sheets still to make, and his hammer. */
    private suspend fun ProtectedAccess.franklinWalls(npc: Npc) {
        val fixed = wallsFixed()
        val left = WALLS - fixed
        val sheets = invTotal(inv, SwanObjs.iron_sheet)
        val need = left - sheets
        var hammer = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "With no sheets in inventory and no repaired walls:" to { sheets == 0 && fixed == 0 },
                        "After making some sheets or repairing some walls:" to { need > 0 },
                        "With the correct amount of sheets:" to { need <= 0 },
                        "If the player doesn't have a hammer:" to { !hasHammer() },
                    ),
                // The hammer: "Hammer? Not a problem - here's mine." (the other branches say `above`).
                actions = mapOf("" to { give(objRepo, SwanObjs.hammer) }, "above" to { hammer = true }),
                rewrites = { text ->
                    text
                        .replace(
                            "[the broken sections/[Amount] more bits of wall/the last piece of wall]",
                            when (left) {
                                WALLS -> "the broken sections"
                                1 -> "the last piece of wall"
                                else -> "$left more bits of wall"
                            },
                        )
                        .replace("[[Amount] more/another]", if (need == 1) "another" else "$need more")
                        .replace("[sheets/sheet]", if (need == 1) "sheet" else "sheets")
                },
            )
        swanSection(npc, "Talking to Franklin after lighting the firebox and before fixing the wall", hooks, speakers = emptyMap())
        if (hammer && !hasHammer()) {
            startDialogue(npc) {
                chatPlayer(neutral, "Also I think I need a hammer.")
                chatNpc(neutral, "Hammer? Not a problem - here's mine.")
            }
            give(objRepo, SwanObjs.hammer)
        }
    }

    /** After the quest: he buys iron sheets at 20 gp each. */
    private suspend fun ProtectedAccess.franklinAfter(npc: Npc) {
        val sheets = invTotal(inv, SwanObjs.iron_sheet)
        if (sheets == 0) {
            swanSection(npc, "Standard dialogue", dialogue = SwanDialogue.franklin, speakers = emptyMap())
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("With one sheet:" to { sheets == 1 }, "With multiple sheets:" to { sheets > 1 }),
                actions =
                    mapOf(
                        "" to {
                            val sold = invTotal(inv, SwanObjs.iron_sheet)
                            if (sold > 0) {
                                invDel(inv, SwanObjs.iron_sheet, sold)
                                give(objRepo, SwanObjs.coins, sold * SHEET_PRICE)
                            }
                        }
                    ),
                rewrites = { it.replace("[amount]", (sheets * SHEET_PRICE).toString()) },
            )
        swanSection(npc, "With one or more iron sheets in inventory", hooks, dialogue = SwanDialogue.franklin, speakers = emptyMap())
    }

    /* The metal press and the wall */

    private fun ScriptContext.bindPress() {
        for (log in SwanObjs.logs) {
            onOpLocU(SwanLocs.firebox, log) { logsIn(log) }
            onOpLocU(SwanLocs.firebox_logs, log) { pressLine("Using any other item on the metal press or firebox") }
            onOpLocU(SwanLocs.firebox_lit, log) { pressLine("Using any other item on the metal press or firebox") }
            onOpLocU(SwanLocs.press, log) { pressLine("Using the tinderbox or logs on the metal press") }
            onOpLocU(SwanLocs.press_cold, log) { pressLine("Using the tinderbox or logs on the metal press") }
        }
        // authored: tinderbox on the empty firebox (the transcript only covers it filled or lit).
        onOpLocU(SwanLocs.firebox, SwanObjs.tinderbox) { mes("There's nothing in the firebox to light.") }
        onOpLocU(SwanLocs.firebox_logs, SwanObjs.tinderbox) { lightFirebox() }
        onOpLocU(SwanLocs.firebox_lit, SwanObjs.tinderbox) { pressLine("Using the tinderbox on the firebox again") }
        onOpLocU(SwanLocs.press, SwanObjs.tinderbox) { pressLine("Using the tinderbox or logs on the metal press") }
        onOpLocU(SwanLocs.press_cold, SwanObjs.tinderbox) { pressLine("Using the tinderbox or logs on the metal press") }
        for (firebox in listOf(SwanLocs.firebox, SwanLocs.firebox_logs, SwanLocs.firebox_lit)) {
            onOpLocU(firebox, SwanObjs.iron_bar) { pressLine("Using the iron bars on the firebox") }
            onOpLocU(firebox) { pressLine("Using any other item on the metal press or firebox") }
        }
        onOpLocU(SwanLocs.press_cold, SwanObjs.iron_bar) {
            pressLine("Attempting to flatten iron bars before lighting the firebox")
        }
        onOpLocU(SwanLocs.press, SwanObjs.iron_bar) { pressBar() }
        for (press in listOf(SwanLocs.press, SwanLocs.press_cold)) {
            onOpLocU(press, SwanObjs.iron_sheet) { pressLine("Using an iron sheet on the metal press") }
            onOpLocU(press) { pressLine("Using any other item on the metal press or firebox") }
        }
    }

    private suspend fun ProtectedAccess.pressLine(section: String) {
        swanSection(null, section)
    }

    private suspend fun ProtectedAccess.logsIn(log: ObjType) {
        if (stage != SwanStage.JOBS || franklin > SwanSub.FRANKLIN_ASKED || !carries(log)) {
            pressLine("Using any other item on the metal press or firebox")
            return
        }
        invDel(inv, log, 1)
        player.setSub(SwanVarBits.franklin, SwanSub.FRANKLIN_LOGS)
        pressLine("Using the logs on the firebox")
    }

    private suspend fun ProtectedAccess.lightFirebox() {
        if (player.firemakingLvl < FIREMAKING_LEVEL) {
            // authored: the Wiki gives no message for the Firemaking requirement.
            mes("You need a Firemaking level of $FIREMAKING_LEVEL to light the firebox.")
            return
        }
        player.setSub(SwanVarBits.franklin, SwanSub.FRANKLIN_LIT)
        pressLine("Using the tinderbox on the firebox")
    }

    private suspend fun ProtectedAccess.pressBar() {
        if (player.smithingLvl < SMITHING_LEVEL) {
            // authored: the Wiki gives no message for the Smithing requirement.
            mes("You need a Smithing level of $SMITHING_LEVEL to use the metal press.")
            return
        }
        if (!carries(SwanObjs.iron_bar)) return
        invDel(inv, SwanObjs.iron_bar, 1)
        invAdd(inv, SwanObjs.iron_sheet, 1)
        statAdvance(stats.smithing, SHEET_XP * xpMods.get(player, stats.smithing))
        pressLine("Using an iron bar on the metal press")
    }

    private fun ScriptContext.bindWalls() {
        for (wall in SwanLocs.broken_walls) {
            onOpLocU(wall, SwanObjs.iron_sheet) { patch(it.loc) }
            onOpLocU(wall, SwanObjs.hammer) { swanSection(null, "Using hammer on the broken wall") }
            onOpLocU(wall) { swanSection(null, "Using any other item on the broken wall") }
        }
        for (wall in SwanLocs.fixed_walls) {
            onOpLocU(wall, SwanObjs.iron_sheet) { swanSection(null, "Using iron sheet on an already repaired wall") }
            onOpLocU(wall, SwanObjs.hammer) { swanSection(null, "Using hammer on an already repaired wall") }
        }
    }

    /** An iron sheet hammered onto the broken section at [wall] (its varbit by coords). */
    private suspend fun ProtectedAccess.patch(wall: BoundLocInfo) {
        val index = SwanCoords.WALLS.indexOf(wall.coords)
        if (index < 0) return
        if (!hasHammer()) {
            mes("You need a hammer to fix the wall.") // authored: Franklin hands one over in OSRS.
            return
        }
        if (!carries(SwanObjs.iron_sheet)) return
        invDel(inv, SwanObjs.iron_sheet, 1)
        player.setSub(SwanVarBits.walls[index], 1)
        swanSection(null, "Using iron sheet on the broken wall")
    }

    private fun ProtectedAccess.takeTool(obj: ObjType, varbit: VarBitType) {
        if (player.sub(varbit) != 0) return
        invAddOrDrop(objRepo, obj)
        player.setSub(varbit, 1)
    }

    /* Arnold Lydspor */

    private suspend fun ProtectedAccess.talkArnold(npc: Npc) {
        val stage = stage
        when {
            stage < SwanStage.JOBS -> swanSection(npc, "Talking to Arnold", speakers = emptyMap())
            stage == SwanStage.JOBS -> arnoldJobs(npc)
            stage < SwanStage.SEEDS -> swanSection(npc, "Talking to Arnold again (2)", speakers = emptyMap())
            stage < SwanStage.QUEEN_DEAD -> swanSection(npc, "Talking to Arnold (2)", speakers = emptyMap())
            stage == SwanStage.QUEEN_DEAD -> swanSection(npc, "Talking to Arnold (3)", speakers = emptyMap())
            else -> arnoldAfter(npc)
        }
    }

    private suspend fun ProtectedAccess.arnoldJobs(npc: Npc) {
        val arnold = arnold
        if (arnold == 0) {
            // Saved with the small fishing net before the pages ("Ja, is not a problem.").
            val had = hasNet()
            player.setSub(SwanVarBits.arnold, SwanSub.ARNOLD_ASKED)
            if (!had) give(objRepo, SwanObjs.net)
            val hooks = SimpleQuestHooks(conditions = mapOf("If the player does not have a net:" to { !had }))
            swanSection(npc, "Helping Arnold", hooks, speakers = emptyMap())
            return
        }
        if (arnold >= SwanSub.ARNOLD_DONE) {
            val section =
                if (franklin >= SwanSub.FRANKLIN_DONE) "Talking to Arnold after helping Franklin"
                else "Talking to Arnold before helping Franklin"
            swanSection(npc, section, speakers = emptyMap())
            return
        }
        val cooked = invTotal(inv, SwanObjs.fresh)
        val raw = invTotal(inv, SwanObjs.raw_fresh)
        if (cooked == 0 && raw == 0) {
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "With no fish:" to { SwanObjs.other_fish.none { carries(it) } },
                            "With the wrong type of fish:" to { true },
                        )
                )
            swanSection(npc, "Talking to Arnold again", hooks, speakers = emptyMap())
            return
        }
        handIn(npc, cooked)
    }

    /** Cooked fresh monkfish handed over (saved as they change hands), raw ones refused. */
    private suspend fun ProtectedAccess.handIn(npc: Npc, cooked: Int) {
        val given = player.sub(SwanVarBits.fish)
        val franklinDone = franklin >= SwanSub.FRANKLIN_DONE
        var left = SwanSub.MONKFISH - given
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Before cooking monkfish:" to { cooked == 0 },
                        "With some cooked monkfish:" to {
                            if (given + cooked < SwanSub.MONKFISH) {
                                invDel(inv, SwanObjs.fresh, cooked)
                                player.setSub(SwanVarBits.fish, given + cooked)
                                left = SwanSub.MONKFISH - given - cooked
                                true
                            } else {
                                false
                            }
                        },
                        "After giving Arnold all 5 cooked monkfish:" to {
                            invDel(inv, SwanObjs.fresh, SwanSub.MONKFISH - given)
                            player.setSub(SwanVarBits.fish, SwanSub.MONKFISH)
                            player.setSub(SwanVarBits.arnold, SwanSub.ARNOLD_DONE)
                            jobsFinished()
                            true
                        },
                        "Before helping Franklin:" to { !franklinDone },
                        "After helping Franklin:" to { franklinDone },
                    ),
                rewrites = { it.replace("[amount]", left.toString()) },
            )
        swanSection(npc, "Talking to Arnold after fishing", hooks, speakers = emptyMap())
    }

    private fun ProtectedAccess.hasNet(): Boolean = player.hasTool(SwanObjs.net)

    /** After the quest: his bank, collection box, shop and a cabbage for a chat. */
    private suspend fun ProtectedAccess.arnoldAfter(npc: Npc) {
        var opened: (ProtectedAccess.() -> Unit)? = null
        var trade = false
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Can you open my bank account, please?" to { opened = { openBank() } },
                        "I'd like to collect items." to { opened = { openCollection() } },
                        "Would you like to trade?" to { trade = true },
                    ),
                actions = mapOf("" to { if (opened == null && !trade) give(objRepo, SwanObjs.cabbage) }),
                // No Bank PIN here.
                visibility = mapOf("I'd like to check my Bank PIN settings." to { false }),
            )
        swanSection(npc, "Standard dialogue", hooks, dialogue = SwanDialogue.arnold, speakers = emptyMap())
        opened?.invoke(this)
        if (trade) opNpc3(npc)
    }

    private suspend fun ProtectedAccess.arnoldBank(npc: Npc) {
        if (player.isQuestComplete(SWAN_SONG)) openBank()
        else swanSection(npc, "Attempting bank with Arnold", speakers = emptyMap())
    }

    private suspend fun ProtectedAccess.arnoldCollect(npc: Npc) {
        if (player.isQuestComplete(SWAN_SONG)) openCollection()
        else swanSection(npc, "Attempting to collect from Arnold", speakers = emptyMap())
    }

    private fun ProtectedAccess.openBank() {
        ifOpenMainSidePair(main = interfaces.bank_main, side = interfaces.bank_side)
    }

    private fun ProtectedAccess.openCollection() {
        ifOpenMainModal(interfaces.ge_collection_box)
    }

    private suspend fun ProtectedAccess.usedOnArnold(npc: Npc, obj: UnpackedObjType) {
        if (stage == SwanStage.JOBS && (obj.id == SwanObjs.fresh.id || obj.id == SwanObjs.raw_fresh.id)) {
            talkArnold(npc)
            return
        }
        swanSection(npc, "Using an item on Arnold", speakers = emptyMap())
    }

    /* Fishing for Arnold */

    private val freshCatch by lazy {
        QuestFishing.Catch(
            fish = SwanObjs.raw_fresh,
            level = FISHING_LEVEL,
            xp = 1.0,
            // The monkfish net curve (Fishing.kt MonkfishNet); the Wiki gives no separate chart.
            low = 48,
            high = 90,
            message = "You catch a fresh monkfish.", // authored: the Wiki gives no catch message.
        )
    }

    /** Fresh monkfish caught so far (raw, cooked and handed in). */
    private fun ProtectedAccess.caught(): Int =
        invTotal(inv, SwanObjs.raw_fresh) + invTotal(inv, SwanObjs.fresh) + player.sub(SwanVarBits.fish)

    private fun ProtectedAccess.trollAlive(): Boolean {
        val troll = fishingTrolls[player.uid.packed] ?: return false
        if (troll.isSlotAssigned) return true
        fishingTrolls.remove(player.uid.packed)
        return false
    }

    private fun ProtectedAccess.fishSpot(spot: BoundLocInfo) {
        if (stage != SwanStage.JOBS || arnold >= SwanSub.ARNOLD_DONE) {
            mes("You don't need any more fresh monkfish.") // authored
            return
        }
        if (trollAlive()) {
            mes("You'll have to deal with the sea troll first.") // authored
            return
        }
        with(questFishing) {
            net(
                spot,
                freshCatch,
                stop = { trollAlive() || caught() >= SwanSub.MONKFISH },
                onCatch = { afterCatch() },
            )
        }
    }

    /** The 1st, 3rd and 4th catch bring a sea troll out of the sea (one at a time). */
    private fun ProtectedAccess.afterCatch() {
        val killed = player.sub(SwanVarBits.trolls)
        if (killed >= SwanSub.FISHING_TROLLS || caught() < TROLL_CATCHES[killed]) return
        val (type, text) =
            when (killed) {
                0 -> SwanNpcs.troll_fishing_1 to "Your activity attracts a sea troll!"
                1 -> SwanNpcs.troll_fishing_2 to "Your activity attracts a bigger sea troll!"
                else -> SwanNpcs.troll_fishing_3 to "Your activity attracts an even bigger sea troll!"
            }
        val troll = Npc(npcTypes[type], player.coords.translate(1, 0))
        npcRepo.add(troll, TROLL_TICKS)
        fishingTrolls[player.uid.packed] = troll
        troll.opPlayer2(player, aiInteractions)
        mes(text)
    }

    private fun killed(event: NpcKilledEvent) {
        val type = event.npc.type.id
        val fishing = listOf(SwanNpcs.troll_fishing_1, SwanNpcs.troll_fishing_2, SwanNpcs.troll_fishing_3)
        if (fishing.none { it.id == type }) return
        val player = event.hero
        if (player.swanStage != SwanStage.JOBS) return
        val killed = player.sub(SwanVarBits.trolls)
        if (killed < SwanSub.FISHING_TROLLS) player.setSub(SwanVarBits.trolls, killed + 1)
        val pending = fishingTrolls.remove(player.uid.packed)
        if (pending != null && pending !== event.npc && pending.isSlotAssigned) npcRepo.del(pending, Int.MAX_VALUE)
    }

    /* Herman's desk */

    private suspend fun ProtectedAccess.searchDesk() {
        var took = false
        val hooks = SimpleQuestHooks(actions = mapOf("" to { took = true }))
        if (owns(SwanObjs.book)) {
            mes("There's nothing else of interest on the desk.") // authored
            return
        }
        commitOnClose({ if (took && !owns(SwanObjs.book)) give(objRepo, SwanObjs.book) }) {
            swanSection(null, "Searching Herman's desk", hooks)
        }
    }

    private suspend fun ProtectedAccess.readBook() {
        // wiki: Transcript:Herman's book (the book's text, one part per page).
        startDialogue { for (page in BOOK_PAGES) mesbox(page) }
    }

    private companion object {
        const val WALLS = 5
        const val SHEET_PRICE = 20
        const val SHEET_XP = 20.0
        const val FIREMAKING_LEVEL = 42
        const val SMITHING_LEVEL = 45
        const val FISHING_LEVEL = 62
        const val TROLL_TICKS = 1500
        /** Catches (fresh monkfish caught) at which the 1st, 2nd and 3rd troll appear. */
        val TROLL_CATCHES = intArrayOf(1, 3, 4)

        val BOOK_PAGES =
            listOf(
                "This world of Gielinor has always had its share of heroes throughout its history. Tales of the " +
                    "daring exploits of legendary figures such as Arrav, Camorra, Robert and Wally have held " +
                    "children spellbound for generations.",
                "But even in these modern times, the world still needs heroes. One such figure, standing " +
                    "protectively between civilisation and the forces of chaos, is that of Dionysius.",
                "The young Dionysius was educated in Varrock, where records tell us that he regularly attended " +
                    "the local Saradominist chapel.",
                "Local tradition has it that Dionysius led a band of young men to graffiti the Zamorakian temple " +
                    "in the south of the city, although doubtless such things have happened often in the busy " +
                    "city that is Varrock.",
                "It was expected that Dionysius would become a priest, but he seems to have had other plans..",
                "At the age of 15, the age at which children of that era completed their education, Dionysius " +
                    "is reported to have turned down a prestigious invitation to study on the holy island of " +
                    "Entrana.",
                "Instead he declared a wish to travel the world before settling to a permanent career.",
                "The path trodden by the young Dionysius is a winding one. The older dwarves living near " +
                    "Keldagrim remember a youth of that name travelling through their mines at that time.",
                "They claim that he gave them great assistance in defending the mines from a rogue tribe of " +
                    "trolls, eventually driving the trolls out of those mines completely.",
                "It is believed that the young Dionysius travelled amongst the mountain tribes after he left the " +
                    "dwarves.",
                "One tribe, now disbanded, used to tell of a strange mystical warrior named 'Deesus' - surely a " +
                    "corruption of 'Dionysius' - who helped defend their camp from the monsters that roam the " +
                    "northern lands. 'Deesus' was said to be an invincible warrior who wielded a powerful staff.",
                "Dionysius subsequently travelled across the seas to the tropical island of Karamja, where some " +
                    "of the oldest natives tell of how he brought with him strange herbs that increased their " +
                    "powers in combat.",
                "He is also remembered for venturing into the deep caves underneath that island, where very few " +
                    "dare to tread.",
                "One Karamjan family claims that a pale-skinned 'shaman' visited their village a few generations " +
                    "ago and told them to build a hut over the entrance to the caves and demand money from anyone " +
                    "wishing to enter; this 'shaman' may have been Dionysius.",
                "Even in the depths of the Kharidian desert, some still remember a stranger who lived with the " +
                    "tent-dwelling Bedabin tribe for a while, studying the great mysterious pyramid of the desert.",
                "No-one could make him speak of what he discovered about the pyramid or the desert bandits who " +
                    "live near it.",
                "By now an adult, Dionysius returned to the civilised lands and finally travelled to Entrana. " +
                    "Always a tough youth, he had now learnt great magical powers,",
                "and many on Entrana recall that they were in awe of his abilities, venturing fearlessly into " +
                    "the cave under that",
                "<col=800000>The rest of the pages seem to be missing.</col>",
            )
    }

    /** Both odd jobs done: QH 80, "talk to Herman after the tasks". */
    private fun ProtectedAccess.jobsFinished() {
        if (player.swanStage != SwanStage.JOBS) return
        if (player.sub(SwanVarBits.franklin) >= SwanSub.FRANKLIN_DONE && player.sub(SwanVarBits.arnold) >= SwanSub.ARNOLD_DONE) {
            player.setSwanStage(SwanStage.TASKS_DONE)
        }
    }
}
