package org.rsmod.content.quests.onesmallfavour

import jakarta.inject.Inject
import kotlin.math.min
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.HERBLORE_LEVEL
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.ONE_SMALL_FAVOUR
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.SANFEW
import org.rsmod.events.EventBus
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * One Small Favour's items (OSRS Wiki):
 * - Guthix rest: a cup of hot water (an empty cup filled at a sink / fountain / well / pump and
 *   heated on a range or fire, or a bowl of hot water poured into an empty cup) takes 2 guam
 *   leaves, a harralander and a marrentill, one at a time (14 / 14.5 / 15 / 15.5 Herblore xp) or
 *   all at once when the rest are held, into Guthix rest(3). Herblore 18, once Sanfew has explained
 *   it (stage 60). A herb the mix already has enough of is refused (Wiki: it ruins the tea).
 *   Drinking a dose heals 5 (up to 5 over the base level at full health) and restores 5% run energy.
 * - The airtight pot: a pot lid used on an empty pot.
 * - The steel key ring: use one of its 13 keys on it to store the key (custom varp `osf_keyring`);
 *   "Check-keys" lists them to take one back off.
 */
class OsfItems
@Inject
constructor(private val locTypes: LocTypeList, private val objTypes: ObjTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        // Water: fill cups and bowls, heat them, pour a bowl into a cup.
        for (type in locTypes.values) {
            val name = type.name.trim().lowercase()
            if (name in WATER_SOURCES) {
                bindLocU(type, OsfObjs.cup_empty) { fill(OsfObjs.cup_empty, OsfObjs.cup_water) }
                bindLocU(type, OsfObjs.bowl_empty) { fill(OsfObjs.bowl_empty, OsfObjs.bowl_water) }
            }
            if (name in HEAT_SOURCES) {
                bindLocU(type, OsfObjs.cup_water) { heat(OsfObjs.cup_water, OsfObjs.cup_hot_water) }
                bindLocU(type, OsfObjs.bowl_water) { heat(OsfObjs.bowl_water, OsfObjs.bowl_hot_water) }
            }
        }
        bindHeldU(OsfObjs.bowl_hot_water, OsfObjs.cup_empty) { pourBowl() }

        // The tea: every mix stage with every herb.
        for (mix in TeaMix.all().filter { it.size < TeaMix.FULL }) {
            for (herb in Herb.entries) {
                bindHeldU(mix.obj(), herb.obj()) { addHerb(mix, herb) }
            }
        }
        for ((index, dose) in OsfObjs.guthix_rests.withIndex()) {
            val next = OsfObjs.guthix_rests.getOrNull(index + 1) ?: OsfObjs.cup_empty
            onHeldOpLabel(objTypes, dose, "Drink") { drinkTea(dose, next) }
        }

        // The airtight pot.
        bindHeldU(OsfObjs.potlid, OsfObjs.pot) { sealPot() }

        // The steel key ring.
        for ((index, key) in OsfObjs.ring_keys.withIndex()) {
            bindHeldU(key, OsfObjs.key_ring) { addKey(index, key) }
        }
        onHeldOpLabel(objTypes, OsfObjs.key_ring, "Check-keys") { checkKeys() }
    }

    /** Binds [first] used on [second] unless either order is already taken (duplicates crash boot). */
    private fun ScriptContext.bindHeldU(first: ObjType, second: ObjType, action: suspend ProtectedAccess.() -> Unit) {
        val type = HeldUEvents.Type::class.java
        if (eventBus.isClaimed(type, EventBus.composeLongKey(first.id, second.id))) return
        if (eventBus.isClaimed(type, EventBus.composeLongKey(second.id, first.id))) return
        onOpHeldU(first, second) { action() }
    }

    private fun ScriptContext.bindLocU(loc: LocType, obj: ObjType, action: suspend ProtectedAccess.() -> Unit) {
        if (eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(loc.id, obj.id))) return
        onOpLocU(loc, obj) { action() }
    }

    /* Water */

    private fun ProtectedAccess.fill(empty: ObjType, full: ObjType) {
        val count = invTotal(inv, empty)
        if (count <= 0) return
        invDel(inv, empty, count)
        invAdd(inv, full, count)
        mes("You fill the ${objTypes[empty].name.lowercase()} with water.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.heat(cold: ObjType, hot: ObjType) {
        if (!carries(cold)) return
        invDel(inv, cold)
        invAdd(inv, hot)
        mes("You heat the ${objTypes[cold].name.lowercase()}.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.pourBowl() {
        if (!carries(OsfObjs.bowl_hot_water) || !carries(OsfObjs.cup_empty)) return
        invDel(inv, OsfObjs.bowl_hot_water)
        invDel(inv, OsfObjs.cup_empty)
        invAdd(inv, OsfObjs.bowl_empty)
        invAdd(inv, OsfObjs.cup_hot_water)
        mes("You pour the hot water into the cup.") // Authored (not Wiki).
    }

    /* Guthix rest */

    private fun ProtectedAccess.addHerb(mix: TeaMix, herb: Herb) {
        if (player.questState(ONE_SMALL_FAVOUR) < SANFEW) {
            mes("You don't know how to make that.") // Authored (not Wiki).
            return
        }
        if (stat(stats.herblore) < HERBLORE_LEVEL) {
            mes("You need a Herblore level of $HERBLORE_LEVEL to make that.") // Authored (not Wiki).
            return
        }
        val first = mix.plus(herb)
        if (first == null) {
            mes("That would ruin the tea.") // Authored (not Wiki): the Wiki's ruined herb tea isn't made.
            return
        }
        // Add the clicked herb, then the rest of the recipe if every one of them is held.
        val steps = ArrayList<Herb>()
        steps += herb
        var next: TeaMix = first
        val spare = Herb.entries.associateWith { invTotal(inv, it.obj()) - if (it == herb) 1 else 0 }
        val rest = next.missing()
        if (rest.all { (h, n) -> (spare[h] ?: 0) >= n }) {
            for ((h, n) in rest) {
                repeat(n) {
                    steps += h
                    next = checkNotNull(next.plus(h))
                }
            }
        }
        invDel(inv, mix.obj())
        for (step in steps) invDel(inv, step.obj())
        invAdd(inv, next.obj())
        var xp = 0.0
        for (i in steps.indices) xp += HERB_XP[mix.size + i]
        statAdvance(stats.herblore, xp)
        val made = if (next.size == TeaMix.FULL) "a Guthix rest" else "a herb tea mix"
        mes("You add the herbs and make $made.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.drinkTea(dose: ObjType, next: ObjType) {
        if (!carries(dose)) return
        invDel(inv, dose)
        invAdd(inv, next)
        val hp = stat(stats.hitpoints)
        if (hp < statBase(stats.hitpoints)) statHeal(stats.hitpoints, TEA_HEAL, 0) else statBoost(stats.hitpoints, TEA_HEAL, 0)
        val gain = constants.run_max_energy * TEA_ENERGY_PERCENT / 100
        player.runEnergy = min(constants.run_max_energy, player.runEnergy + gain)
        mes("You drink the Guthix rest.") // Authored (not Wiki).
    }

    /* Airtight pot */

    private fun ProtectedAccess.sealPot() {
        if (!carries(OsfObjs.potlid) || !carries(OsfObjs.pot)) return
        invDel(inv, OsfObjs.potlid)
        invDel(inv, OsfObjs.pot)
        invAdd(inv, OsfObjs.airtight_pot)
        mes("You put the lid on the pot.") // Authored (not Wiki).
    }

    /* Steel key ring */

    private fun ProtectedAccess.keyName(key: ObjType): String = objTypes[key].name.lowercase()

    private fun ProtectedAccess.addKey(index: Int, key: ObjType) {
        val stored = player.vars[OsfVarps.keyring]
        if ((stored and (1 shl index)) != 0) {
            mes("You already have a ${keyName(key)} on your key ring.") // Authored (not Wiki).
            return
        }
        if (!carries(key)) return
        invDel(inv, key)
        VarPlayerIntMapSetter.set(player, OsfVarps.keyring, stored or (1 shl index))
        mes("You add the ${keyName(key)} to your key ring.")
    }

    private suspend fun ProtectedAccess.checkKeys() {
        val held = OsfObjs.ring_keys.indices.filter { (player.vars[OsfVarps.keyring] and (1 shl it)) != 0 }
        if (held.isEmpty()) {
            mes("There are no keys on your key ring.") // Authored (not Wiki).
            return
        }
        var page = 0
        var picked = -1
        // Authored (not Wiki): the key ring's menu title isn't transcribed.
        val ringTitle = "Steel key ring"
        startDialogue {
            while (picked == -1) {
                val shown = held.drop(page * KEYS_PER_PAGE).take(KEYS_PER_PAGE)
                val more = held.size > (page + 1) * KEYS_PER_PAGE || page > 0
                val labels = shown.map { "Remove the ${keyName(OsfObjs.ring_keys[it])}" }
                val all = if (more) labels + "More keys..." else labels + "Nothing."
                val choice =
                    when (all.size) {
                        2 -> choice2(all[0], 0, all[1], 1, title = ringTitle)
                        3 -> choice3(all[0], 0, all[1], 1, all[2], 2, title = ringTitle)
                        4 -> choice4(all[0], 0, all[1], 1, all[2], 2, all[3], 3, title = ringTitle)
                        else -> choice5(all[0], 0, all[1], 1, all[2], 2, all[3], 3, all[4], 4, title = ringTitle)
                    }
                when {
                    choice < shown.size -> picked = shown[choice]
                    more -> page = if ((page + 1) * KEYS_PER_PAGE >= held.size) 0 else page + 1
                    else -> picked = NONE
                }
            }
        }
        if (picked < 0) return
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        val key = OsfObjs.ring_keys[picked]
        VarPlayerIntMapSetter.set(player, OsfVarps.keyring, player.vars[OsfVarps.keyring] and (1 shl picked).inv())
        invAdd(inv, key)
        mes("You remove the ${keyName(key)} from your key ring.")
    }

    private companion object {
        val WATER_SOURCES = setOf("sink", "fountain", "well", "water pump", "waterpump")
        val HEAT_SOURCES = setOf("range", "cooking range", "stove", "clay oven", "fire")
        /** Herblore xp for the first..fourth herb (OSRS Wiki "Guthix rest"). */
        val HERB_XP = doubleArrayOf(14.0, 14.5, 15.0, 15.5)
        const val TEA_HEAL = 5
        const val TEA_ENERGY_PERCENT = 5
        const val KEYS_PER_PAGE = 4
        const val NONE = -2
    }
}

/** The tea's herbs and how many of each Guthix rest takes. */
internal enum class Herb(val obj: () -> ObjType, val needed: Int) {
    Guam({ OsfObjs.guam }, 2),
    Harralander({ OsfObjs.harralander }, 1),
    Marrentill({ OsfObjs.marrentill }, 1),
}

/** A cup of hot water with [guam] / [harralander] / [marrentill] herbs in it, and its obj. */
internal class TeaMix(val guam: Int, val harralander: Int, val marrentill: Int, val obj: () -> ObjType) {
    val size: Int
        get() = guam + harralander + marrentill

    fun count(herb: Herb): Int =
        when (herb) {
            Herb.Guam -> guam
            Herb.Harralander -> harralander
            Herb.Marrentill -> marrentill
        }

    /** The mix with one more [herb], or null if that's one too many. */
    fun plus(herb: Herb): TeaMix? {
        if (count(herb) >= herb.needed) return null
        val g = guam + if (herb == Herb.Guam) 1 else 0
        val h = harralander + if (herb == Herb.Harralander) 1 else 0
        val m = marrentill + if (herb == Herb.Marrentill) 1 else 0
        return all().first { it.guam == g && it.harralander == h && it.marrentill == m }
    }

    /** The herbs still to add, with counts. */
    fun missing(): List<Pair<Herb, Int>> =
        Herb.entries.mapNotNull { herb -> (herb.needed - count(herb)).takeIf { it > 0 }?.let { herb to it } }

    companion object {
        const val FULL = 4

        private val mixes by lazy {
            listOf(
                TeaMix(0, 0, 0) { OsfObjs.cup_hot_water },
                TeaMix(1, 0, 0) { OsfObjs.tea_g },
                TeaMix(0, 1, 0) { OsfObjs.tea_h },
                TeaMix(0, 0, 1) { OsfObjs.tea_m },
                TeaMix(2, 0, 0) { OsfObjs.tea_gg },
                TeaMix(1, 1, 0) { OsfObjs.tea_hg },
                TeaMix(1, 0, 1) { OsfObjs.tea_gm },
                TeaMix(0, 1, 1) { OsfObjs.tea_hm },
                TeaMix(2, 1, 0) { OsfObjs.tea_ggh },
                TeaMix(2, 0, 1) { OsfObjs.tea_ggm },
                TeaMix(1, 1, 1) { OsfObjs.tea_hmg },
                TeaMix(2, 1, 1) { OsfObjs.guthix_rests[1] },
            )
        }

        fun all(): List<TeaMix> = mixes
    }
}
