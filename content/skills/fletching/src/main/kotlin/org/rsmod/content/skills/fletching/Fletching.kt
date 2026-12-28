package org.rsmod.content.skills.fletching

import jakarta.inject.Inject
import kotlin.math.min
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.fletchingLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.ui.SkillMultiProduct
import org.rsmod.api.player.ui.SkillMultiVerb
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.skills.fletching.FletchingData.Kind
import org.rsmod.content.skills.fletching.FletchingData.Recipe
import org.rsmod.events.EventBus
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Fletching from OSRS Wiki recipe data (levels, xp, ticks):
 * - knife on logs -> arrow shafts, unstrung bows, crossbow stocks, shields (menu of products);
 * - bow string on an unstrung bow -> strung bow;
 * - sets: arrow shafts + feathers, headless arrows + arrowtips, dart tips + feathers, unfinished
 *   bolts + feathers - up to one set (15 or 10) per action, partial sets allowed.
 *
 * - wasp darts (wasp / killer wasp stings + any of ten feathers) only once The Birds and the Wasps
 *   asks for them (cache quest varbit `baw` at [BAW_DARTS_STAGE]+); before that the Wiki's "not
 *   sure how or why" box.
 *
 * Quantity uses the menu dialog (1/5/10/X/All) like smelting until a shared skillmulti (make-X)
 * helper exists. One action per recipe tick count from a weak queue, so moving or clicking
 * something else stops it.
 */
class Fletching
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        val byPair = LinkedHashMap<Pair<String, String>, MutableList<Recipe>>()
        for (recipe in FletchingData.recipes) {
            val (a, b) = recipe.trigger()
            val key = if (a <= b) a to b else b to a
            byPair.getOrPut(key) { mutableListOf() }.add(recipe)
        }
        for ((key, recipes) in byPair) {
            val a = obj(key.first)
            val b = obj(key.second)
            // A pair another script (e.g. a quest) already binds, in either order: skip it.
            if (eventBus.isClaimed(HeldUEvents.Type::class.java, EventBus.composeLongKey(a.id, b.id))) continue
            if (eventBus.isClaimed(HeldUEvents.Type::class.java, EventBus.composeLongKey(b.id, a.id))) continue
            onOpHeldU(a, b) { selectRecipe(recipes) }
        }
        // "Fletch" on logs (tool-belt material op): the knife may be carried or on the belt.
        for ((key, recipes) in byPair) {
            val material =
                when (KNIFE) {
                    key.first -> key.second
                    key.second -> key.first
                    else -> continue
                }
            onOpHeldLabel(objTypes, obj(material), "Fletch") { fletchWithKnife(recipes) }
        }
        onPlayerQueueWithArgs<FletchJob>(FletchingQueues.fletching) { fletch(it.args) }
    }

    /** The two inventory objs used on each other to start [this] recipe. */
    /**
     * Kandarin Hard: "Create a Yew Longbow from scratch around Seers' Village." Steps 2 and 3 of 3:
     * the unstrung bow cut, then strung, in Seers' Village (Quest Helper KandarinHard's seers zone,
     * 2682-2742 x 3455-3510), each after the step before (Woodcutting's yew logs cut there).
     */
    private fun ProtectedAccess.seersYewLongbowStep(product: String) {
        val part =
            when (product) {
                "unstrung_yew_longbow" -> 1
                "yew_longbow" -> 2
                else -> return
            }
        val c = player.coords
        if (c.level != 0 || c.x !in 2682..2742 || c.z !in 3455..3510) return
        val task = DiaryTask.KandarinYewLongbow
        val progress = diaries.progressOf(player, task)
        if (diaries.isDone(player, task) || progress and (1 shl (part - 1)) == 0 || progress and (1 shl part) != 0) return
        diaries.progressPart(player, task, part = part, parts = 3)
        if (!diaries.isDone(player, task)) mes("Achievement Diary Stage Task - Current stage: ${part + 1}.")
    }

    /**
     * Ardougne Elite: "Make a rune crossbow yourself from scratch within Witchaven or Yanille." Parts
     * 2-3 of the 4-part mask (a counted slot holds 4 bits): the yew stock and the strung crossbow,
     * each in Witchaven or Yanille (Quest Helper ArdougneElite's zones). Crafting spins the string
     * (part 0) and Smithing the limbs (part 1); the unstrung assembly between is not located.
     */
    private fun ProtectedAccess.ardougneRuneCrossbowStep(product: String) {
        val part =
            when (product) {
                "xbows_crossbow_stock_yew" -> 2
                "xbows_crossbow_runite" -> 3
                else -> return
            }
        val c = player.coords
        val yanille = c.x in 2540..2619 && c.z in 3075..3109
        val witchaven = c.x in 2728..2736 && c.z in 3273..3280
        if (c.level != 0 || !(yanille || witchaven)) return
        diaries.progressPart(player, DiaryTask.ArdyRuneCrossbow, part = part, parts = 4)
    }

    /**
     * Varrock Elite: "Smith and fletch ten rune darts within Varrock." Part 1: ten rune darts (one
     * fletch makes up to ten) fletched in Varrock (authored bounds 3175-3290 x 3380-3510, as
     * Varrock Hard's yews) after the tips were smithed there (Smithing, part 0).
     */
    private fun ProtectedAccess.varrockRuneDartStep(product: String) {
        if (product != "rune_dart") return
        val c = player.coords
        if (c.level != 0 || c.x !in 3175..3290 || c.z !in 3380..3510) return
        val task = DiaryTask.VarrockRuneDarts
        if (diaries.isDone(player, task) || diaries.progressOf(player, task) and 1 == 0) return
        if (invTotal(inv, obj("rune_dart")) < RUNE_DARTS) return
        diaries.progressPart(player, task, part = 1, parts = 2)
    }

    /**
     * Kourend Elite: "Create your own Battlestaff from scratch within the Farming Guild." A
     * battlestaff fletched inside the guild (celastrus bark only grows in its patch). Authored
     * bounds: north of the main door (1248,3723) to the guild's walls, 1220-1278 x 3724-3770.
     */
    private fun ProtectedAccess.farmingGuildBattlestaff(product: String) {
        if (product != "battlestaff") return
        val c = player.coords
        if (c.x !in 1220..1278 || c.z !in 3724..3770) return
        diaries.complete(player, DiaryTask.KourendBattlestaff)
    }

    private fun Recipe.trigger(): Pair<String, String> =
        when (kind) {
            Kind.Knife -> KNIFE to materials[0].obj
            Kind.Chisel -> CHISEL to materials[0].obj
            Kind.String,
            Kind.Hammer,
            Kind.Combine -> materials[0].obj to materials[1].obj
        }

    private fun obj(name: String): ObjType =
        when (name) {
            KNIFE -> FletchingObjs.knife
            CHISEL -> FletchingObjs.chisel
            else -> FletchingObjs.byName.getValue(name)
        }

    /**
     * OSRS skillmulti chatbox for the recipes that share this item-on-item pair (e.g. knife on
     * logs). Recipes the player can't make yet (level or materials) are greyed; the quantity comes
     * from the 1/5/10/X/All buttons and, for arrows/darts/bolts, counts sets.
     */
    private suspend fun ProtectedAccess.fletchWithKnife(recipes: List<Recipe>) {
        if (!player.hasTool(FletchingObjs.knife)) {
            mes("You need a knife to fletch logs.")
            return
        }
        selectRecipe(recipes)
    }

    private suspend fun ProtectedAccess.selectRecipe(recipes: List<Recipe>) {
        val locked = recipes.firstOrNull { questLocked(it) }
        if (locked != null) {
            doubleobjbox(
                obj(locked.materials[1].obj),
                obj(locked.materials[0].obj),
                "You are not sure how or why you would combine these two items.",
            )
            return
        }
        val shown = recipes.take(MAX_PRODUCTS)
        val products =
            shown.map { recipe ->
                val product = FletchingObjs.byName.getValue(recipe.product)
                val available =
                    player.fletchingLvl >= recipe.level && maxActions(recipe) > 0 && known(recipe)
                SkillMultiProduct(product, productName(recipe), available)
            }
        val max = shown.maxOf { maxActions(it) }.coerceAtLeast(1)
        val choice =
            skillMulti(
                verb = verbFor(shown.first()),
                title = titleFor(shown.first()),
                products = products,
                maxQuantity = max,
            )
        val recipe = shown[choice.index]
        if (!known(recipe)) {
            mes("You don't know how to make ${productName(recipe)} yet.") // Authored (not Wiki).
            return
        }
        if (player.fletchingLvl < recipe.level) {
            mes("You need a Fletching level of ${recipe.level} to make ${productName(recipe)}.")
            return
        }
        if (maxActions(recipe) <= 0) {
            mes("You don't have the materials to make ${productName(recipe)}.")
            return
        }
        fletch(FletchJob(recipe, choice.quantity))
    }

    private fun verbFor(recipe: Recipe): Int =
        when (recipe.kind) {
            Kind.Knife,
            Kind.Chisel,
            Kind.Hammer -> SkillMultiVerb.MAKE
            Kind.String -> SkillMultiVerb.STRING
            Kind.Combine -> SkillMultiVerb.MAKE_SETS
        }

    private fun titleFor(recipe: Recipe): String =
        when (recipe.kind) {
            Kind.String -> "How many would you like to string?"
            Kind.Combine -> "How many sets would you like to make?"
            Kind.Knife -> "What would you like to make?"
            Kind.Hammer,
            Kind.Chisel -> "How many would you like to make?"
        }

    /**
     * Zogre Flesh Eaters unlocks (Wiki): brutal arrows once Sithik explains them
     * (`thzfe_makebrutalarrow`), the unstrung comp bow once Grish shows you
     * (`thzfe_makecompozogrebow`).
     */
    private fun ProtectedAccess.known(recipe: Recipe): Boolean =
        when {
            recipe.product.startsWith(BRUTAL_PREFIX) -> player.vars[FletchingVarBits.brutal] != 0
            recipe.product == COMP_BOW -> player.vars[FletchingVarBits.comp_bow] != 0
            // Wiki "Broad arrowheads", "Broad bolts": "broader fletching" must be unlocked (300 Slayer
            // reward points), for amethyst broad bolts too.
            recipe.product in BROAD_AMMO -> ((player.vars[FletchingVarps.slayer_unlocks] ushr BROADER_FLETCHING_BIT) and 1) == 1
            else -> true
        }

    private fun ProtectedAccess.fletch(job: FletchJob) {
        val recipe = job.recipe
        if (!known(recipe)) {
            mes("You don't know how to make ${productName(recipe)} yet.") // Authored (not Wiki).
            return
        }
        if (questLocked(recipe)) {
            return
        }
        if (player.fletchingLvl < recipe.level) {
            mes("You need a Fletching level of ${recipe.level} to make ${productName(recipe)}.")
            return
        }
        if (recipe.kind == Kind.Knife && !player.hasTool(FletchingObjs.knife)) {
            mes("You need a knife to fletch logs.")
            return
        }
        if (recipe.kind == Kind.Hammer && invTotal(inv, FletchingObjs.hammer) <= 0) {
            mes("You need a hammer to attach the limbs.")
            return
        }
        val units = unitsPerAction(recipe)
        if (units <= 0) {
            mes("You don't have the materials to make ${productName(recipe)}.")
            return
        }

        val seqName = recipe.anim
        if (seqName != null) {
            anim(FletchingSeqs.byName.getValue(seqName))
        }
        val product = FletchingObjs.byName.getValue(recipe.product)
        val xp: Double
        val made: Int
        if (recipe.kind == Kind.Combine) {
            // A set uses `count` of each material; partial sets use `units` of each.
            val setSize = recipe.materials[0].count
            for (material in recipe.materials) {
                invDel(inv, obj(material.obj), units)
            }
            made = recipe.productCount * units / setSize
            xp = recipe.xp * units / setSize
        } else {
            for (material in recipe.materials) {
                invDel(inv, obj(material.obj), material.count)
            }
            made = recipe.productCount
            xp = recipe.xp
        }
        // Kandarin Medium: "String a Maple shortbow in Seers' Village bank." (Quest Helper's bank
        // zone, 2721-2730 x 3490-3495)
        val bank = player.coords
        if (recipe.product == "maple_shortbow" && bank.level == 0 && bank.x in 2721..2730 && bank.z in 3490..3495) {
            diaries.complete(player, DiaryTask.KandarinMapleShortbow)
        }
        seersYewLongbowStep(recipe.product)
        farmingGuildBattlestaff(recipe.product)
        ardougneRuneCrossbowStep(recipe.product)
        invAdd(inv, product, made)
        // After the add: the ten darts are counted from the inventory (CI 48015455934).
        varrockRuneDartStep(recipe.product)
        statAdvance(stats.fletching, xp * xpMods.get(player, stats.fletching))
        spam("You make ${if (made > 1) "$made x " else ""}${productName(recipe)}.")
        // Western Provinces Easy: "Fletch an Oak Shortbow in the Gnome Stronghold." (Quest Helper
        // WesternEasy's stronghold zone, 2376-2498 x 3391-3523).
        val c = player.coords
        if (recipe.product == OAK_SHORTBOW && c.x in 2376..2498 && c.z in 3391..3523) {
            diaries.complete(player, DiaryTask.WesternOakShortbow)
        }
        // Desert Elite: "Fletch some Dragon darts at the Bedabin Camp." (Quest Helper DesertElite's
        // bed zone, 3163-3181 x 3024-3049.)
        if (recipe.product == "dragon_dart" && c.level == 0 && c.x in 3163..3181 && c.z in 3024..3049) {
            diaries.complete(player, DiaryTask.DesertDragonDarts)
        }
        // Western Provinces Elite: "Fletch a Magic Longbow in Tirannwn." (Quest Helper's tirannwn zone,
        // 2142-2317 x 3032-3272)
        if (recipe.product == "magic_longbow" && c.x in 2142..2317 && c.z in 3032..3272) {
            diaries.complete(player, DiaryTask.WesternMagicLongbow)
        }

        val remaining = job.remaining - 1
        if (remaining > 0 && unitsPerAction(recipe) > 0) {
            weakQueue(FletchingQueues.fletching, recipe.ticks, FletchJob(recipe, remaining))
        }
    }

    /** Materials for one action: combine recipes make up to a full set, others need everything. */
    private fun ProtectedAccess.unitsPerAction(recipe: Recipe): Int {
        if (recipe.kind == Kind.Combine) {
            val setSize = recipe.materials[0].count
            return recipe.materials.minOf { invTotal(inv, obj(it.obj)) }.let { min(it, setSize) }
        }
        val enough = recipe.materials.all { invTotal(inv, obj(it.obj)) >= it.count }
        return if (enough) 1 else 0
    }

    private fun ProtectedAccess.maxActions(recipe: Recipe): Int {
        if (recipe.kind == Kind.Combine) {
            val setSize = recipe.materials[0].count
            val units = recipe.materials.minOf { invTotal(inv, obj(it.obj)) }
            return (units + setSize - 1) / setSize
        }
        return recipe.materials.minOf { invTotal(inv, obj(it.obj)) / it.count }
    }

    /** Wasp darts before The Birds and the Wasps asks for them. */
    private fun ProtectedAccess.questLocked(recipe: Recipe): Boolean =
        recipe.product in BAW_DARTS && player.vars[FletchingVarBits.baw] < BAW_DARTS_STAGE

    private fun productName(recipe: Recipe): String =
        objTypes[FletchingObjs.byName.getValue(recipe.product)].name

    private data class FletchJob(val recipe: Recipe, val remaining: Int)

    private companion object {
        /** Varrock Elite's "ten rune darts". */
        const val RUNE_DARTS = 10
        const val KNIFE = "knife"
        const val CHISEL = "chisel"
        const val BRUTAL_PREFIX = "zogre_brutal_"
        const val COMP_BOW = "unstrung_zogre_bow"
        val BROAD_AMMO = setOf("slayer_broad_arrows", "slayer_broad_bolt", "slayer_broad_bolt_amethyst")
        /** slayer_unlocks.tsv "Broader Fletching". */
        const val BROADER_FLETCHING_BIT = 7
        const val OAK_SHORTBOW = "oak_shortbow"

        /** The Birds and the Wasps: Bea asks for darts at this `baw` stage (BirdsAndWasps.kt). */
        const val BAW_DARTS_STAGE = 45
        val BAW_DARTS = setOf("baw_wasp_dart", "baw_killer_wasp_dart")

        /** Skillmulti item slots named in the rev 233 interface (18 after the 243 cutover). */
        const val MAX_PRODUCTS = 10
    }
}
