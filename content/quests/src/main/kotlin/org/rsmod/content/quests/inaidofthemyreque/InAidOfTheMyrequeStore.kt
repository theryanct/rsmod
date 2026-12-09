package org.rsmod.content.quests.inaidofthemyreque

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasAnyTool
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.AUREL_ASKED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.BANK_WALL_FIXED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.BOOTH_FIXED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.COMPLETE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.CELLAR_CLEARED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.CRATE_GIVEN
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.ROOF_FIXED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.STOCKED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.WALL_FIXED
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Aid of the Myreque, part 3: Aurel's general store (QH 110-170).
 *
 * Aurel asks for help ("I'd like to help fix up the town.", 120): the roof first (the ladder
 * outside the south wall, `burgh_store_roof`, 150), then the wall (`burgh_store_wall`, 160), each
 * with a hammer, 3 planks and 12 nails of any kind. Then "What should I do now?" gets a crate (165)
 * to fill with 10 bronze axes, 3 tinderboxes and 10 of a food (`burgh_food_type`: raw mackerel or
 * snails), counted in `burgh_axes_crate`, `burgh_tinderbox_crate` and `burgh_food_crate`
 * (`burgh_crate_overseer` == 938 when full, QH). Aurel takes the full crate (170,
 * `burgh_store_stocked`).
 *
 * Authored: the food is drawn when the crate is given (the Wiki: random); "snails of any type" are
 * the raw and cooked thin, lean and fat snails. The roof ladder lands beside it on the roof (plane
 * 2) and at its foot outside. A crate destroyed or lost is given again, empty, on asking again.
 */
class InAidOfTheMyrequeStore
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(InAidOfTheMyreque::class.java, "inaidofthemyreque") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, StoreNpcs.aurel, IN_AID_OF_THE_MYREQUE, wants = { state in CELLAR_CLEARED until COMPLETE }) {
                talkAurel(it)
            }
            default(npcTypes, StoreNpcs.aurel) { InAidOfTheMyreque.citizenTalk(this, it, "Aurel") }
        }
        onOpNpcU(StoreNpcs.aurel, StoreObjs.crate) { talkAurel(it.npc) }
        onLocOpLabel(locTypes, StoreLocs.ladder_up, "Climb-up") { telejump(ROOF_LANDING) }
        onLocOpLabel(locTypes, StoreLocs.ladder_down, "Climb-down") { telejump(LADDER_FOOT) }
        onLocOpLabel(locTypes, StoreLocs.roof_broken, "Inspect") { fixRoof() }
        // One clickzone loc for both broken walls: the store's (3517,3238) and the bank's (3491,3211).
        onLocOpLabel(locTypes, StoreLocs.wall_broken, "Inspect") { if (it.coords.z < BANK_WALL_MAX_Z) fixBankWall() else fixWall() }
        onHeldOpLabel(objTypes, StoreObjs.crate, "Search") { searchCrate() }
        for (stock in Stock.entries) for (obj in stock.objs()) onOpHeldU(StoreObjs.crate, obj) { fillCrate(stock) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(IN_AID_OF_THE_MYREQUE)

    private fun ProtectedAccess.advance(to: Int) {
        if (state < to) player.setQuestState(IN_AID_OF_THE_MYREQUE, to)
    }

    /* Aurel */

    private suspend fun ProtectedAccess.talkAurel(npc: Npc) {
        val s = state
        if (s == CRATE_GIVEN && StoreObjs.crate in inv && crateFull()) {
            runQuestSection(npc, dialogue, "Handing in store stock")
            invDel(inv, StoreObjs.crate, 1)
            vars[StoreVarBits.stocked] = 1
            advance(STOCKED)
            return
        }
        var help = false
        var next = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "First time talking:" to { s == CELLAR_CLEARED },
                        "Talking again:" to { s in AUREL_ASKED until WALL_FIXED },
                        "After fixing the roof and wall, first time:" to { s == WALL_FIXED },
                        "After fixing the roof and wall, talking again:" to { s == CRATE_GIVEN },
                        "After fully helping the shop:" to { s >= STOCKED },
                        "Before fully helping the shop:" to { s < STOCKED },
                        "Before offering to fix the roof and wall:" to { s < AUREL_ASKED },
                        "After offering to fix the roof and wall:" to { s in AUREL_ASKED until CRATE_GIVEN },
                        "After fixing the roof and wall:" to { s >= WALL_FIXED },
                        "First time:" to { s < AUREL_ASKED },
                        "After offering to bring stock:" to { s >= CRATE_GIVEN },
                        "Before fixing the roof and wall:" to { s < WALL_FIXED },
                        "After fixing the roof and wall, first time asking:" to { s == WALL_FIXED },
                        "After fixing the roof and wall, asking again:" to { s >= CRATE_GIVEN },
                    ),
                options =
                    mapOf(
                        "I'd like to help fix up the town." to { help = true },
                        "What should I do now?" to { next = true },
                    ),
                rewrites = { it.replace("[snails of any type/raw mackerel]", foodName()) },
            )
        runQuestSection(npc, dialogue, "Aurel", hooks)
        if (help && s < AUREL_ASKED) advance(AUREL_ASKED)
        if (next && s == WALL_FIXED) {
            vars[StoreVarBits.food_type] = random.of(FOOD_MACKEREL, FOOD_SNAILS)
            giveCrate()
            advance(CRATE_GIVEN)
        } else if (next && s == CRATE_GIVEN && StoreObjs.crate !in inv) {
            giveCrate()
        }
    }

    private fun ProtectedAccess.giveCrate() {
        for (stock in Stock.entries) vars[stock.varbit()] = 0
        invAddOrDrop(objRepo, StoreObjs.crate, 1)
    }

    /* The roof and the wall */

    private suspend fun ProtectedAccess.fixRoof() {
        if (state < AUREL_ASKED || vars[StoreVarBits.roof] == 1) {
            mes("The roof looks like it's seen better days.") // Authored (not Wiki).
            return
        }
        repair("Fixing the roof") {
            vars[StoreVarBits.roof] = 1
            advance(ROOF_FIXED)
        }
    }

    private suspend fun ProtectedAccess.fixWall() {
        if (state < ROOF_FIXED || vars[StoreVarBits.wall] == 1) {
            mes("The wall has a large hole in it.") // Authored (not Wiki).
            return
        }
        repair("Fixing the wall") {
            vars[StoreVarBits.wall] = 1
            advance(WALL_FIXED)
        }
    }

    /** The bank's west wall (part 4, after the booth): see [InAidOfTheMyrequeTown]. */
    private suspend fun ProtectedAccess.fixBankWall() {
        if (state < BOOTH_FIXED || vars[StoreVarBits.bank_wall] == 1) {
            mes("The wall has a large hole in it.") // Authored (not Wiki).
            return
        }
        repair("Fixing the bank wall") {
            vars[StoreVarBits.bank_wall] = 1
            advance(BANK_WALL_FIXED)
        }
    }

    private suspend fun ProtectedAccess.repair(section: String, done: () -> Unit) =
        repairWith(dialogue, section, PLANKS, NAILS, done = done)

    /* The crate */

    enum class Stock(val needed: Int) {
        Axes(10),
        Food(10),
        Tinderboxes(3),
    }

    private fun Stock.varbit(): VarBitType =
        when (this) {
            Stock.Axes -> StoreVarBits.axes
            Stock.Food -> StoreVarBits.food
            Stock.Tinderboxes -> StoreVarBits.tinderboxes
        }

    private fun Stock.objs(): List<ObjType> =
        when (this) {
            Stock.Axes -> listOf(StoreObjs.bronze_axe)
            Stock.Food -> StoreObjs.mackerel + StoreObjs.snails
            Stock.Tinderboxes -> listOf(StoreObjs.tinderbox)
        }

    /** The food the crate takes: [StoreVarBits.food_type] picks mackerel or snails. */
    private fun ProtectedAccess.foodObjs(): List<ObjType> =
        if (vars[StoreVarBits.food_type] == FOOD_SNAILS) StoreObjs.snails else StoreObjs.mackerel

    private fun ProtectedAccess.foodName(): String =
        if (vars[StoreVarBits.food_type] == FOOD_SNAILS) "snails" else "raw mackerel"

    private fun ProtectedAccess.left(stock: Stock): Int = stock.needed - vars[stock.varbit()]

    private fun ProtectedAccess.crateFull(): Boolean = Stock.entries.all { left(it) <= 0 }

    private suspend fun ProtectedAccess.searchCrate() {
        val empty = Stock.entries.all { vars[it.varbit()] == 0 }
        val full = crateFull()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If empty:" to { empty },
                        "If partially filled:" to { !empty && !full },
                        "If filled:" to { full },
                    ),
                rewrites = {
                    it.replace("[X] bronze axes", "${left(Stock.Axes)} bronze axes")
                        .replace("[X] mackerel", "${left(Stock.Food)} ${foodName()}")
                        .replace("[X] tinderboxes", "${left(Stock.Tinderboxes)} tinderboxes")
                },
            )
        runQuestSection(null, dialogue, "Searching the crate", hooks)
    }

    private suspend fun ProtectedAccess.fillCrate(stock: Stock) {
        val objs = if (stock == Stock.Food) foodObjs() else stock.objs()
        if (objs.none { invTotal(inv, it) > 0 }) {
            mes("Nothing interesting happens.")
            return
        }
        val needed = left(stock) > 0
        var added = 0
        val label =
            when (stock) {
                Stock.Axes -> "bronze axes"
                Stock.Food -> foodName()
                Stock.Tinderboxes -> "tinderboxes"
            }
        val one =
            when (stock) {
                Stock.Axes -> "bronze axe"
                Stock.Food -> if (vars[StoreVarBits.food_type] == FOOD_SNAILS) "snail" else "raw mackerel"
                Stock.Tinderboxes -> "tinderbox"
            }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the crate needs more of an item:" to { needed },
                        "If the crate is filled with enough of the item:" to { !needed },
                        "If more is needed:" to { left(stock) > 0 },
                        "If no more is needed:" to { left(stock) <= 0 },
                    ),
                options =
                    mapOf(
                        "Yes, I'll fill the crate." to { added = add(stock, objs, left(stock)) },
                        "No, I just want to add one." to { added = add(stock, objs, 1) },
                    ),
                rewrites = {
                    val item = if (added == 1 && it.startsWith("You add a")) one else label
                    val count = if (it.startsWith("You need another")) left(stock) else added
                    it.replace("[food/tinderboxes/bronze axes]", label.removePrefix("raw "))
                        .replace("[X]", "$count")
                        .replace("[item]", item)
                },
            )
        runQuestSection(null, dialogue, "Using a requested item on the crate", hooks)
    }

    /** Moves up to [max] of [objs] from the inventory into the crate's count; returns how many. */
    private fun ProtectedAccess.add(stock: Stock, objs: List<ObjType>, max: Int): Int {
        var moved = 0
        for (obj in objs) {
            val take = minOf(max - moved, invTotal(inv, obj))
            if (take <= 0) continue
            invDel(inv, obj, take)
            moved += take
        }
        vars[stock.varbit()] = vars[stock.varbit()] + moved
        return moved
    }

    companion object {
        const val PLANKS = 3
        const val NAILS = 12
        const val FOOD_MACKEREL = 1
        const val FOOD_SNAILS = 2
        /** South of the store: the bank wall's clickzone (z 3211) vs the store's (z 3238). */
        private const val BANK_WALL_MAX_Z = 3225

        /** The roof ladder (3513,3238): the roof beside its top, the ground outside its foot. */
        val ROOF_LANDING = CoordGrid(3513, 3239, 2)
        val LADDER_FOOT = CoordGrid(3513, 3237, 0)
    }
}

/** Carried hammer, [planks] planks, [nails] nails of any kind and, when given, [extra]. */
internal fun ProtectedAccess.hasRepairItems(planks: Int, nails: Int, extra: ObjType? = null): Boolean =
    player.hasAnyTool(StoreObjs.hammers) &&
        invTotal(inv, StoreObjs.plank) >= planks &&
        StoreObjs.nails.sumOf { invTotal(inv, it) } >= nails &&
        (extra == null || invTotal(inv, extra) > 0)

internal fun ProtectedAccess.useRepairItems(planks: Int, nails: Int, extra: ObjType? = null) {
    invDel(inv, StoreObjs.plank, planks)
    var left = nails
    for (type in StoreObjs.nails) {
        val take = minOf(left, invTotal(inv, type))
        if (take > 0) invDel(inv, type, take)
        left -= take
    }
    if (extra != null) invDel(inv, extra, 1)
}

/**
 * A "Fix the ...?" section (box, Yes/No, then "If the player does (not) have the items to fix the
 * hole:"): on Yes with the items they're used and [done] runs.
 */
internal suspend fun ProtectedAccess.repairWith(
    dialogue: QuestDialogue,
    section: String,
    planks: Int,
    nails: Int,
    extra: ObjType? = null,
    done: () -> Unit,
) {
    val has = hasRepairItems(planks, nails, extra)
    var yes = false
    val hooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player does not have the items to fix the hole:" to { !has },
                    "If the player does have the items to fix the hole:" to { has },
                ),
            options = mapOf("Yes." to { yes = true }),
        )
    runQuestSection(null, dialogue, section, hooks)
    if (!yes || !has) return
    useRepairItems(planks, nails, extra)
    done()
}

internal object StoreNpcs : NpcReferences() {
    val aurel = find("burgh_general_store_owner")
}

internal object StoreLocs : LocReferences() {
    val ladder_up = find("burgh_ladder_generalstore_up")
    val ladder_down = find("burgh_ladder_generalstore_down")
    val roof_broken = find("burgh_store_roof_broken")
    val wall_broken = find("burgh_boared_up_wall_clickzone")
}

internal object StoreObjs : ObjReferences() {
    val crate = find("burgh_generalstore_crate")
    val hammers = listOf(find("hammer"), find("imcando_hammer"))
    val plank = find("woodplank")
    val nails =
        listOf(
            find("nails_bronze"),
            find("nails_iron"),
            find("nails"),
            find("nails_black"),
            find("nails_mithril"),
            find("nails_adamant"),
            find("nails_rune"),
            find("nails_dragon"),
        )
    val bronze_axe = find("bronze_axe")
    val tinderbox = find("tinderbox")
    val mackerel = listOf(find("raw_mackerel"))
    val snails =
        listOf(
            find("snail_corpse1"),
            find("snail_corpse2"),
            find("snail_corpse3"),
            find("snail_corpse_cooked1"),
            find("snail_corpse_cooked2"),
            find("snail_corpse_cooked3"),
        )
}

internal object StoreVarBits : VarBitReferences() {
    val roof = find("burgh_store_roof")
    val wall = find("burgh_store_wall")
    val food_type = find("burgh_food_type")
    val stocked = find("burgh_store_stocked")
    val axes = find("burgh_axes_crate")
    val food = find("burgh_food_crate")
    val tinderboxes = find("burgh_tinderbox_crate")
    val bank_wall = find("burgh_bank_wall")
}
