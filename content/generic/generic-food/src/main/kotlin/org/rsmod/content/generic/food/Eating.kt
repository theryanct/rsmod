package org.rsmod.content.generic.food

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import java.util.IdentityHashMap
import kotlin.math.max
import kotlin.math.min
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.events.interact.HeldObjEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statHeal
import org.rsmod.api.player.wilderness.Wilderness
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.generic.food.FoodData.Food
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Eating and drinking food (OSRS Wiki "Food/All food" heals, `food.tsv`).
 *
 * - Every food obj with an "Eat" or "Drink" op is bound by label (ops already bound elsewhere
 *   are left alone).
 * - 3-tick eat delay per player; combo food (karambwan) has its own delay so it can be eaten in
 *   the same tick as other food.
 * - Eating pushes back the next attack: the attack/action delay becomes at least `now + 3` (2 for
 *   combo food) and, if an attack was already pending, is extended by that amount.
 * - Multi-bite foods leave their next bite in the same slot (pie -> half pie -> pie dish, pizza
 *   -> 1/2 pizza, cake -> 2/3 cake -> slice), drinks leave their jug/glass/cup/bowl.
 */
class Eating
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val statTypes: StatTypeList,
    private val diaries: AchievementDiaries,
    private val clock: MapClock,
) : PluginScript() {
    private val logger = InlineLogger()

    /** Map clock of each player's next allowed normal / combo bite, by player uid. */
    private val nextFood = HashMap<Int, Int>()
    private val nextCombo = HashMap<Int, Int>()

    /** A hunter meat's second heal still to land ([HunterMeats]): one per player, the newest meat's. */
    private class PendingMeat(val at: Int, val second: HunterMeats.Second)

    private val pendingMeat = IdentityHashMap<Player, PendingMeat>()

    override fun ScriptContext.startup() {
        var bound = 0
        for (food in FoodData.foods) {
            val type = FoodObjs.byName.getValue(food.obj)
            val label = if (food.drink) "drink" else "eat"
            val op = objTypes[type].iop.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
            if (op == 0 || eventBus.isClaimed(opEvent(op), type.id)) continue
            when (op) {
                1 -> onOpHeld1(type) { consume(food, it.slot, it.type) }
                2 -> onOpHeld2(type) { consume(food, it.slot, it.type) }
                3 -> onOpHeld3(type) { consume(food, it.slot, it.type) }
                4 -> onOpHeld4(type) { consume(food, it.slot, it.type) }
                5 -> onOpHeld5(type) { consume(food, it.slot, it.type) }
            }
            bound++
        }
        logger.info { "Eating: bound $bound of ${FoodData.foods.size} food objs." }
        onEvent<GameLifecycle.StartCycle> { landSecondHeals() }
        onPlayerLogout { pendingMeat.remove(player) }
    }

    /** Once a tick: every hunter meat second heal that is due (Wiki "Hunter meat": 7 ticks after the bite). */
    private fun landSecondHeals() {
        if (pendingMeat.isEmpty()) return
        val now = clock.cycle
        // A copy first: the loop removes from the map, and an IdentityHashMap's entries are live.
        val due = pendingMeat.entries.map { it.key to it.value }.filter { it.second.at <= now }
        for ((player, meat) in due) {
            pendingMeat.remove(player)
            if (!player.isSlotAssigned || player.hitpoints <= 0) continue
            player.statHeal(stats.hitpoints, meat.second.heal, 0)
            if (meat.second.energyPercent > 0) {
                val gain = constants.run_max_energy * meat.second.energyPercent / 100
                player.runEnergy = min(constants.run_max_energy, player.runEnergy + gain)
            }
        }
    }

    private fun opEvent(op: Int): Class<out HeldObjEvents> =
        when (op) {
            1 -> HeldObjEvents.Op1::class.java
            2 -> HeldObjEvents.Op2::class.java
            3 -> HeldObjEvents.Op3::class.java
            4 -> HeldObjEvents.Op4::class.java
            else -> HeldObjEvents.Op5::class.java
        }

    private suspend fun ProtectedAccess.consume(food: Food, slot: Int, type: UnpackedObjType) {
        val confirm = EatingHooks.confirm(food.obj)
        if (confirm != null) {
            if (!confirm(this)) return
            // The question took time: the food must still be where it was clicked.
            if (inv[slot]?.id != type.id) return
        }
        if (eat(food, slot, type)) EatingHooks.run(this, type)
    }

    private fun ProtectedAccess.eat(food: Food, slot: Int, type: UnpackedObjType): Boolean {
        val uid = player.uid.packed
        val delays = if (food.combo) nextCombo else nextFood
        if (mapClock < (delays[uid] ?: 0)) {
            return false
        }
        delays[uid] = mapClock + EAT_DELAY
        val attackDelay = if (food.combo) COMBO_ATTACK_DELAY else EAT_ATTACK_DELAY
        player.actionDelay =
            if (player.actionDelay >= mapClock) {
                player.actionDelay + attackDelay
            } else {
                mapClock + attackDelay
            }

        invDel(inv, type, 1, slot = slot)
        val next = food.next
        if (next != null) {
            invAdd(inv, FoodObjs.byName.getValue(next), slot = slot, strict = false)
        }
        anim(FoodSeqs.eat)
        val before = player.hitpoints
        val eaten = FoodRules.eaten(food.obj, food.heal, player.baseHitpointsLvl) { lo, hi -> random.of(lo, hi) }
        // Anglerfish (FoodData.scaled) heals by the player's level and overheals; every other food by FoodRules.
        val overheal = FoodData.overheals(food)
        val heal = if (overheal) FoodData.heal(food, player.baseHitpointsLvl) else eaten.heal
        if (heal > 0) {
            // An overheal (anglerfish) goes up to the maximum plus what it heals: statBoost's cap. Not in the whole
            // Wilderness: our estimate. The Wiki refuses it only "if the player is in combat in a PvP area", and we
            // keep no PvP-combat timer to tell.
            if (overheal && !Wilderness.inside(player.coords)) {
                statBoost(stats.hitpoints, heal, 0)
            } else {
                statHeal(stats.hitpoints, heal, 0)
            }
        }
        for (stat in MELEE) {
            if (eaten.melee > 0) statBoost(stat, eaten.melee, 0)
            if (eaten.melee < 0) drain(stat, -eaten.melee)
        }
        var drainedName: String? = null
        if (eaten.drainRandom > 0) {
            val stat = NOT_HITPOINTS[random.of(0, NOT_HITPOINTS.size - 1)]
            if (drain(stat, eaten.drainRandom)) drainedName = statTypes[stat].displayName
        }
        if (eaten.energyPercent > 0) {
            val gain = constants.run_max_energy * eaten.energyPercent / 100
            player.runEnergy = min(constants.run_max_energy, player.runEnergy + gain)
        }
        val name = type.name.lowercase()
        if (food.obj == OOMLIE_WRAP) {
            // Wiki "Cooked oomlie wrap"; Karamja Hard: "Eat an oomlie wrap."
            mes("You eat the oomlie meat; it tastes very gamy.")
            diaries.complete(player, DiaryTask.KaramjaOomlie)
        } else {
            val plain = if (food.drink) "You drink the $name." else "You eat the $name."
            mes(eaten.eatText ?: EatingHooks.text(food.obj) ?: plain)
        }
        val healed = player.hitpoints > max(before, 0)
        when {
            !healed && eaten.fullSay != null -> mes(eaten.fullSay)
            eaten.say.isNotEmpty() -> eaten.say.forEach { mes(it) }
            healed && !food.drink -> mes("It heals some health.")
        }
        // "Only the first message is displayed if the random stat is level 2 or less" (Kebab).
        if (drainedName != null) eaten.ill.forEach { mes(it.format(drainedName)) }
        HunterMeats.second[food.obj]?.let { pendingMeat[player] = PendingMeat(mapClock + HunterMeats.DELAY, it) }
        return true
    }

    /** A kebab's drain of [stat] by [by] (FoodRules.drained: never under 2); true if it took anything. */
    private fun ProtectedAccess.drain(stat: StatType, by: Int): Boolean {
        val level = player.stat(stat)
        val loss = level - FoodRules.drained(level, by)
        if (loss <= 0) return false
        statDrain(stat, loss, 0)
        return true
    }

    private companion object {
        const val OOMLIE_WRAP = "cooked_oomlie"
        /** A kebab's "Melee stats": Attack, Strength and Defence (Wiki "Kebab"). */
        val MELEE = listOf(stats.attack, stats.strength, stats.defence)
        /** "A random skill (except Hitpoints)" (Wiki "Kebab", "Super kebab"). */
        val NOT_HITPOINTS =
            listOf(
                stats.attack, stats.defence, stats.strength, stats.ranged, stats.prayer, stats.magic, stats.cooking,
                stats.woodcutting, stats.fletching, stats.fishing, stats.firemaking, stats.crafting, stats.smithing,
                stats.mining, stats.herblore, stats.agility, stats.thieving, stats.slayer, stats.farming,
                stats.runecrafting, stats.hunter, stats.construction, stats.sailing,
            )
        const val EAT_DELAY = 3
        const val EAT_ATTACK_DELAY = 3
        const val COMBO_ATTACK_DELAY = 2
    }
}

internal object FoodObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        FoodData.foods
            .flatMap { listOfNotNull(it.obj, it.next) }
            .distinct()
            .associateWith { find(it) }
}

internal object FoodSeqs : SeqReferences() {
    val eat = find("human_eat")
}

/**
 * Listeners run after a food or drink is consumed (e.g. a quest step that triggers on eating a
 * kebab in a certain pub), keyed by owner so a re-boot replaces rather than duplicates them.
 */
public object EatingHooks {
    private val listeners = LinkedHashMap<String, suspend ProtectedAccess.(ObjType) -> Unit>()

    public fun register(owner: String, listener: suspend ProtectedAccess.(ObjType) -> Unit) {
        listeners[owner] = listener
    }

    private class Prepared(val text: String, val confirm: (suspend ProtectedAccess.() -> Boolean)?)

    private val prepared = HashMap<String, Prepared>()

    /**
     * Eating [objName] (a `food.tsv` obj) says [text] instead of "You eat the ...", and first asks
     * [confirm], if given: false leaves the food alone. A re-boot replaces the same entry.
     */
    public fun prepare(objName: String, text: String, confirm: (suspend ProtectedAccess.() -> Boolean)? = null) {
        prepared[objName] = Prepared(text, confirm)
    }

    internal fun text(objName: String): String? = prepared[objName]?.text

    internal fun confirm(objName: String): (suspend ProtectedAccess.() -> Boolean)? = prepared[objName]?.confirm

    /**
     * Hitpoints the food or drink named [objName] (a `food.tsv` obj) heals per bite for a player of Hitpoints level
     * [hitpointsLevel] (anglerfish scales with it); 0 if none.
     */
    public fun heal(objName: String, hitpointsLevel: Int): Int =
        FoodData.foods.firstOrNull { it.obj == objName }?.let { FoodData.heal(it, hitpointsLevel) } ?: 0

    internal suspend fun run(access: ProtectedAccess, obj: ObjType) {
        for (listener in listeners.values.toList()) listener(access, obj)
    }
}
