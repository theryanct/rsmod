package org.rsmod.content.skills.herblore

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import kotlin.math.min
import org.rsmod.api.config.constants
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.PlayerDeath
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.poison.curePoison
import org.rsmod.api.player.poison.cureVenom
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.herbloreLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.ui.SkillMultiProduct
import org.rsmod.api.player.ui.SkillMultiVerb
import org.rsmod.api.script.isHeldOpBound
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.skills.herblore.HerbloreData.Effect
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Herblore content gated on quests this server hasn't built: locked until the quest exists (lock on
 * sight, as `QuestEquipRequirements.UNBUILT_DS2`).
 */
public object HerbloreQuestHooks {
    /**
     * Song of the Elves complete (Wiki "Crystal dust": grinding crystal shards needs it).
     * TODO(SotE): the quest isn't built, so this stays `false`; the quest replaces it when built.
     */
    public var songOfTheElvesComplete: (Player) -> Boolean = { false }

    /** Authored (not Wiki): the DS2 lock's wording (`QuestEquipRequirements.DS2_MESSAGE`). */
    public const val SOTE_MESSAGE: String = "You need to complete Song of the Elves to grind crystal shards."
}

/**
 * Herblore PR1 (Druidic Ritual not required):
 * - Clean grimy herbs ("Clean", one per click as in OSRS; Wiki levels/xp).
 * - Unfinished potions (clean herb + vial of water) and finished potions (unfinished potion +
 *   secondary, 3 doses) via the skillmulti "Make" chatbox, one per 2 ticks from a weak queue.
 * - Drinking doses 4 -> 3 -> 2 -> 1 -> empty vial (3-tick delay): Wiki boosts (+3 +10% / super
 *   +5 +15%), restore (+10 +30%), super restore (+8 +25%, incl. prayer), prayer (+7 +25%),
 *   energy (+10% / +20% run), antipoisons cure poison and grant immunity (90 s / 6 / 9 / 12
 *   min; on venom they turn it into poison), anti-venoms cure venom (Wiki immunity lengths).
 * - Fill empty vials at any sink, fountain, well or water pump (by loc name).
 */
class Herblore
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
    private val playerDeath: PlayerDeath,
) : PluginScript() {
    private val logger = InlineLogger()

    /** Map clock of each player's next allowed drink, by player uid. */
    private val nextDrink = HashMap<Int, Int>()

    override fun ScriptContext.startup() {
        for (herb in HerbloreData.herbs) {
            onHeldOp(obj(herb.grimy), "clean") { clean(herb) }
        }
        for (unf in HerbloreData.unfinished) {
            val recipe = Recipe(unf.unf, unf.herb, unf.base, unf.level, 0.0, 1)
            if (pairBound(obj(unf.herb), obj(unf.base))) continue
            onOpHeldU(obj(unf.herb), obj(unf.base)) { selectMake(recipe) }
        }
        for (potion in HerbloreData.potions) {
            val recipe =
                Recipe(potion.product, potion.unf, potion.secondary, potion.level, potion.xp, 2)
            if (pairBound(obj(potion.unf), obj(potion.secondary))) continue
            onOpHeldU(obj(potion.unf), obj(potion.secondary)) { if (knowsPotion(potion)) selectMake(recipe) }
        }
        for (mix in HerbloreData.mixes) {
            val eggs = if (mix.caviarOnly) listOf(HerbloreData.CAVIAR) else listOf(HerbloreData.ROE, HerbloreData.CAVIAR)
            for (egg in eggs) {
                val recipe = Recipe(mix.mix2, mix.potion, egg, mix.level, mix.xp, 2)
                onOpHeldU(obj(mix.potion), obj(egg)) { if (knowsMix(mix)) selectMake(recipe) }
            }
            if (mix.caviarOnly) {
                onOpHeldU(obj(mix.potion), obj(HerbloreData.ROE)) {
                    if (knowsMix(mix)) mes("You need caviar rather than roe for this mix.") // Authored (not Wiki)
                }
            }
        }
        // Wiki "Guthix balance": garlic into a restore potion (unf), then silver dust, dose for dose
        // (22 Herblore, 25 xp each step). Needs part of In Aid of the Myreque.
        for (dose in 1..4) {
            val restore = "${dose}dosestatrestore"
            val unf = "burgh_unfinished_guthix_balance_$dose"
            val unfRecipe = Recipe(unf, restore, GARLIC, GUTHIX_LEVEL, GUTHIX_XP, 2)
            onOpHeldU(obj(restore), obj(GARLIC)) { if (knowsGuthixBalance()) selectMake(unfRecipe) }
            val balance = Recipe("burgh_guthix_balance_$dose", unf, SILVER_DUST, GUTHIX_LEVEL, GUTHIX_XP, 2)
            onOpHeldU(obj(unf), obj(SILVER_DUST)) { if (knowsGuthixBalance()) selectMake(balance) }
        }
        onPlayerQueueWithArgs<MakeJob>(HerbloreQueues.make) { make(it.args) }
        onPlayerSoftTimer(AntifireTimers.tick) { Antifire.tick(player) }
        onPlayerSoftTimer(PotionTimers.divine) { Divine.tick(player) }
        onPlayerSoftTimer(PotionTimers.prayer_regen) { PrayerRegen.tick(player) }
        onPlayerLogin {
            Divine.clearTimers(player)
            PrayerRegen.clearTimer(player)
        }
        // Both effects end on death (Wiki, see Divine.clear / PrayerRegen.clear) and, authored,
        // at logout: the in-memory holds and their timer varbits end together.
        playerDeath.registerReset { player ->
            Divine.clear(player)
            PrayerRegen.clear(player)
        }
        onPlayerLogout {
            Divine.clear(player)
            PrayerRegen.clear(player)
        }
        val pestle = obj(HerbloreData.PESTLE)
        for (grind in HerbloreData.grinds) {
            onOpHeldU(pestle, obj(grind.source)) { grind(grind) }
            // "Grind" (tool-belt material op): pestle and mortar carried or on the belt.
            onOpHeldLabel(objTypes, obj(grind.source), "Grind") {
                if (player.hasTool(pestle)) {
                    grind(grind)
                } else {
                    mes("You need a pestle and mortar to grind that.")
                }
            }
        }
        for (drink in HerbloreData.drinks) {
            for ((index, dose) in drink.doses.withIndex()) {
                val next = drink.doses.getOrNull(index + 1) ?: drink.empty
                val left = drink.doses.size - index - 1
                onHeldOp(obj(dose), "drink") { drink(drink, dose, next, left) }
            }
        }
        bindWaterSources(eventBus)
    }

    private fun obj(name: String): ObjType = HerbloreObjs.byName.getValue(name)

    /** A use pair another script (e.g. a quest) already binds, in either order: skip it. */
    private fun ScriptContext.pairBound(a: ObjType, b: ObjType): Boolean =
        eventBus.isClaimed(HeldUEvents.Type::class.java, EventBus.composeLongKey(a.id, b.id)) ||
            eventBus.isClaimed(HeldUEvents.Type::class.java, EventBus.composeLongKey(b.id, a.id))

    private fun ScriptContext.onHeldOp(
        type: ObjType,
        label: String,
        action: suspend ProtectedAccess.() -> Unit,
    ) {
        when (objTypes[type].iop.indexOfFirst { it.equals(label, ignoreCase = true) } + 1) {
            1 -> if (!isHeldOpBound(type, 1)) onOpHeld1(type) { action() }
            2 -> if (!isHeldOpBound(type, 2)) onOpHeld2(type) { action() }
            3 -> if (!isHeldOpBound(type, 3)) onOpHeld3(type) { action() }
            4 -> if (!isHeldOpBound(type, 4)) onOpHeld4(type) { action() }
            5 -> if (!isHeldOpBound(type, 5)) onOpHeld5(type) { action() }
            else -> logger.warn { "Herblore: ${objTypes[type].name} has no \"$label\" op." }
        }
    }

    /* Cleaning */

    /** Herblore needs Druidic Ritual when the QuestGates toggle is on (default on). */
    private fun ProtectedAccess.passesQuestGate(): Boolean = with(HerbloreQuestGate) { passesQuestGate() }

    private fun ProtectedAccess.clean(herb: HerbloreData.Herb) {
        if (!passesQuestGate()) return
        if (player.herbloreLvl < herb.level) {
            mes("You need a Herblore level of ${herb.level} to clean this herb.")
            return
        }
        invDel(inv, obj(herb.grimy))
        invAdd(inv, obj(herb.clean))
        statAdvance(stats.herblore, herb.xp * xpMods.get(player, stats.herblore))
        spam("You clean the ${objTypes[obj(herb.clean)].name.lowercase()}.")
    }

    /* Mixing */

    /** Barbarian Training: Otto's lesson unlocks the attack mix, handing it over unlocks the rest. */
    /** Relicym's balm needs Sithik's answer in Zogre Flesh Eaters (`thzfe_makecuredisease`). */
    private fun ProtectedAccess.knowsPotion(potion: HerbloreData.Potion): Boolean {
        if (potion.product != HerbloreData.RELICYMS_BALM) return true
        if (player.vars[HerbloreVarBits.thzfe_makecuredisease] != 0) return true
        mes("You don't know how to make this potion yet.") // Authored (not Wiki).
        return false
    }

    private fun ProtectedAccess.knowsMix(mix: HerbloreData.BarbarianMix): Boolean {
        val lesson = player.vars[HerbloreVarBits.brut_herb_potion]
        val needed = if (mix == HerbloreData.mixes.first()) MIX_LESSON_TAUGHT else MIX_LESSON_DONE
        if (lesson >= needed) return true
        mes("You don't know how to mix these together.") // Authored (not Wiki)
        return false
    }

    /**
     * In Aid of the Myreque (`myreque_2_quest`) teaches the potion part-way through. The exact stage
     * isn't on the Wiki; authored: from returning to the Hollows after Gadderanks (QH 280).
     */
    private fun ProtectedAccess.knowsGuthixBalance(): Boolean {
        if (vars[HerbloreVarBits.myreque_2_quest] >= GUTHIX_STAGE) return true
        mes("You need to have made progress in In Aid of the Myreque to make this potion.") // Authored (not Wiki).
        return false
    }

    private data class Recipe(
        val product: String,
        val first: String,
        val second: String,
        val level: Int,
        val xp: Double,
        val ticks: Int,
    )

    private data class MakeJob(val recipe: Recipe, val remaining: Int)

    private fun ProtectedAccess.maxMakes(recipe: Recipe): Int =
        min(invTotal(inv, obj(recipe.first)), invTotal(inv, obj(recipe.second)))

    private suspend fun ProtectedAccess.selectMake(recipe: Recipe) {
        if (!passesQuestGate()) return
        val product = obj(recipe.product)
        val name = objTypes[product].name
        val max = maxMakes(recipe).coerceAtLeast(1)
        val available = player.herbloreLvl >= recipe.level
        val choice =
            skillMulti(
                verb = SkillMultiVerb.MAKE,
                title = "How many do you wish to make?",
                products = listOf(SkillMultiProduct(product, name, available)),
                maxQuantity = max,
            )
        make(MakeJob(recipe, choice.quantity))
    }

    private fun ProtectedAccess.make(job: MakeJob) {
        val recipe = job.recipe
        val name = objTypes[obj(recipe.product)].name
        if (player.herbloreLvl < recipe.level) {
            mes("You need a Herblore level of ${recipe.level} to make ${name.lowercase()}.")
            return
        }
        if (maxMakes(recipe) <= 0) {
            return
        }
        anim(HerbloreSeqs.mix)
        invDel(inv, obj(recipe.first))
        invDel(inv, obj(recipe.second))
        invAdd(inv, obj(recipe.product))
        superAntipoisonStep(recipe.product)
        // Falador Elite: "Mix a Saradomin brew in Falador east bank." (Quest Helper FaladorElite's
        // eastBank zone, 3009-3018 x 3355-3358).
        val brewAt = player.coords
        if (recipe.product == "3dosepotionofsaradomin" && brewAt.level == 0 && brewAt.x in 3009..3018 && brewAt.z in 3355..3358) {
            diaries.complete(player, DiaryTask.FaladorSaraBrew)
        }
        if (recipe.xp > 0) {
            statAdvance(stats.herblore, recipe.xp * xpMods.get(player, stats.herblore))
        }
        spam("You put the ingredients in the vial and make ${name.lowercase()}.")
        // Desert Medium: "Create a combat potion in the desert." (Quest Helper DesertMedium's desert
        // zone, 3127-3519 x 2749-3115).
        val desertAt = player.coords
        if (recipe.product == "3dosecombat" && desertAt.level == 0 && desertAt.x in 3127..3519 && desertAt.z in 2749..3115) {
            diaries.complete(player, DiaryTask.DesertCombatPotion)
        }
        // Morytania Medium: "Mix a Guthix Balance potion while in Morytania." (the Snelm task's
        // Morytania bounds, Crafting.kt: east of the Salve, surface and dungeons).
        val moryAt = player.coords
        if (recipe.product.startsWith("burgh_guthix_balance_") && moryAt.x in 3392..3903 && (moryAt.z in 3136..3583 || moryAt.z in 9536..9983)) {
            diaries.complete(player, DiaryTask.MorytaniaGuthixBalance)
        }
        // Kourend & Kebos Easy: "Create a Strength potion in the Lovakengj Pub." (The Deeper Lode,
        // Quest Helper's zone 1562-1569 x 3752-3765).
        val at = player.coords
        if (recipe.product == STRENGTH_POTION && at.level == 0 && at.x in DEEPER_LODE_X && at.z in DEEPER_LODE_Z) {
            diaries.complete(player, DiaryTask.KourendStrengthPotion)
        }
        // Fremennik Hard: "Mix a super defence potion in the Fremennik Province." (authored bounds:
        // the mainland province 2560-2815 x 3584-3903, as Fremennik Easy's oak; the Fremennik Isles
        // 2300-2440 x 3770-3900; Miscellania and Etceteria 2492-2629 x 3814-3922)
        if (recipe.product == SUPER_DEFENCE && at.level == 0 && inFremennikProvince(at.x, at.z)) {
            diaries.complete(player, DiaryTask.FremennikSuperDefence)
        }
        // Kandarin Elite: "Mix a Stamina Mix on top of the Seers' Village bank." (Quest Helper
        // KandarinElite's bankRoof zone, 2721-2730 x 3490-3495, level 3).
        if (recipe.product == STAMINA_MIX && at.level == 3 && at.x in 2721..2730 && at.z in 3490..3495) {
            diaries.complete(player, DiaryTask.KandarinStaminaMix)
        }
        val remaining = job.remaining - 1
        if (remaining > 0 && maxMakes(recipe) > 0) {
            weakQueue(HerbloreQueues.make, recipe.ticks, MakeJob(recipe, remaining))
        }
    }

    /**
     * Kandarin Medium: "Create a Super Antipoison potion from scratch in the Seers/Catherby Area."
     * (Quest Helper's seersCath zone, 2687-2839 x 3430-3510): the unfinished irit potion made there
     * is step 1, the superantipoison mixed there after it completes the task. Simplified: other
     * tasks in between don't reset the progress (Wiki note).
     */
    private fun ProtectedAccess.superAntipoisonStep(product: String) {
        val here = player.coords
        if (here.x !in 2687..2839 || here.z !in 3430..3510) return
        val task = DiaryTask.KandarinSuperAntipoison
        when (product) {
            UNF_IRIT -> diaries.progressPart(player, task, part = 0, parts = 2)
            SUPER_ANTIPOISON ->
                if (diaries.progressOf(player, task) and 1 != 0) diaries.progressPart(player, task, part = 1, parts = 2)
        }
    }

    /* Grinding */

    private suspend fun ProtectedAccess.grind(grind: HerbloreData.Grind) {
        when (grind.source) {
            HerbloreData.CRYSTAL_SHARD -> grindShards(grind)
            HerbloreData.LAVA_SCALE -> crushScales(grind)
            else -> grindOne(grind, 1, grind.amount)
        }
    }

    /** Wiki "Crystal dust": the number of shards entered is ground at once, 10 dust each. */
    private suspend fun ProtectedAccess.grindShards(grind: HerbloreData.Grind) {
        val held = invTotal(inv, obj(grind.source))
        if (held <= 0) return
        // Wiki "Crystal dust" Creation: needs Song of the Elves.
        if (!HerbloreQuestHooks.songOfTheElvesComplete(player)) {
            mes(HerbloreQuestHooks.SOTE_MESSAGE)
            return
        }
        // Authored (not Wiki): the prompt is the standard "Enter amount:" count dialog.
        val count = countDialog().coerceAtMost(invTotal(inv, obj(grind.source)))
        if (count <= 0) return
        grindOne(grind, count, grind.amount * count)
    }

    /**
     * Wiki "Lava scale shard" Creation: auto-crushing "is 0, then 2, then 3 ticks" (read as: the first
     * scale at once, the second 2 ticks later, every later one 3 ticks after the last) until the
     * scales or the pestle and mortar run out; each scale rolls its own shards ([lavaShards]).
     */
    private suspend fun ProtectedAccess.crushScales(grind: HerbloreData.Grind) {
        val pestle = obj(HerbloreData.PESTLE)
        var wait = 0
        while (true) {
            // weakDelay: a walk click (or any new op) stops the crushing, as other make-X loops.
            if (wait > 0) weakDelay(wait)
            if (invTotal(inv, obj(grind.source)) <= 0 || !player.hasTool(pestle)) return
            grindOne(grind, 1, lavaShards())
            wait = if (wait == 0) 2 else 3
        }
    }

    private fun ProtectedAccess.grindOne(grind: HerbloreData.Grind, used: Int, made: Int) {
        invDel(inv, obj(grind.source), used)
        invAdd(inv, obj(grind.product), made)
        anim(HerbloreSeqs.grind)
        // Authored (not Wiki): no grind message is on the Wiki for these items.
        mes("You grind the ${objTypes[obj(grind.source)].name.lowercase()} to dust.")
    }

    /** Wiki "Lava scale shard" / Module:Lava shard chart: 3 + one per Herblore roll hit (3-6). */
    private fun ProtectedAccess.lavaShards(): Int {
        var shards = HerbloreData.LAVA_SHARD_BASE
        for ((low, high) in HerbloreData.lavaShardRolls) {
            if (statRandom(stats.herblore, low, high, invisibleBoost = 0)) shards++
        }
        // Hard Wilderness Diary: 50% more, rounded down (4, 6, 7 or 9).
        if (diaries.tierComplete(player, DiaryRegion.Wilderness, DiaryTier.Hard)) shards = shards * 3 / 2
        return shards
    }

    /* Drinking */

    private fun ProtectedAccess.drink(
        drink: HerbloreData.Drink,
        dose: String,
        next: String?,
        left: Int,
    ) {
        val uid = player.uid.packed
        if (mapClock < (nextDrink[uid] ?: 0)) {
            return
        }
        if (drink.effect is Effect.Divine && player.hitpoints <= Divine.HITPOINTS_COST) {
            // Wiki divine potion pages.
            mes("You need more than 10 hitpoints to survive the power of a divine potion.")
            return
        }
        nextDrink[uid] = mapClock + DRINK_DELAY
        invDel(inv, obj(dose))
        if (next != null) invAdd(inv, obj(next))
        anim(HerbloreSeqs.drink)
        mes(drink.message ?: "You drink some of your ${drink.name}.")
        applyEffect(drink.effect)
        if (left > 0) {
            mes("You have $left dose${if (left > 1) "s" else ""} of potion left.")
        } else {
            mes("You have finished your potion.")
        }
        // No delay after it: the 3 ticks between doses are [nextDrink]'s, and a delay would drop a walk click sent in
        // the next tick (a delayed player's move click is refused), as eating doesn't.
    }

    private fun ProtectedAccess.applyEffect(effect: Effect) {
        when (effect) {
            is Effect.Boost ->
                for (name in effect.stats) statBoost(stat(name), effect.constant, effect.percent)
            is Effect.Restore ->
                for (name in effect.stats) statHeal(stat(name), effect.constant, effect.percent)
            is Effect.Drain ->
                for (name in effect.stats) statDrain(stat(name), effect.constant, effect.percent)
            is Effect.Energy -> {
                val gain = constants.run_max_energy * effect.percent / 100
                player.runEnergy = min(constants.run_max_energy, player.runEnergy + gain)
            }
            is Effect.Cure -> player.curePoison(effect.immunityTicks)
            is Effect.CureVenom -> player.cureVenom(effect.venomImmunityTicks)
            is Effect.CureDisease -> {
                val left = player.vars[HerbloreVarps.disease]
                if (left > 0) vars[HerbloreVarps.disease] = (left - effect.periods).coerceAtLeast(0)
            }
            is Effect.Multi -> effect.effects.forEach { applyEffect(it) }
            is Effect.Antifire -> Antifire.drink(player, effect.superPotion, effect.minutes)
            is Effect.Divine -> {
                for (boost in effect.boosts) {
                    for (name in boost.stats) {
                        val type = stat(name)
                        statBoost(type, boost.constant, boost.percent)
                        Divine.hold(player, type, boost.constant, boost.percent, effect.ticks)
                    }
                }
                Divine.start(player, effect.timer, effect.ticks)
                statSub(stats.hitpoints, Divine.HITPOINTS_COST, 0)
            }
            is Effect.PrayerRegen -> PrayerRegen.drink(player, effect.restores, effect.interval)
            Effect.Stamina -> Stamina.drink(player)
        }
    }

    private fun stat(name: String): StatType =
        when (name) {
            "attack" -> stats.attack
            "strength" -> stats.strength
            "defence" -> stats.defence
            "ranged" -> stats.ranged
            "magic" -> stats.magic
            "prayer" -> stats.prayer
            "hitpoints" -> stats.hitpoints
            "agility" -> stats.agility
            "fishing" -> stats.fishing
            "hunter" -> stats.hunter
            "cooking" -> stats.cooking
            "woodcutting" -> stats.woodcutting
            "fletching" -> stats.fletching
            "firemaking" -> stats.firemaking
            "crafting" -> stats.crafting
            "smithing" -> stats.smithing
            "mining" -> stats.mining
            "herblore" -> stats.herblore
            "thieving" -> stats.thieving
            "slayer" -> stats.slayer
            "farming" -> stats.farming
            "runecrafting" -> stats.runecrafting
            "construction" -> stats.construction
            else -> error("Unknown potion stat: $name")
        }

    /* Vial filling */

    private fun ScriptContext.bindWaterSources(bus: EventBus) {
        val vial = obj(HerbloreData.VIAL)
        var bound = 0
        for (type in locTypes.values) {
            if (type.name.trim().lowercase() !in HerbloreData.waterSources) continue
            val key = EventBus.composeLongKey(type.id, vial.id)
            if (bus.isClaimed(LocUEvents.Op::class.java, key)) continue
            onOpLocU(type, vial) { fillVials() }
            bound++
        }
        logger.info { "Herblore: vials fill at $bound water source loc types." }
    }

    private fun ProtectedAccess.fillVials() {
        val count = invTotal(inv, obj(HerbloreData.VIAL))
        if (count <= 0) return
        anim(HerbloreSeqs.fill)
        invDel(inv, obj(HerbloreData.VIAL), count)
        invAdd(inv, obj(HerbloreData.VIAL_WATER), count)
        mes(if (count > 1) "You fill the vials with water." else "You fill the vial with water.")
    }

    private companion object {
        const val STRENGTH_POTION = "3dose1strength"
        const val GARLIC = "garlic"
        const val SILVER_DUST = "silver_dust"
        const val GUTHIX_LEVEL = 22
        const val GUTHIX_XP = 25.0
        const val GUTHIX_STAGE = 280
        const val SUPER_DEFENCE = "3dose2defense"
        const val STAMINA_MIX = "brutal_2dosestamina"

        fun inFremennikProvince(x: Int, z: Int): Boolean =
            (x in 2560..2815 && z in 3584..3903) ||
                (x in 2300..2440 && z in 3770..3900) ||
                (x in 2492..2629 && z in 3814..3922)
        val DEEPER_LODE_X = 1562..1569
        val DEEPER_LODE_Z = 3752..3765
        const val DRUIDIC_RITUAL_COMPLETE = 4
        const val MIX_LESSON_TAUGHT = 1
        const val UNF_IRIT = "iritvial"
        const val SUPER_ANTIPOISON = "3dose2antipoison"
        const val MIX_LESSON_DONE = 2
        const val DRINK_DELAY = 3
    }
}
