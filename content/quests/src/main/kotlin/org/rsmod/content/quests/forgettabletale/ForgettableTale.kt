package org.rsmod.content.quests.forgettabletale

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.generic.food.EatingHooks
import org.rsmod.content.quests.fishingcontest.FishingContest.Companion.FISHING_CONTEST
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.giantdwarf.GD_COMPANIES
import org.rsmod.content.quests.giantdwarf.GIANT_DWARF
import org.rsmod.content.quests.giantdwarf.GdNpcs
import org.rsmod.content.quests.giantdwarf.GdVarBits
import org.rsmod.content.quests.giantdwarf.prepared
import org.rsmod.content.skills.cooking.scripts.BrewingHooks
import org.rsmod.content.skills.cooking.scripts.BrewingVats
import org.rsmod.content.skills.farming.FarmingHooks
import org.rsmod.content.skills.farming.KeldaHopsHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Forgettable Tale... (Forgettable Tale of a Drunken Dwarf; OSRS Wiki, its Quick guide and
 * Transcript). Cache quest varbit `forget_quest` (end state 140, the dbrow); its sub-varbits on
 * the same saved varp (`forget_main_var`) hold the seeds, the letter and the boards. The stages
 * are ours (see the constants below). Requirements: The Giant Dwarf (Veldaban only offers it once
 * that's done) and Fishing Contest (his "Without Fishing Contest" reply); 17 Farming to plant the
 * Kelda seeds and 22 Cooking to brew the stout are checked where they're used (the Wiki marks both
 * as not needed to start).
 *
 * - Veldaban sends you to the drunken dwarf, who wants Kelda stout: a beer gets the first Kelda
 *   seed; the rowdy dwarf (a random item from the Wiki list), Khorvak under White Wolf Mountain (a
 *   dwarven stout or a promise) and Gauss (a toast) give the others.
 * - Rind the gardener lets you use the Kelda Hops Patch (Farming's [KeldaHopsHooks]; 20 minutes);
 *   his letter to Elstan is optional (2 marrentill seeds). The hops brew into Kelda stout in the
 *   Laughing Miner's vat (Cooking's [BrewingHooks]; 15-20 minutes), drained and poured into a glass.
 * - The stout buys the dwarf's tale; the southern cart conductor and your Giant Dwarf company's
 *   director get the boards removed; the mines are [ForgettableTaleMines].
 * - Back in Keldagrim, Veldaban, then a beer or a kebab in the Laughing Miner: 2 QP, 5,000 Cooking
 *   and Farming XP, 2 Dwarven stout(m).
 *
 * Re-obtainable: seeds (the drunken dwarf), the letter and the hops (Rind), the stout (the
 * barmaid). Simplified: no cutscene camera (the intro flight, the tale, the finale) - their lines
 * run as dialogue; the rowdy dwarf keeps one request (the Wiki says he changes it after a while).
 */
class ForgettableTale
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val random: GameRandom,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(ForgettableTale::class.java, "forgettable_tale") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, FtNpcs.veldaban, FORGETTABLE_TALE, wants = { player.isQuestComplete(GIANT_DWARF) }) {
                talkVeldaban(it)
            }
            forwardBase(npcTypes, FtNpcs.drunken_dwarf_multi, FtNpcs.drunken_dwarf)
            register(npcTypes, FtNpcs.drunken_dwarf, FORGETTABLE_TALE, wants = { inQuest() }) { talkDrunkenDwarf(it) }
            register(npcTypes, FtNpcs.barmaid, FORGETTABLE_TALE, wants = { state in STARTED until STORY }) {
                talkBarmaid(it)
            }
            register(npcTypes, FtNpcs.barman, FORGETTABLE_TALE, wants = { state in STARTED until STORY }) {
                talkBarman(it)
            }
            register(npcTypes, FtNpcs.rowdy_dwarf, FORGETTABLE_TALE, wants = { seedHunt() && !bit(FtVarBits.seed2_given) }) {
                talkRowdy(it)
            }
            register(npcTypes, FtNpcs.khorvak, FORGETTABLE_TALE, wants = { seedHunt() && !bit(FtVarBits.seed3_given) }) {
                talkKhorvak(it)
            }
            register(npcTypes, FtNpcs.gauss, FORGETTABLE_TALE, wants = { seedHunt() && !bit(FtVarBits.seed4_given) }) {
                talkGauss(it)
            }
            register(npcTypes, FtNpcs.rind, FORGETTABLE_TALE, wants = { state in SEEDS_DONE until STOUT }) { talkRind(it) }
            register(npcTypes, FtNpcs.elstan, FORGETTABLE_TALE, wants = { carryingLetterForElstan() }) {
                talkElstan(it)
            }
            register(npcTypes, FtNpcs.conductor, FORGETTABLE_TALE, wants = { state in STORY until BOARDS }) {
                talkConductor(it)
            }
            for ((index, director) in GdNpcs.directors.withIndex()) {
                register(npcTypes, director, FORGETTABLE_TALE, wants = { state == CONDUCTOR && company() == index + 1 }) {
                    talkDirector(it)
                }
            }
        }
        onHeldOpLabel(objTypes, FtObjs.stout, "Drink") { section(null, "Attempting to drink the Kelda Stout") }

        KeldaHopsHooks.mayPlant = { it.ftState in PERMISSION until HARVESTED }
        KeldaHopsHooks.refused = { section(null, "Attempting to plant Kelda seeds before asking for permission") }
        KeldaHopsHooks.onPlanted = { if (it.ftState == PERMISSION) it.setFtState(PLANTED) }
        KeldaHopsHooks.onGrown = { if (it.ftState == PLANTED) it.setFtState(GROWN) }
        KeldaHopsHooks.onHarvested = { if (it.ftState in PLANTED until HARVESTED) it.setFtState(HARVESTED) }
        BrewingHooks.keldaAllowed = { it.ftState in HARVESTED until STOUT }
        BrewingHooks.onKeldaFermenting = { if (it.ftState == HARVESTED) it.setFtState(FERMENTING) }
        BrewingHooks.onKeldaPoured = { if (it.ftState in HARVESTED until STOUT) it.setFtState(STOUT) }
        FarmingHooks.register("forgettable_tale") { player -> checkStout(player) }
        onPlayerLogin { checkStout(player) }
        EatingHooks.register("forgettable_tale") { obj ->
            if (state == TOLD && (obj.id == FtObjs.beer.id || obj.id == FtObjs.kebab.id) && inLaughingMiner(player.coords)) {
                finale()
            }
        }
    }

    /* State */

    private val ProtectedAccess.state: Int
        get() = player.ftState

    private fun ProtectedAccess.setState(value: Int) {
        player.setFtState(value)
    }

    private fun ProtectedAccess.inQuest(): Boolean = state in STARTED until COMPLETE

    private fun ProtectedAccess.seedHunt(): Boolean = state in BEER_GIVEN until COMPLETE && state < PLANTED

    private fun ProtectedAccess.bit(varbit: org.rsmod.game.type.varbit.VarBitType): Boolean = player.vars[varbit] != 0

    private fun ProtectedAccess.setBit(varbit: org.rsmod.game.type.varbit.VarBitType, value: Int = 1) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    private fun ProtectedAccess.company(): Int = player.vars[GdVarBits.current_company]

    private fun ProtectedAccess.companyName(): String = GD_COMPANIES.getOrElse(company() - 1) { "your company" }

    private fun ProtectedAccess.carries(obj: org.rsmod.game.type.obj.ObjType): Boolean = invTotal(inv, obj) > 0

    /** Kelda seeds the player should be holding (the dwarf's + the three given), until planted. */
    private fun ProtectedAccess.seedsOwed(): Int =
        if (state >= PLANTED || player.vars[FtVarBits.farming] >= SEEDED_PATCH) 0
        else
            listOf(FtVarBits.beer_given, FtVarBits.seed2_given, FtVarBits.seed3_given, FtVarBits.seed4_given)
                .count { bit(it) }

    /** After a seed is handed over: the fourth one moves the journal on to Rind. */
    private fun ProtectedAccess.gaveSeed() {
        val all =
            listOf(FtVarBits.beer_given, FtVarBits.seed2_given, FtVarBits.seed3_given, FtVarBits.seed4_given).all { bit(it) }
        if (all && state == BEER_GIVEN) setState(SEEDS_DONE)
    }

    private fun ProtectedAccess.giveSeed(varbit: org.rsmod.game.type.varbit.VarBitType) {
        if (bit(varbit)) return
        invAdd(inv, FtObjs.seed, 1)
        setBit(varbit)
        gaveSeed()
    }

    private fun ProtectedAccess.carryingLetterForElstan(): Boolean =
        state in PERMISSION until HARVESTED && player.vars[FtVarBits.gardener_task] == TASK_CARRYING && carries(FtObjs.letter)

    /* Dialogue */

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ) {
        val nodes = dialogue.section(title).prepared(random, exclude = { it is Node.Cond && it.children.isEmpty() })
        run(npc, nodes, ContinuesBelow(hooks, nodes))
    }

    /**
     * Wiki `Continues below at "<line>"` (Veldaban's "Yes." skips to the "No." branch's line):
     * runs the rest of the section from the first line starting with that text.
     */
    private class ContinuesBelow(private val base: QuestDialogueHooks, private val root: List<Node>) :
        QuestDialogueHooks by base {
        override suspend fun Dialogue.onAction(tag: String) {
            val text = CONTINUES.find(tag)?.groupValues?.get(1)?.trim()
            val rest = text?.let { from(root, it) }
            if (rest != null) {
                QuestDialogueRunner(this@ContinuesBelow, FT_SPEAKERS).run(this, rest)
                return
            }
            with(base) { onAction(tag) }
        }

        private fun from(nodes: List<Node>, text: String): List<Node>? {
            val index = nodes.indexOfFirst { it is Node.Line && it.text.startsWith(text) }
            if (index >= 0) return nodes.subList(index, nodes.size)
            for (node in nodes) from(node.children, text)?.let { return it }
            return null
        }

        companion object {
            val CONTINUES = Regex("^Continues below at \"(.+?)\"?$", RegexOption.IGNORE_CASE)
        }
    }

    private suspend fun ProtectedAccess.run(npc: Npc?, nodes: List<Node>, hooks: QuestDialogueHooks) {
        if (npc != null) {
            startDialogue(npc) { QuestDialogueRunner(hooks, FT_SPEAKERS).run(this, nodes) }
        } else {
            startDialogue { QuestDialogueRunner(hooks, FT_SPEAKERS).run(this, nodes) }
        }
    }

    /** [base] whose bare `above` runs [then] (a cross-section "continue as before"). */
    private fun aboveRuns(base: SimpleQuestHooks, then: List<Node>): QuestDialogueHooks =
        object : QuestDialogueHooks by base {
            override fun takesOver(tag: String): Boolean = tag == "above" || base.takesOver(tag)

            override suspend fun Dialogue.onAction(tag: String) {
                if (tag == "above") {
                    QuestDialogueRunner(base, FT_SPEAKERS).run(this, then)
                } else {
                    with(base) { onAction(tag) }
                }
            }
        }

    /* Commander Veldaban */

    private suspend fun ProtectedAccess.talkVeldaban(npc: Npc) {
        when {
            state == 0 && !player.isQuestComplete(FISHING_CONTEST) -> section(npc, "Without Fishing Contest completed")
            state == 0 -> veldabanStart(npc)
            state < STORY -> section(npc, "Talking to Commander Veldaban again")
            state < CONDUCTOR -> section(npc, "Talking to Veldaban after hearing the drunken dwarf's story")
            state < BOARDS -> {
                val name = companyName()
                section(
                    npc,
                    "Talking to Veldaban after speaking to the cart conductor",
                    SimpleQuestHooks(rewrites = { it.replace("[company name]", name) }),
                )
            }
            state < WIPED -> section(npc, "Talking to Veldaban after talking to the company director")
            state == WIPED -> {
                section(npc, "Talking to Veldaban")
                if (state == WIPED) setState(TOLD)
            }
            state < COMPLETE -> section(npc, "Talking to Veldaban again")
            else -> section(npc, "Talking to Veldaban (2)")
        }
    }

    private suspend fun ProtectedAccess.veldabanStart(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                rewrites = { text ->
                    // The intro flight over Keldagrim ends at the drunken dwarf's house.
                    if (text.startsWith("Well, here I am...") && state == 0) {
                        setState(STARTED)
                        telejumpNear(DRUNKEN_DWARF_HOUSE)
                    }
                    text
                }
            )
        section(npc, "Talking to Commander Veldaban", hooks)
    }

    /* The drunken dwarf */

    private suspend fun ProtectedAccess.talkDrunkenDwarf(npc: Npc) {
        when {
            state == STARTED -> {
                section(npc, "Talking to the drunken dwarf", SimpleQuestHooks(options = mapOf(RED_AXE to { setState(DWARF_ASKED) })))
            }
            state == DWARF_ASKED -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has a beer:" to { carries(FtObjs.beer) },
                                "If the player doesn't have a beer:" to { !carries(FtObjs.beer) },
                            ),
                        actions =
                            mapOf(
                                "" to {
                                    if (state == DWARF_ASKED && carries(FtObjs.beer)) {
                                        invReplace(inv, FtObjs.beer, 1, FtObjs.beer_glass)
                                        setState(BEER_GIVEN)
                                        giveSeed(FtVarBits.beer_given)
                                    }
                                }
                            ),
                    )
                section(npc, "Talking to the drunken dwarf again", hooks)
            }
            state < HARVESTED -> {
                val owed = seedsOwed()
                val held = invTotal(inv, FtObjs.seed)
                val planted = state >= PLANTED || player.vars[FtVarBits.farming] >= SEEDED_PATCH
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player doesn't have four Kelda seeds:" to { !planted && held >= owed && held < 4 },
                                "If the player lost any Kelda seeds:" to { !planted && held < owed },
                                "If the player has all four Kelda seeds:" to { planted || held >= 4 },
                            ),
                        actions =
                            mapOf(
                                "" to {
                                    val missing = seedsOwed() - invTotal(inv, FtObjs.seed)
                                    if (missing > 0) invAdd(inv, FtObjs.seed, missing)
                                }
                            ),
                    )
                section(npc, "Talking to the drunken dwarf again after giving him a beer", hooks)
            }
            state < STOUT -> section(npc, "Talking to the drunken dwarf after harvesting the Kelda hops")
            state == STOUT -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player doesn't have Kelda Stout:" to { !carries(FtObjs.stout) },
                                "If the player has Kelda Stout:" to { carries(FtObjs.stout) },
                            ),
                        actions =
                            mapOf(
                                "" to {
                                    if (state == STOUT && carries(FtObjs.stout)) {
                                        invDel(inv, FtObjs.stout, 1)
                                        setState(STORY)
                                    }
                                }
                            ),
                    )
                section(npc, "Talking to the drunken dwarf after collecting the Kelda Stout", hooks)
            }
            else -> section(npc, "Talking to the drunken dwarf again (2)")
        }
    }

    /* The pubs */

    private suspend fun ProtectedAccess.talkBarmaid(npc: Npc) {
        var vendor = false
        val toVendor: suspend () -> Unit = { vendor = true }
        if (state < STOUT) {
            section(
                npc,
                "Talking to the Laughing Miner barmaid",
                SimpleQuestHooks(options = mapOf("I'd like a beer please." to toVendor, "I'd like some food please." to toVendor)),
            )
        } else {
            val lost = !carries(FtObjs.stout)
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If the player has a Kelda Stout:" to { !lost },
                            "If the player lost the Kelda Stout:" to { lost },
                        ),
                    options = mapOf("I'd like a beer please." to toVendor, "I'd like some food please." to toVendor),
                    actions = mapOf("" to { if (!carries(FtObjs.stout)) invAdd(inv, FtObjs.stout, 1) }),
                )
            section(npc, "Talking to the Laughing Miner barmaid after brewing Kelda Stout", hooks)
        }
        if (vendor) with(QuestTalk) { talkDefault(npc, FtNpcs.barmaid) }
    }

    private suspend fun ProtectedAccess.talkBarman(npc: Npc) {
        var vendor = false
        val toVendor: suspend () -> Unit = { vendor = true }
        val options =
            mapOf("A beer please." to toVendor, "A dwarven stout please." to toVendor, "A fine wine please." to toVendor)
        val title =
            if (state < STOUT) "Talking to the King's Axe Inn barman" else "Talking to the King's Axe Inn barman after brewing Kelda Stout"
        section(npc, title, SimpleQuestHooks(options = options))
        if (vendor) with(QuestTalk) { talkDefault(npc, FtNpcs.barman) }
    }

    /* The seeds */

    private fun ProtectedAccess.rowdyRequest(): Int {
        var index = player.vars[FtVarps.rowdy_item]
        if (index == 0) {
            index = random.of(FtObjs.rowdy.size) + 1
            VarPlayerIntMapSetter.set(player, FtVarps.rowdy_item, index)
        }
        return index - 1
    }

    private suspend fun ProtectedAccess.talkRowdy(npc: Npc) {
        val (name, objs) = FtObjs.rowdy[rowdyRequest()]
        val rewrites: (String) -> String = { it.replace("[item]", name) }
        if (!bit(FtVarBits.seed2_told)) {
            setBit(FtVarBits.seed2_told)
            section(npc, "Talking to the rowdy dwarf", SimpleQuestHooks(rewrites = rewrites))
            return
        }
        val held = { objs.firstOrNull { carries(it) } }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has the requested item:" to { held() != null },
                        "If the player doesn't have the requested item:" to { held() == null },
                    ),
                rewrites = rewrites,
                actions =
                    mapOf(
                        "" to {
                            val obj = held()
                            if (obj != null && !bit(FtVarBits.seed2_given)) {
                                invDel(inv, obj, 1)
                                giveSeed(FtVarBits.seed2_given)
                            }
                        }
                    ),
            )
        section(npc, "Talking to the rowdy dwarf again", hooks)
    }

    private suspend fun ProtectedAccess.talkKhorvak(npc: Npc) {
        var borrowing = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has a dwarven stout:" to { carries(FtObjs.dwarven_stout) },
                        "If the player doesn't have a dwarven stout:" to { !carries(FtObjs.dwarven_stout) },
                    ),
                // Between a Rock... owns his schematics (its own conversation).
                visibility = mapOf("Talk about multicannon schematics." to { false }),
                actions =
                    mapOf(
                        "" to {
                            if (!bit(FtVarBits.seed3_given)) {
                                if (!borrowing && carries(FtObjs.dwarven_stout)) invDel(inv, FtObjs.dwarven_stout, 1)
                                giveSeed(FtVarBits.seed3_given)
                            }
                        }
                    ),
                options =
                    mapOf(
                        // The borrowing branch hands the seed over without a drink.
                        "No wait, I want to borrow it after all." to { borrowing = true }
                    ),
            )
        if (!bit(FtVarBits.seed3_told)) {
            setBit(FtVarBits.seed3_told)
            section(npc, "Talking to Khorvak", hooks)
            return
        }
        val kelda = dialogue.branch("Talking to Khorvak", "Talk about Kelda hop seeds.")
        val menu = kelda.subList(kelda.indexOfFirst { it is Node.Select }, kelda.size).prepared(random)
        section(npc, "Talking to Khorvak again before obtaining his seed", aboveRuns(hooks, menu))
    }

    private suspend fun ProtectedAccess.talkGauss(npc: Npc) {
        val toast = { carries(FtObjs.beer) || carries(FtObjs.beer_glass) }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has a beer or beer glass:" to { toast() },
                        "If the player has nothing to toast with:" to { !toast() },
                    ),
                actions = mapOf("" to { if (toast()) giveSeed(FtVarBits.seed4_given) }),
            )
        if (!bit(FtVarBits.seed4_told)) {
            setBit(FtVarBits.seed4_told)
            section(npc, "Talking to Gauss", hooks)
            return
        }
        val first = dialogue.section("Talking to Gauss")
        val conds = first.subList(first.indexOfFirst { it is Node.Cond }, first.size).prepared(random)
        section(npc, "Talking to Gauss again", aboveRuns(hooks, conds))
    }

    /* Rind the gardener and Elstan */

    private suspend fun ProtectedAccess.talkRind(npc: Npc) {
        val task = player.vars[FtVarBits.gardener_task]
        when {
            state == SEEDS_DONE -> {
                section(npc, "Talking to Rind")
                if (state == SEEDS_DONE) setState(PERMISSION)
            }
            state < HARVESTED && task == 0 -> {
                val hooks =
                    SimpleQuestHooks(
                        options = mapOf("I'd rather just sit here and stare at this patch, thanks." to { setBit(FtVarBits.gardener_task, TASK_REFUSED) }),
                        actions =
                            mapOf(
                                "" to {
                                    if (player.vars[FtVarBits.gardener_task] == 0) {
                                        invAdd(inv, FtObjs.letter, 1)
                                        setBit(FtVarBits.gardener_task, TASK_CARRYING)
                                    }
                                }
                            ),
                    )
                section(npc, "Talking to Rind again", hooks)
            }
            state < HARVESTED && task == TASK_CARRYING -> {
                val lost = !carries(FtObjs.letter)
                val hooks =
                    SimpleQuestHooks(
                        visibility = mapOf("No, sorry, I've lost your letter." to { lost }),
                        options =
                            mapOf(
                                "No, sorry, I've lost your letter." to { if (!carries(FtObjs.letter)) invAdd(inv, FtObjs.letter, 1) }
                            ),
                        actions =
                            mapOf(
                                "" to {
                                    invDel(inv, FtObjs.letter, invTotal(inv, FtObjs.letter))
                                    setBit(FtVarBits.gardener_task, TASK_REFUSED)
                                }
                            ),
                    )
                section(npc, "Talking to Rind after offering to deliver his letter", hooks)
            }
            state < HARVESTED && task == TASK_DELIVERED -> {
                val hooks =
                    SimpleQuestHooks(
                        actions =
                            mapOf(
                                "" to {
                                    if (player.vars[FtVarBits.gardener_task] == TASK_DELIVERED) {
                                        invAdd(inv, FtObjs.marrentill_seed, 2)
                                        setBit(FtVarBits.gardener_task, TASK_DONE)
                                    }
                                }
                            )
                    )
                section(npc, "Talking to Rind after delivering his letter", hooks)
            }
            state < HARVESTED -> section(npc, "Talking to Rind after finishing or refusing his letter delivery")
            state == HARVESTED && !carries(FtObjs.hops) && !BrewingVats.keldaStoutInBrewery(player) -> {
                val hooks = SimpleQuestHooks(actions = mapOf("" to { if (!carries(FtObjs.hops)) invAdd(inv, FtObjs.hops, 1) }))
                section(npc, "Speaking to Rind after losing the Kelda hops", hooks)
            }
            state == HARVESTED -> section(npc, "Speaking to Rind after harvesting the Kelda hops")
            state == FERMENTING -> section(npc, "Speaking to Rind while the Kelda Stout is brewing")
            else -> section(npc, "Speaking to Rind after the Kelda Stout has finished brewing")
        }
    }

    private suspend fun ProtectedAccess.talkElstan(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                actions =
                    mapOf(
                        "" to {
                            if (carries(FtObjs.letter) && player.vars[FtVarBits.gardener_task] == TASK_CARRYING) {
                                invDel(inv, FtObjs.letter, invTotal(inv, FtObjs.letter))
                                setBit(FtVarBits.gardener_task, TASK_DELIVERED)
                            }
                        }
                    )
            )
        section(npc, "Talking to Elstan", hooks)
    }

    /* The tunnel: the cart conductor and the company director */

    private suspend fun ProtectedAccess.talkConductor(npc: Npc) {
        var other = false
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Ask about closed off tunnel." to { if (state == STORY) setState(CONDUCTOR) },
                        "Ask any other question." to { other = true },
                    )
            )
        val title = if (state == STORY) "Talking to the cart conductor" else "Talking to the cart conductor again"
        section(npc, title, hooks)
        if (other) with(QuestTalk) { talkDefault(npc, FtNpcs.conductor) }
    }

    private suspend fun ProtectedAccess.talkDirector(npc: Npc) {
        val name = companyName()
        val hooks =
            SimpleQuestHooks(
                rewrites = { it.replace("[company name]", name) },
                options =
                    mapOf(
                        "Can you help me with a boarded up tunnel?" to {
                            if (state == CONDUCTOR) {
                                setBit(FtVarBits.boarding_removed)
                                setState(BOARDS)
                            }
                        }
                    ),
            )
        section(npc, "Talking to the company director", hooks)
    }

    /* Brewing notices and the finale */

    /** Called from Farming's refresh: the stout finished (one notice; the journal moves on). */
    private fun checkStout(player: Player) {
        if (player.ftState != FERMENTING) return
        if (!BrewingVats.keldaStoutReady(player)) return
        player.setFtState(STOUT_READY)
        // Wiki (Transcript:Forgettable Tale..., "When the Kelda Stout has finished brewing").
        player.mes("Perhaps I should have a look and see if my Kelda Stout has brewed...")
    }

    private suspend fun ProtectedAccess.finale() {
        if (state != TOLD) return
        val hooks = SimpleQuestHooks(boxes = mapOf(QUEST_COMPLETE_BOX to { true }))
        section(null, "Final cutscene", hooks)
        if (state != TOLD) return
        statAdvance(stats.cooking, REWARD_XP * xpMods.get(player, stats.cooking))
        statAdvance(stats.farming, REWARD_XP * xpMods.get(player, stats.farming))
        invAdd(inv, FtObjs.mature_dwarven_stout, 2, strict = false)
        completeQuest(FORGETTABLE_TALE)
    }

    internal companion object {
        const val STARTED = 10
        const val DWARF_ASKED = 15
        const val BEER_GIVEN = 20
        const val SEEDS_DONE = 28
        const val PERMISSION = 30
        const val PLANTED = 32
        const val GROWN = 35
        const val HARVESTED = 40
        const val FERMENTING = 45
        const val STOUT_READY = 47
        const val STOUT = 50
        const val STORY = 60
        const val CONDUCTOR = 70
        const val BOARDS = 80
        const val TUNNEL = 81
        const val PART1 = 82
        const val PART2 = 84
        const val PART3 = 86
        const val ROOM2 = 90
        const val ROOM3 = 100
        const val ROOM4 = 110
        const val ROOM5 = 120
        const val WIPED = 130
        const val TOLD = 135
        const val COMPLETE = 140

        /**
         * Our stage -> the value stored, Quest Helper's (QH sync). QH folds several of ours into
         * one value and reads its sub-steps from the cache varbits (forget_farming, the brewing
         * vat, forget_boarding_removed, forget_if*): 40 the seeds to the harvest, 50 brewing, 100
         * the first chasm. Our exact stage is kept in the server varp `forget_step`.
         */
        fun real(stage: Int): Int =
            when (stage) {
                DWARF_ASKED -> 20
                BEER_GIVEN -> 30
                SEEDS_DONE, PERMISSION, PLANTED, GROWN -> 40
                HARVESTED, FERMENTING, STOUT_READY -> 50
                STOUT -> 60
                STORY -> 70
                CONDUCTOR -> 80
                BOARDS, TUNNEL, PART1, PART2, PART3 -> 100
                ROOM2 -> 105
                ROOM3 -> 110
                ROOM4 -> 115
                ROOM5 -> 118
                WIPED -> 120
                TOLD -> 130
                else -> stage
            }

        private val STAGES =
            listOf(STARTED, DWARF_ASKED, BEER_GIVEN, SEEDS_DONE, PERMISSION, PLANTED, GROWN, HARVESTED, FERMENTING, STOUT_READY,
                STOUT, STORY, CONDUCTOR, BOARDS, TUNNEL, PART1, PART2, PART3, ROOM2, ROOM3, ROOM4, ROOM5, WIPED, TOLD)

        /** The stored value + `forget_step` -> our stage (the first of ours for that value if they disagree). */
        fun logical(stored: Int, step: Int): Int =
            if (step in STAGES && real(step) == stored) step else STAGES.firstOrNull { real(it) == stored } ?: stored

        const val TASK_CARRYING = 1
        const val TASK_DELIVERED = 2
        const val TASK_DONE = 3
        const val TASK_REFUSED = 4

        /** `forget_farming` from planted seeds on. */
        const val SEEDED_PATCH = 4
        const val REWARD_XP = 5_000.0

        const val RED_AXE = "I need to know about the Red Axe..."
        const val QUEST_COMPLETE_BOX = "Congratulations, you've completed a quest: Forgettable Tale..."

        /** Next to the drunken dwarf (2912,10222), in his relative's house. */
        val DRUNKEN_DWARF_HOUSE: CoordGrid = CoordGrid(0, 45, 159, 33, 45)

        /** The Laughing Miner pub (both floors), East Keldagrim. */
        fun inLaughingMiner(c: CoordGrid): Boolean = c.x in 2908..2926 && c.z in 10184..10201 && c.level in 0..1

        val FORGETTABLE_TALE =
            QuestDef(
                name = "Forgettable Tale...",
                varbit = { FtVarBits.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards = listOf("5,000 Cooking XP", "5,000 Farming XP", "2 Dwarven stout(m)"),
                scrollObj = { FtObjs.stout },
                listRow = "quest_forgettabletale",
            )
    }
}

internal val Player.ftState: Int
    get() = ForgettableTale.logical(questState(ForgettableTale.FORGETTABLE_TALE), vars[FtVarps.step])

internal fun Player.setFtState(value: Int) {
    VarPlayerIntMapSetter.set(this, FtVarps.step, value)
    setQuestState(ForgettableTale.FORGETTABLE_TALE, ForgettableTale.real(value))
}

/** Chatheads for transcript speakers other than the npc being talked to. */
internal val FT_SPEAKERS: Map<String, NpcType> by lazy {
    mapOf(
        "Commander Veldaban" to FtNpcs.veldaban,
        "Drunken Dwarf" to FtNpcs.drunken_dwarf,
        "Red Axe Henchman" to FtNpcs.henchman_cutscene,
        "Colonel Grimsson" to FtNpcs.henchman_cutscene,
        "Ogre shaman" to FtNpcs.shaman_cutscene,
        "Grunsh" to FtNpcs.shaman_cutscene,
        "Red Axe Director" to FtNpcs.director_cutscene,
        "Gnome emissary" to FtNpcs.gnome_emissary,
        "Nolar" to FtNpcs.patron1,
        "Factory Worker" to FtNpcs.patron2,
        "Gunslik" to FtNpcs.patron3,
        "Gauss" to FtNpcs.gauss,
    )
}
